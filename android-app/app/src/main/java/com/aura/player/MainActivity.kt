package com.aura.ultraplayer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val coreReady = runCatching { AudioBridge.nativeInit() }.getOrDefault(false)
        val precisionBits = if (coreReady) AudioBridge.nativeGetPrecisionBits() else 0

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                AuraPlayerScreen(coreReady = coreReady, precisionBits = precisionBits)
            }
        }
    }
}

@Composable
fun AuraPlayerScreen(coreReady: Boolean, precisionBits: Int) {
    var preampGain by remember { mutableFloatStateOf(1.0f) }
    var isPlaying by remember { mutableStateOf(false) }
    val dspOutput = remember(preampGain, coreReady) {
        if (coreReady) AudioBridge.nativeTestDspGain(0.75, preampGain.toDouble()) else 0.0
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF0D1117), Color(0xFF161B22))))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "AURA ULTRA PLAYER",
                color = Color(0xFF58A6FF),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            Surface(
                color = if (coreReady) Color(0xFF1F3A2E) else Color(0xFF3E1F24),
                shape = RoundedCornerShape(50)
            ) {
                Text(
                    text = if (coreReady) "DSP HQ-$precisionBits BIT • LOCK-FREE ACTIVO" else "NÚCLEO NO CARGADO",
                    color = if (coreReady) Color(0xFF3FB950) else Color(0xFFF85149),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }

        Box(
            modifier = Modifier
                .size(220.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF1F6FEB), Color(0xFF8957E5)))),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "FLAC / DSD64\nDIRECT",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Preamp HQ-64: ${"%.2f".format(preampGain)}x  |  Salida DSP: ${"%.4f".format(dspOutput)}",
                color = Color(0xFFC9D1D9),
                fontSize = 13.sp
            )
            Slider(
                value = preampGain,
                onValueChange = { preampGain = it },
                valueRange = 0.0f..1.5f
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { isPlaying = !isPlaying },
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(68.dp),
                shape = CircleShape
            ) {
                Text(if (isPlaying) "❚❚" else "▶", fontSize = 20.sp)
            }
        }
    }
}
