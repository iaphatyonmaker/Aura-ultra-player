pub mod decoder;
pub mod dsp;

use decoder::SymphoniaRingPlayer;
use dsp::DspChain64;
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jdouble, jint, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use ringbuf::traits::{Consumer, Split};
use ringbuf::HeapRb;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

const RING_BUFFER_CAPACITY: usize = 65_536;

pub struct EngineState {
    pub is_playing: AtomicBool,
}

pub struct AuraEngine {
    pub state: Arc<EngineState>,
    pub dsp: DspChain64,
    pub player: Option<SymphoniaRingPlayer>,
    _producer: ringbuf::HeapProd<f64>,
    consumer: ringbuf::HeapCons<f64>,
}

impl AuraEngine {
    pub fn new(sample_rate: f64) -> Self {
        let rb = HeapRb::<f64>::new(RING_BUFFER_CAPACITY);
        let (producer, consumer) = rb.split();

        Self {
            state: Arc::new(EngineState {
                is_playing: AtomicBool::new(false),
            }),
            dsp: DspChain64::new(sample_rate),
            player: None,
            _producer: producer,
            consumer,
        }
    }

    pub fn load_file(&mut self, path: &str) -> Result<(u32, usize), String> {
        let player = SymphoniaRingPlayer::open_file(path, RING_BUFFER_CAPACITY)?;
        let info = player.track_info;
        self.dsp = DspChain64::new(info.sample_rate as f64);
        self.player = Some(player);
        self.state.is_playing.store(true, Ordering::Release);
        Ok((info.sample_rate, info.channels))
    }

    pub fn render_audio(&mut self, output: &mut [f32]) {
        if !self.state.is_playing.load(Ordering::Acquire) {
            output.fill(0.0);
            return;
        }

        if let Some(player) = self.player.as_mut() {
            let mut decoded = vec![0.0_f64; output.len()];
            let read = player.pop_samples(&mut decoded);
            let mut idx = 0;

            for frame in output.chunks_exact_mut(2) {
                let l = if idx < read { decoded[idx] } else { 0.0 };
                let r = if idx + 1 < read { decoded[idx + 1] } else { l };
                idx += 2;

                let (out_l, out_r) = self.dsp.process_stereo(l, r);
                frame[0] = out_l;
                frame[1] = out_r;
            }
            return;
        }

        for frame in output.chunks_exact_mut(2) {
            let l = self.consumer.try_pop().unwrap_or(0.0);
            let r = self.consumer.try_pop().unwrap_or(0.0);
            let (out_l, out_r) = self.dsp.process_stereo(l, r);
            frame[0] = out_l;
            frame[1] = out_r;
        }
    }
}

static GLOBAL_ENGINE: OnceLock<Mutex<AuraEngine>> = OnceLock::new();

fn engine() -> &'static Mutex<AuraEngine> {
    GLOBAL_ENGINE.get_or_init(|| Mutex::new(AuraEngine::new(48_000.0)))
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeInit(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    android_logger::init_once(
        android_logger::Config::default().with_max_level(log::LevelFilter::Info),
    );
    let _ = engine();
    log::info!("Aura Ultra Audio Core + Symphonia + DSP HQ-64 inicializados");
    JNI_TRUE
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeGetPrecisionBits(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    64
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeTestDspGain(
    _env: JNIEnv,
    _class: JClass,
    sample: jdouble,
    gain: jdouble,
) -> jdouble {
    (sample * gain).clamp(-1.0, 1.0)
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeLoadFile(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
) -> jboolean {
    let Ok(path_str) = env.get_string(&path) else {
        return JNI_FALSE;
    };
    let path_rust: String = path_str.into();

    let Ok(mut guard) = engine().lock() else {
        return JNI_FALSE;
    };

    match guard.load_file(&path_rust) {
        Ok((sr, ch)) => {
            log::info!("Archivo cargado en Symphonia: {} ({} Hz, {} ch)", path_rust, sr, ch);
            JNI_TRUE
        }
        Err(err) => {
            log::error!("Error cargando archivo {}: {}", path_rust, err);
            JNI_FALSE
        }
    }
}
