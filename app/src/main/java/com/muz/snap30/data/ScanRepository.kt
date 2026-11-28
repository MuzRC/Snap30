package com.muz.snap30.data

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Mengurus storan 100% private dalam filesDir/scans/ (1 fail tunggal YYYY-MM-DD.jpg sehari)
 * bersama fail metadata JSON ringan (scans_meta.json) dan sokongan Export ZIP.
 */
class ScanRepository(context: Context) {

    private val appContext = context.applicationContext
    private val scansDir: File = File(appContext.filesDir, SCANS_DIR_NAME).apply { mkdirs() }
    private val metaFile: File = File(appContext.filesDir, META_FILE_NAME)
    private val lock = Any()

    private val _recordsFlow = MutableStateFlow<List<ScanRecord>>(emptyList())
    val recordsFlow: StateFlow<List<ScanRecord>> = _recordsFlow.asStateFlow()

    init {
        reload()
    }

    fun getFileForDate(date: LocalDate): File {
        val iso = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
        return File(scansDir, "$iso.jpg")
    }

    fun getFileForRecord(record: ScanRecord): File = File(scansDir, record.fileName)

    fun hasScanForDate(date: LocalDate): Boolean {
        val f = getFileForDate(date)
        return f.exists() && f.isFile && f.length() > 0L
    }

    fun getRecord(date: LocalDate): ScanRecord? {
        val iso = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
        return _recordsFlow.value.firstOrNull { it.dateIso == iso }
    }

    /**
     * Baca metadata dan selaraskan dengan fail fizikal sebenar dalam folder private.
     * Menjamin tiada rekod hantu atau fail tercicir.
     */
    fun reload(): List<ScanRecord> = synchronized(lock) {
        if (!scansDir.exists()) scansDir.mkdirs()

        val metaMap = readMetaMap()
        val diskFiles = scansDir.listFiles { file ->
            file.isFile && file.name.endsWith(".jpg", ignoreCase = true) && file.length() > 0L
        }?.toList().orEmpty()

        val merged = mutableListOf<ScanRecord>()
        var needsMetaSave = false

        for (file in diskFiles) {
            val baseName = file.nameWithoutExtension
            val parsedDate = runCatching {
                LocalDate.parse(baseName, DateTimeFormatter.ISO_LOCAL_DATE)
            }.getOrNull() ?: continue

            val iso = parsedDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
            val existingMeta = metaMap[iso]

            if (existingMeta != null) {
                val synced = if (existingMeta.fileSizeBytes != file.length() || existingMeta.fileName != file.name) {
                    needsMetaSave = true
                    existingMeta.copy(fileName = file.name, fileSizeBytes = file.length())
                } else {
                    existingMeta
                }
                merged.add(synced)
            } else {
                needsMetaSave = true
                merged.add(
                    ScanRecord(
                        dateIso = iso,
                        fileName = file.name,
                        fileSizeBytes = file.length(),
                        savedAtMillis = file.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis(),
                        isPinned = false,
                        note = "",
                        filterUsed = ImageFilterMode.ASAL.name
                    )
                )
            }
        }

        if (metaMap.size != merged.size) {
            needsMetaSave = true
        }

        val sorted = merged.sortedByDescending { it.dateIso }
        if (needsMetaSave) {
            writeMetaList(sorted)
        }

        _recordsFlow.value = sorted
        sorted
    }

    /**
     * Simpan gambar mampat (JPEG) secara atomik ke slot tarikh berkenaan.
     */
    fun saveScanBytes(
        date: LocalDate,
        jpegBytes: ByteArray,
        note: String = "",
        filterUsed: ImageFilterMode = ImageFilterMode.ASAL,
        keepExistingPin: Boolean = true
    ): ScanRecord = synchronized(lock) {
        if (!scansDir.exists()) scansDir.mkdirs()

        val iso = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
        val targetFile = File(scansDir, "$iso.jpg")
        val tempFile = File(scansDir, "$iso.jpg.tmp")

        FileOutputStream(tempFile).use { fos ->
            fos.write(jpegBytes)
            fos.flush()
            fos.fd.sync()
        }

        if (targetFile.exists()) {
            targetFile.delete()
        }
        if (!tempFile.renameTo(targetFile)) {
            tempFile.copyTo(targetFile, overwrite = true)
            tempFile.delete()
        }

        val existing = _recordsFlow.value.firstOrNull { it.dateIso == iso }
        val cleanNote = note.trim().take(120)
        val record = ScanRecord(
            dateIso = iso,
            fileName = targetFile.name,
            fileSizeBytes = targetFile.length(),
            savedAtMillis = System.currentTimeMillis(),
            isPinned = if (keepExistingPin && existing != null) existing.isPinned else false,
            note = cleanNote,
            filterUsed = filterUsed.name
        )

        val updated = _recordsFlow.value
            .filterNot { it.dateIso == iso }
            .plus(record)
            .sortedByDescending { it.dateIso }

        writeMetaList(updated)
        _recordsFlow.value = updated
        record
    }

    fun togglePin(date: LocalDate): Boolean = synchronized(lock) {
        val iso = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
        var newState = false
        val updated = _recordsFlow.value.map { rec ->
            if (rec.dateIso == iso) {
                newState = !rec.isPinned
                rec.copy(isPinned = newState)
            } else {
                rec
            }
        }
        writeMetaList(updated)
        _recordsFlow.value = updated
        newState
    }

    fun updateNote(date: LocalDate, note: String) = synchronized(lock) {
        val iso = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
        val cleanNote = note.trim().take(120)
        val updated = _recordsFlow.value.map { rec ->
            if (rec.dateIso == iso) rec.copy(note = cleanNote) else rec
        }
        writeMetaList(updated)
        _recordsFlow.value = updated
    }

    fun deleteDates(dates: Collection<LocalDate>): Int = synchronized(lock) {
        if (dates.isEmpty()) return 0
        val isoSet = dates.map { it.format(DateTimeFormatter.ISO_LOCAL_DATE) }.toSet()
        var deletedCount = 0

        for (iso in isoSet) {
            val file = File(scansDir, "$iso.jpg")
            if (!file.exists() || file.delete()) {
                deletedCount++
            }
        }

        val updated = _recordsFlow.value.filterNot { it.dateIso in isoSet }
        writeMetaList(updated)
        _recordsFlow.value = updated
        deletedCount
    }

    fun getExpiredUnpinnedRecords(
        today: LocalDate = LocalDate.now(),
        retentionDays: Int = 30
    ): List<ScanRecord> {
        return _recordsFlow.value
            .filter { it.isExpired(today, retentionDays) }
            .sortedBy { it.dateIso }
    }

    fun getAdvanceRecords(today: LocalDate = LocalDate.now()): List<ScanRecord> {
        return _recordsFlow.value
            .filter { it.isAdvance(today) }
            .sortedBy { it.dateIso }
    }

    fun getSummary(
        today: LocalDate = LocalDate.now(),
        retentionDays: Int = 30
    ): StorageSummary {
        val all = _recordsFlow.value
        val activeStart = today.minusDays((retentionDays - 1).toLong())
        val activeCount = all.count { rec ->
            val d = rec.localDate
            !d.isBefore(activeStart) && !d.isAfter(today)
        }
        val expired = all.filter { it.isExpired(today, retentionDays) }
        val advance = all.count { it.isAdvance(today) }
        val pinned = all.count { it.isPinned }
        return StorageSummary(
            totalCount = all.size,
            active30DaysCount = activeCount,
            expiredUnpinnedCount = expired.size,
            advanceCount = advance,
            pinnedCount = pinned,
            totalBytes = all.sumOf { it.fileSizeBytes },
            expiredUnpinnedBytes = expired.sumOf { it.fileSizeBytes }
        )
    }

    /**
     * Eksport senarai tarikh pilihan (atau semua rekod) ke fail ZIP melalui SAF OutputStream.
     * Tiada kebenaran storan tambahan diperlukan.
     */
    fun exportToZip(dates: List<LocalDate>, outputStream: OutputStream): Int = synchronized(lock) {
        val isoSet = dates.map { it.format(DateTimeFormatter.ISO_LOCAL_DATE) }.toSet()
        val targets = _recordsFlow.value
            .filter { isoSet.isEmpty() || it.dateIso in isoSet }
            .sortedBy { it.dateIso }

        var count = 0
        ZipOutputStream(BufferedOutputStream(outputStream)).use { zos ->
            val buffer = ByteArray(16 * 1024)
            val indexLines = StringBuilder()
            indexLines.appendLine("Snap30 Arkib Dokumen")
            indexLines.appendLine("Jumlah fail: ${targets.size}")
            indexLines.appendLine("----------------------------------------")

            for (rec in targets) {
                val file = getFileForRecord(rec)
                if (!file.exists() || !file.isFile) continue

                zos.putNextEntry(ZipEntry(file.name))
                FileInputStream(file).use { fis ->
                    while (true) {
                        val read = fis.read(buffer)
                        if (read <= 0) break
                        zos.write(buffer, 0, read)
                    }
                }
                zos.closeEntry()
                count++

                val pinTag = if (rec.isPinned) " [PIN]" else ""
                val noteTag = if (rec.note.isNotBlank()) " - ${rec.note}" else ""
                indexLines.appendLine("${rec.dateIso} (${FormatUtils.formatFileSize(rec.fileSizeBytes)})$pinTag$noteTag")
            }

            if (count > 0) {
                zos.putNextEntry(ZipEntry("senarai_rekod.txt"))
                zos.write(indexLines.toString().toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        count
    }

    fun getShareUri(file: File): Uri {
        return FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            file
        )
    }

    fun getExportCacheDir(): File = File(appContext.cacheDir, "exports").apply { mkdirs() }

    fun getUpdateCacheDir(): File = File(appContext.cacheDir, "updates").apply { mkdirs() }

    fun clearTemporaryCache() {
        getExportCacheDir().listFiles()?.forEach { it.delete() }
    }

    private fun readMetaMap(): Map<String, ScanRecord> {
        if (!metaFile.exists()) return emptyMap()
        return runCatching {
            val raw = metaFile.readText(Charsets.UTF_8)
            if (raw.isBlank()) return emptyMap()
            val arr = JSONArray(raw)
            val map = LinkedHashMap<String, ScanRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val dateIso = obj.optString("dateIso", "")
                val fileName = obj.optString("fileName", "$dateIso.jpg")
                if (dateIso.isBlank()) continue
                map[dateIso] = ScanRecord(
                    dateIso = dateIso,
                    fileName = fileName,
                    fileSizeBytes = obj.optLong("fileSizeBytes", 0L),
                    savedAtMillis = obj.optLong("savedAtMillis", 0L),
                    isPinned = obj.optBoolean("isPinned", false),
                    note = obj.optString("note", ""),
                    filterUsed = obj.optString("filterUsed", ImageFilterMode.ASAL.name)
                )
            }
            map
        }.getOrDefault(emptyMap())
    }

    private fun writeMetaList(records: List<ScanRecord>) {
        val arr = JSONArray()
        for (rec in records) {
            val obj = JSONObject().apply {
                put("dateIso", rec.dateIso)
                put("fileName", rec.fileName)
                put("fileSizeBytes", rec.fileSizeBytes)
                put("savedAtMillis", rec.savedAtMillis)
                put("isPinned", rec.isPinned)
                put("note", rec.note)
                put("filterUsed", rec.filterUsed)
            }
            arr.put(obj)
        }
        val tmp = File(appContext.filesDir, "$META_FILE_NAME.tmp")
        tmp.writeText(arr.toString(2), Charsets.UTF_8)
        if (metaFile.exists()) metaFile.delete()
        if (!tmp.renameTo(metaFile)) {
            tmp.copyTo(metaFile, overwrite = true)
            tmp.delete()
        }
    }

    companion object {
        private const val SCANS_DIR_NAME = "scans"
        private const val META_FILE_NAME = "scans_meta.json"
    }
}
