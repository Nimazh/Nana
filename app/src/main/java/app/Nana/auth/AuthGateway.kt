package app.Nana.auth

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import app.Nana.party.OnlineError
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** What the app knows about the account. Rendered from Firebase Auth state only; nothing is ever simulated. */
sealed interface AuthState {
    /** Sign-in isn't possible in this build (no Firebase configuration) or on this device. */
    data class Unavailable(val reason: Reason) : AuthState
    data object SignedOut : AuthState
    data class SignedIn(val uid: String, val name: String?, val email: String?, val photoUrl: String?) : AuthState
    enum class Reason { NOT_CONFIGURED, NO_WEB_CLIENT_ID }
}

sealed interface AuthResult {
    data object Success : AuthResult
    data object Cancelled : AuthResult
    data class Failed(val kind: Kind) : AuthResult
    enum class Kind { NOT_CONFIGURED, NO_ACCOUNT, OFFLINE, PROVIDER, UNKNOWN }
}

interface AuthGateway {
    val state: StateFlow<AuthState>
    /** Shows Google's account chooser (only when the user asked for it). [activity] must be an Activity context. */
    suspend fun signIn(activity: Context): AuthResult
    suspend fun signOut(context: Context)
    /** The current session's Firebase ID token for Nana's own party service. Blocks; never call on the main thread. Null when signed out. */
    fun idToken(refresh: Boolean): String? = null
}

/**
 * Sign in with Google through Credential Manager (GetSignInWithGoogleOption, the branded flow), exchanged for a
 * Firebase session. Firebase keeps the session; Nana never stores tokens. Without google-services.json the Firebase app
 * doesn't exist and the state stays Unavailable(NOT_CONFIGURED).
 */
class FirebaseAuthGateway(context: Context) : AuthGateway {
    private val app = context.applicationContext
    private val firebase: FirebaseApp? = runCatching { FirebaseApp.getApps(app).firstOrNull() ?: FirebaseApp.initializeApp(app) }.getOrNull()
    private val webClientId: String? = app.resources.getIdentifier("default_web_client_id", "string", app.packageName)
        .takeIf { it != 0 }?.let { app.getString(it) }?.takeIf { it.isNotBlank() }
    private val auth: FirebaseAuth? = firebase?.let { runCatching { FirebaseAuth.getInstance(it) }.getOrNull() }
    private val _state = MutableStateFlow(initial())
    override val state: StateFlow<AuthState> = _state.asStateFlow()

    init { auth?.addAuthStateListener { _state.value = initial() } }

    private fun initial(): AuthState = when {
        auth == null -> AuthState.Unavailable(AuthState.Reason.NOT_CONFIGURED)
        webClientId == null -> AuthState.Unavailable(AuthState.Reason.NO_WEB_CLIENT_ID)
        else -> auth.currentUser?.let { u -> AuthState.SignedIn(u.uid, u.displayName, u.email, u.photoUrl?.toString()) } ?: AuthState.SignedOut
    }

    override suspend fun signIn(activity: Context): AuthResult {
        val auth = auth ?: return AuthResult.Failed(AuthResult.Kind.NOT_CONFIGURED)
        val clientId = webClientId ?: return AuthResult.Failed(AuthResult.Kind.NOT_CONFIGURED)
        return try {
            val request = GetCredentialRequest.Builder().addCredentialOption(GetSignInWithGoogleOption.Builder(clientId).build()).build()
            val credential = CredentialManager.create(activity).getCredential(activity, request).credential
            if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL)
                return AuthResult.Failed(AuthResult.Kind.PROVIDER)
            val google = GoogleIdTokenCredential.createFrom(credential.data)
            awaitTask(auth.signInWithCredential(GoogleAuthProvider.getCredential(google.idToken, null)))
            _state.value = initial()
            AuthResult.Success
        } catch (e: GetCredentialCancellationException) {
            AuthResult.Cancelled
        } catch (e: NoCredentialException) {
            AuthResult.Failed(AuthResult.Kind.NO_ACCOUNT)
        } catch (e: GetCredentialException) {
            AuthResult.Failed(AuthResult.Kind.PROVIDER)
        } catch (e: FirebaseNetworkException) {
            AuthResult.Failed(AuthResult.Kind.OFFLINE)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AuthResult.Failed(AuthResult.Kind.UNKNOWN)
        }
    }

    override suspend fun signOut(context: Context) {
        auth?.signOut()
        runCatching { CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest()) }
        _state.value = initial()
    }

    override fun idToken(refresh: Boolean): String? = auth?.currentUser?.let { user ->
        try { com.google.android.gms.tasks.Tasks.await(user.getIdToken(refresh), 15, java.util.concurrent.TimeUnit.SECONDS).token }
        // Offline is not "signed out": let the caller retry.
        catch (e: java.util.concurrent.ExecutionException) { if (e.cause is FirebaseNetworkException) throw OnlineError("network") else null }
        catch (e: java.util.concurrent.TimeoutException) { throw OnlineError("network") }
    }

    private suspend fun <T> awaitTask(task: com.google.android.gms.tasks.Task<T>): T = suspendCancellableCoroutine { cont ->
        task.addOnCompleteListener { t ->
            val ex = t.exception
            if (ex != null) cont.resumeWith(Result.failure(ex)) else cont.resume(t.result)
        }
    }
}
