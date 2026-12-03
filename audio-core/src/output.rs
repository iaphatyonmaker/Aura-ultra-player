use std::sync::{
    atomic::{AtomicBool, AtomicU64, Ordering},
    Arc, Mutex,
};

use oboe::{
    AudioOutputCallback, AudioOutputStream, AudioOutputStreamSafe, AudioStream, AudioStreamAsync,
    AudioStreamBase, AudioStreamBuilder, DataCallbackResult, DefaultStreamValues, Output,
    PerformanceMode, SharingMode, Stereo,
};

use crate::decoder::SymphoniaRingPlayer;

/// Estado compartido entre el hilo de control (JNI) y el callback en tiempo real de Oboe.
pub struct PlaybackState {
    pub player: Mutex<Option<SymphoniaRingPlayer>>,
    pub is_playing: AtomicBool,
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
    scratch_f64: Vec<f64>,
}

impl AudioOutputCallback for AuraOboeCallback {
    type FrameType = (f32, Stereo);

    fn on_audio_ready(
        &mut self,
        _stream: &mut dyn AudioOutputStreamSafe,
        audio_data: &mut [(f32, f32)],
    ) -> DataCallbackResult {
        // Si está en pausa, entregamos silencio limpio sin consumir el ring buffer.
        if !self.state.is_playing.load(Ordering::Relaxed) {
            for frame in audio_data.iter_mut() {
                *frame = (0.0, 0.0);
            }
            return DataCallbackResult::Continue;
        }

        let num_frames = audio_data.len();
        let needed_samples = num_frames * 2; // Estéreo interleaved (L, R)

        if self.scratch_f64.len() < needed_samples {
            self.scratch_f64.resize(needed_samples, 0.0);
        }

        let gain = self.state.get_gain();
        let mut read_samples = 0;

        // try_lock evita bloqueos de prioridad en el hilo de tiempo real de audio.
        if let Ok(mut guard) = self.state.player.try_lock() {
            if let Some(ref mut player) = *guard {
                let channels = player.track_info.channels.max(1);
                if channels == 1 {
                    // Si la pista es mono, leemos num_frames y duplicamos a L/R.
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

        // Procesamiento DSP en 64 bits (f64) antes de bajar a f32 para el DAC de Android.
        for i in 0..frames_read {
            let left_64 = (self.scratch_f64[i * 2] * gain).clamp(-1.0, 1.0);
            let right_64 = (self.scratch_f64[i * 2 + 1] * gain).clamp(-1.0, 1.0);
            audio_data[i] = (left_64 as f32, right_64 as f32);
        }

        // Rellenar con silencio el resto si hubo underrun o terminó la pista.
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

impl OboeEngine {
    /// Abre e inicia el stream de salida de baja latencia de Android (AAudio / OpenSL ES).
    pub fn start(state: Arc<PlaybackState>, preferred_sample_rate: Option<i32>) -> Result<Self, String> {
        let target_rate = preferred_sample_rate
            .filter(|&r| r > 0)
            .unwrap_or_else(|| DefaultStreamValues::get_sample_rate().max(48_000));

        let callback = AuraOboeCallback {
            state,
            scratch_f64: vec![0.0; 4096],
        };

        let mut stream = AudioStreamBuilder::default()
            .set_performance_mode(PerformanceMode::LowLatency)
            .set_sharing_mode(SharingMode::Shared)
            .set_format::<f32>()
            .set_channel_count::<Stereo>()
            .set_sample_rate(target_rate)
            .set_callback(callback)
            .open_stream()
            .map_err(|e| format!("Error abriendo stream Oboe: {e:?}"))?;

        let actual_rate = stream.get_sample_rate();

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
