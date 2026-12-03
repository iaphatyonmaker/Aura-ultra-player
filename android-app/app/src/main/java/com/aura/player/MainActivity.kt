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

// Paleta Glassmorphism Oscuro Maduro (Obsidiana, Cristal Ahumado, Platino y Azul Pizarra)
private val BgObsidian = Color(0xFF07090D)
private val AmbientSlateBlue = Color(0xFF2B4C7E)
private val AmbientWarmSilver = Color(0xFF4A5568)
private val GlassFillTop = Color(0xFFFFFFFF).copy(alpha = 0.09f)
private val GlassFillBottom = Color(0xFFFFFFFF).copy(alpha = 0.03f)
private val GlassStrokeTop = Color(0xFFFFFFFF).copy(alpha = 0.22f)
private val GlassStrokeBottom = Color(0xFFFFFFFF).copy(alpha = 0.05f)
private val PlatinumAccent = Color(0xFFDCE6F2)
private val SoftIceAccent = Color(0xFF93C5FD)
private val TextPrimary = Color(0xFFF8FAFC)
private val TextSecondary = Color(0xFF94A3B8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val coreReady = AudioBridge.nativeInit()
        val precisionBits = if (coreReady) AudioBridge.nativeGetPrecisionBits() else 0

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                AuraGlassPlayerScreen(
                    coreReady = coreReady,
                    precisionBits = precisionBits
                )
            }
        }
    }
}

@Composable
fun AuraGlassPlayerScreen(coreReady: Boolean, precisionBits: Int) {
    var isPlaying by remember { mutableStateOf(false) }
    var isShuffle by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(0) } // 0: Off, 1: All, 2: One
    var progress by remember { mutableFloatStateOf(0.24f) }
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

    // Respiración difuminada muy suave y madura en el fondo
    val ambientTransition = rememberInfiniteTransition(label = "glassAmbient")
    val drift by ambientTransition.animateFloat(
        initialValue = -0.06f,
        targetValue = 0.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 9000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ambientDrift"
    )
    val ambientAlpha by animateFloatAsState(
        targetValue = if (isPlaying) 0.34f else 0.18f,
        animationSpec = tween(durationMillis = 900, easing = FastOutSlowInEasing),
        label = "ambientAlpha"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgObsidian)
    ) {
        // Capa atmosférica difuminada (Blur ambiental sutil y elegante)
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        AmbientSlateBlue.copy(alpha = ambientAlpha),
                        Color.Transparent
                    ),
                    center = Offset(size.width * (0.35f + drift), size.height * 0.28f),
                    radius = size.width * 0.95f
                ),
                radius = size.width * 0.95f,
                center = Offset(size.width * (0.35f + drift), size.height * 0.28f)
            )

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        AmbientWarmSilver.copy(alpha = ambientAlpha * 0.65f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * (0.68f - drift), size.height * 0.72f),
                    radius = size.width * 0.90f
                ),
                radius = size.width * 0.90f,
                center = Offset(size.width * (0.68f - drift), size.height * 0.72f)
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
            // Barra superior translúcida
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = Color.White.copy(alpha = 0.05f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(
                        width = 1.dp,
                        brush = Brush.verticalGradient(listOf(GlassStrokeTop, GlassStrokeBottom))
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
                                .background(if (coreReady) SoftIceAccent else TextSecondary)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (coreReady) "DIRECT ${precisionBits}-BIT" else "STANDBY",
                            color = PlatinumAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 1.2.sp
                        )
                    }
                }

                GlassIconButton(
                    icon = Icons.Rounded.FolderOpen,
                    contentDescription = "Cargar audio",
                    active = playlist.isNotEmpty(),
                    size = 44.dp,
                    iconSize = 20.dp,
                    onClick = { filePicker.launch(arrayOf("audio/*")) }
                )
            }

            // Tarjeta de carátula tipo cristal ahumado con halo difuminado
            GlassArtworkCard(isPlaying = isPlaying)

            // Información de pista con tipografía limpia y aireada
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
                    text = if (playlist.isEmpty()) "Selecciona tus archivos FLAC o Hi-Res"
                    else "Pista ${currentIndex + 1} de ${playlist.size}  •  64-Bit Floating Point",
                    color = TextSecondary,
                    fontSize = 13.sp
                )
            }

            // Barra de progreso minimalista y translúcida
            Column(modifier = Modifier.fillMaxWidth()) {
                Slider(
                    value = progress,
                    onValueChange = { progress = it },
                    colors = SliderDefaults.colors(
                        thumbColor = TextPrimary,
                        activeTrackColor = PlatinumAccent,
                        inactiveTrackColor = Color.White.copy(alpha = 0.12f)
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val totalSecs = (progress * 240).toInt()
                    Text(
                        text = "%02d:%02d".format(totalSecs / 60, totalSecs % 60),
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "LOSSLESS",
                        color = TextSecondary.copy(alpha = 0.8f),
                        fontSize = 11.sp,
                        letterSpacing = 1.4.sp
                    )
                    Text(
                        text = "04:00",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                }
            }

            // Controles de transporte en cristal ahumado
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassIconButton(
                    icon = Icons.Rounded.Shuffle,
                    contentDescription = "Aleatorio",
                    active = isShuffle,
                    size = 44.dp,
                    iconSize = 20.dp,
                    onClick = { isShuffle = !isShuffle }
                )

                GlassTransportButton(
                    icon = Icons.Rounded.SkipPrevious,
                    contentDescription = "Anterior",
                    size = 60.dp,
                    iconSize = 30.dp,
                    onClick = { skipPrevious() }
                )

                GlassPlayButton(
                    isPlaying = isPlaying,
                    onClick = { isPlaying = !isPlaying }
                )

                GlassTransportButton(
                    icon = Icons.Rounded.SkipNext,
                    contentDescription = "Siguiente",
                    size = 60.dp,
                    iconSize = 30.dp,
                    onClick = { skipNext() }
                )

                GlassIconButton(
                    icon = if (repeatMode == 2) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    contentDescription = "Repetir",
                    active = repeatMode > 0,
                    size = 44.dp,
                    iconSize = 20.dp,
                    onClick = { repeatMode = (repeatMode + 1) % 3 }
                )
            }
        }
    }
}

@Composable
private fun GlassArtworkCard(isPlaying: Boolean) {
    val cardScale by animateFloatAsState(
        targetValue = if (isPlaying) 1.02f else 0.98f,
        animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing),
        label = "glassCardScale"
    )

    Box(
        modifier = Modifier
            .size(272.dp)
            .scale(cardScale)
            .shadow(
                elevation = if (isPlaying) 28.dp else 14.dp,
                shape = RoundedCornerShape(28.dp),
                ambientColor = AmbientSlateBlue.copy(alpha = 0.45f),
                spotColor = Color.Black
            )
            .clip(RoundedCornerShape(28.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.10f),
                        Color.White.copy(alpha = 0.03f)
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(GlassStrokeTop, GlassStrokeBottom)
                ),
                shape = RoundedCornerShape(28.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        // Reflejo interno suave
        Box(
            modifier = Modifier
                .size(160.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            SoftIceAccent.copy(alpha = if (isPlaying) 0.14f else 0.06f),
                            Color.Transparent
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Album,
                contentDescription = null,
                tint = PlatinumAccent.copy(alpha = if (isPlaying) 0.85f else 0.45f),
                modifier = Modifier.size(88.dp)
            )
        }
    }
}

@Composable
private fun GlassPlayButton(
    isPlaying: Boolean,
    onClick: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1f,
        animationSpec = tween(durationMillis = 130, easing = FastOutSlowInEasing),
        label = "glassPlayScale"
    )

    Box(
        modifier = Modifier
            .size(78.dp)
            .scale(scale)
            .shadow(
                elevation = if (isPlaying) 22.dp else 12.dp,
                shape = CircleShape,
                ambientColor = SoftIceAccent.copy(alpha = 0.35f),
                spotColor = Color.Black
            )
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFFF8FAFC),
                        Color(0xFFCBD5E1)
                    )
                )
            )
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.75f),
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
            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (isPlaying) "Pausar" else "Reproducir",
            tint = BgObsidian,
            modifier = Modifier.size(38.dp)
        )
    }
}

@Composable
private fun GlassTransportButton(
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
        targetValue = if (isPressed) 0.93f else 1f,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "glassTransportScale"
    )

    Box(
        modifier = Modifier
            .size(size)
            .scale(scale)
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        if (isPressed) Color.White.copy(alpha = 0.14f) else GlassFillTop,
                        GlassFillBottom
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(GlassStrokeTop, GlassStrokeBottom)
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
            tint = if (isPressed) SoftIceAccent else TextPrimary,
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
private fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    size: Dp,
    iconSize: Dp,
    onClick: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.92f else 1f,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "glassIconScale"
    )

    val tint by animateColorAsState(
        targetValue = if (active) SoftIceAccent else TextSecondary,
        animationSpec = tween(durationMillis = 180),
        label = "glassIconTint"
    )

    Box(
        modifier = Modifier
            .size(size)
            .scale(scale)
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        if (active) SoftIceAccent.copy(alpha = 0.16f) else GlassFillTop,
                        GlassFillBottom
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        if (active) SoftIceAccent.copy(alpha = 0.45f) else GlassStrokeTop,
                        GlassStrokeBottom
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
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}
