package com.tuananh.peatsair.core

/**
 * Zero-overhead JNI bridge to libpeatsair_core.so (Pure Rust, ARM64, 16 KB ELF aligned).
 * Handles SoundPEATS C30 (Bluetrum BT8972H) packet framing/parsing, BLE advertisement decoding,
 * ISO 226 dynamic loudness EQ math, 1D Kalman RSSI radar, and 120Hz AirPods spring physics.
 */
object RustCore {

    const val ACT_GET_LEFT_BATTERY = 1
    const val ACT_GET_RIGHT_BATTERY = 2
    const val ACT_GET_BOX_BATTERY = 3
    const val ACT_GET_VERSION = 4
    const val ACT_GET_ANC = 5
    const val ACT_SET_ANC = 6           // arg: 0=Normal, 1=ANC, 2=Transparent, 3=Adaptive
    const val ACT_GET_GAME_MODE = 7
    const val ACT_SET_GAME_MODE = 8     // arg: 0/1
    const val ACT_GET_TOUCH_LOCK = 9
    const val ACT_SET_TOUCH_LOCK = 10   // arg: 0/1
    const val ACT_GET_MULTIPOINT = 11
    const val ACT_SET_MULTIPOINT = 12   // arg: 0/1
    const val ACT_GET_LDAC = 13
    const val ACT_SET_LDAC = 14         // arg: 0/1
    const val ACT_GET_DYNAMIC_BASS = 15
    const val ACT_SET_DYNAMIC_BASS = 16 // arg: 0/1
    const val ACT_GET_SPACE_AUDIO = 17
    const val ACT_SET_SPACE_AUDIO = 18  // arg: 0/1
    const val ACT_SET_FIND_LEFT = 19    // arg: 0/1
    const val ACT_SET_FIND_RIGHT = 20   // arg: 0/1
    const val ACT_SET_WATER_DRAIN = 21  // arg: 0/1

    @Volatile
    var isLoaded: Boolean = false
        private set

    @Volatile
    var loadError: String? = null
        private set

    init {
        try {
            System.loadLibrary("peatsair_core")
            isLoaded = true
        } catch (t: Throwable) {
            isLoaded = false
            loadError = t.message ?: t.javaClass.simpleName
        }
    }

    @JvmStatic external fun nativeVersion(): String
    @JvmStatic external fun nativeBuildCommand(action: Int, arg: Int): ByteArray
    @JvmStatic external fun nativeBuildEqBandPacket(
        totalBands: Int,
        band1Based: Int,
        masterGainDb: Float,
        freqHz: Int,
        gainDb: Float,
        qFactor: Float
    ): ByteArray
    @JvmStatic external fun nativeParsePacket(raw: ByteArray): String
    @JvmStatic external fun nativeParseBleAdvertisement(companyId: Int, mfgData: ByteArray): String
    @JvmStatic external fun nativeGetEqPreset(presetId: Int): FloatArray
    @JvmStatic external fun nativeGetEqBandFreqs(): FloatArray
    @JvmStatic external fun nativeComputeDynamicLoudnessEq(volumePct: Float, baseGains: FloatArray): FloatArray
    @JvmStatic external fun nativeResetRssiFilter()
    @JvmStatic external fun nativeFilterRssi(rawRssi: Float, txPower: Float): FloatArray
    @JvmStatic external fun nativePopupTriggerOpen(ancTabIndex: Float)
    @JvmStatic external fun nativePopupTriggerDismiss()
    @JvmStatic external fun nativePopupSetAncTab(ancTabIndex: Float)
    @JvmStatic external fun nativePopupSpinDrag(deltaYaw: Float, deltaPitch: Float, dragging: Boolean)
    @JvmStatic external fun nativePopupStepFrame(dtSec: Float): FloatArray
}
