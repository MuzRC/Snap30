package com.muz.snap30.engine

import com.muz.snap30.data.ScanRepository
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

enum class DateCheckSeverity {
    GREEN_OK,      // Sah tarikh hari ini & slot masih kosong
    BLUE_CHOICE,   // Semalam / Gambar Awal & slot masih kosong (tawar simpan ikut tarikh borang)
    YELLOW_NOTICE, // Slot hari ini sudah isi / tarikh lama kosong / nda terbaca jelas
    RED_WARNING    // Slot tarikh tersebut (semalam / awal / lama) SUDAH ADA gambar — amaran semak borang!
}

data class DateSaveOption(
    val targetDate: LocalDate,
    val buttonLabel: String,
    val isOverwrite: Boolean,
    val isPrimary: Boolean
)

data class DateCheckEvaluation(
    val severity: DateCheckSeverity,
    val title: String,
    val message: String,
    val detectedDate: LocalDate?,
    val recommendedSaveDate: LocalDate,
    val existingConflictDate: LocalDate? = null,
    val existingConflictFile: File? = null,
    val isSuspiciousFarDate: Boolean = false,
    val saveOptions: List<DateSaveOption> = emptyList()
)

/**
 * Enjin logik semakan haribulan Snap30 (1 gambar 1 hari):
 * - Hari Ini (kosong / sudah isi)
 * - Semalam (kosong -> tawar simpan semalam; sudah isi -> amaran merah semak borang + jeling gambar)
 * - Gambar Awal / Tarikh Depan (kosong -> auto-tawar simpan ikut tarikh borang; sudah isi -> amaran merah)
 * - Tarikh Lama Lain & Tarikh Nda Terbaca
 */
object DateCheckLogic {

    private val shortFmt = DateTimeFormatter.ofPattern("dd/MM", Locale.ENGLISH)
    private val fullFmt = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ENGLISH)

    fun evaluate(
        detectedDate: LocalDate?,
        repository: ScanRepository,
        today: LocalDate = LocalDate.now()
    ): DateCheckEvaluation {
        val todayExists = repository.hasScanForDate(today)
        val todayShort = today.format(shortFmt)

        // 1. Kes: OCR nda dapat kesan tarikh dengan jelas
        if (detectedDate == null) {
            return DateCheckEvaluation(
                severity = DateCheckSeverity.YELLOW_NOTICE,
                title = "Tarikh tulisan tangan nda terbaca jelas",
                message = "Semak gambar pratonton di atas. Anda boleh Scan Semula atau simpan secara manual.",
                detectedDate = null,
                recommendedSaveDate = today,
                existingConflictDate = if (todayExists) today else null,
                existingConflictFile = if (todayExists) repository.getFileForDate(today) else null,
                saveOptions = listOf(
                    DateSaveOption(
                        targetDate = today,
                        buttonLabel = if (todayExists) "Ganti Hari Ini ($todayShort)" else "Simpan Hari Ini ($todayShort)",
                        isOverwrite = todayExists,
                        isPrimary = !todayExists
                    )
                )
            )
        }

        val yesterday = today.minusDays(1)
        val tomorrow = today.plusDays(1)
        val detectedShort = detectedDate.format(shortFmt)
        val detectedFull = detectedDate.format(fullFmt)
        val detectedExists = repository.hasScanForDate(detectedDate)
        val conflictFile = if (detectedExists) repository.getFileForDate(detectedDate) else null
        val diffDays = ChronoUnit.DAYS.between(today, detectedDate)

        // 2. Kes: Tarikh dikesan ialah HARI INI
        if (detectedDate == today) {
            return if (!todayExists) {
                DateCheckEvaluation(
                    severity = DateCheckSeverity.GREEN_OK,
                    title = "Tarikh Sah: $detectedFull",
                    message = "Haribulan borang sepadan dengan hari ini. Semak gambar & tekan Simpan.",
                    detectedDate = detectedDate,
                    recommendedSaveDate = today,
                    saveOptions = listOf(
                        DateSaveOption(
                            targetDate = today,
                            buttonLabel = "Simpan ($todayShort)",
                            isOverwrite = false,
                            isPrimary = true
                        )
                    )
                )
            } else {
                DateCheckEvaluation(
                    severity = DateCheckSeverity.YELLOW_NOTICE,
                    title = "Rekod hari ini ($detectedShort) sudah ada",
                    message = "Anda sudah menyimpan gambar untuk hari ini. Mau ganti (Overwrite) dengan gambar baharu?",
                    detectedDate = detectedDate,
                    recommendedSaveDate = today,
                    existingConflictDate = today,
                    existingConflictFile = conflictFile,
                    saveOptions = listOf(
                        DateSaveOption(
                            targetDate = today,
                            buttonLabel = "Ganti (Overwrite) $todayShort",
                            isOverwrite = true,
                            isPrimary = true
                        )
                    )
                )
            }
        }

        // 3. Kes: GAMBAR AWAL (Tarikh Depan: esok atau hari akan datang)
        if (detectedDate.isAfter(today)) {
            val relativeLabel = if (detectedDate == tomorrow) "Esok" else "+$diffDays hari"
            val isFarFuture = diffDays > 7L

            return if (!detectedExists) {
                val farWarning = if (isFarFuture) {
                    " Nota: Tarikh ini agak jauh ke hadapan — pastikan tiada salah baca atau silap tulis bulan/tahun."
                } else {
                    " Peringatan pagi esok akan auto-senyap jika tarikh esok sudah diisi."
                }
                DateCheckEvaluation(
                    severity = if (isFarFuture) DateCheckSeverity.YELLOW_NOTICE else DateCheckSeverity.BLUE_CHOICE,
                    title = "Gambar Awal: $detectedFull ($relativeLabel)",
                    message = "Slot $detectedShort masih kosong. Mahu simpan ikut tarikh borang?$farWarning",
                    detectedDate = detectedDate,
                    recommendedSaveDate = detectedDate,
                    isSuspiciousFarDate = isFarFuture,
                    saveOptions = listOf(
                        DateSaveOption(
                            targetDate = detectedDate,
                            buttonLabel = "Simpan Ikut Borang ($detectedShort)",
                            isOverwrite = false,
                            isPrimary = !isFarFuture
                        ),
                        DateSaveOption(
                            targetDate = today,
                            buttonLabel = if (todayExists) "Ganti Hari Ini ($todayShort)" else "Simpan Hari Ini ($todayShort)",
                            isOverwrite = todayExists,
                            isPrimary = false
                        )
                    )
                )
            } else {
                DateCheckEvaluation(
                    severity = DateCheckSeverity.RED_WARNING,
                    title = "Tarikh $detectedFull ($relativeLabel) sudah ada gambar!",
                    message = "Sila semak semula borang — mana tau ada kesilapan menulis haribulan.",
                    detectedDate = detectedDate,
                    recommendedSaveDate = detectedDate,
                    existingConflictDate = detectedDate,
                    existingConflictFile = conflictFile,
                    isSuspiciousFarDate = isFarFuture,
                    saveOptions = listOf(
                        DateSaveOption(
                            targetDate = detectedDate,
                            buttonLabel = "Ganti $detectedShort",
                            isOverwrite = true,
                            isPrimary = false
                        ),
                        DateSaveOption(
                            targetDate = today,
                            buttonLabel = if (todayExists) "Ganti Hari Ini ($todayShort)" else "Simpan Hari Ini ($todayShort)",
                            isOverwrite = todayExists,
                            isPrimary = false
                        )
                    )
                )
            }
        }

        // 4. Kes: Tarikh SEMALAM
        if (detectedDate == yesterday) {
            return if (!detectedExists) {
                DateCheckEvaluation(
                    severity = DateCheckSeverity.BLUE_CHOICE,
                    title = "Tarikh Semalam ($detectedShort) — Slot Kosong",
                    message = "Gambar semalam belum ada. Pilih sama ada mahu simpan ikut tarikh semalam atau hari ini.",
                    detectedDate = detectedDate,
                    recommendedSaveDate = yesterday,
                    saveOptions = listOf(
                        DateSaveOption(
                            targetDate = yesterday,
                            buttonLabel = "Simpan Semalam ($detectedShort)",
                            isOverwrite = false,
                            isPrimary = true
                        ),
                        DateSaveOption(
                            targetDate = today,
                            buttonLabel = if (todayExists) "Ganti Hari Ini ($todayShort)" else "Simpan Hari Ini ($todayShort)",
                            isOverwrite = todayExists,
                            isPrimary = false
                        )
                    )
                )
            } else {
                DateCheckEvaluation(
                    severity = DateCheckSeverity.RED_WARNING,
                    title = "Semalam ($detectedShort) sudah ada gambar!",
                    message = "Sila semak semula borang — mana tau ada kesilapan menulis haribulan dalam borang.",
                    detectedDate = detectedDate,
                    recommendedSaveDate = yesterday,
                    existingConflictDate = yesterday,
                    existingConflictFile = conflictFile,
                    saveOptions = listOf(
                        DateSaveOption(
                            targetDate = yesterday,
                            buttonLabel = "Ganti Semalam ($detectedShort)",
                            isOverwrite = true,
                            isPrimary = false
                        ),
                        DateSaveOption(
                            targetDate = today,
                            buttonLabel = if (todayExists) "Ganti Hari Ini ($todayShort)" else "Simpan Hari Ini ($todayShort)",
                            isOverwrite = todayExists,
                            isPrimary = false
                        )
                    )
                )
            }
        }

        // 5. Kes: Tarikh LAMA LAIN (lebih awal daripada semalam)
        val isFarPast = diffDays < -60L
        return if (!detectedExists) {
            DateCheckEvaluation(
                severity = DateCheckSeverity.YELLOW_NOTICE,
                title = "Tarikh borang ($detectedFull) berbeza",
                message = "Slot $detectedShort masih kosong. Sila sahkan tiada salah tulis sebelum simpan ke tarikh ini.",
                detectedDate = detectedDate,
                recommendedSaveDate = detectedDate,
                isSuspiciousFarDate = isFarPast,
                saveOptions = listOf(
                    DateSaveOption(
                        targetDate = detectedDate,
                        buttonLabel = "Simpan Tarikh Borang ($detectedShort)",
                        isOverwrite = false,
                        isPrimary = false
                    ),
                    DateSaveOption(
                        targetDate = today,
                        buttonLabel = if (todayExists) "Ganti Hari Ini ($todayShort)" else "Simpan Hari Ini ($todayShort)",
                        isOverwrite = todayExists,
                        isPrimary = false
                    )
                )
            )
        } else {
            DateCheckEvaluation(
                severity = DateCheckSeverity.RED_WARNING,
                title = "Tarikh $detectedFull sudah ada gambar!",
                message = "Haribulan borang berbeza dan slotnya sudah berisi. Sila semak semula borang.",
                detectedDate = detectedDate,
                recommendedSaveDate = detectedDate,
                existingConflictDate = detectedDate,
                existingConflictFile = conflictFile,
                isSuspiciousFarDate = isFarPast,
                saveOptions = listOf(
                    DateSaveOption(
                        targetDate = detectedDate,
                        buttonLabel = "Ganti $detectedShort",
                        isOverwrite = true,
                        isPrimary = false
                    ),
                    DateSaveOption(
                        targetDate = today,
                        buttonLabel = if (todayExists) "Ganti Hari Ini ($todayShort)" else "Simpan Hari Ini ($todayShort)",
                        isOverwrite = todayExists,
                        isPrimary = false
                    )
                )
            )
        }
    }

    /**
     * Semakan pantas apabila pengguna memilih tarikh secara manual pada skrin pratonton.
     */
    fun evaluateManualSelection(
        selectedDate: LocalDate,
        repository: ScanRepository,
        today: LocalDate = LocalDate.now()
    ): DateCheckEvaluation {
        val exists = repository.hasScanForDate(selectedDate)
        val full = selectedDate.format(fullFmt)
        val short = selectedDate.format(shortFmt)
        return if (!exists) {
            val tag = when {
                selectedDate == today -> "Hari Ini"
                selectedDate.isAfter(today) -> "Gambar Awal"
                selectedDate == today.minusDays(1) -> "Semalam"
                else -> "Tarikh Manual"
            }
            DateCheckEvaluation(
                severity = DateCheckSeverity.BLUE_CHOICE,
                title = "$tag dipilih: $full",
                message = "Slot $short masih kosong dan sedia untuk disimpan.",
                detectedDate = selectedDate,
                recommendedSaveDate = selectedDate,
                saveOptions = listOf(
                    DateSaveOption(
                        targetDate = selectedDate,
                        buttonLabel = "Simpan ($short)",
                        isOverwrite = false,
                        isPrimary = true
                    )
                )
            )
        } else {
            DateCheckEvaluation(
                severity = DateCheckSeverity.RED_WARNING,
                title = "Slot $full sudah ada gambar!",
                message = "Anda boleh jeling gambar sedia ada atau ganti (Overwrite) dengan gambar baharu.",
                detectedDate = selectedDate,
                recommendedSaveDate = selectedDate,
                existingConflictDate = selectedDate,
                existingConflictFile = repository.getFileForDate(selectedDate),
                saveOptions = listOf(
                    DateSaveOption(
                        targetDate = selectedDate,
                        buttonLabel = "Ganti (Overwrite) $short",
                        isOverwrite = true,
                        isPrimary = true
                    )
                )
            )
        }
    }
}
