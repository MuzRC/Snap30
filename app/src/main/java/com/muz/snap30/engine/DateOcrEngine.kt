package com.muz.snap30.engine

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.muz.snap30.data.AppErrorLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class DateOcrResult(
    val detectedDate: LocalDate?,
    val rawMatchedText: String?,
    val allDetectedDates: List<LocalDate>,
    val dateCropBitmap: Bitmap?,
    val fullRecognizedText: String,
    val isNearKeyword: Boolean
)

/**
 * Enjin OCR Tulisan Tangan 4-Laluan (100% offline, ML Kit Text Recognition):
 * - Laluan 1: Imej asal penuh (elak kerosakan garisan pen biru halus)
 * - Laluan 2: Zum 2x jalur atas borang (0%–45%) — membesarkan tulisan tangan kecil
 * - Laluan 3: Penapis gelapkan dakwat pen (termasuk pen biru) pada jalur atas borang
 * - Laluan 4: Zum jalur bawah (65%–100%) jika tarikh terletak di ruang tandatangan bawah
 *
 * Parser pintar merangkumi:
 * - Penggabungan baris & blok sejajar (jika tulisan tarikh terpecah dua bahagian)
 * - Pemisah campuran (/, -, ., |, (), ruang kosong) & format "hb" / bulan Melayu & Inggeris
 * - Pemulihan garis miring '/' yang sering tersalah baca oleh OCR sebagai '1', 'l', 'I', atau '7'
 * - Format pendek dd/MM atau dd MMM (tanpa tahun) apabila bersebelahan kata kunci Tarikh/Date
 */
object DateOcrEngine {

    private data class Candidate(
        val date: LocalDate,
        val rawText: String,
        val boundingBox: Rect?,
        val score: Int,
        val nearKeyword: Boolean
    )

    private data class VisualLine(
        val text: String,
        val box: Rect?,
        val blockHasKeyword: Boolean
    )

    private val DATE_KEYWORDS = listOf(
        "tarikh", "date", "tkh", "trkh", "tarik", "haribulan", "hari bulan", "dated", "hb"
    )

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

    // Corak 1: ISO yyyy-MM-dd atau yyyy/MM/dd
    private val NUMERIC_ISO_REGEX = Regex(
        """(?<!\d)(2[0O][2-3Z][0-9OolI|!ZzSBGgqAT])\s*[/\\\-.,|]\s*([0-9OolI|!ZzSBGgq]{1,2})\s*[/\\\-.,|]\s*([0-9OolI|!ZzSBGgqAT]{1,2})(?!\d)"""
    )

    // Corak 2: Nama bulan Melayu/Inggeris: 28 Nov 2026 / 28hb Ogos 26 / 28-Nov-26
    private val NAMED_MONTH_REGEX = Regex(
        """(?i)(?<!\d)([0-9OolI|!ZzSBGgqAT]{1,2})\s*(?:hb)?[\s/\-.,|_()]+([A-Za-z]{3,9})\.?[\s/\-.,|_()]+([0-9OolI|!ZzSBGgqAT]{2,4})(?!\d)"""
    )

    // Corak 3: Fleksibel dd/MM/yyyy, dd-MM 26, dd | MM | 2026, dd)MM)26, dd hb MM 2026
    // Sengaja kecualikan ':' supaya jam seperti 08:11:26 tidak pernah dianggap tarikh
    private val NUMERIC_DMY_FLEX_REGEX = Regex(
        """(?i)(?<!\d)([0-9OolI|!ZzSBGgqAT]{1,2})\s*(?:hb\s*)?[/\\\-.,|_()\s]+\s*([0-9OolI|!ZzSBGgq]{1,2})\s*[/\\\-.,|_()\s]+\s*(2[0O][2-3Z][0-9OolI|!ZzSBGgqAT]|[2-3Z][0-9OolI|!ZzSBGgqAT])(?!\d)"""
    )

    // Corak 4: Tarikh pendek tanpa tahun (hanya diterima jika dekat kata kunci Tarikh/Date)
    private val SHORT_DM_NUMERIC_REGEX = Regex(
        """(?<!\d)([0-9OolI|!ZzSB]{1,2})\s*[/\\\-.,|]\s*([0-9OolI|!Zz]{1,2})(?!\s*[/\\\-.,|:\d])"""
    )
    private val SHORT_DM_NAMED_REGEX = Regex(
        """(?i)(?<!\d)([0-9OolI|!ZzSB]{1,2})\s*(?:hb)?[\s/\-.,|_]+([A-Za-z]{3,9})\.?(?![A-Za-z0-9])"""
    )

    // Corak 5: Token angka rapat / garis miring tersalah baca jadi 1/l/I/7 (cth: 2811112026, 28111126, 28112026)
    private val COMPACT_TOKEN_REGEX = Regex(
        """(?<!\d)([0-9OolI|!ZzSB/\\\-.,]{6,12})(?!\d)"""
    )

    suspend fun detectDate(
        sourceBitmap: Bitmap,
        today: LocalDate = LocalDate.now()
    ): DateOcrResult = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val allCandidates = mutableListOf<Candidate>()
        val collectedTexts = LinkedHashSet<String>()

        try {
            // === LALUAN 1: Imej asal penuh (tanpa rosakkan dakwat pen halus) ===
            val pass1Text = recognizer.process(InputImage.fromBitmap(sourceBitmap, 0)).await()
            if (pass1Text.text.isNotBlank()) collectedTexts.add(pass1Text.text.trim())
            allCandidates.addAll(
                extractCandidates(
                    visionText = pass1Text,
                    sourceWidth = sourceBitmap.width,
                    sourceHeight = sourceBitmap.height,
                    coordScaleX = 1f,
                    coordScaleY = 1f,
                    yOffsetPx = 0,
                    today = today
                )
            )

            // Berhenti awal jika sudah jumpa tarikh yang sangat tepat (hari ini/semalam/esok)
            if (!hasStrongRecentMatch(allCandidates, today)) {
                // === LALUAN 2: Zum 2x jalur atas borang (0% hingga 46%) ===
                val (topZoomBmp, topYOffset) = ImageCompressor.createUpscaledBandBitmap(
                    sourceBitmap = sourceBitmap,
                    topFraction = 0f,
                    bottomFraction = 0.46f,
                    targetWidthPx = 2200
                )
                try {
                    val topH = (sourceBitmap.height * 0.46f).coerceAtLeast(1f)
                    val sx = sourceBitmap.width.toFloat() / topZoomBmp.width.coerceAtLeast(1).toFloat()
                    val sy = topH / topZoomBmp.height.coerceAtLeast(1).toFloat()

                    val pass2Text = runCatching {
                        recognizer.process(InputImage.fromBitmap(topZoomBmp, 0)).await()
                    }.onFailure { err ->
                        AppErrorLogger.logWarn("OCR", "Laluan 2 (zum atas) gagal.", err)
                    }.getOrNull()

                    if (pass2Text != null) {
                        if (pass2Text.text.isNotBlank()) collectedTexts.add(pass2Text.text.trim())
                        allCandidates.addAll(
                            extractCandidates(
                                visionText = pass2Text,
                                sourceWidth = sourceBitmap.width,
                                sourceHeight = sourceBitmap.height,
                                coordScaleX = sx,
                                coordScaleY = sy,
                                yOffsetPx = topYOffset,
                                today = today
                            )
                        )
                    }

                    // === LALUAN 3: Gelapkan dakwat pen (termasuk pen biru) pada jalur atas yang dizum ===
                    if (!hasStrongRecentMatch(allCandidates, today)) {
                        val darkTopBmp = ImageCompressor.createOcrDarkInkBitmap(topZoomBmp, maxDimensionPx = 2400)
                        try {
                            val sxDark = sourceBitmap.width.toFloat() / darkTopBmp.width.coerceAtLeast(1).toFloat()
                            val syDark = topH / darkTopBmp.height.coerceAtLeast(1).toFloat()
                            val pass3Text = runCatching {
                                recognizer.process(InputImage.fromBitmap(darkTopBmp, 0)).await()
                            }.onFailure { err ->
                                AppErrorLogger.logWarn("OCR", "Laluan 3 (dakwat gelap atas) gagal.", err)
                            }.getOrNull()

                            if (pass3Text != null) {
                                if (pass3Text.text.isNotBlank()) collectedTexts.add(pass3Text.text.trim())
                                allCandidates.addAll(
                                    extractCandidates(
                                        visionText = pass3Text,
                                        sourceWidth = sourceBitmap.width,
                                        sourceHeight = sourceBitmap.height,
                                        coordScaleX = sxDark,
                                        coordScaleY = syDark,
                                        yOffsetPx = topYOffset,
                                        today = today
                                    )
                                )
                            }
                        } finally {
                            darkTopBmp.recycle()
                        }
                    }
                } finally {
                    topZoomBmp.recycle()
                }
            }

            // === LALUAN 4: Jika masih belum jumpa apa-apa tarikh, semak jalur bawah (62%–100%) ===
            if (allCandidates.isEmpty()) {
                val (bottomBmp, bottomYOffset) = ImageCompressor.createUpscaledBandBitmap(
                    sourceBitmap = sourceBitmap,
                    topFraction = 0.62f,
                    bottomFraction = 1f,
                    targetWidthPx = 2000
                )
                try {
                    val darkBottomBmp = ImageCompressor.createOcrDarkInkBitmap(bottomBmp, maxDimensionPx = 2200)
                    try {
                        val bottomH = (sourceBitmap.height - bottomYOffset).coerceAtLeast(1).toFloat()
                        val sx = sourceBitmap.width.toFloat() / darkBottomBmp.width.coerceAtLeast(1).toFloat()
                        val sy = bottomH / darkBottomBmp.height.coerceAtLeast(1).toFloat()
                        val pass4Text = runCatching {
                            recognizer.process(InputImage.fromBitmap(darkBottomBmp, 0)).await()
                        }.getOrNull()

                        if (pass4Text != null) {
                            if (pass4Text.text.isNotBlank()) collectedTexts.add(pass4Text.text.trim())
                            allCandidates.addAll(
                                extractCandidates(
                                    visionText = pass4Text,
                                    sourceWidth = sourceBitmap.width,
                                    sourceHeight = sourceBitmap.height,
                                    coordScaleX = sx,
                                    coordScaleY = sy,
                                    yOffsetPx = bottomYOffset,
                                    today = today
                                )
                            )
                        }
                    } finally {
                        darkBottomBmp.recycle()
                    }
                } finally {
                    bottomBmp.recycle()
                }
            }

            val combinedFullText = collectedTexts.joinToString("\n---\n")
            if (combinedFullText.isBlank()) {
                AppErrorLogger.logWarn(
                    "OCR",
                    "ML Kit memulangkan teks kosong bagi imej ${sourceBitmap.width}x${sourceBitmap.height}px. " +
                        "Pastikan gambar tidak terlalu kabur dan modul OCR Google Play Services sedia."
                )
            }

            val best = chooseBestCandidate(allCandidates, today)
            val crop = best?.boundingBox?.let { rect ->
                cropDateRegion(sourceBitmap, rect)
            }

            DateOcrResult(
                detectedDate = best?.date,
                rawMatchedText = best?.rawText,
                allDetectedDates = allCandidates.map { it.date }.distinct(),
                dateCropBitmap = crop,
                fullRecognizedText = combinedFullText,
                isNearKeyword = best?.nearKeyword ?: false
            )
        } catch (e: Exception) {
            AppErrorLogger.logError("OCR", "Gagal menjalankan OCR tarikh pada imej dokumen.", e)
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

    private fun hasStrongRecentMatch(candidates: List<Candidate>, today: LocalDate): Boolean {
        return candidates.any { c ->
            val diff = abs(ChronoUnit.DAYS.between(today, c.date))
            diff <= 1L && (c.nearKeyword || c.score >= 100)
        }
    }

    private fun extractCandidates(
        visionText: Text,
        sourceWidth: Int,
        sourceHeight: Int,
        coordScaleX: Float,
        coordScaleY: Float,
        yOffsetPx: Int,
        today: LocalDate
    ): List<Candidate> {
        val results = mutableListOf<Candidate>()
        val topZoneLimit = (sourceHeight * 0.48f).toInt()
        val visualLines = mutableListOf<VisualLine>()

        fun mapRect(raw: Rect?): Rect? = raw?.let {
            Rect(
                (it.left * coordScaleX).toInt().coerceIn(0, sourceWidth),
                ((it.top * coordScaleY).toInt() + yOffsetPx).coerceIn(0, sourceHeight),
                (it.right * coordScaleX).toInt().coerceIn(0, sourceWidth),
                ((it.bottom * coordScaleY).toInt() + yOffsetPx).coerceIn(0, sourceHeight)
            )
        }

        // 1. Imbas setiap baris individu & juga keseluruhan teks blok (jika tarikh terpecah 2 baris)
        for (block in visionText.textBlocks) {
            val blockTextJoined = block.text.replace('\n', ' ').trim()
            val blockLower = blockTextJoined.lowercase(Locale.ENGLISH)
            val blockHasKeyword = DATE_KEYWORDS.any { blockLower.contains(it) }
            val blockBox = mapRect(block.boundingBox)

            for (line in block.lines) {
                val lineText = line.text.trim()
                if (lineText.isBlank()) continue
                val mappedBox = mapRect(line.boundingBox)
                visualLines.add(VisualLine(lineText, mappedBox, blockHasKeyword))

                val lineLower = lineText.lowercase(Locale.ENGLISH)
                val lineHasKeyword = DATE_KEYWORDS.any { lineLower.contains(it) }
                val nearKeyword = lineHasKeyword || blockHasKeyword
                val inTopZone = mappedBox != null && mappedBox.top <= topZoneLimit

                collectParsedCandidates(
                    text = lineText,
                    box = mappedBox,
                    nearKeyword = nearKeyword,
                    lineHasKeyword = lineHasKeyword,
                    inTopZone = inTopZone,
                    today = today,
                    out = results
                )
            }

            // Semak teks blok penuh (menggabungkan baris yang terpecah seperti "Tarikh: 28/" + "11/2026")
            if (block.lines.size >= 2 && blockTextJoined.length >= 5) {
                val inTopZone = blockBox != null && blockBox.top <= topZoneLimit
                collectParsedCandidates(
                    text = blockTextJoined,
                    box = blockBox,
                    nearKeyword = blockHasKeyword,
                    lineHasKeyword = blockHasKeyword,
                    inTopZone = inTopZone,
                    today = today,
                    out = results
                )
            }
        }

        // 2. Penggabungan baris sejajar secara mendatar (jika "Tarikh:" dan "28 / 11 / 26" berada dalam 2 blok berasingan)
        val mergedRows = mergeHorizontallyAlignedLines(visualLines)
        for (row in mergedRows) {
            val rowLower = row.text.lowercase(Locale.ENGLISH)
            val rowHasKeyword = row.blockHasKeyword || DATE_KEYWORDS.any { rowLower.contains(it) }
            val inTopZone = row.box != null && row.box.top <= topZoneLimit
            collectParsedCandidates(
                text = row.text,
                box = row.box,
                nearKeyword = rowHasKeyword,
                lineHasKeyword = rowHasKeyword,
                inTopZone = inTopZone,
                today = today,
                out = results
            )
        }

        return results
    }

    private fun mergeHorizontallyAlignedLines(lines: List<VisualLine>): List<VisualLine> {
        val withBox = lines.filter { it.box != null }.sortedBy { it.box!!.centerY() }
        if (withBox.size < 2) return emptyList()

        val groups = mutableListOf<MutableList<VisualLine>>()
        for (line in withBox) {
            val b = line.box!!
            val lineH = (b.height()).coerceAtLeast(16)
            val targetGroup = groups.firstOrNull { grp ->
                val ref = grp.first().box!!
                val refH = ref.height().coerceAtLeast(16)
                val tolerance = max(lineH, refH) * 0.75f
                abs(b.centerY() - ref.centerY()) <= tolerance
            }
            if (targetGroup != null) {
                targetGroup.add(line)
            } else {
                groups.add(mutableListOf(line))
            }
        }

        val merged = mutableListOf<VisualLine>()
        for (grp in groups) {
            if (grp.size < 2) continue
            val sortedLeftToRight = grp.sortedBy { it.box!!.left }
            val combinedText = sortedLeftToRight.joinToString(" ") { it.text }
            val unionRect = Rect(
                sortedLeftToRight.minOf { it.box!!.left },
                sortedLeftToRight.minOf { it.box!!.top },
                sortedLeftToRight.maxOf { it.box!!.right },
                sortedLeftToRight.maxOf { it.box!!.bottom }
            )
            val hasKw = sortedLeftToRight.any { it.blockHasKeyword }
            merged.add(VisualLine(combinedText, unionRect, hasKw))
        }
        return merged
    }

    private fun collectParsedCandidates(
        text: String,
        box: Rect?,
        nearKeyword: Boolean,
        lineHasKeyword: Boolean,
        inTopZone: Boolean,
        today: LocalDate,
        out: MutableList<Candidate>
    ) {
        val parsed = parseDatesFromText(
            text = text,
            nearKeyword = nearKeyword,
            today = today
        )
        for ((date, matchedRaw) in parsed) {
            val score = computeCandidateScore(
                date = date,
                today = today,
                inTopZone = inTopZone,
                lineHasKeyword = lineHasKeyword,
                blockHasKeyword = nearKeyword
            )
            out.add(
                Candidate(
                    date = date,
                    rawText = matchedRaw,
                    boundingBox = box,
                    score = score,
                    nearKeyword = nearKeyword
                )
            )
        }
    }

    private fun chooseBestCandidate(candidates: List<Candidate>, today: LocalDate): Candidate? {
        if (candidates.isEmpty()) return null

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
        if (lineHasKeyword) score += 55
        else if (blockHasKeyword) score += 30
        if (inTopZone) score += 30

        val dayDiff = abs(ChronoUnit.DAYS.between(today, date))
        score += when {
            dayDiff == 0L -> 125
            dayDiff == 1L -> 75 // Semalam atau Esok (Gambar Awal)
            dayDiff <= 7L -> 48
            dayDiff <= 35L -> 22
            dayDiff <= 366L -> 5
            else -> -40
        }
        return score
    }

    internal fun parseDatesFromText(
        text: String,
        nearKeyword: Boolean = false,
        today: LocalDate = LocalDate.now()
    ): List<Pair<LocalDate, String>> {
        val found = mutableListOf<Pair<LocalDate, String>>()

        // 1. Format ISO: yyyy-MM-dd
        NUMERIC_ISO_REGEX.findAll(text).forEach { m ->
            val y = repairDigits(m.groupValues[1])?.toIntOrNull()
            val mo = repairDigits(m.groupValues[2])?.toIntOrNull()
            val d = repairDigits(m.groupValues[3])?.toIntOrNull()
            buildValidDate(y, mo, d)?.let { found.add(it to m.value.trim()) }
        }

        // 2. Format nama bulan: 28 Nov 2026 / 28hb Ogos 26
        NAMED_MONTH_REGEX.findAll(text).forEach { m ->
            val d = repairDigits(m.groupValues[1])?.toIntOrNull()
            val monthKey = m.groupValues[2].lowercase(Locale.ENGLISH).trimEnd('.')
            val mo = MONTH_MAP[monthKey]
            val y = normalizeYear(repairDigits(m.groupValues[3])?.toIntOrNull())
            buildValidDate(y, mo, d)?.let { found.add(it to m.value.trim()) }
        }

        // 3. Format nombor Malaysia fleksibel (terima pemisah campuran /, -, ., |, (), ruang kosong)
        NUMERIC_DMY_FLEX_REGEX.findAll(text).forEach { m ->
            val part1 = repairDigits(m.groupValues[1])?.toIntOrNull()
            val part2 = repairDigits(m.groupValues[2])?.toIntOrNull()
            val y = normalizeYear(repairDigits(m.groupValues[3])?.toIntOrNull())

            val date = buildValidDate(y, part2, part1)
                ?: if (part1 != null && part2 != null && part1 in 1..12 && part2 in 13..31) {
                    buildValidDate(y, part1, part2)
                } else {
                    null
                }
            date?.let { found.add(it to m.value.trim()) }
        }

        // 4. Pemulihan garis miring '/' yang dibaca OCR sebagai '1'/'l'/'I'/'7' atau nombor rapat (cth: 2811112026, 281126)
        if (found.isEmpty()) {
            COMPACT_TOKEN_REGEX.findAll(text).forEach { m ->
                recoverSlashMisreadOrCompactDate(m.groupValues[1], today, nearKeyword)?.let { date ->
                    found.add(date to m.value.trim())
                }
            }
        }

        // 5. Tarikh pendek tanpa tahun (cth: "Tarikh: 28/11" atau "Tarikh: 28 Nov") — hanya jika dekat kata kunci
        if (found.isEmpty() && nearKeyword) {
            SHORT_DM_NAMED_REGEX.findAll(text).forEach { m ->
                val d = repairDigits(m.groupValues[1])?.toIntOrNull()
                val monthKey = m.groupValues[2].lowercase(Locale.ENGLISH).trimEnd('.')
                val mo = MONTH_MAP[monthKey]
                inferNearestYearDate(mo, d, today)?.let { found.add(it to m.value.trim()) }
            }
            if (found.isEmpty()) {
                SHORT_DM_NUMERIC_REGEX.findAll(text).forEach { m ->
                    val d = repairDigits(m.groupValues[1])?.toIntOrNull()
                    val mo = repairDigits(m.groupValues[2])?.toIntOrNull()
                    inferNearestYearDate(mo, d, today)?.let { found.add(it to m.value.trim()) }
                }
            }
        }

        return found.distinctBy { it.first }
    }

    /**
     * Memulihkan kes lazim tulisan tangan apabila garis miring '/' tersalah baca sebagai '1', 'l', 'I', atau '7'
     * (contoh: "28/11/2026" dibaca "2811112026", "28/11/26" dibaca "28111126" atau "28111/26")
     * serta format rapat ddMMyyyy / ddMMyy.
     * Hanya menerima tarikh dalam julat munasabah (±45 hari, atau ±365 hari jika dekat kata kunci)
     * supaya tidak pernah tersilap tangkap nombor telefon atau siri borang.
     */
    private fun recoverSlashMisreadOrCompactDate(
        rawToken: String,
        today: LocalDate,
        nearKeyword: Boolean
    ): LocalDate? {
        val cleaned = rawToken.trim()
        // Abaikan nombor telefon Malaysia (01X...)
        if (cleaned.startsWith("01") && cleaned.length >= 9) return null

        val digitsOnly = repairDigits(cleaned.filter { it !in "/\\-.,|() " }) ?: return null
        val maxAllowedDiff = if (nearKeyword) 180L else 45L
        val validMatches = mutableListOf<LocalDate>()

        // Kes A: Format rapat tepat 8 digit (ddMMyyyy) atau 6 digit (ddMMyy)
        if (digitsOnly.length == 8) {
            val d = digitsOnly.substring(0, 2).toIntOrNull()
            val mo = digitsOnly.substring(2, 4).toIntOrNull()
            val y = normalizeYear(digitsOnly.substring(4, 8).toIntOrNull())
            buildValidDate(y, mo, d)?.let { validMatches.add(it) }
        } else if (digitsOnly.length == 6 && nearKeyword) {
            val d = digitsOnly.substring(0, 2).toIntOrNull()
            val mo = digitsOnly.substring(2, 4).toIntOrNull()
            val y = normalizeYear(digitsOnly.substring(4, 6).toIntOrNull())
            buildValidDate(y, mo, d)?.let { validMatches.add(it) }
        }

        // Kes B: Cuba anggap 1 atau 2 aksara ('1' atau '7') sebagai pemisah '/' yang tersalah baca
        if (digitsOnly.length in 7..10) {
            val sepIndices = digitsOnly.indices.filter { idx ->
                idx in 1 until (digitsOnly.length - 2) && (digitsOnly[idx] == '1' || digitsOnly[idx] == '7')
            }
            for (i in sepIndices) {
                for (j in sepIndices) {
                    if (j <= i + 1) continue
                    val pDay = digitsOnly.substring(0, i)
                    val pMon = digitsOnly.substring(i + 1, j)
                    val pYear = digitsOnly.substring(j + 1)
                    if (pDay.length !in 1..2 || pMon.length !in 1..2 || pYear.length !in listOf(2, 4)) continue
                    val d = pDay.toIntOrNull()
                    val mo = pMon.toIntOrNull()
                    val y = normalizeYear(pYear.toIntOrNull())
                    buildValidDate(y, mo, d)?.let { validMatches.add(it) }
                }
            }
        }

        return validMatches
            .distinct()
            .filter { abs(ChronoUnit.DAYS.between(today, it)) <= maxAllowedDiff }
            .minByOrNull { abs(ChronoUnit.DAYS.between(today, it)) }
    }

    private fun inferNearestYearDate(month: Int?, day: Int?, today: LocalDate): LocalDate? {
        if (month == null || day == null || month !in 1..12 || day !in 1..31) return null
        val candidates = listOf(today.year - 1, today.year, today.year + 1)
            .mapNotNull { y -> buildValidDate(y, month, day) }
        return candidates.minByOrNull { abs(ChronoUnit.DAYS.between(today, it)) }
    }

    private fun repairDigits(raw: String): String? {
        if (raw.isBlank()) return null
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val mapped = when (ch) {
                in '0'..'9' -> ch
                'O', 'o', 'Q', 'D', 'U' -> '0'
                'l', 'I', 'i', '|', '!' -> '1'
                'Z', 'z' -> '2'
                'A' -> '4'
                'S', 's' -> '5'
                'G', 'b' -> '6'
                'T' -> '7'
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
