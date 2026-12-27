package com.bonsai.departsync

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * The app in the unit tests; `robolectric.properties` names it.  Its requests
 * are not sent and do not end, so a test run does not reach the server that
 * the app was built for.  Its targets and its position are the test's.
 */
class TestApp : DepartsyncApp() {
    /** One target, so that the dial opens at once, unless a test sets others. */
    override var targets: List<Target> = listOf(TO_HARBOR)

    /** The position that the activity reads when it has the permission. */
    val position = MutableSharedFlow<Fix>(extraBufferCapacity = 8)

    /** The targets for which an activity has taken the dial's requests from the app. */
    val requestsTaken = mutableListOf<Target>()

    override fun fixes(): Flow<Fix> = position

    override fun requestsFor(target: Target): DialRequests {
        requestsTaken += target
        return DialRequests(fetch = { awaitCancellation() }, route = { awaitCancellation() })
    }
}
