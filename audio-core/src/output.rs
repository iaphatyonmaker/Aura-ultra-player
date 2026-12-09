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
use crate::eq::{BiquadEq10Processor, SharedEqParams};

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
    replay_gain_mode: AtomicU32,
    crossfade_seconds_bits: AtomicU64,
    playback_speed_bits: AtomicU64,
    preserve_pitch: AtomicBool,
    loop_start_bits: AtomicU64,
    loop_end_bits: AtomicU64,
    /// Contador de frames reproducidos para calcular la posición actual en segundos.
    frames_played: AtomicU64,
    resampler_epoch: AtomicU64,
    track_finished: AtomicBool,
    pub preload_epoch: AtomicU64,
    pub track_generation: AtomicU64,
    pub current_queue_index: AtomicI64,
    pub preloaded_queue_index: AtomicI64,
    spectrum_levels: Arc<[AtomicU32; SPECTRUM_BAND_COUNT]>,
    spectrum_epoch: Arc<AtomicU64>,
    spectrum_sample_rate: Arc<AtomicU32>,
    retired_player_tx: mpsc::Sender<SymphoniaRingPlayer>,
}

pub struct PreloadedPlayer {
    pub player: SymphoniaRingPlayer,
    pub queue_index: i64,
    pub crossfade_allowed: bool,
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
            replay_gain_mode: AtomicU32::new(0),
            crossfade_seconds_bits: AtomicU64::new(0.0_f64.to_bits()),
            playback_speed_bits: AtomicU64::new(1.0_f64.to_bits()),
            preserve_pitch: AtomicBool::new(true),
            loop_start_bits: AtomicU64::new(f64::NAN.to_bits()),
            loop_end_bits: AtomicU64::new(f64::NAN.to_bits()),
            frames_played: AtomicU64::new(0),
            resampler_epoch: AtomicU64::new(0),
            track_finished: AtomicBool::new(false),
            preload_epoch: AtomicU64::new(0),
            track_generation: AtomicU64::new(0),
            current_queue_index: AtomicI64::new(-1),
            preloaded_queue_index: AtomicI64::new(-1),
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

    pub fn set_replay_gain_mode(&self, mode: u32) {
        self.replay_gain_mode.store(mode.min(2), Ordering::Relaxed);
    }

    pub fn get_replay_gain_mode(&self) -> u32 {
        self.replay_gain_mode.load(Ordering::Relaxed)
    }

    pub fn set_crossfade_seconds(&self, seconds: f64) {
        self.crossfade_seconds_bits
            .store(seconds.clamp(0.0, 10.0).to_bits(), Ordering::Relaxed);
    }

    pub fn get_crossfade_seconds(&self) -> f64 {
        f64::from_bits(self.crossfade_seconds_bits.load(Ordering::Relaxed))
    }

    pub fn set_playback_speed(&self, speed: f64) {
        let speed = if speed.is_finite() { speed } else { 1.0 };
        self.playback_speed_bits
            .store(speed.clamp(0.5, 2.0).to_bits(), Ordering::Release);
    }

    pub fn playback_speed(&self) -> f64 {
        f64::from_bits(self.playback_speed_bits.load(Ordering::Acquire))
    }

    pub fn set_preserve_pitch(&self, enabled: bool) {
        self.preserve_pitch.store(enabled, Ordering::Release);
    }

    pub fn preserves_pitch(&self) -> bool {
        self.preserve_pitch.load(Ordering::Acquire)
    }

    pub fn set_loop_points(&self, start_seconds: f64, end_seconds: f64) -> bool {
        if !start_seconds.is_finite()
            || !end_seconds.is_finite()
            || start_seconds < 0.0
            || end_seconds <= start_seconds
        {
            return false;
        }
        self.loop_end_bits
            .store(end_seconds.to_bits(), Ordering::Relaxed);
        self.loop_start_bits
            .store(start_seconds.to_bits(), Ordering::Release);
        true
    }

    pub fn clear_loop_points(&self) {
        self.loop_start_bits
            .store(f64::NAN.to_bits(), Ordering::Release);
        self.loop_end_bits
            .store(f64::NAN.to_bits(), Ordering::Relaxed);
    }

    fn loop_points(&self) -> Option<(f64, f64)> {
        let start = f64::from_bits(self.loop_start_bits.load(Ordering::Acquire));
        let end = f64::from_bits(self.loop_end_bits.load(Ordering::Relaxed));
        (start.is_finite() && end.is_finite() && end > start).then_some((start, end))
    }

    pub fn reset_position(&self) {
        self.frames_played.store(0, Ordering::Relaxed);
        self.clear_loop_points();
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

    fn reset_for_next_track(&self, initial_frames: u64) {
        self.frames_played.store(initial_frames, Ordering::Relaxed);
        self.clear_loop_points();
        self.resampler_epoch.fetch_add(1, Ordering::Release);
        self.spectrum_epoch.fetch_add(1, Ordering::Release);
        self.track_finished.store(false, Ordering::Release);
        self.track_generation.fetch_add(1, Ordering::AcqRel);
    }
}

struct TrackRenderState {
    source: SourceResampler,
    wsola: WsolaProcessor,
}

struct SourceResampler {
    scratch_f64: Vec<f64>,
    resampler_epoch: u64,
    resampler_has_previous: bool,
    resampler_ready: bool,
    resampler_previous: (f64, f64),
    resampler_next: (f64, f64),
    resampler_phase: f64,
    pending_samples: Vec<f64>,
    anti_alias_filter: AntiAliasFilter,
    anti_alias_ratio: f64,
    filter_initialized: bool,
}

impl TrackRenderState {
    fn new(epoch: u64) -> Self {
        Self {
            source: SourceResampler {
                scratch_f64: vec![0.0; 131_072],
                resampler_epoch: epoch,
                resampler_has_previous: false,
                resampler_ready: false,
                resampler_previous: (0.0, 0.0),
                resampler_next: (0.0, 0.0),
                resampler_phase: 0.0,
                pending_samples: Vec::with_capacity(8),
                anti_alias_filter: AntiAliasFilter::new(),
                anti_alias_ratio: 0.0,
                filter_initialized: false,
            },
            wsola: WsolaProcessor::new(),
        }
    }

    fn reset(&mut self, epoch: u64) {
        self.source.reset(epoch);
        self.wsola.reset();
    }
}

impl SourceResampler {
    fn reset(&mut self, epoch: u64) {
        self.resampler_epoch = epoch;
        self.resampler_has_previous = false;
        self.resampler_ready = false;
        self.resampler_previous = (0.0, 0.0);
        self.resampler_next = (0.0, 0.0);
        self.resampler_phase = 0.0;
        self.pending_samples.clear();
        self.anti_alias_filter = AntiAliasFilter::new();
        self.anti_alias_ratio = 0.0;
        self.filter_initialized = false;
    }
}

struct WsolaProcessor {
    input: Vec<(f64, f64)>,
    input_offset: usize,
    output: Vec<(f64, f64)>,
    output_offset: usize,
    previous_window: Vec<(f64, f64)>,
    next_input_start: f64,
    window_size: usize,
    overlap: usize,
    search: usize,
    initialized: bool,
    flushed: bool,
}

impl WsolaProcessor {
    fn new() -> Self {
        Self {
            input: Vec::with_capacity(32_768),
            input_offset: 0,
            output: Vec::with_capacity(32_768),
            output_offset: 0,
            previous_window: Vec::with_capacity(8_192),
            next_input_start: 0.0,
            window_size: 0,
            overlap: 0,
            search: 0,
            initialized: false,
            flushed: false,
        }
    }

    fn configure(&mut self, sample_rate: f64) {
        let window_size = (sample_rate / 50.0).round().max(128.0) as usize;
        if self.window_size == window_size {
            return;
        }
        self.window_size = window_size;
        self.overlap = window_size / 2;
        self.search = (sample_rate / 200.0).round().max(16.0) as usize;
        self.previous_window.resize(window_size, (0.0, 0.0));
        self.input.reserve(window_size.saturating_mul(4));
        self.output.reserve(window_size.saturating_mul(4));
        self.reset();
    }

    fn reset(&mut self) {
        self.input.clear();
        self.input_offset = 0;
        self.output.clear();
        self.output_offset = 0;
        self.next_input_start = 0.0;
        self.initialized = false;
        self.flushed = false;
    }

    fn input_len(&self) -> usize {
        self.input.len().saturating_sub(self.input_offset)
    }

    fn output_len(&self) -> usize {
        self.output
            .len()
            .saturating_sub(self.output_offset)
            .saturating_sub(if self.initialized && !self.flushed {
                self.overlap
            } else {
                0
            })
    }

    fn required_input_len(&self, speed: f64) -> usize {
        if self.initialized {
            self.next_input_start.ceil() as usize + self.search + self.window_size
        } else {
            self.window_size
        }
        .max((self.window_size as f64 * speed).ceil() as usize)
    }

    fn append_input(&mut self, samples: &[(f64, f64)]) {
        if self.input_offset > 0 &&
            (self.input_offset >= self.window_size.saturating_mul(2) ||
                self.input.len() + samples.len() > self.input.capacity())
        {
            self.input.drain(..self.input_offset);
            self.next_input_start = (self.next_input_start - self.input_offset as f64).max(0.0);
            self.input_offset = 0;
        }
        self.input.extend_from_slice(samples);
    }

    fn generate_window(&mut self, speed: f64) -> bool {
        let available = self.input_len();
        let input_start = self.input_offset;
        if !self.initialized {
            if available < self.window_size {
                return false;
            }
            self.previous_window.copy_from_slice(
                &self.input[input_start..input_start + self.window_size],
            );
            self.output.extend_from_slice(&self.previous_window);
            self.initialized = true;
            self.next_input_start = self.overlap as f64 * speed;
            return true;
        }

        let expected = self.next_input_start.max(0.0);
        let minimum = (expected.floor() as isize - self.search as isize).max(0) as usize;
        let maximum = expected.ceil() as usize + self.search;
        if available < maximum.saturating_add(self.window_size) {
            return false;
        }

        let mut best_start = expected.round() as usize;
        let mut best_score = f64::NEG_INFINITY;
        let search_step = (self.overlap / 96).max(1);
        for candidate in (minimum..=maximum).step_by(search_step) {
            let mut correlation = 0.0;
            let mut input_energy = 0.0;
            let mut previous_energy = 0.0;
            for offset in (0..self.overlap).step_by(4) {
                let previous = self.previous_window[self.overlap + offset];
                let current = self.input[input_start + candidate + offset];
                let previous_mono = previous.0 + previous.1;
                let current_mono = current.0 + current.1;
                correlation += previous_mono * current_mono;
                previous_energy += previous_mono * previous_mono;
                input_energy += current_mono * current_mono;
            }
            let normalized = correlation /
                (previous_energy * input_energy).sqrt().max(1.0e-12);
            if normalized > best_score {
                best_score = normalized;
                best_start = candidate;
            }
        }

        if self.output_offset > self.window_size.saturating_mul(2) {
            self.output.drain(..self.output_offset);
            self.output_offset = 0;
        }
        if self.output.len() < self.overlap {
            return false;
        }
        let output_tail = self.output.len() - self.overlap;
        for offset in 0..self.overlap {
            let progress = (offset + 1) as f64 / self.overlap as f64;
            let incoming_gain = 0.5 - 0.5 * (std::f64::consts::PI * progress).cos();
            let outgoing_gain = 1.0 - incoming_gain;
            let incoming = self.input[input_start + best_start + offset];
            let outgoing = self.output[output_tail + offset];
            self.output[output_tail + offset] = (
                outgoing.0 * outgoing_gain + incoming.0 * incoming_gain,
                outgoing.1 * outgoing_gain + incoming.1 * incoming_gain,
            );
        }
        self.output.extend_from_slice(
            &self.input[input_start + best_start + self.overlap
                ..input_start + best_start + self.window_size],
        );
        self.previous_window.copy_from_slice(
            &self.input[input_start + best_start..input_start + best_start + self.window_size],
        );
        self.input_offset += best_start;
        self.next_input_start = (expected + self.overlap as f64 * speed - best_start as f64)
            .max(0.0);
        true
    }

    fn pop_output(&mut self, output: &mut [(f64, f64)]) -> usize {
        let frames = output.len().min(self.output_len());
        output[..frames].copy_from_slice(
            &self.output[self.output_offset..self.output_offset + frames],
        );
        self.output_offset += frames;
        frames
    }

    fn flush(&mut self, speed: f64) {
        if self.flushed {
            return;
        }
        self.flushed = true;
        let input_start = self
            .input_offset
            .saturating_add(self.next_input_start.max(0.0).floor() as usize)
            .min(self.input.len());
        let input_frames = self.input.len() - input_start;
        if input_frames == 0 {
            return;
        }

        let output_frames = (input_frames as f64 / speed).round().max(1.0) as usize;
        let blend_frames = output_frames
            .min(self.overlap)
            .min(self.output.len().saturating_sub(self.output_offset));
        let output_tail = self.output.len().saturating_sub(self.overlap);
        for offset in 0..blend_frames {
            let source_position = (offset as f64 * speed).min((input_frames - 1) as f64);
            let source_index = source_position.floor() as usize;
            let fraction = source_position - source_index as f64;
            let first = self.input[input_start + source_index];
            let second = self.input[input_start + (source_index + 1).min(input_frames - 1)];
            let incoming = (
                first.0 + (second.0 - first.0) * fraction,
                first.1 + (second.1 - first.1) * fraction,
            );
            let progress = (offset + 1) as f64 / blend_frames as f64;
            let incoming_gain = 0.5 - 0.5 * (std::f64::consts::PI * progress).cos();
            let outgoing_gain = 1.0 - incoming_gain;
            let output_index = output_tail + offset;
            let outgoing = self.output[output_index];
            self.output[output_index] = (
                outgoing.0 * outgoing_gain + incoming.0 * incoming_gain,
                outgoing.1 * outgoing_gain + incoming.1 * incoming_gain,
            );
        }
        for offset in blend_frames..output_frames {
            let source_position = (offset as f64 * speed).min((input_frames - 1) as f64);
            let source_index = source_position.floor() as usize;
            let fraction = source_position - source_index as f64;
            let first = self.input[input_start + source_index];
            let second = self.input[input_start + (source_index + 1).min(input_frames - 1)];
            self.output.push((
                first.0 + (second.0 - first.0) * fraction,
                first.1 + (second.1 - first.1) * fraction,
            ));
        }
    }

    fn is_empty(&self) -> bool {
        self.flushed && self.output_offset >= self.output.len()
    }
}

struct AuraOboeCallback {
    state: Arc<PlaybackState>,
    eq: BiquadEq10Processor,
    next_eq: BiquadEq10Processor,
    renderer: TrackRenderState,
    next_renderer: TrackRenderState,
    current_buffer: Vec<(f64, f64)>,
    next_buffer: Vec<(f64, f64)>,
    current_base_buffer: Vec<(f64, f64)>,
    next_base_buffer: Vec<(f64, f64)>,
    crossfade_frames: u64,
    crossfade_total_frames: u64,
    crossfade_queue_index: i64,
    position_fractional_frames: f64,
    last_resampler_epoch: u64,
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
        let playback_speed = self.state.playback_speed();
        let current_epoch = self.state.resampler_epoch.load(Ordering::Acquire);
        if current_epoch != self.last_resampler_epoch {
            self.last_resampler_epoch = current_epoch;
            self.position_fractional_frames = 0.0;
            self.crossfade_frames = 0;
            self.crossfade_total_frames = 0;
            self.crossfade_queue_index = -1;
            self.next_renderer.reset(current_epoch);
            self.next_eq.reset_states();
        }
        self.state
            .spectrum_sample_rate
            .store(output_rate as u32, Ordering::Release);
        if self.current_buffer.len() < audio_data.len() {
            self.current_buffer.resize(audio_data.len(), (0.0, 0.0));
            self.next_buffer.resize(audio_data.len(), (0.0, 0.0));
        }

        let mut output_offset = 0;
        let mut track_frames_played = 0.0f64;
        while output_offset < audio_data.len() {
            let output_offset_before = output_offset;
            let Some(current_player) = guard.as_ref() else {
                break;
            };
            let current_position_frames = self.state.frames_played.load(Ordering::Relaxed) as f64
                + self.position_fractional_frames
                + track_frames_played;
            let configured_crossfade = self.state.get_crossfade_seconds();
            let current_duration = current_player.track_info.duration_seconds;
            let mut next_guard = playback_state.next_player.try_lock().ok();
            let next_player = next_guard.as_ref().and_then(|next| next.as_ref());
            let loop_points = self.state.loop_points();
            let crossfade_pair = next_player.filter(|next| {
                next.crossfade_allowed
                    && loop_points.is_none()
                    && (next.player.is_preloaded() || self.crossfade_total_frames > 0)
            });
            if self.crossfade_total_frames > 0 && next_guard.is_some() {
                let next_index = crossfade_pair.map_or(-1, |next| next.queue_index);
                if next_index != self.crossfade_queue_index {
                    self.crossfade_frames = 0;
                    self.crossfade_total_frames = 0;
                    self.crossfade_queue_index = -1;
                }
            }
            let effective_crossfade = if loop_points.is_some() {
                0.0
            } else if self.crossfade_total_frames > 0 && crossfade_pair.is_some()
            {
                self.crossfade_total_frames as f64 * playback_speed / output_rate
            } else {
                crossfade_pair
                    .filter(|_| configured_crossfade > 0.0 && current_duration > 0.0)
                    .map(|next| {
                        configured_crossfade
                            .min(current_duration * 0.5)
                            .min(next.player.track_info.duration_seconds * 0.5)
                    })
                    .unwrap_or(0.0)
            };

            if effective_crossfade <= 0.0 && self.crossfade_total_frames == 0 {
                self.crossfade_frames = 0;
                self.crossfade_total_frames = 0;
            }

            let current_position_seconds = current_position_frames / output_rate.max(1.0);
            if let Some((loop_start, loop_end)) = loop_points {
                self.crossfade_frames = 0;
                self.crossfade_total_frames = 0;
                self.crossfade_queue_index = -1;
                if current_position_seconds >= loop_end {
                    if let Some(player) = guard.as_mut() {
                        player.seek_to_seconds(loop_start);
                        self.state
                            .set_position_seconds(loop_start, output_rate as u32);
                        track_frames_played = 0.0;
                        self.position_fractional_frames = 0.0;
                        self.eq.reset_states();
                        continue;
                    }
                }
            }
            let fade_start_seconds = current_duration - effective_crossfade;
            if effective_crossfade > 0.0
                && current_position_seconds >= fade_start_seconds
                && self.crossfade_total_frames == 0
            {
                self.crossfade_total_frames =
                    (effective_crossfade * output_rate / playback_speed)
                        .round()
                        .max(1.0) as u64;
                self.crossfade_queue_index =
                    crossfade_pair.map_or(-1, |next| next.queue_index);
            }

            if effective_crossfade > 0.0 && self.crossfade_total_frames == 0 {
                let frames_until_fade =
                    ((fade_start_seconds - current_position_seconds) * output_rate
                        / playback_speed)
                        .ceil()
                        .max(1.0) as usize;
                let frame_count = frames_until_fade.min(audio_data.len() - output_offset);
                let Some(player) = guard.as_mut() else {
                    break;
                };
                let rendered = render_track_audio(
                    &self.state,
                    &mut self.renderer,
                    &mut self.eq,
                    output_rate,
                    player,
                    &mut self.current_buffer[..frame_count],
                    &mut self.current_base_buffer,
                );
                for (offset, &(left, right)) in
                    self.current_buffer[..rendered].iter().enumerate()
                {
                    audio_data[output_offset + offset] =
                        (soft_limit(left) as f32, soft_limit(right) as f32);
                }
                output_offset += rendered;
                track_frames_played += rendered as f64 * playback_speed;
            } else if effective_crossfade > 0.0 {
                let remaining_fade =
                    self.crossfade_total_frames.saturating_sub(self.crossfade_frames) as usize;
                if remaining_fade == 0 {
                    let Some(next) = next_guard.as_mut().and_then(|next| next.as_mut()) else {
                        break;
                    };
                    let Some(current) = guard.as_mut() else {
                        break;
                    };
                    let remaining = audio_data.len() - output_offset;
                    let rendered_current = render_track_audio(
                        &self.state,
                        &mut self.renderer,
                        &mut self.eq,
                        output_rate,
                        current,
                        &mut self.current_buffer[..remaining],
                        &mut self.current_base_buffer,
                    );
                    let rendered_next = if rendered_current > 0 {
                        render_track_audio(
                            &self.state,
                            &mut self.next_renderer,
                            &mut self.next_eq,
                            output_rate,
                            &mut next.player,
                            &mut self.next_buffer[..rendered_current],
                            &mut self.next_base_buffer,
                        )
                    } else {
                        0
                    };
                    for (offset, &(left, right)) in
                        self.next_buffer[..rendered_next].iter().enumerate()
                    {
                        audio_data[output_offset + offset] =
                            (soft_limit(left) as f32, soft_limit(right) as f32);
                    }
                    self.crossfade_frames =
                        self.crossfade_frames.saturating_add(rendered_next as u64);
                    output_offset += rendered_current;
                    track_frames_played += rendered_current as f64 * playback_speed;
                } else {
                    let frame_count = remaining_fade.min(audio_data.len() - output_offset);
                    let Some(next) = next_guard.as_mut().and_then(|next| next.as_mut()) else {
                        break;
                    };
                    let Some(current) = guard.as_mut() else {
                        break;
                    };
                    let rendered_current = render_track_audio(
                        &self.state,
                        &mut self.renderer,
                        &mut self.eq,
                        output_rate,
                        current,
                        &mut self.current_buffer[..frame_count],
                        &mut self.current_base_buffer,
                    );
                    let rendered_next = if rendered_current > 0 {
                        render_track_audio(
                            &self.state,
                            &mut self.next_renderer,
                            &mut self.next_eq,
                            output_rate,
                            &mut next.player,
                            &mut self.next_buffer[..rendered_current],
                            &mut self.next_base_buffer,
                        )
                    } else {
                        0
                    };
                    let mixed_frames = rendered_current.min(rendered_next);
                    for offset in 0..mixed_frames {
                        let progress = if self.crossfade_total_frames <= 1 {
                            1.0
                        } else {
                            (self.crossfade_frames + offset as u64) as f64
                                / (self.crossfade_total_frames - 1) as f64
                        };
                        let (current_gain, next_gain) = crossfade_weights(progress);
                        let (current_left, current_right) = self.current_buffer[offset];
                        let (next_left, next_right) = self.next_buffer[offset];
                        audio_data[output_offset + offset] = (
                            soft_limit(current_left * current_gain + next_left * next_gain)
                                as f32,
                            soft_limit(current_right * current_gain + next_right * next_gain)
                                as f32,
                        );
                    }
                    for offset in mixed_frames..rendered_current {
                        let (left, right) = self.current_buffer[offset];
                        audio_data[output_offset + offset] =
                            (soft_limit(left) as f32, soft_limit(right) as f32);
                    }
                    self.crossfade_frames =
                        self.crossfade_frames.saturating_add(mixed_frames as u64);
                    output_offset += rendered_current;
                    track_frames_played += rendered_current as f64 * playback_speed;
                }
            } else {
                let Some(player) = guard.as_mut() else {
                    break;
                };
                let remaining = audio_data.len() - output_offset;
                let frame_count = loop_points
                    .map(|(_, loop_end)| {
                        ((loop_end - current_position_seconds) * output_rate / playback_speed)
                            .ceil()
                            .max(1.0) as usize
                    })
                    .map_or(remaining, |frames| frames.min(remaining));
                let rendered = render_track_audio(
                    &self.state,
                    &mut self.renderer,
                    &mut self.eq,
                    output_rate,
                    player,
                    &mut self.current_buffer[..frame_count],
                    &mut self.current_base_buffer,
                );
                for (offset, &(left, right)) in
                    self.current_buffer[..rendered].iter().enumerate()
                {
                    audio_data[output_offset + offset] =
                        (soft_limit(left) as f32, soft_limit(right) as f32);
                }
                output_offset += rendered;
                track_frames_played += rendered as f64 * playback_speed;
            }

            let (is_drained, has_decode_error) = guard
                .as_ref()
                .map(|player| {
                    let render_buffer_drained =
                        !self.state.preserves_pitch() || self.renderer.wsola.is_empty();
                    (
                        player.is_drained() && render_buffer_drained,
                        player.decoder_error().is_some(),
                    )
                })
                .unwrap_or((false, false));
            if has_decode_error {
                self.state.track_finished.store(true, Ordering::Release);
                break;
            }
            if is_drained {
                let Some(next_guard) = next_guard.as_mut() else {
                    break;
                };
                let Some(next) = next_guard.as_mut() else {
                    self.state.track_finished.store(true, Ordering::Release);
                    break;
                };
                if !next.player.is_preloaded() {
                    break;
                }
                if !self.promote_preloaded(&mut guard, next_guard) {
                    break;
                }
                track_frames_played = 0.0;
                continue;
            }
            if output_offset >= audio_data.len() {
                break;
            }
            if output_offset == output_offset_before {
                break;
            }
        }

        let updated_position_frames = track_frames_played + self.position_fractional_frames;
        if updated_position_frames >= 1.0 {
            self.state
                .frames_played
                .fetch_add(updated_position_frames.floor() as u64, Ordering::Relaxed);
        }
        self.position_fractional_frames = updated_position_frames.fract();
        for &(left, right) in audio_data.iter() {
            let _ = self.spectrum_producer.try_push((left + right) * 0.5);
        }
        DataCallbackResult::Continue
    }
}

impl AuraOboeCallback {
    fn promote_preloaded(
        &mut self,
        current: &mut Option<SymphoniaRingPlayer>,
        next: &mut Option<PreloadedPlayer>,
    ) -> bool {
        let Some(next_player) = next.take() else {
            return false;
        };
        let Some(old_player) = current.take() else {
            self.state.retire_player(next_player.player);
            return false;
        };
        let initial_frames =
            (self.crossfade_frames as f64 * self.state.playback_speed()).round() as u64;
        if initial_frames == 0 {
            self.next_renderer
                .reset(self.state.resampler_epoch.load(Ordering::Relaxed));
            self.next_eq.reset_states();
        }
        *current = Some(next_player.player);
        std::mem::swap(&mut self.renderer, &mut self.next_renderer);
        std::mem::swap(&mut self.eq, &mut self.next_eq);
        self.next_renderer
            .reset(self.state.resampler_epoch.load(Ordering::Relaxed));
        self.next_eq.reset_states();
        self.state
            .current_queue_index
            .store(next_player.queue_index, Ordering::Release);
        self.state
            .preloaded_queue_index
            .store(-1, Ordering::Release);
        self.crossfade_frames = 0;
        self.crossfade_total_frames = 0;
        self.crossfade_queue_index = -1;
        self.state.reset_for_next_track(initial_frames);
        self.position_fractional_frames = 0.0;
        self.last_resampler_epoch = self.state.resampler_epoch.load(Ordering::Acquire);
        if initial_frames > 0 {
            self.renderer.source.resampler_epoch = self.last_resampler_epoch;
        }
        self.state.retire_player(old_player);
        true
    }
}

#[inline]
fn crossfade_weights(progress: f64) -> (f64, f64) {
    let angle = progress.clamp(0.0, 1.0) * std::f64::consts::FRAC_PI_2;
    (angle.cos(), angle.sin())
}

fn render_track_audio(
    state: &PlaybackState,
    renderer: &mut TrackRenderState,
    eq: &mut BiquadEq10Processor,
    output_rate: f64,
    player: &mut SymphoniaRingPlayer,
    audio_data: &mut [(f64, f64)],
    base_buffer: &mut [(f64, f64)],
) -> usize {
    let speed = state.playback_speed();
    let preserve_pitch = state.preserves_pitch();
    let epoch = state.resampler_epoch.load(Ordering::Acquire);
    if renderer.source.resampler_epoch != epoch {
        renderer.wsola.reset();
    }
    let rendered = if preserve_pitch {
        renderer.wsola.configure(output_rate);
        let mut source_drained = false;
        while renderer.wsola.output_len() < audio_data.len() {
            let required = renderer.wsola.required_input_len(speed);
            let missing = required.saturating_sub(renderer.wsola.input_len());
            if missing > 0 {
                let base_frames = missing.min(base_buffer.len());
                let produced = render_resampled_audio(
                    state,
                    &mut renderer.source,
                    player,
                    output_rate,
                    1.0,
                    &mut base_buffer[..base_frames],
                );
                if produced == 0 {
                    source_drained = player.is_drained();
                    break;
                }
                renderer.wsola.append_input(&base_buffer[..produced]);
            }
            if !renderer.wsola.generate_window(speed) {
                break;
            }
        }
        if source_drained {
            renderer.wsola.flush(speed);
        }
        renderer.wsola.pop_output(audio_data)
    } else {
        render_resampled_audio(
            state,
            &mut renderer.source,
            player,
            output_rate,
            speed,
            audio_data,
        )
    };

    let gain = state.get_gain();
    let balance = state.get_stereo_balance();
    let replay_gain = player
        .track_info
        .replay_gain
        .linear_gain(state.get_replay_gain_mode());
    for frame in &mut audio_data[..rendered] {
        let (eq_l, eq_r) = eq.process_frame(frame.0 * replay_gain, frame.1 * replay_gain);
        let (balanced_l, balanced_r) = apply_stereo_balance(eq_l, eq_r, balance);
        *frame = (balanced_l * gain, balanced_r * gain);
    }
    rendered
}

fn render_resampled_audio(
    state: &PlaybackState,
    renderer: &mut SourceResampler,
    player: &mut SymphoniaRingPlayer,
    output_rate: f64,
    speed: f64,
    audio_data: &mut [(f64, f64)],
) -> usize {
    let channels = player.track_info.channels.max(1);
    let source_rate = player.track_info.sample_rate.max(1) as f64;
    let ratio = source_rate / output_rate * speed;
    let epoch = state.resampler_epoch.load(Ordering::Relaxed);
    if epoch != renderer.resampler_epoch || !renderer.filter_initialized {
        renderer.reset(epoch);
        renderer.anti_alias_filter.reset(ratio);
        renderer.anti_alias_ratio = ratio;
        renderer.filter_initialized = true;
    } else if (renderer.anti_alias_ratio - ratio).abs() > 0.005 {
        renderer.anti_alias_filter.reset(ratio);
        renderer.anti_alias_ratio = ratio;
    }
    let mut source_frames_needed: usize = if renderer.resampler_has_previous { 0 } else { 1 };
    let mut resampler_ready = renderer.resampler_ready;
    let mut phase = renderer.resampler_phase;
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
    if renderer.scratch_f64.len() < needed_samples {
        renderer.scratch_f64.resize(needed_samples, 0.0);
    }
    let carried_samples = renderer.pending_samples.len();
    let samples_to_read = needed_samples.saturating_sub(carried_samples);
    let read_samples = player.pop_samples(
        &mut renderer.scratch_f64[carried_samples..carried_samples + samples_to_read],
    );
    renderer.scratch_f64[..carried_samples].copy_from_slice(&renderer.pending_samples);
    let total_samples = carried_samples + read_samples;
    let available_frames = total_samples / channels;
    let remainder_start = available_frames * channels;
    renderer.pending_samples.clear();
    renderer
        .pending_samples
        .extend_from_slice(&renderer.scratch_f64[remainder_start..total_samples]);
    let mut source_index = 0;
    let mut frames_played = 0;

    for frame in audio_data.iter_mut() {
        if !renderer.resampler_has_previous {
            if source_index >= available_frames {
                break;
            }
            let source_frame = stereo_frame(
                &renderer.scratch_f64[source_index * channels..(source_index + 1) * channels],
                channels,
                &player.track_info.channel_order,
            );
            renderer.resampler_previous = renderer.anti_alias_filter.process(source_frame);
            source_index += 1;
            renderer.resampler_has_previous = true;
        }

        if !renderer.resampler_ready {
            if source_index >= available_frames {
                break;
            }
            let source_frame = stereo_frame(
                &renderer.scratch_f64[source_index * channels..(source_index + 1) * channels],
                channels,
                &player.track_info.channel_order,
            );
            renderer.resampler_next = renderer.anti_alias_filter.process(source_frame);
            source_index += 1;
            renderer.resampler_ready = true;
        }

        while renderer.resampler_phase >= 1.0 {
            if source_index >= available_frames {
                break;
            }
            renderer.resampler_previous = renderer.resampler_next;
            let source_frame = stereo_frame(
                &renderer.scratch_f64[source_index * channels..(source_index + 1) * channels],
                channels,
                &player.track_info.channel_order,
            );
            renderer.resampler_next = renderer.anti_alias_filter.process(source_frame);
            source_index += 1;
            renderer.resampler_phase -= 1.0;
        }
        if renderer.resampler_phase >= 1.0 {
            break;
        }

        let (prev_l, prev_r) = renderer.resampler_previous;
        let (next_l, next_r) = renderer.resampler_next;
        *frame = (
            prev_l + (next_l - prev_l) * renderer.resampler_phase,
            prev_r + (next_r - prev_r) * renderer.resampler_phase,
        );
        frames_played += 1;
        renderer.resampler_phase += ratio;
    }

    frames_played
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
    let eq_proc = BiquadEq10Processor::new(Arc::clone(&state.eq_params), initial_sr);
    let next_eq_proc = BiquadEq10Processor::new(Arc::clone(&state.eq_params), initial_sr);
    let (spectrum_producer, spectrum_worker) = start_spectrum_worker(state);

    let callback = AuraOboeCallback {
        state: Arc::clone(state),
        eq: eq_proc,
        next_eq: next_eq_proc,
        renderer: TrackRenderState::new(state.resampler_epoch.load(Ordering::Relaxed)),
        next_renderer: TrackRenderState::new(state.resampler_epoch.load(Ordering::Relaxed)),
        current_buffer: vec![(0.0, 0.0); 4096],
        next_buffer: vec![(0.0, 0.0); 4096],
        current_base_buffer: vec![(0.0, 0.0); 16_384],
        next_base_buffer: vec![(0.0, 0.0); 16_384],
        crossfade_frames: 0,
        crossfade_total_frames: 0,
        crossfade_queue_index: -1,
        position_fractional_frames: 0.0,
        last_resampler_epoch: state.resampler_epoch.load(Ordering::Relaxed),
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
    let eq_proc = BiquadEq10Processor::new(Arc::clone(&state.eq_params), initial_sr);
    let next_eq_proc = BiquadEq10Processor::new(Arc::clone(&state.eq_params), initial_sr);
    let (spectrum_producer, spectrum_worker) = start_spectrum_worker(state);

    let callback = AuraOboeCallback {
        state: Arc::clone(state),
        eq: eq_proc,
        next_eq: next_eq_proc,
        renderer: TrackRenderState::new(state.resampler_epoch.load(Ordering::Relaxed)),
        next_renderer: TrackRenderState::new(state.resampler_epoch.load(Ordering::Relaxed)),
        current_buffer: vec![(0.0, 0.0); 4096],
        next_buffer: vec![(0.0, 0.0); 4096],
        current_base_buffer: vec![(0.0, 0.0); 16_384],
        next_base_buffer: vec![(0.0, 0.0); 16_384],
        crossfade_frames: 0,
        crossfade_total_frames: 0,
        crossfade_queue_index: -1,
        position_fractional_frames: 0.0,
        last_resampler_epoch: state.resampler_epoch.load(Ordering::Relaxed),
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

    pub fn output_sample_rate(&self) -> i32 {
        self.stream.get_sample_rate()
    }

    pub fn output_device_id(&self) -> i32 {
        self.stream.get_device_id()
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
    fn crossfade_uses_equal_power_weights() {
        assert_eq!(crossfade_weights(0.0), (1.0, 0.0));
        let middle = crossfade_weights(0.5);
        assert!((middle.0 * middle.0 + middle.1 * middle.1 - 1.0).abs() < 1e-12);
        let end = crossfade_weights(1.0);
        assert!(end.0.abs() < 1e-12);
        assert_eq!(end.1, 1.0);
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
    fn replay_gain_mode_is_clamped_to_supported_values() {
        let state = PlaybackState::new();
        state.set_replay_gain_mode(3);
        assert_eq!(state.get_replay_gain_mode(), 2);
        state.set_replay_gain_mode(1);
        assert_eq!(state.get_replay_gain_mode(), 1);
    }

    #[test]
    fn stereo_balance_attenuates_the_opposite_channel() {
        assert_eq!(apply_stereo_balance(0.5, -0.5, 0.0), (0.5, -0.5));
        assert_eq!(apply_stereo_balance(0.5, -0.5, 1.0), (0.0, -0.5));
        assert_eq!(apply_stereo_balance(0.5, -0.5, -1.0), (0.5, 0.0));
    }

    #[test]
    fn crossfade_duration_is_clamped_to_supported_range() {
        let state = PlaybackState::new();
        state.set_crossfade_seconds(-1.0);
        assert_eq!(state.get_crossfade_seconds(), 0.0);
        state.set_crossfade_seconds(12.0);
        assert_eq!(state.get_crossfade_seconds(), 10.0);
    }

    #[test]
    fn playback_speed_and_loop_points_are_validated() {
        let state = PlaybackState::new();
        state.set_playback_speed(0.25);
        assert_eq!(state.playback_speed(), 0.5);
        state.set_playback_speed(3.0);
        assert_eq!(state.playback_speed(), 2.0);
        state.set_playback_speed(f64::NAN);
        assert_eq!(state.playback_speed(), 1.0);

        assert!(!state.set_loop_points(2.0, 1.0));
        assert!(state.set_loop_points(1.0, 2.0));
        assert_eq!(state.loop_points(), Some((1.0, 2.0)));
        state.clear_loop_points();
        assert_eq!(state.loop_points(), None);
    }

    #[test]
    fn wsola_output_duration_tracks_playback_speed() {
        fn stretched_output_frames(speed: f64) -> usize {
            let mut processor = WsolaProcessor::new();
            processor.configure(48_000.0);
            let samples: Vec<_> = (0..24_000)
                .map(|frame| {
                    let value = (2.0 * std::f64::consts::PI * 440.0 * frame as f64 / 48_000.0)
                        .sin();
                    (value, value)
                })
                .collect();
            processor.append_input(&samples);
            while processor.generate_window(speed) {}
            processor.flush(speed);
            processor.output_len()
        }

        let slow_frames = stretched_output_frames(0.5);
        let fast_frames = stretched_output_frames(2.0);
        assert!(slow_frames > fast_frames * 3 / 2);
        assert!(fast_frames > 0);
    }

    #[test]
    fn wsola_flushes_the_final_overlap_and_remaining_input() {
        let mut processor = WsolaProcessor::new();
        processor.configure(48_000.0);
        processor.append_input(&vec![(0.25, -0.25); 1_024]);
        assert!(processor.generate_window(1.0));
        assert_eq!(processor.output_len(), 480);

        processor.flush(1.0);

        assert_eq!(processor.output_len(), 1_024);
        assert!(!processor.is_empty());
        let mut output = vec![(0.0, 0.0); 1_024];
        assert_eq!(processor.pop_output(&mut output), 1_024);
        assert!(processor.is_empty());
    }
}
