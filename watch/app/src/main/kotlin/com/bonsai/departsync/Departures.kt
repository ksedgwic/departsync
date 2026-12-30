package com.bonsai.departsync

import com.bonsai.departsync.dial.Departure
import com.bonsai.departsync.dial.DialScene
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.io.IOException

/**
 * A departure of the line named [line] in the feed, at [time] in Unix
 * seconds.  [colour] is what the server sent as the line's colour, or null
 * when it sent none.  The server sends `#rrggbb`, and no colour that is
 * close to black; [sceneAt] checks the form only.
 */
@Serializable
data class TimedDeparture(val line: String, val time: Long, val colour: String? = null)

/** The server's answer to a departures request.  The times are Unix seconds. */
@Serializable
data class DeparturesAnswer(
    /** The server's clock when it answered. */
    @SerialName("server_time") val serverTime: Long,
    /** When the agency made the predictions, if the feed says so. */
    @SerialName("feed_time") val feedTime: Long? = null,
    val departures: List<TimedDeparture>,
)

/**
 * The colour that [answer] gives each line, as 0xAARRGGBB, under the line's
 * name in the feed.  A line is not in it when the server sent no colour with
 * its departures, or one that is not of the form `#rrggbb`.
 */
fun coloursIn(answer: DeparturesAnswer): Map<String, Long> =
    answer.departures.mapNotNull { departure -> departure.colour?.let(::colourOrNull)?.let { departure.line to it } }.toMap()

/**
 * An answer, and what the server's clock was ahead of the app's clock when it
 * came.  The app's clock counts milliseconds from any fixed moment.
 */
data class Reading(val answer: DeparturesAnswer, val clockOffsetMillis: Long)

/** What the app knows about the departures: the last answer, and whether the latest request failed. */
data class Departures(val reading: Reading? = null, val failing: Boolean = false)

/** The time between an answer and the next request. */
const val POLL_MILLIS = 60_000L

/** The time between a failed request and the next one. */
const val RETRY_MILLIS = 15_000L

/** While it waits for the next request, the app looks at its clock this often. */
private const val CLOCK_LOOK_MILLIS = 1_000L

/** Predictions older than this are drawn as old. */
const val OLD_AFTER_SECONDS = 150

const val NOTICE_OFFLINE = "offline"
const val NOTICE_OLD_DATA = "old data"

/**
 * Asks for the departures until it is cancelled, starting from what is known
 * in [initial], and passes each new state to [onChange].  A failed request
 * keeps the last answer.  The time to the next request is counted by
 * [clockMillis].
 */
suspend fun pollDepartures(
    initial: Departures,
    fetch: suspend () -> DeparturesAnswer,
    clockMillis: () -> Long,
    onChange: (Departures) -> Unit,
): Nothing {
    var state = initial
    while (true) {
        state = try {
            val answer = fetch()
            // The server reads its clock just before it answers, and gives it
            // in whole seconds, rounded down.  The answer's time on the way
            // is not known and counts as none.
            Departures(Reading(answer, answer.serverTime * 1000 + 500 - clockMillis()))
        } catch (e: IOException) {
            state.copy(failing = true)
        } catch (e: SerializationException) {
            state.copy(failing = true)
        }
        onChange(state)
        waitUntil(clockMillis() + if (state.failing) RETRY_MILLIS else POLL_MILLIS, clockMillis)
    }
}

/**
 * Waits until [clockMillis] shows [dueMillis].  It looks at the clock once a
 * second.  One long delay would end late after the screen was dimmed: a delay
 * does not count the time the watch's processor sleeps, and the clock does.
 */
internal suspend fun waitUntil(dueMillis: Long, clockMillis: () -> Long) {
    while (true) {
        val left = dueMillis - clockMillis()
        if (left <= 0) return
        delay(minOf(left, CLOCK_LOOK_MILLIS))
    }
}

/**
 * The dial's content for [target] when the app's clock shows [clockMillis].
 * The departures are counted from the server's clock, so a wrong clock on the
 * watch does not move them.  Departures of a line that is not in the target
 * are left out.  A departure has the colour that the server gave with it,
 * so the dial follows a colour that changed after the target was set up.
 * Without one, or with one that is not of the form `#rrggbb`, it has the
 * colour of the target's line.  For a target that the user set up, that is
 * the last colour that the server gave; see [TargetList.recolour].  The
 * user's time is counted from [fix], the last position read.  Without one,
 * or with one that is more than five minutes old, the dial has no user's
 * mark.  [walkSecondsPerMetre] is what a walking route gave for each metre
 * of straight line; without it the user's time is rough.
 */
fun sceneAt(target: Target, departures: Departures, fix: Fix?, walkSecondsPerMetre: Double?, clockMillis: Long): DialScene {
    val reading = departures.reading
    val now = if (reading == null) 0 else (clockMillis + reading.clockOffsetMillis) / 1000
    val old = reading != null &&
        now - (reading.answer.feedTime ?: reading.answer.serverTime) > OLD_AFTER_SECONDS
    val shown = fix?.takeIf { clockMillis - it.clockMillis <= FIX_DROPPED_AFTER_MILLIS }
    return DialScene(
        stop = target.stop,
        via = target.via,
        destination = target.destination,
        userSeconds = shown?.let { secondsToStop(target, it.position, walkSecondsPerMetre ?: ROUGH_WALK_SECONDS_PER_METRE) },
        userRough = shown != null &&
            (walkSecondsPerMetre == null || clockMillis - shown.clockMillis > FIX_OLD_AFTER_MILLIS),
        departures = reading?.answer?.departures.orEmpty().mapNotNull { departure ->
            target.lines[departure.line]?.let { line ->
                val colour = departure.colour?.let(::colourOrNull)
                Departure(if (colour == null) line else line.copy(colour = colour), (departure.time - now).toInt())
            }
        },
        old = old,
        notice = when {
            departures.failing && (reading == null || old) -> NOTICE_OFFLINE
            old -> NOTICE_OLD_DATA
            else -> null
        },
    )
}
