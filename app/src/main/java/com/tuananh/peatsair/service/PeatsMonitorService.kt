package com.tuananh.peatsair.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.tuananh.peatsair.MainActivity
import com.tuananh.peatsair.R
import com.tuananh.peatsair.bluetooth.PeatsBluetoothEngine
import com.tuananh.peatsair.core.EarbudState
import com.tuananh.peatsair.core.PeatsStateStore
import com.tuananh.peatsair.core.RustCore
import com.tuananh.peatsair.ui.AirPodsLiquidPopup

/**
 * Persistent lightweight Foreground Service coordinating:
 *  - Dual-transport SPP/BLE SoundPEATS C30 connection
 *  - System-wide AirPods Liquid Glass Popup on case-open / connect
 *  - Auto-Transparency on Media Pause (Speak-to-Chat style)
 *  - Dynamic Loudness ISO 226 EQ auto-compensation on Volume change (Rust DSP)
 *  - Smart Sleep Mode (volume fade-out -> pause -> touch lock + ANC off)
 */
class PeatsMonitorService : Service() {

    companion object {
        const val ACTION_START = "com.tuananh.peatsair.START"
        const val ACTION_DEVICE_CONNECTED = "com.tuananh.peatsair.DEVICE_CONNECTED"
        const val ACTION_DEVICE_DISCONNECTED = "com.tuananh.peatsair.DEVICE_DISCONNECTED"
        const val EXTRA_MAC = "extra_mac"
        const val EXTRA_NAME = "extra_name"

        private const val CHANNEL_ID = "peatsair_monitor"
        private const val NOTIF_ID = 3030

        @Volatile
        var instance: PeatsMonitorService? = null
            private set
    }

    lateinit var btEngine: PeatsBluetoothEngine
        private set
    lateinit var popup: AirPodsLiquidPopup
        private set

    private lateinit var audioManager: AudioManager
    private val handler = Handler(Looper.getMainLooper())
    private var unsubState: (() -> Unit)? = null

    // Auto-Transparency on Pause tracking
    private var wasMusicActive = false
    private var autoSwitchedToTransparency = false
    private var ancModeBeforePause = 1

    // Dynamic Loudness debounce
    private val applyLoudnessRunnable = Runnable { applyDynamicLoudnessNow() }

    // Sleep timer state
    private var sleepEndMs = 0L
    private var sleepInitialVol = -1

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!PeatsStateStore.state.connected || !PeatsStateStore.state.dynamicLoudnessEq) return
            handler.removeCallbacks(applyLoudnessRunnable)
            handler.postDelayed(applyLoudnessRunnable, 260L)
        }
    }

    private val periodicTick = object : Runnable {
        override fun run() {
            val st = PeatsStateStore.state

            // 1. Auto-Transparency on Pause (Speak-to-Chat)
            if (st.connected && st.autoTransparencyOnPause) {
                val playing = audioManager.isMusicActive
                if (wasMusicActive && !playing) {
                    if (st.ancMode == 1 || st.ancMode == 3) {
                        ancModeBeforePause = st.ancMode
                        autoSwitchedToTransparency = true
                        setAncMode(2)
                        PeatsStateStore.appendLog("Auto-Transparency: tạm dừng nhạc -> Xuyên âm")
                    }
                } else if (!wasMusicActive && playing && autoSwitchedToTransparency) {
                    autoSwitchedToTransparency = false
                    setAncMode(ancModeBeforePause)
                    PeatsStateStore.appendLog("Auto-Transparency: phát tiếp -> khôi phục ANC")
                }
                wasMusicActive = playing
            } else {
                wasMusicActive = audioManager.isMusicActive
            }

            // 2. Smart Sleep Mode countdown + smooth fade-out
            if (sleepEndMs > 0L) {
                val remSec = ((sleepEndMs - System.currentTimeMillis()) / 1000L).toInt()
                if (remSec <= 0) {
                    sleepEndMs = 0L
                    PeatsStateStore.update { it.copy(sleepTimerRemainingSec = 0) }
                    executeSleepShutdown()
                } else {
                    PeatsStateStore.update { it.copy(sleepTimerRemainingSec = remSec) }
                    if (remSec <= 45 && sleepInitialVol > 1) {
                        val targetVol = ((sleepInitialVol * (remSec / 45f)).toInt()).coerceAtLeast(1)
                        try {
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                        } catch (_: Exception) {}
                    }
                }
            }

            handler.postDelayed(this, 650L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        PeatsStateStore.loadPrefs(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        btEngine = PeatsBluetoothEngine(this)
        popup = AirPodsLiquidPopup(
            context = this,
            onSetAnc = { mode -> setAncMode(mode) },
            onToggleGameMode = { toggleGameMode() },
            onToggleTouchLock = { toggleTouchLock() }
        )

        btEngine.onPopupTriggerRequested = { reason ->
            if (PeatsStateStore.state.popupEnabled) {
                popup.show(statusHint = reason, fallbackContainer = null, demoIfDisconnected = false)
            }
        }

        createNotificationChannel()
        startForegroundSafe(buildNotification(PeatsStateStore.state))

        unsubState = PeatsStateStore.subscribe { st ->
            updateNotification(st)
        }

        try {
            val f = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(volumeReceiver, f, RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(volumeReceiver, f)
            }
        } catch (_: Exception) {}

        handler.post(periodicTick)

        if (hasBtConnectPerm()) {
            btEngine.autoConnectBestDevice(triggerPopupOnSuccess = false)
            btEngine.startBleScan(highFrequencyRadar = false)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafe(buildNotification(PeatsStateStore.state))
        when (intent?.action) {
            ACTION_DEVICE_CONNECTED -> {
                val mac = intent.getStringExtra(EXTRA_MAC).orEmpty()
                val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
                handleExternalConnectionEvent(true, mac, name)
            }
            ACTION_DEVICE_DISCONNECTED -> {
                val mac = intent.getStringExtra(EXTRA_MAC).orEmpty()
                val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
                handleExternalConnectionEvent(false, mac, name)
            }
            ACTION_START -> {
                if (hasBtConnectPerm() && !PeatsStateStore.state.connected) {
                    btEngine.autoConnectBestDevice(triggerPopupOnSuccess = false)
                }
            }
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    fun handleExternalConnectionEvent(connected: Boolean, mac: String, name: String) {
        if (connected) {
            if (PeatsStateStore.state.popupEnabled) {
                popup.show(statusHint = "Đã kết nối • $name", fallbackContainer = null, demoIfDisconnected = false)
            }
            if (hasBtConnectPerm() && mac.isNotBlank()) {
                val bm = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
                val dev = try { bm.adapter?.getRemoteDevice(mac) } catch (_: Exception) { null }
                if (dev != null) {
                    btEngine.connectToDevice(dev, triggerPopupOnSuccess = false)
                }
            }
        } else {
            btEngine.disconnect()
            popup.dismiss()
        }
    }

    fun setAncMode(mode: Int) {
        val clamped = mode.coerceIn(0, 3)
        PeatsStateStore.update { it.copy(ancMode = clamped) }
        btEngine.sendAction(RustCore.ACT_SET_ANC, clamped)
    }

    fun toggleGameMode() {
        val next = !PeatsStateStore.state.gameMode
        PeatsStateStore.update { it.copy(gameMode = next) }
        btEngine.sendAction(RustCore.ACT_SET_GAME_MODE, if (next) 1 else 0)
    }

    fun toggleTouchLock() {
        val next = !PeatsStateStore.state.touchLocked
        PeatsStateStore.update { it.copy(touchLocked = next) }
        btEngine.sendAction(RustCore.ACT_SET_TOUCH_LOCK, if (next) 1 else 0)
    }

    fun toggleMultipoint() {
        val next = !PeatsStateStore.state.multipoint
        PeatsStateStore.update { it.copy(multipoint = next) }
        btEngine.sendAction(RustCore.ACT_SET_MULTIPOINT, if (next) 1 else 0)
    }

    fun toggleLdac() {
        val next = !PeatsStateStore.state.ldac
        PeatsStateStore.update { it.copy(ldac = next) }
        btEngine.sendAction(RustCore.ACT_SET_LDAC, if (next) 1 else 0)
    }

    fun toggleDynamicBass() {
        val next = !PeatsStateStore.state.dynamicBass
        PeatsStateStore.update { it.copy(dynamicBass = next) }
        btEngine.sendAction(RustCore.ACT_SET_DYNAMIC_BASS, if (next) 1 else 0)
    }

    fun toggleSpaceAudio() {
        val next = !PeatsStateStore.state.spaceAudio
        PeatsStateStore.update { it.copy(spaceAudio = next) }
        btEngine.sendAction(RustCore.ACT_SET_SPACE_AUDIO, if (next) 1 else 0)
    }

    fun triggerWaterDrain() {
        btEngine.sendAction(RustCore.ACT_SET_WATER_DRAIN, 1)
        PeatsStateStore.appendLog("Đã kích hoạt sóng đẩy nước khỏi màng loa")
    }

    fun setFindBud(isLeft: Boolean, enable: Boolean) {
        if (isLeft) {
            PeatsStateStore.update { it.copy(findLeftActive = enable) }
            btEngine.sendAction(RustCore.ACT_SET_FIND_LEFT, if (enable) 1 else 0)
            btEngine.startDirectionalFindTone(if (enable) -1 else 0)
        } else {
            PeatsStateStore.update { it.copy(findRightActive = enable) }
            btEngine.sendAction(RustCore.ACT_SET_FIND_RIGHT, if (enable) 1 else 0)
            btEngine.startDirectionalFindTone(if (enable) 1 else 0)
        }
    }

    fun startSleepTimer(minutes: Int) {
        if (minutes <= 0) {
            sleepEndMs = 0L
            PeatsStateStore.update { it.copy(sleepTimerRemainingSec = 0) }
            return
        }
        sleepInitialVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        sleepEndMs = System.currentTimeMillis() + minutes * 60_000L
        PeatsStateStore.update { it.copy(sleepTimerRemainingSec = minutes * 60) }
        PeatsStateStore.appendLog("Sleep Mode: hẹn ngủ $minutes phút (fade-out + khóa cảm ứng)")
    }

    private fun executeSleepShutdown() {
        try {
            val down = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE)
            val up = KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE)
            audioManager.dispatchMediaKeyEvent(down)
            audioManager.dispatchMediaKeyEvent(up)
        } catch (_: Exception) {}

        PeatsStateStore.update { it.copy(touchLocked = true, ancMode = 0) }
        btEngine.sendAction(RustCore.ACT_SET_TOUCH_LOCK, 1)
        btEngine.sendAction(RustCore.ACT_SET_ANC, 0)
        PeatsStateStore.appendLog("Sleep Mode kích hoạt: đã dừng nhạc, khóa chạm & tắt ANC")
    }

    fun applyDynamicLoudnessNow() {
        if (!RustCore.isLoaded) return
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val volPct = (curVol.toFloat() / maxVol.toFloat()) * 100f
        val base = PeatsStateStore.state.customEqGains.toFloatArray()
        val compensated = RustCore.nativeComputeDynamicLoudnessEq(volPct, base)
        btEngine.applyEq10Band(compensated)
        PeatsStateStore.appendLog("Dynamic Loudness (Vol ${volPct.toInt()}%): Sub=${"%.1f".format(compensated[0])}dB")
    }

    private fun hasBtConnectPerm(): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "PeatsAir C30 Monitor",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Theo dõi pin SoundPEATS C30 & Popup kiểu AirPods"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(st: EarbudState): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = if (st.connected || st.leftBattery >= 0) {
            val l = if (st.leftBattery >= 0) "${st.leftBattery}%" else "--"
            val r = if (st.rightBattery >= 0) "${st.rightBattery}%" else "--"
            val c = if (st.boxBattery >= 0) "${st.boxBattery}%" else "--"
            "Trái $l • Phải $r • Hộp $c"
        } else {
            "Sẵn sàng bắt mở hộp SoundPEATS C30 (Rust Core)"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_earbuds)
            .setContentTitle(st.deviceName.ifBlank { "SoundPEATS C30" })
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .build()
    }

    private fun startForegroundSafe(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (_: Exception) {
            // Permission may not be granted yet on first launch; service still runs in bound/started mode
        }
    }

    private fun updateNotification(st: EarbudState) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification(st))
        } catch (_: Exception) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        unsubState?.invoke()
        try { unregisterReceiver(volumeReceiver) } catch (_: Exception) {}
        popup.dismiss()
        btEngine.release()
        instance = null
        super.onDestroy()
    }
}
