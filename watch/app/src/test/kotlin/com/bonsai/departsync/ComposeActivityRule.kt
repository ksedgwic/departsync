package com.bonsai.departsync

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import org.junit.rules.ExternalResource
import org.robolectric.Shadows.shadowOf

/**
 * Lets the Compose rule start its activity, which is not in the app's
 * manifest.  It has to come before the Compose rule.
 */
class ComposeActivityRule : ExternalResource() {
    override fun before() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val activity = ActivityInfo()
        activity.name = ComponentActivity::class.java.name
        activity.packageName = app.packageName
        shadowOf(app.packageManager).addOrUpdateActivity(activity)
    }
}
