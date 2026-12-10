package com.furina.classtools.data.notify

import android.Manifest
import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat

/** Permission can change after a reminder has been scheduled or a live update has started. */
internal inline fun Context.postNotification(id: Int, tag: String? = null, build: () -> Notification): Boolean {
    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    ) return false
    return runCatching {
        NotificationManagerCompat.from(this).notify(tag, id, build())
        true
    }.getOrDefault(false)
}
