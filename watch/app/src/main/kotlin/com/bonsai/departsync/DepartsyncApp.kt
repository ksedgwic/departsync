package com.bonsai.departsync

import android.app.Application
import kotlinx.coroutines.flow.Flow
import java.io.File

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

/** The file in the app's own storage that keeps the targets set up on the watch. */
internal const val SAVED_TARGETS_FILE = "targets.json"

/**
 * The app.  The activity takes the targets, the logos, the position and the
 * requests to the server from it, so that the unit tests can run the
 * activity in an app with targets of their own, whose requests are not sent.
 */
open class DepartsyncApp : Application() {
    /**
     * The targets that the app was built with: those of the build's targets
     * file, or the sample targets.  A targets file with an empty list gives
     * none.  The app does not start with a targets file that it cannot read.
     */
    open val builtTargets: List<Target> by lazy { targetsFromJson(BuildConfig.LOCAL_TARGETS) ?: SAMPLE_TARGETS }

    /** The app's targets: those of the build, and those that the user set up on the watch. */
    val targets: TargetList by lazy { TargetList(builtTargets, SavedTargets(File(filesDir, SAVED_TARGETS_FILE))) }

    /** The agencies' logos, which the app keeps in its own storage. */
    val logos: Logos by lazy { Logos(File(filesDir, LOGOS_DIRECTORY), ::logoFileOf) }

    /** The logo file of [agency] from the server the app was built for; see [LogoClient.fetch]. */
    open suspend fun logoFileOf(agency: String): ByteArray? =
        LogoClient(BuildConfig.SERVER, BuildConfig.ACCESS_TOKEN).fetch(agency)

    /** The watch's position; see [positionFixes]. */
    open fun fixes(): Flow<Fix> = positionFixes(this)

    /** The requests for [target] to the server the app was built for. */
    open fun requestsFor(target: Target): DialRequests =
        serverRequests(BuildConfig.SERVER, BuildConfig.ACCESS_TOKEN, target)

    /** Asks the server the app was built for; see [SetupClient.targets]. */
    open suspend fun targetsTo(destination: String, origin: String?, watchPosition: Position): SetupAnswer =
        SetupClient(BuildConfig.SERVER, BuildConfig.ACCESS_TOKEN).targets(watchPosition, destination, origin)
}
