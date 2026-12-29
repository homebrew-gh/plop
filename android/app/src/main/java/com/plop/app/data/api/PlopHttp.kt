package com.plop.app.data.api

import com.plop.app.data.model.AgentPolicy
import com.plop.app.data.model.AgentWebhook
import com.plop.app.data.model.AppPreferences
import com.plop.app.data.model.ChangesResponse
import com.plop.app.data.model.DropRecord
import com.plop.app.data.model.HealthInfo
import com.plop.app.data.model.Household
import com.plop.app.data.model.JobRecord
import com.plop.app.data.model.LoginResult
import com.plop.app.data.model.MintedToken
import com.plop.app.data.model.PingResult
import com.plop.app.data.model.PreferencesResponse
import com.plop.app.data.model.TagRecord
import com.plop.app.data.model.TagWrite
import com.plop.app.data.model.TranscribeResponse
import com.plop.app.data.model.TranscribeStatus
import com.plop.app.data.model.UploadBlobResponse
import com.plop.app.data.model.UploadedFileRef
import com.plop.app.data.model.UserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

class ApiError(val status: Int, val code: String) : Exception(code.ifBlank { "Request failed ($status)" })

class Unreachable(val reason: Reason, cause: Throwable? = null) : Exception(cause) {
    enum class Reason { OFFLINE, NOT_FOUND, UNTRUSTED_CERTIFICATE, WRONG_NAME }

    fun explain(): String = when (reason) {
        Reason.UNTRUSTED_CERTIFICATE -> "This phone doesn't trust your server's certificate yet. Install your Start9 root CA on Android."
        Reason.WRONG_NAME -> "Your server's certificate doesn't match this address. Use one of the addresses StartOS lists for Plop."
        Reason.NOT_FOUND -> "Couldn't resolve that address. `.local` only works on home Wi-Fi — try your LAN IP or StartTunnel."
        Reason.OFFLINE -> "Your Plop server didn't answer. Check your network/VPN and that Plop is running."
    }
}

class PlopHttp(
    val address: HttpUrl,
    private val tokenProvider: () -> String?,
    private val client: OkHttpClient = DEFAULT_CLIENT,
) {
    val origin: String = address.toString().trimEnd('/')

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun health(): HealthInfo =
        decode(call("GET", "/health", null, null))

    suspend fun login(username: String, password: String, rememberDevice: Boolean = true): LoginResult {
        val body = buildJsonObject {
            put("username", username.trim().lowercase())
            put("password", password)
            put("remember_device", rememberDevice)
            put("bearer", true)
        }
        return decode(callJson("POST", "/auth/login", body.toString()))
    }

    suspend fun logout() {
        runCatching { callJson("POST", "/auth/logout", "{}") }
    }

    suspend fun getProfile(): UserProfile =
        decode(call("GET", "/me/profile", null, null))

    suspend fun patchProfile(
        displayName: String? = null,
        password: String? = null,
        currentPassword: String? = null,
    ) {
        val body = buildJsonObject {
            if (displayName != null) put("display_name", displayName)
            if (password != null) put("password", password)
            if (currentPassword != null) put("current_password", currentPassword)
        }
        callJson("PATCH", "/me/profile", body.toString())
    }

    suspend fun listHouseholds(): List<Household> {
        @Serializable
        data class Wrap(val households: List<Household> = emptyList())
        return decode<Wrap>(call("GET", "/households", null, null)).households
    }

    suspend fun getPreferences(slug: String): PreferencesResponse =
        decode(call("GET", "/households/${enc(slug)}/preferences", null, null))

    suspend fun putPreferences(slug: String, prefs: AppPreferences, expectedVersion: Int?) {
        val body = buildJsonObject {
            put("preferences", json.encodeToJsonElement(AppPreferences.serializer(), prefs))
            if (expectedVersion != null) put("expected_version", expectedVersion)
        }
        callJson("PUT", "/households/${enc(slug)}/preferences", body.toString())
    }

    suspend fun getChanges(
        slug: String,
        cursor: String? = null,
        startNow: Boolean = false,
        limit: Int = 100,
    ): ChangesResponse {
        val params = buildList {
            if (cursor != null) add("cursor=${enc(cursor)}")
            if (startNow) add("start=now")
            add("limit=$limit")
        }.joinToString("&")
        return decode(call("GET", "/households/${enc(slug)}/changes?$params", null, null))
    }

    suspend fun listTags(slug: String): List<TagRecord> {
        @Serializable
        data class Wrap(val tags: List<TagRecord> = emptyList())
        return decode<Wrap>(call("GET", "/households/${enc(slug)}/tags?limit=200", null, null)).tags
    }

    suspend fun createTag(slug: String, input: TagWrite): TagRecord =
        decode(callJson("POST", "/households/${enc(slug)}/tags", json.encodeToString(input)))

    suspend fun updateTag(slug: String, id: String, expectedVersion: Int, input: TagWrite): TagRecord {
        val base = json.encodeToJsonElement(TagWrite.serializer(), input) as JsonObject
        val merged = JsonObject(base + ("expected_version" to JsonPrimitive(expectedVersion)))
        return decode(callJson("PATCH", "/households/${enc(slug)}/tags/${enc(id)}", merged.toString()))
    }

    suspend fun deleteTag(slug: String, id: String) {
        call("DELETE", "/households/${enc(slug)}/tags/${enc(id)}", null, null)
    }

    suspend fun restoreTag(slug: String, id: String): TagRecord =
        decode(callJson("POST", "/households/${enc(slug)}/tags/${enc(id)}/restore", "{}"))

    suspend fun listJobs(slug: String): List<JobRecord> {
        @Serializable
        data class Wrap(val jobs: List<JobRecord> = emptyList())
        return decode<Wrap>(call("GET", "/households/${enc(slug)}/jobs?limit=200", null, null)).jobs
    }

    suspend fun getJob(slug: String, id: String): JobRecord =
        decode(call("GET", "/households/${enc(slug)}/jobs/${enc(id)}", null, null))

    /** Streams a file directly to `POST /households/{slug}/files` (up to 64 MiB). */
    suspend fun uploadHouseholdFile(slug: String, file: File, mime: String): UploadBlobResponse =
        withContext(Dispatchers.IO) {
            val mediaType = mime.ifBlank { "application/octet-stream" }.toMediaType()
            val request = Request.Builder()
                .url("$origin/api/v1/households/${enc(slug)}/files")
                .header("Accept", "application/json")
                .header("Origin", origin)
                .apply { tokenProvider()?.let { header("Authorization", "Bearer $it") } }
                .post(file.asRequestBody(mediaType))
                .build()
            val bytes = execute(request)
            json.decodeFromString(UploadBlobResponse.serializer(), bytes.decodeToString())
        }

    suspend fun createJob(
        slug: String,
        tagId: String?,
        note: String,
        visibility: String,
        externalId: String,
        files: List<UploadedFileRef> = emptyList(),
    ): JobRecord {
        val body = buildJsonObject {
            if (!tagId.isNullOrBlank()) put("tag_id", tagId)
            put("note", note)
            put("visibility", visibility)
            put("external_id", externalId)
            if (files.isNotEmpty()) {
                put(
                    "files",
                    JsonArray(
                        files.map { f ->
                            buildJsonObject {
                                put("sha256", f.sha256)
                                put("name", f.name)
                                if (!f.display_mime.isNullOrBlank()) put("display_mime", f.display_mime)
                            }
                        },
                    ),
                )
            }
        }
        return decode(callJson("POST", "/households/${enc(slug)}/jobs", body.toString()))
    }

    suspend fun updateJobNote(slug: String, id: String, expectedVersion: Int, note: String): JobRecord {
        val body = buildJsonObject {
            put("expected_version", expectedVersion)
            put("note", note)
        }
        return decode(callJson("PATCH", "/households/${enc(slug)}/jobs/${enc(id)}", body.toString()))
    }

    suspend fun retryJob(slug: String, id: String): JobRecord =
        decode(callJson("POST", "/households/${enc(slug)}/jobs/${enc(id)}/retry", "{}"))

    suspend fun reviewDoneJob(slug: String, id: String): JobRecord =
        decode(callJson("POST", "/households/${enc(slug)}/jobs/${enc(id)}/review-done", "{}"))

    suspend fun cancelJob(slug: String, id: String): JobRecord =
        decode(callJson("POST", "/households/${enc(slug)}/jobs/${enc(id)}/cancel", "{}"))

    suspend fun deleteJob(slug: String, id: String) {
        call("DELETE", "/households/${enc(slug)}/jobs/${enc(id)}", null, null)
    }

    suspend fun restoreJob(slug: String, id: String): JobRecord =
        decode(callJson("POST", "/households/${enc(slug)}/jobs/${enc(id)}/restore", "{}"))

    suspend fun listDrops(slug: String): List<DropRecord> {
        @Serializable
        data class Wrap(val drops: List<DropRecord> = emptyList())
        return decode<Wrap>(call("GET", "/households/${enc(slug)}/drops?limit=200", null, null)).drops
    }

    suspend fun keepDrop(slug: String, id: String): DropRecord =
        decode(callJson("POST", "/households/${enc(slug)}/drops/${enc(id)}/keep", "{}"))

    suspend fun unkeepDrop(slug: String, id: String): DropRecord =
        decode(callJson("POST", "/households/${enc(slug)}/drops/${enc(id)}/unkeep", "{}"))

    suspend fun deleteDrop(slug: String, id: String) {
        call("DELETE", "/households/${enc(slug)}/drops/${enc(id)}", null, null)
    }

    suspend fun restoreDrop(slug: String, id: String): DropRecord =
        decode(callJson("POST", "/households/${enc(slug)}/drops/${enc(id)}/restore", "{}"))

    suspend fun listTokens(): List<MintedToken> {
        @Serializable
        data class Wrap(val tokens: List<MintedToken> = emptyList())
        return decode<Wrap>(call("GET", "/auth/tokens", null, null)).tokens
    }

    suspend fun mintToken(
        kind: String,
        label: String,
        scopes: List<String>,
        households: List<String>,
        allowedVisibilities: List<String>,
    ): MintedToken {
        val body = buildJsonObject {
            put("kind", kind)
            put("label", label)
            put("scopes", JsonArray(scopes.map(::JsonPrimitive)))
            put("households", JsonArray(households.map(::JsonPrimitive)))
            put("allowed_visibilities", JsonArray(allowedVisibilities.map(::JsonPrimitive)))
        }
        return decode(callJson("POST", "/auth/tokens", body.toString()))
    }

    suspend fun revokeToken(id: String) {
        call("DELETE", "/auth/tokens/${enc(id)}", null, null)
    }

    suspend fun listPolicies(slug: String): List<AgentPolicy> {
        @Serializable
        data class Wrap(val policies: List<AgentPolicy> = emptyList())
        return decode<Wrap>(call("GET", "/households/${enc(slug)}/agents/policies", null, null)).policies
    }

    suspend fun createPolicy(
        slug: String,
        tokenId: String,
        mode: String,
        allowedTagIds: List<String>,
    ): AgentPolicy {
        val body = buildJsonObject {
            put("token_id", tokenId)
            put("mode", mode)
            put("allowed_tag_ids", JsonArray(allowedTagIds.map(::JsonPrimitive)))
        }
        return decode(callJson("POST", "/households/${enc(slug)}/agents/policies", body.toString()))
    }

    suspend fun updatePolicy(
        slug: String,
        tokenId: String,
        mode: String,
        allowedTagIds: List<String>,
    ): AgentPolicy {
        val body = buildJsonObject {
            put("mode", mode)
            put("allowed_tag_ids", JsonArray(allowedTagIds.map(::JsonPrimitive)))
        }
        return decode(callJson("PATCH", "/households/${enc(slug)}/agents/policies/${enc(tokenId)}", body.toString()))
    }

    suspend fun deletePolicy(slug: String, tokenId: String) {
        call("DELETE", "/households/${enc(slug)}/agents/policies/${enc(tokenId)}", null, null)
    }

    suspend fun listWebhooks(slug: String): List<AgentWebhook> {
        @Serializable
        data class Wrap(val webhooks: List<AgentWebhook> = emptyList())
        return decode<Wrap>(call("GET", "/households/${enc(slug)}/agents/webhooks", null, null)).webhooks
    }

    suspend fun createWebhook(
        slug: String,
        agentTokenId: String,
        label: String,
        url: String,
        secret: String,
        currentPassword: String,
    ): AgentWebhook {
        val body = buildJsonObject {
            put("agent_token_id", agentTokenId)
            put("label", label)
            put("url", url)
            put("secret", secret)
            put("current_password", currentPassword)
        }
        return decode(callJson("POST", "/households/${enc(slug)}/agents/webhooks", body.toString()))
    }

    suspend fun updateWebhook(
        slug: String,
        id: String,
        label: String,
        url: String,
        enabled: Boolean,
        secret: String?,
        currentPassword: String,
    ): AgentWebhook {
        val body = buildJsonObject {
            put("label", label)
            put("url", url)
            put("enabled", enabled)
            if (!secret.isNullOrBlank()) put("secret", secret)
            put("current_password", currentPassword)
        }
        return decode(callJson("PATCH", "/households/${enc(slug)}/agents/webhooks/${enc(id)}", body.toString()))
    }

    suspend fun deleteWebhook(slug: String, id: String, currentPassword: String) {
        val body = buildJsonObject { put("current_password", currentPassword) }
        callJson("DELETE", "/households/${enc(slug)}/agents/webhooks/${enc(id)}", body.toString())
    }

    suspend fun pingWebhook(slug: String, id: String): PingResult =
        decode(callJson("POST", "/households/${enc(slug)}/agents/webhooks/${enc(id)}/ping", "{}"))

    suspend fun transcribeStatus(): Boolean =
        runCatching {
            decode<TranscribeStatus>(call("GET", "/transcribe/status", null, null)).enabled
        }.getOrDefault(false)

    suspend fun transcribeWav(wavBytes: ByteArray): String {
        val res = call("POST", "/transcribe?filename=dictation.wav", wavBytes, "audio/wav")
        return decode<TranscribeResponse>(res).text
    }

    suspend fun downloadToFile(path: String, destFile: File): File = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$origin/api/v1$path")
            .header("Origin", origin)
            .apply { tokenProvider()?.let { header("Authorization", "Bearer $it") } }
            .get()
            .build()
        try {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBytes = resp.body?.bytes() ?: ByteArray(0)
                    throw ApiError(resp.code, errorCode(errBytes))
                }
                destFile.parentFile?.mkdirs()
                val tmp = File(destFile.parentFile, "${destFile.name}.part")
                resp.body?.byteStream()?.use { input ->
                    tmp.outputStream().use { out -> input.copyTo(out) }
                } ?: error("Empty response body")
                if (!tmp.renameTo(destFile)) {
                    tmp.copyTo(destFile, overwrite = true)
                    tmp.delete()
                }
                destFile
            }
        } catch (e: IOException) {
            throw Unreachable(reasonFor(e), e)
        }
    }

    private suspend fun callJson(method: String, path: String, jsonBody: String): ByteArray =
        call(method, path, jsonBody.toByteArray(Charsets.UTF_8), "application/json")

    private suspend fun call(method: String, path: String, body: ByteArray?, mime: String?): ByteArray =
        withContext(Dispatchers.IO) {
            val reqBody = when {
                method == "GET" || method == "HEAD" -> null
                body != null -> body.toRequestBody((mime ?: "application/json").toMediaType())
                method == "DELETE" -> null
                else -> "{}".toByteArray(Charsets.UTF_8).toRequestBody("application/json".toMediaType())
            }
            val request = Request.Builder()
                .url("$origin/api/v1$path")
                .header("Accept", "application/json")
                .header("Origin", origin)
                .apply { tokenProvider()?.let { header("Authorization", "Bearer $it") } }
                .method(method, reqBody)
                .build()
            execute(request)
        }

    private fun execute(request: Request): ByteArray {
        try {
            client.newCall(request).execute().use { resp ->
                val out = resp.body?.bytes() ?: ByteArray(0)
                if (!resp.isSuccessful) {
                    throw ApiError(resp.code, errorCode(out))
                }
                return out
            }
        } catch (e: IOException) {
            throw Unreachable(reasonFor(e), e)
        }
    }

    private inline fun <reified T> decode(bytes: ByteArray): T {
        val text = bytes.decodeToString()
        return try {
            json.decodeFromString(text)
        } catch (e: Exception) {
            throw ApiError(0, "unexpected_response")
        }
    }

    private fun errorCode(body: ByteArray): String = runCatching {
        val obj = Json.parseToJsonElement(body.decodeToString()) as? JsonObject
        (obj?.get("error") as? JsonPrimitive)?.contentOrNull
    }.getOrNull().orEmpty()

    companion object {
        val DEFAULT_CLIENT: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(90, TimeUnit.SECONDS)
                .writeTimeout(120, TimeUnit.SECONDS)
                .build()
        }

        fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        fun parseAddress(typed: String, allowHttp: Boolean): HttpUrl? {
            val trimmed = typed.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            val candidate = if ("://" in trimmed) trimmed else "https://$trimmed"
            val parsed = candidate.toHttpUrlOrNull() ?: return null
            if (!parsed.isHttps && !allowHttp) return null
            return HttpUrl.Builder()
                .scheme(parsed.scheme)
                .host(parsed.host)
                .port(parsed.port)
                .build()
        }

        private fun reasonFor(e: IOException): Unreachable.Reason = when {
            e is SSLPeerUnverifiedException -> Unreachable.Reason.WRONG_NAME
            e is SSLHandshakeException || e.cause is CertificateException || e.cause is CertPathValidatorException ->
                Unreachable.Reason.UNTRUSTED_CERTIFICATE
            e is UnknownHostException -> Unreachable.Reason.NOT_FOUND
            else -> Unreachable.Reason.OFFLINE
        }
    }
}
