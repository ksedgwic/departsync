package com.bonsai.departsync

import com.bonsai.departsync.dial.DIAL_REACH_SECONDS
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.io.IOException
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** A place on the ground, in degrees. */
@Serializable
data class Position(val latitude: Double, val longitude: Double)

/**
 * A fix: the watch's position as it was read at [clockMillis] on the app's
 * clock.  [accuracyMetres] is the radius that Android gives for it: the true
 * position is within that radius about two times in three.
 */
data class Fix(val position: Position, val clockMillis: Long, val accuracyMetres: Float)

/** A fix with a larger accuracy radius than this is not used. */
const val MAX_FIX_ACCURACY_METRES = 100f

/** The user's mark is drawn as old when the last fix is older than this. */
const val FIX_OLD_AFTER_MILLIS = 30_000L

/** The user's mark is not drawn when the last fix is older than this. */
const val FIX_DROPPED_AFTER_MILLIS = 300_000L

/**
 * The seconds of walking that the dial counts for each metre of straight
 * line until it has a walking route.  A walking route on city streets gives
 * about this much.
 */
const val ROUGH_WALK_SECONDS_PER_METRE = 1.0

/** The server's answer to a walk request: the time of the walking route. */
@Serializable
data class WalkAnswer(val seconds: Int)

private const val EARTH_RADIUS_METRES = 6_371_000.0

/** The straight-line distance between two places in metres. */
fun metresBetween(a: Position, b: Position): Double {
    val latitudeA = Math.toRadians(a.latitude)
    val latitudeB = Math.toRadians(b.latitude)
    val halfChord = sin((latitudeB - latitudeA) / 2).pow(2) +
        cos(latitudeA) * cos(latitudeB) * sin(Math.toRadians(b.longitude - a.longitude) / 2).pow(2)
    return 2 * EARTH_RADIUS_METRES * asin(sqrt(halfChord))
}

/**
 * The seconds a user at [from] needs to board at [target]'s stop: the walk
 * to the entrance, which takes [walkSecondsPerMetre] for each metre of
 * straight line, and the way from the entrance to the platform.
 */
fun secondsToStop(target: Target, from: Position, walkSecondsPerMetre: Double): Int {
    val walk = metresBetween(from, target.entrance) * walkSecondsPerMetre
    return walk.roundToInt() + target.secondsToPlatform
}

/**
 * Whether the dial asks for a walking route from [fix] when the app's clock
 * shows [clockMillis].  It does not ask from an old fix.  It does not ask
 * when the entrance is within the fix's accuracy radius: the straight line
 * is then no measure of the walk.  It does not ask when the user is too far
 * away for a mark on the dial.
 */
internal fun asksWalkFrom(target: Target, fix: Fix, clockMillis: Long): Boolean =
    clockMillis - fix.clockMillis <= FIX_OLD_AFTER_MILLIS &&
        metresBetween(fix.position, target.entrance) > fix.accuracyMetres &&
        secondsToStop(target, fix.position, ROUGH_WALK_SECONDS_PER_METRE) <= DIAL_REACH_SECONDS

/**
 * The seconds of walking for each metre of straight line to [target]'s
 * entrance, from one walking route: the route's time, divided by the
 * straight line from the route's start.  [fixes] gives the dial's latest fix
 * and then each later one.  The route is asked for with [route] from the
 * first fix that [asksWalkFrom] accepts.  After a request that failed, the
 * next one is made [RETRY_MILLIS] later from the fix of that time.
 */
suspend fun askWalkSecondsPerMetre(
    target: Target,
    fixes: Flow<Fix>,
    route: suspend (from: Position) -> WalkAnswer,
    clockMillis: () -> Long,
): Double {
    while (true) {
        val fix = fixes.first { asksWalkFrom(target, it, clockMillis()) }
        val seconds = try {
            route(fix.position).seconds
        } catch (e: IOException) {
            0
        } catch (e: SerializationException) {
            0
        }
        // A route of no time gives no measure of the walk and counts as failed.
        if (seconds > 0) return seconds / metresBetween(fix.position, target.entrance)
        waitUntil(clockMillis() + RETRY_MILLIS, clockMillis)
    }
}
