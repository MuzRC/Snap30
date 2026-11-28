package com.muz.snap30.updater

import com.muz.snap30.BuildConfig
import com.muz.snap30.data.AppErrorLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class RemoteUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val fileName: String,
    val apkUrl: String,
    val expectedSizeBytes: Long,
    val expectedSha256: String,
    val releaseNotes: String,
    val updatedAt: String
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val info: RemoteUpdateInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String, val currentCode: Int) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

sealed interface UpdateDownloadState {
    data object Idle : UpdateDownloadState
    data class Downloading(
        val versionName: String,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : UpdateDownloadState {
        val progressFraction: Float
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
    }
    data class Verifying(val versionName: String) : UpdateDownloadState
    data class ReadyToInstall(
        val versionName: String,
        val apkPath: String,
        val apkSizeBytes: Long
    ) : UpdateDownloadState
    data class Failed(val message: String) : UpdateDownloadState
}

object UpdateProgressBus {
    private val _state = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
    val state: StateFlow<UpdateDownloadState> = _state.asStateFlow()

    fun update(newState: UpdateDownloadState) {
        _state.value = newState
    }

    fun reset() {
        _state.value = UpdateDownloadState.Idle
    }
}

object UpdateChecker {

    suspend fun checkForUpdate(): UpdateCheckResult = withContext(Dispatchers.IO) {
        val currentCode = BuildConfig.VERSION_CODE
        val currentName = BuildConfig.VERSION_NAME

        var jsonErr: Throwable? = null
        var apiErr: Throwable? = null

        val remote = runCatching { fetchFromVersionJson() }
            .onFailure { jsonErr = it }
            .getOrNull()
            ?: runCatching { fetchFromGithubReleasesApi() }
                .onFailure { apiErr = it }
                .getOrNull()

        if (remote == null) {
            AppErrorLogger.logError(
                tag = "UPDATER",
                message = "Gagal menyemak kemaskini daripada version.json dan GitHub Releases API.",
                throwable = apiErr ?: jsonErr
            )
            return@withContext UpdateCheckResult.Error(
                "Tidak dapat menghubungi pelayan GitHub. Semak sambungan internet dan cuba lagi."
            )
        }

        val isNewer = when {
            remote.versionCode > 0 && currentCode > 0 -> remote.versionCode > currentCode
            else -> compareSemVer(remote.versionName, currentName) > 0
        }

        if (isNewer && remote.apkUrl.isNotBlank()) {
            UpdateCheckResult.UpdateAvailable(remote)
        } else {
            UpdateCheckResult.UpToDate(currentName, currentCode)
        }
    }

    private fun fetchFromVersionJson(): RemoteUpdateInfo {
        val bustUrl = "${BuildConfig.VERSION_JSON_URL}?t=${System.currentTimeMillis()}"
        val body = httpGetText(bustUrl)
        val obj = JSONObject(body)

        val verCode = obj.optInt("versionCode", 0)
        val verName = obj.optString("versionName", obj.optString("latestVersion", "")).trim()
        val apkUrl = obj.optString("apkUrl", obj.optString("downloadUrl", "")).trim()
        val fileName = obj.optString("fileName", "Snap30-v$verName-signed.apk").trim()
        val sizeBytes = obj.optLong("size", -1L)
        val sha256 = obj.optString("sha256", "").trim().lowercase()
        val notes = obj.optString("releaseNotes", "Kemaskini baharu Snap30 v$verName").trim()
        val updatedAt = obj.optString("updatedAt", "").trim()

        require(verName.isNotBlank() && apkUrl.isNotBlank()) { "Metadata version.json tidak lengkap." }

        return RemoteUpdateInfo(
            versionCode = verCode,
            versionName = verName,
            fileName = fileName,
            apkUrl = apkUrl,
            expectedSizeBytes = sizeBytes,
            expectedSha256 = sha256,
            releaseNotes = notes,
            updatedAt = updatedAt
        )
    }

    private fun fetchFromGithubReleasesApi(): RemoteUpdateInfo {
        val apiUrl = "https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest"
        val body = httpGetText(apiUrl)
        val obj = JSONObject(body)

        val tag = obj.optString("tag_name", "").removePrefix("v").trim()
        val notes = obj.optString("body", "Kemaskini baharu Snap30 v$tag").trim()
        val publishedAt = obj.optString("published_at", "").take(10)
        val assets = obj.optJSONArray("assets")

        var apkUrl = ""
        var fileName = "Snap30-v$tag-signed.apk"
        var sizeBytes = -1L

        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    fileName = name
                    apkUrl = asset.optString("browser_download_url", "")
                    sizeBytes = asset.optLong("size", -1L)
                    break
                }
            }
        }

        require(tag.isNotBlank() && apkUrl.isNotBlank()) { "Tiada aset APK ditemui pada GitHub Release." }

        return RemoteUpdateInfo(
            versionCode = 0,
            versionName = tag,
            fileName = fileName,
            apkUrl = apkUrl,
            expectedSizeBytes = sizeBytes,
            expectedSha256 = "",
            releaseNotes = notes,
            updatedAt = publishedAt
        )
    }

    private fun httpGetText(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Snap30-Android/${BuildConfig.VERSION_NAME}")
            useCaches = false
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            return BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun compareSemVer(a: String, b: String): Int {
        val pa = a.split(".").mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val pb = b.split(".").mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
