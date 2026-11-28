package com.muz.snap30.engine

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

data class DateOcrResult(
    val detectedDate: LocalDate?,
    val rawMatchedText: String?,
    val allDetectedDates: List<LocalDate>,
    val dateCropBitmap: Bitmap?,
    val fullRecognizedText: String,
    val isNearKeyword: Boolean
)

/**
 * Enjin OCR 100% offline (ML Kit Text Recognition) yang ditala khas
 * untuk membaca haribulan tulisan tangan format Malaysia pada borang harian
 * serta memotong keratan zoom bahagian tarikh bagi pengesahan mata pengguna.
 */
object DateOcrEngine {

    private data class Candidate(
        val date: LocalDate,
        val rawText: String,
        val boundingBox: Rect?,
        val score: Int,
        val nearKeyword: Boolean
    )

    private val DATE_KEYWORDS = listOf(
        "tarikh", "date", "tkh", "trkh", "hb", "haribulan", "hari bulan", "dated"
    )

    // Peta nama bulan Melayu & Inggeris (penuh + singkatan lazim)
    private val MONTH_MAP = mapOf(
        "jan" to 1, "januari" to 1, "january" to 1,
        "feb" to 2, "februari" to 2, "february" to 2,
        "mac" to 3, "mar" to 3, "march" to 3,
        "apr" to 4, "april" to 4,
        "mei" to 5, "may" to 5,
        "jun" to 6, "june" to 6,
        "jul" to 7, "julai" to 7, "july" to 7,
        "ogo" to 8, "ogos" to 8, "ogs" to 8, "aug" to 8, "august" to 8,
        "sep" to 9, "sept" to 9, "september" to 9,
        "okt" to 10, "oktober" to 10, "oct" to 10, "october" to 10,
        "nov" to 11, "november" to 11,
        "dis" to 12, "disember" to 12, "dec" to 12, "december" to 12
    )

    // Corak 1: dd/MM/yyyy, dd-MM-yy, dd.MM.yyyy (elak ':' supaya tidak keliru dengan jam 08:11:26)
    private val NUMERIC_DMY_REGEX = Regex(
        """(?<![A-Za-z0-9])([0-9OolI|!ZzSBGgq]{1,2})\s*[/\\\-.,]\s*([0-9OolI|!ZzSBGgq]{1,2})\s*[/\\\-.,]\s*([0-9OolI|!ZzSBGgq]{2,4})(?![A-Za-z0-9])"""
    )

    // Corak 2: ISO yyyy-MM-dd atau yyyy/MM/dd
    private val NUMERIC_ISO_REGEX = Regex(
        """(?<![A-Za-z0-9])(2[0O][2-3Z][0-9OolI|!ZzSBGgq])\s*[/\-.]\s*([0-9OolI|!ZzSBGgq]{1,2})\s*[/\-.]\s*([0-9OolI|!ZzSBGgq]{1,2})(?![A-Za-z0-9])"""
    )

    // Corak 3: 28 Nov 2026 / 28 Ogos 26 / 28-Nov-2026
    private val NAMED_MONTH_REGEX = Regex(
        """(?i)(?<![A-Za-z0-9])([0-9OolI|!ZzSBGgq]{1,2})[\s/\-.,]+([A-Za-z]{3,9})[\s/\-.,]+([0-9OolI|!ZzSBGgq]{2,4})(?![A-Za-z0-9])"""
    )

    // Corak 4: Terpisah ruang tanpa garis miring (contoh: "28 11 2026" atau "28 11 26")
    private val SPACED_DMY_REGEX = Regex(
        """(?<![A-Za-z0-9])([0-9OolI|!ZzSB]{1,2})\s+([0-9OolI|!Zz]{1,2})\s+(2[0O][2-3][0-9]|[2-3][0-9])(?![A-Za-z0-9])"""
    )

    /**
     * Jalankan OCR 2-laluan pintar:
     * - Laluan 1: salinan kontras tinggi (terbaik untuk pen dakwat atas borang bergaris)
     * - Laluan 2: jika tiada tarikh ditemui atau tiada padanan hari ini, cuba gambar asal
     */
    suspend fun detectDate(
        sourceBitmap: Bitmap,
        today: LocalDate = LocalDate.now()
    ): DateOcrResult = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val contrastBmp = ImageCompressor.createOcrContrastBitmap(sourceBitmap)
            val contrastW = contrastBmp.width.coerceAtLeast(1)
            val contrastH = contrastBmp.height.coerceAtLeast(1)
            val pass1Text = try {
                recognizer.process(InputImage.fromBitmap(contrastBmp, 0)).await()
            } finally {
                contrastBmp.recycle()
            }

            val scaleX = sourceBitmap.width.toFloat() / contrastW.toFloat()
            val scaleY = sourceBitmap.height.toFloat() / contrastH.toFloat()

            var candidates = extractCandidates(
                visionText = pass1Text,
                imageHeight = contrastH,
                today = today,
                coordScaleX = scaleX,
                coordScaleY = scaleY
            )
            var fullText = pass1Text.text

            // Laluan kedua: jika belum jumpa tarikh atau tiada padanan hari ini, cuba imej asal
            val hasTodayAlready = candidates.any { it.date == today }
            if (candidates.isEmpty() || !hasTodayAlready) {
                val pass2Text = runCatching {
                    recognizer.process(InputImage.fromBitmap(sourceBitmap, 0)).await()
                }.getOrNull()

                if (pass2Text != null) {
                    val pass2Candidates = extractCandidates(
                        visionText = pass2Text,
                        imageHeight = sourceBitmap.height,
                        today = today,
                        coordScaleX = 1f,
                        coordScaleY = 1f
                    )
                    if (pass2Candidates.isNotEmpty()) {
                        candidates = candidates + pass2Candidates
                        if (fullText.isBlank()) fullText = pass2Text.text
                    }
                }
            }

            val best = chooseBestCandidate(candidates, today)
            val crop = best?.boundingBox?.let { rect ->
                cropDateRegion(sourceBitmap, rect)
            }

            DateOcrResult(
                detectedDate = best?.date,
                rawMatchedText = best?.rawText,
                allDetectedDates = candidates.map { it.date }.distinct(),
                dateCropBitmap = crop,
                fullRecognizedText = fullText,
                isNearKeyword = best?.nearKeyword ?: false
            )
        } catch (_: Exception) {
            DateOcrResult(
                detectedDate = null,
                rawMatchedText = null,
                allDetectedDates = emptyList(),
                dateCropBitmap = null,
                fullRecognizedText = "",
                isNearKeyword = false
            )
        } finally {
            runCatching { recognizer.close() }
        }
    }

    private fun extractCandidates(
        visionText: Text,
        imageHeight: Int,
        today: LocalDate,
        coordScaleX: Float,
        coordScaleY: Float
    ): List<Candidate> {
        val results = mutableListOf<Candidate>()
        val topZoneLimit = (imageHeight * 0.45f).toInt()

        for (block in visionText.textBlocks) {
            val blockLower = block.text.lowercase(Locale.ENGLISH)
            val blockHasKeyword = DATE_KEYWORDS.any { blockLower.contains(it) }

            for (line in block.lines) {
                val lineText = line.text.trim()
                if (lineText.length < 5) continue

                val lineLower = lineText.lowercase(Locale.ENGLISH)
                val lineHasKeyword = DATE_KEYWORDS.any { lineLower.contains(it) }
                val nearKeyword = lineHasKeyword || blockHasKeyword
                val rawBox = line.boundingBox
                val inTopZone = rawBox != null && rawBox.top <= topZoneLimit
                val scaledBox = rawBox?.let {
                    Rect(
                        (it.left * coordScaleX).toInt(),
                        (it.top * coordScaleY).toInt(),
                        (it.right * coordScaleX).toInt(),
                        (it.bottom * coordScaleY).toInt()
                    )
                }

                val parsedDates = parseDatesFromText(lineText, allowSpaced = nearKeyword || inTopZone)
                for ((date, matchedRaw) in parsedDates) {
                    val score = computeCandidateScore(
                        date = date,
                        today = today,
                        inTopZone = inTopZone,
                        lineHasKeyword = lineHasKeyword,
                        blockHasKeyword = blockHasKeyword
                    )
                    results.add(
                        Candidate(
                            date = date,
                            rawText = matchedRaw,
                            boundingBox = scaledBox,
                            score = score,
                            nearKeyword = nearKeyword
                        )
                    )
                }
            }
        }
        return results
    }

    private fun chooseBestCandidate(candidates: List<Candidate>, today: LocalDate): Candidate? {
        if (candidates.isEmpty()) return null

        // Syarat utama: jika ada banyak tarikh pada borang dan salah satunya ialah HARI INI,
        // utamakan tarikh hari ini dengan skor tertinggi.
        val todayMatches = candidates.filter { it.date == today }
        if (todayMatches.isNotEmpty()) {
            return todayMatches.maxByOrNull { it.score }
        }

        return candidates.maxByOrNull { it.score }
    }

    private fun computeCandidateScore(
        date: LocalDate,
        today: LocalDate,
        inTopZone: Boolean,
        lineHasKeyword: Boolean,
        blockHasKeyword: Boolean
    ): Int {
        var score = 0
        if (lineHasKeyword) score += 50
        else if (blockHasKeyword) score += 25
        if (inTopZone) score += 30

        val dayDiff = abs(ChronoUnit.DAYS.between(today, date))
        score += when {
            dayDiff == 0L -> 120
            dayDiff == 1L -> 70 // Semalam atau Esok (gambar awal)
            dayDiff <= 7L -> 45
            dayDiff <= 35L -> 20
            dayDiff <= 366L -> 5
            else -> -40
        }
        return score
    }

    internal fun parseDatesFromText(text: String, allowSpaced: Boolean = true): List<Pair<LocalDate, String>> {
        val found = mutableListOf<Pair<LocalDate, String>>()

        // 1. Format ISO: yyyy-MM-dd
        NUMERIC_ISO_REGEX.findAll(text).forEach { m ->
            val y = repairDigits(m.groupValues[1])?.toIntOrNull()
            val mo = repairDigits(m.groupValues[2])?.toIntOrNull()
            val d = repairDigits(m.groupValues[3])?.toIntOrNull()
            buildValidDate(y, mo, d)?.let { found.add(it to m.value.trim()) }
        }

        // 2. Format nama bulan: 28 Nov 2026 / 28 Ogos 26
        NAMED_MONTH_REGEX.findAll(text).forEach { m ->
            val d = repairDigits(m.groupValues[1])?.toIntOrNull()
            val monthKey = m.groupValues[2].lowercase(Locale.ENGLISH).trimEnd('.')
            val mo = MONTH_MAP[monthKey]
            val y = normalizeYear(repairDigits(m.groupValues[3])?.toIntOrNull())
            buildValidDate(y, mo, d)?.let { found.add(it to m.value.trim()) }
        }

        // 3. Format nombor Malaysia: dd/MM/yyyy atau dd-MM-yy
        NUMERIC_DMY_REGEX.findAll(text).forEach { m ->
            val part1 = repairDigits(m.groupValues[1])?.toIntOrNull()
            val part2 = repairDigits(m.groupValues[2])?.toIntOrNull()
            val rawYear = repairDigits(m.groupValues[3])?.toIntOrNull()
            val y = normalizeYear(rawYear)

            val date = buildValidDate(y, part2, part1)
                // Sandaran jika borang ditulis dalam format MM/dd/yyyy (hanya jika part1 <= 12 dan part2 > 12)
                ?: if (part1 != null && part2 != null && part1 in 1..12 && part2 in 13..31) {
                    buildValidDate(y, part1, part2)
                } else {
                    null
                }

            date?.let { found.add(it to m.value.trim()) }
        }

        // 4. Format ruang kosong (contoh: "28 11 2026")
        if (allowSpaced && found.isEmpty()) {
            SPACED_DMY_REGEX.findAll(text).forEach { m ->
                val d = repairDigits(m.groupValues[1])?.toIntOrNull()
                val mo = repairDigits(m.groupValues[2])?.toIntOrNull()
                val y = normalizeYear(repairDigits(m.groupValues[3])?.toIntOrNull())
                buildValidDate(y, mo, d)?.let { found.add(it to m.value.trim()) }
            }
        }

        return found.distinctBy { it.first }
    }

    private fun repairDigits(raw: String): String? {
        if (raw.isBlank()) return null
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val mapped = when (ch) {
                in '0'..'9' -> ch
                'O', 'o', 'Q', 'D' -> '0'
                'l', 'I', 'i', '|', '!' -> '1'
                'Z', 'z' -> '2'
                'S', 's' -> '5'
                'G' -> '6'
                'B' -> '8'
                'g', 'q' -> '9'
                else -> return null
            }
            sb.append(mapped)
        }
        return sb.toString()
    }

    private fun normalizeYear(rawYear: Int?): Int? {
        if (rawYear == null) return null
        return when (rawYear) {
            in 2020..2039 -> rawYear
            in 20..39 -> 2000 + rawYear
            else -> null
        }
    }

    private fun buildValidDate(year: Int?, month: Int?, day: Int?): LocalDate? {
        if (year == null || month == null || day == null) return null
        if (year !in 2020..2039 || month !in 1..12 || day !in 1..31) return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    /**
     * Potong kawasan tarikh dari gambar asal dengan sedikit padding supaya
     * pengguna dapat jeling tulisan tangan sebenar pada kad pengesahan.
     */
    private fun cropDateRegion(source: Bitmap, rect: Rect): Bitmap? {
        val padX = ((rect.width() * 0.28f).toInt()).coerceAtLeast(36)
        val padY = ((rect.height() * 0.55f).toInt()).coerceAtLeast(28)

        val left = (rect.left - padX).coerceIn(0, (source.width - 1).coerceAtLeast(0))
        val top = (rect.top - padY).coerceIn(0, (source.height - 1).coerceAtLeast(0))
        val right = (rect.right + padX).coerceIn(left + 1, source.width)
        val bottom = (rect.bottom + padY).coerceIn(top + 1, source.height)

        val width = right - left
        val height = bottom - top
        if (width < 12 || height < 12) return null

        return runCatching {
            Bitmap.createBitmap(source, left, top, width, height)
        }.getOrNull()
    }
}
