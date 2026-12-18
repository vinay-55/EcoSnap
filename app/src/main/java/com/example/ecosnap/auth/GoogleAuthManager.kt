package com.example.ecosnap.auth

import android.app.Activity
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.example.ecosnap.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException

class GoogleAuthManager(
    private val sessionRoleManager: SessionRoleManager
) {
    sealed class AuthResult {
        data class Success(val session: SessionRoleManager.SessionState) : AuthResult()
        data object Cancelled : AuthResult()
        data class Error(val message: String) : AuthResult()
    }

    suspend fun signInWithGoogle(activity: Activity): AuthResult {
        return try {
            val webClientId = activity.getString(R.string.google_web_client_id)
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(webClientId)
                .setAutoSelectEnabled(false)
                .build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            val credentialManager = CredentialManager.create(activity)
            val result = credentialManager.getCredential(
                context = activity,
                request = request
            )

            val credential = result.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                val email = googleIdTokenCredential.id
                val displayName = googleIdTokenCredential.displayName
                val photoUrl = googleIdTokenCredential.profilePictureUri?.toString()

                sessionRoleManager.saveGoogleSession(
                    name = displayName,
                    email = email,
                    photoUrl = photoUrl
                )
                AuthResult.Success(sessionRoleManager.currentSession())
            } else {
                AuthResult.Error("Unexpected credential type received from Google Sign-In.")
            }
        } catch (_: GetCredentialCancellationException) {
            AuthResult.Cancelled
        } catch (_: NoCredentialException) {
            AuthResult.Error(
                "No Google account available on this device. Add a Google account in device Settings and try again."
            )
        } catch (e: GoogleIdTokenParsingException) {
            Log.e(TAG, "Google ID token parsing failed", e)
            AuthResult.Error("Unable to parse Google ID token: ${e.message ?: "Invalid token"}")
        } catch (e: GetCredentialException) {
            Log.e(TAG, "Credential Manager sign-in failed", e)
            AuthResult.Error("Google Sign-In failed: ${e.errorMessage ?: e.message ?: "Try again"}")
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected sign-in error", e)
            AuthResult.Error("Sign-in error: ${e.message ?: "Unknown error"}")
        }
    }

    companion object {
        private const val TAG = "GoogleAuthManager"
    }
}
