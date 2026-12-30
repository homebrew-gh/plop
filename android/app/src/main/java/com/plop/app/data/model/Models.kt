package com.plop.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Serializable
data class HealthInfo(
    val status: String = "",
    val app: String = "",
    val version: String = "",
    val contract: String = "",
)

@Serializable
data class UserProfile(
    val id: String = "",
    val username: String = "",
    val display_name: String = "",
    val email: String? = null,
    val email_verified: Boolean = false,
    val role: String = "member",
    val has_password: Boolean = true,
)

@Serializable
data class Household(
    val slug: String,
    val title: String = "",
    val role: String = "contributor",
)

@Serializable
data class TagRecord(
    val id: String,
    val ref: String = "",
    val version: Int = 1,
    val visibility: String = "private",
    val owner_user_id: String = "",
    val slug: String,
    val name: String,
    val icon: String = "tag",
    val color: String = "slate",
    val instructions: String = "",
    val notes: String = "",
    val default_visibility: String = "private",
    val target_app: String? = null,
    val skill_hint: String? = null,
    val expects_review: Boolean = false,
    val auto_expire_days: Int? = null,
    val pinned: Boolean = false,
    val sort_order: Int = 100,
    val created_utc: String = "",
    val updated_utc: String = "",
)

@Serializable
data class TagWrite(
    val slug: String,
    val name: String,
    val icon: String = "tag",
    val color: String = "emerald",
    val instructions: String = "",
    val notes: String = "",
    val default_visibility: String = "private",
    val visibility: String = "private",
    val target_app: String? = null,
    val skill_hint: String? = null,
    val expects_review: Boolean = false,
    val auto_expire_days: Int? = null,
    val pinned: Boolean = true,
    val sort_order: Int = 100,
)

@Serializable
data class FileMeta(
    val id: String,
    val sha256: String = "",
    val name: String,
    val display_mime: String = "application/octet-stream",
    val bytes: Long = 0L,
    val sort_order: Int = 0,
    val created_utc: String = "",
)

@Serializable
data class OutputDrop(
    val id: String,
    val title: String,
    val summary: String = "",
    val source_agent_label: String = "",
    val source_agent_mode: String = "worker",
    val state: String = "new",
    val created_utc: String = "",
    val files: List<FileMeta> = emptyList(),
)

@Serializable
data class JobRecord(
    val id: String,
    val ref: String = "",
    val version: Int = 1,
    val visibility: String = "private",
    val owner_user_id: String = "",
    val tag_id: JsonElement? = null,
    val tag_slug_snapshot: String? = null,
    val instructions_snapshot: String = "",
    val skill_hint_snapshot: String? = null,
    val note: String = "",
    val status: String = "waiting",
    val claimed_by_token_id: String? = null,
    val claimed_by_label: String? = null,
    val lease_expires_utc: String? = null,
    val attempts: Int = 0,
    val max_attempts: Int = 3,
    val result_summary: String? = null,
    val error_message: String? = null,
    val target_app: String? = null,
    val target_ref: String? = null,
    val target_path: String? = null,
    val completed_utc: String? = null,
    val reviewed_utc: String? = null,
    val expires_utc: String? = null,
    val created_utc: String = "",
    val updated_utc: String = "",
    val files: List<FileMeta> = emptyList(),
    val output_drops: List<OutputDrop> = emptyList(),
) {
    val resolvedTagId: String?
        get() = (tag_id as? JsonPrimitive)?.contentOrNull
}

@Serializable
data class DropRecord(
    val id: String,
    val ref: String = "",
    val version: Int = 1,
    val visibility: String = "private",
    val owner_user_id: String = "",
    val title: String,
    val summary: String = "",
    val source_job_id: JsonElement? = null,
    val source_agent_token_id: String? = null,
    val source_agent_label: String = "",
    val source_agent_mode: String = "worker",
    val state: String = "new",
    val kept_utc: String? = null,
    val expires_utc: String? = null,
    val created_utc: String = "",
    val updated_utc: String = "",
    val files: List<FileMeta> = emptyList(),
)

@Serializable
data class MintedToken(
    val id: String,
    val kind: String = "api",
    val label: String = "",
    val scopes: List<String> = emptyList(),
    val households: List<String> = emptyList(),
    val allowed_visibilities: List<String> = emptyList(),
    val last_used_utc: String? = null,
    val created_utc: String = "",
    val token: String? = null,
)

@Serializable
data class AgentPolicy(
    val token_id: String,
    val label: String = "",
    val kind: String = "api",
    val scopes: List<String> = emptyList(),
    val mode: String = "worker",
    val allowed_tag_ids: List<String> = emptyList(),
    val last_seen_utc: String? = null,
    val created_utc: String = "",
    val updated_utc: String = "",
)

@Serializable
data class AgentWebhook(
    val id: String,
    val agent_token_id: String,
    val label: String,
    val url: String,
    val has_secret: Boolean = true,
    val enabled: Boolean = true,
    val last_ping_utc: String? = null,
    val last_status: String? = null,
    val created_utc: String = "",
    val updated_utc: String = "",
)

@Serializable
data class PingResult(
    val ok: Boolean = false,
    val status: String = "",
    val pinged_utc: String = "",
)

@Serializable
data class AppPreferences(
    val app_urls: Map<String, String> = emptyMap(),
)

@Serializable
data class PreferencesResponse(
    val preferences: kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.JsonObject(emptyMap()),
    val version: Int = 0,
    val updated_utc: String? = null,
) {
    fun appUrls(): Map<String, String> {
        val raw = preferences["app_urls"] as? kotlinx.serialization.json.JsonObject ?: return emptyMap()
        return raw.entries.mapNotNull { (k, v) ->
            val str = (v as? JsonPrimitive)?.contentOrNull
            if (str != null) k to str else null
        }.toMap()
    }

    companion object {
        fun mergeAppUrlsPreference(
            existing: kotlinx.serialization.json.JsonObject,
            urls: Map<String, String>,
        ): kotlinx.serialization.json.JsonObject {
            val urlsObj = kotlinx.serialization.json.buildJsonObject {
                for ((k, v) in urls) {
                    val ck = k.trim().lowercase()
                    val cv = v.trim()
                    if (ck.isNotEmpty() && cv.isNotEmpty()) put(ck, JsonPrimitive(cv))
                }
            }
            return kotlinx.serialization.json.JsonObject(existing + ("app_urls" to urlsObj))
        }
    }
}

@Serializable
data class ChangesResponse(
    val changed: List<JsonElement> = emptyList(),
    val removed: List<JsonElement> = emptyList(),
    val next_cursor: String = "",
    val more: Boolean = false,
)

@Serializable
data class UploadedFileRef(
    val sha256: String,
    val name: String,
    val display_mime: String? = null,
)

@Serializable
data class UploadBlobResponse(
    val sha256: String,
    val bytes: Long,
    val mime: String = "application/octet-stream",
)

@Serializable
data class StagedUploadFile(
    val localPath: String,
    val name: String,
    val mime: String,
    val bytes: Long,
)

@Serializable
data class AccountState(
    val address: String = "",
    val token: String? = null,
    val userId: String = "",
    val username: String = "",
    val displayName: String = "",
    val role: String = "member",
    val households: List<Household> = emptyList(),
    val householdSlug: String = "",
    val syncCursor: String? = null,
    val appUrls: Map<String, String> = emptyMap(),
    val setupStep: String = "",
    val pendingAddress: String = "",
    val previousUserId: String = "",
    val previousUsername: String = "",
) {
    val signedIn: Boolean get() = !token.isNullOrBlank() && address.isNotBlank()
    val currentHousehold: Household?
        get() = households.firstOrNull { it.slug == householdSlug } ?: households.firstOrNull()
}

@Serializable
data class LoginResult(
    val status: String = "",
    val token: String? = null,
)

@Serializable
data class TranscribeStatus(
    val enabled: Boolean = false,
)

@Serializable
data class TranscribeResponse(
    val text: String = "",
)

object StarterTags {
    val defaults: List<TagWrite> = listOf(
        TagWrite(
            slug = "paycheck",
            name = "Paycheck",
            icon = "wallet",
            color = "emerald",
            instructions = "Extract pay date, employer, gross pay, taxes/deductions, and net pay using the fiatlife-paycheck skill. Submit as a draft for review in FiatLife and return target_app=\"fiatlife\" with the relative review path.",
            default_visibility = "private",
            visibility = "private",
            target_app = "fiatlife",
            skill_hint = "fiatlife-paycheck",
            expects_review = true,
            pinned = true,
            sort_order = 10,
        ),
        TagWrite(
            slug = "warranty",
            name = "Warranty",
            icon = "shield",
            color = "orange",
            instructions = "Extract product/item, vendor, purchase date, price, serial/model number, and warranty end date using the cypherlog-warranty skill. Save as a draft in CypherLog and return target_app=\"cypherlog\" with the relative review path.",
            default_visibility = "household",
            visibility = "household",
            target_app = "cypherlog",
            skill_hint = "cypherlog-warranty",
            expects_review = true,
            pinned = true,
            sort_order = 20,
        ),
        TagWrite(
            slug = "summarize",
            name = "Summarize",
            icon = "file-text",
            color = "teal",
            instructions = "Read the attached files or note carefully and leave a clean, structured Markdown summary (key takeaways, dates, numbers, and action items) on the From Agents shelf.",
            default_visibility = "private",
            visibility = "private",
            target_app = null,
            skill_hint = null,
            expects_review = false,
            pinned = true,
            sort_order = 30,
        ),
    )
}

@Serializable
data class OutboxStatusDto(
    @SerialName("pending") val pending: String = "pending",
)
