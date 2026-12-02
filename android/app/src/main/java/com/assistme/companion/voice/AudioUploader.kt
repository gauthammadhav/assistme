package com.assistme.companion.voice

import android.util.Log
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.UUID

/**
 * Native multipart/form-data audio uploader avoiding React Native JS FormData file:// quirks.
 */
object AudioUploader {

    private const val TAG = "AssistMeVoice"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 25_000

    sealed class UploadOutcome {
        data class Success(
            val requestId: String,
            val transcript: String,
            val language: String,
            val mode: String,
            val status: String
        ) : UploadOutcome()

        data class Failure(
            val code: String,
            val messageMl: String,
            val detail: String
        ) : UploadOutcome()
    }

    fun uploadForTranscription(
        baseUrl: String,
        filePath: String,
        mimeType: String,
        language: String,
        mode: String,
        requestId: String
    ): UploadOutcome {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val file = File(filePath)
        if (!file.exists() || file.length() <= 0L) {
            return UploadOutcome.Failure(
                code = "AUDIO_FILE_MISSING",
                messageMl = "ശബ്ദ ഫയൽ ലഭ്യമല്ല. ദയവായി വീണ്ടും സംസാരിക്കൂ.",
                detail = "Recording file missing or empty: $filePath"
            )
        }

        val boundary = "----AssistMeBoundary${UUID.randomUUID()}"
        val endpoint = "$cleanBase/api/v1/voice/transcribe"
        var connection: HttpURLConnection? = null

        return try {
            val url = URL(endpoint)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doInput = true
                doOutput = true
                useCaches = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }

            DataOutputStream(connection.outputStream).use { out ->
                writeFormField(out, boundary, "language", language)
                writeFormField(out, boundary, "mode", mode)
                writeFormField(out, boundary, "request_id", requestId)

                out.writeBytes("--$boundary\r\n")
                out.writeBytes(
                    "Content-Disposition: form-data; name=\"file\"; filename=\"${file.name}\"\r\n"
                )
                out.writeBytes("Content-Type: $mimeType\r\n\r\n")

                FileInputStream(file).use { fis ->
                    val buffer = ByteArray(8192)
                    var read: Int
                    while (fis.read(buffer).also { read = it } != -1) {
                        out.write(buffer, 0, read)
                    }
                }
                out.writeBytes("\r\n--$boundary--\r\n")
                out.flush()
            }

            val statusCode = connection.responseCode
            val stream = if (statusCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }
            val bodyText = stream?.use { readAllUtf8(it) }.orEmpty()

            if (statusCode in 200..299) {
                val json = JSONObject(bodyText)
                val transcript = json.optString("transcript", "").trim()
                if (transcript.isEmpty()) {
                    UploadOutcome.Failure(
                        code = "EMPTY_TRANSCRIPT",
                        messageMl = "പറഞ്ഞത് വ്യക്തമായില്ല. ദയവായി വീണ്ടും സംസാരിക്കൂ.",
                        detail = "Backend returned empty transcript"
                    )
                } else {
                    UploadOutcome.Success(
                        requestId = json.optString("request_id", requestId),
                        transcript = transcript,
                        language = json.optString("language", language),
                        mode = json.optString("mode", mode),
                        status = json.optString("status", "SUCCESS")
                    )
                }
            } else {
                parseBackendError(statusCode, bodyText)
            }
        } catch (e: SocketTimeoutException) {
            Log.e(TAG, "Transcribe timeout: ${e.message}")
            UploadOutcome.Failure(
                code = "BACKEND_TIMEOUT",
                messageMl = "സെർവറുമായി ബന്ധപ്പെടാൻ സമയം കൂടുതലെടുക്കുന്നു. ദയവായി വീണ്ടും ശ്രമിക്കൂ.",
                detail = e.message ?: "SocketTimeoutException"
            )
        } catch (e: Exception) {
            Log.e(TAG, "Transcribe upload error: ${e.javaClass.simpleName}: ${e.message}")
            UploadOutcome.Failure(
                code = "BACKEND_UNAVAILABLE",
                messageMl = "വോയ്സ് സെർവറുമായി ബന്ധപ്പെടാൻ കഴിഞ്ഞില്ല. സെർവർ ഓൺ ആണോ എന്ന് പരിശോധിക്കൂ.",
                detail = "${e.javaClass.simpleName}: ${e.message}"
            )
        } finally {
            connection?.disconnect()
        }
    }

    private fun writeFormField(
        out: DataOutputStream,
        boundary: String,
        name: String,
        value: String
    ) {
        out.writeBytes("--$boundary\r\n")
        out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
        out.write(value.toByteArray(Charsets.UTF_8))
        out.writeBytes("\r\n")
    }

    private fun readAllUtf8(input: java.io.InputStream): String {
        val bis = BufferedInputStream(input)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var n: Int
        while (bis.read(buf).also { n = it } != -1) {
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun parseBackendError(statusCode: Int, bodyText: String): UploadOutcome.Failure {
        val fallbackMl = "ശബ്ദം തിരിച്ചറിയാൻ കഴിഞ്ഞില്ല. ദയവായി വീണ്ടും സംസാരിക്കൂ."
        return try {
            val json = JSONObject(bodyText)
            val detailObj = json.optJSONObject("detail")
            if (detailObj != null) {
                UploadOutcome.Failure(
                    code = detailObj.optString("code", "HTTP_$statusCode"),
                    messageMl = detailObj.optString("message_ml", fallbackMl),
                    detail = "HTTP $statusCode: $bodyText"
                )
            } else {
                UploadOutcome.Failure(
                    code = "HTTP_$statusCode",
                    messageMl = fallbackMl,
                    detail = "HTTP $statusCode: $bodyText"
                )
            }
        } catch (_: Exception) {
            UploadOutcome.Failure(
                code = "HTTP_$statusCode",
                messageMl = fallbackMl,
                detail = "HTTP $statusCode"
            )
        }
    }
}
