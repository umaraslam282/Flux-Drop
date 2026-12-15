package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.DownloadStatus
import kotlin.math.PI
import kotlin.math.sin

/**
 * Kinetic circular download badge that visually adapts to every pipeline stage:
 * - QUEUED / FETCHING_INFO: Orbiting radar arcs + breathing sonar pulse
 * - DOWNLOADING: Smooth progress arc + animated falling arrow & streaming data droplets
 * - MERGING_FFMPEG: Interlocking cyan (video) & violet (audio) converging waveforms
 * - SAVING / COMPLETED: Expanding emerald glow ring + check sweep
 */
@Composable
fun DownloadKineticBadge(
    status: DownloadStatus,
    progress: Float,
    modifier: Modifier = Modifier,
    size: Dp = 54.dp
) {
    val infiniteTransition = rememberInfiniteTransition(label = "kinetic_badge")

    val rotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbit_rotation"
    )

    val dropPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "drop_phase"
    )

    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )

    val pulse by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_glow"
    )

    val smoothProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
        label = "ring_progress"
    )

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest

    val accentColor by animateColorAsState(
        targetValue = when (status) {
            DownloadStatus.MERGING_FFMPEG -> secondaryColor
            DownloadStatus.SAVING, DownloadStatus.COMPLETED -> tertiaryColor
            else -> primaryColor
        },
        animationSpec = tween(300),
        label = "badge_accent"
    )

    Canvas(modifier = modifier.size(size)) {
        val diameter = this.size.minDimension
        val strokePx = diameter * 0.085f
        val inset = strokePx / 2f + diameter * 0.04f
        val arcSize = Size(diameter - inset * 2f, diameter - inset * 2f)
        val topLeft = Offset(inset, inset)
        val center = Offset(diameter / 2f, diameter / 2f)

        // Subtle ambient core glow
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    accentColor.copy(alpha = 0.22f * pulse),
                    Color.Transparent
                ),
                center = center,
                radius = diameter * 0.48f
            ),
            radius = diameter * 0.48f,
            center = center
        )

        // Base circular track
        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )

        when (status) {
            DownloadStatus.QUEUED, DownloadStatus.FETCHING_INFO -> {
                // Dual orbiting radar arcs
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            primaryColor.copy(alpha = 0.05f),
                            primaryColor,
                            secondaryColor
                        )
                    ),
                    startAngle = rotation,
                    sweepAngle = 125f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
                drawArc(
                    color = primaryColor.copy(alpha = 0.45f),
                    startAngle = rotation + 180f,
                    sweepAngle = 55f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx * 0.7f, cap = StrokeCap.Round)
                )
                // Breathing sonar ring in center
                val sonarRadius = diameter * (0.12f + 0.16f * dropPhase)
                drawCircle(
                    color = primaryColor.copy(alpha = (1f - dropPhase) * 0.75f),
                    radius = sonarRadius,
                    center = center,
                    style = Stroke(width = strokePx * 0.55f)
                )
                drawCircle(
                    color = primaryColor,
                    radius = diameter * 0.075f,
                    center = center
                )
            }

            DownloadStatus.DOWNLOADING -> {
                // Smooth progress ring + active trailing orbit when progress is early
                if (smoothProgress > 0.015f) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            colors = listOf(primaryColor, secondaryColor, primaryColor)
                        ),
                        startAngle = -90f,
                        sweepAngle = (smoothProgress * 360f).coerceAtLeast(16f),
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round)
                    )
                } else {
                    drawArc(
                        color = primaryColor,
                        startAngle = rotation,
                        sweepAngle = 110f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round)
                    )
                }

                // Animated kinetic falling download arrow + droplets
                val travel = (dropPhase - 0.5f) * (diameter * 0.16f)
                val arrowTopY = center.y - diameter * 0.18f + travel
                val arrowTipY = center.y + diameter * 0.11f + travel
                val arrowHalfW = diameter * 0.14f
                val arrowStroke = strokePx * 0.85f

                // Trailing data droplets falling into the arrow
                for (i in 0..1) {
                    val p = (dropPhase + i * 0.5f) % 1f
                    val dotY = center.y - diameter * 0.25f + p * (diameter * 0.34f)
                    val dotAlpha = sin(p * PI).toFloat().coerceIn(0f, 1f) * 0.8f
                    drawCircle(
                        color = primaryColor.copy(alpha = dotAlpha),
                        radius = diameter * 0.032f,
                        center = Offset(center.x, dotY)
                    )
                }

                // Vertical shaft
                drawLine(
                    color = primaryColor,
                    start = Offset(center.x, arrowTopY),
                    end = Offset(center.x, arrowTipY),
                    strokeWidth = arrowStroke,
                    cap = StrokeCap.Round
                )

                // Chevron head
                val chevron = Path().apply {
                    moveTo(center.x - arrowHalfW, arrowTipY - arrowHalfW * 0.78f)
                    lineTo(center.x, arrowTipY)
                    lineTo(center.x + arrowHalfW, arrowTipY - arrowHalfW * 0.78f)
                }
                drawPath(
                    path = chevron,
                    color = primaryColor,
                    style = Stroke(
                        width = arrowStroke,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )

                // Glowing base catch tray
                val trayY = center.y + diameter * 0.21f
                drawLine(
                    color = primaryColor.copy(alpha = 0.55f + 0.45f * pulse),
                    start = Offset(center.x - diameter * 0.15f, trayY),
                    end = Offset(center.x + diameter * 0.15f, trayY),
                    strokeWidth = strokePx * 0.75f,
                    cap = StrokeCap.Round
                )
            }

            DownloadStatus.MERGING_FFMPEG -> {
                // Full luminous merge ring with orbiting violet highlight
                drawArc(
                    color = secondaryColor.copy(alpha = 0.38f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx)
                )
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(primaryColor, secondaryColor, tertiaryColor)
                    ),
                    startAngle = rotation,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )

                // Dual interlocking video (cyan) + audio (violet) sine waves fusing in center
                val startX = center.x - diameter * 0.24f
                val endX = center.x + diameter * 0.24f
                val steps = 16
                val videoWave = Path()
                val audioWave = Path()
                for (i in 0..steps) {
                    val t = i.toFloat() / steps
                    val x = startX + (endX - startX) * t
                    val envelope = sin(t * PI).toFloat()
                    val y1 = center.y + sin(t * 2f * PI + wavePhase).toFloat() * diameter * 0.13f * envelope
                    val y2 = center.y + sin(t * 2f * PI - wavePhase + PI).toFloat() * diameter * 0.13f * envelope
                    if (i == 0) {
                        videoWave.moveTo(x, y1)
                        audioWave.moveTo(x, y2)
                    } else {
                        videoWave.lineTo(x, y1)
                        audioWave.lineTo(x, y2)
                    }
                }
                drawPath(
                    path = videoWave,
                    color = primaryColor,
                    style = Stroke(width = strokePx * 0.7f, cap = StrokeCap.Round)
                )
                drawPath(
                    path = audioWave,
                    color = secondaryColor,
                    style = Stroke(width = strokePx * 0.7f, cap = StrokeCap.Round)
                )
            }

            else -> {
                // SAVING / COMPLETED: Emerald ring + check
                drawArc(
                    color = tertiaryColor,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
                val check = Path().apply {
                    moveTo(center.x - diameter * 0.14f, center.y + diameter * 0.01f)
                    lineTo(center.x - diameter * 0.03f, center.y + diameter * 0.12f)
                    lineTo(center.x + diameter * 0.16f, center.y - diameter * 0.10f)
                }
                drawPath(
                    path = check,
                    color = tertiaryColor,
                    style = Stroke(
                        width = strokePx * 0.9f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
        }
    }
}

/**
 * Precision 9dp capsule progress bar with a continuous gliding specular shimmer highlight
 * and smooth indeterminate traveling energy ribbon when waiting or FFmpeg-muxing.
 */
@Composable
fun LiquidShimmerProgressBar(
    progress: Float,
    status: DownloadStatus,
    modifier: Modifier = Modifier,
    height: Dp = 9.dp
) {
    val infiniteTransition = rememberInfiniteTransition(label = "liquid_progress")
    val shimmerOffset by infiniteTransition.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1350, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_sweep"
    )

    val smoothProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing),
        label = "bar_progress"
    )

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest

    val isIndeterminate = status == DownloadStatus.QUEUED ||
        status == DownloadStatus.FETCHING_INFO ||
        (status == DownloadStatus.DOWNLOADING && smoothProgress <= 0.015f)
    val isMerging = status == DownloadStatus.MERGING_FFMPEG
    val isSaving = status == DownloadStatus.SAVING || status == DownloadStatus.COMPLETED

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
    ) {
        val w = size.width
        val h = size.height
        val radius = CornerRadius(h / 2f, h / 2f)

        // Track background
        drawRoundRect(
            color = trackColor,
            size = size,
            cornerRadius = radius
        )

        if (isIndeterminate) {
            // Smooth traveling energy capsule
            val barWidth = w * 0.34f
            val startX = (shimmerOffset * (w + barWidth)) - barWidth
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = 0.15f),
                        primaryColor,
                        secondaryColor,
                        primaryColor.copy(alpha = 0.15f)
                    ),
                    startX = startX,
                    endX = startX + barWidth
                ),
                topLeft = Offset(startX.coerceAtLeast(0f), 0f),
                size = Size(
                    width = (startX + barWidth).coerceAtMost(w) - startX.coerceAtLeast(0f),
                    height = h
                ).let { if (it.width < 0f) Size(0f, h) else it },
                cornerRadius = radius
            )
        } else {
            val fraction = when {
                isSaving -> 1f
                isMerging -> 0.96f
                else -> smoothProgress.coerceIn(0.05f, 1f)
            }
            val filledWidth = w * fraction

            val barColors = when {
                isSaving -> listOf(primaryColor, tertiaryColor)
                isMerging -> listOf(primaryColor, secondaryColor, tertiaryColor)
                else -> listOf(primaryColor.copy(alpha = 0.82f), primaryColor, secondaryColor.copy(alpha = 0.9f))
            }

            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = barColors,
                    startX = 0f,
                    endX = filledWidth.coerceAtLeast(1f)
                ),
                size = Size(filledWidth, h),
                cornerRadius = radius
            )

            // Gliding specular shimmer wave inside the filled bar
            val glowW = (w * 0.28f).coerceAtLeast(36f)
            val glowStart = shimmerOffset * (filledWidth + glowW) - glowW
            val clampedStart = glowStart.coerceIn(0f, filledWidth)
            val clampedEnd = (glowStart + glowW).coerceIn(0f, filledWidth)
            if (clampedEnd > clampedStart) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = 0.55f),
                            Color.Transparent
                        ),
                        startX = glowStart,
                        endX = glowStart + glowW
                    ),
                    topLeft = Offset(clampedStart, 0f),
                    size = Size(clampedEnd - clampedStart, h),
                    cornerRadius = radius
                )
            }

            // Bright leading tip bead
            if (filledWidth > h) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.85f),
                    radius = h * 0.34f,
                    center = Offset(filledWidth - h * 0.5f, h / 2f)
                )
            }
        }
    }
}

/**
 * Compact 4-stage live pipeline indicator showing Fetch -> Stream -> FFmpeg -> Save
 * with a pulsing active dot and completed emerald states.
 */
@Composable
fun DownloadStageStepper(
    status: DownloadStatus,
    modifier: Modifier = Modifier
) {
    val activeStep = when (status) {
        DownloadStatus.QUEUED, DownloadStatus.FETCHING_INFO -> 0
        DownloadStatus.DOWNLOADING -> 1
        DownloadStatus.MERGING_FFMPEG -> 2
        DownloadStatus.SAVING, DownloadStatus.COMPLETED -> 3
        else -> 0
    }

    val infiniteTransition = rememberInfiniteTransition(label = "stepper_pulse")
    val dotPulse by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "active_step_pulse"
    )

    val labels = listOf("Fetch", "Download", "FFmpeg", "Save")

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        labels.forEachIndexed { index, label ->
            val isDone = index < activeStep || status == DownloadStatus.COMPLETED
            val isCurrent = index == activeStep && status != DownloadStatus.COMPLETED
            val dotColor = when {
                isDone -> MaterialTheme.colorScheme.tertiary
                isCurrent && index == 2 -> MaterialTheme.colorScheme.secondary
                isCurrent -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.outlineVariant
            }
            val textColor = when {
                isDone -> MaterialTheme.colorScheme.tertiary
                isCurrent -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(if (isCurrent) 8.dp else 6.dp)
                        .clip(CircleShape)
                        .background(
                            if (isCurrent) dotColor.copy(alpha = dotPulse) else dotColor
                        )
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = textColor,
                    maxLines = 1
                )
            }

            if (index < labels.lastIndex) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(1.5.dp)
                        .clip(CircleShape)
                        .background(
                            if (index < activeStep) {
                                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.7f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            }
                        )
                )
            }
        }
    }
}

/**
 * Animated multi-ring sonar orb with rhythmic equalizer bars shown while yt-dlp
 * inspects stream resolutions and codecs.
 */
@Composable
fun InspectPulseOrb(
    modifier: Modifier = Modifier,
    size: Dp = 64.dp
) {
    val infiniteTransition = rememberInfiniteTransition(label = "inspect_orb")
    val sweep by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1300, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "inspect_sweep"
    )
    val ripple by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1300, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "inspect_ripple"
    )
    val eqPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "inspect_eq"
    )

    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary

    Canvas(modifier = modifier.size(size)) {
        val d = this.size.minDimension
        val center = Offset(d / 2f, d / 2f)
        val stroke = d * 0.06f

        // Expanding outer ripple
        drawCircle(
            color = primary.copy(alpha = (1f - ripple) * 0.45f),
            radius = d * (0.28f + 0.20f * ripple),
            center = center,
            style = Stroke(width = stroke * 0.7f)
        )

        // Orbiting dual arcs
        val inset = d * 0.12f
        val arcSize = Size(d - inset * 2f, d - inset * 2f)
        drawArc(
            brush = Brush.sweepGradient(listOf(primary.copy(alpha = 0.1f), primary, secondary)),
            startAngle = sweep,
            sweepAngle = 150f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )

        // Animated 4-bar studio waveform in the center
        val barWidth = d * 0.055f
        val gap = d * 0.055f
        val totalW = barWidth * 4 + gap * 3
        val startX = center.x - totalW / 2f + barWidth / 2f
        for (i in 0 until 4) {
            val factor = (0.35f + 0.65f * ((sin(eqPhase + i * 1.15f) + 1f) / 2f))
            val barH = d * 0.30f * factor
            val x = startX + i * (barWidth + gap)
            drawLine(
                color = if (i % 2 == 0) primary else secondary,
                start = Offset(x, center.y - barH / 2f),
                end = Offset(x, center.y + barH / 2f),
                strokeWidth = barWidth,
                cap = StrokeCap.Round
            )
        }
    }
}
