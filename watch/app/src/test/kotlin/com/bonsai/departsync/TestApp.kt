package com.bonsai.departsync

import kotlinx.coroutines.awaitCancellation

/**
 * The app in the unit tests; `robolectric.properties` names it.  Its requests
 * are not sent and do not end, so a test run does not reach the server that
 * the app was built for.
 */
class TestApp : DepartsyncApp() {
    /** How often an activity has taken the dial's requests from the app. */
    var requestsTaken = 0
        private set

    override fun requestsFor(target: Target): DialRequests {
        requestsTaken++
        return DialRequests(fetch = { awaitCancellation() }, route = { awaitCancellation() })
    }
}
