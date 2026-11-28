package com.muz.snap30.data

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

enum class CompressQuality(
    val label: String,
    val maxDimensionPx: Int,
    val jpegQuality: Int,
    val approxSizeLabel: String
) {
    JIMAT(
        label = "Jimat",
        maxDimensionPx = 1400,
        jpegQuality = 68,
        approxSizeLabel = "~120 KB"
    ),
    SEIMBANG(
        label = "Seimbang",
        maxDimensionPx = 1800,
        jpegQuality = 78,
        approxSizeLabel = "~180 KB"
    ),
    TAJAM(
        label = "Tajam",
        maxDimensionPx = 2200,
        jpegQuality = 86,
        approxSizeLabel = "~300 KB"
    );

    companion object {
        fun fromName(name: String?): CompressQuality =
            entries.firstOrNull { it.name == name } ?: SEIMBANG
    }
}

enum class ImageFilterMode(val label: String) {
    ASAL("Asal"),
    JELAS("Jelas"),
    HITAM_PUTIH("Hitam Putih");

    companion object {
        fun fromName(name: String?): ImageFilterMode =
            entries.firstOrNull { it.name == name } ?: ASAL
    }
}

enum class AppThemeMode(val label: String) {
    SISTEM("Ikut Sistem"),
    GELAP("Gelap"),
    CERAH("Cerah");

    companion object {
        fun fromName(name: String?): AppThemeMode =
            entries.firstOrNull { it.name == name } ?: SISTEM
    }
}

data class ScanRecord(
    val dateIso: String,          // Format YYYY-MM-DD (unik: 1 gambar 1 hari)
    val fileName: String,         // Contoh: 2026-11-28.jpg
    val fileSizeBytes: Long,
    val savedAtMillis: Long,
    val isPinned: Boolean = false,
    val note: String = "",
    val filterUsed: String = ImageFilterMode.ASAL.name
) {
    val localDate: LocalDate
        get() = LocalDate.parse(dateIso, DateTimeFormatter.ISO_LOCAL_DATE)

    fun ageDaysFrom(today: LocalDate = LocalDate.now()): Long =
        ChronoUnit.DAYS.between(localDate, today)

    fun isAdvance(today: LocalDate = LocalDate.now()): Boolean =
        localDate.isAfter(today)

    fun isExpired(today: LocalDate = LocalDate.now(), retentionDays: Int = 30): Boolean =
        !isPinned && ageDaysFrom(today) >= retentionDays.toLong()

    fun formattedDisplayDate(): String =
        localDate.format(DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ENGLISH))

    fun formattedShortDate(): String =
        localDate.format(DateTimeFormatter.ofPattern("dd MMM", Locale("ms", "MY")))
}

data class StorageSummary(
    val totalCount: Int = 0,
    val active30DaysCount: Int = 0,
    val expiredUnpinnedCount: Int = 0,
    val advanceCount: Int = 0,
    val pinnedCount: Int = 0,
    val totalBytes: Long = 0L,
    val expiredUnpinnedBytes: Long = 0L
)

data class AppSettings(
    val compressQuality: CompressQuality = CompressQuality.SEIMBANG,
    val themeMode: AppThemeMode = AppThemeMode.SISTEM,
    val reminderEnabled: Boolean = true,
    val biometricLockEnabled: Boolean = false,
    val onboardingDone: Boolean = false,
    val retentionDays: Int = 30,
    val geminiApiKey: String = "",
    val autoAiFallbackEnabled: Boolean = true
) {
    val hasGeminiApiKey: Boolean
        get() = geminiApiKey.trim().length >= 16
}

object FormatUtils {
    /**
     * Format saiz fail menggunakan unit binari (1024) supaya 100% sepadan
     * dengan paparan saiz APK di GitHub Releases.
     */
    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        return when {
            bytes >= mb -> String.format(Locale.US, "%.2f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.1f KB", bytes / kb)
            else -> "$bytes B"
        }
    }
}
