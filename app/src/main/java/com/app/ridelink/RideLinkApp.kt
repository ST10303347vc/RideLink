package com.app.ridelink

import android.app.Application
import com.app.ridelink.auth.AuthenticationManager
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import android.util.Log
import javax.inject.Inject

@HiltAndroidApp
class RideLinkApp : Application() {

    @Inject
    lateinit var authenticationManager: AuthenticationManager

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        Log.d("RideLink", "RideLinkApp: onCreate() called")

        // TODO: Add proper app initialization logic
    }
}