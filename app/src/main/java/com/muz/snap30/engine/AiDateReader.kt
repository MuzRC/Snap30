package com.muz.snap30.engine

import android.graphics.Bitmap
import android.util.Base64
import com.muz.snap30.data.AppErrorLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlin.math.roundToInt

data class AiDateReadSuccess(
    val detectedDate: LocalDate?,
    val rawDateText: String?,
    val rotateClockwiseDegrees: Int,
    val confidence: String,
    val modelUsed: String,
    val rawSummary: String
)

sealed interface AiDateReadOutcome {
    data class Success(val data: AiDateReadSuccess) : AiDateReadOutcome
    data class Failure(val userMessage: String) : AiDateReadOutcome
}

sealed interface AiKeyTestResult {
    data class Ok(val modelUsed: String) : AiKeyTestResult
    data class Error(val message: String) : AiKeyTestResult
}

/**
 * Enjin sandaran AI hibrid menggunakan Google AI Studio (Gemini Developer API) secara langsung
 * melalui HttpURLConnection (0 KB tambahan APK, tiada kekangan App Check / sideload).
 * - Model utama: gemini-3.5-flash-lite (laju & kuota percuma luas)
 * - Sandaran automatik jika 404/429/503: gemini-3.1-flash-lite -> gemini-3.8-flash
 * - Kunci API dihantar melalui header x-goog-api-key (tidak pernah direkod dalam Error Log).
 */
object AiDateReader {

    private val MODEL_CHAIN = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.1-flash-lite",
        "gemini-3.8-flash"
    )

    private const val BASE_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models"

    suspend fun detectDateWithAi(
        sourceBitmap: Bitmap,
        apiKey: String,
        today: LocalDate = LocalDate.now()
    ): AiDateReadOutcome = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.length < 16) {
            return@withContext AiDateReadOutcome.Failure(
                "Kunci API Google AI Studio belum ditetapkan. Masukkan kunci percuma dalam Tetapan."
            )
        }

        val base64Jpeg = encodeBitmapForAi(sourceBitmap)
        val todayIso = today.format(DateTimeFormatter.ISO_LOCAL_DATE)

        val prompt = """
            Anda ialah pembantu membaca tarikh dokumen/borang Malaysia (termasuk tulisan tangan).
            Tarikh telefon hari ini ialah $todayIso (format YYYY-MM-DD).
            Tugas anda:
            1. Periksa gambar dokumen ini walaupun ia senget, mengiring (90/270 darjah), atau terbalik (180 darjah).
            2. Cari tarikh utama borang (format Malaysia lazim: DD/MM/YY, DD/MM/YYYY, DD-MM-YY, atau DD Bulan YYYY).
               - Jika tarikh berulang dalam jadual Date dan ruang tandatangan Date:, ambil tarikh dokumen utama itu.
               - Jika tahun ditulis 2 digit seperti /26, ia bermaksud 2026.
               - Abaikan nombor jam (seperti 1530, 0700, 08:11) dan nombor pekerja/telefon.
            3. Tentukan putaran mengikut arah jam (0, 90, 180, atau 270) yang diperlukan supaya gambar menjadi tegak dan mudah dibaca.

            Pulangkan JSON sah SAHAJA dengan kekunci tepat berikut:
            {
              "dateIso": "YYYY-MM-DD atau null jika tiada tarikh",
              "rawText": "teks tarikh asal seperti 28/11/26 atau null",
              "rotateClockwise": 0,
              "confidence": "high atau medium atau low"
            }
        """.trimIndent()

        val payload = buildGenerateContentPayload(prompt, base64Jpeg)
        var lastErrorMsg = "Gagal menghubungi Google AI Studio."

        for (model in MODEL_CHAIN) {
            val httpResult = callGeminiEndpoint(model, cleanKey, payload)
            when (httpResult) {
                is HttpCallResult.Ok -> {
                    val parsed = parseAiResponseJson(httpResult.body, model)
                    if (parsed != null) {
                        return@withContext AiDateReadOutcome.Success(parsed)
                    } else {
                        lastErrorMsg = "Respons AI tidak dapat dibaca ($model)."
                        AppErrorLogger.logWarn("AI_OCR", "Gagal parse JSON daripada $model.")
                    }
                }
                is HttpCallResult.HttpError -> {
                    val friendly = mapHttpError(httpResult.code, httpResult.errorBody, model)
                    lastErrorMsg = friendly
                    AppErrorLogger.logWarn(
                        "AI_OCR",
                        "Model $model gagal (HTTP ${httpResult.code}): ${httpResult.errorBody.take(220)}"
                    )
                    if (httpResult.code in listOf(401, 403) ||
                        httpResult.errorBody.contains("API_KEY_INVALID", ignoreCase = true)
                    ) {
                        return@withContext AiDateReadOutcome.Failure(friendly)
                    }
                }
                is HttpCallResult.NetworkError -> {
                    lastErrorMsg = "Tiada sambungan internet atau masa tamat semasa menghubungi AI."
                    AppErrorLogger.logError("AI_OCR", "Ralat rangkaian pada $model.", httpResult.throwable)
                    return@withContext AiDateReadOutcome.Failure(lastErrorMsg)
                }
            }
        }

        AiDateReadOutcome.Failure(lastErrorMsg)
    }

    suspend fun testApiKey(apiKey: String): AiKeyTestResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.length < 16) {
            return@withContext AiKeyTestResult.Error("Kunci API terlalu pendek atau kosong.")
        }

        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", "Reply with OK only."))
                    )
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", 0.0)
                    put("maxOutputTokens", 8)
                }
            )
        }.toString()

        var lastError = "Gagal menguji kunci API."
        for (model in MODEL_CHAIN) {
            when (val res = callGeminiEndpoint(model, cleanKey, payload)) {
                is HttpCallResult.Ok -> return@withContext AiKeyTestResult.Ok(model)
                is HttpCallResult.HttpError -> {
                    lastError = mapHttpError(res.code, res.errorBody, model)
                    if (res.code in listOf(401, 403) ||
                        res.errorBody.contains("API_KEY_INVALID", ignoreCase = true)
                    ) {
                        return@withContext AiKeyTestResult.Error(lastError)
                    }
                }
                is HttpCallResult.NetworkError -> {
                    return@withContext AiKeyTestResult.Error(
                        "Tiada sambungan internet. Semak rangkaian dan cuba lagi."
                    )
                }
            }
        }
        AiKeyTestResult.Error(lastError)
    }

    private sealed interface HttpCallResult {
        data class Ok(val body: String) : HttpCallResult
        data class HttpError(val code: Int, val errorBody: String) : HttpCallResult
        data class NetworkError(val throwable: Throwable) : HttpCallResult
    }

    private fun callGeminiEndpoint(
        model: String,
        apiKey: String,
        jsonPayload: String
    ): HttpCallResult {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("$BASE_ENDPOINT/$model:generateContent")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 25_000
                doOutput = true
                useCaches = false
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("x-goog-api-key", apiKey)
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(jsonPayload)
                writer.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }

            if (code in 200..299) {
                HttpCallResult.Ok(body)
            } else {
                HttpCallResult.HttpError(code, body)
            }
        } catch (e: Exception) {
            HttpCallResult.NetworkError(e)
        } finally {
            conn?.disconnect()
        }
    }

    private fun buildGenerateContentPayload(prompt: String, base64Jpeg: String): String {
        val parts = JSONArray()
            .put(JSONObject().put("text", prompt))
            .put(
                JSONObject().put(
                    "inline_data",
                    JSONObject().apply {
                        put("mime_type", "image/jpeg")
                        put("data", base64Jpeg)
                    }
                )
            )

        val contentObj = JSONObject().put("parts", parts)
        val genConfig = JSONObject().apply {
            put("temperature", 0.0)
            put("maxOutputTokens", 180)
            put("responseMimeType", "application/json")
        }

        return JSONObject().apply {
            put("contents", JSONArray().put(contentObj))
            put("generationConfig", genConfig)
        }.toString()
    }

    private fun encodeBitmapForAi(source: Bitmap): String {
        val maxDim = 1280
        val w = source.width
        val h = source.height
        val longest = max(w, h)
        val scaled = if (longest > maxDim && w > 0 && h > 0) {
            val ratio = maxDim.toFloat() / longest.toFloat()
            Bitmap.createScaledBitmap(
                source,
                (w * ratio).roundToInt().coerceAtLeast(1),
                (h * ratio).roundToInt().coerceAtLeast(1),
                true
            )
        } else {
            source
        }

        val baos = ByteArrayOutputStream()
        try {
            scaled.compress(Bitmap.CompressFormat.JPEG, 78, baos)
        } finally {
            if (scaled !== source) scaled.recycle()
        }
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private fun parseAiResponseJson(responseBody: String, modelUsed: String): AiDateReadSuccess? {
        return runCatching {
            val root = JSONObject(responseBody)
            val candidates = root.optJSONArray("candidates") ?: return null
            if (candidates.length() == 0) return null
            val first = candidates.optJSONObject(0) ?: return null
            val content = first.optJSONObject("content") ?: return null
            val parts = content.optJSONArray("parts") ?: return null

            val textBuilder = StringBuilder()
            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                val t = p.optString("text", "")
                if (t.isNotBlank()) textBuilder.append(t)
            }

            val rawModelText = textBuilder.toString().trim()
            if (rawModelText.isBlank()) return null

            val jsonBlock = extractJsonObjectString(rawModelText) ?: return null
            val obj = JSONObject(jsonBlock)

            val dateIsoRaw = obj.optString("dateIso", "").trim()
            val parsedDate = if (dateIsoRaw.isNotBlank() && !dateIsoRaw.equals("null", ignoreCase = true)) {
                runCatching { LocalDate.parse(dateIsoRaw, DateTimeFormatter.ISO_LOCAL_DATE) }.getOrNull()
            } else {
                null
            }

            val rawDateText = obj.optString("rawText", "")
                .trim()
                .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }

            val rawRot = obj.optInt("rotateClockwise", 0)
            val normalizedRot = when (((rawRot % 360) + 360) % 360) {
                90 -> 90
                180 -> 180
                270 -> 270
                else -> 0
            }

            val confidence = obj.optString("confidence", "medium").trim().lowercase()
            val summary = "[AI $modelUsed | Putaran: ${normalizedRot}° | Yakin: $confidence]\n" +
                "Tarikh: ${parsedDate ?: "tiada"} (Asal: ${rawDateText ?: "-"})"

            AiDateReadSuccess(
                detectedDate = parsedDate,
                rawDateText = rawDateText,
                rotateClockwiseDegrees = normalizedRot,
                confidence = confidence,
                modelUsed = modelUsed,
                rawSummary = summary
            )
        }.getOrNull()
    }

    private fun extractJsonObjectString(text: String): String? {
        val cleaned = text
            .replace("```json", "", ignoreCase = true)
            .replace("```", "")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start == -1 || end <= start) return null
        return cleaned.substring(start, end + 1)
    }

    private fun mapHttpError(code: Int, errorBody: String, model: String): String {
        return when {
            code == 400 && errorBody.contains("API_KEY_INVALID", ignoreCase = true) ->
                "Kunci API Google AI Studio tidak sah. Sila semak semula dalam Tetapan."
            code == 401 || code == 403 ->
                "Kunci API ditolak (HTTP $code). Pastikan Gemini API diaktifkan pada kunci ini."
            code == 429 ->
                "Kuota percuma harian/minit AI sedang penuh (HTTP 429). Cuba lagi sebentar nanti."
            code == 404 ->
                "Model $model tidak tersedia buat sementara waktu."
            else ->
                "Ralat pelayan AI (HTTP $code)."
        }
    }
}
