package com.muz.snap30.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.muz.snap30.data.CompressQuality
import com.muz.snap30.data.ImageFilterMode
import com.muz.snap30.data.ScanRecord
import com.muz.snap30.data.ScanRepository
import java.io.ByteArrayOutputStream
import java.io.File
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
 * Enjin pemprosesan & mampatan gambar native Android (Skia / libjpeg-turbo).
 * Mengurus resize tanpa OutOfMemory, pembetulan orientasi EXIF, 3 penapis dokumen,
 * pra-proses kontras tinggi untuk OCR tulisan tangan, serta gabung banyak hari ke 1 PDF.
 */
object ImageCompressor {

    /**
     * Baca Uri gambar dari ML Kit atau galeri dengan selamat, betulkan putaran EXIF,
     * dan hadkan sisi paling panjang supaya memori kekal rendah.
     */
    fun decodeNormalizedBitmap(
        context: Context,
        uri: Uri,
        maxDimensionPx: Int = 2200
    ): Bitmap? {
        val resolver = context.contentResolver

        // 1. Semak dimensi asal tanpa muat penuh ke RAM
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        } ?: return null

        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        // 2. Kira inSampleSize kuasa 2 supaya bacaan awal ringan
        var sampleSize = 1
        while ((rawW / sampleSize) > maxDimensionPx * 2 || (rawH / sampleSize) > maxDimensionPx * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        val decoded = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        // 3. Semak putaran EXIF
        val orientation = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val oriented = applyExifOrientation(decoded, orientation)
        val resized = resizeIfNeeded(oriented, maxDimensionPx)
        if (resized !== oriented) {
            oriented.recycle()
        }
        return resized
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

        // Saiz halaman A4 pada 150 DPI (1240 x 1754 px) — tajam untuk cetakan & kekal ringan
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

    /**
     * Baca thumbnail ringan daripada fail tersimpan untuk paparan grid 30 hari.
     */
    fun decodeThumbnail(file: File, reqSizePx: Int = 360): Bitmap? =
        decodeSampledFromFile(file, reqSizePx)

    /**
     * Baca gambar penuh berkualiti tinggi daripada fail tersimpan untuk skrin pratonton/zoom.
     */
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
