use crate::jni_raw::json_escape;

/// Verified SoundPEATS C30 / Bluetrum BT8972H wire protocol
/// Extracted directly from PeatsAudio 1.9.46 (BtDataUtilKt, FunctionEnum, FunctionStatusEnum, EqUtilKt).
///
/// Frame layout:
///   [0]     SOF      = 0xFF
///   [1]     VERSION  = 0x04
///   [2]     FLAGS    = 0x00
///   [3]     LENGTH   = payload.len() as u8
///   [4..6]  VENDOR   = [0x00, 0x0A] (control) or [0x00, 0x1D] (EQ)
///   [6..8]  COMMAND  = 2-byte big-endian opcode
///   [8..]   PAYLOAD  = N bytes

pub const SOF: u8 = 0xFF;
pub const VERSION: u8 = 0x04;
pub const FLAGS: u8 = 0x00;
pub const VENDOR_PEATS: [u8; 2] = [0x00, 0x0A];
pub const VENDOR_EQ: [u8; 2] = [0x00, 0x1D];

// Command IDs (verified from FunctionEnum.smali)
pub const CMD_GET_LEFT_BATTERY: [u8; 2] = [0x03, 0x06];
pub const CMD_RES_LEFT_BATTERY: [u8; 2] = [0x83, 0x06];
pub const CMD_GET_RIGHT_BATTERY: [u8; 2] = [0x03, 0x07];
pub const CMD_RES_RIGHT_BATTERY: [u8; 2] = [0x83, 0x07];
pub const CMD_GET_BOX_BATTERY: [u8; 2] = [0x03, 0x23];
pub const CMD_RES_BOX_BATTERY: [u8; 2] = [0x83, 0x23];
pub const CMD_GET_VERSION: [u8; 2] = [0x03, 0x09];
pub const CMD_RES_VERSION: [u8; 2] = [0x83, 0x09];

pub const CMD_GET_ANC: [u8; 2] = [0x03, 0x10];
pub const CMD_RES_ANC: [u8; 2] = [0x83, 0x10];
pub const CMD_SET_ANC: [u8; 2] = [0x03, 0x11];

pub const CMD_GET_GAME_MODE: [u8; 2] = [0x03, 0x0E];
pub const CMD_RES_GAME_MODE: [u8; 2] = [0x83, 0x0E];
pub const CMD_SET_GAME_MODE: [u8; 2] = [0x03, 0x0F];

pub const CMD_GET_TOUCH_LOCK: [u8; 2] = [0x03, 0x12];
pub const CMD_RES_TOUCH_LOCK: [u8; 2] = [0x83, 0x12];
pub const CMD_SET_TOUCH_LOCK: [u8; 2] = [0x03, 0x13];

pub const CMD_GET_MULTIPOINT: [u8; 2] = [0x03, 0x14];
pub const CMD_RES_MULTIPOINT: [u8; 2] = [0x83, 0x14];
pub const CMD_SET_MULTIPOINT: [u8; 2] = [0x03, 0x15];

pub const CMD_GET_LDAC: [u8; 2] = [0x03, 0x38];
pub const CMD_RES_LDAC: [u8; 2] = [0x83, 0x38];
pub const CMD_SET_LDAC: [u8; 2] = [0x03, 0x39];

pub const CMD_GET_DYNAMIC_BASS: [u8; 2] = [0x03, 0x3C];
pub const CMD_RES_DYNAMIC_BASS: [u8; 2] = [0x83, 0x3C];
pub const CMD_SET_DYNAMIC_BASS: [u8; 2] = [0x03, 0x3D];

pub const CMD_GET_SPACE_AUDIO: [u8; 2] = [0x03, 0x57];
pub const CMD_RES_SPACE_AUDIO: [u8; 2] = [0x83, 0x57];
pub const CMD_SET_SPACE_AUDIO: [u8; 2] = [0x03, 0x58];

pub const CMD_GET_FIND_LEFT: [u8; 2] = [0x03, 0x4A];
pub const CMD_RES_FIND_LEFT: [u8; 2] = [0x83, 0x4A];
pub const CMD_SET_FIND_LEFT: [u8; 2] = [0x03, 0x3A];

pub const CMD_GET_FIND_RIGHT: [u8; 2] = [0x03, 0x4B];
pub const CMD_RES_FIND_RIGHT: [u8; 2] = [0x83, 0x4B];
pub const CMD_SET_FIND_RIGHT: [u8; 2] = [0x03, 0x3B];

pub const CMD_GET_WATER_DRAIN: [u8; 2] = [0x03, 0x50];
pub const CMD_RES_WATER_DRAIN: [u8; 2] = [0x83, 0x50];
pub const CMD_SET_WATER_DRAIN: [u8; 2] = [0x03, 0x3E];

pub const CMD_APPLY_EQ_V2: [u8; 2] = [0x0E, 0x02];

pub fn encode_packet(vendor: [u8; 2], cmd: [u8; 2], payload: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(8 + payload.len());
    out.push(SOF);
    out.push(VERSION);
    out.push(FLAGS);
    out.push((payload.len() & 0xFF) as u8);
    out.push(vendor[0]);
    out.push(vendor[1]);
    out.push(cmd[0]);
    out.push(cmd[1]);
    out.extend_from_slice(payload);
    out
}

/// High-level command builder dispatched by integer action ID from Kotlin.
/// action:
///   1  = GET_LEFT_BATTERY
///   2  = GET_RIGHT_BATTERY
///   3  = GET_BOX_BATTERY
///   4  = GET_VERSION
///   5  = GET_ANC
///   6  = SET_ANC (arg: 0=Normal, 1=ANC, 2=Transparent, 3=Adaptive)
///   7  = GET_GAME_MODE
///   8  = SET_GAME_MODE (arg: 0/1)
///   9  = GET_TOUCH_LOCK
///   10 = SET_TOUCH_LOCK (arg: 0/1)
///   11 = GET_MULTIPOINT
///   12 = SET_MULTIPOINT (arg: 0/1)
///   13 = GET_LDAC
///   14 = SET_LDAC (arg: 0/1)
///   15 = GET_DYNAMIC_BASS
///   16 = SET_DYNAMIC_BASS (arg: 0/1)
///   17 = GET_SPACE_AUDIO
///   18 = SET_SPACE_AUDIO (arg: 0/1)
///   19 = SET_FIND_LEFT (arg: 0/1)
///   20 = SET_FIND_RIGHT (arg: 0/1)
///   21 = SET_WATER_DRAIN (arg: 0/1)
pub fn build_command(action: i32, arg: i32) -> Vec<u8> {
    let b = (arg & 0xFF) as u8;
    match action {
        1 => encode_packet(VENDOR_PEATS, CMD_GET_LEFT_BATTERY, &[]),
        2 => encode_packet(VENDOR_PEATS, CMD_GET_RIGHT_BATTERY, &[]),
        3 => encode_packet(VENDOR_PEATS, CMD_GET_BOX_BATTERY, &[]),
        4 => encode_packet(VENDOR_PEATS, CMD_GET_VERSION, &[]),
        5 => encode_packet(VENDOR_PEATS, CMD_GET_ANC, &[]),
        6 => encode_packet(VENDOR_PEATS, CMD_SET_ANC, &[b]),
        7 => encode_packet(VENDOR_PEATS, CMD_GET_GAME_MODE, &[]),
        8 => encode_packet(VENDOR_PEATS, CMD_SET_GAME_MODE, &[b]),
        9 => encode_packet(VENDOR_PEATS, CMD_GET_TOUCH_LOCK, &[]),
        10 => encode_packet(VENDOR_PEATS, CMD_SET_TOUCH_LOCK, &[b]),
        11 => encode_packet(VENDOR_PEATS, CMD_GET_MULTIPOINT, &[]),
        12 => encode_packet(VENDOR_PEATS, CMD_SET_MULTIPOINT, &[b]),
        13 => encode_packet(VENDOR_PEATS, CMD_GET_LDAC, &[]),
        14 => encode_packet(VENDOR_PEATS, CMD_SET_LDAC, &[b]),
        15 => encode_packet(VENDOR_PEATS, CMD_GET_DYNAMIC_BASS, &[]),
        16 => encode_packet(VENDOR_PEATS, CMD_SET_DYNAMIC_BASS, &[b]),
        17 => encode_packet(VENDOR_PEATS, CMD_GET_SPACE_AUDIO, &[]),
        18 => encode_packet(VENDOR_PEATS, CMD_SET_SPACE_AUDIO, &[b]),
        19 => encode_packet(VENDOR_PEATS, CMD_SET_FIND_LEFT, &[b]),
        20 => encode_packet(VENDOR_PEATS, CMD_SET_FIND_RIGHT, &[b]),
        21 => encode_packet(VENDOR_PEATS, CMD_SET_WATER_DRAIN, &[b]),
        _ => Vec::new(),
    }
}

/// Verified EQ v2 packet encoder from EqUtilKt.eqPointToByteArray:
/// Payload (10 bytes):
///   [0] total_bands
///   [1] band_index_1based (1..total)
///   [2..4] (master_gain_db * 60.0) as i16 BE
///   [4..6] (freq_hz * 3) as u16 BE
///   [6..8] (gain_db * 60.0) as i16 BE
///   [8..10] (q * 4096.0) as u16 BE
pub fn build_eq_v2_band(
    total_bands: u8,
    band_1based: u8,
    master_gain_db: f32,
    freq_hz: u16,
    gain_db: f32,
    q_factor: f32,
) -> Vec<u8> {
    let mg = (master_gain_db * 60.0).round() as i16;
    let fq = freq_hz.saturating_mul(3);
    let gn = (gain_db * 60.0).round() as i16;
    let q = (q_factor * 4096.0).round().clamp(0.0, 65535.0) as u16;

    let payload = [
        total_bands,
        band_1based,
        ((mg >> 8) & 0xFF) as u8,
        (mg & 0xFF) as u8,
        ((fq >> 8) & 0xFF) as u8,
        (fq & 0xFF) as u8,
        ((gn >> 8) & 0xFF) as u8,
        (gn & 0xFF) as u8,
        ((q >> 8) & 0xFF) as u8,
        (q & 0xFF) as u8,
    ];
    encode_packet(VENDOR_EQ, CMD_APPLY_EQ_V2, &payload)
}

fn to_hex(bytes: &[u8]) -> String {
    let mut s = String::with_capacity(bytes.len() * 3);
    for (i, &b) in bytes.iter().enumerate() {
        if i > 0 {
            s.push(' ');
        }
        use std::fmt::Write;
        let _ = write!(&mut s, "{:02X}", b);
    }
    s
}

/// Parses an incoming SPP / BLE GATT frame into a structured JSON event.
/// Matches BtDataUtilKt.handleData() battery & feature response parsing.
pub fn parse_packet_json(raw: &[u8]) -> String {
    if raw.len() < 8 || raw[0] != SOF {
        return format!(
            "{{\"valid\":false,\"type\":\"invalid\",\"raw\":\"{}\"}}",
            to_hex(raw)
        );
    }
    let cmd = [raw[6], raw[7]];
    let payload = &raw[8..];

    // Some firmware responses prefix payload with 1 status byte (0x00 = OK) followed by value,
    // while battery responses carry 1 or 2 bytes directly (see BtDataUtilKt lines 1222-1255).
    let parse_batt = |p: &[u8]| -> i32 {
        if p.len() >= 2 {
            // If byte 0 is status 0x00 and byte 1 is 0..=100, or big-endian u16
            let v16 = (((p[0] as u16) << 8) | (p[1] as u16)) as i32;
            if v16 <= 100 {
                v16
            } else if p[0] <= 100 {
                p[0] as i32
            } else if p[1] <= 100 {
                p[1] as i32
            } else {
                -1
            }
        } else if p.len() == 1 {
            let v = p[0];
            if v <= 100 {
                v as i32
            } else if (v & 0x7F) <= 100 {
                (v & 0x7F) as i32
            } else {
                -1
            }
        } else {
            -1
        }
    };

    let parse_state_byte = |p: &[u8]| -> i32 {
        if p.len() >= 2 && p[0] == 0x00 {
            p[1] as i32
        } else if !p.is_empty() {
            p[0] as i32
        } else {
            -1
        }
    };

    let (ev_type, value, text) = match cmd {
        CMD_RES_LEFT_BATTERY => ("battery_left", parse_batt(payload), String::new()),
        CMD_RES_RIGHT_BATTERY => ("battery_right", parse_batt(payload), String::new()),
        CMD_RES_BOX_BATTERY => ("battery_box", parse_batt(payload), String::new()),
        CMD_RES_VERSION => {
            let clean: String = payload
                .iter()
                .copied()
                .filter(|&b| b >= 0x20 && b <= 0x7E)
                .map(|b| b as char)
                .collect();
            ("version", 0, clean)
        }
        CMD_RES_ANC => ("anc_mode", parse_state_byte(payload), String::new()),
        CMD_RES_GAME_MODE => ("game_mode", parse_state_byte(payload), String::new()),
        CMD_RES_TOUCH_LOCK => ("touch_lock", parse_state_byte(payload), String::new()),
        CMD_RES_MULTIPOINT => ("multipoint", parse_state_byte(payload), String::new()),
        CMD_RES_LDAC => ("ldac", parse_state_byte(payload), String::new()),
        CMD_RES_DYNAMIC_BASS => ("dynamic_bass", parse_state_byte(payload), String::new()),
        CMD_RES_SPACE_AUDIO => ("space_audio", parse_state_byte(payload), String::new()),
        CMD_RES_FIND_LEFT => ("find_left", parse_state_byte(payload), String::new()),
        CMD_RES_FIND_RIGHT => ("find_right", parse_state_byte(payload), String::new()),
        CMD_RES_WATER_DRAIN => ("water_drain", parse_state_byte(payload), String::new()),
        _ => ("other", parse_state_byte(payload), String::new()),
    };

    format!(
        "{{\"valid\":true,\"type\":\"{}\",\"cmd\":\"{:02X}{:02X}\",\"value\":{},\"text\":\"{}\",\"raw\":\"{}\"}}",
        ev_type,
        cmd[0],
        cmd[1],
        value,
        json_escape(&text),
        to_hex(raw)
    )
}

/// Parses BLE ScanRecord Manufacturer Data exactly like DefaultBleDeviceInfoModel.kt:
/// Prepends company_id (LE 2 bytes) + data -> `raw`:
///   - If raw.len() == 6: raw[0..6] is Classic MAC.
///   - If raw.len() in 15..=20:
///       raw[2..4] = companyId, raw[4..6] = productId,
///       raw[6] = leftBatt (bit7=charging, bits0..6=0..100, 0xFF=absent),
///       raw[7] = rightBatt, raw[8] = boxBatt,
///       raw[13..raw.len()-1] = Classic MAC (6 bytes when len==20) or raw[9..15] fallback.
pub fn parse_ble_advertisement_json(company_id: u16, mfg_data: &[u8]) -> String {
    let mut raw = Vec::with_capacity(2 + mfg_data.len());
    raw.push((company_id & 0xFF) as u8);
    raw.push(((company_id >> 8) & 0xFF) as u8);
    raw.extend_from_slice(mfg_data);

    let decode_adv_batt = |b: u8| -> (i32, bool) {
        if b == 0xFF || b == 0x7F {
            return (-1, false);
        }
        let charging = (b & 0x80) != 0;
        let pct = (b & 0x7F) as i32;
        if pct <= 100 {
            (pct, charging)
        } else {
            (-1, false)
        }
    };

    let format_mac = |slice: &[u8]| -> String {
        if slice.len() != 6 {
            return String::new();
        }
        format!(
            "{:02X}:{:02X}:{:02X}:{:02X}:{:02X}:{:02X}",
            slice[0], slice[1], slice[2], slice[3], slice[4], slice[5]
        )
    };

    if raw.len() == 6 {
        let mac = format_mac(&raw[0..6]);
        return format!(
            "{{\"matched\":true,\"hasBattery\":false,\"classicMac\":\"{}\",\"left\":-1,\"right\":-1,\"box\":-1,\"leftCharging\":false,\"rightCharging\":false,\"boxCharging\":false,\"raw\":\"{}\"}}",
            mac,
            to_hex(&raw)
        );
    }

    if raw.len() >= 15 && raw.len() <= 20 {
        let (left, l_chg) = decode_adv_batt(raw[6]);
        let (right, r_chg) = decode_adv_batt(raw[7]);
        let (box_b, b_chg) = decode_adv_batt(raw[8]);
        let mac = if raw.len() >= 20 {
            format_mac(&raw[13..19])
        } else {
            String::new()
        };
        let has_batt = left >= 0 || right >= 0 || box_b >= 0;
        return format!(
            "{{\"matched\":true,\"hasBattery\":{},\"classicMac\":\"{}\",\"left\":{},\"right\":{},\"box\":{},\"leftCharging\":{},\"rightCharging\":{},\"boxCharging\":{},\"raw\":\"{}\"}}",
            has_batt,
            mac,
            left,
            right,
            box_b,
            l_chg,
            r_chg,
            b_chg,
            to_hex(&raw)
        );
    }

    format!(
        "{{\"matched\":false,\"hasBattery\":false,\"classicMac\":\"\",\"left\":-1,\"right\":-1,\"box\":-1,\"leftCharging\":false,\"rightCharging\":false,\"boxCharging\":false,\"raw\":\"{}\"}}",
        to_hex(&raw)
    )
}
