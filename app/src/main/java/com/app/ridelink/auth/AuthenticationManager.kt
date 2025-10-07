package com.app.ridelink.auth

import android.content.Intent
import com.app.ridelink.data.model.User
import com.app.ridelink.data.repository.AuthRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

sealed class AuthState {
    object Loading : AuthState()
    object Unauthenticated : AuthState()
    data class Authenticated(val user: User) : AuthState()
    data class Error(val message: String) : AuthState()
}

@Singleton
class AuthenticationManager @Inject constructor(
    private val authRepository: AuthRepository
) {
    // We use Dispatchers.IO for the repository calls to Firestore and Auth
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val _authState = MutableStateFlow<AuthState>(AuthState.Loading)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    private val _currentUser = MutableStateFlow<User?>(null)
    val currentUser: StateFlow<User?> = _currentUser.asStateFlow()

    // Toggle prototype bypass for local/dev builds
    private val isPrototypeMode = true

    init {
        // Start observing the Firebase Auth state immediately
        observeAuthenticationStatus()
    }

    /**
     * Observe the Firebase Auth state stream. This replaces the manual check.
     */
    private fun observeAuthenticationStatus() {
        scope.launch {
            // getAuthState() returns a Flow<FirebaseUser?> from AuthRepository
            authRepository.getAuthState().collectLatest { firebaseUser ->
                if (firebaseUser != null) {
                    try {
                        // 1. Fetch the full User document from Firestore
                        var user = authRepository.getCurrentUserFromFirestore(firebaseUser.uid)

                        if (user == null) {
                            // 2. FIX: Profile document is missing (first sign-in via Google/Email)
                            val baseUser = User(
                                id = firebaseUser.uid,
                                email = firebaseUser.email ?: "",
                                displayName = firebaseUser.displayName,
                                photoUrl = firebaseUser.photoUrl?.toString(),
                                phoneNumber = firebaseUser.phoneNumber,
                                isEmailVerified = firebaseUser.isEmailVerified
                            )

                            // Create the missing profile document
                            authRepository.createOrUpdateProfile(baseUser)

                            // Re-fetch the newly created profile
                            user = authRepository.getCurrentUserFromFirestore(firebaseUser.uid)
                        }

                        if (user != null) {
                            _currentUser.value = user
                            _authState.value = AuthState.Authenticated(user)
                        } else {
                            // Should not happen after attempt to create, but keeps fallback
                            _authState.value = AuthState.Error("Profile creation failed. Please re-authenticate.")
                            // REMOVED: authRepository.signOut() - let the user retry from the login screen
                        }
                    } catch (e: Exception) {
                        _authState.value = AuthState.Error(e.message ?: "Data fetch failed")
                    }
                } else {
                    _currentUser.value = null
                    _authState.value = AuthState.Unauthenticated
                }
            }
        }
    }

    /** Sign in using email & password */
    fun signInWithEmail(email: String, password: String) {
        scope.launch {
            _authState.value = AuthState.Loading // Set loading state manually
            val result = authRepository.signInWithEmail(email, password)

            // If authentication fails, display error. If successful, the observer handles the state change.
            if (result.isFailure) {
                _authState.value = AuthState.Error(
                    result.exceptionOrNull()?.message ?: "Sign in failed"
                )
            }
        }
    }

    /** Google Sign-in */
    fun getGoogleSignInIntent() = authRepository.getGoogleSignInIntent()

    fun handleGoogleSignInResult(data: Intent?) {
        scope.launch {
            _authState.value = AuthState.Loading
            val result = authRepository.handleGoogleSignInResult(data)

            if (result.isFailure) {
                _authState.value = AuthState.Error(
                    result.exceptionOrNull()?.message ?: "Google sign-in failed"
                )
            }
        }
    }

    /** Register new user */
    fun registerWithEmail(email: String, password: String, displayName: String) {
        scope.launch {
            _authState.value = AuthState.Loading
            val result = authRepository.registerWithEmail(email, password, displayName)

            if (result.isFailure) {
                _authState.value = AuthState.Error(
                    result.exceptionOrNull()?.message ?: "Registration failed"
                )
            }
        }
    }

    /** Sign out user */
    fun signOut() {
        scope.launch {
            // The observer will handle the state change back to Unauthenticated
            authRepository.signOut()
        }
    }

    /** Refresh current user data */
    fun refreshUser() {
        // Since we are observing the auth state, the best way to refresh is to trigger the
        // full fetch manually if needed, or rely on the observer if Firebase Auth token changes.
        // Forcing a data fetch here if a user is already authenticated:
        _currentUser.value?.id?.let { userId ->
            scope.launch {
                try {
                    val user = authRepository.getCurrentUserFromFirestore(userId)
                    if (user != null) {
                        _currentUser.value = user
                        _authState.value = AuthState.Authenticated(user)
                    }
                } catch (e: Exception) {
                    // Log or handle refresh error silently
                }
            }
        }
    }

    /** Reset password */
    fun sendPasswordResetEmail(email: String, onResult: (Boolean, String?) -> Unit) {
        scope.launch {
            try {
                val result = authRepository.sendPasswordResetEmail(email)
                if (result.isSuccess) {
                    onResult(true, null)
                } else {
                    onResult(false, result.exceptionOrNull()?.message ?: "Failed to send reset email")
                }
            } catch (e: Exception) {
                onResult(false, e.message ?: "Unexpected error occurred")
            }
        }
    }


    fun bypassLoginForPrototyping(
        email: String = "tester@ridelink.dev",
        displayName: String = "Prototype User"
    ) {
        if (!isPrototypeMode) {
            _authState.value = AuthState.Error("Prototype mode is disabled")
            return
        }

        scope.launch {
            _authState.value = AuthState.Loading
            try {
                val fakeUser = User(
                    id = "proto_${System.currentTimeMillis()}",
                    email = email,
                    displayName = displayName,
                    isEmailVerified = true,
                    // Use system time for proto user creation, Firestore timestamp is handled elsewhere
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )

                // Save to Firestore to simulate a persistent user record
                authRepository.saveUserToFirestore(fakeUser)

                _currentUser.value = fakeUser
                _authState.value = AuthState.Authenticated(fakeUser)
            } catch (e: Exception) {
                _authState.value = AuthState.Error("Prototype login failed: ${e.message}")
            }
        }
    }


    fun clearError() {
        if (_authState.value is AuthState.Error) {
            // If there's an error, revert to unauthenticated only if there's no current user
            if (_currentUser.value == null) {
                _authState.value = AuthState.Unauthenticated
            } else {
                _authState.value = AuthState.Authenticated(_currentUser.value!!)
            }
        }
    }

    fun isPrototypeModeEnabled(): Boolean = isPrototypeMode
}