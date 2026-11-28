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

/**
 * Pengurus Error Log 100% offline & private dalam filesDir/logs/error_log.txt.
 * - Tangkap ralat tidak terduga (crash) secara automatik melalui UncaughtExceptionHandler
 * - Rekod ralat operasi (OCR, scan, compress, simpanan, export, update)
 * - Had saiz automatik (maksimum ~256 KB) supaya storan tidak membengkak
 * - Sediakan fail .txt siap maklumat peranti & versi untuk dikongsi dari Tetapan
 */
object ErrorLogger {

    private const val LOG_DIR_NAME = "logs"
    private const val LOG_FILE_NAME = "error_log.txt"
    private const val MAX_LOG_BYTES = 256 * 1024L
    private const val KEEP_TAIL_BYTES = 180 * 1024

    private val lock = Any()
    private val timestampFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH)
    private val exportStampFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss", Locale.ENGLISH)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var crashHandlerInstalled = false

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        installCrashHandlerOnce()
    }

    private fun installCrashHandlerOnce() {
        if (crashHandlerInstalled) return
        synchronized(lock) {
            if (crashHandlerInstalled) return
            val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    logError(
                        tag = "CRASH/${thread.name}",
                        message = "Ralat kritikal tidak dijangka (App terhenti)",
                        throwable = throwable
                    )
                }
                previousHandler?.uncaughtException(thread, throwable)
            }
            crashHandlerInstalled = true
        }
    }

    fun logError(tag: String, message: String, throwable: Throwable? = null) {
        appendEntry(level = "ERROR", tag = tag, message = message, throwable = throwable)
    }

    fun logWarn(tag: String, message: String, throwable: Throwable? = null) {
        appendEntry(level = "WARN", tag = tag, message = message, throwable = throwable)
    }

    private fun appendEntry(level: String, tag: String, message: String, throwable: Throwable?) {
        val ctx = appContext ?: return
        synchronized(lock) {
            runCatching {
                val file = getLogFile(ctx)
                file.parentFile?.mkdirs()

                val now = LocalDateTime.now().format(timestampFmt)
                val sb = StringBuilder()
                sb.append("[$now] [$level] [$tag] ")
                sb.appendLine(message.trim())

                if (throwable != null) {
                    val sw = StringWriter()
                    throwable.printStackTrace(PrintWriter(sw))
                    sb.appendLine(sw.toString().trimEnd())
                }
                sb.appendLine("----------------------------------------")

                FileOutputStream(file, true).use { fos ->
                    fos.write(sb.toString().toByteArray(Charsets.UTF_8))
                    fos.flush()
                }

                trimIfOversized(file)
            }
        }
    }

    fun readLogText(context: Context): String = synchronized(lock) {
        val file = getLogFile(context.applicationContext)
        if (!file.exists() || file.length() <= 0L) return ""
        return runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
    }

    fun getLogSizeBytes(context: Context): Long = synchronized(lock) {
        val file = getLogFile(context.applicationContext)
        if (file.exists() && file.isFile) file.length() else 0L
    }

    fun clearLog(context: Context): Boolean = synchronized(lock) {
        val file = getLogFile(context.applicationContext)
        if (!file.exists()) return true
        return runCatching { file.delete() }.getOrDefault(false)
    }

    /**
     * Hasilkan fail .txt lengkap (header peranti + versi + kandungan error log)
     * dalam cacheDir/exports/ supaya boleh terus dikongsi melalui FileProvider.
     */
    fun createShareableTxtFile(context: Context): File = synchronized(lock) {
        val ctx = context.applicationContext
        val exportDir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val stamp = LocalDateTime.now().format(exportStampFmt)
        val outFile = File(exportDir, "Snap30_ErrorLog_$stamp.txt")

        val body = readLogText(ctx)
        val header = buildString {
            appendLine("========================================")
            appendLine("Snap30 Error Log & Diagnostik")
            appendLine("========================================")
            appendLine("Versi App   : v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})")
            appendLine("Peranti     : ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android     : ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Dijana Pada : ${LocalDateTime.now().format(timestampFmt)}")
            appendLine("========================================")
            appendLine()
            if (body.isBlank()) {
                appendLine("Tiada ralat direkodkan setakat ini.")
            } else {
                append(body)
            }
        }

        outFile.writeText(header, Charsets.UTF_8)
        outFile
    }

    private fun getLogFile(context: Context): File {
        val dir = File(context.filesDir, LOG_DIR_NAME)
        return File(dir, LOG_FILE_NAME)
    }

    private fun trimIfOversized(file: File) {
        if (!file.exists() || file.length() <= MAX_LOG_BYTES) return
        runCatching {
            val allBytes = file.readBytes()
            if (allBytes.size <= KEEP_TAIL_BYTES) return
            val startIdx = (allBytes.size - KEEP_TAIL_BYTES).coerceAtLeast(0)
            var cleanStart = startIdx
            while (cleanStart < allBytes.size && allBytes[cleanStart] != '\n'.code.toByte()) {
                cleanStart++
            }
            if (cleanStart < allBytes.size) cleanStart++
            val trimmed = allBytes.copyOfRange(cleanStart.coerceAtMost(allBytes.size), allBytes.size)
            val prefix = "[Log lama dipendekkan automatik untuk jimat ruang]\n".toByteArray(Charsets.UTF_8)
            FileOutputStream(file, false).use { fos ->
                fos.write(prefix)
                fos.write(trimmed)
                fos.flush()
            }
        }
    }
}
