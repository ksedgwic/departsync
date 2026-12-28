package com.bonsai.departsync

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * The app in the unit tests; `robolectric.properties` names it.  Its requests
 * are not sent, so a test run does not reach the server that the app was
 * built for.  The dial's requests do not end.  Its targets and its position
 * are the test's.
 */
class TestApp : DepartsyncApp() {
    /** One target, so that the dial opens at once, unless a test sets others. */
    override var builtTargets: List<Target> = listOf(TO_HARBOR)

    /** The position that the activity reads when it has the permission. */
    val position = MutableSharedFlow<Fix>(extraBufferCapacity = 8)

    /** The targets for which an activity has taken the dial's requests from the app. */
    val requestsTaken = mutableListOf<Target>()

    override fun fixes(): Flow<Fix> = position

    override fun requestsFor(target: Target): DialRequests {
        requestsTaken += target
        return DialRequests(fetch = { awaitCancellation() }, route = { awaitCancellation() })
    }

    /** The agencies whose logos the app has asked for. */
    val logosAsked = mutableListOf<String>()

    /** The server's logo files, each under its agency's code.  The request for another agency's logo does not end. */
    var logoFiles: Map<String, ByteArray> = emptyMap()

    override suspend fun logoFileOf(agency: String): ByteArray? {
        logosAsked += agency
        return logoFiles[agency] ?: awaitCancellation()
    }

    /** The setup requests that an activity has made of the app: the destination and the user's place. */
    val setupsAsked = mutableListOf<Pair<String, Position>>()

    /** The start places of those requests as the user named them.  Null is the watch's position. */
    val setupOrigins = mutableListOf<String?>()

    /** The answer to a setup request.  Without one the request does not end. */
    var setupAnswer: SetupAnswer? = null

    override suspend fun targetsTo(destination: String, origin: String?, watchPosition: Position): SetupAnswer {
        setupsAsked += destination to watchPosition
        setupOrigins += origin
        return setupAnswer ?: awaitCancellation()
    }
}
