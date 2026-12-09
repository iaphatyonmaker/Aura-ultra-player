use std::fs::File;
use std::path::Path;
use std::sync::{
    atomic::{AtomicBool, AtomicU64, Ordering},
    Arc, Mutex,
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
use symphonia::core::meta::{MetadataOptions, StandardTagKey, Tag, Value};
use symphonia::core::probe::Hint;
use symphonia::core::sample::Sample;
use symphonia::core::units::Time;
use symphonia::default::{get_codecs, get_probe};

const NO_SEEK_SENTINEL: u64 = u64::MAX;

fn find_lyrics_tag(tags: &[Tag]) -> Option<String> {
    tags.iter().find_map(|tag| {
        let key = tag.key.to_ascii_lowercase();
        if tag.std_key.as_ref() != Some(&StandardTagKey::Lyrics)
            && !matches!(
                key.as_str(),
                "lyrics" | "unsyncedlyrics" | "uslt" | "sylt" | "©lyr" | "lyr"
            )
        {
            return None;
        }
        match &tag.value {
            Value::String(value) => {
                let value = value.trim();
                (!value.is_empty()).then(|| value.to_string())
            }
            _ => None,
        }
    })
}

fn parse_replaygain_number(value: &str) -> Option<f64> {
    value
        .trim()
        .split_whitespace()
        .next()?
        .parse::<f64>()
        .ok()
        .filter(|number| number.is_finite())
}

fn read_replaygain_tags(tags: &[Tag], replay_gain: &mut ReplayGainMetadata) {
    for tag in tags {
        let key = tag
            .key
            .rsplit(':')
            .next()
            .unwrap_or(&tag.key)
            .trim()
            .to_ascii_lowercase()
            .replace('-', "_");
        let Value::String(value) = &tag.value else {
            continue;
        };
        let Some(number) = parse_replaygain_number(value) else {
            continue;
        };
        match key.as_str() {
            "replaygain_track_gain" => replay_gain.track_gain_db = Some(number),
            "replaygain_track_peak" => replay_gain.track_peak = Some(number),
            "replaygain_album_gain" => replay_gain.album_gain_db = Some(number),
            "replaygain_album_peak" => replay_gain.album_peak = Some(number),
            _ => {}
        }
    }
}

pub fn extract_lyrics<P: AsRef<Path>>(path: P) -> Result<Option<String>, String> {
    let path_ref = path.as_ref();
    let file = File::open(path_ref).map_err(|error| format!("Error abriendo archivo: {error}"))?;
    let mut hint = Hint::new();
    if let Some(ext) = path_ref.extension().and_then(|ext| ext.to_str()) {
        hint.with_extension(ext);
    }

    let source = MediaSourceStream::new(Box::new(file), Default::default());
    let mut probed = get_probe()
        .format(
            &hint,
            source,
            &FormatOptions::default(),
            &MetadataOptions::default(),
        )
        .map_err(|error| format!("Error al sondear contenedor: {error}"))?;

    if let Some(metadata) = probed.metadata.get() {
        if let Some(lyrics) = metadata
            .current()
            .and_then(|revision| find_lyrics_tag(revision.tags()))
        {
            return Ok(Some(lyrics));
        }
    }

    let mut format_reader = probed.format;
    let metadata = format_reader.metadata();
    Ok(metadata
        .current()
        .and_then(|revision| find_lyrics_tag(revision.tags())))
}

#[derive(Debug, Clone)]
pub struct TrackInfo {
    pub sample_rate: u32,
    pub channels: usize,
    pub channel_order: Vec<u32>,
    pub duration_seconds: f64,
    pub bits_per_sample: u32,
    pub codec_name: String,
    pub replay_gain: ReplayGainMetadata,
}

#[derive(Debug, Clone, Copy, Default)]
pub struct ReplayGainMetadata {
    pub track_gain_db: Option<f64>,
    pub track_peak: Option<f64>,
    pub album_gain_db: Option<f64>,
    pub album_peak: Option<f64>,
}

impl ReplayGainMetadata {
    pub fn linear_gain(&self, mode: u32) -> f64 {
        let (gain_db, peak) = match mode {
            1 => (self.track_gain_db, self.track_peak),
            2 => (
                self.album_gain_db.or(self.track_gain_db),
                self.album_peak.or(self.track_peak),
            ),
            _ => return 1.0,
        };
        let Some(gain_db) = gain_db.filter(|gain| gain.is_finite()) else {
            return 1.0;
        };
        let gain = 10.0_f64.powf(gain_db.clamp(-60.0, 24.0) / 20.0);
        peak.filter(|value| value.is_finite() && *value > 0.0)
            .map(|value| gain.min(1.0 / value))
            .unwrap_or(gain)
    }
}

#[cfg(test)]
mod replay_gain_tests {
    use super::*;

    #[test]
    fn parses_replaygain_tags_with_id3_prefix_and_db_suffix() {
        let tags = [
            Tag {
                key: "TXXX:REPLAYGAIN_TRACK_GAIN".to_string(),
                value: Value::String("-7.25 dB".to_string()),
                std_key: None,
            },
            Tag {
                key: "replaygain_track_peak".to_string(),
                value: Value::String("0.8".to_string()),
                std_key: None,
            },
            Tag {
                key: "REPLAYGAIN_ALBUM_GAIN".to_string(),
                value: Value::String("-5.0 dB".to_string()),
                std_key: None,
            },
        ];
        let mut metadata = ReplayGainMetadata::default();
        read_replaygain_tags(&tags, &mut metadata);

        assert_eq!(metadata.track_gain_db, Some(-7.25));
        assert_eq!(metadata.track_peak, Some(0.8));
        assert_eq!(metadata.album_gain_db, Some(-5.0));
    }

    #[test]
    fn replaygain_numbers_reject_non_finite_values() {
        assert_eq!(parse_replaygain_number("3.5 dB"), Some(3.5));
        assert_eq!(parse_replaygain_number("NaN dB"), None);
        assert_eq!(parse_replaygain_number(""), None);
    }

    #[test]
    fn selected_replaygain_mode_applies_static_gain_with_peak_ceiling() {
        let metadata = ReplayGainMetadata {
            track_gain_db: Some(6.0),
            track_peak: Some(0.8),
            album_gain_db: Some(-3.0),
            album_peak: Some(0.5),
        };

        assert_eq!(metadata.linear_gain(0), 1.0);
        assert!((metadata.linear_gain(1) - 1.25).abs() < 1e-12);
        assert!((metadata.linear_gain(2) - 10.0_f64.powf(-3.0 / 20.0)).abs() < 1e-12);
        assert_eq!(ReplayGainMetadata::default().linear_gain(1), 1.0);
    }
}

#[derive(Debug, Clone)]
pub struct AudioFileInspection {
    pub sample_rate: u32,
    pub bits_per_sample: u32,
    pub codec_name: String,
    pub damaged: bool,
    pub lossy_in_lossless_extension: bool,
    pub padded_16_bit_high_res: bool,
}

pub fn inspect_file<P: AsRef<Path>>(path: P) -> Result<AudioFileInspection, String> {
    const MAX_PRECISION_SAMPLES: usize = 262_144;
    const MAX_CONSECUTIVE_DECODE_ERRORS: usize = 8;

    let path_ref = path.as_ref();
    let file = File::open(path_ref).map_err(|error| format!("Error abriendo archivo: {error}"))?;
    let mut hint = Hint::new();
    if let Some(ext) = path_ref.extension().and_then(|ext| ext.to_str()) {
        hint.with_extension(ext);
    }

    let source = MediaSourceStream::new(Box::new(file), Default::default());
    let probed = get_probe()
        .format(
            &hint,
            source,
            &FormatOptions::default(),
            &MetadataOptions::default(),
        )
        .map_err(|error| format!("Error al sondear contenedor: {error}"))?;
    let mut format_reader = probed.format;
    let track = format_reader
        .tracks()
        .iter()
        .find(|track| track.codec_params.codec != CODEC_TYPE_NULL)
        .ok_or_else(|| "No se encontró ninguna pista de audio válida".to_string())?;
    let track_id = track.id;
    let codec_params = track.codec_params.clone();
    let sample_rate = codec_params
        .sample_rate
        .ok_or_else(|| "Sample rate desconocido".to_string())?;
    let bits_per_sample = codec_params.bits_per_sample.unwrap_or(0) as u32;
    let codec = codec_params.codec;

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
        .make(&codec_params, &DecoderOptions::default())
        .map_err(|error| format!("Formato no compatible: {error}"))?;

    let mut damaged = false;
    let mut decoded_packets = 0usize;
    let mut decoded_frames = 0u64;
    let mut consecutive_decode_errors = 0usize;
    let mut precision_samples_seen = 0usize;
    let mut precision_samples = 0usize;
    let mut samples_aligned_to_16_bit = 0usize;
    let mut decoded_samples = Vec::new();

    loop {
        let packet = match format_reader.next_packet() {
            Ok(packet) => packet,
            Err(SymphoniaError::IoError(ref error))
                if error.kind() == std::io::ErrorKind::UnexpectedEof =>
            {
                break;
            }
            Err(SymphoniaError::ResetRequired) => {
                decoder.reset();
                continue;
            }
            Err(error) => {
                log::warn!("Aura scanner: error leyendo archivo de audio: {error}");
                damaged = true;
                break;
            }
        };
        if packet.track_id() != track_id {
            continue;
        }

        let decoded = match decoder.decode(&packet) {
            Ok(decoded) => {
                consecutive_decode_errors = 0;
                decoded
            }
            Err(SymphoniaError::DecodeError(error)) => {
                consecutive_decode_errors += 1;
                if consecutive_decode_errors >= MAX_CONSECUTIVE_DECODE_ERRORS {
                    log::warn!("Aura scanner: errores de decodificación consecutivos: {error}");
                    damaged = true;
                    break;
                }
                continue;
            }
            Err(error) => {
                log::warn!("Aura scanner: error decodificando archivo de audio: {error}");
                damaged = true;
                break;
            }
        };

        decoded_packets += 1;
        decoded_frames = decoded_frames.saturating_add(decoded.frames() as u64);
        if sample_rate >= 88_200
            && bits_per_sample >= 24
            && precision_samples_seen < MAX_PRECISION_SAMPLES
        {
            decoded_samples.clear();
            append_audio_buffer_f64(&decoded, &mut decoded_samples);
            for sample in decoded_samples
                .iter()
                .take(MAX_PRECISION_SAMPLES - precision_samples_seen)
            {
                precision_samples_seen += 1;
                if sample.abs() < 0.001 {
                    continue;
                }
                precision_samples += 1;
                let scaled = *sample * 32_768.0;
                if (scaled - scaled.round()).abs() <= 0.000_001 {
                    samples_aligned_to_16_bit += 1;
                }
            }
        }
    }

    if decoded_packets == 0 {
        damaged = true;
    }
    if let Some(expected_frames) = codec_params.n_frames {
        let acceptable_gap = (sample_rate as u64 / 2).max(2_048);
        if expected_frames > decoded_frames.saturating_add(acceptable_gap) {
            damaged = true;
        }
    }

    let extension = path_ref
        .extension()
        .and_then(|extension| extension.to_str())
        .unwrap_or_default()
        .to_ascii_lowercase();
    let lossy_in_lossless_extension =
        matches!(codec_name.as_str(), "MP3" | "AAC" | "VORBIS" | "OPUS")
            && matches!(extension.as_str(), "flac" | "wav" | "aiff" | "alac");
    let padded_16_bit_high_res = precision_samples >= 1_024
        && samples_aligned_to_16_bit as f64 / precision_samples as f64 >= 0.999;

    Ok(AudioFileInspection {
        sample_rate,
        bits_per_sample,
        codec_name,
        damaged,
        lossy_in_lossless_extension,
        padded_16_bit_high_res,
    })
}

pub struct SymphoniaRingPlayer {
    consumer: HeapCons<f64>,
    stop_flag: Arc<AtomicBool>,
    seek_target_bits: Arc<AtomicU64>,
    decoder_eof: Arc<AtomicBool>,
    decoder_error: Arc<Mutex<Option<String>>>,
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
        let mut probed = get_probe()
            .format(
                &hint,
                mss,
                &FormatOptions::default(),
                &MetadataOptions::default(),
            )
            .map_err(|e| format!("Error al sondear contenedor: {e}"))?;

        let mut replay_gain = ReplayGainMetadata::default();
        if let Some(metadata) = probed.metadata.get() {
            if let Some(revision) = metadata.current() {
                read_replaygain_tags(revision.tags(), &mut replay_gain);
            }
        }
        let mut format_reader = probed.format;
        if let Some(revision) = format_reader.metadata().current() {
            read_replaygain_tags(revision.tags(), &mut replay_gain);
        }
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
        let channel_mask = track
            .codec_params
            .channels
            .map(|channels| channels.bits())
            .unwrap_or(0);
        let mut channel_order: Vec<u32> = (0..u32::BITS)
            .filter_map(|bit| {
                let channel = 1u32 << bit;
                (channel_mask & channel != 0).then_some(channel)
            })
            .collect();
        if channel_order.len() != channels {
            channel_order.clear();
        }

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
        let decoder_eof = Arc::new(AtomicBool::new(false));
        let decoder_error = Arc::new(Mutex::new(None));

        let thread_stop = Arc::clone(&stop_flag);
        let thread_seek = Arc::clone(&seek_target_bits);
        let thread_eof = Arc::clone(&decoder_eof);
        let thread_error = Arc::clone(&decoder_error);

        let worker = thread::spawn(move || {
            let mut interleaved_f64: Vec<f64> = Vec::with_capacity(8192);
            let fade_frames = ((sample_rate as f64) * 0.01).round() as usize;
            let mut fade_applied: usize = 0;
            let mut consecutive_decode_errors = 0;

            while !thread_stop.load(Ordering::Relaxed) {
                let req_bits = thread_seek.swap(NO_SEEK_SENTINEL, Ordering::AcqRel);
                if req_bits != NO_SEEK_SENTINEL {
                    let target_secs = f64::from_bits(req_bits).max(0.0);
                    let secs_whole = target_secs.trunc() as u64;
                    let frac = target_secs.fract();
                    let seek_time = Time::new(secs_whole, frac);

                    match format_reader
                        .seek(
                            SeekMode::Accurate,
                            SeekTo::Time {
                                time: seek_time,
                                track_id: Some(track_id),
                            },
                        ) {
                        Ok(_) => {
                            decoder.reset();
                            fade_applied = 0;
                            consecutive_decode_errors = 0;
                            thread_eof.store(false, Ordering::Release);
                            if let Ok(mut error) = thread_error.lock() {
                                *error = None;
                            }
                        }
                        Err(error) => {
                            report_decode_error(
                                &thread_error,
                                &thread_eof,
                                format!("Error buscando en la pista: {error}"),
                            );
                            break;
                        }
                    }
                }

                let packet = match format_reader.next_packet() {
                    Ok(pkt) => pkt,
                    Err(SymphoniaError::IoError(ref err))
                        if err.kind() == std::io::ErrorKind::UnexpectedEof =>
                    {
                        thread_eof.store(true, Ordering::Release);
                        thread::sleep(Duration::from_millis(100));
                        continue;
                    }
                    Err(SymphoniaError::ResetRequired) => {
                        decoder.reset();
                        continue;
                    }
                    Err(error) => {
                        report_decode_error(
                            &thread_error,
                            &thread_eof,
                            format!("Error leyendo la pista: {error}"),
                        );
                        break;
                    }
                };

                if packet.track_id() != track_id {
                    continue;
                }

                let decoded = match decoder.decode(&packet) {
                    Ok(buf) => {
                        consecutive_decode_errors = 0;
                        buf
                    }
                    Err(SymphoniaError::DecodeError(error)) => {
                        consecutive_decode_errors += 1;
                        if consecutive_decode_errors >= 8 {
                            report_decode_error(
                                &thread_error,
                                &thread_eof,
                                format!("No se pudo decodificar la pista: {error}"),
                            );
                            break;
                        }
                        continue;
                    }
                    Err(error) => {
                        report_decode_error(
                            &thread_error,
                            &thread_eof,
                            format!("Error decodificando la pista: {error}"),
                        );
                        break;
                    }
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
            decoder_eof,
            decoder_error,
            worker: Some(worker),
            track_info: TrackInfo {
                sample_rate,
                channels,
                channel_order,
                duration_seconds,
                bits_per_sample,
                codec_name,
                replay_gain,
            },
        })
    }

    /// Solicita saltar a un segundo específico y vacía las muestras pendientes del buffer.
    pub fn seek_to_seconds(&mut self, seconds: f64) {
        self.seek_target_bits
            .store(seconds.max(0.0).to_bits(), Ordering::Release);
        self.decoder_eof.store(false, Ordering::Release);
        let available = self.consumer.occupied_len();
        if available > 0 {
            self.consumer.skip(available);
        }
    }

    /// Extrae muestras f64 para alimentar tu cadena DSP.
    pub fn pop_samples(&mut self, out: &mut [f64]) -> usize {
        self.consumer.pop_slice(out)
    }

    pub fn is_drained(&self) -> bool {
        self.decoder_eof.load(Ordering::Acquire) && self.consumer.occupied_len() == 0
    }

    pub fn is_preloaded(&self) -> bool {
        self.consumer.occupied_len() >= 8_192 || self.decoder_eof.load(Ordering::Acquire)
    }

    pub fn decoder_error(&self) -> Option<String> {
        self.decoder_error
            .lock()
            .ok()
            .and_then(|error| error.clone())
    }
}

fn report_decode_error(error_slot: &Mutex<Option<String>>, eof: &AtomicBool, message: String) {
    log::error!("Aura decoder: {message}");
    if let Ok(mut error) = error_slot.lock() {
        *error = Some(message);
    }
    eof.store(true, Ordering::Release);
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
