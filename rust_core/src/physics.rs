/// 120Hz Apple iOS 26 Spring-Damper & 3D AirPods Popup Turntable Physics Engine in Rust.
/// Driven directly by Android Choreographer frame callbacks via JNI.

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

    /// Semi-implicit Euler integration with sub-stepping for unconditional stability at 60-144Hz.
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
    /// Bottom sheet entrance/dismiss progress: 0.0 = off-screen bottom, 1.0 = fully settled
    pub sheet: Spring1D,
    /// Case lid opening angle in degrees: 0.0 = closed, 96.0 = wide open
    pub lid_deg: Spring1D,
    /// Earbud elevation lift out of case when lid opens: 0.0..1.0
    pub bud_lift: Spring1D,
    /// Continuous 3D showcase yaw rotation in radians
    pub yaw_rad: f32,
    /// Specular glass glint phase
    pub shimmer_phase: f32,
    /// Elapsed popup active seconds
    pub elapsed_sec: f32,
}

impl AirPopupPhysics {
    pub const fn new() -> Self {
        Self {
            // Exact Apple iOS bottom-sheet spring feel: snappy response, slight silky overshoot
            sheet: Spring1D::new(0.0, 340.0, 27.5),
            lid_deg: Spring1D::new(0.0, 180.0, 17.0),
            bud_lift: Spring1D::new(0.0, 145.0, 16.5),
            yaw_rad: -0.45,
            shimmer_phase: 0.0,
            elapsed_sec: 0.0,
        }
    }

    pub fn trigger_open(&mut self) {
        self.sheet.pos = 0.0;
        self.sheet.vel = 1.6;
        self.sheet.target = 1.0;

        self.lid_deg.pos = 0.0;
        self.lid_deg.vel = 0.0;
        self.lid_deg.target = 96.0;

        self.bud_lift.pos = 0.0;
        self.bud_lift.vel = 0.0;
        self.bud_lift.target = 1.0;

        self.yaw_rad = -0.35;
        self.shimmer_phase = 0.0;
        self.elapsed_sec = 0.0;
    }

    pub fn trigger_dismiss(&mut self) {
        self.sheet.target = 0.0;
        self.lid_deg.target = 0.0;
        self.bud_lift.target = 0.0;
    }

    /// Advances all springs + 3D turntable by `dt_sec`.
    /// Returns [sheet_y_norm, sheet_scale, lid_deg, bud_lift, yaw_rad, shimmer_phase, settled_flag].
    pub fn step_frame(&mut self, dt_sec: f32) -> [f32; 7] {
        let dt = dt_sec.clamp(0.002, 0.04);
        self.elapsed_sec += dt;

        let sheet_p = self.sheet.step(dt);

        // Stagger lid opening by 90ms after sheet starts rising (authentic AirPods choreography)
        let lid_p = if self.elapsed_sec > 0.09 || self.sheet.target < 0.5 {
            self.lid_deg.step(dt)
        } else {
            self.lid_deg.pos
        };

        // Earbuds gently float slightly upward once lid crosses 45 deg
        let lift_p = if lid_p > 42.0 || self.sheet.target < 0.5 {
            self.bud_lift.step(dt)
        } else {
            self.bud_lift.pos
        };

        // Silky constant 3D turntable speed (~26 deg/sec like Apple AirPods pairing card)
        self.yaw_rad = (self.yaw_rad + dt * 0.52) % std::f32::consts::TAU;
        self.shimmer_phase = (self.shimmer_phase + dt * 1.15) % std::f32::consts::TAU;

        // Subtle iOS elastic scale (0.94 -> 1.00)
        let scale = 0.94 + 0.06 * sheet_p.clamp(0.0, 1.03);
        let dismissed = if self.sheet.target <= 0.01 && self.sheet.pos <= 0.02 && self.sheet.is_settled() {
            1.0
        } else {
            0.0
        };

        [sheet_p, scale, lid_p, lift_p, self.yaw_rad, self.shimmer_phase, dismissed]
    }
}
