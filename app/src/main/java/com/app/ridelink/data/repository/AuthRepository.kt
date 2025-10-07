package com.app.ridelink.data.repository

import android.content.Context
import android.content.Intent
import com.app.ridelink.R
import com.app.ridelink.auth.GoogleSignInManager
import com.app.ridelink.data.model.User
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.channels.awaitClose
import javax.inject.Inject
import javax.inject.Singleton
import android.util.Log // NEW IMPORT FOR DEBUGGING

sealed class AuthResult {
    data class Success(val user: User) : AuthResult()
    data class Error(val message: String) : AuthResult()
    object Loading : AuthResult()
}

@Singleton
class AuthRepository @Inject constructor(
    private val firebaseAuth: FirebaseAuth,
    private val firestore: FirebaseFirestore,
    private val googleSignInManager: GoogleSignInManager,
    private val context: Context
) {

    // ... (omitted getAuthState and getCurrentUserFromFirestore)

    fun getAuthState(): Flow<com.google.firebase.auth.FirebaseUser?> = callbackFlow {
        val authStateListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            trySend(firebaseAuth.currentUser)
        }
        firebaseAuth.addAuthStateListener(authStateListener)
        awaitClose {
            firebaseAuth.removeAuthStateListener(authStateListener)
        }
    }

    suspend fun getCurrentUserFromFirestore(userId: String): User? {
        return try {
            val doc = firestore.collection("users").document(userId).get().await()
            doc.toObject(User::class.java)
        } catch (e: Exception) {
            null
        }
    }

    fun getGoogleSignInIntent(): Intent = googleSignInManager.getSignInIntent()

    suspend fun handleGoogleSignInResult(data: Intent?): Result<User> {
        return try {
            val accountResult = googleSignInManager.handleSignInResult(data)
            if (accountResult.isSuccess) {
                val account = accountResult.getOrThrow()
                signInWithGoogle(account)
            } else {
                Result.failure(accountResult.exceptionOrNull() ?: Exception("Google Sign-In failed"))
            }
        } catch (e: Exception) {
            Log.e("AuthRepo", "handleGoogleSignInResult failed: ${e.message}", e) // Added Debug Log
            Result.failure(e)
        }
    }

    private suspend fun signInWithGoogle(account: GoogleSignInAccount): Result<User> {
        return try {
            val credential = GoogleAuthProvider.getCredential(account.idToken, null)
            val result = firebaseAuth.signInWithCredential(credential).await()
            val firebaseUser = result.user ?: throw Exception("Authentication failed")

            val user = User(
                id = firebaseUser.uid,
                email = firebaseUser.email ?: "",
                displayName = firebaseUser.displayName,
                photoUrl = firebaseUser.photoUrl?.toString(),
                phoneNumber = firebaseUser.phoneNumber,
                isEmailVerified = firebaseUser.isEmailVerified
            )

            // Attempt to create profile. This is the critical step.
            val profileResult = createOrUpdateProfile(user)
            if (profileResult.isFailure) {
                // Throw the exception from profile creation so it gets caught below
                throw profileResult.exceptionOrNull() ?: Exception("Failed to save user profile to Firestore.")
            }

            Result.success(user)
        } catch (e: Exception) {
            Log.e("AuthRepo", "Google Credential Sign-In/Profile Write Failed: ${e.message}", e) // Added Debug Log
            Result.failure(e)
        }
    }

    // ... (omitted signInWithEmail and registerWithEmail)

    suspend fun signInWithEmail(email: String, password: String): Result<Unit> {
        return try {
            firebaseAuth.signInWithEmailAndPassword(email, password).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun registerWithEmail(email: String, password: String, displayName: String): Result<Unit> {
        return try {
            val result = firebaseAuth.createUserWithEmailAndPassword(email, password).await()
            val firebaseUser = result.user ?: throw Exception("User creation failed")

            val user = User(
                id = firebaseUser.uid,
                email = email,
                displayName = displayName,
                isEmailVerified = firebaseUser.isEmailVerified
            )

            // FIX: Ensure the profile document is created/updated
            createOrUpdateProfile(user)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun sendPasswordResetEmail(email: String): Result<Unit> {
        return try {
            firebaseAuth.sendPasswordResetEmail(email).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun signOut() {
        firebaseAuth.signOut()
        googleSignInManager.signOut()
    }

    /**
     * Replaced simple set() with merge for profile updates.
     */
    suspend fun saveUserToFirestore(user: User) {
        // Use MERGE to avoid accidentally deleting other fields on the User document
        firestore.collection("users").document(user.id).set(user, SetOptions.merge()).await()
    }

    /**
     * Added function to ensure a profile document exists or is created with basic data.
     */
    suspend fun createOrUpdateProfile(user: User): Result<Unit> {
        return try {
            firestore.collection("users").document(user.id).set(user, SetOptions.merge()).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e("AuthRepo", "Firestore createOrUpdateProfile failed: ${e.message}", e) // Added Debug Log
            Result.failure(e)
        }
    }

    // ... (omitted updateUserProfile and other functions)

    suspend fun updateUserProfile(user: User): Result<Unit> {
        return try {
            saveUserToFirestore(user)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateEmail(newEmail: String): Result<Unit> {
        return try {
            val currentUser = firebaseAuth.currentUser
            if (currentUser != null) {
                currentUser.updateEmail(newEmail).await()
                Result.success(Unit)
            } else {
                Result.failure(Exception("No authenticated user"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun changePassword(currentPassword: String, newPassword: String): Result<Unit> {
        return try {
            val user = firebaseAuth.currentUser
            if (user != null && user.email != null) {
                val credential = com.google.firebase.auth.EmailAuthProvider.getCredential(user.email!!, currentPassword)
                user.reauthenticate(credential).await()
                user.updatePassword(newPassword).await()
                Result.success(Unit)
            } else {
                Result.failure(Exception("No authenticated user or email"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

