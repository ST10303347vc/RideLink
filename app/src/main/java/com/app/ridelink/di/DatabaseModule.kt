package com.app.ridelink.di

import android.content.Context
import com.app.ridelink.auth.AuthenticationManager
import com.app.ridelink.auth.GoogleSignInManager
import com.app.ridelink.data.repository.AuthRepository
import com.app.ridelink.data.repository.MessagingRepository
import com.app.ridelink.data.repository.RideRepository
import com.app.ridelink.location.LocationManager
import com.app.ridelink.ui.theme.ThemeManager
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideFirebaseAuth(): FirebaseAuth {
        return FirebaseAuth.getInstance()
    }

    @Provides
    @Singleton
    fun provideFirebaseFirestore(): FirebaseFirestore {
        return FirebaseFirestore.getInstance()
    }

    @Provides
    @Singleton
    fun provideGoogleSignInManager(@ApplicationContext context: Context): GoogleSignInManager {
        return GoogleSignInManager(context)
    }

    @Provides
    @Singleton
    fun provideAuthRepository(
        firebaseAuth: FirebaseAuth,
        firestore: FirebaseFirestore,
        googleSignInManager: GoogleSignInManager,
        @ApplicationContext context: Context
    ): AuthRepository {
        // AuthRepository is now independent of Room DAOs.
        // FIX: Replaced class name with injected instance
        return AuthRepository(firebaseAuth, firestore, googleSignInManager, context)
    }

    @Provides
    @Singleton
    fun provideAuthenticationManager(
        authRepository: AuthRepository
    ): AuthenticationManager {
        return AuthenticationManager(authRepository)
    }

    @Provides
    @Singleton
    fun provideLocationManager(@ApplicationContext context: Context): LocationManager {
        return LocationManager(context)
    }

    @Provides
    @Singleton
    fun provideMessagingRepository(
        firestore: FirebaseFirestore,
        auth: FirebaseAuth
    ): MessagingRepository {
        // MessagingRepository will need to be updated to accept Firestore and Auth, not DAOs.
        // We will pass the new dependencies here and update the class signature next.
        return MessagingRepository(firestore, auth)
    }

    @Provides
    @Singleton
    fun provideThemeManager(@ApplicationContext context: Context): ThemeManager {
        return ThemeManager(context)
    }

    @Provides
    @Singleton
    fun provideRideRepository(
        firestore: FirebaseFirestore
    ): RideRepository {
        // RideRepository is now clean and ready to accept the Firestore dependency only.
        return RideRepository(firestore)
    }
}
