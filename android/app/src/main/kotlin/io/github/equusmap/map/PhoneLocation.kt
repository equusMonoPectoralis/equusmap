package io.github.equusmap.map

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** GPS through the platform's LocationManager. No Google Play Services, and no network positioning. */
class PhoneLocation(private val context: Context) {
    private val manager = context.getSystemService(LocationManager::class.java)

    val allowed get() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val enabled get() = manager.isProviderEnabled(LocationManager.GPS_PROVIDER)

    @SuppressLint("MissingPermission") // checked by [allowed]
    fun last(): Location? = if (allowed) manager.getLastKnownLocation(LocationManager.GPS_PROVIDER) else null

    @SuppressLint("MissingPermission") // checked by [allowed]
    fun updates(intervalMillis: Long = 1000): Flow<Location> = callbackFlow {
        if (!allowed || LocationManager.GPS_PROVIDER !in manager.allProviders) {
            close()
            return@callbackFlow
        }
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) { trySend(location) }
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit

            @Deprecated("Called by Android 10 only; the default would crash there")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, intervalMillis, 0f, listener, Looper.getMainLooper())
        awaitClose { manager.removeUpdates(listener) }
    }
}
