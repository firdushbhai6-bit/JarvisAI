package com.jarvis.ai.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.ai.R
import com.jarvis.ai.gemini.JarvisUiState
import com.jarvis.ai.persona.PersonaId
import com.jarvis.ai.ui.theme.JarvisCrimson
import com.jarvis.ai.ui.theme.JarvisCyan
import com.jarvis.ai.ui.theme.MayaRose
import com.jarvis.ai.ui.theme.MayaViolet
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Live visual state of the central AI avatar. Derived only from real app state. */
enum class AvatarState { IDLE, LISTENING, THINKING, EXECUTING, SPEAKING, ERROR }

/**
 * Pure derivation from real signals (voice engine + brain UI state).
 * EXECUTING is used only while Gemini reports "Executing <tool>...".
 */
fun avatarStateFor(
    isListening: Boolean,
    isSpeaking: Boolean,
    uiState: JarvisUiState
): AvatarState = when {
    uiState is JarvisUiState.Error -> AvatarState.ERROR
    isSpeaking -> AvatarState.SPEAKING
    uiState is JarvisUiState.Thinking && uiState.status.startsWith("Executing") ->
        AvatarState.EXECUTING
    uiState is JarvisUiState.Thinking -> AvatarState.THINKING
    isListening -> AvatarState.LISTENING
    else -> AvatarState.IDLE
}

fun avatarStateLabel(state: AvatarState): String = when (state) {
    AvatarState.IDLE -> "STANDBY"
    AvatarState.LISTENING -> "LISTENING"
    AvatarState.THINKING -> "THINKING"
    AvatarState.EXECUTING -> "EXECUTING"
    AvatarState.SPEAKING -> "SPEAKING"
    AvatarState.ERROR -> "ERROR"
}

/** Two-column dashboard on wide/landscape screens; stacked panels on narrow phones. */
fun useTwoColumnLayout(widthDp: Float, heightDp: Float): Boolean =
    widthDp >= 700f || (widthDp > heightDp && widthDp >= 600f)

/**
 * Central AI avatar.
 *
 * Two deliberately distinct geometries on one shared rendering system:
 * - JARVIS: arc-reactor — segmented rotating rings, tick ring, bright energy core.
 * - MAYA: floral-orbital — petal arcs, three tilted gyroscopic orbit rings with
 *   orbiting particles, and a soft rose/violet orb. Not a recolored reactor.
 *
 * A holographic figure of the active persona (black-backed art drawn with
 * Screen blend) floats inside the ring mechanics, so the center reads as a
 * glowing hologram avatar orbited by neon rings rather than a bare orb.
 *
 * Motion honestly reflects state: breathing idle pulse, expanding rings while
 * listening, faster rotation while thinking/executing, an approximate voice
 * waveform while speaking (no real amplitude/lip-sync is available, so none
 * is claimed), and a crimson error treatment.
 */
@Composable
fun AiAvatar(
    persona: PersonaId,
    state: AvatarState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 180.dp
) {
    val isMaya = persona == PersonaId.MAYA
    val accent = if (isMaya) MayaRose else JarvisCyan
    val coreColor = if (state == AvatarState.ERROR) JarvisCrimson else accent

    // Holographic figure art (black-backed PNGs in drawable-nodpi), drawn
    // with BlendMode.Screen so black becomes transparent over the panel:
    // the persona reads as a glowing hologram inside the orbiting rings.
    val context = LocalContext.current
    val hologram = remember(persona) {
        val resId = if (isMaya) R.drawable.avatar_maya_hologram else R.drawable.avatar_jarvis_hologram
        runCatching {
            BitmapFactory.decodeResource(context.resources, resId)?.asImageBitmap()
        }.getOrNull()
    }

    val rotationDuration = when (state) {
        AvatarState.THINKING, AvatarState.EXECUTING -> 2200
        AvatarState.LISTENING -> 5000
        AvatarState.SPEAKING -> 6500
        AvatarState.ERROR -> 15000
        AvatarState.IDLE -> 9000
    }
    val transition = rememberInfiniteTransition(label = "ai_avatar")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = rotationDuration, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rotation"
    )
    val pulse by transition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (state == AvatarState.SPEAKING) 480 else 1900
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )
    val listenPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "listen_phase"
    )
    val waveMillis by transition.animateFloat(
        initialValue = 0f,
        targetValue = 3000f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_clock"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .semantics { contentDescription = "AI avatar. Tap to start or stop listening." }
            .clickable { onClick() }
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val radius = this.size.minDimension / 2f
            val strokeWide = radius * 0.055f
            val strokeThin = radius * 0.032f

            // Shared halo (breathing glow)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(coreColor.copy(alpha = 0.20f), Color.Transparent),
                    center = center,
                    radius = radius * pulse
                ),
                radius = radius * pulse,
                center = center
            )

            // Listening: expanding rings
            if (state == AvatarState.LISTENING) {
                for (i in 0..1) {
                    val phase = (listenPhase + i * 0.5f) % 1f
                    drawCircle(
                        color = coreColor.copy(alpha = (1f - phase) * 0.45f),
                        radius = radius * (0.55f + phase * 0.45f),
                        center = center,
                        style = Stroke(width = strokeThin)
                    )
                }
            }

            if (isMaya) {
                drawMayaAvatar(center, radius, rotation, pulse, state, coreColor, strokeWide, strokeThin)
            } else {
                drawJarvisAvatar(center, radius, rotation, pulse, state, coreColor, strokeWide, strokeThin)
            }

            // Holographic figure over the ring mechanics: Screen blend makes
            // the art's black background transparent, so the glowing bust
            // floats inside the orbiting rings (which stay visible around
            // the silhouette). Scale breathes gently with the pulse.
            hologram?.let { bmp ->
                val dstH = radius * 2f * 1.1f * pulse
                val dstW = dstH * (bmp.width.toFloat() / bmp.height.toFloat())
                drawImage(
                    image = bmp,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(bmp.width, bmp.height),
                    dstOffset = IntOffset(
                        (center.x - dstW / 2f).toInt(),
                        (center.y - dstH / 2f).toInt()
                    ),
                    dstSize = IntSize(
                        dstW.toInt().coerceAtLeast(1),
                        dstH.toInt().coerceAtLeast(1)
                    ),
                    alpha = 0.97f,
                    blendMode = BlendMode.Screen
                )
            }

            // Speaking: approximate radial waveform (honest animation, not lip-sync)
            if (state == AvatarState.SPEAKING) {
                val bars = 28
                for (i in 0 until bars) {
                    val angle = (i.toFloat() / bars) * 2f * PI.toFloat()
                    val w = abs(sin(waveMillis * 0.006f + i * 0.85f)).toFloat()
                    val len = radius * (0.06f + w * 0.16f)
                    val inner = radius * 0.98f
                    val outer = inner + len
                    drawLine(
                        color = coreColor.copy(alpha = 0.35f + w * 0.6f),
                        start = Offset(center.x + cos(angle) * inner, center.y + sin(angle) * inner),
                        end = Offset(center.x + cos(angle) * outer, center.y + sin(angle) * outer),
                        strokeWidth = strokeThin * 1.4f,
                        cap = StrokeCap.Round
                    )
                }
            }
        }

        Text(
            modifier = Modifier.align(Alignment.BottomCenter),
            text = avatarStateLabel(state),
            color = coreColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.3.sp
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawJarvisAvatar(
    center: Offset,
    radius: Float,
    rotation: Float,
    pulse: Float,
    state: AvatarState,
    coreColor: Color,
    strokeWide: Float,
    strokeThin: Float
) {
    val deepBlue = Color(0xFF0047AB)

    // Tick ring (static, faint)
    val ticks = 60
    for (i in 0 until ticks) {
        val angle = (i.toFloat() / ticks) * 2f * PI.toFloat()
        val longTick = i % 5 == 0
        val r1 = radius * 1.0f
        val r2 = radius * if (longTick) 0.93f else 0.965f
        drawLine(
            color = coreColor.copy(alpha = if (longTick) 0.5f else 0.22f),
            start = Offset(center.x + cos(angle) * r1, center.y + sin(angle) * r1),
            end = Offset(center.x + cos(angle) * r2, center.y + sin(angle) * r2),
            strokeWidth = strokeThin * 0.7f
        )
    }

    // Outer segmented ring (rotating; jittered segments on error)
    val segments = 12
    for (i in 0 until segments) {
        val jitter = if (state == AvatarState.ERROR) sin(i * 7.3).toFloat() * 3.5f else 0f
        drawArc(
            color = coreColor.copy(alpha = 0.9f),
            startAngle = rotation + i * 30f + jitter,
            sweepAngle = 18f,
            useCenter = false,
            topLeft = Offset(center.x - radius * 0.88f, center.y - radius * 0.88f),
            size = Size(radius * 1.76f, radius * 1.76f),
            style = Stroke(width = strokeWide, cap = StrokeCap.Round)
        )
    }

    // Inner counter-rotating arc ring
    drawArc(
        color = coreColor.copy(alpha = 0.55f),
        startAngle = -rotation * 1.4f,
        sweepAngle = 200f,
        useCenter = false,
        topLeft = Offset(center.x - radius * 0.70f, center.y - radius * 0.70f),
        size = Size(radius * 1.40f, radius * 1.40f),
        style = Stroke(width = strokeThin, cap = StrokeCap.Round)
    )
    drawArc(
        color = coreColor.copy(alpha = 0.35f),
        startAngle = -rotation * 1.4f + 180f,
        sweepAngle = 120f,
        useCenter = false,
        topLeft = Offset(center.x - radius * 0.70f, center.y - radius * 0.70f),
        size = Size(radius * 1.40f, radius * 1.40f),
        style = Stroke(width = strokeThin, cap = StrokeCap.Round)
    )

    // Energy core
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White,
                coreColor.copy(alpha = 0.95f),
                deepBlue.copy(alpha = 0.55f)
            ),
            center = center,
            radius = radius * 0.42f * pulse
        ),
        radius = radius * 0.42f * pulse,
        center = center
    )
    drawCircle(
        color = coreColor.copy(alpha = 0.8f),
        radius = radius * 0.42f,
        center = center,
        style = Stroke(width = strokeThin)
    )
    // Triangular reactor hint inside the core
    val triR = radius * 0.20f * pulse
    val triPath = androidx.compose.ui.graphics.Path().apply {
        for (k in 0..2) {
            val a = -PI / 2 + k * (2 * PI / 3)
            val p = Offset(center.x + (cos(a) * triR).toFloat(), center.y + (sin(a) * triR).toFloat())
            if (k == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
        }
        close()
    }
    drawPath(triPath, color = Color.White.copy(alpha = 0.85f), style = Stroke(width = strokeThin * 0.9f))
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawMayaAvatar(
    center: Offset,
    radius: Float,
    rotation: Float,
    pulse: Float,
    state: AvatarState,
    coreColor: Color,
    strokeWide: Float,
    strokeThin: Float
) {
    val rose = if (state == AvatarState.ERROR) coreColor else MayaRose
    val violet = if (state == AvatarState.ERROR) coreColor.copy(alpha = 0.8f) else MayaViolet
    val deep = Color(0xFF4A1042)

    // Petal ring: six soft arcs, slow counter-rotation (distinct from reactor segments)
    val petals = 6
    for (i in 0 until petals) {
        drawArc(
            color = rose.copy(alpha = 0.75f),
            startAngle = -rotation * 0.5f + i * 60f + 10f,
            sweepAngle = 38f,
            useCenter = false,
            topLeft = Offset(center.x - radius * 0.90f, center.y - radius * 0.90f),
            size = Size(radius * 1.80f, radius * 1.80f),
            style = Stroke(width = strokeWide * 1.15f, cap = StrokeCap.Round)
        )
    }

    // Three tilted gyroscopic orbit ellipses with orbiting particles
    val orbitAlpha = if (state == AvatarState.ERROR) 0.35f else 0.85f
    val tilts = listOf(-32f, 28f, 82f)
    val speeds = listOf(1.0f, -0.7f, 0.5f)
    tilts.forEachIndexed { idx, tilt ->
        val orbitColor = if (idx % 2 == 0) rose else violet
        withTransform({
            rotate(degrees = tilt + rotation * 0.12f * speeds[idx], pivot = center)
        }) {
            drawOval(
                color = orbitColor.copy(alpha = orbitAlpha),
                topLeft = Offset(center.x - radius * 0.94f, center.y - radius * 0.36f),
                size = Size(radius * 1.88f, radius * 0.72f),
                style = Stroke(width = strokeThin)
            )
        }
        // Orbiting particle on this ellipse (in the ellipse's rotated frame)
        val t = Math.toRadians((rotation * speeds[idx] + idx * 120f).toDouble())
        val ex = cos(t).toFloat() * radius * 0.94f
        val ey = sin(t).toFloat() * radius * 0.36f
        val tiltRad = Math.toRadians((tilt + rotation * 0.12f * speeds[idx]).toDouble())
        val px = center.x + (ex * cos(tiltRad) - ey * sin(tiltRad)).toFloat()
        val py = center.y + (ex * sin(tiltRad) + ey * cos(tiltRad)).toFloat()
        drawCircle(color = orbitColor, radius = strokeWide * 0.9f, center = Offset(px, py))
        drawCircle(
            color = orbitColor.copy(alpha = 0.35f),
            radius = strokeWide * 1.9f,
            center = Offset(px, py)
        )
    }

    // Central orb: soft rose-to-violet sphere with offset highlight
    val orbR = radius * 0.34f * pulse
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.95f),
                rose.copy(alpha = 0.95f),
                violet.copy(alpha = 0.85f),
                deep.copy(alpha = 0.6f)
            ),
            center = center,
            radius = orbR
        ),
        radius = orbR,
        center = center
    )
    drawCircle(
        color = Color.White.copy(alpha = 0.55f),
        radius = orbR * 0.28f,
        center = Offset(center.x - orbR * 0.35f, center.y - orbR * 0.4f)
    )
    drawCircle(
        color = rose.copy(alpha = 0.9f),
        radius = orbR,
        center = center,
        style = Stroke(width = strokeThin)
    )
}
