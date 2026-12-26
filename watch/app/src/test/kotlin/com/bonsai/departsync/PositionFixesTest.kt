package com.bonsai.departsync

import android.location.Location
import android.os.Looper
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Status
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.lang.reflect.Proxy

/** The position source against a stand-in for the Fused Location Provider's client. */
@RunWith(RobolectricTestRunner::class)
class PositionFixesTest {
    private var request: LocationRequest? = null
    private var callback: LocationCallback? = null
    private var looper: Looper? = null
    private val removed = mutableListOf<LocationCallback>()

    /** What the stand-in does with a request for updates. */
    private var answer: () -> Task<Void> = { Tasks.forResult(null) }

    private val client = Proxy.newProxyInstance(
        javaClass.classLoader, arrayOf(FusedLocationProviderClient::class.java),
    ) { _, method, arguments ->
        when (method.name) {
            "requestLocationUpdates" -> {
                request = arguments[0] as LocationRequest
                callback = arguments[1] as LocationCallback
                looper = arguments[2] as Looper?
                answer()
            }
            "removeLocationUpdates" -> {
                removed += arguments[0] as LocationCallback
                Tasks.forResult<Void>(null)
            }
            else -> throw UnsupportedOperationException(method.name)
        }
    } as FusedLocationProviderClient

    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val fixes = mutableListOf<Fix>()
    private var ended = false

    private fun collect() {
        scope.launch {
            positionFixes(client).collect { fixes += it }
            ended = true
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun location(latitude: Double, longitude: Double, nanos: Long, accuracy: Float?) = Location("fused").apply {
        this.latitude = latitude
        this.longitude = longitude
        elapsedRealtimeNanos = nanos
        accuracy?.let { this.accuracy = it }
    }

    @Test
    fun itAsksForAPrecisePositionEveryFiveSeconds() {
        collect()
        assertEquals(Priority.PRIORITY_HIGH_ACCURACY, request!!.priority)
        assertEquals(5_000L, request!!.intervalMillis)
        assertSame(Looper.getMainLooper(), looper)
    }

    @Test
    fun aLocationBecomesAFixWithTheClockInMilliseconds() {
        collect()
        callback!!.onLocationResult(LocationResult.create(listOf(location(37.8, -122.27, 12_345_678_901L, 12.5f))))
        assertEquals(listOf(Fix(Position(37.8, -122.27), 12_345L, 12.5f)), fixes)
    }

    @Test
    fun ofSeveralLocationsAtOnceTheLastIsTaken() {
        collect()
        val older = location(37.8, -122.27, 12_000_000_000L, 12.5f)
        val newer = location(37.9, -122.3, 17_000_000_000L, 20f)
        callback!!.onLocationResult(LocationResult.create(listOf(older, newer)))
        assertEquals(listOf(Fix(Position(37.9, -122.3), 17_000L, 20f)), fixes)
    }

    @Test
    fun aLocationWithoutAnAccuracyIsAFixThatIsNotUsed() {
        collect()
        callback!!.onLocationResult(LocationResult.create(listOf(location(37.8, -122.27, 1_000_000_000L, null))))
        assertTrue(fixes.single().accuracyMetres > MAX_FIX_ACCURACY_METRES)
    }

    @Test
    fun whenTheCollectorStopsTheUpdatesAreRemoved() {
        collect()
        assertEquals(0, removed.size)
        scope.cancel()
        shadowOf(Looper.getMainLooper()).idle()
        assertSame(callback, removed.single())
    }

    @Test
    fun whenTheProviderRefusesTheFlowEnds() {
        answer = { Tasks.forException(ApiException(Status(17))) }
        collect()
        assertTrue(ended)
        assertSame(callback, removed.single())
    }

    @Test
    fun whenTheRequestThrowsForAMissingPermissionTheFlowEnds() {
        answer = { throw SecurityException("no permission") }
        collect()
        assertTrue(ended)
    }
}
