package com.example.tile

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.PermissionActivity
import com.example.R
import com.example.data.RecordingStateHolder
import com.example.data.RecordingStatus
import com.example.service.RecordingService

class ScreenRecorderTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileUi()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        syncTileUi()
    }

    override fun onClick() {
        super.onClick()
        val currentStatus = RecordingStateHolder.status.value
        if (currentStatus.isSessionActive) {
            RecordingService.sendAction(this, RecordingService.ACTION_STOP)
            syncTileUi()
        } else {
            launchPermissionTrampoline()
        }
    }

    private fun launchPermissionTrampoline() {
        val intent = Intent(this, PermissionActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                TILE_PENDING_INTENT_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun syncTileUi() {
        val tile = qsTile ?: return
        val status = RecordingStateHolder.status.value
        val active = status.isSessionActive

        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = when (status) {
            is RecordingStatus.Countdown -> getString(R.string.tile_label_countdown)
            is RecordingStatus.Recording -> getString(R.string.tile_label_recording)
            is RecordingStatus.Paused -> getString(R.string.tile_label_paused)
            RecordingStatus.Saving, RecordingStatus.Idle -> getString(R.string.tile_label_idle)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) {
                getString(R.string.tile_subtitle_active)
            } else {
                getString(R.string.tile_subtitle_idle)
            }
        }
        tile.updateTile()
    }

    companion object {
        private const val TILE_PENDING_INTENT_REQUEST_CODE = 2001

        fun requestSync(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, ScreenRecorderTileService::class.java),
                )
            }
        }
    }
}
