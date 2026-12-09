use std::f64::consts::PI;
use std::sync::{
    atomic::{AtomicU64, Ordering},
    Arc,
};

pub const EQ_BAND_COUNT: usize = 10;
pub const EQ_FREQUENCIES_HZ: [f64; EQ_BAND_COUNT] = [
    31.25, 62.5, 125.0, 250.0, 500.0, 1_000.0, 2_000.0, 4_000.0, 8_000.0, 16_000.0,
];

#[derive(Clone, Copy, Debug)]
struct BiquadCoeffs {
    b0: f64,
    b1: f64,
    b2: f64,
    a1: f64,
    a2: f64,
}

impl Default for BiquadCoeffs {
    fn default() -> Self {
        Self {
            b0: 1.0,
            b1: 0.0,
            b2: 0.0,
            a1: 0.0,
            a2: 0.0,
        }
    }
}

#[derive(Default, Clone, Copy, Debug)]
struct BiquadState {
    z1_l: f64,
    z2_l: f64,
    z1_r: f64,
    z2_r: f64,
}

impl BiquadState {
    #[inline]
    fn process_stereo(&mut self, left: f64, right: f64, c: &BiquadCoeffs) -> (f64, f64) {
        // Direct Form II Transposed en precisión f64
        let out_l = c.b0 * left + self.z1_l;
        self.z1_l = c.b1 * left - c.a1 * out_l + self.z2_l;
        self.z2_l = c.b2 * left - c.a2 * out_l;

        let out_r = c.b0 * right + self.z1_r;
        self.z1_r = c.b1 * right - c.a1 * out_r + self.z2_r;
        self.z2_r = c.b2 * right - c.a2 * out_r;

        (out_l, out_r)
    }
}

fn compute_peaking_coeffs(sample_rate: f64, freq_hz: f64, q: f64, gain_db: f64) -> BiquadCoeffs {
    let sr = sample_rate.max(8_000.0);
    let nyquist = sr * 0.5;
    let freq = freq_hz.clamp(10.0, nyquist * 0.95);
    let gain_clamped = gain_db.clamp(-18.0, 18.0);

    if gain_clamped.abs() < 0.001 {
        return BiquadCoeffs::default();
    }

    let a_amp = 10.0_f64.powf(gain_clamped / 40.0);
    let omega = 2.0 * PI * freq / sr;
    let sin_w = omega.sin();
    let cos_w = omega.cos();
    let alpha = sin_w / (2.0 * q.max(0.1));

    let b0 = 1.0 + alpha * a_amp;
    let b1 = -2.0 * cos_w;
    let b2 = 1.0 - alpha * a_amp;
    let a0 = 1.0 + alpha / a_amp;
    let a1 = -2.0 * cos_w;
    let a2 = 1.0 - alpha / a_amp;

    BiquadCoeffs {
        b0: b0 / a0,
        b1: b1 / a0,
        b2: b2 / a0,
        a1: a1 / a0,
        a2: a2 / a0,
    }
}

/// Parámetros compartidos de 10 bandas (ganancia en dB almacenada como bits de f64).
pub struct SharedEqParams {
    gains_db_bits: [AtomicU64; EQ_BAND_COUNT],
    sample_rate_bits: AtomicU64,
}

impl SharedEqParams {
    pub fn new(initial_sample_rate: u32) -> Arc<Self> {
        Arc::new(Self {
            gains_db_bits: std::array::from_fn(|_| AtomicU64::new(0.0_f64.to_bits())),
            sample_rate_bits: AtomicU64::new((initial_sample_rate.max(1) as f64).to_bits()),
        })
    }

    pub fn set_sample_rate(&self, sample_rate: u32) {
        self.sample_rate_bits
            .store((sample_rate.max(1) as f64).to_bits(), Ordering::Relaxed);
    }

    pub fn set_band_gain_db(&self, band: usize, gain_db: f64) {
        if band >= EQ_BAND_COUNT {
            return;
        }
        let clamped = gain_db.clamp(-12.0, 12.0);
        self.gains_db_bits[band].store(clamped.to_bits(), Ordering::Relaxed);
    }

    pub fn reset_all(&self) {
        for slot in &self.gains_db_bits {
            slot.store(0.0_f64.to_bits(), Ordering::Relaxed);
        }
    }

    pub fn get_band_gain_db(&self, band: usize) -> f64 {
        if band >= EQ_BAND_COUNT {
            return 0.0;
        }
        f64::from_bits(self.gains_db_bits[band].load(Ordering::Relaxed))
    }
}

/// Procesador biquad estéreo en f64 usado dentro del hilo de salida de audio.
pub struct BiquadEq10Processor {
    params: Arc<SharedEqParams>,
    states: [BiquadState; EQ_BAND_COUNT],
    cached_gains_db: [f64; EQ_BAND_COUNT],
    cached_sr: f64,
    coeffs: [BiquadCoeffs; EQ_BAND_COUNT],
}

impl BiquadEq10Processor {
    pub fn new(params: Arc<SharedEqParams>, sample_rate: u32) -> Self {
        let mut proc = Self {
            params,
            states: [BiquadState::default(); EQ_BAND_COUNT],
            cached_gains_db: [f64::NAN; EQ_BAND_COUNT],
            cached_sr: sample_rate.max(1) as f64,
            coeffs: [BiquadCoeffs::default(); EQ_BAND_COUNT],
        };
        proc.refresh_coeffs_if_needed();
        proc
    }

    pub fn reset_states(&mut self) {
        self.states.fill(BiquadState::default());
    }

    fn refresh_coeffs_if_needed(&mut self) {
        let sr = f64::from_bits(self.params.sample_rate_bits.load(Ordering::Relaxed)).max(8_000.0);
        let sr_changed = (sr - self.cached_sr).abs() > 0.5;
        if sr_changed {
            self.cached_sr = sr;
        }

        for i in 0..EQ_BAND_COUNT {
            let g = self.params.get_band_gain_db(i);
            if sr_changed || (g - self.cached_gains_db[i]).abs() > 1e-6 || self.cached_gains_db[i].is_nan() {
                self.cached_gains_db[i] = g;
                self.coeffs[i] = compute_peaking_coeffs(sr, EQ_FREQUENCIES_HZ[i], 1.0, g);
            }
        }
    }

    #[inline]
    pub fn process_frame(&mut self, mut left: f64, mut right: f64) -> (f64, f64) {
        self.refresh_coeffs_if_needed();
        for i in 0..EQ_BAND_COUNT {
            let (nl, nr) = self.states[i].process_stereo(left, right, &self.coeffs[i]);
            left = nl;
            right = nr;
        }
        (left, right)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ten_band_eq_applies_and_resets_each_band() {
        let params = SharedEqParams::new(48_000);
        let mut processor = BiquadEq10Processor::new(Arc::clone(&params), 48_000);
        let input = (0.25, -0.25);
        assert_eq!(processor.process_frame(input.0, input.1), input);

        for band in 0..EQ_BAND_COUNT {
            params.set_band_gain_db(band, 6.0);
            assert_ne!(processor.process_frame(input.0, input.1), input);
            params.reset_all();
            processor = BiquadEq10Processor::new(Arc::clone(&params), 48_000);
            assert_eq!(processor.process_frame(input.0, input.1), input);
        }
    }
}
