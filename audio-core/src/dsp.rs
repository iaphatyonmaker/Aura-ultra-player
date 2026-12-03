use std::f64::consts::PI;

#[derive(Clone, Copy)]
pub struct Biquad64 {
    b0: f64,
    b1: f64,
    b2: f64,
    a1: f64,
    a2: f64,
    z1: f64,
    z2: f64,
}

impl Biquad64 {
    pub fn bypass() -> Self {
        Self { b0: 1.0, b1: 0.0, b2: 0.0, a1: 0.0, a2: 0.0, z1: 0.0, z2: 0.0 }
    }

    pub fn peaking(sample_rate: f64, freq: f64, q: f64, gain_db: f64) -> Self {
        let a = 10.0_f64.powf(gain_db / 40.0);
        let omega = 2.0 * PI * freq / sample_rate;
        let sn = omega.sin();
        let cs = omega.cos();
        let alpha = sn / (2.0 * q.max(0.1));

        let b0 = 1.0 + alpha * a;
        let b1 = -2.0 * cs;
        let b2 = 1.0 - alpha * a;
        let a0 = 1.0 + alpha / a;
        let a1 = -2.0 * cs;
        let a2 = 1.0 - alpha / a;

        Self {
            b0: b0 / a0,
            b1: b1 / a0,
            b2: b2 / a0,
            a1: a1 / a0,
            a2: a2 / a0,
            z1: 0.0,
            z2: 0.0,
        }
    }

    #[inline(always)]
    pub fn process(&mut self, input: f64) -> f64 {
        let out = input * self.b0 + self.z1;
        self.z1 = input * self.b1 - self.a1 * out + self.z2;
        self.z2 = input * self.b2 - self.a2 * out;
        out
    }
}

pub struct DspChain64 {
    pub preamp_linear: f64,
    pub bands_l: [Biquad64; 10],
    pub bands_r: [Biquad64; 10],
    rng_state: u64,
    spectrum_accum: [f64; 64],
    spectrum_count: usize,
}

impl DspChain64 {
    pub fn new(sample_rate: f64) -> Self {
        let freqs = [31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0];
        let mut bands_l = [Biquad64::bypass(); 10];
        let mut bands_r = [Biquad64::bypass(); 10];

        for (i, &f) in freqs.iter().enumerate() {
            bands_l[i] = Biquad64::peaking(sample_rate, f, 1.41, 0.0);
            bands_r[i] = Biquad64::peaking(sample_rate, f, 1.41, 0.0);
        }

        Self {
            preamp_linear: 1.0,
            bands_l,
            bands_r,
            rng_state: 0x9E37_79B9_7F4A_7C15,
            spectrum_accum: [0.0; 64],
            spectrum_count: 0,
        }
    }

    #[inline(always)]
    fn next_tpdf_dither(&mut self, lsb: f64) -> f64 {
        self.rng_state = self.rng_state.wrapping_mul(6364136223846793005).wrapping_add(1);
        let r1 = (self.rng_state >> 33) as f64 / (u32::MAX as f64);
        self.rng_state = self.rng_state.wrapping_mul(6364136223846793005).wrapping_add(1);
        let r2 = (self.rng_state >> 33) as f64 / (u32::MAX as f64);
        (r1 - r2) * lsb
    }

    #[inline(always)]
    pub fn process_stereo(&mut self, mut left: f64, mut right: f64) -> (f32, f32) {
        left *= self.preamp_linear;
        right *= self.preamp_linear;

        for i in 0..10 {
            left = self.bands_l[i].process(left);
            right = self.bands_r[i].process(right);
        }

        let idx = self.spectrum_count & 63;
        self.spectrum_accum[idx] = self.spectrum_accum[idx].max((left.abs() + right.abs()) * 0.5);
        self.spectrum_count = self.spectrum_count.wrapping_add(1);

        let lsb_24bit = 1.0 / 8_388_608.0;
        let out_l = (left.tanh() + self.next_tpdf_dither(lsb_24bit)) as f32;
        let out_r = (right.tanh() + self.next_tpdf_dither(lsb_24bit)) as f32;

        (out_l, out_r)
    }

    pub fn drain_spectrum(&mut self, dst: &mut [f32; 64]) {
        for i in 0..64 {
            dst[i] = self.spectrum_accum[i].clamp(0.0, 1.0) as f32;
            self.spectrum_accum[i] *= 0.85;
        }
    }
}
