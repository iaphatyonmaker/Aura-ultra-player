use std::fs::File;
use std::io::BufReader;
use std::path::Path;
use std::sync::{
    atomic::{AtomicBool, AtomicU64, Ordering},
    Arc, Mutex,
};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use ringbuf::traits::{Consumer, Observer, Producer, Split};
use ringbuf::{HeapCons, HeapProd, HeapRb};
use dsd_dst::Decoder as DstDecoder;
use dsd_file::{DsdReader, Sound as DsdSound};
use dsd_pcm::{BitOrder, Decimator};
use symphonia::core::audio::{AudioBuffer, AudioBufferRef, Channels, Signal};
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
    if matches!(
        path_ref.extension().and_then(|ext| ext.to_str()),
        Some(ext) if ext.eq_ignore_ascii_case("dsf") || ext.eq_ignore_ascii_case("dff")
    ) {
        let mut reader = DsdReader::new(BufReader::new(
            File::open(path_ref).map_err(|error| format!("Error abriendo archivo DSD: {error}"))?,
        ))
        .map_err(|error| format!("Error inspeccionando archivo DSD: {error}"))?;
        let sample_rate = reader.sample_rate();
        let channels = reader.channels();
        let expected_samples = reader.sample_count();
        let is_dst = reader.is_dst();
        let mut damaged = sample_rate == 0 || channels == 0 || expected_samples == 0;
        let mut dst_decoder = if is_dst {
            match DstDecoder::new(sample_rate, channels) {
                Ok(decoder) => Some(decoder),
                Err(error) => {
                    log::warn!("Aura scanner: no se pudo validar el flujo DST: {error}");
                    damaged = true;
                    None
                }
            }
        } else {
            None
        };
        let mut dst_buffer = dst_decoder
            .as_ref()
            .map(|decoder| vec![0u8; decoder.frame_bytes()])
            .unwrap_or_default();
        let mut decoded_samples = 0u64;
        let mut sound_chunks = 0usize;
        while !damaged {
            let sound = match reader.next_sound() {
                Ok(Some(sound)) => sound,
                Ok(None) => break,
                Err(error) => {
                    log::warn!("Aura scanner: flujo DSD dañado: {error}");
                    damaged = true;
                    break;
                }
            };
            sound_chunks += 1;
            match sound {
                DsdSound::Dsd(data) => {
                    decoded_samples = decoded_samples
                        .saturating_add((data.len() / channels).saturating_mul(8) as u64);
                }
                DsdSound::Dst(frame) => {
                    let Some(decoder) = dst_decoder.as_mut() else {
                        damaged = true;
                        break;
                    };
                    if let Err(error) = decoder.decode(frame, &mut dst_buffer) {
                        log::warn!("Aura scanner: cuadro DST dañado: {error}");
                        damaged = true;
                        break;
                    }
                    decoded_samples = decoded_samples
                        .saturating_add((decoder.bytes_per_channel() * 8) as u64);
                }
            }
        }
        let truncation_tolerance = if is_dst {
            (sample_rate / 75) as u64
        } else {
            8
        };
        if sound_chunks == 0
            || expected_samples > decoded_samples.saturating_add(truncation_tolerance)
        {
            damaged = true;
        }
        return Ok(AudioFileInspection {
            sample_rate,
            bits_per_sample: 1,
            codec_name: "DSD".to_string(),
            damaged,
            lossy_in_lossless_extension: false,
            padded_16_bit_high_res: false,
        });
    }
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
    segment_start_seconds: f64,
    pub track_info: TrackInfo,
}

impl SymphoniaRingPlayer {
    /// Abre un archivo de audio (FLAC, WAV, ALAC, etc.), decodifica a f64 y llena el ring buffer.
    pub fn open_file<P: AsRef<Path>>(path: P, ring_capacity_samples: usize) -> Result<Self, String> {
        Self::open_file_segment(path, ring_capacity_samples, 0.0, None)
    }

    pub fn open_file_segment<P: AsRef<Path>>(
        path: P,
        ring_capacity_samples: usize,
        segment_start_seconds: f64,
        segment_end_seconds: Option<f64>,
    ) -> Result<Self, String> {
        let path_ref = path.as_ref();
        let segment_start_seconds = if segment_start_seconds.is_finite() {
            segment_start_seconds.max(0.0)
        } else {
            return Err("El inicio del segmento no es válido".to_string());
        };
        let segment_end_seconds = match segment_end_seconds {
            Some(end) if !end.is_finite() || end <= segment_start_seconds => {
                return Err("El final del segmento no es válido".to_string());
            }
            end => end,
        };
        if matches!(
            path_ref.extension().and_then(|ext| ext.to_str()),
            Some(ext) if ext.eq_ignore_ascii_case("dsf") || ext.eq_ignore_ascii_case("dff")
        ) {
            return Self::open_dsd_file(
                path_ref,
                ring_capacity_samples,
                segment_start_seconds,
                segment_end_seconds,
            );
        }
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

        let source_duration_seconds = match (track.codec_params.n_frames, track.codec_params.time_base) {
            (Some(frames), Some(tb)) => {
                let t = tb.calc_time(frames);
                t.seconds as f64 + t.frac
            }
            (Some(frames), None) if sample_rate > 0 => frames as f64 / sample_rate as f64,
            _ => 0.0,
        };
        if source_duration_seconds > 0.0 && segment_start_seconds >= source_duration_seconds {
            return Err("El inicio del segmento supera la duración del archivo".to_string());
        }
        let segment_start_seconds = if source_duration_seconds > 0.0 {
            segment_start_seconds.min(source_duration_seconds)
        } else {
            segment_start_seconds
        };
        let segment_end_seconds = segment_end_seconds.map(|end| {
            if source_duration_seconds > 0.0 {
                end.min(source_duration_seconds)
            } else {
                end
            }
        });
        if segment_end_seconds.is_some_and(|end| end <= segment_start_seconds) {
            return Err("El segmento no contiene audio".to_string());
        }
        let duration_seconds = segment_end_seconds
            .map(|end| end - segment_start_seconds)
            .or_else(|| {
                (source_duration_seconds > 0.0)
                    .then_some(source_duration_seconds - segment_start_seconds)
            })
            .unwrap_or(0.0);
        let segment_frame_limit = (duration_seconds > 0.0)
            .then(|| (duration_seconds * sample_rate as f64).round() as u64);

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
        let initial_seek = if segment_start_seconds > 0.0 {
            segment_start_seconds.to_bits()
        } else {
            NO_SEEK_SENTINEL
        };
        let seek_target_bits = Arc::new(AtomicU64::new(initial_seek));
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
            let mut decoded_frames = 0u64;

            while !thread_stop.load(Ordering::Relaxed) {
                let req_bits = thread_seek.swap(NO_SEEK_SENTINEL, Ordering::AcqRel);
                if req_bits != NO_SEEK_SENTINEL {
                    let mut target_secs = f64::from_bits(req_bits).max(segment_start_seconds);
                    if let Some(end) = segment_end_seconds {
                        target_secs = target_secs.min(end);
                    }
                    decoded_frames = ((target_secs - segment_start_seconds) * sample_rate as f64)
                        .round() as u64;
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
                        if segment_frame_limit.is_some_and(|limit| decoded_frames >= limit) {
                            thread_eof.store(true, Ordering::Release);
                            break;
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

                let mut packet_frames = interleaved_f64.len() / channels;
                if let Some(limit) = segment_frame_limit {
                    packet_frames = packet_frames.min(limit.saturating_sub(decoded_frames) as usize);
                    interleaved_f64.truncate(packet_frames.saturating_mul(channels));
                }
                decoded_frames = decoded_frames.saturating_add(packet_frames as u64);
                let segment_finished =
                    segment_frame_limit.is_some_and(|limit| decoded_frames >= limit);
                if packet_frames == 0 && segment_finished {
                    thread_eof.store(true, Ordering::Release);
                    break;
                }

                if fade_applied < fade_frames {
                    let frame_channels = channels.max(1);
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
                if segment_finished {
                    thread_eof.store(true, Ordering::Release);
                    break;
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
            segment_start_seconds,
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

    fn open_dsd_file(
        path: &Path,
        ring_capacity_samples: usize,
        requested_start: f64,
        requested_end: Option<f64>,
    ) -> Result<Self, String> {
        let reader = DsdReader::new(BufReader::new(
            File::open(path).map_err(|error| format!("Error abriendo archivo DSD: {error}"))?,
        ))
        .map_err(|error| format!("Error leyendo la cabecera DSD: {error}"))?;
        let dsd_rate = reader.sample_rate();
        let channels = reader.channels();
        let dsd_samples = reader.sample_count();
        if dsd_rate == 0 || channels == 0 {
            return Err("El archivo DSD declara una frecuencia o canales inválidos".to_string());
        }
        let source_duration = dsd_samples as f64 / dsd_rate as f64;
        if source_duration > 0.0 && requested_start >= source_duration {
            return Err("El inicio del segmento supera la duración del archivo DSD".to_string());
        }
        let segment_start = if source_duration > 0.0 {
            requested_start.min(source_duration)
        } else {
            requested_start
        };
        let segment_end = requested_end.map(|end| {
            if source_duration > 0.0 {
                end.min(source_duration)
            } else {
                end
            }
        });
        if segment_end.is_some_and(|end| end <= segment_start) {
            return Err("El segmento DSD no contiene audio".to_string());
        }
        let duration_seconds = segment_end
            .map(|end| end - segment_start)
            .or_else(|| (source_duration > 0.0).then_some(source_duration - segment_start))
            .unwrap_or(0.0);
        let decimator = create_dsd_decimator(dsd_rate, channels)?;
        let output_rate = decimator.output_rate();
        let segment_end_frame = segment_end
            .or_else(|| (source_duration > 0.0).then_some(source_duration))
            .map(|end| (end * output_rate as f64).round() as u64);
        let dst = reader.is_dst();
        let mut dst_decoder = if dst {
            Some(
                DstDecoder::new(dsd_rate, channels)
                    .map_err(|error| format!("No se pudo inicializar el decodificador DST: {error}"))?,
            )
        } else {
            None
        };
        let mut dst_buffer = dst_decoder
            .as_ref()
            .map(|decoder| vec![0u8; decoder.frame_bytes()])
            .unwrap_or_default();

        let rb = HeapRb::<f64>::new(ring_capacity_samples.max(8192));
        let (mut producer, consumer) = Split::split(rb);
        let stop_flag = Arc::new(AtomicBool::new(false));
        let initial_seek = if segment_start > 0.0 {
            segment_start.to_bits()
        } else {
            NO_SEEK_SENTINEL
        };
        let seek_target_bits = Arc::new(AtomicU64::new(initial_seek));
        let decoder_eof = Arc::new(AtomicBool::new(false));
        let decoder_error = Arc::new(Mutex::new(None));
        let thread_stop = Arc::clone(&stop_flag);
        let thread_seek = Arc::clone(&seek_target_bits);
        let thread_eof = Arc::clone(&decoder_eof);
        let thread_error = Arc::clone(&decoder_error);
        let path = path.to_path_buf();

        let worker = thread::spawn(move || {
            let mut reader = reader;
            let mut decimator = decimator;
            let mut pcm = Vec::with_capacity(16_384);
            let mut raw_dsd = Vec::new();
            let mut absolute_output_frame = (segment_start * output_rate as f64).round() as u64;
            let mut bytes_to_skip_per_channel = 0u64;
            let mut dst_frames_to_skip = 0u64;
            let mut output_frames_to_skip = 0u64;
            let mut fade_applied = 0usize;
            let fade_frames = ((output_rate as f64) * 0.01).round() as usize;

            loop {
                if thread_stop.load(Ordering::Relaxed) {
                    break;
                }
                let seek_bits = thread_seek.swap(NO_SEEK_SENTINEL, Ordering::AcqRel);
                if seek_bits != NO_SEEK_SENTINEL {
                    let mut target = f64::from_bits(seek_bits).max(segment_start);
                    if let Some(end) = segment_end {
                        target = target.min(end);
                    }
                    reader = match File::open(&path)
                        .map(BufReader::new)
                        .map_err(|error| format!("Error reabriendo el archivo DSD: {error}"))
                        .and_then(|input| {
                            DsdReader::new(input)
                                .map_err(|error| format!("Error reiniciando la lectura DSD: {error}"))
                        }) {
                        Ok(reader) => reader,
                        Err(error) => {
                            report_decode_error(&thread_error, &thread_eof, error);
                            break;
                        }
                    };
                    decimator = match create_dsd_decimator(dsd_rate, channels) {
                        Ok(decimator) => decimator,
                        Err(error) => {
                            report_decode_error(&thread_error, &thread_eof, error);
                            break;
                        }
                    };
                    dst_decoder = if reader.is_dst() {
                        match DstDecoder::new(dsd_rate, channels) {
                            Ok(decoder) => Some(decoder),
                            Err(error) => {
                                report_decode_error(
                                    &thread_error,
                                    &thread_eof,
                                    format!("No se pudo reiniciar el decodificador DST: {error}"),
                                );
                                break;
                            }
                        }
                    } else {
                        None
                    };
                    if let Some(decoder) = &dst_decoder {
                        dst_buffer.resize(decoder.frame_bytes(), 0);
                    }
                    let target_dsd_bits = (target * dsd_rate as f64).round() as u64;
                    if reader.is_dst() {
                        dst_frames_to_skip = (target * 75.0).floor() as u64;
                        let dst_frame_output = output_rate as u64 / 75;
                        output_frames_to_skip = (target * output_rate as f64).round() as u64
                            - dst_frames_to_skip.saturating_mul(dst_frame_output);
                        bytes_to_skip_per_channel = 0;
                    } else {
                        bytes_to_skip_per_channel = target_dsd_bits / 8;
                        dst_frames_to_skip = 0;
                        output_frames_to_skip = 0;
                    }
                    absolute_output_frame = (target * output_rate as f64).round() as u64;
                    pcm.clear();
                    raw_dsd.clear();
                    fade_applied = 0;
                    thread_eof.store(false, Ordering::Release);
                    if let Ok(mut error) = thread_error.lock() {
                        *error = None;
                    }
                    if segment_end_frame.is_some_and(|end| absolute_output_frame >= end) {
                        thread_eof.store(true, Ordering::Release);
                        break;
                    }
                }

                let sound = match reader.next_sound() {
                    Ok(Some(sound)) => sound,
                    Ok(None) => {
                        pcm.clear();
                        decimator.finish(&mut pcm);
                        let remaining_frames = segment_end_frame
                            .map(|end| end.saturating_sub(absolute_output_frame) as usize)
                            .unwrap_or(usize::MAX);
                        pcm.truncate(remaining_frames.saturating_mul(channels));
                        if !push_pcm_samples(
                            &mut producer,
                            &pcm,
                            &thread_stop,
                            &thread_seek,
                        ) {
                            continue;
                        }
                        thread_eof.store(true, Ordering::Release);
                        break;
                    }
                    Err(error) => {
                        report_decode_error(
                            &thread_error,
                            &thread_eof,
                            format!("Error leyendo el flujo DSD: {error}"),
                        );
                        break;
                    }
                };

                pcm.clear();
                match sound {
                    DsdSound::Dsd(mut data) => {
                        let bytes_per_channel = data.len() / channels;
                        let skipped = bytes_to_skip_per_channel.min(bytes_per_channel as u64);
                        bytes_to_skip_per_channel -= skipped;
                        data = &data[(skipped as usize).saturating_mul(channels)..];
                        if data.is_empty() {
                            continue;
                        }
                        if let Err(error) = decimator.process_interleaved(data, &mut pcm) {
                            report_decode_error(
                                &thread_error,
                                &thread_eof,
                                format!("Error convirtiendo DSD a PCM: {error}"),
                            );
                            break;
                        }
                    }
                    DsdSound::Dst(frame) => {
                        if dst_frames_to_skip > 0 {
                            dst_frames_to_skip -= 1;
                            continue;
                        }
                        let Some(decoder) = dst_decoder.as_mut() else {
                            report_decode_error(
                                &thread_error,
                                &thread_eof,
                                "El archivo contiene DST sin indicar compresión".to_string(),
                            );
                            break;
                        };
                        if let Err(error) = decoder.decode(frame, &mut dst_buffer) {
                            report_decode_error(
                                &thread_error,
                                &thread_eof,
                                format!("Error decodificando el cuadro DST: {error}"),
                            );
                            break;
                        }
                        if let Err(error) =
                            decimator.process_interleaved(&dst_buffer, &mut pcm)
                        {
                            report_decode_error(
                                &thread_error,
                                &thread_eof,
                                format!("Error convirtiendo DST a PCM: {error}"),
                            );
                            break;
                        }
                    }
                }

                let pcm_frames = pcm.len() / channels;
                let skipped_output = output_frames_to_skip.min(pcm_frames as u64) as usize;
                output_frames_to_skip -= skipped_output as u64;
                let first_sample = skipped_output.saturating_mul(channels);
                if first_sample > 0 {
                    pcm.drain(..first_sample);
                }
                let remaining_frames = segment_end_frame
                    .map(|end| end.saturating_sub(absolute_output_frame) as usize)
                    .unwrap_or(usize::MAX);
                let output_frames = (pcm.len() / channels).min(remaining_frames);
                pcm.truncate(output_frames.saturating_mul(channels));
                if fade_applied < fade_frames {
                    for frame in 0..output_frames {
                        let gain = (fade_applied + frame) as f64 / fade_frames.max(1) as f64;
                        if fade_applied + frame >= fade_frames {
                            break;
                        }
                        for channel in 0..channels {
                            pcm[frame * channels + channel] *= gain;
                        }
                    }
                    fade_applied = fade_applied.saturating_add(output_frames);
                }
                absolute_output_frame =
                    absolute_output_frame.saturating_add(output_frames as u64);
                if !push_pcm_samples(
                    &mut producer,
                    &pcm,
                    &thread_stop,
                    &thread_seek,
                ) {
                    continue;
                }
                if segment_end_frame.is_some_and(|end| absolute_output_frame >= end) {
                    thread_eof.store(true, Ordering::Release);
                    break;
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
            segment_start_seconds: segment_start,
            track_info: TrackInfo {
                sample_rate: output_rate,
                channels,
                channel_order: dsd_channel_order(channels),
                duration_seconds,
                bits_per_sample: 1,
                codec_name: "DSD".to_string(),
                replay_gain: ReplayGainMetadata::default(),
            },
        })
    }

    /// Solicita saltar a un segundo específico y vacía las muestras pendientes del buffer.
    pub fn seek_to_seconds(&mut self, seconds: f64) {
        let local_seconds = if self.track_info.duration_seconds > 0.0 {
            seconds.clamp(0.0, self.track_info.duration_seconds)
        } else {
            seconds.max(0.0)
        };
        self.seek_target_bits
            .store((self.segment_start_seconds + local_seconds).to_bits(), Ordering::Release);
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

fn create_dsd_decimator(dsd_rate: u32, channels: usize) -> Result<Decimator, String> {
    Decimator::new(dsd_rate, channels)
        .map(|decimator| decimator.with_bit_order(BitOrder::MsbFirst))
        .map_err(|error| format!("Frecuencia DSD no compatible: {error}"))
}

fn dsd_channel_order(channels: usize) -> Vec<u32> {
    let order = match channels {
        1 => vec![Channels::FRONT_CENTRE.bits()],
        2 => vec![Channels::FRONT_LEFT.bits(), Channels::FRONT_RIGHT.bits()],
        3 => vec![
            Channels::FRONT_LEFT.bits(),
            Channels::FRONT_RIGHT.bits(),
            Channels::FRONT_CENTRE.bits(),
        ],
        4 => vec![
            Channels::FRONT_LEFT.bits(),
            Channels::FRONT_RIGHT.bits(),
            Channels::REAR_LEFT.bits(),
            Channels::REAR_RIGHT.bits(),
        ],
        5 => vec![
            Channels::FRONT_LEFT.bits(),
            Channels::FRONT_RIGHT.bits(),
            Channels::FRONT_CENTRE.bits(),
            Channels::REAR_LEFT.bits(),
            Channels::REAR_RIGHT.bits(),
        ],
        6 => vec![
            Channels::FRONT_LEFT.bits(),
            Channels::FRONT_RIGHT.bits(),
            Channels::FRONT_CENTRE.bits(),
            Channels::LFE1.bits(),
            Channels::REAR_LEFT.bits(),
            Channels::REAR_RIGHT.bits(),
        ],
        _ => Vec::new(),
    };
    order
}

fn push_pcm_samples(
    producer: &mut HeapProd<f64>,
    samples: &[f64],
    stop: &AtomicBool,
    seek: &AtomicU64,
) -> bool {
    let mut offset = 0;
    while offset < samples.len() && !stop.load(Ordering::Relaxed) {
        if seek.load(Ordering::Acquire) != NO_SEEK_SENTINEL {
            return false;
        }
        let pushed = producer.push_slice(&samples[offset..]);
        offset += pushed;
        if pushed == 0 {
            thread::sleep(Duration::from_millis(2));
        }
    }
    offset == samples.len()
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
