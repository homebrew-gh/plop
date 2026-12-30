package com.plop.app.data.session

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.plop.app.data.model.AccountState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

private const val TAG = "SessionStore"

class SessionStore(context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val prefs: SharedPreferences? = open(context) ?: run {
        runCatching {
            File(context.applicationInfo.dataDir, "shared_prefs/$PREFS_NAME.xml").delete()
        }
        open(context)
    }

    private val _state = MutableStateFlow(load())
    val state: StateFlow<AccountState> = _state

    private fun open(context: Context): SharedPreferences? = runCatching {
        EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        ).also { it.getString(KEY_ACCOUNT, null) }
    }.onFailure {
        Log.w(TAG, "Saved session unreadable: ${it.javaClass.simpleName}")
    }.getOrNull()

    private fun load(): AccountState {
        val raw = prefs?.getString(KEY_ACCOUNT, null) ?: return AccountState()
        return runCatching { json.decodeFromString<AccountState>(raw) }.getOrDefault(AccountState())
    }

    fun update(transform: (AccountState) -> AccountState) {
        val next = transform(_state.value)
        _state.value = next
        prefs?.edit()?.putString(KEY_ACCOUNT, json.encodeToString(next))?.commit()
    }

    fun clearAuthKeepAddress() {
        val cur = _state.value
        val prevId = cur.userId.ifBlank { cur.previousUserId }
        val prevName = cur.username.ifBlank { cur.previousUsername }
        update {
            AccountState(
                address = cur.address,
                setupStep = if (cur.address.isNotBlank()) "sign_in" else "",
                previousUserId = prevId,
                previousUsername = prevName,
            )
        }
    }

    private companion object {
        const val PREFS_NAME = "plop_secure_session"
        const val KEY_ACCOUNT = "account_state"
    }
}
