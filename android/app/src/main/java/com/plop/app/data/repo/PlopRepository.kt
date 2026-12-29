package com.plop.app.data.repo

import android.content.Context
import com.plop.app.BuildConfig
import com.plop.app.data.api.ApiError
import com.plop.app.data.api.PlopHttp
import com.plop.app.data.api.Unreachable
import com.plop.app.data.db.CachedDropEntity
import com.plop.app.data.db.CachedJobEntity
import com.plop.app.data.db.CachedTagEntity
import com.plop.app.data.db.PendingPlopEntity
import com.plop.app.data.db.PlopDatabase
import com.plop.app.data.db.StagedFileManager
import com.plop.app.data.model.AccountState
import com.plop.app.data.model.AgentPolicy
import com.plop.app.data.model.AgentWebhook
import com.plop.app.data.model.AppPreferences
import com.plop.app.data.model.DropRecord
import com.plop.app.data.model.Formatters
import com.plop.app.data.model.JobRecord
import com.plop.app.data.model.MintedToken
import com.plop.app.data.model.PingResult
import com.plop.app.data.model.StagedUploadFile
import com.plop.app.data.model.StarterTags
import com.plop.app.data.model.TagRecord
import com.plop.app.data.model.TagWrite
import com.plop.app.data.model.UploadedFileRef
import com.plop.app.data.session.SessionStore
import com.plop.app.data.worker.PlopUploadWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

data class SyncStatus(
    val busy: Boolean = false,
    val lastSyncedMs: Long = 0L,
    val error: String? = null,
)

class PlopRepository(
    private val context: Context,
    private val session: SessionStore,
    private val db: PlopDatabase,
    val stagedFiles: StagedFileManager,
    private val allowHttp: Boolean = BuildConfig.DEBUG,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val outboxMutex = Mutex()
    private val syncMutex = Mutex()

    private var pollJob: Job? = null

    val account: StateFlow<AccountState> = session.state

    val tags: StateFlow<List<TagRecord>> = db.dao().observeTags()
        .map { rows -> rows.mapNotNull { runCatching { json.decodeFromString<TagRecord>(it.json) }.getOrNull() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val jobs: StateFlow<List<JobRecord>> = db.dao().observeJobs()
        .map { rows -> rows.mapNotNull { runCatching { json.decodeFromString<JobRecord>(it.json) }.getOrNull() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val drops: StateFlow<List<DropRecord>> = db.dao().observeDrops()
        .map { rows -> rows.mapNotNull { runCatching { json.decodeFromString<DropRecord>(it.json) }.getOrNull() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val pendingPlops: StateFlow<List<PendingPlopEntity>> = db.dao().observePending()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _tokens = MutableStateFlow<List<MintedToken>>(emptyList())
    val tokens: StateFlow<List<MintedToken>> = _tokens

    private val _policies = MutableStateFlow<List<AgentPolicy>>(emptyList())
    val policies: StateFlow<List<AgentPolicy>> = _policies

    private val _webhooks = MutableStateFlow<List<AgentWebhook>>(emptyList())
    val webhooks: StateFlow<List<AgentWebhook>> = _webhooks

    private val _prefsVersion = MutableStateFlow(0)
    val prefsVersion: StateFlow<Int> = _prefsVersion

    private val _transcribeEnabled = MutableStateFlow(false)
    val transcribeEnabled: StateFlow<Boolean> = _transcribeEnabled

    private val _syncStatus = MutableStateFlow(SyncStatus())
    val syncStatus: StateFlow<SyncStatus> = _syncStatus

    fun currentHttp(): PlopHttp? {
        val acc = session.state.value
        val url = PlopHttp.parseAddress(acc.address, allowHttp) ?: return null
        return PlopHttp(url, { session.state.value.token })
    }

    private fun requireHttp(): PlopHttp =
        currentHttp() ?: throw IllegalStateException("Connect to your Plop server first.")

    private fun requireSlug(): String =
        session.state.value.currentHousehold?.slug ?: throw IllegalStateException("No household selected.")

    suspend fun signIn(addressInput: String, username: String, password: String): Result<Unit> = runCatching {
        val url = PlopHttp.parseAddress(addressInput, allowHttp)
            ?: throw IllegalArgumentException(
                if (allowHttp) "Enter a valid http(s):// server address."
                else "Enter a valid https:// server address (e.g. https://plop.local).",
            )
        val probe = PlopHttp(url, { null })
        val health = probe.health()
        if (health.app != "plop") {
            throw IllegalStateException("That server answered, but it isn't a Plop server.")
        }
        val loginRes = probe.login(username, password, rememberDevice = true)
        val token = loginRes.token ?: throw IllegalStateException("Server did not return a bearer token.")
        val authed = PlopHttp(url, { token })
        val profile = authed.getProfile()
        val households = authed.listHouseholds()
        val slug = households.firstOrNull()?.slug.orEmpty()
        session.update {
            AccountState(
                address = url.toString().trimEnd('/'),
                token = token,
                userId = profile.id,
                username = profile.username,
                displayName = profile.display_name,
                role = profile.role,
                households = households,
                householdSlug = slug,
                syncCursor = null,
                appUrls = emptyMap(),
            )
        }
        refreshAll(forceFull = true)
    }

    suspend fun signOut() {
        runCatching { currentHttp()?.logout() }
        stopPolling()
        db.dao().clearTags()
        db.dao().clearJobs()
        db.dao().clearDrops()
        db.dao().clearPending()
        stagedFiles.clearAll()
        _tokens.value = emptyList()
        _policies.value = emptyList()
        _webhooks.value = emptyList()
        _prefsVersion.value = 0
        _transcribeEnabled.value = false
        session.clearAuthKeepAddress()
    }

    suspend fun switchHousehold(slug: String) {
        session.update { it.copy(householdSlug = slug, syncCursor = null) }
        refreshAll(forceFull = true)
    }

    fun startForegroundPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            if (session.state.value.signedIn) {
                runCatching { drainOutbox() }
                refreshAll(forceFull = true)
            }
            while (true) {
                val active = jobs.value.any { it.status == "waiting" || it.status == "running" }
                delay(if (active) 5_000L else 20_000L)
                if (!session.state.value.signedIn) continue
                pollChanges()
            }
        }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    suspend fun pollChanges() {
        val http = currentHttp() ?: return
        val slug = session.state.value.currentHousehold?.slug ?: return
        try {
            val cursor = session.state.value.syncCursor
            if (cursor.isNullOrBlank()) {
                val snap = http.getChanges(slug, startNow = true)
                session.update { it.copy(syncCursor = snap.next_cursor) }
                return
            }
            val res = http.getChanges(slug, cursor = cursor, limit = 100)
            session.update { it.copy(syncCursor = res.next_cursor) }
            if (res.changed.isNotEmpty() || res.removed.isNotEmpty() || res.more) {
                refreshAll(forceFull = false)
            }
        } catch (e: ApiError) {
            when (e.status) {
                401 -> session.update { it.copy(token = null) }
                410 -> {
                    session.update { it.copy(syncCursor = null) }
                    refreshAll(forceFull = true)
                }
            }
        } catch (_: Unreachable) {
            // Silent during background poll so brief LAN/VPN drops don't spam errors.
        }
    }

    suspend fun refreshAll(forceFull: Boolean = false): Result<Unit> = syncMutex.withLock {
        val http = currentHttp() ?: return@withLock Result.success(Unit)
        val slug = session.state.value.currentHousehold?.slug ?: run {
            return@withLock runCatching {
                val profile = http.getProfile()
                val hs = http.listHouseholds()
                session.update {
                    it.copy(
                        userId = profile.id,
                        username = profile.username,
                        displayName = profile.display_name,
                        role = profile.role,
                        households = hs,
                        householdSlug = hs.firstOrNull()?.slug.orEmpty(),
                    )
                }
            }
        }

        _syncStatus.update { it.copy(busy = true, error = null) }
        return@withLock try {
            val fetchedTags = http.listTags(slug)
            val fetchedJobs = http.listJobs(slug)
            val fetchedDrops = http.listDrops(slug)
            val fetchedTokens = http.listTokens()
            val fetchedPolicies = http.listPolicies(slug)
            val fetchedWebhooks = http.listWebhooks(slug)
            val fetchedPrefs = http.getPreferences(slug)
            val trEnabled = http.transcribeStatus()

            db.dao().clearTags()
            db.dao().upsertTags(
                fetchedTags.map { t ->
                    CachedTagEntity(t.id, t.sort_order, t.pinned, json.encodeToString(t))
                },
            )
            db.dao().clearJobs()
            db.dao().upsertJobs(
                fetchedJobs.map { j ->
                    CachedJobEntity(j.id, j.created_utc, j.status, json.encodeToString(j))
                },
            )
            db.dao().clearDrops()
            db.dao().upsertDrops(
                fetchedDrops.map { d ->
                    CachedDropEntity(d.id, d.created_utc, d.state, json.encodeToString(d))
                },
            )

            _tokens.value = fetchedTokens
            _policies.value = fetchedPolicies
            _webhooks.value = fetchedWebhooks
            _prefsVersion.value = fetchedPrefs.version
            _transcribeEnabled.value = trEnabled

            val cursorNow = if (forceFull || session.state.value.syncCursor.isNullOrBlank()) {
                runCatching { http.getChanges(slug, startNow = true).next_cursor }.getOrNull()
            } else {
                session.state.value.syncCursor
            }
            session.update {
                it.copy(
                    appUrls = fetchedPrefs.preferences.app_urls,
                    syncCursor = cursorNow ?: it.syncCursor,
                )
            }
            _syncStatus.value = SyncStatus(busy = false, lastSyncedMs = System.currentTimeMillis(), error = null)
            Result.success(Unit)
        } catch (e: Unreachable) {
            _syncStatus.update { it.copy(busy = false, error = e.explain()) }
            Result.failure(e)
        } catch (e: ApiError) {
            if (e.status == 401) {
                session.update { it.copy(token = null) }
            }
            _syncStatus.update { it.copy(busy = false, error = e.message) }
            Result.failure(e)
        } catch (t: Throwable) {
            _syncStatus.update { it.copy(busy = false, error = t.message) }
            Result.failure(t)
        }
    }

    /** Enqueues a job in Room + triggers WorkManager so Share Sheet and offline drops return instantly. */
    suspend fun enqueuePlop(
        tag: TagRecord?,
        note: String,
        visibility: String,
        staged: List<StagedUploadFile>,
    ): String {
        val slug = requireSlug()
        val externalId = "android:${UUID.randomUUID()}"
        val entity = PendingPlopEntity(
            externalId = externalId,
            householdSlug = slug,
            tagId = tag?.id,
            tagSlugLabel = tag?.slug,
            note = note.trim(),
            visibility = visibility,
            filesJson = json.encodeToString(staged),
            status = "queued",
            errorMessage = null,
            createdAtMs = System.currentTimeMillis(),
        )
        db.dao().upsertPending(entity)
        PlopUploadWorker.enqueue(context)
        scope.launch { runCatching { drainOutbox() } }
        return externalId
    }

    suspend fun retryPendingPlop(externalId: String) {
        db.dao().updatePendingStatus(externalId, "queued", null)
        PlopUploadWorker.enqueue(context)
        scope.launch { runCatching { drainOutbox() } }
    }

    suspend fun discardPendingPlop(externalId: String) {
        val item = db.dao().getPending(externalId) ?: return
        val files = runCatching { json.decodeFromString<List<StagedUploadFile>>(item.filesJson) }.getOrDefault(emptyList())
        stagedFiles.cleanupFiles(files)
        db.dao().deletePending(externalId)
    }

    /** Returns true if WorkManager should retry later due to transient connectivity issues. */
    suspend fun drainOutbox(): Boolean = outboxMutex.withLock {
        val http = currentHttp() ?: return@withLock true
        if (!session.state.value.signedIn) return@withLock true
        val pending = db.dao().listActionablePending()
        if (pending.isEmpty()) return@withLock false

        var retryNeeded = false
        for (item in pending) {
            val files = runCatching {
                json.decodeFromString<List<StagedUploadFile>>(item.filesJson)
            }.getOrDefault(emptyList())
            db.dao().updatePendingStatus(item.externalId, "uploading", null)
            try {
                val uploaded = mutableListOf<UploadedFileRef>()
                for (f in files) {
                    val localFile = File(f.localPath)
                    if (!localFile.exists()) {
                        throw IllegalStateException("Staged file missing: ${f.name}")
                    }
                    val blob = http.uploadHouseholdFile(item.householdSlug, localFile, f.mime)
                    uploaded.add(
                        UploadedFileRef(
                            sha256 = blob.sha256,
                            name = f.name,
                            display_mime = f.mime,
                        ),
                    )
                }
                http.createJob(
                    slug = item.householdSlug,
                    tagId = item.tagId,
                    note = item.note,
                    visibility = item.visibility,
                    externalId = item.externalId,
                    files = uploaded,
                )
                stagedFiles.cleanupFiles(files)
                db.dao().deletePending(item.externalId)
            } catch (e: Unreachable) {
                db.dao().updatePendingStatus(item.externalId, "queued", e.explain())
                retryNeeded = true
            } catch (e: ApiError) {
                if (e.status == 401) {
                    session.update { it.copy(token = null) }
                    db.dao().updatePendingStatus(item.externalId, "queued", "Sign in again to resume upload.")
                    retryNeeded = true
                } else if (e.status in 500..599) {
                    db.dao().updatePendingStatus(item.externalId, "queued", e.message)
                    retryNeeded = true
                } else {
                    db.dao().updatePendingStatus(item.externalId, "failed", e.message)
                }
            } catch (t: Throwable) {
                db.dao().updatePendingStatus(item.externalId, "failed", t.message ?: "Upload failed")
            }
        }
        refreshAll(forceFull = false)
        retryNeeded
    }

    suspend fun transcribeViaServer(wavBytes: ByteArray): String? {
        if (!_transcribeEnabled.value) return null
        val http = currentHttp() ?: return null
        return runCatching { http.transcribeWav(wavBytes) }.getOrNull()
    }

    // ---- Tags ----
    suspend fun createTag(input: TagWrite): TagRecord {
        val created = requireHttp().createTag(requireSlug(), input)
        refreshAll(forceFull = false)
        return created
    }

    suspend fun updateTag(id: String, expectedVersion: Int, input: TagWrite): TagRecord {
        val updated = requireHttp().updateTag(requireSlug(), id, expectedVersion, input)
        refreshAll(forceFull = false)
        return updated
    }

    suspend fun deleteTag(id: String) {
        requireHttp().deleteTag(requireSlug(), id)
        refreshAll(forceFull = false)
    }

    suspend fun restoreTag(id: String) {
        requireHttp().restoreTag(requireSlug(), id)
        refreshAll(forceFull = false)
    }

    suspend fun seedStarterTags(): List<TagRecord> {
        val http = requireHttp()
        val slug = requireSlug()
        val existingSlugs = tags.value.map { it.slug.lowercase() }.toSet()
        val created = mutableListOf<TagRecord>()
        for (spec in StarterTags.defaults) {
            if (spec.slug.lowercase() in existingSlugs) continue
            created.add(http.createTag(slug, spec))
        }
        refreshAll(forceFull = false)
        return created
    }

    // ---- Jobs ----
    suspend fun updateJobNote(id: String, expectedVersion: Int, note: String) {
        requireHttp().updateJobNote(requireSlug(), id, expectedVersion, note)
        refreshAll(forceFull = false)
    }

    suspend fun retryJob(id: String) {
        requireHttp().retryJob(requireSlug(), id)
        refreshAll(forceFull = false)
    }

    suspend fun reviewDoneJob(id: String) {
        requireHttp().reviewDoneJob(requireSlug(), id)
        refreshAll(forceFull = false)
    }

    suspend fun cancelJob(id: String) {
        requireHttp().cancelJob(requireSlug(), id)
        refreshAll(forceFull = false)
    }

    suspend fun deleteJob(id: String) {
        requireHttp().deleteJob(requireSlug(), id)
        refreshAll(forceFull = false)
    }

    suspend fun restoreJob(id: String) {
        requireHttp().restoreJob(requireSlug(), id)
        refreshAll(forceFull = false)
    }

    // ---- Drops ----
    suspend fun keepDrop(id: String) {
        requireHttp().keepDrop(requireSlug(), id)
        refreshAll(forceFull = false)
    }

    suspend fun unkeepDrop(id: String) {
        requireHttp().unkeepDrop(requireSlug(), id)
        refreshAll(forceFull = false)
    }

    suspend fun deleteDrop(id: String) {
        requireHttp().deleteDrop(requireSlug(), id)
        refreshAll(forceFull = false)
    }

    suspend fun restoreDrop(id: String) {
        requireHttp().restoreDrop(requireSlug(), id)
        refreshAll(forceFull = false)
    }

    // ---- Tokens, Policies & Webhooks ----
    suspend fun mintAgentToken(
        label: String,
        mode: String,
        kind: String,
        allowAllTags: Boolean,
        selectedTagIds: List<String>,
        visibilities: List<String>,
    ): MintedToken {
        val slug = requireSlug()
        val effectiveKind = if (mode == "drop_only" || !allowAllTags) "api" else kind
        val scopes = if (mode == "drop_only" || !allowAllTags) listOf("draft") else listOf("read", "draft")
        val vis = visibilities.ifEmpty { listOf("private") }
        val minted = requireHttp().mintToken(effectiveKind, label.trim(), scopes, listOf(slug), vis)
        val allowedTags = when {
            mode == "drop_only" -> emptyList()
            allowAllTags -> listOf("*")
            else -> selectedTagIds
        }
        requireHttp().createPolicy(slug, minted.id, mode, allowedTags)
        refreshAll(forceFull = false)
        return minted
    }

    suspend fun switchPolicyMode(tokenId: String, mode: String) {
        val allowed = if (mode == "drop_only") emptyList() else listOf("*")
        requireHttp().updatePolicy(requireSlug(), tokenId, mode, allowed)
        refreshAll(forceFull = false)
    }

    suspend fun revokeAgent(tokenId: String) {
        val http = requireHttp()
        http.deletePolicy(requireSlug(), tokenId)
        http.revokeToken(tokenId)
        refreshAll(forceFull = false)
    }

    suspend fun createWebhook(
        agentTokenId: String,
        label: String,
        url: String,
        secret: String,
        currentPassword: String,
    ) {
        requireHttp().createWebhook(requireSlug(), agentTokenId, label, url, secret, currentPassword)
        refreshAll(forceFull = false)
    }

    suspend fun updateWebhook(
        id: String,
        label: String,
        url: String,
        enabled: Boolean,
        secret: String?,
        currentPassword: String,
    ) {
        requireHttp().updateWebhook(requireSlug(), id, label, url, enabled, secret, currentPassword)
        refreshAll(forceFull = false)
    }

    suspend fun deleteWebhook(id: String, currentPassword: String) {
        requireHttp().deleteWebhook(requireSlug(), id, currentPassword)
        refreshAll(forceFull = false)
    }

    suspend fun pingWebhook(id: String): PingResult {
        val res = requireHttp().pingWebhook(requireSlug(), id)
        refreshAll(forceFull = false)
        return res
    }

    // ---- Preferences & Profile ----
    suspend fun saveAppUrls(urls: Map<String, String>) {
        val clean = urls.entries
            .mapNotNull { (k, v) ->
                val ck = k.trim().lowercase()
                val cv = v.trim()
                if (ck.isNotEmpty() && cv.isNotEmpty()) ck to cv else null
            }
            .toMap()
        requireHttp().putPreferences(requireSlug(), AppPreferences(app_urls = clean), _prefsVersion.value)
        refreshAll(forceFull = false)
    }

    suspend fun updateDisplayName(name: String) {
        requireHttp().patchProfile(displayName = name.trim())
        val profile = requireHttp().getProfile()
        session.update { it.copy(displayName = profile.display_name) }
    }

    suspend fun changePassword(currentPassword: String, newPassword: String) {
        requireHttp().patchProfile(password = newPassword, currentPassword = currentPassword)
    }

    // ---- File Download Cache ----
    suspend fun downloadFile(apiPath: String, fileName: String, sha256: String): File {
        val safe = Formatters.sanitizeFilename(fileName)
        val cacheDir = File(context.cacheDir, "downloads").apply { mkdirs() }
        val key = sha256.take(12).ifEmpty { UUID.randomUUID().toString().take(8) }
        val dest = File(cacheDir, "${key}_$safe")
        if (dest.exists() && dest.length() > 0L) return dest
        return requireHttp().downloadToFile(apiPath, dest)
    }

    fun fileApiPath(isDrop: Boolean, parentId: String, fileId: String, download: Boolean = false): String {
        val slug = PlopHttp.enc(requireSlug())
        val seg = if (isDrop) "drops" else "jobs"
        val suffix = if (download) "?download=1" else ""
        return "/households/$slug/$seg/${PlopHttp.enc(parentId)}/files/${PlopHttp.enc(fileId)}$suffix"
    }
}
