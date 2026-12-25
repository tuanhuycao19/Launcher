package app.glasstile.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.UserManager
import android.widget.Toast

/** Answers apps that want a shortcut on the home screen, such as Chrome's "Add to Home screen". */
class PinActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val launcherApps = getSystemService(LauncherApps::class.java)
        val request = runCatching { launcherApps.getPinItemRequest(intent) }.getOrNull()
        val info = request?.takeIf { it.isValid && it.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT }
            ?.shortcutInfo
        if (info == null) {
            finish()
            return
        }
        val serial = getSystemService(UserManager::class.java).getSerialNumberForUser(info.userHandle)
        val label = (info.shortLabel ?: info.id).toString()
        val tile = Tile(Tile.shortcutKey(ShortcutId(info.`package`, info.id, serial)), label, TileSize.MEDIUM)
        val icon = runCatching {
            launcherApps.getShortcutIconDrawable(info, resources.displayMetrics.densityDpi)
        }.getOrNull()
        AlertDialog.Builder(this).setTitle(label).setIcon(icon).setMessage(R.string.pin_question)
            .setPositiveButton(R.string.pin) { _, _ ->
                if (request.isValid && request.accept()) {
                    add(tile)
                    Toast.makeText(this, getString(R.string.pinned, label), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { finish() }.show()
    }

    private fun add(tile: Tile) {
        val home = HomeActivity.addTile
        if (home != null) return home(tile)
        val prefs = Prefs(this)
        val tiles = prefs.tiles.orEmpty()
        if (tiles.flatten().none { it.key == tile.key }) prefs.tiles = tiles + tile
    }
}
