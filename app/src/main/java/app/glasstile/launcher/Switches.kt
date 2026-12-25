package app.glasstile.launcher

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import kotlin.math.roundToInt

enum class Switch(val label: Int, val icon: Int) {
    TORCH(R.string.torch, R.drawable.ic_torch),
    WIFI(R.string.wifi, R.drawable.ic_wifi),
    BLUETOOTH(R.string.bluetooth, R.drawable.ic_bluetooth),
    VOLUME(R.string.volume, R.drawable.ic_volume),
}

/**
 * State and actions of the switch tiles. Android lets an ordinary app switch only the torch;
 * for the others a tap opens the system's own controls.
 */
class Switches(private val context: Context) {
    var onChange: () -> Unit = {}

    private val camera = context.getSystemService(CameraManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private val bluetooth: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
    private var torchOn = false
    private var running = false

    /** The camera with a flash, preferably on the back; null if there is none. */
    private val torchId: String? by lazy {
        runCatching {
            val lit = camera.cameraIdList.filter {
                camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            lit.firstOrNull {
                camera.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: lit.firstOrNull()
        }.getOrNull()
    }

    // Also hears about the torch being switched elsewhere, such as in quick settings.
    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId != torchId) return
            torchOn = enabled
            onChange()
        }

        override fun onTorchModeUnavailable(cameraId: String) = onTorchModeChanged(cameraId, false)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onChange()
    }

    fun start() {
        if (running) return
        running = true
        camera.registerTorchCallback(torchCallback, Handler(Looper.getMainLooper()))
        val filter = IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION).apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction("android.media.VOLUME_CHANGED_ACTION")
        }
        if (Build.VERSION.SDK_INT >= 33) {
            // All of these come from the system, some of it outside the system process.
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
    }

    fun stop() {
        if (!running) return
        running = false
        camera.unregisterTorchCallback(torchCallback)
        context.unregisterReceiver(receiver)
    }

    fun exists(s: Switch) = when (s) {
        Switch.TORCH -> torchId != null
        Switch.BLUETOOTH -> bluetooth != null
        else -> true
    }

    fun isOn(s: Switch): Boolean = when (s) {
        Switch.TORCH -> torchOn
        Switch.WIFI -> runCatching { wifi.isWifiEnabled }.getOrDefault(false)
        Switch.BLUETOOTH -> runCatching { bluetooth?.isEnabled == true }.getOrDefault(false)
        Switch.VOLUME -> volume() > 0
    }

    fun stateText(s: Switch): String =
        if (s == Switch.VOLUME) "${volume()}%" else context.getString(if (isOn(s)) R.string.on else R.string.off)

    /** Media volume in percent. */
    private fun volume(): Int {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return (audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / max).roundToInt()
    }

    /** Returns false if nothing could be done. */
    fun tap(s: Switch): Boolean = when (s) {
        // The callback then reports the new state.
        Switch.TORCH -> torchId?.let { id -> runCatching { camera.setTorchMode(id, !torchOn) }.isSuccess } ?: false
        Switch.WIFI -> (Build.VERSION.SDK_INT >= 29 && open(Settings.Panel.ACTION_WIFI)) || open(Settings.ACTION_WIFI_SETTINGS)
        Switch.BLUETOOTH -> open(Settings.ACTION_BLUETOOTH_SETTINGS)
        // Without the panel, "no change" with the UI flag still brings up the volume slider.
        Switch.VOLUME -> (Build.VERSION.SDK_INT >= 29 && open(Settings.Panel.ACTION_VOLUME)) || runCatching {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
        }.isSuccess
    }

    private fun open(action: String) = runCatching { context.startActivity(Intent(action)) }.isSuccess
}
