use std::fs::File;
use std::path::Path;
use std::sync::{
    atomic::{AtomicBool, Ordering},
    Arc,
};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use ringbuf::traits::{Consumer, Producer, Split};
use ringbuf::{HeapCons, HeapRb};
use symphonia::core::audio::{AudioBuffer, AudioBufferRef, Signal};
use symphonia::core::codecs::{DecoderOptions, CODEC_TYPE_NULL};
use symphonia::core::conv::FromSample;
use symphonia::core::errors::Error as SymphoniaError;
use symphonia::core::formats::FormatOptions;
use symphonia::core::io::MediaSourceStream;
use symphonia::core::meta::MetadataOptions;
use symphonia::core::probe::Hint;
use symphonia::core::sample::Sample;
use symphonia::default::{get_codecs, get_probe};

#[derive(Debug, Clone, Copy)]
pub struct TrackInfo {
    pub sample_rate: u32,
    pub channels: usize,
}

pub struct SymphoniaRingPlayer {
    consumer: HeapCons<f64>,
    stop_flag: Arc<AtomicBool>,
    worker: Option<JoinHandle<()>>,
    pub track_info: TrackInfo,
}

impl SymphoniaRingPlayer {
    /// Abre un archivo de audio (FLAC, WAV, ALAC, etc.), decodifica a f64 y llena el ring buffer.
    pub fn open_file<P: AsRef<Path>>(path: P, ring_capacity_samples: usize) -> Result<Self, String> {
        let path_ref = path.as_ref();
        let file = File::open(path_ref).map_err(|e| format!("Error abriendo archivo: {e}"))?;

        let mut hint = Hint::new();
        if let Some(ext) = path_ref.extension().and_then(|e| e.to_str()) {
            hint.with_extension(ext);
        }

        let mss = MediaSourceStream::new(Box::new(file), Default::default());
        let probed = get_probe()
            .format(
                &hint,
                mss,
                &FormatOptions::default(),
                &MetadataOptions::default(),
            )
            .map_err(|e| format!("Error al sondear contenedor: {e}"))?;

        let mut format_reader = probed.format;
        let track = format_reader
            .tracks()
            .iter()
            .find(|t| t.codec_params.codec != CODEC_TYPE_NULL)
            .ok_or_else(|| "No se encontró ninguna pista de audio válida".to_string())?;

        let track_id = track.id;
        let sample_rate = track
            .codec_params
            .sample_rate
            .ok_or_else(|| "Sample rate desconocido".to_string())?;
        let channels = track
            .codec_params
            .channels
            .map(|c| c.count())
            .unwrap_or(2)
            .max(1);

        let mut decoder = get_codecs()
            .make(&track.codec_params, &DecoderOptions::default())
            .map_err(|e| format!("Error creando decodificador Symphonia: {e}"))?;

        let rb = HeapRb::<f64>::new(ring_capacity_samples.max(8192));
        let (mut producer, consumer) = Split::split(rb);
        let stop_flag = Arc::new(AtomicBool::new(false));
        let thread_stop = Arc::clone(&stop_flag);

        let worker = thread::spawn(move || {
            let mut interleaved_f64: Vec<f64> = Vec::with_capacity(8192);

            while !thread_stop.load(Ordering::Relaxed) {
                let packet = match format_reader.next_packet() {
                    Ok(pkt) => pkt,
                    Err(SymphoniaError::IoError(ref err))
                        if err.kind() == std::io::ErrorKind::UnexpectedEof =>
                    {
                        break;
                    }
                    Err(SymphoniaError::ResetRequired) => {
                        decoder.reset();
                        continue;
                    }
                    Err(_) => break,
                };

                if packet.track_id() != track_id {
                    continue;
                }

                let decoded = match decoder.decode(&packet) {
                    Ok(buf) => buf,
                    Err(SymphoniaError::DecodeError(_)) => continue,
                    Err(SymphoniaError::IoError(_)) => break,
                    Err(_) => break,
                };

                interleaved_f64.clear();
                append_audio_buffer_f64(&decoded, &mut interleaved_f64);

                let mut offset = 0;
                while offset < interleaved_f64.len() && !thread_stop.load(Ordering::Relaxed) {
                    let pushed = producer.push_slice(&interleaved_f64[offset..]);
                    offset += pushed;
                    if pushed == 0 {
                        thread::sleep(Duration::from_millis(2));
                    }
                }
            }
        });

        Ok(Self {
            consumer,
            stop_flag,
            worker: Some(worker),
            track_info: TrackInfo {
                sample_rate,
                channels,
            },
        })
    }

    /// Extrae muestras f64 para alimentar tu cadena DSP.
    pub fn pop_samples(&mut self, out: &mut [f64]) -> usize {
        self.consumer.pop_slice(out)
    }
}

impl Drop for SymphoniaRingPlayer {
    fn drop(&mut self) {
        self.stop_flag.store(true, Ordering::Relaxed);
        if let Some(handle) = self.worker.take() {
            let _ = handle.join();
        }
    }
}

fn append_audio_buffer_f64(buf: &AudioBufferRef<'_>, out: &mut Vec<f64>) {
    match buf {
        AudioBufferRef::U8(b) => write_interleaved(b, out),
        AudioBufferRef::U16(b) => write_interleaved(b, out),
        AudioBufferRef::U24(b) => write_interleaved(b, out),
        AudioBufferRef::U32(b) => write_interleaved(b, out),
        AudioBufferRef::S8(b) => write_interleaved(b, out),
        AudioBufferRef::S16(b) => write_interleaved(b, out),
        AudioBufferRef::S24(b) => write_interleaved(b, out),
        AudioBufferRef::S32(b) => write_interleaved(b, out),
        AudioBufferRef::F32(b) => write_interleaved(b, out),
        AudioBufferRef::F64(b) => write_interleaved(b, out),
    }
}

fn write_interleaved<S>(buf: &AudioBuffer<S>, out: &mut Vec<f64>)
where
    S: Sample + Copy,
    f64: FromSample<S>,
{
    let num_frames = buf.frames();
    let num_channels = buf.spec().channels.count();
    for frame in 0..num_frames {
        for ch in 0..num_channels {
            let sample = buf.chan(ch)[frame];
            out.push(f64::from_sample(sample));
        }
    }
}
