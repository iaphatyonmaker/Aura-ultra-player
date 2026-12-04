package com.aura.player

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.media.MediaPlayer
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

class MainActivity : Activity() {

    private val pickAudioRequestCode = 1001
    private var mediaPlayer: MediaPlayer? = null
    private var equalizer: Equalizer? = null
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var trackTitleView: TextView
    private lateinit var statusView: TextView
    private lateinit var playPauseBtn: Button
    private lateinit var seekBar: SeekBar

    private val updateSeekRunnable = object : Runnable {
        override fun run() {
            val player = mediaPlayer
            if (player != null && player.isPlaying) {
                seekBar.max = player.duration.coerceAtLeast(1)
                seekBar.progress = player.currentPosition
                handler.postDelayed(this, 500)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#10141C"))
            setPadding(40, 48, 40, 48)
        }

        val headerView = TextView(this).apply {
            text = "Aura Ultra Player"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        val nativeStatus = try {
            System.loadLibrary("aura_audio_core")
            "Motor nativo cargado"
        } catch (t: Throwable) {
            "Modo reproductor activo"
        }

        statusView = TextView(this).apply {
            text = nativeStatus
            textSize = 13f
            setTextColor(Color.parseColor("#8FA1C2"))
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 24)
        }

        trackTitleView = TextView(this).apply {
            text = "Ningún archivo seleccionado"
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 16)
        }

        seekBar = SeekBar(this).apply {
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        mediaPlayer?.seekTo(progress)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 20, 0, 24)
        }

        val pickBtn = Button(this).apply {
            text = "Elegir audio"
            setOnClickListener { openAudioPicker() }
        }

        playPauseBtn = Button(this).apply {
            text = "Reproducir"
            setOnClickListener { togglePlayPause() }
        }

        val stopBtn = Button(this).apply {
            text = "Detener"
            setOnClickListener { stopPlayback() }
        }

        controlsRow.addView(pickBtn)
        controlsRow.addView(playPauseBtn)
        controlsRow.addView(stopBtn)

        val eqLabel = TextView(this).apply {
            text = "Ecualizador (Graves / Refuerzo)"
            textSize = 15f
            setTextColor(Color.parseColor("#DCE4F2"))
            setPadding(0, 12, 0, 8)
        }

        val bassSeek = SeekBar(this).apply {
            max = 100
            progress = 50
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    applyEqualizerLevel(progress)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        root.addView(headerView)
        root.addView(statusView)
        root.addView(trackTitleView)
        root.addView(seekBar)
        root.addView(controlsRow)
        root.addView(eqLabel)
        root.addView(bassSeek)

        setContentView(root)
    }

    private fun openAudioPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        startActivityForResult(intent, pickAudioRequestCode)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickAudioRequestCode && resultCode == RESULT_OK) {
            val uri: Uri? = data?.data
            if (uri != null) {
                loadAudioUri(uri)
            }
        }
    }

    private fun loadAudioUri(uri: Uri) {
        releasePlayer()
        try {
            val player = MediaPlayer().apply {
                setDataSource(applicationContext, uri)
                prepare()
                start()
            }
            mediaPlayer = player
            equalizer = Equalizer(0, player.audioSessionId).apply {
                enabled = true
            }
            trackTitleView.text = uri.lastPathSegment ?: "Archivo de audio"
            statusView.text = "Reproduciendo"
            playPauseBtn.text = "Pausar"
            seekBar.max = player.duration.coerceAtLeast(1)
            handler.post(updateSeekRunnable)
        } catch (e: Exception) {
            statusView.text = "No se pudo abrir el archivo: ${e.message}"
        }
    }

    private fun togglePlayPause() {
        val player = mediaPlayer
        if (player == null) {
            openAudioPicker()
            return
        }
        if (player.isPlaying) {
            player.pause()
            playPauseBtn.text = "Reproducir"
            statusView.text = "En pausa"
            handler.removeCallbacks(updateSeekRunnable)
        } else {
            player.start()
            playPauseBtn.text = "Pausar"
            statusView.text = "Reproduciendo"
            handler.post(updateSeekRunnable)
        }
    }

    private fun stopPlayback() {
        mediaPlayer?.let {
            if (it.isPlaying) {
                it.pause()
            }
            it.seekTo(0)
        }
        playPauseBtn.text = "Reproducir"
        statusView.text = "Detenido"
        seekBar.progress = 0
        handler.removeCallbacks(updateSeekRunnable)
    }

    private fun applyEqualizerLevel(progress: Int) {
        val eq = equalizer ?: return
        try {
            val range = eq.bandLevelRange
            val minLevel = range[0].toInt()
            val maxLevel = range[1].toInt()
            val mappedLevel = (minLevel + ((progress / 100f) * (maxLevel - minLevel))).toInt().toShort()
            for (band in 0 until eq.numberOfBands) {
                eq.setBandLevel(band.toShort(), mappedLevel)
            }
        } catch (_: Exception) {
        }
    }

    private fun releasePlayer() {
        handler.removeCallbacks(updateSeekRunnable)
        equalizer?.release()
        equalizer = null
        mediaPlayer?.release()
        mediaPlayer = null
    }

    override fun onDestroy() {
        releasePlayer()
        super.onDestroy()
    }
}
