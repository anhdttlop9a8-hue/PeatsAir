/// SoundPEATS C30 (12mm PU+Titanium Driver) Acoustic DSP & BLE RSSI Kalman Radar.

/// Standard 10-band frequencies matching SoundPEATS PeatsAudio EQ engine (Hz).
pub const EQ_BAND_FREQS: [u16; 10] = [31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000];

/// Curated 10-band EQ presets tuned for SoundPEATS C30's 12mm Titanium diaphragm (dB, -6.0..+6.0).
pub fn preset_gains(preset_id: i32) -> [f32; 10] {
    match preset_id {
        0 => [0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0], // Studio Flat
        1 => [4.5, 4.0, 2.5, 0.5, -0.5, 0.0, 1.0, 1.5, 2.0, 1.5], // Deep Bass Boost
        2 => [-1.0, -0.5, 0.0, 1.0, 2.5, 3.5, 3.0, 2.0, 1.0, 0.5], // Vocal Clarity
        3 => [-2.5, -1.5, 0.0, 1.5, 2.5, 3.0, 4.5, 4.0, 2.5, 1.0], // FPS Footsteps (Gaming)
        4 => [2.5, 2.0, 1.0, 0.0, -0.5, 0.5, 1.5, 2.5, 3.0, 2.5], // V-Shape Hi-Res (LDAC)
        5 => [1.5, 1.0, 0.5, 0.0, 0.5, 1.0, 0.5, -0.5, -1.5, -2.5], // Warm Night / Chill
        _ => [0.0; 10],
    }
}

/// ISO 226 psychoacoustic Equal-Loudness compensation:
/// Human hearing loses low-bass and crisp high-frequency sensitivity at low SPL (20%..55% volume).
/// Smoothly adds warm sub-bass & gentle air when volume is low, tapering linearly to 0 dB at >= 72%.
pub fn compute_dynamic_loudness_eq(volume_pct: f32, base_gains: &[f32]) -> [f32; 10] {
    let mut out = [0.0f32; 10];
    let vol = volume_pct.clamp(0.0, 100.0);

    // Compensation intensity factor: 1.0 at <=20% vol, smoothly fading to 0.0 at >=72% vol
    let factor = if vol >= 72.0 {
        0.0
    } else if vol <= 20.0 {
        1.0
    } else {
        let t = (72.0 - vol) / 52.0;
        t * t * (3.0 - 2.0 * t) // smoothstep curve
    };

    // Psychoacoustic offset profile across [31..16k Hz]
    const LOUDNESS_SHAPE: [f32; 10] = [4.2, 3.6, 2.4, 1.0, 0.0, 0.0, 0.4, 1.0, 1.8, 2.2];

    for i in 0..10 {
        let base = if i < base_gains.len() { base_gains[i] } else { 0.0 };
        out[i] = (base + LOUDNESS_SHAPE[i] * factor).clamp(-6.0, 6.0);
    }
    out
}

/// 1D Kalman Filter for BLE RSSI Find-My-Bud Radar.
pub struct RssiKalman {
    pub x: f32, // filtered RSSI (dBm)
    pub p: f32, // error covariance
    pub initialized: bool,
}

impl RssiKalman {
    pub const fn new() -> Self {
        Self {
            x: -75.0,
            p: 10.0,
            initialized: false,
        }
    }

    pub fn reset(&mut self) {
        self.x = -75.0;
        self.p = 10.0;
        self.initialized = false;
    }

    /// Updates filter with raw RSSI (dBm) and returns (filtered_rssi, est_meters, proximity_0_to_1).
    pub fn update(&mut self, raw_rssi: f32, tx_power: f32) -> (f32, f32, f32) {
        let q = 0.65f32; // process noise
        let r = 8.5f32;  // measurement noise

        if !self.initialized {
            self.x = raw_rssi;
            self.p = 4.0;
            self.initialized = true;
        } else {
            // Predict
            self.p += q;
            // Kalman gain
            let k = self.p / (self.p + r);
            self.x += k * (raw_rssi - self.x);
            self.p *= 1.0 - k;
        }

        // Log-distance path loss model (indoor n = 2.4)
        let ratio = (tx_power - self.x) / (10.0 * 2.4);
        let meters = 10.0f32.powf(ratio).clamp(0.1, 25.0);

        // Proximity heat: 1.0 when <= -42 dBm (touching), 0.0 when <= -95 dBm (far)
        let heat = ((self.x + 95.0) / 53.0).clamp(0.0, 1.0);
        (self.x, meters, heat)
    }
}
