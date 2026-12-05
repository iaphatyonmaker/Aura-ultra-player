use std::fs::File;
use std::path::Path;
use std::sync::{
    atomic::{AtomicBool, AtomicU64, Ordering},
    Arc,
};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use ringbuf::traits::{Consumer, Observer, Producer, Split};
use ringbuf::{HeapCons, HeapRb};
use symphonia::core::audio::{AudioBuffer, AudioBufferRef, Signal};
use symphonia::core::codecs::{DecoderOptions, CODEC_TYPE_NULL};
use symphonia::core::conv::FromSample;
use symphonia::core::errors::Error as SymphoniaError;
use symphonia::core::formats::{FormatOptions, SeekMode, SeekTo};
use symphonia::core::io::MediaSourceStream;
use symphonia::core::meta::MetadataOptions;
use symphonia::core::probe::Hint;
use symphonia::core::sample::Sample;
use symphonia::core::units::Time;
use symphonia::default::{get_codecs, get_probe};

const NO_SEEK_SENTINEL: u64 = u64::MAX;

#[derive(Debug, Clone)]
pub struct TrackInfo {
    pub sample_rate: u32,
    pub channels: usize,
    pub duration_seconds: f64,
    pub bits_per_sample: u32,
    pub codec_name: String,
}

pub struct SymphoniaRingPlayer {
    consumer: HeapCons<f64>,
    stop_flag: Arc<AtomicBool>,
    seek_target_bits: Arc<AtomicU64>,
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

        let duration_seconds = match (track.codec_params.n_frames, track.codec_params.time_base) {
            (Some(frames), Some(tb)) => {
                let t = tb.calc_time(frames);
                t.seconds as f64 + t.frac
            }
            (Some(frames), None) if sample_rate > 0 => frames as f64 / sample_rate as f64,
            _ => 0.0,
        };

        let bits_per_sample = track.codec_params.bits_per_sample.unwrap_or(0) as u32;

        let codec = track.codec_params.codec;
        let pcm_types = [
            symphonia::core::codecs::CODEC_TYPE_PCM_S8,
            symphonia::core::codecs::CODEC_TYPE_PCM_U8,
            symphonia::core::codecs::CODEC_TYPE_PCM_S16LE,
            symphonia::core::codecs::CODEC_TYPE_PCM_S16BE,
            symphonia::core::codecs::CODEC_TYPE_PCM_S24LE,
            symphonia::core::codecs::CODEC_TYPE_PCM_S24BE,
            symphonia::core::codecs::CODEC_TYPE_PCM_S32LE,
            symphonia::core::codecs::CODEC_TYPE_PCM_S32BE,
            symphonia::core::codecs::CODEC_TYPE_PCM_F32LE,
            symphonia::core::codecs::CODEC_TYPE_PCM_F64LE,
        ];
        let codec_name = if codec == symphonia::core::codecs::CODEC_TYPE_FLAC {
            "FLAC"
        } else if codec == symphonia::core::codecs::CODEC_TYPE_ALAC {
            "ALAC"
        } else if codec == symphonia::core::codecs::CODEC_TYPE_MP3 {
            "MP3"
        } else if codec == symphonia::core::codecs::CODEC_TYPE_AAC {
            "AAC"
        } else if codec == symphonia::core::codecs::CODEC_TYPE_VORBIS {
            "VORBIS"
        } else if codec == symphonia::core::codecs::CODEC_TYPE_OPUS {
            "OPUS"
        } else if pcm_types.contains(&codec) {
            "PCM"
        } else {
            "AUDIO"
        }
        .to_string();

        let mut decoder = get_codecs()
            .make(&track.codec_params, &DecoderOptions::default())
            .map_err(|e| format!("Error creando decodificador Symphonia: {e}"))?;

        let rb = HeapRb::<f64>::new(ring_capacity_samples.max(8192));
        let (mut producer, consumer) = Split::split(rb);
        let stop_flag = Arc::new(AtomicBool::new(false));
        let seek_target_bits = Arc::new(AtomicU64::new(NO_SEEK_SENTINEL));

        let thread_stop = Arc::clone(&stop_flag);
        let thread_seek = Arc::clone(&seek_target_bits);

        let worker = thread::spawn(move || {
            let mut interleaved_f64: Vec<f64> = Vec::with_capacity(8192);
            let fade_frames = ((sample_rate as f64) * 0.01).round() as usize;
            let mut fade_applied: usize = 0;

            while !thread_stop.load(Ordering::Relaxed) {
                let req_bits = thread_seek.swap(NO_SEEK_SENTINEL, Ordering::AcqRel);
                if req_bits != NO_SEEK_SENTINEL {
                    let target_secs = f64::from_bits(req_bits).max(0.0);
                    let secs_whole = target_secs.trunc() as u64;
                    let frac = target_secs.fract();
                    let seek_time = Time::new(secs_whole, frac);

                    if format_reader
                        .seek(
                            SeekMode::Accurate,
                            SeekTo::Time {
                                time: seek_time,
                                track_id: Some(track_id),
                            },
                        )
                        .is_ok()
                    {
                        decoder.reset();
                        fade_applied = 0;
                    }
                }

                let packet = match format_reader.next_packet() {
                    Ok(pkt) => pkt,
                    Err(SymphoniaError::IoError(ref err))
                        if err.kind() == std::io::ErrorKind::UnexpectedEof =>
                    {
                        thread::sleep(Duration::from_millis(100));
                        continue;
                    }
                    Err(SymphoniaError::ResetRequired) => {
                        decoder.reset();
                        continue;
                    }
                    Err(_) => {
                        thread::sleep(Duration::from_millis(20));
                        continue;
                    }
                };

                if packet.track_id() != track_id {
                    continue;
                }

                let decoded = match decoder.decode(&packet) {
                    Ok(buf) => buf,
                    Err(SymphoniaError::DecodeError(_)) => continue,
                    Err(SymphoniaError::IoError(_)) => continue,
                    Err(_) => continue,
                };

                interleaved_f64.clear();
                append_audio_buffer_f64(&decoded, &mut interleaved_f64);

                if fade_applied < fade_frames {
                    let frame_channels = channels.max(1);
                    let packet_frames = interleaved_f64.len() / frame_channels;
                    for frame in 0..packet_frames {
                        let idx = fade_applied + frame;
                        if idx >= fade_frames {
                            break;
                        }
                        let g = idx as f64 / fade_frames as f64;
                        for ch in 0..frame_channels {
                            interleaved_f64[frame * frame_channels + ch] *= g;
                        }
                    }
                    fade_applied += packet_frames;
                }

                let mut offset = 0;
                while offset < interleaved_f64.len() && !thread_stop.load(Ordering::Relaxed) {
                    if thread_seek.load(Ordering::Acquire) != NO_SEEK_SENTINEL {
                        break;
                    }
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
            seek_target_bits,
            worker: Some(worker),
            track_info: TrackInfo {
                sample_rate,
                channels,
                duration_seconds,
                bits_per_sample,
                codec_name,
            },
        })
    }

    /// Solicita saltar a un segundo específico y vacía las muestras pendientes del buffer.
    pub fn seek_to_seconds(&mut self, seconds: f64) {
        self.seek_target_bits
            .store(seconds.max(0.0).to_bits(), Ordering::Release);
        let available = self.consumer.occupied_len();
        if available > 0 {
            self.consumer.skip(available);
        }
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
