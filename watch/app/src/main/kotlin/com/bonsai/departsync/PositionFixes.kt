package com.bonsai.departsync

import android.annotation.SuppressLint
import android.content.Context
import android.os.Looper
import android.util.Log
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** The time between two position reads. */
const val FIX_MILLIS = 5_000L

/** The tag of the app's lines in the system log. */
internal const val LOG_TAG = "departsync"

/**
 * The watch's position, read about every five seconds while the flow is
 * collected.  It comes from the Fused Location Provider, which takes it from
 * the phone or from the watch's own receiver.  The caller makes sure that
 * the app has the permission for the precise location.  If the provider
 * refuses, the flow ends; collecting it again asks the provider again.
 */
fun positionFixes(context: Context): Flow<Fix> = positionFixes(LocationServices.getFusedLocationProviderClient(context))

/** The fixes from [client]. */
@SuppressLint("MissingPermission")
internal fun positionFixes(client: FusedLocationProviderClient): Flow<Fix> = callbackFlow {
    val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val location = result.lastLocation ?: return
            trySend(
                Fix(
                    Position(location.latitude, location.longitude),
                    // The same clock as SystemClock.elapsedRealtime.
                    location.elapsedRealtimeNanos / 1_000_000,
                    if (location.hasAccuracy()) location.accuracy else Float.MAX_VALUE,
                ),
            )
        }
    }
    val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, FIX_MILLIS).build()
    try {
        client.requestLocationUpdates(request, callback, Looper.getMainLooper()).addOnFailureListener {
            Log.w(LOG_TAG, "no position updates", it)
            close()
        }
    } catch (e: SecurityException) {
        // The permission was taken away between the caller's check and here.
        Log.w(LOG_TAG, "no position updates", e)
        close()
    }
    awaitClose { client.removeLocationUpdates(callback) }
}
