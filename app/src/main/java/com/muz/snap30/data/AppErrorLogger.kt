package com.muz.snap30.data

import android.content.Context
import android.os.Build
import com.muz.snap30.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ErrorLogSnapshot(
    val entriesNewestFirst: List<String>,
    val rawTextNewestFirst: String,
    val entryCount: Int,
    val fileSizeBytes: Long
)

/**
 * Sistem log ralat tempatan (100% offline & private dalam filesDir/logs/).
 * - Merekod semua ralat terkawal (OCR, Scan, Compress, Storan, Reminder, Updater, UI)
 * - Memasang Global UncaughtExceptionHandler untuk menangkap crash yang tidak dijangka
 * - Auto-potong fail jika melebihi 512 KB supaya storan kekal ringan
 */
object AppErrorLogger {

    private const val LOG_DIR_NAME = "logs"
    private const val LOG_FILE_NAME = "snap30_error_log.txt"
    private const val ENTRY_DELIMITER = "\n---SNAP30_LOG_ENTRY---\n"
    private const val MAX_LOG_BYTES = 512 * 1024L
    private const val TRIM_KEEP_BYTES = 320 * 1024

    private val lock = Any()
    private val timeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.ENGLISH)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var uncaughtInstalled = false

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        installUncaughtExceptionHandler()
    }

    private fun installUncaughtExceptionHandler() {
        synchronized(lock) {
            if (uncaughtInstalled) return
            val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    writeEntry(
                        level = "CRASH",
                        tag = "UNCAUGHT:${thread.name}",
                        message = "Aplikasi terhenti secara tidak dijangka (Fatal Crash).",
                        throwable = throwable
                    )
                }
                previousHandler?.uncaughtException(thread, throwable)
            }
            uncaughtInstalled = true
        }
    }

    fun logError(tag: String, message: String, throwable: Throwable? = null) {
        writeEntry(level = "ERROR", tag = tag, message = message, throwable = throwable)
    }

    fun logWarn(tag: String, message: String, throwable: Throwable? = null) {
        writeEntry(level = "WARN", tag = tag, message = message, throwable = throwable)
    }

    private fun writeEntry(
        level: String,
        tag: String,
        message: String,
        throwable: Throwable?
    ) {
        val ctx = appContext ?: return
        synchronized(lock) {
            runCatching {
                val logFile = getLogFile(ctx)
                val timestamp = LocalDateTime.now().format(timeFmt)
                val sb = StringBuilder()
                sb.append("[$timestamp] [$level] [$tag]\n")
                sb.append("Mesej: ").append(message.trim().ifBlank { "-" }).append('\n')
                sb.append("App: v").append(BuildConfig.VERSION_NAME)
                    .append(" (Build ").append(BuildConfig.VERSION_CODE).append(")")
                    .append(" | Android ").append(Build.VERSION.RELEASE)
                    .append(" (API ").append(Build.VERSION.SDK_INT).append(")")
                    .append(" | ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                    .append('\n')

                if (throwable != null) {
                    val sw = StringWriter()
                    throwable.printStackTrace(PrintWriter(sw))
                    val trace = sw.toString().trim()
                    val clipped = if (trace.length > 4000) {
                        trace.take(4000) + "\n... (dipendekkan)"
                    } else {
                        trace
                    }
                    sb.append("Butiran:\n").append(clipped).append('\n')
                }

                val entryBlock = sb.toString().trimEnd() + ENTRY_DELIMITER
                FileOutputStream(logFile, true).use { fos ->
                    fos.write(entryBlock.toByteArray(Charsets.UTF_8))
                    fos.flush()
                }

                trimIfOversized(logFile)
            }
        }
    }

    fun readSnapshot(): ErrorLogSnapshot {
        val ctx = appContext ?: return ErrorLogSnapshot(emptyList(), "", 0, 0L)
        return synchronized(lock) {
            val logFile = getLogFile(ctx)
            if (!logFile.exists() || logFile.length() == 0L) {
                return@synchronized ErrorLogSnapshot(emptyList(), "", 0, 0L)
            }

            val raw = runCatching { logFile.readText(Charsets.UTF_8) }.getOrDefault("")
            val entries = raw
                .split(ENTRY_DELIMITER)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .asReversed() // Terkini di bahagian paling atas

            val formatted = entries.joinToString("\n\n----------------------------------------\n\n")
            ErrorLogSnapshot(
                entriesNewestFirst = entries,
                rawTextNewestFirst = formatted,
                entryCount = entries.size,
                fileSizeBytes = logFile.length()
            )
        }
    }

    fun clearLogs(): Boolean {
        val ctx = appContext ?: return false
        return synchronized(lock) {
            val logFile = getLogFile(ctx)
            if (!logFile.exists()) true else runCatching { logFile.delete() }.getOrDefault(false)
        }
    }

    /**
     * Hasilkan fail .txt bersih dalam cache exports/ supaya sedia dikongsi melalui FileProvider.
     */
    fun exportToReadableTextFile(targetFile: File): File {
        val snapshot = readSnapshot()
        targetFile.parentFile?.mkdirs()

        val header = buildString {
            appendLine("=== SNAP30 ERROR LOG ===")
            appendLine("Versi App : v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})")
            appendLine("Peranti   : ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android   : ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Dijana    : ${LocalDateTime.now().format(timeFmt)}")
            appendLine("Jumlah Log: ${snapshot.entryCount}")
            appendLine("========================================")
            appendLine()
            if (snapshot.rawTextNewestFirst.isBlank()) {
                appendLine("(Tiada ralat direkodkan)")
            } else {
                appendLine(snapshot.rawTextNewestFirst)
            }
        }

        targetFile.writeText(header, Charsets.UTF_8)
        return targetFile
    }

    private fun getLogFile(context: Context): File {
        val dir = File(context.filesDir, LOG_DIR_NAME).apply { mkdirs() }
        return File(dir, LOG_FILE_NAME)
    }

    private fun trimIfOversized(logFile: File) {
        if (logFile.length() <= MAX_LOG_BYTES) return
        runCatching {
            val text = logFile.readText(Charsets.UTF_8)
            val entries = text.split(ENTRY_DELIMITER).filter { it.isNotBlank() }
            val kept = ArrayDeque<String>()
            var total = 0
            for (i in entries.indices.reversed()) {
                val item = entries[i]
                val itemBytes = item.toByteArray(Charsets.UTF_8).size + ENTRY_DELIMITER.length
                if (total + itemBytes > TRIM_KEEP_BYTES && kept.isNotEmpty()) break
                kept.addFirst(item)
                total += itemBytes
            }
            val rewritten = kept.joinToString(ENTRY_DELIMITER) + ENTRY_DELIMITER
            logFile.writeText(rewritten, Charsets.UTF_8)
        }
    }
}
