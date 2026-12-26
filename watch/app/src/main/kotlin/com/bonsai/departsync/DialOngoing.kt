package com.bonsai.departsync

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.wear.ongoing.OngoingActivity

internal const val DIAL_CHANNEL = "dial"
internal const val DIAL_NOTIFICATION = 1

/** The app may post notifications.  Before Android 13 every app may. */
internal fun mayNotify(context: Context) =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/**
 * Declares the dial for [target] as an Ongoing Activity of Wear OS.  Wear OS
 * keeps an app with an Ongoing Activity visible for longer, where it would
 * otherwise put the watch face in front after a time without a touch.
 *
 * An Ongoing Activity is an ongoing notification that carries the library's
 * data.  Without the permission to post notifications this does nothing, and
 * the watch goes back to its face as it does for any app.
 */
internal fun declareDialOngoing(context: Context, target: Target) {
    // Written out, not as mayNotify(): lint accepts the call to notify() only after this form.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        if (BuildConfig.DEBUG) Log.d(LOG_TAG, "ongoing: not declared, no permission for notifications")
        return
    }
    val notifications = NotificationManagerCompat.from(context)
    notifications.createNotificationChannel(
        // Low importance: no sound and no vibration when the dial opens.
        NotificationChannelCompat.Builder(DIAL_CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(context.getString(R.string.dial_channel))
            .build(),
    )
    val openDial = PendingIntent.getActivity(
        context,
        0,
        // The open dial is used again; no second one is made on top of it.
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val notification = NotificationCompat.Builder(context, DIAL_CHANNEL)
        .setSmallIcon(R.drawable.ic_dial)
        .setContentTitle(target.stop.joinToString(" "))
        .setContentText(context.getString(R.string.to_destination, target.destination))
        // The nearest of Android's categories: the user is on the way to the stop.
        .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
        .setContentIntent(openDial)
        .setOngoing(true)
    OngoingActivity.Builder(context, DIAL_NOTIFICATION, notification)
        .setStaticIcon(R.drawable.ic_dial)
        .setTouchIntent(openDial)
        .build()
        .apply(context)
    notifications.notify(DIAL_NOTIFICATION, notification.build())
    if (BuildConfig.DEBUG) Log.d(LOG_TAG, "ongoing: declared")
}

/** Ends the Ongoing Activity of [declareDialOngoing]. */
internal fun endDialOngoing(context: Context) {
    NotificationManagerCompat.from(context).cancel(DIAL_NOTIFICATION)
}
