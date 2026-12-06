use std::sync::{
    atomic::{AtomicBool, AtomicU64, Ordering},
    Arc, Mutex,
};

use oboe::{
    AudioOutputCallback, AudioOutputStreamSafe, AudioStream, AudioStreamAsync, AudioStreamBase,
    AudioStreamBuilder, DataCallbackResult, DefaultStreamValues, Output, PerformanceMode,
    SharingMode, Stereo,
};

use crate::decoder::SymphoniaRingPlayer;
use crate::eq::{BiquadEq5Processor, SharedEqParams};

/// Estado compartido entre el hilo de control (JNI) y el callback en tiempo real de Oboe.
pub struct PlaybackState {
    pub player: Mutex<Option<SymphoniaRingPlayer>>,
    pub is_playing: AtomicBool,
    pub eq_params: Arc<SharedEqParams>,
    /// Ganancia maestra en formato de bits de f64 para operaciones atómicas sin bloqueos.
    master_gain_bits: AtomicU64,
    /// Contador de frames reproducidos para calcular la posición actual en segundos.
    frames_played: AtomicU64,
}

impl PlaybackState {
    pub fn new() -> Arc<Self> {
        Arc::new(Self {
            player: Mutex::new(None),
            is_playing: AtomicBool::new(false),
            eq_params: SharedEqParams::new(48_000),
            master_gain_bits: AtomicU64::new(1.0_f64.to_bits()),
            frames_played: AtomicU64::new(0),
        })
    }

    pub fn set_gain(&self, gain: f64) {
        self.master_gain_bits
            .store(gain.clamp(0.0, 2.0).to_bits(), Ordering::Relaxed);
    }

    pub fn get_gain(&self) -> f64 {
        f64::from_bits(self.master_gain_bits.load(Ordering::Relaxed))
    }

    pub fn reset_position(&self) {
        self.frames_played.store(0, Ordering::Relaxed);
    }

    pub fn set_position_seconds(&self, seconds: f64, sample_rate: u32) {
        let frames = (seconds.max(0.0) * sample_rate as f64).round() as u64;
        self.frames_played.store(frames, Ordering::Relaxed);
    }

    pub fn position_seconds(&self, sample_rate: u32) -> f64 {
        if sample_rate == 0 {
            return 0.0;
        }
        let frames = self.frames_played.load(Ordering::Relaxed);
        frames as f64 / sample_rate as f64
    }
}

struct AuraOboeCallback {
    state: Arc<PlaybackState>,
    eq: BiquadEq5Processor,
    scratch_f64: Vec<f64>,
}

impl AudioOutputCallback for AuraOboeCallback {
    type FrameType = (f32, Stereo);

    fn on_audio_ready(
        &mut self,
        _stream: &mut dyn AudioOutputStreamSafe,
        audio_data: &mut [(f32, f32)],
    ) -> DataCallbackResult {
        if !self.state.is_playing.load(Ordering::Relaxed) {
            for frame in audio_data.iter_mut() {
                *frame = (0.0, 0.0);
            }
            return DataCallbackResult::Continue;
        }

        let num_frames = audio_data.len();
        let needed_samples = num_frames * 2;

        if self.scratch_f64.len() < needed_samples {
            self.scratch_f64.resize(needed_samples, 0.0);
        }

        let gain = self.state.get_gain();
        let mut read_samples = 0;

        if let Ok(mut guard) = self.state.player.try_lock() {
            if let Some(ref mut player) = *guard {
                let channels = player.track_info.channels.max(1);
                if channels == 1 {
                    read_samples = player.pop_samples(&mut self.scratch_f64[..num_frames]);
                    for i in (0..read_samples).rev() {
                        let s = self.scratch_f64[i];
                        self.scratch_f64[i * 2] = s;
                        self.scratch_f64[i * 2 + 1] = s;
                    }
                    read_samples *= 2;
                } else {
                    read_samples = player.pop_samples(&mut self.scratch_f64[..needed_samples]);
                }
            }
        }

        let frames_read = read_samples / 2;

        for i in 0..frames_read {
            let raw_l = self.scratch_f64[i * 2];
            let raw_r = self.scratch_f64[i * 2 + 1];
            let (eq_l, eq_r) = self.eq.process_frame(raw_l, raw_r);
            let left_64 = (eq_l * gain).clamp(-1.0, 1.0);
            let right_64 = (eq_r * gain).clamp(-1.0, 1.0);
            audio_data[i] = (left_64 as f32, right_64 as f32);
        }

        for frame in audio_data.iter_mut().skip(frames_read) {
            *frame = (0.0, 0.0);
        }

        if frames_read > 0 {
            self.state
                .frames_played
                .fetch_add(frames_read as u64, Ordering::Relaxed);
        }

        DataCallbackResult::Continue
    }
}

pub struct OboeEngine {
    stream: AudioStreamAsync<Output, AuraOboeCallback>,
    pub sample_rate: i32,
}

fn open_stream_with_mode(
    state: &Arc<PlaybackState>,
    target_rate: i32,
    sharing_mode: SharingMode,
    mode_label: &str,
) -> Result<AudioStreamAsync<Output, AuraOboeCallback>, String> {
    let initial_sr = target_rate.max(1) as u32;
    state.eq_params.set_sample_rate(initial_sr);
    let eq_proc = BiquadEq5Processor::new(Arc::clone(&state.eq_params), initial_sr);

    let callback = AuraOboeCallback {
        state: Arc::clone(state),
        eq: eq_proc,
        scratch_f64: vec![0.0; 4096],
    };

    AudioStreamBuilder::default()
        .set_performance_mode(PerformanceMode::LowLatency)
        .set_sharing_mode(sharing_mode)
        .set_format::<f32>()
        .set_channel_count::<Stereo>()
        .set_sample_rate(target_rate)
        .set_callback(callback)
        .open_stream()
        .map_err(|e| format!("Error abriendo stream Oboe en modo {mode_label}: {e:?}"))
}

fn open_stream_compatible(
    state: &Arc<PlaybackState>,
) -> Result<AudioStreamAsync<Output, AuraOboeCallback>, String> {
    let initial_sr = DefaultStreamValues::get_sample_rate().max(44_100) as u32;
    state.eq_params.set_sample_rate(initial_sr);
    let eq_proc = BiquadEq5Processor::new(Arc::clone(&state.eq_params), initial_sr);

    let callback = AuraOboeCallback {
        state: Arc::clone(state),
        eq: eq_proc,
        scratch_f64: vec![0.0; 4096],
    };

    AudioStreamBuilder::default()
        .set_sharing_mode(SharingMode::Shared)
        .set_format::<f32>()
        .set_channel_count::<Stereo>()
        .set_callback(callback)
        .open_stream()
        .map_err(|e| format!("Error abriendo stream Oboe en modo compatible: {e:?}"))
}

impl OboeEngine {
    pub fn start(state: Arc<PlaybackState>, preferred_sample_rate: Option<i32>) -> Result<Self, String> {
        let target_rate = preferred_sample_rate
            .filter(|&r| r > 0)
            .unwrap_or_else(|| DefaultStreamValues::get_sample_rate().max(48_000));

        let mut stream = match open_stream_with_mode(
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
            sample_rate: actual_rate,
        })
    }

    pub fn stop(&mut self) {
        let _ = self.stream.stop();
    }
}
