package org.kde.kdeconnect.ui.link

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.service.quicksettings.PendingIntentActivityWrapper
import androidx.core.service.quicksettings.TileServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.kde.kdeconnect.backends.mars.Laptop
import org.kde.kdeconnect_tp.R

class LinkTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null
    private var laptops: List<Laptop> = emptyList()

    override fun onStartListening() {
        super.onStartListening()
        watching?.cancel()
        watching = scope.launch {
            Laptops.changes(applicationContext).collect {
                laptops = it
                show()
            }
        }
    }

    override fun onStopListening() {
        watching?.cancel()
        watching = null
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val opens = if (laptops.isEmpty()) HomeActivity::class.java else SendClipboardActivity::class.java
        val intent = Intent(this, opens).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        TileServiceCompat.startActivityAndCollapse(
            this,
            PendingIntentActivityWrapper(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT, false),
        )
    }

    private fun show() {
        val tile = qsTile ?: return
        val target = Laptops.target(this, laptops)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_link_laptop)
        if (target == null) {
            tile.label = getString(R.string.mars_app_name)
            tile.subtitle = getString(R.string.link_tile_none)
            tile.state = Tile.STATE_INACTIVE
        } else {
            tile.label = target.name
            tile.subtitle = getString(
                when {
                    target.onCable -> R.string.link_tile_by_cable
                    target.onBluetooth -> R.string.link_tile_over_bluetooth
                    target.linked -> R.string.link_tile_over_wifi
                    else -> R.string.link_not_nearby
                }
            )
            tile.state = if (target.linked) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        }
        tile.updateTile()
    }
}
