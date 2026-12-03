pub mod dsp;

use dsp::DspChain64;
use jni::objects::JClass;
use jni::sys::{jboolean, jdouble, jint, JNI_TRUE};
use jni::JNIEnv;
use ringbuf::traits::{Consumer, Producer, Split};
use ringbuf::HeapRb;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

const RING_BUFFER_CAPACITY: usize = 65_536;

pub struct EngineState {
    pub is_playing: AtomicBool,
}

pub struct AuraEngine {
    pub state: Arc<EngineState>,
    pub dsp: DspChain64,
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
            _producer: producer,
            consumer,
        }
    }

    pub fn render_audio(&mut self, output: &mut [f32]) {
        if !self.state.is_playing.load(Ordering::Acquire) {
            output.fill(0.0);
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

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeInit(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    android_logger::init_once(
        android_logger::Config::default().with_max_level(log::LevelFilter::Info),
    );
    log::info!("Aura Ultra Audio Core + DSP HQ-64 inicializados");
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
