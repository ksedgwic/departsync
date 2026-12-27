package com.bonsai.departsync

import android.app.Application
import kotlinx.coroutines.flow.Flow

/** The two requests the dial makes for its target. */
class DialRequests(
    val fetch: suspend () -> DeparturesAnswer,
    val route: suspend (from: Position) -> WalkAnswer,
)

/**
 * The dial's requests for [target] to the departsync server at the address
 * [server].  They carry [accessToken] unless it is empty.
 */
fun serverRequests(server: String, accessToken: String, target: Target): DialRequests {
    val departures = DeparturesClient(server, accessToken)
    val walks = WalkClient(server, accessToken)
    return DialRequests(
        fetch = { departures.fetch(target) },
        route = { walks.route(from = it, to = target.entrance) },
    )
}

/**
 * The app.  The activity takes the targets, the position and the dial's
 * requests from it, so that the unit tests can run the activity in an app
 * with targets of their own, whose requests are not sent.
 */
open class DepartsyncApp : Application() {
    /**
     * The targets of the build's targets file, or the sample targets.  The
     * app does not start with a targets file that it cannot read.
     */
    open val targets: List<Target> by lazy { targetsFromJson(BuildConfig.LOCAL_TARGETS) ?: SAMPLE_TARGETS }

    /** The watch's position; see [positionFixes]. */
    open fun fixes(): Flow<Fix> = positionFixes(this)

    /** The requests for [target] to the server the app was built for. */
    open fun requestsFor(target: Target): DialRequests =
        serverRequests(BuildConfig.SERVER, BuildConfig.ACCESS_TOKEN, target)
}
