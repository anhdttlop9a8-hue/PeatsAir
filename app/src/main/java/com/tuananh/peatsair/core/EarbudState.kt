package com.tuananh.peatsair.core

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

enum class EarbudFinish(val id: Int, val label: String) {
    OBSIDIAN(0, "Đen Obsidian"),
    PEARL(1, "Trắng Ngọc Trai"),
    TITANIUM(2, "Xanh Titan")
}

data class EarbudState(
    val connected: Boolean = false,
    val transport: String = "Chưa kết nối",
    val deviceName: String = "SoundPEATS C30",
    val deviceMac: String = "",
    val firmwareVersion: String = "--",

    val leftBattery: Int = -1,
    val rightBattery: Int = -1,
    val boxBattery: Int = -1,
    val leftCharging: Boolean = false,
    val rightCharging: Boolean = false,
    val boxCharging: Boolean = false,

    // 0 = Normal, 1 = ANC (-52dB), 2 = Transparency, 3 = Adaptive ANC
    val ancMode: Int = 1,
    val gameMode: Boolean = false,
    val touchLocked: Boolean = false,
    val multipoint: Boolean = false,
    val ldac: Boolean = true,
    val dynamicBass: Boolean = false,
    val spaceAudio: Boolean = false,
    val findLeftActive: Boolean = false,
    val findRightActive: Boolean = false,

    // BLE RSSI Kalman Radar state
    val radarScanning: Boolean = false,
    val rssiDbm: Float = -95f,
    val distanceMeters: Float = 0f,
    val proximityHeat: Float = 0f,

    // Smart Mod automation settings
    val popupEnabled: Boolean = true,
    val autoTransparencyOnPause: Boolean = true,
    val dynamicLoudnessEq: Boolean = false,
    val finishStyle: EarbudFinish = EarbudFinish.OBSIDIAN,
    val activeEqPreset: Int = 4, // V-Shape Hi-Res default
    val customEqGains: List<Float> = listOf(2.5f, 2.0f, 1.0f, 0.0f, -0.5f, 0.5f, 1.5f, 2.5f, 3.0f, 2.5f),
    val sleepTimerRemainingSec: Int = 0,

    // Live raw hex logs
    val logs: List<String> = emptyList()
)

object PeatsStateStore {

    private const val PREFS = "peatsair_prefs"
    private val listeners = CopyOnWriteArrayList<(EarbudState) -> Unit>()

    @Volatile
    var state: EarbudState = EarbudState()
        private set

    fun loadPrefs(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val finishId = p.getInt("finish_style", EarbudFinish.OBSIDIAN.id)
        val finish = EarbudFinish.entries.firstOrNull { it.id == finishId } ?: EarbudFinish.OBSIDIAN
        val preset = p.getInt("eq_preset", 4)
        val gains = if (RustCore.isLoaded) RustCore.nativeGetEqPreset(preset).toList() else state.customEqGains

        update {
            it.copy(
                deviceName = p.getString("last_name", "SoundPEATS C30") ?: "SoundPEATS C30",
                deviceMac = p.getString("last_mac", "") ?: "",
                popupEnabled = p.getBoolean("popup_enabled", true),
                autoTransparencyOnPause = p.getBoolean("auto_trans_pause", true),
                dynamicLoudnessEq = p.getBoolean("dynamic_loudness", false),
                finishStyle = finish,
                activeEqPreset = preset,
                customEqGains = gains
            )
        }
    }

    fun savePrefs(context: Context) {
        val s = state
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("last_name", s.deviceName)
            .putString("last_mac", s.deviceMac)
            .putBoolean("popup_enabled", s.popupEnabled)
            .putBoolean("auto_trans_pause", s.autoTransparencyOnPause)
            .putBoolean("dynamic_loudness", s.dynamicLoudnessEq)
            .putInt("finish_style", s.finishStyle.id)
            .putInt("eq_preset", s.activeEqPreset)
            .apply()
    }

    @Synchronized
    fun update(transform: (EarbudState) -> EarbudState) {
        val next = transform(state)
        state = next
        listeners.forEach { it(next) }
    }

    fun appendLog(line: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        update { st ->
            val nextLogs = (st.logs + "[$ts] $line").takeLast(40)
            st.copy(logs = nextLogs)
        }
    }

    fun subscribe(listener: (EarbudState) -> Unit): () -> Unit {
        listeners.add(listener)
        listener(state)
        return { listeners.remove(listener) }
    }
}
