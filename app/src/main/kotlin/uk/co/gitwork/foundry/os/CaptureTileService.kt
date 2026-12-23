package uk.co.gitwork.foundry.os

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService

/**
 * Quick Settings tile (spec §21). It never records by itself: it opens the Capture screen
 * with an explicit auto-start request, so the microphone foreground service starts from a
 * visible activity and the lock screen is respected (collapse requires unlock).
 */
class CaptureTileService : TileService() {
    override fun onClick() {
        super.onClick()
        val intent = MainActivity.capture(this)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        unlockAndRun {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
            } else {
                @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
                startActivityAndCollapse(intent)
            }
        }
    }
}
