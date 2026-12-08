package com.laterbox.app.auth

import androidx.room.withTransaction
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.intelligence.LaterboxEiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class AccountSessionState(
    val isSignedIn: Boolean = false,
    val uid: String = "",
    val email: String = "",
    val displayName: String = "",
    val photoUrl: String? = null,
    val isLoading: Boolean = false,
    val lastSyncAtMs: Long = 0L,
    val statusMessage: String? = null,
    val errorMessage: String? = null
) {
    val accountScope: String
        get() = if (isSignedIn && uid.isNotBlank()) "account:$uid" else "guest"
}

data class FirebaseAccountUser(
    val uid: String,
    val email: String,
    val isAnonymous: Boolean,
    val displayName: String = "",
    val photoUrl: String? = null
)

/**
 * Abstraction over Firebase Auth so unit tests can exercise email/password, anonymous-to-account
 * linking, account switching, and sign-out isolation cleanly without network calls.
 */
interface FirebaseAccountGateway {
    fun currentUser(): FirebaseAccountUser?
    suspend fun currentAnonymousToken(forceRefresh: Boolean = false): String?
    suspend fun currentUserIdToken(forceRefresh: Boolean = false): String?
    suspend fun signInWithEmail(email: String, password: String): FirebaseAccountUser
    suspend fun createAccountOrLinkGuest(email: String, password: String): Pair<FirebaseAccountUser, String?>
    suspend fun signInWithGoogleIdToken(idToken: String): FirebaseAccountUser
    suspend fun sendPasswordResetEmail(email: String)
    suspend fun signOut()
}

class DefaultFirebaseAccountGateway : FirebaseAccountGateway {

    private fun auth(): FirebaseAuth? = runCatching { FirebaseAuth.getInstance() }.getOrNull()

    private fun com.google.firebase.auth.FirebaseUser.toAccountUser(): FirebaseAccountUser =
        FirebaseAccountUser(
            uid = uid,
            email = email.orEmpty(),
            isAnonymous = isAnonymous,
            displayName = displayName.orEmpty(),
            photoUrl = photoUrl?.toString()?.takeIf { it.isNotBlank() }
        )

    override fun currentUser(): FirebaseAccountUser? {
        val user = auth()?.currentUser ?: return null
        return user.toAccountUser()
    }

    override suspend fun currentAnonymousToken(forceRefresh: Boolean): String? {
        val user = auth()?.currentUser ?: return null
        if (!user.isAnonymous) return null
        return runCatching { awaitIdToken(user, forceRefresh) }.getOrNull()
    }

    override suspend fun currentUserIdToken(forceRefresh: Boolean): String? {
        val user = auth()?.currentUser ?: return null
        if (user.isAnonymous) return null
        return runCatching { awaitIdToken(user, forceRefresh) }.getOrNull()
    }

    override suspend fun signInWithEmail(email: String, password: String): FirebaseAccountUser {
        val firebaseAuth = auth() ?: throw IllegalStateException("Firebase Auth unavailable")
        val result = awaitTask(firebaseAuth.signInWithEmailAndPassword(email.trim(), password))
        val user = result.user ?: throw IllegalStateException("Sign-in succeeded without user")
        return user.toAccountUser()
    }

    override suspend fun createAccountOrLinkGuest(email: String, password: String): Pair<FirebaseAccountUser, String?> {
        val firebaseAuth = auth() ?: throw IllegalStateException("Firebase Auth unavailable")
        val cleanEmail = email.trim()
        val existing = firebaseAuth.currentUser
        if (existing != null && existing.isAnonymous) {
            val guestToken = runCatching { awaitIdToken(existing, false) }.getOrNull()
            val linked = runCatching {
                awaitTask(existing.linkWithCredential(EmailAuthProvider.getCredential(cleanEmail, password)))
            }
            if (linked.isSuccess) {
                val user = linked.getOrThrow().user
                    ?: throw IllegalStateException("Account link succeeded without user")
                return user.toAccountUser() to guestToken
            }
            // Fall through to standard account creation if link fails (e.g. email already in use or unlinked)
            val created = awaitTask(firebaseAuth.createUserWithEmailAndPassword(cleanEmail, password))
            val user = created.user ?: throw IllegalStateException("Account creation succeeded without user")
            return user.toAccountUser() to guestToken
        }
        val created = awaitTask(firebaseAuth.createUserWithEmailAndPassword(cleanEmail, password))
        val user = created.user ?: throw IllegalStateException("Account creation succeeded without user")
        return user.toAccountUser() to null
    }

    override suspend fun signInWithGoogleIdToken(idToken: String): FirebaseAccountUser {
        val firebaseAuth = auth() ?: throw IllegalStateException("Firebase Auth unavailable")
        val cred = GoogleAuthProvider.getCredential(idToken, null)
        val result = awaitTask(firebaseAuth.signInWithCredential(cred))
        val user = result.user ?: throw IllegalStateException("Google sign-in succeeded without user")
        return user.toAccountUser()
    }

    override suspend fun sendPasswordResetEmail(email: String) {
        val firebaseAuth = auth() ?: throw IllegalStateException("Firebase Auth unavailable")
        awaitTask(firebaseAuth.sendPasswordResetEmail(email.trim()))
    }

    override suspend fun signOut() {
        auth()?.signOut()
    }

    private suspend fun awaitIdToken(
        user: com.google.firebase.auth.FirebaseUser,
        forceRefresh: Boolean
    ): String? = suspendCancellableCoroutine { cont ->
        user.getIdToken(forceRefresh).addOnCompleteListener { task ->
            if (!cont.isActive) return@addOnCompleteListener
            if (task.isSuccessful) {
                cont.resume(task.result?.token?.takeIf { it.isNotBlank() })
            } else {
                cont.resumeWithException(task.exception ?: IllegalStateException("Token fetch failed"))
            }
        }
    }

    private suspend fun <T> awaitTask(task: com.google.android.gms.tasks.Task<T>): T =
        suspendCancellableCoroutine { cont ->
            task.addOnCompleteListener { done ->
                if (!cont.isActive) return@addOnCompleteListener
                if (done.isSuccessful) {
                    cont.resume(done.result)
                } else {
                    cont.resumeWithException(done.exception ?: IllegalStateException("Auth task failed"))
                }
            }
        }
}

/**
 * Coordinates optional Laterbox Account sign-in, strict per-UID Room data isolation,
 * anonymous-to-account session linking, cloud deletion, and extra request headers.
 */
class LaterboxAccountManager(
    private val database: LaterboxDatabase,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val gateway: FirebaseAccountGateway = DefaultFirebaseAccountGateway(),
    private val eiClientProvider: () -> LaterboxEiClient? = { null },
    private val onRequestSync: suspend () -> Unit = {}
) {
    private val authMutex = Mutex()
    private val _state = MutableStateFlow(AccountSessionState())
    val state: StateFlow<AccountSessionState> = _state.asStateFlow()

    suspend fun refreshSessionFromStorage(): AccountSessionState {
        val prefs = userPreferencesRepository.userPreferencesFlow.first()
        val liveUser = gateway.currentUser()?.takeIf { !it.isAnonymous }
        val uid = liveUser?.uid?.takeIf { it.isNotBlank() } ?: prefs.accountUid
        val email = liveUser?.email?.takeIf { it.isNotBlank() } ?: prefs.accountEmail
        val displayName = liveUser?.displayName?.takeIf { it.isNotBlank() } ?: prefs.accountDisplayName
        val photoUrl = liveUser?.photoUrl?.takeIf { it.isNotBlank() } ?: prefs.accountPhotoUrl
        if (liveUser != null && (
                liveUser.uid != prefs.accountUid ||
                    liveUser.displayName != prefs.accountDisplayName ||
                    liveUser.photoUrl != prefs.accountPhotoUrl
                )
        ) {
            userPreferencesRepository.setSignedInAccount(
                uid = liveUser.uid,
                email = liveUser.email,
                displayName = displayName,
                photoUrl = photoUrl
            )
        }
        val next = AccountSessionState(
            isSignedIn = uid.isNotBlank(),
            uid = uid,
            email = email,
            displayName = displayName,
            photoUrl = photoUrl,
            isLoading = false,
            lastSyncAtMs = prefs.lastEiSyncAtMs
        )
        _state.value = next
        return next
    }

    suspend fun activeAccountScope(): String =
        userPreferencesRepository.userPreferencesFlow.first().accountScope

    suspend fun resolveUserToken(forceRefresh: Boolean = false): String? =
        gateway.currentUserIdToken(forceRefresh)?.trim()?.takeIf { it.isNotEmpty() }

    suspend fun resolveExtraEiHeaders(forceRefresh: Boolean = false): Map<String, String> {
        val headers = linkedMapOf<String, String>()
        val installId = runCatching { userPreferencesRepository.getOrCreateInstallId() }.getOrNull().orEmpty()
        if (installId.isNotBlank()) {
            headers[LaterboxEiClient.HEADER_INSTALL_ID] = installId
        }
        val userToken = resolveUserToken(forceRefresh)
        if (!userToken.isNullOrBlank()) {
            headers[LaterboxEiClient.HEADER_USER_TOKEN] = userToken
        }
        return headers
    }

    suspend fun signInWithEmail(email: String, password: String): Result<AccountSessionState> {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank() || password.length < 6) {
            val msg = "Enter a valid email and a password of at least 6 characters."
            _state.update { it.copy(errorMessage = msg, statusMessage = null) }
            return Result.failure(IllegalArgumentException(msg))
        }
        return authMutex.withLock {
            _state.update { it.copy(isLoading = true, errorMessage = null, statusMessage = null) }
            try {
                val previousPrefs = userPreferencesRepository.userPreferencesFlow.first()
                val previousUid = previousPrefs.accountUid.trim()
                val guestToken = gateway.currentAnonymousToken(false)
                val signedUser = gateway.signInWithEmail(cleanEmail, password)
                if (signedUser.uid != previousUid) {
                    // Switching accounts (or moving out of prior session): isolate previous local state
                    if (previousUid.isNotBlank()) {
                        isolateLocalStorageForAccountSwitch()
                    } else {
                        // Moving from guest to an existing account: migrate pending guest signals if desired OR clear conflicting EI cache
                        database.intelligenceDao().clearAllCloudUserProfiles()
                        database.intelligenceDao().clearAllCachedRecommendations()
                        database.intelligenceDao().clearAllSyncCheckpoints()
                        if (!guestToken.isNullOrBlank()) {
                            runCatching {
                                val installId = userPreferencesRepository.getOrCreateInstallId()
                                eiClientProvider()?.linkGuest(guestToken, installId)
                            }
                        }
                    }
                }
                userPreferencesRepository.setSignedInAccount(
                    uid = signedUser.uid,
                    email = signedUser.email.ifBlank { cleanEmail },
                    displayName = signedUser.displayName,
                    photoUrl = signedUser.photoUrl
                )
                runCatching { onRequestSync() }
                val updatedPrefs = userPreferencesRepository.userPreferencesFlow.first()
                val next = AccountSessionState(
                    isSignedIn = true,
                    uid = signedUser.uid,
                    email = signedUser.email.ifBlank { cleanEmail },
                    displayName = signedUser.displayName,
                    photoUrl = signedUser.photoUrl,
                    isLoading = false,
                    lastSyncAtMs = updatedPrefs.lastEiSyncAtMs,
                    statusMessage = "Signed in and synced"
                )
                _state.value = next
                Result.success(next)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val msg = friendlyAuthError(t)
                _state.update { it.copy(isLoading = false, errorMessage = msg) }
                Result.failure(t)
            }
        }
    }

    suspend fun createAccountWithEmail(email: String, password: String): Result<AccountSessionState> {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank() || password.length < 6) {
            val msg = "Enter a valid email and a password of at least 6 characters."
            _state.update { it.copy(errorMessage = msg, statusMessage = null) }
            return Result.failure(IllegalArgumentException(msg))
        }
        return authMutex.withLock {
            _state.update { it.copy(isLoading = true, errorMessage = null, statusMessage = null) }
            try {
                val previousPrefs = userPreferencesRepository.userPreferencesFlow.first()
                val previousUid = previousPrefs.accountUid.trim()
                val (user, guestToken) = gateway.createAccountOrLinkGuest(cleanEmail, password)
                if (previousUid.isNotBlank() && previousUid != user.uid) {
                    isolateLocalStorageForAccountSwitch()
                } else {
                    database.intelligenceDao().clearAllCloudUserProfiles()
                    database.intelligenceDao().clearAllCachedRecommendations()
                    database.intelligenceDao().clearAllSyncCheckpoints()
                }
                userPreferencesRepository.setSignedInAccount(
                    uid = user.uid,
                    email = user.email.ifBlank { cleanEmail },
                    displayName = user.displayName,
                    photoUrl = user.photoUrl
                )
                if (!guestToken.isNullOrBlank()) {
                    val installId = userPreferencesRepository.getOrCreateInstallId()
                    runCatching { eiClientProvider()?.linkGuest(guestToken, installId) }
                }
                runCatching { onRequestSync() }
                val updatedPrefs = userPreferencesRepository.userPreferencesFlow.first()
                val next = AccountSessionState(
                    isSignedIn = true,
                    uid = user.uid,
                    email = user.email.ifBlank { cleanEmail },
                    displayName = user.displayName,
                    photoUrl = user.photoUrl,
                    isLoading = false,
                    lastSyncAtMs = updatedPrefs.lastEiSyncAtMs,
                    statusMessage = "Account created and synced"
                )
                _state.value = next
                Result.success(next)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val msg = friendlyAuthError(t)
                _state.update { it.copy(isLoading = false, errorMessage = msg) }
                Result.failure(t)
            }
        }
    }

    suspend fun signInWithGoogleIdToken(idToken: String): Result<AccountSessionState> {
        return authMutex.withLock {
            _state.update { it.copy(isLoading = true, errorMessage = null, statusMessage = null) }
            try {
                val previousUid = userPreferencesRepository.userPreferencesFlow.first().accountUid.trim()
                val guestToken = gateway.currentAnonymousToken(false)
                val user = gateway.signInWithGoogleIdToken(idToken)
                if (previousUid.isNotBlank() && previousUid != user.uid) {
                    isolateLocalStorageForAccountSwitch()
                } else {
                    database.intelligenceDao().clearAllCloudUserProfiles()
                    database.intelligenceDao().clearAllCachedRecommendations()
                    database.intelligenceDao().clearAllSyncCheckpoints()
                    if (!guestToken.isNullOrBlank()) {
                        val installId = userPreferencesRepository.getOrCreateInstallId()
                        runCatching { eiClientProvider()?.linkGuest(guestToken, installId) }
                    }
                }
                userPreferencesRepository.setSignedInAccount(
                    uid = user.uid,
                    email = user.email,
                    displayName = user.displayName,
                    photoUrl = user.photoUrl
                )
                runCatching { onRequestSync() }
                val updatedPrefs = userPreferencesRepository.userPreferencesFlow.first()
                val next = AccountSessionState(
                    isSignedIn = true,
                    uid = user.uid,
                    email = user.email,
                    displayName = user.displayName,
                    photoUrl = user.photoUrl,
                    isLoading = false,
                    lastSyncAtMs = updatedPrefs.lastEiSyncAtMs,
                    statusMessage = "Signed in and synced"
                )
                _state.value = next
                Result.success(next)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val msg = friendlyAuthError(t)
                _state.update { it.copy(isLoading = false, errorMessage = msg) }
                Result.failure(t)
            }
        }
    }

    suspend fun sendPasswordReset(email: String): Result<Unit> {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter your account email first."))
        }
        return runCatching {
            gateway.sendPasswordResetEmail(cleanEmail)
            _state.update { it.copy(statusMessage = "Password reset email sent to $cleanEmail", errorMessage = null) }
        }.onFailure { t ->
            _state.update { it.copy(errorMessage = friendlyAuthError(t)) }
        }
    }

    /**
     * Signs out of Firebase Auth and wipes all account-scoped local Room data atomically so
     * another user (or guest session) never sees any library, watchlist, history, or EI profile
     * from the signed-out account.
     */
    suspend fun signOutAndIsolate(): Result<AccountSessionState> = authMutex.withLock {
        _state.update { it.copy(isLoading = true, errorMessage = null, statusMessage = null) }
        return try {
            runCatching { gateway.signOut() }
            isolateLocalStorageForAccountSwitch()
            userPreferencesRepository.clearSignedInAccount()
            userPreferencesRepository.setPersonalizationBootstrapped(false)
            val next = AccountSessionState(
                isSignedIn = false,
                uid = "",
                email = "",
                isLoading = false,
                lastSyncAtMs = 0L,
                statusMessage = "Signed out; local account state cleared"
            )
            _state.value = next
            Result.success(next)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            _state.update { it.copy(isLoading = false, errorMessage = t.message ?: "Sign-out failed") }
            Result.failure(t)
        }
    }

    /**
     * Deletes cloud Experience Intelligence / sync data for the active scope and resets local EI tables.
     */
    suspend fun deleteCloudEiData(): Result<Boolean> = authMutex.withLock {
        _state.update { it.copy(isLoading = true, errorMessage = null, statusMessage = null) }
        return try {
            val remoteResult = eiClientProvider()?.deleteAccountData()
                ?: Result.failure(IllegalStateException("Sync service unavailable"))
            if (remoteResult.isFailure) {
                val msg = remoteResult.exceptionOrNull()?.message ?: "Could not delete cloud data right now."
                _state.update { it.copy(isLoading = false, errorMessage = msg) }
                return Result.failure(remoteResult.exceptionOrNull() ?: IllegalStateException(msg))
            }
            withContext(Dispatchers.IO) {
                database.withTransaction {
                    val iDao = database.intelligenceDao()
                    iDao.cancelPendingCloudSignals("account_data_deleted")
                    iDao.clearAllFacets()
                    iDao.clearAllSignals()
                    iDao.clearAllTitleFeedback()
                    iDao.clearAllDismissals()
                    iDao.clearAllCloudUserProfiles()
                    iDao.clearAllCachedRecommendations()
                    iDao.clearAllHomepageCompositionSnapshots()
                    iDao.clearAllSyncCheckpoints()
                }
            }
            userPreferencesRepository.setLastEiSyncAtMs(0L)
            userPreferencesRepository.setPersonalizationBootstrapped(false)
            _state.update {
                it.copy(
                    isLoading = false,
                    lastSyncAtMs = 0L,
                    statusMessage = "Cloud intelligence and sync data deleted",
                    errorMessage = null
                )
            }
            Result.success(true)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            _state.update { it.copy(isLoading = false, errorMessage = t.message ?: "Delete failed") }
            Result.failure(t)
        }
    }

    fun clearMessages() {
        _state.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    internal suspend fun isolateLocalStorageForAccountSwitch() = withContext(Dispatchers.IO) {
        database.withTransaction {
            val iDao = database.intelligenceDao()
            iDao.clearAllFacets()
            iDao.clearAllSignals()
            iDao.clearAllTitleFeedback()
            iDao.clearAllDismissals()
            iDao.clearAllCloudUserProfiles()
            iDao.clearAllCachedRecommendations()
            iDao.clearAllHomepageCompositionSnapshots()
            iDao.clearAllSyncCheckpoints()
            iDao.clearAllSyncTombstones()

            val mDao = database.moviesDao()
            mDao.clearWatchlist()
            mDao.clearWatchHistory()
            mDao.clearRecentlyViewed()
            mDao.clearHiddenTitles()
            mDao.clearSeriesPreferences()
            mDao.clearMediaCollectionCrossRefs()
            mDao.clearViewingReminders()
            mDao.clearSearchHistory()

            val linkDao = database.savedLinkDao()
            linkDao.clearAllLinkCollectionCrossRefs()
            linkDao.clearAllLinks()

            database.collectionDao().clearAllCollections()

            val chatDao = database.chatDao()
            chatDao.clearAllActionPermissions()
            chatDao.clearAllMessages()
            chatDao.clearAllConversations()
        }
    }

    private fun friendlyAuthError(t: Throwable): String {
        val raw = t.message.orEmpty()
        return when {
            raw.contains("ERROR_WRONG_PASSWORD", ignoreCase = true) ||
                raw.contains("INVALID_LOGIN_CREDENTIALS", ignoreCase = true) ->
                "Incorrect email or password."
            raw.contains("ERROR_EMAIL_ALREADY_IN_USE", ignoreCase = true) ->
                "An account already exists with that email. Try signing in instead."
            raw.contains("ERROR_USER_NOT_FOUND", ignoreCase = true) ->
                "No Laterbox account found for that email."
            raw.contains("ERROR_INVALID_EMAIL", ignoreCase = true) ->
                "Please enter a valid email address."
            raw.contains("ERROR_NETWORK_REQUEST_FAILED", ignoreCase = true) ->
                "Check your internet connection and try again."
            raw.isNotBlank() -> raw.take(140)
            else -> "Authentication couldn't be completed right now."
        }
    }
}
