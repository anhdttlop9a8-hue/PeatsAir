package com.tuananh.peatsair

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Choreographer
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tuananh.peatsair.core.EarbudFinish
import com.tuananh.peatsair.core.EarbudState
import com.tuananh.peatsair.core.PeatsStateStore
import com.tuananh.peatsair.core.RustCore
import com.tuananh.peatsair.databinding.ActivityMainBinding
import com.tuananh.peatsair.service.PeatsMonitorService
import com.tuananh.peatsair.ui.AirPodsLiquidPopup
import com.tuananh.peatsair.ui.SpringTouch
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var unsubState: (() -> Unit)? = null
    private var previewPopup: AirPodsLiquidPopup? = null

    private var heroYaw = 0f
    private var heroPitch = 0.22f
    private var heroDragging = false
    private var heroShimmer = 0f
    private var lastHeroNs = 0L
    private var heroAnimating = false

    private val eqPresetNames = listOf(
        "Studio Flat",
        "Deep Bass",
        "Vocal Sáng",
        "FPS Bước chân",
        "V-Shape LDAC",
        "Đêm ấm"
    )
    private val eqPresetViews = mutableListOf<TextView>()

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.any { it }) {
            ensureMonitorServiceStarted()
            PeatsMonitorService.instance?.btEngine?.autoConnectBestDevice(triggerPopupOnSuccess = true)
        }
    }

    private val heroFrameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!heroAnimating) return
            val dt = if (lastHeroNs == 0L) 1f / 60f else ((frameTimeNanos - lastHeroNs) / 1_000_000_000f).coerceIn(0.002f, 0.04f)
            lastHeroNs = frameTimeNanos
            if (!heroDragging) {
                heroYaw = (heroYaw + dt * 0.48f) % (Math.PI.toFloat() * 2f)
                heroPitch += (0.22f - heroPitch) * (dt * 4f).coerceIn(0f, 1f)
            }
            heroShimmer = (heroShimmer + dt * 1.15f) % (Math.PI.toFloat() * 2f)
            binding.heroShowcase.applyPhysicsFrame(96f, 1f, heroYaw, heroPitch, heroShimmer)
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        PeatsStateStore.loadPrefs(this)
        if (RustCore.isLoaded) {
            binding.tvFooterCredit.text = "${RustCore.nativeVersion()} • © 2026 Tuấn Anh (0355824060)"
        }

        previewPopup = AirPodsLiquidPopup(
            context = this,
            onSetAnc = { mode -> PeatsMonitorService.instance?.setAncMode(mode) ?: PeatsStateStore.update { it.copy(ancMode = mode) } },
            onToggleGameMode = { PeatsMonitorService.instance?.toggleGameMode() ?: PeatsStateStore.update { it.copy(gameMode = !it.gameMode) } },
            onToggleTouchLock = { PeatsMonitorService.instance?.toggleTouchLock() ?: PeatsStateStore.update { it.copy(touchLocked = !it.touchLocked) } }
        )

        setupEqPresetPills()
        setupControls()
        requestNeededPermissions()
        ensureMonitorServiceStarted()

        unsubState = PeatsStateStore.subscribe { st ->
            runOnUiThread { renderState(st) }
        }
    }

    override fun onResume() {
        super.onResume()
        updateOverlayPermissionBanner()
        heroAnimating = true
        lastHeroNs = 0L
        Choreographer.getInstance().postFrameCallback(heroFrameCallback)
    }

    override fun onPause() {
        heroAnimating = false
        Choreographer.getInstance().removeFrameCallback(heroFrameCallback)
        super.onPause()
    }

    override fun onDestroy() {
        unsubState?.invoke()
        previewPopup?.dismiss()
        super.onDestroy()
    }

    private fun requestNeededPermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_SCAN)
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isNotEmpty()) {
            permLauncher.launch(needed.toTypedArray())
        }
    }

    private fun ensureMonitorServiceStarted() {
        val i = Intent(this, PeatsMonitorService::class.java).apply {
            action = PeatsMonitorService.ACTION_START
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (_: Exception) {
            try { startService(i) } catch (_: Exception) {}
        }
    }

    private fun updateOverlayPermissionBanner() {
        val ok = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)
        binding.btnGrantOverlay.visibility = if (ok) View.GONE else View.VISIBLE
    }

    private fun setupEqPresetPills() {
        val density = resources.displayMetrics.density
        val dp = { v: Float -> (v * density).toInt() }
        binding.eqPresetRow.removeAllViews()
        eqPresetViews.clear()

        eqPresetNames.forEachIndexed { idx, name ->
            val tv = TextView(this).apply {
                text = name
                textSize = 12f
                gravity = android.view.Gravity.CENTER
                setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
                SpringTouch.attach(this)
                setOnClickListener {
                    if (!RustCore.isLoaded) return@setOnClickListener
                    val gains = RustCore.nativeGetEqPreset(idx)
                    PeatsStateStore.update {
                        it.copy(activeEqPreset = idx, customEqGains = gains.toList())
                    }
                    PeatsStateStore.savePrefs(this@MainActivity)
                    PeatsMonitorService.instance?.btEngine?.applyEq10Band(gains)
                    toast("Đã nạp EQ $name xuống SoundPEATS C30")
                }
            }
            binding.eqPresetRow.addView(
                tv,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) marginStart = dp(8f)
                }
            )
            eqPresetViews.add(tv)
        }
    }

    @SuppressLint("MissingPermission")
    private fun setupControls() {
        listOf(
            binding.btnPreviewPopup, binding.btnConnectDevice, binding.btnFinishColor,
            binding.btnGrantOverlay, binding.pillAncDeep, binding.pillAncAdaptive,
            binding.pillAncTrans, binding.pillAncOff, binding.chipGameMode,
            binding.chipTouchLock, binding.chipLdac, binding.chipMultipoint,
            binding.chipDynamicBass, binding.chipWaterDrain, binding.btnSleepTimer,
            binding.btnCustomEq, binding.btnToggleRadar, binding.btnBeepLeft,
            binding.btnBeepRight, binding.btnRefreshPoll
        ).forEach { SpringTouch.attach(it) }

        // Interactive 3D spin on Hero Showcase
        binding.heroShowcase.onSpinDrag = { dyaw, dpitch, dragging ->
            heroDragging = dragging
            heroYaw = (heroYaw + dyaw) % (Math.PI.toFloat() * 2f)
            heroPitch = (heroPitch + dpitch).coerceIn(-0.20f, 0.56f)
        }

        // Instant AirPods Popup Preview (real-time RenderEffect blur in-app or FLAG_BLUR_BEHIND system overlay)
        binding.btnPreviewPopup.setOnClickListener {
            val canOverlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)
            if (canOverlay && PeatsMonitorService.instance != null) {
                PeatsMonitorService.instance?.popup?.show(
                    statusHint = null,
                    fallbackContainer = null,
                    backgroundBlurView = null,
                    demoIfDisconnected = true
                )
            } else {
                previewPopup?.show(
                    statusHint = null,
                    fallbackContainer = binding.rootOverlayHost,
                    backgroundBlurView = binding.mainScrollContent,
                    demoIfDisconnected = true
                )
            }
        }

        // Grant SYSTEM_ALERT_WINDOW for system-wide AirPods popup over any app
        binding.btnGrantOverlay.setOnClickListener {
            if (Build.VERSION.SDK_INT >= 23) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
        }

        // Cycle C30 finish color (Obsidian Black / Pearl White / Titanium Blue)
        binding.btnFinishColor.setOnClickListener {
            val all = EarbudFinish.entries
            val next = all[(PeatsStateStore.state.finishStyle.ordinal + 1) % all.size]
            PeatsStateStore.update { it.copy(finishStyle = next) }
            PeatsStateStore.savePrefs(this)
        }

        // Pick & Connect bonded SoundPEATS C30 device
        binding.btnConnectDevice.setOnClickListener {
            val svc = PeatsMonitorService.instance
            if (svc == null) {
                ensureMonitorServiceStarted()
                toast("Đang khởi động dịch vụ Bluetooth...")
                return@setOnClickListener
            }
            val devices = svc.btEngine.findBondedSoundPeatsDevices()
            if (devices.isEmpty()) {
                toast("Hãy ghép nối SoundPEATS C30 trong Cài đặt Bluetooth trước")
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                return@setOnClickListener
            }
            if (devices.size == 1) {
                svc.btEngine.connectToDevice(devices[0], triggerPopupOnSuccess = true)
            } else {
                val labels = devices.map { d ->
                    val n = try { d.name ?: "Thiết bị BT" } catch (_: Exception) { "Thiết bị BT" }
                    "$n\n${d.address}"
                }.toTypedArray()
                MaterialAlertDialogBuilder(this, R.style.Theme_PeatsAir_Dialog)
                    .setTitle("Chọn tai nghe SoundPEATS")
                    .setItems(labels) { _, which ->
                        svc.btEngine.connectToDevice(devices[which], triggerPopupOnSuccess = true)
                    }
                    .show()
            }
        }

        // ANC 4-Mode controls
        binding.pillAncDeep.setOnClickListener { sendAnc(1) }
        binding.pillAncAdaptive.setOnClickListener { sendAnc(3) }
        binding.pillAncTrans.setOnClickListener { sendAnc(2) }
        binding.pillAncOff.setOnClickListener { sendAnc(0) }

        // Smart Mod switches
        binding.swPopupEnabled.setOnCheckedChangeListener { _, checked ->
            PeatsStateStore.update { it.copy(popupEnabled = checked) }
            PeatsStateStore.savePrefs(this)
        }
        binding.swAutoTransparency.setOnCheckedChangeListener { _, checked ->
            PeatsStateStore.update { it.copy(autoTransparencyOnPause = checked) }
            PeatsStateStore.savePrefs(this)
        }
        binding.swDynamicLoudness.setOnCheckedChangeListener { _, checked ->
            PeatsStateStore.update { it.copy(dynamicLoudnessEq = checked) }
            PeatsStateStore.savePrefs(this)
            if (checked && PeatsStateStore.state.connected) {
                PeatsMonitorService.instance?.applyDynamicLoudnessNow()
            }
        }

        // Hardware feature toggles
        binding.chipGameMode.setOnClickListener {
            PeatsMonitorService.instance?.toggleGameMode()
                ?: PeatsStateStore.update { it.copy(gameMode = !it.gameMode) }
        }
        binding.chipTouchLock.setOnClickListener {
            PeatsMonitorService.instance?.toggleTouchLock()
                ?: PeatsStateStore.update { it.copy(touchLocked = !it.touchLocked) }
        }
        binding.chipLdac.setOnClickListener {
            PeatsMonitorService.instance?.toggleLdac()
                ?: PeatsStateStore.update { it.copy(ldac = !it.ldac) }
        }
        binding.chipMultipoint.setOnClickListener {
            PeatsMonitorService.instance?.toggleMultipoint()
                ?: PeatsStateStore.update { it.copy(multipoint = !it.multipoint) }
        }
        binding.chipDynamicBass.setOnClickListener {
            PeatsMonitorService.instance?.toggleDynamicBass()
                ?: PeatsStateStore.update { it.copy(dynamicBass = !it.dynamicBass) }
        }
        binding.chipWaterDrain.setOnClickListener {
            PeatsMonitorService.instance?.triggerWaterDrain()
            toast("Đã gửi lệnh sóng rung đẩy nước màng loa")
        }

        // Sleep Timer dialog
        binding.btnSleepTimer.setOnClickListener {
            val opts = arrayOf("Tắt hẹn ngủ", "15 phút", "30 phút", "45 phút", "60 phút")
            val mins = intArrayOf(0, 15, 30, 45, 60)
            MaterialAlertDialogBuilder(this, R.style.Theme_PeatsAir_Dialog)
                .setTitle("Hẹn giờ ngủ thông minh")
                .setItems(opts) { _, which ->
                    PeatsMonitorService.instance?.startSleepTimer(mins[which])
                    toast(if (mins[which] == 0) "Đã tắt hẹn ngủ" else "Hẹn ngủ ${mins[which]} phút (tự fade-out & khóa chạm)")
                }
                .show()
        }

        // 10-band Custom EQ Dialog
        binding.btnCustomEq.setOnClickListener { showCustomEqDialog() }

        // BLE RSSI Kalman Radar
        binding.btnToggleRadar.setOnClickListener {
            val svc = PeatsMonitorService.instance ?: return@setOnClickListener
            if (PeatsStateStore.state.radarScanning) {
                svc.btEngine.stopBleScan()
            } else {
                svc.btEngine.startBleScan(highFrequencyRadar = true)
            }
        }

        // Hardware + Directional AudioTrack Find My Bud
        binding.btnBeepLeft.setOnClickListener {
            val next = !PeatsStateStore.state.findLeftActive
            PeatsMonitorService.instance?.setFindBud(isLeft = true, enable = next)
        }
        binding.btnBeepRight.setOnClickListener {
            val next = !PeatsStateStore.state.findRightActive
            PeatsMonitorService.instance?.setFindBud(isLeft = false, enable = next)
        }

        // Manual re-poll
        binding.btnRefreshPoll.setOnClickListener {
            PeatsMonitorService.instance?.btEngine?.pollAllDeviceStates()
            toast("Đang đọc pin & trạng thái C30...")
        }
    }

    private fun sendAnc(mode: Int) {
        PeatsMonitorService.instance?.setAncMode(mode)
            ?: PeatsStateStore.update { it.copy(ancMode = mode) }
    }

    private fun showCustomEqDialog() {
        if (!RustCore.isLoaded) return
        val freqs = RustCore.nativeGetEqBandFreqs()
        val cur = PeatsStateStore.state.customEqGains.toMutableList()
        while (cur.size < 10) cur.add(0f)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (18 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
        }

        for (i in 0 until 10) {
            val f = freqs[i].toInt()
            val freqLabel = if (f >= 1000) "${f / 1000} kHz" else "$f Hz"
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            val tvBand = TextView(this).apply {
                text = String.format(Locale.US, "%-6s %+.1fdB", freqLabel, cur[i])
                textSize = 12f
                setTextColor(Color.parseColor("#0F172A"))
            }
            val sb = SeekBar(this).apply {
                max = 120 // -6.0 .. +6.0 in 0.1dB steps
                progress = ((cur[i] + 6f) * 10f).toInt().coerceIn(0, 120)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                        val db = (p - 60) / 10f
                        cur[i] = db
                        tvBand.text = String.format(Locale.US, "%-6s %+.1fdB", freqLabel, db)
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            row.addView(tvBand, LinearLayout.LayoutParams((115 * resources.displayMetrics.density).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(sb, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            container.addView(row)
        }

        val scroll = ScrollView(this).apply { addView(container) }
        MaterialAlertDialogBuilder(this, R.style.Theme_PeatsAir_Dialog)
            .setTitle("EQ 10-Band Phần Cứng (Bluetrum C30)")
            .setView(scroll)
            .setPositiveButton("Gửi xuống tai nghe") { _, _ ->
                PeatsStateStore.update { it.copy(activeEqPreset = -1, customEqGains = cur.toList()) }
                PeatsMonitorService.instance?.btEngine?.applyEq10Band(cur.toFloatArray())
                toast("Đã áp dụng EQ 10-band tùy chỉnh")
            }
            .setNeutralButton("Đặt phẳng 0dB") { _, _ ->
                val flat = FloatArray(10) { 0f }
                PeatsStateStore.update { it.copy(activeEqPreset = 0, customEqGains = flat.toList()) }
                PeatsMonitorService.instance?.btEngine?.applyEq10Band(flat)
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun renderState(st: EarbudState) {
        binding.tvHeaderDeviceName.text = st.deviceName.ifBlank { "SoundPEATS C30" }
        val fwTag = if (st.firmwareVersion != "--") " • FW ${st.firmwareVersion}" else ""
        binding.tvHeaderStatus.text = "${st.transport}$fwTag"

        binding.heroShowcase.finish = st.finishStyle
        binding.heroShowcase.caseBatteryPct = if (st.boxBattery >= 0) st.boxBattery else 85

        binding.tvBattLeft.text = formatBatt(st.leftBattery, st.leftCharging)
        binding.tvBattRight.text = formatBatt(st.rightBattery, st.rightCharging)
        binding.tvBattBox.text = formatBatt(st.boxBattery, st.boxCharging)

        binding.btnConnectDevice.text = if (st.connected) "Đã kết nối • Đổi thiết bị" else "Kết nối SoundPEATS C30"
        binding.btnFinishColor.text = "Màu: ${st.finishStyle.label.substringAfter(' ')}"

        // ANC pills
        stylePill(binding.pillAncDeep, st.ancMode == 1, R.color.ios_blue)
        stylePill(binding.pillAncAdaptive, st.ancMode == 3, R.color.ios_violet)
        stylePill(binding.pillAncTrans, st.ancMode == 2, R.color.ios_green)
        stylePill(binding.pillAncOff, st.ancMode == 0, R.color.text_primary)

        // Switches without feedback loop
        if (binding.swPopupEnabled.isChecked != st.popupEnabled) binding.swPopupEnabled.isChecked = st.popupEnabled
        if (binding.swAutoTransparency.isChecked != st.autoTransparencyOnPause) binding.swAutoTransparency.isChecked = st.autoTransparencyOnPause
        if (binding.swDynamicLoudness.isChecked != st.dynamicLoudnessEq) binding.swDynamicLoudness.isChecked = st.dynamicLoudnessEq

        // Hardware chips
        stylePill(binding.chipGameMode, st.gameMode, R.color.ios_violet)
        stylePill(binding.chipTouchLock, st.touchLocked, R.color.ios_amber)
        stylePill(binding.chipLdac, st.ldac, R.color.ios_blue)
        stylePill(binding.chipMultipoint, st.multipoint, R.color.ios_green)
        stylePill(binding.chipDynamicBass, st.dynamicBass, R.color.ios_rose)

        // Sleep timer label
        if (st.sleepTimerRemainingSec > 0) {
            val m = st.sleepTimerRemainingSec / 60
            val s = st.sleepTimerRemainingSec % 60
            binding.tvSleepLabel.text = String.format(Locale.US, "Đang hẹn ngủ: còn %02d:%02d", m, s)
            binding.btnSleepTimer.text = "Đổi / Tắt"
        } else {
            binding.tvSleepLabel.text = "Hẹn ngủ thông minh (Fade-out + Khóa chạm)"
            binding.btnSleepTimer.text = "Đặt giờ ngủ"
        }

        // EQ preset pills
        eqPresetViews.forEachIndexed { idx, tv ->
            stylePill(tv, st.activeEqPreset == idx, R.color.ios_blue)
        }

        // BLE RSSI Radar
        binding.rssiRadar.activeScanning = st.radarScanning
        binding.rssiRadar.proximityHeat = st.proximityHeat
        if (st.radarScanning) {
            binding.btnToggleRadar.text = "Dừng Radar"
            if (st.distanceMeters > 0f) {
                val hint = when {
                    st.proximityHeat >= 0.72f -> "Rất gần ngay đây!"
                    st.proximityHeat >= 0.42f -> "Đang tiến lại gần"
                    else -> "Còn khá xa"
                }
                binding.tvRadarDistance.text = String.format(Locale.US, "~%.1f m • %s", st.distanceMeters, hint)
                binding.tvRadarRssi.text = String.format(Locale.US, "Tín hiệu Kalman: %.0f dBm", st.rssiDbm)
            } else {
                binding.tvRadarDistance.text = "Đang quét sóng BLE C30..."
                binding.tvRadarRssi.text = "Di chuyển chậm quanh khu vực rơi tai nghe"
            }
        } else {
            binding.btnToggleRadar.text = "Bật Radar dò sóng"
            binding.tvRadarDistance.text = "Radar đang tắt"
            binding.tvRadarRssi.text = "Bật Radar để dò sóng BLE khi rơi tai nghe"
        }

        // Find My Bud buttons
        stylePill(binding.btnBeepLeft, st.findLeftActive, R.color.ios_rose)
        binding.btnBeepLeft.text = if (st.findLeftActive) "Đang kêu Trái (Dừng)" else "Kêu Tai Trái (L)"
        stylePill(binding.btnBeepRight, st.findRightActive, R.color.ios_rose)
        binding.btnBeepRight.text = if (st.findRightActive) "Đang kêu Phải (Dừng)" else "Kêu Tai Phải (R)"

        // Live TX/RX protocol log
        binding.tvProtocolLog.text = if (st.logs.isEmpty()) {
            "Sẵn sàng • SPP 00001101 / BLE 00001100 (Vendor 00 0A & EQ 00 1D)"
        } else {
            st.logs.takeLast(8).joinToString("\n")
        }
    }

    private fun formatBatt(pct: Int, charging: Boolean): String = when {
        pct !in 0..100 -> "--%"
        charging -> "${pct}% ⚡"
        else -> "${pct}%"
    }

    private fun stylePill(tv: TextView, active: Boolean, activeColorRes: Int) {
        val density = resources.displayMetrics.density
        if (active) {
            tv.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 18f * density
                setColor(ContextCompat.getColor(this@MainActivity, activeColorRes))
            }
            tv.setTextColor(Color.WHITE)
            tv.paint.isFakeBoldText = true
        } else {
            tv.setBackgroundResource(R.drawable.btn_ghost_pill)
            tv.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
            tv.paint.isFakeBoldText = false
        }
        tv.invalidate()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
