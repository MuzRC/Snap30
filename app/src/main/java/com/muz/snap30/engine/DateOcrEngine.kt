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

data class DateOcrResult(
    val detectedDate: LocalDate?,
    val rawMatchedText: String?,
    val allDetectedDates: List<LocalDate>,
    val dateCropBitmap: Bitmap?,
    val fullRecognizedText: String,
    val isNearKeyword: Boolean,
    val detectedRotationDegrees: Int = 0
)

/**
 * Enjin OCR Tulisan Tangan Auto-Orientasi 4-Arah (100% offline, ML Kit Text Recognition):
 * - Menyemak 4 orientasi automatik (0°, 90°, 270°, 180°) supaya borang melintang/mengiring
 *   yang ditangkap menegak tetap dibaca dengan tepat tanpa perlu pusing manual dahulu.
 * - Berhenti serta-merta sebaik menjumpai padanan tarikh kukuh (pantas untuk borang biasa).
 * - Jika tulisan tangan halus belum dikesan pada imej asal, enjin memilih orientasi terbaik
 *   dan menjalankan laluan dakwat gelap + zum 2x pada orientasi tegak tersebut.
 * - Keratan zoom tarikh sentiasa dipotong dalam keadaan TEGAK untuk mudah disemak mata pengguna.
 */
object DateOcrEngine {

    private data class Candidate(
        val date: LocalDate,
        val rawText: String,
        val boundingBox: Rect?,
        val score: Int,
        val nearKeyword: Boolean,
        val rotationDegrees: Int
    )

    private data class VisualLine(
        val text: String,
        val box: Rect?,
        val blockHasKeyword: Boolean
    )

    private data class OrientationProbe(
        val rotationDegrees: Int,
        val rawText: String,
        val textQualityScore: Int,
        val candidates: List<Candidate>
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

    // Corak 3: Fleksibel dd/MM/yyyy, dd/MM/yy, dd-MM 26, dd | MM | 2026, dd)MM)26
    // Kecualikan ':' supaya jam 08:11:26 tidak pernah dianggap tarikh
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

    // Corak 5: Token angka rapat / garis miring tersalah baca jadi 1/l/I/7 (cth: 28111126, 2811112026)
    private val COMPACT_TOKEN_REGEX = Regex(
        """(?<!\d)([0-9OolI|!ZzSB/\\\-.,]{6,12})(?!\d)"""
    )

    suspend fun detectDate(
        sourceBitmap: Bitmap,
        today: LocalDate = LocalDate.now()
    ): DateOcrResult = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val probes = mutableListOf<OrientationProbe>()
        val orientationsToTry = listOf(0, 90, 270, 180)

        try {
            // === FASA A: Imbas imej asal pada 4 orientasi (berhenti awal jika jumpa tarikh kukuh) ===
            for (deg in orientationsToTry) {
                val orientedBmp = if (deg == 0) sourceBitmap else ImageCompressor.rotateBitmap(sourceBitmap, deg)
                try {
                    val visionText = runCatching {
                        recognizer.process(InputImage.fromBitmap(orientedBmp, 0)).await()
                    }.onFailure { err ->
                        AppErrorLogger.logWarn("OCR", "Laluan orientasi ${deg}° gagal.", err)
                    }.getOrNull()

                    if (visionText != null) {
                        val cands = extractCandidates(
                            visionText = visionText,
                            sourceWidth = orientedBmp.width,
                            sourceHeight = orientedBmp.height,
                            coordScaleX = 1f,
                            coordScaleY = 1f,
                            yOffsetPx = 0,
                            rotationDegrees = deg,
                            today = today
                        )
                        val qualityScore = scoreRecognizedTextQuality(visionText.text)
                        probes.add(
                            OrientationProbe(
                                rotationDegrees = deg,
                                rawText = visionText.text.trim(),
                                textQualityScore = qualityScore,
                                candidates = cands
                            )
                        )

                        // Jika sudah jumpa tarikh yang kukuh & munasabah (contoh 28/11/26 pada 90°), terus berhenti!
                        if (hasStrongRecentMatch(cands, today)) {
                            val best = chooseBestCandidate(cands, today)!!
                            val crop = best.boundingBox?.let { cropDateRegion(orientedBmp, it) }
                            return@withContext DateOcrResult(
                                detectedDate = best.date,
                                rawMatchedText = best.rawText,
                                allDetectedDates = cands.map { it.date }.distinct(),
                                dateCropBitmap = crop,
                                fullRecognizedText = "[Orientasi OCR: ${deg}°]\n${visionText.text.trim()}",
                                isNearKeyword = best.nearKeyword,
                                detectedRotationDegrees = deg
                            )
                        }
                    }
                } finally {
                    if (orientedBmp !== sourceBitmap) {
                        orientedBmp.recycle()
                    }
                }
            }

            // === FASA B: Jika ada calon tarikh dari mana-mana orientasi (walaupun bukan hari ini/semalam/esok) ===
            val allPhaseACandidates = probes.flatMap { it.candidates }
            val bestOrientationDeg = when {
                allPhaseACandidates.isNotEmpty() ->
                    chooseBestCandidate(allPhaseACandidates, today)?.rotationDegrees ?: 0
                else ->
                    probes.maxByOrNull { it.textQualityScore }?.rotationDegrees ?: 0
            }

            // === FASA C: Laluan Dakwat Gelap + Zum 2x pada orientasi dokumen yang paling tegak ===
            val uprightBmp = if (bestOrientationDeg == 0) {
                sourceBitmap
            } else {
                ImageCompressor.rotateBitmap(sourceBitmap, bestOrientationDeg)
            }

            try {
                val boostedCandidates = mutableListOf<Candidate>()
                boostedCandidates.addAll(
                    probes.firstOrNull { it.rotationDegrees == bestOrientationDeg }?.candidates.orEmpty()
                )
                val extraTexts = LinkedHashSet<String>()
                probes.firstOrNull { it.rotationDegrees == bestOrientationDeg }?.rawText
                    ?.takeIf { it.isNotBlank() }
                    ?.let { extraTexts.add(it) }

                if (boostedCandidates.isEmpty() || !hasStrongRecentMatch(boostedCandidates, today)) {
                    // C1: Penapis dakwat gelap (termasuk pen biru) penuh
                    val darkFull = ImageCompressor.createOcrDarkInkBitmap(uprightBmp, maxDimensionPx = 2200)
                    try {
                        val sx = uprightBmp.width.toFloat() / darkFull.width.coerceAtLeast(1).toFloat()
                        val sy = uprightBmp.height.toFloat() / darkFull.height.coerceAtLeast(1).toFloat()
                        val darkText = runCatching {
                            recognizer.process(InputImage.fromBitmap(darkFull, 0)).await()
                        }.getOrNull()

                        if (darkText != null) {
                            if (darkText.text.isNotBlank()) extraTexts.add(darkText.text.trim())
                            boostedCandidates.addAll(
                                extractCandidates(
                                    visionText = darkText,
                                    sourceWidth = uprightBmp.width,
                                    sourceHeight = uprightBmp.height,
                                    coordScaleX = sx,
                                    coordScaleY = sy,
                                    yOffsetPx = 0,
                                    rotationDegrees = bestOrientationDeg,
                                    today = today
                                )
                            )
                        }
                    } finally {
                        darkFull.recycle()
                    }
                }

                // C2: Jika masih kosong, zum 2x jalur atas (0%-50%) dan jalur bawah (45%-100%)
                if (boostedCandidates.isEmpty()) {
                    val bands = listOf(0f to 0.52f, 0.48f to 1f)
                    for ((topF, botF) in bands) {
                        val (bandBmp, yOff) = ImageCompressor.createUpscaledBandBitmap(
                            sourceBitmap = uprightBmp,
                            topFraction = topF,
                            bottomFraction = botF,
                            targetWidthPx = 2200
                        )
                        try {
                            val darkBand = ImageCompressor.createOcrDarkInkBitmap(bandBmp, maxDimensionPx = 2400)
                            try {
                                val origBandH = (uprightBmp.height * (botF - topF)).coerceAtLeast(1f)
                                val sx = uprightBmp.width.toFloat() / darkBand.width.coerceAtLeast(1).toFloat()
                                val sy = origBandH / darkBand.height.coerceAtLeast(1).toFloat()
                                val bandText = runCatching {
                                    recognizer.process(InputImage.fromBitmap(darkBand, 0)).await()
                                }.getOrNull()

                                if (bandText != null) {
                                    if (bandText.text.isNotBlank()) extraTexts.add(bandText.text.trim())
                                    boostedCandidates.addAll(
                                        extractCandidates(
                                            visionText = bandText,
                                            sourceWidth = uprightBmp.width,
                                            sourceHeight = uprightBmp.height,
                                            coordScaleX = sx,
                                            coordScaleY = sy,
                                            yOffsetPx = yOff,
                                            rotationDegrees = bestOrientationDeg,
                                            today = today
                                        )
                                    )
                                }
                            } finally {
                                darkBand.recycle()
                            }
                        } finally {
                            bandBmp.recycle()
                        }
                        if (boostedCandidates.isNotEmpty()) break
                    }
                }

                val combinedCandidates = (boostedCandidates + allPhaseACandidates)
                val best = chooseBestCandidate(combinedCandidates, today)
                val crop = if (best != null && best.rotationDegrees == bestOrientationDeg) {
                    best.boundingBox?.let { cropDateRegion(uprightBmp, it) }
                } else if (best != null) {
                    val bestOrientBmp = if (best.rotationDegrees == 0) {
                        sourceBitmap
                    } else {
                        ImageCompressor.rotateBitmap(sourceBitmap, best.rotationDegrees)
                    }
                    try {
                        best.boundingBox?.let { cropDateRegion(bestOrientBmp, it) }
                    } finally {
                        if (bestOrientBmp !== sourceBitmap) bestOrientBmp.recycle()
                    }
                } else {
                    null
                }

                val finalText = buildString {
                    append("[Orientasi OCR terbaik: ${bestOrientationDeg}°]\n")
                    append(extraTexts.joinToString("\n---\n"))
                }.trim()

                if (extraTexts.isEmpty()) {
                    AppErrorLogger.logWarn(
                        "OCR",
                        "ML Kit memulangkan teks kosong pada semua 4 orientasi (${sourceBitmap.width}x${sourceBitmap.height}px)."
                    )
                }

                DateOcrResult(
                    detectedDate = best?.date,
                    rawMatchedText = best?.rawText,
                    allDetectedDates = combinedCandidates.map { it.date }.distinct(),
                    dateCropBitmap = crop,
                    fullRecognizedText = finalText,
                    isNearKeyword = best?.nearKeyword ?: false,
                    detectedRotationDegrees = best?.rotationDegrees ?: bestOrientationDeg
                )
            } finally {
                if (uprightBmp !== sourceBitmap) {
                    uprightBmp.recycle()
                }
            }
        } catch (e: Exception) {
            AppErrorLogger.logError("OCR", "Gagal menjalankan OCR tarikh pada imej dokumen.", e)
            DateOcrResult(
                detectedDate = null,
                rawMatchedText = null,
                allDetectedDates = emptyList(),
                dateCropBitmap = null,
                fullRecognizedText = "",
                isNearKeyword = false,
                detectedRotationDegrees = 0
            )
        } finally {
            runCatching { recognizer.close() }
        }
    }

    private fun scoreRecognizedTextQuality(rawText: String): Int {
        if (rawText.isBlank()) return 0
        val lower = rawText.lowercase(Locale.ENGLISH)
        val alphaNumCount = rawText.count { it.isLetterOrDigit() }
        val wordCount = rawText.split(Regex("\\s+")).count { it.length >= 3 }
        var bonus = 0
        for (kw in DATE_KEYWORDS) {
            if (lower.contains(kw)) bonus += 80
        }
        return alphaNumCount + (wordCount * 8) + bonus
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
        rotationDegrees: Int,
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
                    rotationDegrees = rotationDegrees,
                    today = today,
                    out = results
                )
            }

            if (block.lines.size >= 2 && blockTextJoined.length >= 5) {
                val inTopZone = blockBox != null && blockBox.top <= topZoneLimit
                collectParsedCandidates(
                    text = blockTextJoined,
                    box = blockBox,
                    nearKeyword = blockHasKeyword,
                    lineHasKeyword = blockHasKeyword,
                    inTopZone = inTopZone,
                    rotationDegrees = rotationDegrees,
                    today = today,
                    out = results
                )
            }
        }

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
                rotationDegrees = rotationDegrees,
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
            val lineH = b.height().coerceAtLeast(16)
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
        rotationDegrees: Int,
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
                    nearKeyword = nearKeyword,
                    rotationDegrees = rotationDegrees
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

        // Jika tarikh yang sama muncul berkali-kali atas borang (contohnya dalam jadual 3 baris + ruang tandatangan),
        // tambah bonus kekerapan supaya tarikh dominan menang mengatasi salah baca tunggal.
        val frequencyByDate = candidates.groupingBy { it.date }.eachCount()
        return candidates.maxByOrNull { c ->
            c.score + ((frequencyByDate[c.date] ?: 1) - 1) * 25
        }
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
        if (inTopZone) score += 25

        val dayDiff = abs(ChronoUnit.DAYS.between(today, date))
        score += when {
            dayDiff == 0L -> 125
            dayDiff == 1L -> 75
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

        NUMERIC_ISO_REGEX.findAll(text).forEach { m ->
            val y = repairDigits(m.groupValues[1])?.toIntOrNull()
            val mo = repairDigits(m.groupValues[2])?.toIntOrNull()
            val d = repairDigits(m.groupValues[3])?.toIntOrNull()
            buildValidDate(y, mo, d)?.let { found.add(it to m.value.trim()) }
        }

        NAMED_MONTH_REGEX.findAll(text).forEach { m ->
            val d = repairDigits(m.groupValues[1])?.toIntOrNull()
            val monthKey = m.groupValues[2].lowercase(Locale.ENGLISH).trimEnd('.')
            val mo = MONTH_MAP[monthKey]
            val y = normalizeYear(repairDigits(m.groupValues[3])?.toIntOrNull())
            buildValidDate(y, mo, d)?.let { found.add(it to m.value.trim()) }
        }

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

        if (found.isEmpty()) {
            COMPACT_TOKEN_REGEX.findAll(text).forEach { m ->
                recoverSlashMisreadOrCompactDate(m.groupValues[1], today, nearKeyword)?.let { date ->
                    found.add(date to m.value.trim())
                }
            }
        }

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

    private fun recoverSlashMisreadOrCompactDate(
        rawToken: String,
        today: LocalDate,
        nearKeyword: Boolean
    ): LocalDate? {
        val cleaned = rawToken.trim()
        if (cleaned.startsWith("01") && cleaned.length >= 9) return null

        val digitsOnly = repairDigits(cleaned.filter { it !in "/\\-.,|() " }) ?: return null
        val maxAllowedDiff = if (nearKeyword) 180L else 45L
        val validMatches = mutableListOf<LocalDate>()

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
