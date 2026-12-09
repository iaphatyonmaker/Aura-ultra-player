use std::sync::{
    atomic::{AtomicBool, AtomicI64, AtomicU32, AtomicU64, Ordering},
    mpsc, Arc, Mutex,
};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use oboe::{
    AudioOutputCallback, AudioOutputStreamSafe, AudioStream, AudioStreamAsync, AudioStreamBase,
    AudioStreamBuilder, DataCallbackResult, DefaultStreamValues, Output, PerformanceMode,
    SharingMode, Stereo,
};
use ringbuf::traits::{Consumer, Producer, Split};
use ringbuf::{HeapCons, HeapProd, HeapRb};
use symphonia::core::audio::Channels;

use crate::decoder::SymphoniaRingPlayer;
use crate::eq::{BiquadEq5Processor, SharedEqParams};

const RESAMPLER_FILTER_TAPS: usize = 32;
const FFT_SIZE: usize = 1024;
const FFT_HOP_SIZE: usize = FFT_SIZE / 2;
pub const SPECTRUM_BAND_COUNT: usize = 24;

/// Estado compartido entre el hilo de control (JNI) y el callback en tiempo real de Oboe.
pub struct PlaybackState {
    pub player: Mutex<Option<SymphoniaRingPlayer>>,
    pub next_player: Mutex<Option<PreloadedPlayer>>,
    pub is_playing: AtomicBool,
    pub eq_params: Arc<SharedEqParams>,
    /// Ganancia maestra en formato de bits de f64 para operaciones atómicas sin bloqueos.
    master_gain_bits: AtomicU64,
    /// Balance estéreo de -1 (izquierda) a +1 (derecha), también atómico.
    stereo_balance_bits: AtomicU64,
    /// Contador de frames reproducidos para calcular la posición actual en segundos.
    frames_played: AtomicU64,
    resampler_epoch: AtomicU64,
    track_finished: AtomicBool,
    pub preload_epoch: AtomicU64,
    pub track_generation: AtomicU64,
    pub current_queue_index: AtomicI64,
    spectrum_levels: Arc<[AtomicU32; SPECTRUM_BAND_COUNT]>,
    spectrum_epoch: Arc<AtomicU64>,
    spectrum_sample_rate: Arc<AtomicU32>,
    retired_player_tx: mpsc::Sender<SymphoniaRingPlayer>,
}

pub struct PreloadedPlayer {
    pub player: SymphoniaRingPlayer,
    pub queue_index: i64,
}

impl PlaybackState {
    pub fn new() -> Arc<Self> {
        let (retired_player_tx, retired_player_rx) = mpsc::channel();
        std::thread::Builder::new()
            .name("aura-player-reaper".to_string())
            .spawn(move || {
                while let Ok(player) = retired_player_rx.recv() {
                    drop(player);
                }
            })
            .expect("No se pudo iniciar el hilo de limpieza de pistas");
        Arc::new(Self {
            player: Mutex::new(None),
            next_player: Mutex::new(None),
            is_playing: AtomicBool::new(false),
            eq_params: SharedEqParams::new(48_000),
            master_gain_bits: AtomicU64::new(1.0_f64.to_bits()),
            stereo_balance_bits: AtomicU64::new(0.0_f64.to_bits()),
            frames_played: AtomicU64::new(0),
            resampler_epoch: AtomicU64::new(0),
            track_finished: AtomicBool::new(false),
            preload_epoch: AtomicU64::new(0),
            track_generation: AtomicU64::new(0),
            current_queue_index: AtomicI64::new(-1),
            spectrum_levels: Arc::new(std::array::from_fn(|_| {
                AtomicU32::new(0.0f32.to_bits())
            })),
            spectrum_epoch: Arc::new(AtomicU64::new(0)),
            spectrum_sample_rate: Arc::new(AtomicU32::new(48_000)),
            retired_player_tx,
        })
    }

    pub fn set_gain(&self, gain: f64) {
        self.master_gain_bits
            .store(gain.clamp(0.0, 2.0).to_bits(), Ordering::Relaxed);
    }

    pub fn get_gain(&self) -> f64 {
        f64::from_bits(self.master_gain_bits.load(Ordering::Relaxed))
    }

    pub fn set_stereo_balance(&self, balance: f64) {
        self.stereo_balance_bits
            .store(balance.clamp(-1.0, 1.0).to_bits(), Ordering::Relaxed);
    }

    pub fn get_stereo_balance(&self) -> f64 {
        f64::from_bits(self.stereo_balance_bits.load(Ordering::Relaxed))
    }

    pub fn reset_position(&self) {
        self.frames_played.store(0, Ordering::Relaxed);
        self.resampler_epoch.fetch_add(1, Ordering::Relaxed);
        self.spectrum_epoch.fetch_add(1, Ordering::Release);
        self.track_finished.store(false, Ordering::Relaxed);
    }

    pub fn set_position_seconds(&self, seconds: f64, sample_rate: u32) {
        let frames = (seconds.max(0.0) * sample_rate as f64).round() as u64;
        self.frames_played.store(frames, Ordering::Relaxed);
        self.resampler_epoch.fetch_add(1, Ordering::Relaxed);
        self.spectrum_epoch.fetch_add(1, Ordering::Release);
        self.track_finished.store(false, Ordering::Relaxed);
    }

    pub fn position_seconds(&self, sample_rate: u32) -> f64 {
        if sample_rate == 0 {
            return 0.0;
        }
        let frames = self.frames_played.load(Ordering::Relaxed);
        frames as f64 / sample_rate as f64
    }

    pub fn is_track_finished(&self) -> bool {
        self.track_finished.load(Ordering::Acquire)
    }

    pub fn spectrum_levels(&self) -> [f32; SPECTRUM_BAND_COUNT] {
        std::array::from_fn(|index| {
            f32::from_bits(self.spectrum_levels[index].load(Ordering::Acquire))
        })
    }

    fn retire_player(&self, player: SymphoniaRingPlayer) {
        if let Err(error) = self.retired_player_tx.send(player) {
            drop(error.0);
        }
    }

    fn reset_for_next_track(&self) {
        self.frames_played.store(0, Ordering::Relaxed);
        self.resampler_epoch.fetch_add(1, Ordering::Release);
        self.spectrum_epoch.fetch_add(1, Ordering::Release);
        self.track_finished.store(false, Ordering::Release);
        self.track_generation.fetch_add(1, Ordering::AcqRel);
    }
}

struct AuraOboeCallback {
    state: Arc<PlaybackState>,
    eq: BiquadEq5Processor,
    scratch_f64: Vec<f64>,
    resampler_epoch: u64,
    resampler_has_previous: bool,
    resampler_ready: bool,
    resampler_previous: (f64, f64),
    resampler_next: (f64, f64),
    resampler_phase: f64,
    pending_samples: Vec<f64>,
    anti_alias_filter: AntiAliasFilter,
    spectrum_producer: HeapProd<f32>,
}

struct SpectrumWorker {
    stop: Arc<AtomicBool>,
    thread: Option<JoinHandle<()>>,
}

impl SpectrumWorker {
    fn start(
        consumer: HeapCons<f32>,
        levels: Arc<[AtomicU32; SPECTRUM_BAND_COUNT]>,
        epoch: Arc<AtomicU64>,
        sample_rate: Arc<AtomicU32>,
    ) -> Self {
        let stop = Arc::new(AtomicBool::new(false));
        let thread_stop = Arc::clone(&stop);
        let worker_thread = thread::Builder::new()
            .name("aura-spectrum".to_string())
            .spawn(move || {
                let mut consumer = consumer;
                let mut analyzer = SpectrumAnalyzer::new(sample_rate.load(Ordering::Acquire));
                let mut current_epoch = epoch.load(Ordering::Acquire);
                while !thread_stop.load(Ordering::Acquire) {
                    let requested_epoch = epoch.load(Ordering::Acquire);
                    if requested_epoch != current_epoch {
                        analyzer.reset(&levels);
                        current_epoch = requested_epoch;
                    }
                    analyzer.update_sample_rate(sample_rate.load(Ordering::Acquire), &levels);

                    let mut received_samples = 0;
                    while received_samples < FFT_SIZE * 2 {
                        let Some(sample) = consumer.try_pop() else {
                            break;
                        };
                        analyzer.push(sample, &levels);
                        received_samples += 1;
                    }
                    if received_samples == 0 {
                        thread::sleep(Duration::from_millis(2));
                    }
                }
            })
            .expect("No se pudo iniciar el analizador de espectro");
        Self {
            stop,
            thread: Some(worker_thread),
        }
    }

    fn stop(&mut self) {
        self.stop.store(true, Ordering::Release);
        if let Some(worker_thread) = self.thread.take() {
            let _ = worker_thread.join();
        }
    }
}

impl Drop for SpectrumWorker {
    fn drop(&mut self) {
        self.stop();
    }
}

struct SpectrumAnalyzer {
    sample_rate: f32,
    ring: [f32; FFT_SIZE],
    write_index: usize,
    samples_written: usize,
    samples_since_fft: usize,
    window: [f32; FFT_SIZE],
    twiddle_real: [f32; FFT_SIZE / 2],
    twiddle_imag: [f32; FFT_SIZE / 2],
    real: [f32; FFT_SIZE],
    imag: [f32; FFT_SIZE],
    band_bins: [(usize, usize); SPECTRUM_BAND_COUNT],
}

impl SpectrumAnalyzer {
    fn new(sample_rate: u32) -> Self {
        let sample_rate = sample_rate.max(1) as f32;
        let mut window = [0.0; FFT_SIZE];
        for (index, value) in window.iter_mut().enumerate() {
            *value = 0.5
                - 0.5
                    * (2.0 * std::f32::consts::PI * index as f32 / (FFT_SIZE - 1) as f32).cos();
        }

        let mut twiddle_real = [0.0; FFT_SIZE / 2];
        let mut twiddle_imag = [0.0; FFT_SIZE / 2];
        for index in 0..FFT_SIZE / 2 {
            let phase = -2.0 * std::f32::consts::PI * index as f32 / FFT_SIZE as f32;
            twiddle_real[index] = phase.cos();
            twiddle_imag[index] = phase.sin();
        }

        let band_bins = Self::calculate_band_bins(sample_rate);

        Self {
            sample_rate,
            ring: [0.0; FFT_SIZE],
            write_index: 0,
            samples_written: 0,
            samples_since_fft: 0,
            window,
            twiddle_real,
            twiddle_imag,
            real: [0.0; FFT_SIZE],
            imag: [0.0; FFT_SIZE],
            band_bins,
        }
    }

    fn calculate_band_bins(sample_rate: f32) -> [(usize, usize); SPECTRUM_BAND_COUNT] {
        let nyquist = sample_rate * 0.5;
        let min_frequency = 30.0f32.min(nyquist * 0.5);
        let max_frequency = 18_000.0f32.min(nyquist).max(min_frequency * 1.1);
        let mut band_bins = [(1, 2); SPECTRUM_BAND_COUNT];
        for (band, bins) in band_bins.iter_mut().enumerate() {
            let lower = min_frequency
                * (max_frequency / min_frequency).powf(band as f32 / SPECTRUM_BAND_COUNT as f32);
            let upper = min_frequency
                * (max_frequency / min_frequency)
                    .powf((band + 1) as f32 / SPECTRUM_BAND_COUNT as f32);
            let first = (lower * FFT_SIZE as f32 / sample_rate).floor() as usize;
            let last = (upper * FFT_SIZE as f32 / sample_rate).ceil() as usize;
            bins.0 = first.clamp(1, FFT_SIZE / 2 - 1);
            bins.1 = last.clamp(bins.0 + 1, FFT_SIZE / 2);
        }
        band_bins
    }

    fn update_sample_rate(
        &mut self,
        sample_rate: u32,
        output: &[AtomicU32; SPECTRUM_BAND_COUNT],
    ) {
        let sample_rate = sample_rate.max(1) as f32;
        if self.sample_rate == sample_rate {
            return;
        }
        self.sample_rate = sample_rate;
        self.band_bins = Self::calculate_band_bins(sample_rate);
        self.reset(output);
    }

    fn reset(&mut self, output: &[AtomicU32; SPECTRUM_BAND_COUNT]) {
        self.ring.fill(0.0);
        self.write_index = 0;
        self.samples_written = 0;
        self.samples_since_fft = 0;
        for level in output {
            level.store(0.0f32.to_bits(), Ordering::Release);
        }
    }

    fn push(
        &mut self,
        sample: f32,
        output: &[AtomicU32; SPECTRUM_BAND_COUNT],
    ) {
        self.ring[self.write_index] = sample;
        self.write_index = (self.write_index + 1) % FFT_SIZE;
        self.samples_written = (self.samples_written + 1).min(FFT_SIZE);
        self.samples_since_fft += 1;
        if self.samples_written == FFT_SIZE && self.samples_since_fft >= FFT_HOP_SIZE {
            self.samples_since_fft = 0;
            self.calculate_levels(output);
        }
    }

    fn calculate_levels(&mut self, output: &[AtomicU32; SPECTRUM_BAND_COUNT]) {
        for index in 0..FFT_SIZE {
            let ring_index = (self.write_index + index) % FFT_SIZE;
            self.real[index] = self.ring[ring_index] * self.window[index];
            self.imag[index] = 0.0;
        }

        let mut reversed = 0;
        for index in 1..FFT_SIZE {
            let mut bit = FFT_SIZE >> 1;
            while reversed & bit != 0 {
                reversed ^= bit;
                bit >>= 1;
            }
            reversed ^= bit;
            if index < reversed {
                self.real.swap(index, reversed);
                self.imag.swap(index, reversed);
            }
        }

        let mut width = 2;
        while width <= FFT_SIZE {
            let half_width = width / 2;
            let twiddle_step = FFT_SIZE / width;
            for block in (0..FFT_SIZE).step_by(width) {
                for offset in 0..half_width {
                    let twiddle = offset * twiddle_step;
                    let even = block + offset;
                    let odd = even + half_width;
                    let odd_real = self.real[odd] * self.twiddle_real[twiddle]
                        - self.imag[odd] * self.twiddle_imag[twiddle];
                    let odd_imag = self.real[odd] * self.twiddle_imag[twiddle]
                        + self.imag[odd] * self.twiddle_real[twiddle];
                    let even_real = self.real[even];
                    let even_imag = self.imag[even];
                    self.real[even] = even_real + odd_real;
                    self.imag[even] = even_imag + odd_imag;
                    self.real[odd] = even_real - odd_real;
                    self.imag[odd] = even_imag - odd_imag;
                }
            }
            width <<= 1;
        }

        for (band, &(first_bin, end_bin)) in self.band_bins.iter().enumerate() {
            let mut peak = 0.0f32;
            for bin in first_bin..end_bin {
                let magnitude =
                    (self.real[bin] * self.real[bin] + self.imag[bin] * self.imag[bin]).sqrt()
                        * (4.0 / FFT_SIZE as f32);
                peak = peak.max(magnitude);
            }
            let decibels = 20.0 * peak.max(0.000_001).log10();
            let level = ((decibels + 60.0) / 60.0).clamp(0.0, 1.0);
            output[band].store(level.to_bits(), Ordering::Release);
        }
    }
}

struct AntiAliasFilter {
    coefficients: [f64; RESAMPLER_FILTER_TAPS],
    history_left: [f64; RESAMPLER_FILTER_TAPS],
    history_right: [f64; RESAMPLER_FILTER_TAPS],
    position: usize,
    enabled: bool,
}

impl AntiAliasFilter {
    fn new() -> Self {
        Self {
            coefficients: [0.0; RESAMPLER_FILTER_TAPS],
            history_left: [0.0; RESAMPLER_FILTER_TAPS],
            history_right: [0.0; RESAMPLER_FILTER_TAPS],
            position: 0,
            enabled: false,
        }
    }

    fn reset(&mut self, ratio: f64) {
        self.history_left.fill(0.0);
        self.history_right.fill(0.0);
        self.position = 0;
        self.enabled = ratio > 1.0;
        self.coefficients.fill(0.0);
        if !self.enabled {
            return;
        }

        let cutoff = (0.45 / ratio).clamp(0.001, 0.49);
        let midpoint = (RESAMPLER_FILTER_TAPS - 1) as f64 * 0.5;
        let mut coefficient_sum = 0.0;
        for index in 0..RESAMPLER_FILTER_TAPS {
            let offset = index as f64 - midpoint;
            let sinc = if offset == 0.0 {
                2.0 * cutoff
            } else {
                (2.0 * std::f64::consts::PI * cutoff * offset).sin()
                    / (std::f64::consts::PI * offset)
            };
            let phase = 2.0 * std::f64::consts::PI * index as f64
                / (RESAMPLER_FILTER_TAPS - 1) as f64;
            let window = 0.42 - 0.5 * phase.cos() + 0.08 * (2.0 * phase).cos();
            let coefficient = sinc * window;
            self.coefficients[index] = coefficient;
            coefficient_sum += coefficient;
        }

        if coefficient_sum.abs() > f64::EPSILON {
            for coefficient in &mut self.coefficients {
                *coefficient /= coefficient_sum;
            }
        }
    }

    fn process(&mut self, input: (f64, f64)) -> (f64, f64) {
        if !self.enabled {
            return input;
        }

        self.history_left[self.position] = input.0;
        self.history_right[self.position] = input.1;
        let mut left = 0.0;
        let mut right = 0.0;
        for tap in 0..RESAMPLER_FILTER_TAPS {
            let index = (self.position + RESAMPLER_FILTER_TAPS - tap) % RESAMPLER_FILTER_TAPS;
            left += self.coefficients[tap] * self.history_left[index];
            right += self.coefficients[tap] * self.history_right[index];
        }
        self.position = (self.position + 1) % RESAMPLER_FILTER_TAPS;
        (left, right)
    }
}

impl AudioOutputCallback for AuraOboeCallback {
    type FrameType = (f32, Stereo);

    fn on_audio_ready(
        &mut self,
        stream: &mut dyn AudioOutputStreamSafe,
        audio_data: &mut [(f32, f32)],
    ) -> DataCallbackResult {
        for frame in audio_data.iter_mut() {
            *frame = (0.0, 0.0);
        }

        if !self.state.is_playing.load(Ordering::Relaxed) {
            return DataCallbackResult::Continue;
        }

        let playback_state = Arc::clone(&self.state);
        let Ok(mut guard) = playback_state.player.try_lock() else {
            return DataCallbackResult::Continue;
        };
        if guard.is_none() {
            return DataCallbackResult::Continue;
        }

        let output_rate = stream.get_sample_rate().max(1) as f64;
        self.state
            .spectrum_sample_rate
            .store(output_rate as u32, Ordering::Release);
        let mut output_offset = 0;
        let mut track_frames_played = 0;
        while output_offset < audio_data.len() {
            let (rendered_frames, is_drained, has_decode_error) = {
                let Some(player) = guard.as_mut() else {
                    break;
                };
                let rendered = self.render_track(
                    output_rate,
                    &mut audio_data[output_offset..],
                    player,
                );
                (rendered, player.is_drained(), player.decoder_error().is_some())
            };
            output_offset += rendered_frames;
            track_frames_played += rendered_frames;

            if !is_drained || output_offset == audio_data.len() {
                break;
            }
            if has_decode_error {
                self.state.track_finished.store(true, Ordering::Release);
                break;
            }

            let Ok(mut next_guard) = self.state.next_player.try_lock() else {
                break;
            };
            let Some(next_player) = next_guard.as_ref() else {
                self.state.track_finished.store(true, Ordering::Release);
                break;
            };
            if !next_player.player.is_preloaded() {
                break;
            }

            let Some(next_player) = next_guard.take() else {
                break;
            };
            let Some(old_player) = guard.take() else {
                self.state.retire_player(next_player.player);
                break;
            };
            *guard = Some(next_player.player);
            self.state
                .current_queue_index
                .store(next_player.queue_index, Ordering::Release);
            drop(next_guard);
            self.state.retire_player(old_player);
            self.state.reset_for_next_track();
            track_frames_played = 0;
        }

        if track_frames_played > 0 {
            self.state
                .frames_played
                .fetch_add(track_frames_played as u64, Ordering::Relaxed);
        }
        for &(left, right) in audio_data.iter() {
            let _ = self.spectrum_producer.try_push((left + right) * 0.5);
        }
        DataCallbackResult::Continue
    }
}

impl AuraOboeCallback {
    fn render_track(
        &mut self,
        output_rate: f64,
        audio_data: &mut [(f32, f32)],
        player: &mut SymphoniaRingPlayer,
    ) -> usize {
        let channels = player.track_info.channels.max(1);
        let source_rate = player.track_info.sample_rate.max(1) as f64;
        let ratio = source_rate / output_rate;
        let epoch = self.state.resampler_epoch.load(Ordering::Relaxed);
        if epoch != self.resampler_epoch {
            self.resampler_epoch = epoch;
            self.resampler_has_previous = false;
            self.resampler_ready = false;
            self.resampler_phase = 0.0;
            self.pending_samples.clear();
            self.anti_alias_filter.reset(ratio);
        }
        let mut source_frames_needed: usize =
            if self.resampler_has_previous { 0 } else { 1 };
        let mut resampler_ready = self.resampler_ready;
        let mut phase = self.resampler_phase;
        for _ in 0..audio_data.len() {
            if !resampler_ready {
                source_frames_needed += 1;
                resampler_ready = true;
            }
            while phase >= 1.0 {
                source_frames_needed += 1;
                phase -= 1.0;
            }
            phase += ratio;
        }
        let needed_samples = source_frames_needed.saturating_mul(channels);
        if self.scratch_f64.len() < needed_samples {
            self.scratch_f64.resize(needed_samples, 0.0);
        }
        let carried_samples = self.pending_samples.len();
        let samples_to_read = needed_samples.saturating_sub(carried_samples);
        let read_samples = player.pop_samples(
            &mut self.scratch_f64[carried_samples..carried_samples + samples_to_read],
        );
        self.scratch_f64[..carried_samples].copy_from_slice(&self.pending_samples);
        let total_samples = carried_samples + read_samples;
        let available_frames = total_samples / channels;
        let remainder_start = available_frames * channels;
        self.pending_samples.clear();
        self.pending_samples
            .extend_from_slice(&self.scratch_f64[remainder_start..total_samples]);
        let mut source_index = 0;
        let gain = self.state.get_gain();
        let balance = self.state.get_stereo_balance();
        let mut frames_played = 0;

        for frame in audio_data.iter_mut() {
            if !self.resampler_has_previous {
                if source_index >= available_frames {
                    break;
                }
                let source_frame = stereo_frame(
                    &self.scratch_f64[source_index * channels..(source_index + 1) * channels],
                    channels,
                    &player.track_info.channel_order,
                );
                self.resampler_previous = self.anti_alias_filter.process(source_frame);
                source_index += 1;
                self.resampler_has_previous = true;
            }

            if !self.resampler_ready {
                if source_index >= available_frames {
                    break;
                }
                let source_frame = stereo_frame(
                    &self.scratch_f64[source_index * channels..(source_index + 1) * channels],
                    channels,
                    &player.track_info.channel_order,
                );
                self.resampler_next = self.anti_alias_filter.process(source_frame);
                source_index += 1;
                self.resampler_ready = true;
            }

            while self.resampler_phase >= 1.0 {
                if source_index >= available_frames {
                    break;
                }
                self.resampler_previous = self.resampler_next;
                let source_frame = stereo_frame(
                    &self.scratch_f64[source_index * channels..(source_index + 1) * channels],
                    channels,
                    &player.track_info.channel_order,
                );
                self.resampler_next = self.anti_alias_filter.process(source_frame);
                source_index += 1;
                self.resampler_phase -= 1.0;
            }
            if self.resampler_phase >= 1.0 {
                break;
            }

            let (prev_l, prev_r) = self.resampler_previous;
            let (next_l, next_r) = self.resampler_next;
            let raw_l = prev_l + (next_l - prev_l) * self.resampler_phase;
            let raw_r = prev_r + (next_r - prev_r) * self.resampler_phase;
            let (eq_l, eq_r) = self.eq.process_frame(raw_l, raw_r);
            let (balanced_l, balanced_r) = apply_stereo_balance(eq_l, eq_r, balance);
            let left_64 = soft_limit(balanced_l * gain);
            let right_64 = soft_limit(balanced_r * gain);
            *frame = (left_64 as f32, right_64 as f32);
            frames_played += 1;
            self.resampler_phase += ratio;
        }

        frames_played
    }
}

#[inline]
fn soft_limit(sample: f64) -> f64 {
    const KNEE: f64 = 0.85;
    if !sample.is_finite() {
        return 0.0;
    }
    let magnitude = sample.abs();
    if magnitude <= KNEE {
        return sample;
    }
    let compressed = KNEE + (1.0 - KNEE) * ((magnitude - KNEE) / (1.0 - KNEE)).tanh();
    sample.signum() * compressed
}

#[inline]
fn apply_stereo_balance(left: f64, right: f64, balance: f64) -> (f64, f64) {
    let balance = balance.clamp(-1.0, 1.0);
    let left_gain = if balance > 0.0 { 1.0 - balance } else { 1.0 };
    let right_gain = if balance < 0.0 { 1.0 + balance } else { 1.0 };
    (left * left_gain, right * right_gain)
}

fn stereo_frame(samples: &[f64], channels: usize, channel_order: &[u32]) -> (f64, f64) {
    if channels == 1 {
        return (samples[0], samples[0]);
    }

    if channels == 2 && channel_order.len() != channels {
        return (samples[0], samples[1]);
    }

    if channel_order.len() != channels {
        let mono = samples.iter().sum::<f64>() / channels as f64;
        return (mono, mono);
    }

    let mut left = 0.0;
    let mut right = 0.0;
    let mut left_weight_sum = 0.0;
    let mut right_weight_sum = 0.0;
    for (sample, channel) in samples.iter().zip(channel_order) {
        let (left_gain, right_gain) = channel_mix_gains(*channel);
        left += *sample * left_gain;
        right += *sample * right_gain;
        left_weight_sum += left_gain.abs();
        right_weight_sum += right_gain.abs();
    }

    let normalizer = left_weight_sum.max(right_weight_sum).max(1.0).recip();
    (left * normalizer, right * normalizer)
}

fn channel_mix_gains(channel: u32) -> (f64, f64) {
    let center_gain = std::f64::consts::FRAC_1_SQRT_2;
    match channel {
        bit if bit == Channels::FRONT_LEFT.bits() => (1.0, 0.0),
        bit if bit == Channels::FRONT_RIGHT.bits() => (0.0, 1.0),
        bit if bit == Channels::FRONT_CENTRE.bits()
            || bit == Channels::REAR_CENTRE.bits()
            || bit == Channels::TOP_CENTRE.bits()
            || bit == Channels::TOP_FRONT_CENTRE.bits()
            || bit == Channels::TOP_REAR_CENTRE.bits()
            || bit == Channels::FRONT_CENTRE_HIGH.bits() =>
        {
            (center_gain, center_gain)
        }
        bit if bit == Channels::LFE1.bits() || bit == Channels::LFE2.bits() => (0.5, 0.5),
        bit if bit == Channels::REAR_LEFT.bits()
            || bit == Channels::SIDE_LEFT.bits()
            || bit == Channels::FRONT_LEFT_CENTRE.bits()
            || bit == Channels::TOP_FRONT_LEFT.bits()
            || bit == Channels::TOP_REAR_LEFT.bits()
            || bit == Channels::REAR_LEFT_CENTRE.bits()
            || bit == Channels::FRONT_LEFT_WIDE.bits()
            || bit == Channels::FRONT_LEFT_HIGH.bits() =>
        {
            (center_gain, 0.0)
        }
        bit if bit == Channels::REAR_RIGHT.bits()
            || bit == Channels::SIDE_RIGHT.bits()
            || bit == Channels::FRONT_RIGHT_CENTRE.bits()
            || bit == Channels::TOP_FRONT_RIGHT.bits()
            || bit == Channels::TOP_REAR_RIGHT.bits()
            || bit == Channels::REAR_RIGHT_CENTRE.bits()
            || bit == Channels::FRONT_RIGHT_WIDE.bits()
            || bit == Channels::FRONT_RIGHT_HIGH.bits() =>
        {
            (0.0, center_gain)
        }
        _ => (0.5, 0.5),
    }
}

pub struct OboeEngine {
    stream: AudioStreamAsync<Output, AuraOboeCallback>,
    spectrum_worker: SpectrumWorker,
    pub sample_rate: i32,
}

fn start_spectrum_worker(state: &Arc<PlaybackState>) -> (HeapProd<f32>, SpectrumWorker) {
    let (producer, consumer) = Split::split(HeapRb::<f32>::new(4_096));
    let worker = SpectrumWorker::start(
        consumer,
        Arc::clone(&state.spectrum_levels),
        Arc::clone(&state.spectrum_epoch),
        Arc::clone(&state.spectrum_sample_rate),
    );
    (producer, worker)
}

fn open_stream_with_mode(
    state: &Arc<PlaybackState>,
    target_rate: i32,
    sharing_mode: SharingMode,
    mode_label: &str,
) -> Result<(AudioStreamAsync<Output, AuraOboeCallback>, SpectrumWorker), String> {
    let initial_sr = target_rate.max(1) as u32;
    state.eq_params.set_sample_rate(initial_sr);
    state.spectrum_sample_rate.store(initial_sr, Ordering::Release);
    let eq_proc = BiquadEq5Processor::new(Arc::clone(&state.eq_params), initial_sr);
    let (spectrum_producer, spectrum_worker) = start_spectrum_worker(state);

    let callback = AuraOboeCallback {
        state: Arc::clone(state),
        eq: eq_proc,
        scratch_f64: vec![0.0; 4096],
        resampler_epoch: state.resampler_epoch.load(Ordering::Relaxed),
        resampler_has_previous: false,
        resampler_ready: false,
        resampler_previous: (0.0, 0.0),
        resampler_next: (0.0, 0.0),
        resampler_phase: 0.0,
        pending_samples: Vec::with_capacity(8),
        anti_alias_filter: AntiAliasFilter::new(),
        spectrum_producer,
    };

    let stream = AudioStreamBuilder::default()
        .set_performance_mode(PerformanceMode::LowLatency)
        .set_sharing_mode(sharing_mode)
        .set_format::<f32>()
        .set_channel_count::<Stereo>()
        .set_sample_rate(target_rate)
        .set_callback(callback)
        .open_stream()
        .map_err(|e| format!("Error abriendo stream Oboe en modo {mode_label}: {e:?}"))?;
    Ok((stream, spectrum_worker))
}

fn open_stream_compatible(
    state: &Arc<PlaybackState>,
) -> Result<(AudioStreamAsync<Output, AuraOboeCallback>, SpectrumWorker), String> {
    let initial_sr = DefaultStreamValues::get_sample_rate().max(44_100) as u32;
    state.eq_params.set_sample_rate(initial_sr);
    state.spectrum_sample_rate.store(initial_sr, Ordering::Release);
    let eq_proc = BiquadEq5Processor::new(Arc::clone(&state.eq_params), initial_sr);
    let (spectrum_producer, spectrum_worker) = start_spectrum_worker(state);

    let callback = AuraOboeCallback {
        state: Arc::clone(state),
        eq: eq_proc,
        scratch_f64: vec![0.0; 4096],
        resampler_epoch: state.resampler_epoch.load(Ordering::Relaxed),
        resampler_has_previous: false,
        resampler_ready: false,
        resampler_previous: (0.0, 0.0),
        resampler_next: (0.0, 0.0),
        resampler_phase: 0.0,
        pending_samples: Vec::with_capacity(8),
        anti_alias_filter: AntiAliasFilter::new(),
        spectrum_producer,
    };

    let stream = AudioStreamBuilder::default()
        .set_sharing_mode(SharingMode::Shared)
        .set_format::<f32>()
        .set_channel_count::<Stereo>()
        .set_callback(callback)
        .open_stream()
        .map_err(|e| format!("Error abriendo stream Oboe en modo compatible: {e:?}"))?;
    Ok((stream, spectrum_worker))
}

impl OboeEngine {
    pub fn start(state: Arc<PlaybackState>, preferred_sample_rate: Option<i32>) -> Result<Self, String> {
        let target_rate = preferred_sample_rate
            .filter(|&r| r > 0)
            .unwrap_or_else(|| DefaultStreamValues::get_sample_rate().max(48_000));

        let (mut stream, spectrum_worker) = match open_stream_with_mode(
            &state,
            target_rate,
            SharingMode::Exclusive,
            "exclusivo",
        ) {
            Ok(s) => {
                log::info!("Aura: stream de audio en modo EXCLUSIVO (sin mezclador de Android)");
                s
            }
            Err(e) => {
                log::warn!("Aura: modo exclusivo no disponible, usando modo compartido: {e}");
                match open_stream_with_mode(&state, target_rate, SharingMode::Shared, "compartido") {
                    Ok(s) => s,
                    Err(e2) => {
                        log::warn!("Aura: modo compartido no disponible, usando modo compatible: {e2}");
                        open_stream_compatible(&state)?
                    }
                }
            }
        };

        let actual_rate = stream.get_sample_rate();
        state.eq_params.set_sample_rate(actual_rate.max(1) as u32);

        stream
            .start()
            .map_err(|e| format!("Error iniciando stream Oboe: {e:?}"))?;

        Ok(Self {
            stream,
            spectrum_worker,
            sample_rate: actual_rate,
        })
    }

    pub fn stop(&mut self) {
        let _ = self.stream.stop();
        self.spectrum_worker.stop();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fft_reports_energy_in_the_tone_frequency_band() {
        let output = std::array::from_fn(|_| AtomicU32::new(0.0f32.to_bits()));
        let mut analyzer = SpectrumAnalyzer::new(48_000);

        for frame in 0..FFT_SIZE + FFT_HOP_SIZE {
            let sample = (2.0 * std::f32::consts::PI * 440.0 * frame as f32 / 48_000.0).sin()
                * 0.5;
            analyzer.push(sample, &output);
        }

        let levels: [f32; SPECTRUM_BAND_COUNT] =
            std::array::from_fn(|index| f32::from_bits(output[index].load(Ordering::Acquire)));
        let peak_band = levels
            .iter()
            .enumerate()
            .max_by(|(_, left), (_, right)| left.total_cmp(right))
            .map(|(index, _)| index)
            .expect("spectrum has at least one band");

        assert!((9..=14).contains(&peak_band));
        assert!(levels[peak_band] > 0.75);
    }

    #[test]
    fn soft_limiter_preserves_quiet_audio_and_limits_hot_samples() {
        assert_eq!(soft_limit(0.5), 0.5);
        assert_eq!(soft_limit(-0.5), -0.5);
        for sample in [-100.0, -2.0, -1.0, 1.0, 2.0, 100.0] {
            assert!(soft_limit(sample).abs() <= 1.0);
        }
        assert_eq!(soft_limit(f64::NAN), 0.0);
    }

    #[test]
    fn stereo_balance_clamps_to_full_left_and_right() {
        let state = PlaybackState::new();
        state.set_stereo_balance(-1.5);
        assert_eq!(state.get_stereo_balance(), -1.0);
        state.set_stereo_balance(0.5);
        assert_eq!(state.get_stereo_balance(), 0.5);
        state.set_stereo_balance(1.5);
        assert_eq!(state.get_stereo_balance(), 1.0);
    }

    #[test]
    fn stereo_balance_attenuates_the_opposite_channel() {
        assert_eq!(apply_stereo_balance(0.5, -0.5, 0.0), (0.5, -0.5));
        assert_eq!(apply_stereo_balance(0.5, -0.5, 1.0), (0.0, -0.5));
        assert_eq!(apply_stereo_balance(0.5, -0.5, -1.0), (0.5, 0.0));
    }
}
