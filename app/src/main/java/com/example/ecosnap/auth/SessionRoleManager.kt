package com.example.ecosnap.auth

import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SessionRoleManager(context: Context) {

    enum class Role(val key: String) {
        USER("USER"),
        ADMIN("ADMIN");

        companion object {
            fun fromKey(value: String?): Role =
                if (value == ADMIN.key) ADMIN else USER
        }
    }

    data class SessionState(
        val isSignedIn: Boolean = false,
        val userName: String = "",
        val userEmail: String = "",
        val photoUrl: String? = null,
        val role: Role = Role.USER
    )

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _sessionState = MutableStateFlow(loadPersistedSession())
    val sessionState: StateFlow<SessionState> = _sessionState.asStateFlow()

    private val _roleState = MutableStateFlow(_sessionState.value.role)
    val roleState: StateFlow<Role> = _roleState.asStateFlow()

    private val _ownerEmailFlow = MutableStateFlow(resolveOwnerEmail(_sessionState.value))
    val ownerEmailFlow: StateFlow<String> = _ownerEmailFlow.asStateFlow()

    fun isAdmin(): Boolean = _sessionState.value.role == Role.ADMIN

    fun isSignedIn(): Boolean = _sessionState.value.isSignedIn

    fun currentRole(): Role = _sessionState.value.role

    fun currentSession(): SessionState = _sessionState.value

    fun currentUserEmail(): String = resolveOwnerEmail(_sessionState.value)

    fun saveGoogleSession(name: String?, email: String, photoUrl: String?) {
        val normalizedEmail = email.trim().lowercase()
        val assignedRole = if (normalizedEmail in ADMIN_EMAILS) Role.ADMIN else Role.USER
        val resolvedName = name?.trim()?.takeIf { it.isNotEmpty() }
            ?: email.substringBefore("@").ifEmpty { "EcoSnap User" }

        prefs.edit()
            .putBoolean(KEY_IS_SIGNED_IN, true)
            .putString(KEY_USER_NAME, resolvedName)
            .putString(KEY_USER_EMAIL, normalizedEmail)
            .putString(KEY_PHOTO_URL, photoUrl)
            .putString(KEY_ACTIVE_ROLE, assignedRole.key)
            .apply()

        val updated = SessionState(
            isSignedIn = true,
            userName = resolvedName,
            userEmail = normalizedEmail,
            photoUrl = photoUrl,
            role = assignedRole
        )
        _sessionState.value = updated
        _roleState.value = assignedRole
        _ownerEmailFlow.value = resolveOwnerEmail(updated)
    }

    suspend fun signOut(context: Context) {
        prefs.edit()
            .putBoolean(KEY_IS_SIGNED_IN, false)
            .remove(KEY_USER_NAME)
            .remove(KEY_USER_EMAIL)
            .remove(KEY_PHOTO_URL)
            .putString(KEY_ACTIVE_ROLE, Role.USER.key)
            .apply()

        val cleared = SessionState(
            isSignedIn = false,
            userName = "",
            userEmail = "",
            photoUrl = null,
            role = Role.USER
        )
        _sessionState.value = cleared
        _roleState.value = Role.USER
        _ownerEmailFlow.value = GUEST_OWNER_EMAIL

        try {
            val credentialManager = CredentialManager.create(context)
            credentialManager.clearCredentialState(ClearCredentialStateRequest())
        } catch (e: Exception) {
            Log.w(TAG, "clearCredentialState warning: ${e.message}")
        }
    }

    private fun resolveOwnerEmail(state: SessionState): String {
        return if (state.isSignedIn && state.userEmail.isNotBlank()) {
            state.userEmail.trim().lowercase()
        } else {
            GUEST_OWNER_EMAIL
        }
    }

    private fun loadPersistedSession(): SessionState {
        val signedIn = prefs.getBoolean(KEY_IS_SIGNED_IN, false)
        val email = prefs.getString(KEY_USER_EMAIL, "").orEmpty().trim().lowercase()
        val name = prefs.getString(KEY_USER_NAME, "").orEmpty()
        val photo = prefs.getString(KEY_PHOTO_URL, null)
        // Re-verify allowlist on load so non-allowlisted accounts never retain ADMIN
        val role = if (signedIn && email in ADMIN_EMAILS) Role.ADMIN else Role.USER
        return SessionState(
            isSignedIn = signedIn,
            userName = name,
            userEmail = email,
            photoUrl = photo,
            role = role
        )
    }

    companion object {
        private const val TAG = "SessionRoleManager"
        private const val PREFS_NAME = "ecosnap_session_role"
        private const val KEY_IS_SIGNED_IN = "is_signed_in"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_USER_EMAIL = "user_email"
        private const val KEY_PHOTO_URL = "photo_url"
        private const val KEY_ACTIVE_ROLE = "active_role"
        const val GUEST_OWNER_EMAIL = "guest_local"

        private val ADMIN_EMAILS = setOf("toexploreall@gmail.com")
    }
}
