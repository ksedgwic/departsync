package com.bonsai.departsync

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.flow.emptyFlow

/** Android wants the approximate location asked for together with the precise one. */
private val LOCATION_PERMISSIONS =
    listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

private const val ASKING = "asking"

class MainActivity : ComponentActivity() {
    private lateinit var target: Target

    /**
     * The app has the permission for the precise location.  Without it the
     * dial has no user's mark: an approximate position is of no use for the
     * walk to a stop.
     */
    internal var mayReadPosition by mutableStateOf(false)
        private set

    /** The system's question about the permissions is on the screen. */
    private var asking = false

    private val askForPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asking = false
        mayReadPosition = hasPrecisePosition()
        // The answer usually comes before the dial is in front again, and onResume declares it then.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) declareDialOngoing(this, target)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = targetFromJson(BuildConfig.LOCAL_TARGET) ?: RICHMOND_FROM_19TH_STREET
        this.target = target
        val client = DeparturesClient(BuildConfig.SERVER, BuildConfig.ACCESS_TOKEN)
        val fetch: suspend () -> DeparturesAnswer = { client.fetch(target) }
        val walks = WalkClient(BuildConfig.SERVER, BuildConfig.ACCESS_TOKEN)
        val route: suspend (Position) -> WalkAnswer = { walks.route(from = it, to = target.entrance) }

        mayReadPosition = hasPrecisePosition()
        asking = savedInstanceState?.getBoolean(ASKING) ?: false
        val missing = buildList {
            if (!mayReadPosition) addAll(LOCATION_PERMISSIONS)
            if (!mayNotify(this@MainActivity)) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty() && !asking) {
            asking = true
            askForPermissions.launch(missing.toTypedArray())
        }

        setContent {
            val fixes = remember(mayReadPosition) { if (mayReadPosition) positionFixes(this) else emptyFlow() }
            DialScreen(target, fetch, route, SystemClock::elapsedRealtime, fixes)
        }
    }

    override fun onStart() {
        super.onStart()
        // The user can change the permission in the system's settings while the app is off the screen.
        mayReadPosition = hasPrecisePosition()
    }

    override fun onResume() {
        super.onResume()
        // Keeps the dial in front until the user leaves it.
        declareDialOngoing(this, target)
    }

    override fun onPause() {
        endDialOngoing(this)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(ASKING, asking)
    }

    private fun hasPrecisePosition() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
}
