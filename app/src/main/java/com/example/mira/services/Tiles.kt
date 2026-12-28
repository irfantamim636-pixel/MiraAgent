package com.example.mira.services

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.mira.security.LockScreenActivity
import com.example.mira.ui.MainActivity

abstract class LaunchTile : TileService() {
    protected abstract fun target(): Intent

    override fun onStartListening() {
        qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() }
    }

    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated") // Intent overload only runs below API 34
    protected fun launch(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, intent.component.hashCode(), intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    override fun onClick() = launch(target())
}

class VoiceTile : LaunchTile() {
    override fun target() = Intent(this, if (isLocked) LockScreenActivity::class.java else MainActivity::class.java)
        .setAction(MainActivity.ACTION_LISTEN)
}

class ScanTile : LaunchTile() {
    override fun target() = Intent(this, ScanActivity::class.java)
    override fun onClick() {
        if (isLocked) unlockAndRun { launch(target()) } else launch(target())
    }
}
