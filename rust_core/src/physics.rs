/// 120Hz Apple iOS 26 Spring-Damper & Interactive 3D AirPods Popup Physics Engine in Rust.
/// Drives:
///   - Under-damped bottom sheet entrance & swipe-dismiss
///   - Staggered case lid hinge opening (0 -> 96 deg) + haptic snap trigger
///   - Earbud elevation lift + interactive touch-spin yaw momentum & pitch tilt
///   - Staggered Apple battery ring sweep (0 -> 1)
///   - Sliding liquid glass ANC segmented pill thumb (0..2)

pub struct Spring1D {
    pub pos: f32,
    pub vel: f32,
    pub target: f32,
    pub stiffness: f32,
    pub damping: f32,
}

impl Spring1D {
    pub const fn new(initial: f32, stiffness: f32, damping: f32) -> Self {
        Self {
            pos: initial,
            vel: 0.0,
            target: initial,
            stiffness,
            damping,
        }
    }

    pub fn step(&mut self, dt_sec: f32) -> f32 {
        let dt = dt_sec.clamp(0.001, 0.04);
        let sub_dt = dt * 0.5;
        for _ in 0..2 {
            let acc = -self.stiffness * (self.pos - self.target) - self.damping * self.vel;
            self.vel += acc * sub_dt;
            self.pos += self.vel * sub_dt;
        }
        self.pos
    }

    pub fn is_settled(&self) -> bool {
        (self.pos - self.target).abs() < 0.0008 && self.vel.abs() < 0.004
    }
}

pub struct AirPopupPhysics {
    /// Bottom sheet entrance/dismiss progress: 0.0 = off-screen, 1.0 = settled
    pub sheet: Spring1D,
    /// Case lid opening angle in degrees: 0.0 = closed, 96.0 = wide open
    pub lid_deg: Spring1D,
    /// Earbud elevation lift out of case: 0.0..1.0
    pub bud_lift: Spring1D,
    /// Apple battery circular arc sweep: 0.0..1.0
    pub ring_sweep: Spring1D,
    /// Sliding liquid ANC thumb: 0.0 = ANC, 1.0 = Transparency, 2.0 = Off
    pub anc_thumb: Spring1D,
    /// Interactive 3D camera pitch spring (returns gently to 0.22 rad)
    pub pitch: Spring1D,
    /// 3D showcase yaw rotation (radians) + interactive spin inertia velocity
    pub yaw_rad: f32,
    pub yaw_vel: f32,
    pub user_dragging_3d: bool,
    /// Specular prismatic shimmer phase
    pub shimmer_phase: f32,
    pub elapsed_sec: f32,
    pub lid_haptic_sent: bool,
}

impl AirPopupPhysics {
    pub const fn new() -> Self {
        Self {
            sheet: Spring1D::new(0.0, 360.0, 27.0),
            lid_deg: Spring1D::new(0.0, 195.0, 16.5),
            bud_lift: Spring1D::new(0.0, 155.0, 16.0),
            ring_sweep: Spring1D::new(0.0, 140.0, 19.0),
            anc_thumb: Spring1D::new(0.0, 440.0, 31.0),
            pitch: Spring1D::new(0.22, 160.0, 18.0),
            yaw_rad: -0.55,
            yaw_vel: 0.0,
            user_dragging_3d: false,
            shimmer_phase: 0.0,
            elapsed_sec: 0.0,
            lid_haptic_sent: false,
        }
    }

    pub fn trigger_open(&mut self, anc_tab_index: f32) {
        self.sheet.pos = 0.0;
        self.sheet.vel = 1.85;
        self.sheet.target = 1.0;

        self.lid_deg.pos = 0.0;
        self.lid_deg.vel = 0.0;
        self.lid_deg.target = 96.0;

        self.bud_lift.pos = 0.0;
        self.bud_lift.vel = 0.0;
        self.bud_lift.target = 1.0;

        self.ring_sweep.pos = 0.0;
        self.ring_sweep.vel = 0.0;
        self.ring_sweep.target = 1.0;

        let clamped_anc = anc_tab_index.clamp(0.0, 2.0);
        self.anc_thumb.pos = clamped_anc;
        self.anc_thumb.vel = 0.0;
        self.anc_thumb.target = clamped_anc;

        self.pitch.pos = 0.36;
        self.pitch.vel = 0.0;
        self.pitch.target = 0.22;

        self.yaw_rad = -0.65;
        self.yaw_vel = 2.4; // crisp dramatic AirPods intro spin that settles into slow turntable!
        self.user_dragging_3d = false;
        self.shimmer_phase = 0.0;
        self.elapsed_sec = 0.0;
        self.lid_haptic_sent = false;
    }

    pub fn trigger_dismiss(&mut self) {
        self.sheet.target = 0.0;
        self.lid_deg.target = 0.0;
        self.bud_lift.target = 0.0;
        self.ring_sweep.target = 0.0;
    }

    pub fn set_anc_tab(&mut self, index: f32) {
        self.anc_thumb.target = index.clamp(0.0, 2.0);
    }

    /// Interactive finger drag on the 3D stage: spins earbuds & tilts pitch live.
    pub fn apply_spin_drag(&mut self, delta_yaw: f32, delta_pitch: f32, dragging: bool) {
        self.user_dragging_3d = dragging;
        self.yaw_rad = (self.yaw_rad + delta_yaw).rem_euclid(std::f32::consts::TAU);
        if dragging {
            self.yaw_vel = (delta_yaw * 48.0).clamp(-10.0, 10.0);
            self.pitch.target = (self.pitch.target + delta_pitch).clamp(-0.22, 0.58);
        } else {
            // Gently return pitch toward studio hero angle after release
            self.pitch.target = 0.22;
        }
    }

    /// Advances all springs + 3D turntable by `dt_sec`.
    /// Returns 10 floats:
    /// [0] sheet_p        (0..1+overshoot)
    /// [1] sheet_scale    (0.93..1.01)
    /// [2] lid_deg        (0..102)
    /// [3] bud_lift       (0..1.05)
    /// [4] yaw_rad        (0..TAU)
    /// [5] pitch_rad      (-0.22..0.58)
    /// [6] shimmer_phase  (0..TAU)
    /// [7] ring_sweep     (0..1)
    /// [8] anc_thumb_pos  (0..2)
    /// [9] flags          (bit0: dismissed, bit1: fire_lid_haptic)
    pub fn step_frame(&mut self, dt_sec: f32) -> [f32; 10] {
        let dt = dt_sec.clamp(0.002, 0.04);
        self.elapsed_sec += dt;

        let sheet_p = self.sheet.step(dt);

        // Stagger lid open 85ms after sheet starts rising
        let lid_p = if self.elapsed_sec > 0.085 || self.sheet.target < 0.5 {
            self.lid_deg.step(dt)
        } else {
            self.lid_deg.pos
        };

        // Earbuds lift once lid opens past 38 deg
        let lift_p = if lid_p > 38.0 || self.sheet.target < 0.5 {
            self.bud_lift.step(dt)
        } else {
            self.bud_lift.pos
        };

        // Battery circular rings sweep smoothly 160ms after open
        let ring_p = if self.elapsed_sec > 0.16 || self.sheet.target < 0.5 {
            self.ring_sweep.step(dt)
        } else {
            self.ring_sweep.pos
        };

        let anc_p = self.anc_thumb.step(dt);
        let pitch_p = self.pitch.step(dt);

        // Interactive inertia decay -> converges smoothly into Apple's iconic slow showcase orbit (0.48 rad/s)
        if !self.user_dragging_3d {
            let cruise_vel = 0.48f32;
            self.yaw_vel += (cruise_vel - self.yaw_vel) * (1.0 - (-dt * 3.2).exp());
            self.yaw_rad = (self.yaw_rad + self.yaw_vel * dt).rem_euclid(std::f32::consts::TAU);
        }

        self.shimmer_phase = (self.shimmer_phase + dt * 1.35) % std::f32::consts::TAU;

        let scale = 0.93 + 0.07 * sheet_p.clamp(0.0, 1.04);

        let mut flags = 0i32;
        if self.sheet.target <= 0.01 && self.sheet.pos <= 0.02 && self.sheet.is_settled() {
            flags |= 1;
        }
        if !self.lid_haptic_sent && self.sheet.target > 0.5 && lid_p >= 78.0 {
            self.lid_haptic_sent = true;
            flags |= 2;
        }

        [
            sheet_p,
            scale,
            lid_p,
            lift_p,
            self.yaw_rad,
            pitch_p,
            self.shimmer_phase,
            ring_p.clamp(0.0, 1.0),
            anc_p,
            flags as f32,
        ]
    }
}
