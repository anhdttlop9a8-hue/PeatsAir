mod dsp;
mod jni_raw;
mod physics;
mod protocol;

use std::sync::Mutex;

use dsp::{compute_dynamic_loudness_eq, preset_gains, RssiKalman, EQ_BAND_FREQS};
use jni_raw::{
    from_jbyte_array, from_jfloat_array, to_jbyte_array, to_jfloat_array, to_jstring, JByteArray,
    JClass, JFloatArray, JString, JniEnv,
};
use physics::AirPopupPhysics;
use protocol::{build_command, build_eq_v2_band, parse_ble_advertisement_json, parse_packet_json};

static POPUP_PHYS: Mutex<AirPopupPhysics> = Mutex::new(AirPopupPhysics::new());
static RSSI_FILTER: Mutex<RssiKalman> = Mutex::new(RssiKalman::new());

#[no_mangle]
pub extern "C" fn Java_com_tuananh_peatsair_core_RustCore_nativeVersion(
    env: JniEnv,
    _cls: JClass,
) -> JString {
    unsafe { to_jstring(env, "PeatsAir Rust Core v1.0 (Bluetrum BT8972H + 120Hz Physics)") }
}

#[no_mangle]
pub extern "C" fn Java_com_tuananh_peatsair_core_RustCore_nativeBuildCommand(
    env: JniEnv,
    _cls: JClass,
    action: i32,
    arg: i32,
) -> JByteArray {
    let bytes = build_command(action, arg);
    unsafe { to_jbyte_array(env, &bytes) }
}

#[no_mangle]
pub extern "C" fn Java_com_tuananh_peatsair_core_RustCore_nativeBuildEqBandPacket(
    env: JniEnv,
    _cls: JClass,
    total_bands: i32,
    band_1based: i32,
    master_gain_db: f32,
    freq_hz: i32,
    gain_db: f32,
    q_factor: f32,
) -> JByteArray {
    let bytes = build_eq_v2_band(
        total_bands.clamp(1, 10) as u8,
        band_1based.clamp(1, 10) as u8,
        master_gain_db,
        freq_hz.clamp(20, 20000) as u16,
        gain_db,
        q_factor,
    );
    unsafe { to_jbyte_array(env, &bytes) }
}

#[no_mangle]
pub extern "C" fn Java_com_tuananh_peatsair_core_RustCore_nativeParsePacket(
    env: JniEnv,
    _cls: JClass,
    raw: JByteArray,
) -> JString {
    unsafe {
        let data = from_jbyte_array(env, raw);
        let json = parse_packet_json(&data);
        to_jstring(env, &json)
    }
}

#[no_mangle]
pub extern "C" fn Java_com_tuananh_peatsair_core_RustCore_nativeParseBleAdvertisement(
    env: JniEnv,
    _cls: JClass,
    company_id: i32,
    mfg_data: JByteArray,
) -> JString {
    unsafe {
        let data = from_jbyte_array(env, mfg_data);
        let json = parse_ble_advertisement_json((company_id & 0xFFFF) as u16, &data);
        to_jstring(env, &json)
    }
}

#[no_mangle]
pub extern "C" fn Java_com_tuananh_peatsair_core_RustCore_nativeGetEqPreset(
    env: JniEnv,
    _cls: JClass,
    preset_id: i32,
) -> JFloatArray {
    let gains = preset_gains(preset_id);
    unsafe { to_jfloat_array(env, &gains) }
}

#[no_mangle]
pub extern "C" fn Java_com_tuananh_peatsair_core_RustCore_nativeGetEqBandFreqs(
    env: JniEnv,
    _cls: JClass,
) -> JFloatArray {
    let mut f = [0.0f32; 10];
    for i in 0..10 {
        f[i] = EQ_BAND_FREQS[i] as f32;
    }
    unsafe { to_jfloat_array(env, &f) }
}

#[no_mangle]
pub extern "C" fn Java_com_tuananh_peatsair_core_RustCore_nativeComputeDynamicLoudnessEq(
    env: JniEnv,
    _cls: JClass,
    volume_pct: f32,
    base_gains: JFloatArray,
) -> JFloatArray {
    unsafe {
        let base = from_jfloat_array(env, base_gains);
        let out = compute_dynamic_loudness_eq(volume_pct, &base);
        to_jfloat_array(env, &out)
    }
}

#[no_mangle]
pub extern "C" fn Java_com_tuananh_peatsair_core_RustCore_nativeResetRssiFilter(
    _env: JniEnv,
    _cls: JClass,
) {
    if let Ok(mut guard) = RSSI_FILTER.lock() {
        guard.reset();
    }
}

#[no_mangle]
pub extern "C" fn Java_com_tuananh_peatsair_core_RustCore_nativeFilterRssi(
    env: JniEnv,
    _cls: JClass,
    raw_rssi: f32,
    tx_power: f32,
) -> JFloatArray {
    let res = if let Ok(mut guard) = RSSI_FILTER.lock() {
        let (f_rssi, meters, heat) = guard.update(raw_rssi, tx_power);
        [f_rssi, meters, heat]
    } else {
        [raw_rssi, 2.0, 0.5]
    };
    unsafe { to_jfloat_array(env, &res) }
}

#[no_mangle]
pub extern "C" fn Java_com_tuananh_peatsair_core_RustCore_nativePopupTriggerOpen(
    _env: JniEnv,
    _cls: JClass,
    anc_tab_index: f32,
) {
    if let Ok(mut guard) = POPUP_PHYS.lock() {
        guard.trigger_open(anc_tab_index);
    }
}

#[no_mangle]
pub extern "C" fn Java_com_tuananh_peatsair_core_RustCore_nativePopupTriggerDismiss(
    _env: JniEnv,
    _cls: JClass,
) {
    if let Ok(mut guard) = POPUP_PHYS.lock() {
        guard.trigger_dismiss();
    }
}

#[no_mangle]
pub extern "C" fn Java_com_tuananh_peatsair_core_RustCore_nativePopupSetAncTab(
    _env: JniEnv,
    _cls: JClass,
    anc_tab_index: f32,
) {
    if let Ok(mut guard) = POPUP_PHYS.lock() {
        guard.set_anc_tab(anc_tab_index);
    }
}

#[no_mangle]
pub extern "C" fn Java_com_tuananh_peatsair_core_RustCore_nativePopupSpinDrag(
    _env: JniEnv,
    _cls: JClass,
    delta_yaw: f32,
    delta_pitch: f32,
    dragging: u8,
) {
    if let Ok(mut guard) = POPUP_PHYS.lock() {
        guard.apply_spin_drag(delta_yaw, delta_pitch, dragging != 0);
    }
}

#[no_mangle]
pub extern "C" fn Java_com_tuananh_peatsair_core_RustCore_nativePopupStepFrame(
    env: JniEnv,
    _cls: JClass,
    dt_sec: f32,
) -> JFloatArray {
    let state = if let Ok(mut guard) = POPUP_PHYS.lock() {
        guard.step_frame(dt_sec)
    } else {
        [1.0, 1.0, 96.0, 1.0, 0.0, 0.22, 0.0, 1.0, 0.0, 0.0]
    };
    unsafe { to_jfloat_array(env, &state) }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_soundpeats_wire_frames() {
        // GET_LEFT_BATTERY -> FF 04 00 00 00 0A 03 06
        assert_eq!(
            build_command(1, 0),
            vec![0xFF, 0x04, 0x00, 0x00, 0x00, 0x0A, 0x03, 0x06]
        );
        // SET_ANC(Transparency=2) -> FF 04 00 01 00 0A 03 11 02
        assert_eq!(
            build_command(6, 2),
            vec![0xFF, 0x04, 0x00, 0x01, 0x00, 0x0A, 0x03, 0x11, 0x02]
        );
        // SET_TOUCH_LOCK(ON=1) -> FF 04 00 01 00 0A 03 13 01
        assert_eq!(
            build_command(10, 1),
            vec![0xFF, 0x04, 0x00, 0x01, 0x00, 0x0A, 0x03, 0x13, 0x01]
        );
        // EQ v2 band 1 of 10, master=0, freq=62Hz (*3=186=0x00BA), gain=+3.0dB (*60=180=0x00B4), Q=1.0 (*4096=0x1000)
        assert_eq!(
            build_eq_v2_band(10, 1, 0.0, 62, 3.0, 1.0),
            vec![
                0xFF, 0x04, 0x00, 0x0A, 0x00, 0x1D, 0x0E, 0x02,
                0x0A, 0x01, 0x00, 0x00, 0x00, 0xBA, 0x00, 0xB4, 0x10, 0x00
            ]
        );
    }

    #[test]
    fn test_parse_battery_and_ble_adv() {
        let pkt = vec![0xFF, 0x04, 0x00, 0x01, 0x00, 0x0A, 0x83, 0x06, 0x5A]; // 90%
        let json = parse_packet_json(&pkt);
        assert!(json.contains("\"type\":\"battery_left\""));
        assert!(json.contains("\"value\":90"));

        // 20-byte adv: company_id=0x000A (2 bytes) + 18 bytes mfg_data
        let mfg = [
            0x01, 0x02, // raw[2..4]
            0x30, 0x00, // raw[4..6]
            0x64,       // raw[6] left=100%
            0xD2,       // raw[7] right=82% charging (0x80 | 82)
            0x50,       // raw[8] box=80%
            0x00, 0x00, 0x00, 0x00, // raw[9..13]
            0xAA, 0xBB, 0xCC, 0xDD, 0xEE, 0xFF, // raw[13..19] classic MAC
            0x01,       // raw[19]
        ];
        let adv_json = parse_ble_advertisement_json(0x000A, &mfg);
        assert!(adv_json.contains("\"left\":100"));
        assert!(adv_json.contains("\"right\":82"));
        assert!(adv_json.contains("\"rightCharging\":true"));
        assert!(adv_json.contains("\"box\":80"));
        assert!(adv_json.contains("\"classicMac\":\"AA:BB:CC:DD:EE:FF\""));
    }

    #[test]
    fn test_loudness_and_physics() {
        let low = compute_dynamic_loudness_eq(20.0, &[0.0; 10]);
        let high = compute_dynamic_loudness_eq(85.0, &[0.0; 10]);
        assert!(low[0] > 3.5);
        assert_eq!(high[0], 0.0);

        let mut p = AirPopupPhysics::new();
        p.trigger_open(0.0);
        let mut s = [0.0f32; 10];
        for _ in 0..90 {
            s = p.step_frame(1.0 / 120.0);
        }
        assert!(s[0] > 0.95);
        assert!(s[2] > 80.0);
        assert!(s[7] > 0.70);
    }
}
