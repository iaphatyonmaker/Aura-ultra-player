package com.aura.ultraplayer

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

// Paleta viva de alta energía (Aura Vivid Palette)
private val BgDeep = Color(0xFF07080F)
private val NeonCyan = Color(0xFF00F5D4)
private val ElectricBlue = Color(0xFF3A86FF)
private val VividViolet = Color(0xFF8338EC)
private val HotMagenta = Color(0xFFFF006E)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val coreReady = AudioBridge.nativeInit()
        val precisionBits = if (coreReady) AudioBridge.nativeGetPrecisionBits() else 0

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                AuraVividPlayerScreen(
                    coreReady = coreReady,
                    precisionBits = precisionBits
                )
            }
        }
    }
}

@Composable
fun AuraVividPlayerScreen(coreReady: Boolean, precisionBits: Int) {
    var isPlaying by remember { mutableStateOf(false) }
    var isShuffle by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(0) } // 0: Off, 1: All, 2: One
    var progress by remember { mutableFloatStateOf(0.22f) }
    var playlist by remember { mutableStateOf(listOf<Uri>()) }
    var currentIndex by remember { mutableIntStateOf(0) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            playlist = uris
            currentIndex = 0
            progress = 0f
            isPlaying = true
        }
    }

    // Simulación fluida de avance de pista mientras llega el motor Oboe/Symphonia
    LaunchedEffect(isPlaying, playlist.size, repeatMode) {
        while (isPlaying) {
            delay(120L)
            if (progress < 1f) {
                progress = (progress + 0.0025f).coerceAtMost(1f)
            } else if (playlist.isNotEmpty()) {
                when (repeatMode) {
                    2 -> progress = 0f
                    1 -> {
                        currentIndex = (currentIndex + 1) % playlist.size
                        progress = 0f
                    }
                    else -> {
                        if (currentIndex < playlist.lastIndex) {
                            currentIndex += 1
                            progress = 0f
                        } else {
                            isPlaying = false
                        }
                    }
                }
            } else {
                progress = 0f
            }
        }
    }

    fun skipNext() {
        if (playlist.isEmpty()) return
        currentIndex = if (isShuffle && playlist.size > 1) {
            var next = playlist.indices.random()
            if (next == currentIndex) next = (currentIndex + 1) % playlist.size
            next
        } else {
            (currentIndex + 1) % playlist.size
        }
        progress = 0f
    }

    fun skipPrevious() {
        if (playlist.isEmpty()) return
        if (progress > 0.08f) {
            progress = 0f
        } else {
            currentIndex = if (currentIndex > 0) currentIndex - 1 else playlist.lastIndex
            progress = 0f
        }
    }

    val currentTrackName = remember(playlist, currentIndex) {
        playlist.getOrNull(currentIndex)
            ?.lastPathSegment
            ?.substringAfterLast('/')
            ?: "Aura Ultra • Listo para Hi-Res"
    }

    // Animación orbital para los halos vivos del fondo
    val infiniteTransition = rememberInfiniteTransition(label = "auraAmbient")
    val orbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbitAngle"
    )
    val glowIntensity by animateFloatAsState(
        targetValue = if (isPlaying) 0.42f else 0.18f,
        animationSpec = tween(durationMillis = 700),
        label = "glowIntensity"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDeep)
    ) {
        // Capa 1: Fondo vivo con halos de luz reactivos
        Canvas(modifier = Modifier.fillMaxSize()) {
            val rad = Math.toRadians(orbitAngle.toDouble())
            val offsetX = (cos(rad) * size.width * 0.16f).toFloat()
            val offsetY = (sin(rad) * size.height * 0.10f).toFloat()

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(VividViolet.copy(alpha = glowIntensity), Color.Transparent),
                    center = Offset(size.width * 0.25f + offsetX, size.height * 0.22f + offsetY),
                    radius = size.width * 0.85f
                ),
                radius = size.width * 0.85f,
                center = Offset(size.width * 0.25f + offsetX, size.height * 0.22f + offsetY)
            )

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(NeonCyan.copy(alpha = glowIntensity * 0.85f), Color.Transparent),
                    center = Offset(size.width * 0.80f - offsetX, size.height * 0.45f - offsetY),
                    radius = size.width * 0.78f
                ),
                radius = size.width * 0.78f,
                center = Offset(size.width * 0.80f - offsetX, size.height * 0.45f - offsetY)
            )

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(HotMagenta.copy(alpha = glowIntensity * 0.65f), Color.Transparent),
                    center = Offset(size.width * 0.50f, size.height * 0.88f),
                    radius = size.width * 0.80f
                ),
                radius = size.width * 0.80f,
                center = Offset(size.width * 0.50f, size.height * 0.88f)
            )
        }

        // Capa 2: Interfaz principal Now Playing
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Barra superior: insignia DSP 64-Bit + botón abrir carpeta
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = Color(0xFF121626).copy(alpha = 0.85f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(
                        width = 1.dp,
                        brush = Brush.horizontalGradient(listOf(NeonCyan, VividViolet))
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (coreReady) NeonCyan else HotMagenta)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (coreReady) "DSP ${precisionBits}-BIT • ULTRA" else "DSP OFFLINE",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }
                }

                VividUtilityButton(
                    icon = Icons.Rounded.FolderOpen,
                    contentDescription = "Seleccionar canciones",
                    active = playlist.isNotEmpty(),
                    accentColor = NeonCyan,
                    onClick = { filePicker.launch(arrayOf("audio/*")) }
                )
            }

            // Carátula / Disco giratorio animado con aro luminoso
            VividAlbumArtDisc(isPlaying = isPlaying)

            // Información de pista + mini visualizador de 5 barras vivas
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                VividEqualizerBars(isPlaying = isPlaying)
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = currentTrackName,
                    color = Color.White,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (playlist.isEmpty()) "Toca el botón de carpeta para cargar música"
                    else "Pista ${currentIndex + 1} de ${playlist.size} • Motor Rust HQ-64",
                    color = Color(0xFFB8C4DC),
                    fontSize = 13.sp
                )
            }

            // Barra de progreso con colores vivos
            Column(modifier = Modifier.fillMaxWidth()) {
                Slider(
                    value = progress,
                    onValueChange = { progress = it },
                    colors = SliderDefaults.colors(
                        thumbColor = NeonCyan,
                        activeTrackColor = NeonCyan,
                        inactiveTrackColor = Color.White.copy(alpha = 0.14f)
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val totalSecs = (progress * 240).toInt()
                    val mins = totalSecs / 60
                    val secs = totalSecs % 60
                    Text(
                        text = "%02d:%02d".format(mins, secs),
                        color = Color(0xFFB8C4DC),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "LOSSLESS • 64-BIT FLOAT",
                        color = NeonCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = "04:00",
                        color = Color(0xFFB8C4DC),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // Fila de controles de transporte completos
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                VividUtilityButton(
                    icon = Icons.Rounded.Shuffle,
                    contentDescription = "Aleatorio",
                    active = isShuffle,
                    accentColor = HotMagenta,
                    onClick = { isShuffle = !isShuffle }
                )

                VividTransportButton(
                    icon = Icons.Rounded.SkipPrevious,
                    contentDescription = "Pista anterior",
                    size = 60.dp,
                    iconSize = 34.dp,
                    onClick = { skipPrevious() }
                )

                VividPlayButton(
                    isPlaying = isPlaying,
                    onClick = { isPlaying = !isPlaying }
                )

                VividTransportButton(
                    icon = Icons.Rounded.SkipNext,
                    contentDescription = "Siguiente pista",
                    size = 60.dp,
                    iconSize = 34.dp,
                    onClick = { skipNext() }
                )

                VividUtilityButton(
                    icon = if (repeatMode == 2) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    contentDescription = "Repetir",
                    active = repeatMode > 0,
                    accentColor = NeonCyan,
                    onClick = { repeatMode = (repeatMode + 1) % 3 }
                )
            }
        }
    }
}

@Composable
private fun VividAlbumArtDisc(isPlaying: Boolean) {
    var currentRotation by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            delay(16L)
            currentRotation = (currentRotation + 0.55f) % 360f
        }
    }

    val discScale by animateFloatAsState(
        targetValue = if (isPlaying) 1.03f else 0.96f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "discScale"
    )

    Box(
        modifier = Modifier
            .size(264.dp)
            .scale(discScale)
            .shadow(
                elevation = if (isPlaying) 28.dp else 14.dp,
                shape = CircleShape,
                ambientColor = VividViolet,
                spotColor = NeonCyan
            )
            .clip(CircleShape)
            .background(
                Brush.sweepGradient(
                    colors = listOf(
                        NeonCyan,
                        ElectricBlue,
                        VividViolet,
                        HotMagenta,
                        NeonCyan
                    )
                )
            )
            .padding(3.dp)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF1F263B), Color(0xFF0B0E17))
                )
            )
            .rotate(currentRotation),
        contentAlignment = Alignment.Center
    ) {
        // Surcos concéntricos estilo vinilo Hi-Fi
        Box(
            modifier = Modifier
                .size(205.dp)
                .border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape)
        )
        Box(
            modifier = Modifier
                .size(150.dp)
                .border(1.dp, NeonCyan.copy(alpha = 0.16f), CircleShape)
        )
        // Núcleo central luminoso
        Box(
            modifier = Modifier
                .size(86.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        colors = listOf(VividViolet, HotMagenta)
                    )
                )
                .border(2.dp, Color.White.copy(alpha = 0.45f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.GraphicEq,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(38.dp)
            )
        }
    }
}

@Composable
private fun VividEqualizerBars(isPlaying: Boolean) {
    val transition = rememberInfiniteTransition(label = "eqBars")
    val multipliers = listOf(
        transition.animateFloat(
            initialValue = 0.25f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "bar1"
        ),
        transition.animateFloat(
            initialValue = 0.85f,
            targetValue = 0.20f,
            animationSpec = infiniteRepeatable(tween(340, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "bar2"
        ),
        transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(290, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "bar3"
        ),
        transition.animateFloat(
            initialValue = 0.90f,
            targetValue = 0.30f,
            animationSpec = infiniteRepeatable(tween(390, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "bar4"
        ),
        transition.animateFloat(
            initialValue = 0.20f,
            targetValue = 0.80f,
            animationSpec = infiniteRepeatable(tween(460, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "bar5"
        )
    )

    Row(
        modifier = Modifier.height(26.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        multipliers.forEach { anim ->
            val targetHeight = if (isPlaying) (26f * anim.value).dp else 5.dp
            val smoothHeight by animateDpAsState(
                targetValue = targetHeight,
                animationSpec = tween(140),
                label = "barHeight"
            )
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .height(smoothHeight)
                    .clip(RoundedCornerShape(50))
                    .background(
                        Brush.verticalGradient(listOf(NeonCyan, HotMagenta))
                    )
            )
        }
    }
}

@Composable
private fun VividPlayButton(
    isPlaying: Boolean,
    onClick: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.90f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "playScale"
    )

    Box(
        modifier = Modifier
            .size(84.dp)
            .scale(scale)
            .shadow(
                elevation = if (isPlaying) 26.dp else 16.dp,
                shape = CircleShape,
                ambientColor = HotMagenta,
                spotColor = NeonCyan
            )
            .clip(CircleShape)
            .background(
                Brush.linearGradient(
                    colors = listOf(NeonCyan, ElectricBlue, VividViolet, HotMagenta)
                )
            )
            .border(
                width = 2.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.80f), Color.Transparent)
                ),
                shape = CircleShape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (isPlaying) "Pausar" else "Reproducir",
            tint = Color.White,
            modifier = Modifier.size(44.dp)
        )
    }
}

@Composable
private fun VividTransportButton(
    icon: ImageVector,
    contentDescription: String,
    size: Dp,
    iconSize: Dp,
    onClick: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.88f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessHigh
        ),
        label = "transportScale"
    )

    Box(
        modifier = Modifier
            .size(size)
            .scale(scale)
            .shadow(
                elevation = 12.dp,
                shape = CircleShape,
                ambientColor = VividViolet.copy(alpha = 0.45f),
                spotColor = Color.Black
            )
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF283149), Color(0xFF131724))
                )
            )
            .border(
                width = 1.2.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        NeonCyan.copy(alpha = 0.55f),
                        VividViolet.copy(alpha = 0.45f)
                    )
                ),
                shape = CircleShape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (isPressed) NeonCyan else Color.White,
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
private fun VividUtilityButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    accentColor: Color,
    onClick: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.86f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessHigh),
        label = "utilityScale"
    )

    val tintColor by animateColorAsState(
        targetValue = if (active) accentColor else Color(0xFF9AA6BC),
        label = "utilityTint"
    )

    Box(
        modifier = Modifier
            .size(46.dp)
            .scale(scale)
            .clip(CircleShape)
            .background(
                if (active) accentColor.copy(alpha = 0.18f)
                else Color(0xFF151A28)
            )
            .border(
                width = 1.2.dp,
                color = if (active) accentColor.copy(alpha = 0.75f)
                else Color.White.copy(alpha = 0.12f),
                shape = CircleShape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tintColor,
            modifier = Modifier.size(22.dp)
        )
    }
}
