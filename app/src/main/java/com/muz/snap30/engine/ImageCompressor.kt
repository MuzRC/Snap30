package com.muz.snap30.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.muz.snap30.data.AppErrorLogger
import com.muz.snap30.data.CompressQuality
import com.muz.snap30.data.ImageFilterMode
import com.muz.snap30.data.ScanRecord
import com.muz.snap30.data.ScanRepository
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class CompressedImageResult(
    val previewBitmap: Bitmap,
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int
) {
    val sizeBytes: Long
        get() = jpegBytes.size.toLong()
}

/**
 * Enjin pemprosesan & mampatan gambar native Android (ImageDecoder + Skia / libjpeg-turbo).
 * Mengurus nyahkod selamat untuk URI Photo Picker Android 13+ (picker_get_content),
 * format HEIC/HEIF/WebP/AVIF/JPEG/PNG, pembetulan orientasi EXIF, 3 penapis dokumen,
 * pra-proses kontras tinggi untuk OCR tulisan tangan, serta gabung banyak hari ke 1 PDF.
 */
object ImageCompressor {

    /**
     * Baca Uri gambar dari ML Kit atau Photo Picker/Galeri dengan selamat:
     * 1) Salin aliran URI sekali sahaja ke fail sementara boleh-cari (elak isu bacaan berulang
     *    pada content://media/picker_get_content/... Android 13+).
     * 2) Nyahkod menggunakan ImageDecoder (API 28+, sokong HEIC/WebP/AVIF & auto-EXIF, mod software).
     * 3) Sandaran terus via ImageDecoder(contentResolver, uri) & BitmapFactory.decodeFile + EXIF.
     */
    fun decodeNormalizedBitmap(
        context: Context,
        uri: Uri,
        maxDimensionPx: Int = 2200
    ): Bitmap? {
        val resolver = context.contentResolver
        val mimeType = runCatching { resolver.getType(uri) }.getOrNull().orEmpty()
        val errors = mutableListOf<String>()

        var tempCopyFile: File? = null
        val localFile: File? = if (uri.scheme.equals("file", ignoreCase = true) && !uri.path.isNullOrBlank()) {
            File(uri.path!!).takeIf { it.exists() && it.length() > 0L }
        } else {
            copyUriOnceToTempFile(context, uri, errors)?.also { tempCopyFile = it }
        }

        try {
            // Laluan 1 (Terbaik untuk Android 9–15 / API 28+): ImageDecoder daripada fail tempatan
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && localFile != null && localFile.length() > 0L) {
                val bmp = runCatching {
                    decodeWithImageDecoder(ImageDecoder.createSource(localFile), maxDimensionPx)
                }.onFailure { err ->
                    errors.add("ImageDecoder(file): ${err.javaClass.simpleName}: ${err.message}")
                }.getOrNull()
                if (bmp != null) return bmp
            }

            // Laluan 2 (Android 9+): ImageDecoder terus daripada ContentResolver (transcode Photo Picker)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val bmp = runCatching {
                    decodeWithImageDecoder(ImageDecoder.createSource(resolver, uri), maxDimensionPx)
                }.onFailure { err ->
                    errors.add("ImageDecoder(uri): ${err.javaClass.simpleName}: ${err.message}")
                }.getOrNull()
                if (bmp != null) return bmp
            }

            // Laluan 3 (Sandaran universal / API 26-27): BitmapFactory.decodeFile + EXIF atas fail boleh-cari
            if (localFile != null && localFile.length() > 0L) {
                val bmp = runCatching {
                    decodeWithBitmapFactoryFile(localFile, maxDimensionPx)
                }.onFailure { err ->
                    errors.add("BitmapFactory(file): ${err.javaClass.simpleName}: ${err.message}")
                }.getOrNull()
                if (bmp != null) return bmp
            }

            // Rekod butiran diagnostik lengkap ke Error Log supaya senang dikesan jika format pelik
            val copiedBytes = localFile?.length() ?: -1L
            val magicHex = localFile?.takeIf { it.exists() && it.length() > 0L }?.let { readMagicHex(it) } ?: "-"
            AppErrorLogger.logError(
                tag = "IMAGE_DECODE",
                message = "Semua laluan nyahkod gagal | URI=$uri | MIME=${mimeType.ifBlank { "-" }} | " +
                    "Bytes=$copiedBytes | Header=$magicHex | Ralat=${errors.joinToString(" ; ").ifBlank { "tiada" }}"
            )
            return null
        } finally {
            tempCopyFile?.let { runCatching { it.delete() } }
        }
    }

    private fun copyUriOnceToTempFile(
        context: Context,
        uri: Uri,
        errors: MutableList<String>
    ): File? {
        val resolver = context.contentResolver
        val tmpDir = File(context.cacheDir, "decode_tmp").apply { mkdirs() }
        val tmpFile = File(tmpDir, "src_${System.currentTimeMillis()}.img")

        // Cubaan A: openInputStream
        val copiedViaStream = runCatching {
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmpFile, false).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                    output.flush()
                }
            }
            tmpFile.exists() && tmpFile.length() > 0L
        }.onFailure { err ->
            errors.add("openInputStream: ${err.javaClass.simpleName}: ${err.message}")
        }.getOrDefault(false)

        if (copiedViaStream) return tmpFile

        // Cubaan B: openFileDescriptor (sandaran OEM untuk Photo Picker / FUSE)
        val copiedViaFd = runCatching {
            resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { input ->
                    FileOutputStream(tmpFile, false).use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                        output.flush()
                    }
                }
            }
            tmpFile.exists() && tmpFile.length() > 0L
        }.onFailure { err ->
            errors.add("openFileDescriptor: ${err.javaClass.simpleName}: ${err.message}")
        }.getOrDefault(false)

        if (copiedViaFd) return tmpFile

        runCatching { tmpFile.delete() }
        return null
    }

    private fun decodeWithImageDecoder(
        source: ImageDecoder.Source,
        maxDimensionPx: Int
    ): Bitmap {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            throw UnsupportedOperationException("ImageDecoder memerlukan API 28+")
        }
        val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            // Wajib ALLOCATOR_SOFTWARE supaya serasi dengan Canvas, penapis warna & ML Kit
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false

            val rawW = info.size.width
            val rawH = info.size.height
            val longest = max(rawW, rawH)
            if (longest > maxDimensionPx && rawW > 0 && rawH > 0) {
                val ratio = maxDimensionPx.toFloat() / longest.toFloat()
                val targetW = (rawW * ratio).roundToInt().coerceAtLeast(1)
                val targetH = (rawH * ratio).roundToInt().coerceAtLeast(1)
                decoder.setTargetSize(targetW, targetH)
            }
        }

        // Pastikan sentiasa format ARGB_8888 (elak RGBA_F16 / HDR / RGB_565 ganggu ML Kit & Canvas)
        return if (decoded.config != Bitmap.Config.ARGB_8888) {
            val converted = decoded.copy(Bitmap.Config.ARGB_8888, false)
            decoded.recycle()
            converted
        } else {
            decoded
        }
    }

    private fun decodeWithBitmapFactoryFile(
        file: File,
        maxDimensionPx: Int
    ): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)

        val decoded = if (boundsOpts.outWidth > 0 && boundsOpts.outHeight > 0) {
            var sampleSize = 1
            while ((boundsOpts.outWidth / sampleSize) > maxDimensionPx * 2 ||
                (boundsOpts.outHeight / sampleSize) > maxDimensionPx * 2
            ) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
        } else {
            // Sandaran terus jika inJustDecodeBounds pulangkan -1
            val directOpts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(file.absolutePath, directOpts)
        } ?: return null

        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val oriented = applyExifOrientation(decoded, orientation)
        val resized = resizeIfNeeded(oriented, maxDimensionPx)
        if (resized !== oriented) {
            oriented.recycle()
        }
        return if (resized.config != Bitmap.Config.ARGB_8888) {
            val converted = resized.copy(Bitmap.Config.ARGB_8888, false)
            resized.recycle()
            converted
        } else {
            resized
        }
    }

    private fun readMagicHex(file: File): String {
        return runCatching {
            val buf = ByteArray(12)
            val count = FileInputStream(file).use { it.read(buf) }
            if (count <= 0) "-" else buf.take(count).joinToString("") { "%02X".format(it) }
        }.getOrDefault("-")
    }

    /**
     * Hasilkan bitmap berpenapis + jujukan bait JPEG mampat serentak
     * supaya skrin pratonton dapat papar saiz fail sebenar sebelum disimpan.
     */
    fun prepareCompressedPreview(
        sourceBitmap: Bitmap,
        quality: CompressQuality,
        filterMode: ImageFilterMode
    ): CompressedImageResult {
        val resized = resizeIfNeeded(sourceBitmap, quality.maxDimensionPx)
        val filtered = applyDocumentFilter(resized, filterMode)
        if (resized !== sourceBitmap && resized !== filtered) {
            resized.recycle()
        }

        val baos = ByteArrayOutputStream()
        filtered.compress(Bitmap.CompressFormat.JPEG, quality.jpegQuality, baos)
        val bytes = baos.toByteArray()

        return CompressedImageResult(
            previewBitmap = filtered,
            jpegBytes = bytes,
            width = filtered.width,
            height = filtered.height
        )
    }

    /**
     * Pra-proses salinan sementara kontras tinggi (kelabu tajam) untuk membantu
     * ML Kit membaca tarikh tulisan tangan dan memudarkan garisan borang.
     */
    fun createOcrContrastBitmap(sourceBitmap: Bitmap): Bitmap {
        val scaled = resizeIfNeeded(sourceBitmap, 1800)
        val out = Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val satMatrix = ColorMatrix().apply { setSaturation(0f) }
        val contrast = 1.65f
        val translate = (-0.5f * contrast + 0.5f) * 255f + 16f
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        satMatrix.postConcat(contrastMatrix)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(satMatrix)
        }
        canvas.drawBitmap(scaled, 0f, 0f, paint)
        if (scaled !== sourceBitmap) {
            scaled.recycle()
        }
        return out
    }

    /**
     * Penapis warna dokumen:
     * - ASAL: warna penuh tanpa ubah suai
     * - JELAS: naikkan kontras & cerahkan latar kertas, kekalkan warna dakwat
     * - HITAM_PUTIH: skala kelabu kontras tinggi (saiz JPEG paling kecil & teks tajam)
     */
    fun applyDocumentFilter(source: Bitmap, mode: ImageFilterMode): Bitmap {
        if (mode == ImageFilterMode.ASAL) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }

        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val matrix = when (mode) {
            ImageFilterMode.ASAL -> ColorMatrix()
            ImageFilterMode.JELAS -> {
                val c = 1.28f
                val b = (-0.5f * c + 0.5f) * 255f + 12f
                ColorMatrix(
                    floatArrayOf(
                        c, 0f, 0f, 0f, b,
                        0f, c, 0f, 0f, b,
                        0f, 0f, c, 0f, b,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            }
            ImageFilterMode.HITAM_PUTIH -> {
                val gray = ColorMatrix().apply { setSaturation(0f) }
                val c = 1.75f
                val b = (-0.5f * c + 0.5f) * 255f + 20f
                val hc = ColorMatrix(
                    floatArrayOf(
                        c, 0f, 0f, 0f, b,
                        0f, c, 0f, 0f, b,
                        0f, 0f, c, 0f, b,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                gray.postConcat(hc)
                gray
            }
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        canvas.drawBitmap(source, 0f, 0f, paint)
        return out
    }

    /**
     * Gabungkan beberapa rekod gambar pilihan (mod tekan lama di grid)
     * menjadi 1 fail PDF A4 tunggal yang ringan untuk dikongsi terus ke WhatsApp / emel.
     */
    fun buildMultiDayPdf(
        records: List<ScanRecord>,
        repository: ScanRepository,
        outputFile: File
    ): File {
        val sorted = records.sortedBy { it.dateIso }
        val pdfDocument = PdfDocument()

        val pageWidth = 1240
        val pageHeight = 1754
        val margin = 42f
        val footerHeight = 46f

        val bgPaint = Paint().apply { color = Color.WHITE }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.DKGRAY
            textSize = 24f
        }
        val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        try {
            var pageNumber = 1
            for (rec in sorted) {
                val imgFile = repository.getFileForRecord(rec)
                if (!imgFile.exists() || !imgFile.isFile) continue

                val bmp = decodeSampledFromFile(imgFile, 1800) ?: continue
                try {
                    val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
                    val page = pdfDocument.startPage(pageInfo)
                    val canvas = page.canvas

                    canvas.drawRect(0f, 0f, pageWidth.toFloat(), pageHeight.toFloat(), bgPaint)

                    val availW = pageWidth - (margin * 2f)
                    val availH = pageHeight - (margin * 2f) - footerHeight
                    val scale = min(availW / bmp.width.toFloat(), availH / bmp.height.toFloat())
                    val drawW = bmp.width * scale
                    val drawH = bmp.height * scale
                    val left = margin + (availW - drawW) / 2f
                    val top = margin + (availH - drawH) / 2f

                    val destRect = RectF(left, top, left + drawW, top + drawH)
                    canvas.drawBitmap(bmp, null, destRect, imagePaint)

                    val noteSuffix = if (rec.note.isNotBlank()) "  •  ${rec.note}" else ""
                    val footerText = "Snap30  |  Tarikh: ${rec.formattedDisplayDate()}$noteSuffix"
                    canvas.drawText(footerText, margin, pageHeight - 24f, textPaint)

                    pdfDocument.finishPage(page)
                    pageNumber++
                } finally {
                    bmp.recycle()
                }
            }

            outputFile.parentFile?.mkdirs()
            FileOutputStream(outputFile).use { fos ->
                pdfDocument.writeTo(fos)
                fos.flush()
            }
        } finally {
            pdfDocument.close()
        }

        return outputFile
    }

    fun decodeThumbnail(file: File, reqSizePx: Int = 360): Bitmap? =
        decodeSampledFromFile(file, reqSizePx)

    fun decodeFullForViewer(file: File, maxDimPx: Int = 2200): Bitmap? =
        decodeSampledFromFile(file, maxDimPx)

    private fun decodeSampledFromFile(file: File, maxDimPx: Int): Bitmap? {
        if (!file.exists() || !file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while ((bounds.outWidth / sample) > maxDimPx * 2 || (bounds.outHeight / sample) > maxDimPx * 2) {
            sample *= 2
        }

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun resizeIfNeeded(bitmap: Bitmap, maxDimensionPx: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val longest = max(w, h)
        if (longest <= maxDimensionPx) return bitmap

        val ratio = maxDimensionPx.toFloat() / longest.toFloat()
        val newW = (w * ratio).roundToInt().coerceAtLeast(1)
        val newH = (h * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }

        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) {
            bitmap.recycle()
        }
        return rotated
    }
}
