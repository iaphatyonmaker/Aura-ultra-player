pub mod decoder;
pub mod eq;
pub mod output;

use std::sync::{
    atomic::Ordering,
    Arc, Mutex, OnceLock,
};

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jdouble, jfloatArray, jint, jlong, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use lofty::config::WriteOptions;
use lofty::file::{AudioFile, TaggedFileExt};
use lofty::picture::{Picture, PictureType};
use lofty::tag::{ItemKey, Tag};
use std::io::Cursor;

use crate::decoder::{extract_lyrics, inspect_file, SymphoniaRingPlayer};
use crate::output::{OboeEngine, PlaybackState, PreloadedPlayer, SPECTRUM_BAND_COUNT};

struct AudioEngineController {
    state: Arc<PlaybackState>,
    engine: Option<OboeEngine>,
    active_sample_rate: u32,
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeSetCrossfadeSeconds(
    _env: JNIEnv,
    _class: JClass,
    seconds: jdouble,
) {
    if let Ok(ctrl) = get_controller().lock() {
        ctrl.state.set_crossfade_seconds(seconds);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeSetPlaybackSpeed(
    _env: JNIEnv,
    _class: JClass,
    speed: jdouble,
) {
    if let Ok(ctrl) = get_controller().lock() {
        ctrl.state.set_playback_speed(speed);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeSetPitchPreservation(
    _env: JNIEnv,
    _class: JClass,
    enabled: jboolean,
) {
    let Ok(ctrl) = get_controller().lock() else {
        return;
    };
    let enabled = enabled != JNI_FALSE;
    if ctrl.state.preserves_pitch() == enabled {
        return;
    }
    let position = ctrl.state.position_seconds(ctrl.active_sample_rate);
    match ctrl.state.player.lock() {
        Ok(mut player) => {
            if let Some(player) = player.as_mut() {
                player.seek_to_seconds(position);
            }
            ctrl.state.set_preserve_pitch(enabled);
            ctrl.state
                .set_position_seconds(position, ctrl.active_sample_rate);
        }
        Err(error) => {
            set_last_engine_error(format!(
                "No se pudo actualizar el modo de pitch del reproductor: {error}"
            ));
        }
    };
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeSetLoopPoints(
    _env: JNIEnv,
    _class: JClass,
    start_seconds: jdouble,
    end_seconds: jdouble,
) -> jboolean {
    match get_controller().lock() {
        Ok(ctrl) => {
            if ctrl.state.set_loop_points(start_seconds, end_seconds) {
                JNI_TRUE
            } else {
                JNI_FALSE
            }
        }
        Err(error) => {
            set_last_engine_error(format!("No se pudo activar el bucle A–B: {error}"));
            JNI_FALSE
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeClearLoopPoints(
    _env: JNIEnv,
    _class: JClass,
) {
    if let Ok(ctrl) = get_controller().lock() {
        ctrl.state.clear_loop_points();
    }
}

static CONTROLLER: OnceLock<Mutex<AudioEngineController>> = OnceLock::new();

fn get_controller() -> &'static Mutex<AudioEngineController> {
    CONTROLLER.get_or_init(|| {
        Mutex::new(AudioEngineController {
            state: PlaybackState::new(),
            engine: None,
            active_sample_rate: 48_000,
        })
    })
}

static LAST_ENGINE_ERROR: OnceLock<Mutex<String>> = OnceLock::new();

fn get_last_engine_error() -> &'static Mutex<String> {
    LAST_ENGINE_ERROR.get_or_init(|| Mutex::new(String::new()))
}

fn set_last_engine_error(message: String) {
    log::error!("Aura audio engine: {message}");
    if let Ok(mut err) = get_last_engine_error().lock() {
        *err = message;
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeInit(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    let mut ctrl = match get_controller().lock() {
        Ok(ctrl) => ctrl,
        Err(e) => {
            set_last_engine_error(format!("No se pudo bloquear el controlador de audio: {e}"));
            return JNI_FALSE;
        }
    };

    if ctrl.engine.is_none() {
        let state_clone = Arc::clone(&ctrl.state);
        match OboeEngine::start(state_clone, None) {
            Ok(engine) => {
                let sr = engine.sample_rate.max(1) as u32;
                ctrl.active_sample_rate = sr;
                ctrl.state.eq_params.set_sample_rate(sr);
                ctrl.engine = Some(engine);
                if let Ok(mut err) = get_last_engine_error().lock() {
                    err.clear();
                }
            }
            Err(e) => {
                set_last_engine_error(e);
                return JNI_FALSE;
            }
        }
    }

    JNI_TRUE
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeGetLastError<'local>(
    env: JNIEnv<'local>,
    _class: JClass,
) -> JString<'local> {
    let engine_error = get_last_engine_error()
        .lock()
        .map(|error| error.clone())
        .unwrap_or_default();
    let decoder_error = get_controller().lock().ok().and_then(|ctrl| {
        let player = ctrl.state.player.lock().ok()?;
        player.as_ref().and_then(|player| player.decoder_error())
    });
    let value = if engine_error.is_empty() {
        decoder_error.unwrap_or_default()
    } else {
        engine_error
    };
    env.new_string(value).expect("new_string")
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
    cue_start_seconds: jdouble,
    cue_end_seconds: jdouble,
) -> jboolean {
    let rust_path = match env.get_string(&path) {
        Ok(path) => path,
        Err(e) => {
            set_last_engine_error(format!("No se pudo leer la ruta del archivo: {e}"));
            return JNI_FALSE;
        }
    };
    let path_str: String = rust_path.into();

    let playback_state = match get_controller().lock() {
        Ok(ctrl) => Arc::clone(&ctrl.state),
        Err(error) => {
            set_last_engine_error(format!("No se pudo bloquear el controlador de audio: {error}"));
            return JNI_FALSE;
        }
    };
    playback_state.preload_epoch.fetch_add(1, Ordering::AcqRel);
    playback_state
        .preloaded_queue_index
        .store(-1, Ordering::Release);
    let pending_player = match playback_state.next_player.lock() {
        Ok(mut pending) => pending.take(),
        Err(error) => {
            set_last_engine_error(format!("No se pudo limpiar la pista precargada: {error}"));
            return JNI_FALSE;
        }
    };
    drop(pending_player);

    let segment_end = (cue_end_seconds != -1.0).then_some(cue_end_seconds);
    let new_player = match SymphoniaRingPlayer::open_file_segment(
        &path_str,
        262_144,
        cue_start_seconds,
        segment_end,
    ) {
        Ok(player) => player,
        Err(e) => {
            set_last_engine_error(e);
            return JNI_FALSE;
        }
    };

    let track_rate = new_player.track_info.sample_rate as i32;

    let mut ctrl = match get_controller().lock() {
        Ok(ctrl) => ctrl,
        Err(e) => {
            set_last_engine_error(format!("No se pudo bloquear el controlador de audio: {e}"));
            return JNI_FALSE;
        }
    };

    ctrl.state.preload_epoch.fetch_add(1, Ordering::AcqRel);
    if let Ok(mut next_player) = ctrl.state.next_player.lock() {
        next_player.take();
    }

    if ctrl.engine.is_none() || ctrl.active_sample_rate != new_player.track_info.sample_rate {
        match ctrl.state.player.lock() {
            Ok(mut player_guard) => *player_guard = None,
            Err(e) => {
                set_last_engine_error(format!("No se pudo bloquear el decodificador de audio: {e}"));
                return JNI_FALSE;
            }
        }
        if let Some(mut old_engine) = ctrl.engine.take() {
            old_engine.stop();
        }
        let state_clone = Arc::clone(&ctrl.state);
        match OboeEngine::start(state_clone, Some(track_rate)) {
            Ok(new_engine) => {
                let sr = new_engine.sample_rate.max(1) as u32;
                ctrl.active_sample_rate = sr;
                ctrl.state.eq_params.set_sample_rate(sr);
                ctrl.engine = Some(new_engine);
                if let Ok(mut err) = get_last_engine_error().lock() {
                    err.clear();
                }
            }
            Err(e) => {
                ctrl.state.is_playing.store(false, Ordering::Relaxed);
                set_last_engine_error(e);
                return JNI_FALSE;
            }
        }
    }

    let playback_state = Arc::clone(&ctrl.state);
    let mut player_guard = match playback_state.player.lock() {
        Ok(guard) => guard,
        Err(e) => {
            set_last_engine_error(format!("No se pudo bloquear el decodificador de audio: {e}"));
            return JNI_FALSE;
        }
    };
    playback_state.reset_position();
    *player_guard = Some(new_player);
    drop(player_guard);

    if let Ok(mut err) = get_last_engine_error().lock() {
        err.clear();
    }

    JNI_TRUE
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativePreloadNext(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
    queue_index: jint,
    crossfade_allowed: jboolean,
    cue_start_seconds: jdouble,
    cue_end_seconds: jdouble,
) -> jboolean {
    if queue_index < 0 {
        return JNI_FALSE;
    }
    let path: String = match env.get_string(&path) {
        Ok(path) => path.into(),
        Err(error) => {
            log::error!("Aura audio: no se pudo leer la ruta precargada: {error}");
            return JNI_FALSE;
        }
    };
    let state = match get_controller().lock() {
        Ok(ctrl) => Arc::clone(&ctrl.state),
        Err(error) => {
            set_last_engine_error(format!("No se pudo bloquear el controlador de audio: {error}"));
            return JNI_FALSE;
        }
    };
    let request_epoch = state.preload_epoch.fetch_add(1, Ordering::AcqRel) + 1;
    let replaced = match state.next_player.lock() {
        Ok(mut pending) => pending.take(),
        Err(error) => {
            set_last_engine_error(format!("No se pudo limpiar la pista precargada: {error}"));
            return JNI_FALSE;
        }
    };
    drop(replaced);
    state
        .preloaded_queue_index
        .store(-1, Ordering::Release);
    let segment_end = (cue_end_seconds != -1.0).then_some(cue_end_seconds);
    let next_player = match SymphoniaRingPlayer::open_file_segment(
        &path,
        262_144,
        cue_start_seconds,
        segment_end,
    ) {
        Ok(player) => player,
        Err(error) => {
            log::warn!("Aura audio: no se pudo precargar la siguiente pista: {error}");
            return JNI_FALSE;
        }
    };
    if state.preload_epoch.load(Ordering::Acquire) != request_epoch {
        return JNI_FALSE;
    }
    let mut pending = match state.next_player.lock() {
        Ok(pending) => pending,
        Err(error) => {
            set_last_engine_error(format!("No se pudo bloquear la pista precargada: {error}"));
            return JNI_FALSE;
        }
    };
    if state.preload_epoch.load(Ordering::Acquire) != request_epoch {
        return JNI_FALSE;
    }
    let replaced = pending.replace(PreloadedPlayer {
        player: next_player,
        queue_index: queue_index as i64,
        crossfade_allowed: crossfade_allowed == JNI_TRUE,
    });
    state
        .preloaded_queue_index
        .store(queue_index as i64, Ordering::Release);
    drop(pending);
    drop(replaced);
    JNI_TRUE
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeClearPreloaded(
    _env: JNIEnv,
    _class: JClass,
) {
    if let Ok(ctrl) = get_controller().lock() {
        ctrl.state.preload_epoch.fetch_add(1, Ordering::AcqRel);
        if let Ok(mut next_player) = ctrl.state.next_player.lock() {
            next_player.take();
        }
        ctrl.state
            .preloaded_queue_index
            .store(-1, Ordering::Release);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeGetPreloadedQueueIndex(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    get_controller()
        .lock()
        .map(|ctrl| ctrl.state.preloaded_queue_index.load(Ordering::Acquire) as jint)
        .unwrap_or(-1)
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeGetTrackGeneration(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    get_controller()
        .lock()
        .map(|ctrl| ctrl.state.track_generation.load(Ordering::Acquire) as jlong)
        .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeSetCurrentQueueIndex(
    _env: JNIEnv,
    _class: JClass,
    queue_index: jint,
) {
    if let Ok(ctrl) = get_controller().lock() {
        ctrl.state
            .current_queue_index
            .store(queue_index as i64, Ordering::Release);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeGetCurrentQueueIndex(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    get_controller()
        .lock()
        .map(|ctrl| ctrl.state.current_queue_index.load(Ordering::Acquire) as jint)
        .unwrap_or(-1)
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeInspectFile<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> JString<'local> {
    let response = match env.get_string(&path) {
        Ok(path) => {
            let path: String = path.into();
            match inspect_file(&path) {
                Ok(inspection) => format!(
                    "{}\t{}\t{}\t{}\t{}\t{}",
                    inspection.codec_name,
                    inspection.sample_rate,
                    inspection.bits_per_sample,
                    inspection.damaged,
                    inspection.lossy_in_lossless_extension,
                    inspection.padded_16_bit_high_res
                ),
                Err(error) => {
                    log::warn!("Aura scanner: no se pudo inspeccionar el archivo: {error}");
                    "UNKNOWN\t0\t0\tfalse\tfalse\tfalse".to_string()
                }
            }
        }
        Err(error) => {
            log::error!("Aura scanner: no se pudo leer la ruta del archivo: {error}");
            "UNKNOWN\t0\t0\tfalse\tfalse\tfalse".to_string()
        }
    };
    env.new_string(response).expect("new_string").into()
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeExtractLyrics<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> JString<'local> {
    let response = match env.get_string(&path) {
        Ok(path) => {
            let path: String = path.into();
            match extract_lyrics(&path) {
                Ok(Some(lyrics)) => lyrics,
                Ok(None) => String::new(),
                Err(error) => {
                    log::warn!("Aura lyrics: no se pudieron leer metadatos: {error}");
                    String::new()
                }
            }
        }
        Err(error) => {
            log::warn!("Aura lyrics: no se pudo leer la ruta del archivo: {error}");
            String::new()
        }
    };
    env.new_string(response).expect("new_string").into()
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeEditMetadata<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
    title: JString<'local>,
    artist: JString<'local>,
    album: JString<'local>,
    year: JString<'local>,
    artwork_path: JString<'local>,
) -> jboolean {
    let result = (|| -> Result<(), String> {
        let path: String = env
            .get_string(&path)
            .map_err(|error| format!("No se pudo leer la ruta del audio: {error}"))?
            .into();
        let title: String = env
            .get_string(&title)
            .map_err(|error| format!("No se pudo leer el título: {error}"))?
            .into();
        let artist: String = env
            .get_string(&artist)
            .map_err(|error| format!("No se pudo leer el artista: {error}"))?
            .into();
        let album: String = env
            .get_string(&album)
            .map_err(|error| format!("No se pudo leer el álbum: {error}"))?
            .into();
        let year: String = env
            .get_string(&year)
            .map_err(|error| format!("No se pudo leer el año: {error}"))?
            .into();
        let artwork_path: String = env
            .get_string(&artwork_path)
            .map_err(|error| format!("No se pudo leer la ruta de la carátula: {error}"))?
            .into();

        edit_audio_metadata(
            &path,
            &title,
            &artist,
            &album,
            &year,
            (!artwork_path.is_empty()).then_some(artwork_path.as_str()),
        )
    })();

    match result {
        Ok(()) => JNI_TRUE,
        Err(error) => {
            log::error!("Aura metadata: no se pudieron editar las etiquetas: {error}");
            JNI_FALSE
        }
    }
}

fn edit_audio_metadata(
    path: &str,
    title: &str,
    artist: &str,
    album: &str,
    year: &str,
    artwork_path: Option<&str>,
) -> Result<(), String> {
    let mut tagged_file = lofty::read_from_path(path).map_err(|error| error.to_string())?;
    let tag_type = tagged_file.primary_tag_type();
    if !tagged_file.tag_support(tag_type).is_writable() {
        return Err("el formato no permite escribir etiquetas".to_string());
    }
    if tagged_file.primary_tag().is_none() {
        tagged_file.insert_tag(Tag::new(tag_type));
    }
    let tag = tagged_file
        .primary_tag_mut()
        .ok_or_else(|| "no se pudo crear la etiqueta principal".to_string())?;

    set_tag_text(tag, ItemKey::TrackTitle, title, "título")?;
    set_tag_text(tag, ItemKey::TrackArtist, artist, "artista")?;
    set_tag_text(tag, ItemKey::AlbumTitle, album, "álbum")?;

    tag.remove_key(ItemKey::RecordingDate);
    tag.remove_key(ItemKey::Year);
    if !year.trim().is_empty()
        && !tag.insert_text(ItemKey::RecordingDate, year.trim().to_string())
        && !tag.insert_text(ItemKey::Year, year.trim().to_string())
    {
        return Err("el formato no admite el campo año".to_string());
    }

    if let Some(artwork_path) = artwork_path {
        let bytes = std::fs::read(artwork_path).map_err(|error| error.to_string())?;
        let mut picture = Picture::from_reader(&mut Cursor::new(bytes))
            .map_err(|error| format!("carátula no válida: {error}"))?;
        picture.set_pic_type(PictureType::CoverFront);
        tag.remove_picture_type(PictureType::CoverFront);
        tag.push_picture(picture);
    }

    tagged_file
        .save_to_path(path, WriteOptions::default())
        .map_err(|error| error.to_string())
}

fn set_tag_text(
    tag: &mut Tag,
    key: ItemKey,
    value: &str,
    field_name: &str,
) -> Result<(), String> {
    tag.remove_key(key);
    if value.trim().is_empty() {
        return Ok(());
    }
    if tag.insert_text(key, value.trim().to_string()) {
        Ok(())
    } else {
        Err(format!("el formato no admite el campo {field_name}"))
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativePlay(
    _env: JNIEnv,
    _class: JClass,
) {
    if let Ok(ctrl) = get_controller().lock() {
        if ctrl.state.is_track_finished() {
            if let Ok(mut guard) = ctrl.state.player.lock() {
                if let Some(player) = guard.as_mut() {
                    if player.decoder_error().is_some() {
                        return;
                    }
                    player.seek_to_seconds(0.0);
                    ctrl.state.set_position_seconds(0.0, ctrl.active_sample_rate);
                }
            }
        }
        ctrl.state.is_playing.store(true, Ordering::Relaxed);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativePause(
    _env: JNIEnv,
    _class: JClass,
) {
    if let Ok(ctrl) = get_controller().lock() {
        ctrl.state.is_playing.store(false, Ordering::Relaxed);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeSetGain(
    _env: JNIEnv,
    _class: JClass,
    gain: jdouble,
) {
    if let Ok(ctrl) = get_controller().lock() {
        ctrl.state.set_gain(gain);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeSetStereoBalance(
    _env: JNIEnv,
    _class: JClass,
    balance: jdouble,
) {
    if let Ok(ctrl) = get_controller().lock() {
        ctrl.state.set_stereo_balance(balance);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeSetReplayGainMode(
    _env: JNIEnv,
    _class: JClass,
    mode: jint,
) {
    if let Ok(ctrl) = get_controller().lock() {
        ctrl.state.set_replay_gain_mode(mode.clamp(0, 2) as u32);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeSetEqBand(
    _env: JNIEnv,
    _class: JClass,
    band: jint,
    gain_db: jdouble,
) {
    if band < 0 {
        return;
    }
    if let Ok(ctrl) = get_controller().lock() {
        ctrl.state.eq_params.set_band_gain_db(band as usize, gain_db);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeResetEq(
    _env: JNIEnv,
    _class: JClass,
) {
    if let Ok(ctrl) = get_controller().lock() {
        ctrl.state.eq_params.reset_all();
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeGetBitDepth(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    if let Ok(ctrl) = get_controller().lock() {
        ctrl.state
            .player
            .lock()
            .ok()
            .and_then(|player| {
                player
                    .as_ref()
                    .map(|player| player.track_info.bits_per_sample as jint)
            })
            .unwrap_or(0)
    } else {
        0
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeGetCodecName<
    'local,
>(
    env: JNIEnv<'local>,
    _class: JClass,
) -> JString<'local> {
    let name = if let Ok(ctrl) = get_controller().lock() {
        ctrl.state
            .player
            .lock()
            .ok()
            .and_then(|player| {
                player
                    .as_ref()
                    .map(|player| player.track_info.codec_name.clone())
            })
            .unwrap_or_default()
    } else {
        String::new()
    };
    env.new_string(name).unwrap().into()
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeGetSampleRate(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    if let Ok(ctrl) = get_controller().lock() {
        ctrl.state
            .player
            .lock()
            .ok()
            .and_then(|player| {
                player
                    .as_ref()
                    .map(|player| player.track_info.sample_rate as jint)
            })
            .unwrap_or(0)
    } else {
        0
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeGetOutputSampleRate(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    get_controller()
        .lock()
        .ok()
        .and_then(|ctrl| ctrl.engine.as_ref().map(|engine| engine.output_sample_rate() as jint))
        .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeGetOutputDeviceId(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    get_controller()
        .lock()
        .ok()
        .and_then(|ctrl| ctrl.engine.as_ref().map(|engine| engine.output_device_id() as jint))
        .unwrap_or(-1)
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeGetPositionSeconds(
    _env: JNIEnv,
    _class: JClass,
) -> jdouble {
    if let Ok(ctrl) = get_controller().lock() {
        ctrl.state.position_seconds(ctrl.active_sample_rate)
    } else {
        0.0
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeGetSpectrumLevels<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jfloatArray {
    let levels = get_controller()
        .lock()
        .map(|ctrl| ctrl.state.spectrum_levels())
        .unwrap_or([0.0; SPECTRUM_BAND_COUNT]);
    let array = match env.new_float_array(SPECTRUM_BAND_COUNT as jint) {
        Ok(array) => array,
        Err(_) => return std::ptr::null_mut(),
    };
    if env.set_float_array_region(&array, 0, &levels).is_err() {
        return std::ptr::null_mut();
    }
    array.into_raw()
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeGetDurationSeconds(
    _env: JNIEnv,
    _class: JClass,
) -> jdouble {
    if let Ok(ctrl) = get_controller().lock() {
        ctrl.state
            .player
            .lock()
            .ok()
            .and_then(|player| {
                player
                    .as_ref()
                    .map(|player| player.track_info.duration_seconds)
            })
            .unwrap_or(0.0)
    } else {
        0.0
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeIsTrackFinished(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    if let Ok(ctrl) = get_controller().lock() {
        if ctrl.state.is_track_finished() {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aura_ultraplayer_AudioBridge_nativeSeekToSeconds(
    _env: JNIEnv,
    _class: JClass,
    seconds: jdouble,
) {
    match get_controller().lock() {
        Ok(ctrl) => {
            let sr = ctrl.active_sample_rate;
            match ctrl.state.player.lock() {
                Ok(mut guard) => {
                    if let Some(ref mut player) = *guard {
                        let clamped = if player.track_info.duration_seconds > 0.0 {
                            seconds.clamp(0.0, player.track_info.duration_seconds)
                        } else {
                            seconds.max(0.0)
                        };
                        player.seek_to_seconds(clamped);
                        ctrl.state.set_position_seconds(clamped, sr);
                    } else {
                        ctrl.state.set_position_seconds(seconds.max(0.0), sr);
                    }
                }
                Err(e) => set_last_engine_error(format!(
                    "No se pudo bloquear el decodificador para buscar: {e}"
                )),
            }
        }
        Err(e) => set_last_engine_error(format!(
            "No se pudo bloquear el controlador para buscar: {e}"
        )),
    }
}
