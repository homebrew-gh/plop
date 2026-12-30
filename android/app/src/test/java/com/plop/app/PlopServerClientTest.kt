package com.plop.app

import com.plop.app.data.api.PlopHttp
import com.plop.app.data.model.Formatters
import com.plop.app.data.model.StarterTags
import com.plop.app.data.model.UploadedFileRef
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * Live loopback integration test against the compiled `server/target/debug/plop` binary,
 * exercising PlopHttp end-to-end with zero mocks.
 */
class PlopServerClientTest {

    @Test
    fun fullAndroidClientWorkflow_againstLiveServer() = runBlocking {
        val bin = File("server/target/debug/plop")
        assumeTrue("Compiled server binary missing at ${bin.absolutePath}", bin.exists() && bin.canExecute())

        val tempDir = Files.createTempDirectory("plop-android-it-").toFile()
        val dataDir = File(tempDir, "data").apply { mkdirs() }
        val port = ServerSocket(0).use { it.localPort }
        val baseUrl = "http://127.0.0.1:$port"
        val password = "test-password-1234"

        // 1. Bootstrap human account `sam`
        val boot = ProcessBuilder(
            bin.absolutePath,
            "bootstrap",
            "--data", dataDir.absolutePath,
            "--username", "sam",
            "--password-stdin",
            "--household", "home",
            "--title", "Home",
        ).redirectErrorStream(true).start()
        boot.outputStream.use { it.write("$password\n".toByteArray()) }
        val bootExit = boot.waitFor()
        val bootOut = boot.inputStream.readBytes().decodeToString()
        assertEquals("bootstrap failed: $bootOut", 0, bootExit)

        // 2. Start `plop serve`
        val proc = ProcessBuilder(bin.absolutePath, "serve")
            .apply {
                environment()["PLOP_DATA"] = dataDir.absolutePath
                environment()["PLOP_LISTEN"] = "127.0.0.1:$port"
                environment()["PLOP_PUBLIC_URL"] = baseUrl
                redirectErrorStream(true)
            }
            .start()

        try {
            val parsed = PlopHttp.parseAddress(baseUrl, allowHttp = true)!!
            val anon = PlopHttp(parsed, { null })

            // Poll /health until ready
            var ready = false
            repeat(50) {
                if (ready) return@repeat
                val h = runCatching { anon.health() }.getOrNull()
                if (h?.app == "plop") {
                    ready = true
                } else {
                    Thread.sleep(100)
                }
            }
            assertTrue("plop server did not become healthy on $baseUrl", ready)

            // 3. Login with bearer: true
            val login = anon.login("sam", password, rememberDevice = true)
            assertEquals("ok", login.status)
            val bearer = login.token
            assertNotNull("Expected bearer token", bearer)

            val client = PlopHttp(parsed, { bearer })
            val profile = client.getProfile()
            assertEquals("sam", profile.username)
            val households = client.listHouseholds()
            assertEquals(1, households.size)
            val slug = households.first().slug
            assertEquals("home", slug)

            // 4. Transcribe status (disabled by default without PLOP_TRANSCRIBE_URL)
            assertFalse(client.transcribeStatus())

            // 5. Starter tags + verify personal notes stripped later
            val createdTag = client.createTag(
                slug,
                StarterTags.defaults.first().copy(notes = "HUMAN_ONLY_SECRET_NOTE"),
            )
            assertEquals("paycheck", createdTag.slug)
            assertEquals("HUMAN_ONLY_SECRET_NOTE", createdTag.notes)

            // 6. Capture /changes cursor before atomic upload
            val startSnap = client.getChanges(slug, startNow = true)
            val cursorBefore = startSnap.next_cursor

            // 7. Atomic pre-upload (`POST /files` -> `POST /jobs` with idempotent external_id)
            val samplePdfBytes = "%PDF-1.7\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n".toByteArray()
            val pdfFile = File(tempDir, "stub.pdf").apply { writeBytes(samplePdfBytes) }
            val blob = client.uploadHouseholdFile(slug, pdfFile, "application/pdf")
            assertEquals(samplePdfBytes.size.toLong(), blob.bytes)

            val extId = "android:it-job-1"
            val job1 = client.createJob(
                slug = slug,
                tagId = createdTag.id,
                note = "Initial note",
                visibility = "private",
                externalId = extId,
                files = listOf(UploadedFileRef(blob.sha256, "stub.pdf", "application/pdf")),
            )
            assertEquals(1, job1.files.size)
            assertEquals("stub.pdf", job1.files.first().name)
            // Idempotent retry returns the same job ID
            val jobRetry = client.createJob(
                slug = slug,
                tagId = createdTag.id,
                note = "Initial note",
                visibility = "private",
                externalId = extId,
                files = listOf(UploadedFileRef(blob.sha256, "stub.pdf", "application/pdf")),
            )
            assertEquals(job1.id, jobRetry.id)

            // 8. Inline waiting-job note edit
            val patched = client.updateJobNote(slug, job1.id, job1.version, "Updated paycheck note")
            assertEquals("Updated paycheck note", patched.note)

            // 9. /changes detects the job mutations
            val diff = client.getChanges(slug, cursor = cursorBefore)
            assertTrue("Expected non-empty change feed", diff.changed.isNotEmpty())

            // 10. Mint scoped worker agent token & policy, claim job, leave drop w/ PDF
            val workerTok = client.mintToken(
                kind = "api",
                label = "Hermes Test",
                scopes = listOf("read", "draft"),
                households = listOf(slug),
                allowedVisibilities = listOf("private", "household"),
            )
            val workerSecret = workerTok.token!!
            client.createPolicy(slug, workerTok.id, "worker", listOf("*"))

            val ok = OkHttpClient.Builder().readTimeout(15, TimeUnit.SECONDS).build()
            val claimReq = Request.Builder()
                .url("$baseUrl/api/v1/households/$slug/jobs/${job1.id}/claim")
                .header("Authorization", "Bearer $workerSecret")
                .header("Origin", baseUrl)
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
            val claimJson = ok.newCall(claimReq).execute().use { r ->
                val txt = r.body!!.string()
                assertEquals("claim failed: $txt", 200, r.code)
                Json.parseToJsonElement(txt).jsonObject
            }
            val leaseToken = claimJson["lease_token"]!!.jsonPrimitive.content
            val agentJob = claimJson["job"]?.jsonObject ?: claimJson
            assertFalse(
                "personal tag note must never leak to agent",
                agentJob.toString().contains("HUMAN_ONLY_SECRET_NOTE"),
            )

            // Leave drop via worker token & upload raw PDF bytes
            val dropReqBody = buildJsonObject {
                put("title", "Paycheck Analysis")
                put("summary", "Net pay looks right.")
                put("visibility", "private")
                put("source_job_id", job1.id)
            }.toString()
            val dropReq = Request.Builder()
                .url("$baseUrl/api/v1/households/$slug/drops/agent")
                .header("Authorization", "Bearer $workerSecret")
                .header("Origin", baseUrl)
                .post(dropReqBody.toRequestBody("application/json".toMediaType()))
                .build()
            val dropObj = ok.newCall(dropReq).execute().use { r ->
                val txt = r.body!!.string()
                assertEquals("agent drop failed: $txt", 201, r.code)
                Json.parseToJsonElement(txt).jsonObject
            }
            val dropId = dropObj["id"]!!.jsonPrimitive.content
            val uploadPath = dropObj["upload_path"]!!.jsonPrimitive.content

            val upPdfReq = Request.Builder()
                .url("$baseUrl$uploadPath?name=report.pdf&mime=application/pdf")
                .header("Authorization", "Bearer $workerSecret")
                .header("Origin", baseUrl)
                .post(samplePdfBytes.toRequestBody("application/pdf".toMediaType()))
                .build()
            val fileId = ok.newCall(upPdfReq).execute().use { r ->
                val txt = r.body!!.string()
                assertTrue("drop pdf upload failed (${r.code}): $txt", r.isSuccessful)
                Json.parseToJsonElement(txt).jsonObject["id"]!!.jsonPrimitive.content
            }

            // Complete job into needs_review with Option A target_app/target_path
            val completeBody = buildJsonObject {
                put("lease_token", leaseToken)
                put("status", "needs_review")
                put("result_summary", "Draft ready in FiatLife")
                put("target_app", "fiatlife")
                put("target_path", "/paychecks/draft/99")
            }.toString()
            val compReq = Request.Builder()
                .url("$baseUrl/api/v1/households/$slug/jobs/${job1.id}/complete")
                .header("Authorization", "Bearer $workerSecret")
                .header("Origin", baseUrl)
                .post(completeBody.toRequestBody("application/json".toMediaType()))
                .build()
            ok.newCall(compReq).execute().use { r ->
                assertEquals("complete failed: ${r.body?.string()}", 200, r.code)
            }

            // 11. Human downloads raw PDF and checks %PDF- header + keep/unkeep drop
            val downloadedPdf = File(tempDir, "downloaded.pdf")
            client.downloadToFile("/households/$slug/drops/$dropId/files/$fileId", downloadedPdf)
            assertTrue(Formatters.hasPdfHeader(downloadedPdf.readBytes()))

            val kept = client.keepDrop(slug, dropId)
            assertEquals("kept", kept.state)
            val unkept = client.unkeepDrop(slug, dropId)
            assertEquals("new", unkept.state)

            // 12. Preferences app_urls & profile display name (preserving unrelated keys like onboarding)
            val prefsBefore = client.getPreferences(slug)
            val seededOnboarding = kotlinx.serialization.json.buildJsonObject {
                put("started", true)
                put("dismissed", false)
                put("phone_connected", true)
            }
            val withOnboarding = kotlinx.serialization.json.JsonObject(
                prefsBefore.preferences + ("onboarding" to seededOnboarding),
            )
            client.putPreferences(slug, withOnboarding, prefsBefore.version)
            val prefsWithOb = client.getPreferences(slug)
            val merged = com.plop.app.data.model.PreferencesResponse.mergeAppUrlsPreference(
                prefsWithOb.preferences,
                mapOf("fiatlife" to "https://fiatlife.local"),
            )
            client.putPreferences(slug, merged, prefsWithOb.version)
            val prefsAfter = client.getPreferences(slug)
            assertEquals("https://fiatlife.local", prefsAfter.appUrls()["fiatlife"])
            assertEquals(
                true,
                prefsAfter.preferences["onboarding"]?.jsonObject?.get("phone_connected")?.jsonPrimitive?.content?.toBoolean(),
            )

            val updatedJob = client.getJob(slug, job1.id)
            assertEquals(
                "https://fiatlife.local/paychecks/draft/99",
                Formatters.resolveReviewUrl(prefsAfter.appUrls(), updatedJob.target_app, updatedJob.target_path),
            )

            client.patchProfile(displayName = "Sam Pond")
            assertEquals("Sam Pond", client.getProfile().display_name)
        } finally {
            proc.destroyForcibly()
            proc.waitFor(5, TimeUnit.SECONDS)
            tempDir.deleteRecursively()
        }
    }
}
