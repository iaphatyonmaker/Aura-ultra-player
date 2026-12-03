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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// Paleta Glassmorphism Oscuro Maduro (Obsidiana, Cristal Ahumado y Platino)
private val BgObsidian = Color(0xFF06080C)
private val AmbientMidnight = Color(0xFF1E3A5F)
private val AmbientSlate = Color(0xFF334155)
private val GlassSurfaceTop = Color(0xFFFFFFFF).copy(alpha = 0.08f)
private val GlassSurfaceBottom = Color(0xFFFFFFFF).copy(alpha = 0.025f)
private val GlassBorderTop = Color(0xFFFFFFFF).copy(alpha = 0.20f)
private val GlassBorderBottom = Color(0xFFFFFFFF).copy(alpha = 0.04f)
private val AccentIce = Color(0xFFBAE6FD)
private val TextPrimary = Color(0xFFF8FAFC)
private val TextMuted = Color(0xFF8896AB)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val coreReady = AudioBridge.nativeInit()
        val precisionBits = if (coreReady) AudioBridge.nativeGetPrecisionBits() else 0

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                AuraRefinedPlayerScreen(
                    coreReady = coreReady,
                    precisionBits = precisionBits
                )
            }
        }
    }
}

@Composable
fun AuraRefinedPlayerScreen(coreReady: Boolean, precisionBits: Int) {
    var isPlaying by remember { mutableStateOf(false) }
    var isShuffle by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(0) } // 0: Off, 1: All, 2: One
    var progress by remember { mutableFloatStateOf(0.28f) }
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

    LaunchedEffect(isPlaying, playlist.size, repeatMode) {
        while (isPlaying) {
            delay(150L)
            if (progress < 1f) {
                progress = (progress + 0.002f).coerceAtMost(1f)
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
            ?: "Aura Ultra • Hi-Res Audio"
    }

    val ambientTransition = rememberInfiniteTransition(label = "refinedAmbient")
    val drift by ambientTransition.animateFloat(
        initialValue = -0.05f,
        targetValue = 0.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 10000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "drift"
    )
    val ambientAlpha by animateFloatAsState(
        targetValue = if (isPlaying) 0.36f else 0.18f,
        animationSpec = tween(durationMillis = 900, easing = FastOutSlowInEasing),
        label = "ambientAlpha"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgObsidian)
    ) {
        // Luz difuminada ambiental de fondo
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(AmbientMidnight.copy(alpha = ambientAlpha), Color.Transparent),
                    center = Offset(size.width * (0.30f + drift), size.height * 0.25f),
                    radius = size.width * 0.95f
                ),
                radius = size.width * 0.95f,
                center = Offset(size.width * (0.30f + drift), size.height * 0.25f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(AmbientSlate.copy(alpha = ambientAlpha * 0.6f), Color.Transparent),
                    center = Offset(size.width * (0.72f - drift), size.height * 0.78f),
                    radius = size.width * 0.90f
                ),
                radius = size.width * 0.90f,
                center = Offset(size.width * (0.72f - drift), size.height * 0.78f)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Encabezado minimalista
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = Color.White.copy(alpha = 0.045f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(
                        width = 1.dp,
                        brush = Brush.verticalGradient(listOf(GlassBorderTop, GlassBorderBottom))
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (coreReady) AccentIce else TextMuted)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (coreReady) "DSP ${precisionBits}-BIT" else "STANDBY",
                            color = TextPrimary.copy(alpha = 0.88f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 1.3.sp
                        )
                    }
                }

                ConsoleIconButton(
                    icon = Icons.Rounded.FolderOpen,
                    contentDescription = "Cargar audio",
                    active = playlist.isNotEmpty(),
                    size = 42.dp,
                    iconSize = 20.dp,
                    onClick = { filePicker.launch(arrayOf("audio/*")) }
                )
            }

            // Carátula de vidrio ahumado
            SmokedGlassArtwork(isPlaying = isPlaying)

            // Título y subtítulo
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = currentTrackName,
                    color = TextPrimary,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (playlist.isEmpty()) "Toca la carpeta para añadir música"
                    else "Pista ${currentIndex + 1} de ${playlist.size}  •  64-Bit Float",
                    color = TextMuted,
                    fontSize = 13.sp
                )
            }

            // Barra medidora personalizada ultrafina + tiempos
            Column(modifier = Modifier.fillMaxWidth()) {
                UltraPrecisionScrubber(
                    progress = progress,
                    onProgressChange = { progress = it }
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val totalSecs = (progress * 240).toInt()
                    Text(
                        text = "%02d:%02d".format(totalSecs / 60, totalSecs % 60),
                        color = TextMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "LOSSLESS PCM",
                        color = AccentIce.copy(alpha = 0.72f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.5.sp
                    )
                    Text(
                        text = "04:00",
                        color = TextMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // Consola de botones unificada en cápsula de cristal difuminado
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(32.dp))
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(GlassSurfaceTop, GlassSurfaceBottom)
                        )
                    )
                    .border(
                        width = 1.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(GlassBorderTop, GlassBorderBottom)
                        ),
                        shape = RoundedCornerShape(32.dp)
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ConsoleIconButton(
                    icon = Icons.Rounded.Shuffle,
                    contentDescription = "Aleatorio",
                    active = isShuffle,
                    size = 40.dp,
                    iconSize = 19.dp,
                    onClick = { isShuffle = !isShuffle }
                )

                ConsoleIconButton(
                    icon = Icons.Rounded.SkipPrevious,
                    contentDescription = "Anterior",
                    active = false,
                    size = 48.dp,
                    iconSize = 28.dp,
                    isTransport = true,
                    onClick = { skipPrevious() }
                )

                ConsolePlayButton(
                    isPlaying = isPlaying,
                    onClick = { isPlaying = !isPlaying }
                )

                ConsoleIconButton(
                    icon = Icons.Rounded.SkipNext,
                    contentDescription = "Siguiente",
                    active = false,
                    size = 48.dp,
                    iconSize = 28.dp,
                    isTransport = true,
                    onClick = { skipNext() }
                )

                ConsoleIconButton(
                    icon = if (repeatMode == 2) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    contentDescription = "Repetir",
                    active = repeatMode > 0,
                    size = 40.dp,
                    iconSize = 19.dp,
                    onClick = { repeatMode = (repeatMode + 1) % 3 }
                )
            }
        }
    }
}

@Composable
private fun UltraPrecisionScrubber(
    progress: Float,
    onProgressChange: (Float) -> Unit
) {
    var isDragging by remember { mutableStateOf(false) }

    val trackHeight by animateDpAsState(
        targetValue = if (isDragging) 6.dp else 3.5.dp,
        animationSpec = tween(durationMillis = 150),
        label = "scrubberHeight"
    )
    val thumbRadius by animateDpAsState(
        targetValue = if (isDragging) 7.dp else 4.5.dp,
        animationSpec = tween(durationMillis = 150),
        label = "scrubberThumb"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val newProgress = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onProgressChange(newProgress)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { isDragging = true },
                    onDragEnd = { isDragging = false },
                    onDragCancel = { isDragging = false },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val newProgress = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onProgressChange(newProgress)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val h = trackHeight.toPx()
            val yCenter = size.height / 2f
            val activeWidth = size.width * progress.coerceIn(0f, 1f)

            // Pista base translúcida
            drawRoundRect(
                color = Color.White.copy(alpha = 0.12f),
                topLeft = Offset(0f, yCenter - h / 2f),
                size = Size(size.width, h),
                cornerRadius = CornerRadius(h / 2f, h / 2f)
            )

            // Pista activa con degradado fino
            if (activeWidth > 0f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            AccentIce.copy(alpha = 0.65f),
                            TextPrimary
                        )
                    ),
                    topLeft = Offset(0f, yCenter - h / 2f),
                    size = Size(activeWidth, h),
                    cornerRadius = CornerRadius(h / 2f, h / 2f)
                )
            }

            // Halo difuminado en el punto de lectura
            drawCircle(
                color = AccentIce.copy(alpha = if (isDragging) 0.32f else 0.16f),
                radius = thumbRadius.toPx() * 2.1f,
                center = Offset(activeWidth, yCenter)
            )

            // Punto de posición minimalista
            drawCircle(
                color = TextPrimary,
                radius = thumbRadius.toPx(),
                center = Offset(activeWidth, yCenter)
            )
        }
    }
}

@Composable
private fun SmokedGlassArtwork(isPlaying: Boolean) {
    val cardScale by animateFloatAsState(
        targetValue = if (isPlaying) 1.015f else 0.985f,
        animationSpec = tween(durationMillis = 600, easing = FastOutSlowInEasing),
        label = "artworkScale"
    )

    Box(
        modifier = Modifier
            .size(274.dp)
            .scale(cardScale)
            .shadow(
                elevation = if (isPlaying) 28.dp else 14.dp,
                shape = RoundedCornerShape(30.dp),
                ambientColor = AmbientMidnight.copy(alpha = 0.5f),
                spotColor = Color.Black
            )
            .clip(RoundedCornerShape(30.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.09f),
                        Color.White.copy(alpha = 0.025f)
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(GlassBorderTop, GlassBorderBottom)
                ),
                shape = RoundedCornerShape(30.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(164.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            AccentIce.copy(alpha = if (isPlaying) 0.13f else 0.05f),
                            Color.Transparent
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Album,
                contentDescription = null,
                tint = TextPrimary.copy(alpha = if (isPlaying) 0.82f else 0.40f),
                modifier = Modifier.size(84.dp)
            )
        }
    }
}

@Composable
private fun ConsolePlayButton(
    isPlaying: Boolean,
    onClick: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.93f else 1f,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "consolePlayScale"
    )

    Box(
        modifier = Modifier
            .size(64.dp)
            .scale(scale)
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.verticalGradient(
                    colors = if (isPlaying) {
                        listOf(
                            AccentIce.copy(alpha = 0.28f),
                            AccentIce.copy(alpha = 0.14f)
                        )
                    } else {
                        listOf(
                            Color.White.copy(alpha = 0.20f),
                            Color.White.copy(alpha = 0.09f)
                        )
                    }
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        if (isPlaying) AccentIce.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.35f),
                        Color.White.copy(alpha = 0.08f)
                    )
                ),
                shape = RoundedCornerShape(22.dp)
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
            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (isPlaying) "Pausar" else "Reproducir",
            tint = if (isPlaying) AccentIce else TextPrimary,
            modifier = Modifier.size(34.dp)
        )
    }
}

@Composable
private fun ConsoleIconButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    size: Dp,
    iconSize: Dp,
    isTransport: Boolean = false,
    onClick: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.90f else 1f,
        animationSpec = tween(durationMillis = 110, easing = FastOutSlowInEasing),
        label = "consoleIconScale"
    )

    val tint by animateColorAsState(
        targetValue = when {
            active -> AccentIce
            isPressed -> AccentIce
            isTransport -> TextPrimary.copy(alpha = 0.92f)
            else -> TextMuted
        },
        animationSpec = tween(durationMillis = 150),
        label = "consoleIconTint"
    )

    Box(
        modifier = Modifier
            .size(size)
            .scale(scale)
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (active) AccentIce.copy(alpha = 0.12f)
                else if (isPressed) Color.White.copy(alpha = 0.08f)
                else Color.Transparent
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
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}
