package com.aura.ultraplayer

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#10141C"))
            setPadding(48, 48, 48, 48)
        }

        val titleView = TextView(this).apply {
            text = "Aura Ultra Player"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        val statusView = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.parseColor("#A8B3C7"))
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 0)
            text = try {
                val ok = AudioBridge.nativeInit()
                val bits = if (ok) AudioBridge.nativeGetPrecisionBits() else 0
                "Motor de audio: ${if (ok) "ACTIVO ($bits-bit)" else "Cargado en modo seguro"}"
            } catch (t: Throwable) {
                "Error capturado al iniciar motor:
${t.javaClass.simpleName}: ${t.message}"
            }
        }

        root.addView(titleView)
        root.addView(statusView)
        setContentView(root)
    }
}
