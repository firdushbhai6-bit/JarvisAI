package com.jarvis.ai.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import com.jarvis.ai.ui.theme.JarvisCrimson
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Cinematographic backdrop behind the central AI core: one rotating
 * dashed energy ring, one counter-rotating arc, and a small field of
 * orbiting particles. Pure Canvas drawing (no images/assets): 26 dots
 * and 2 arcs per frame is negligible CPU/RAM, and rotation speed follows
 * the SAME honest state mapping as AiAvatar (listening/thinking/
 * speaking/error), so motion never lies about activity.
 */
@Composable
fun EnergyCoreBackdrop(
    state: AvatarState,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val rotationDuration = when (state) {
        AvatarState.THINKING, AvatarState.EXECUTING -> 3000
        AvatarState.LISTENING -> 7000
        AvatarState.SPEAKING -> 9000
        AvatarState.ERROR -> 16000
        AvatarState.IDLE -> 12000
    }
    val transition = rememberInfiniteTransition(label = "lobby_energy")
    val rot by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = rotationDuration, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "energy_rotation"
    )
    val pulse by transition.animateFloat(
        initialValue = 0.7f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "energy_pulse"
    )
    // Deterministic particle field (stable across recompositions).
    val particles = remember {
        List(26) { i ->
            val r = Random(1234L + i * 977L)
            Triple(r.nextFloat(), r.nextFloat(), r.nextFloat())
        }
    }
    val ringColor = if (state == AvatarState.ERROR) JarvisCrimson else accent
    val orbitSpeed = when (state) {
        AvatarState.THINKING, AvatarState.EXECUTING -> 2.2f
        AvatarState.SPEAKING -> 1.3f
        AvatarState.LISTENING -> 1.0f
        else -> 0.6f
    }

    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val baseR = minOf(size.width, size.height) / 2f
        if (baseR <= 0f) return@Canvas

        // Outer dashed energy ring (rotates with state speed).
        drawArc(
            color = ringColor.copy(alpha = 0.5f * pulse),
            startAngle = rot,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(cx - baseR * 0.98f, cy - baseR * 0.98f),
            size = Size(baseR * 1.96f, baseR * 1.96f),
            style = Stroke(
                width = 2.5f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), rot)
            )
        )
        // Inner counter-rotating arc.
        drawArc(
            color = ringColor.copy(alpha = 0.32f * pulse),
            startAngle = -rot * 0.6f,
            sweepAngle = 300f,
            useCenter = false,
            topLeft = Offset(cx - baseR * 0.84f, cy - baseR * 0.84f),
            size = Size(baseR * 1.68f, baseR * 1.68f),
            style = Stroke(width = 1.5f)
        )
        // Orbiting particles just inside the outer ring.
        particles.forEachIndexed { idx, (radiusFrac, angleFrac, sizeFrac) ->
            val direction = if (idx % 2 == 0) 1f else -0.7f
            val angleDeg = angleFrac * 360f + rot * orbitSpeed * direction
            val rad = Math.toRadians(angleDeg.toDouble())
            val radius = baseR * (0.86f + radiusFrac * 0.12f)
            val px = cx + (cos(rad) * radius).toFloat()
            val py = cy + (sin(rad) * radius).toFloat()
            val dot = 2f + sizeFrac * 3.5f
            drawCircle(
                color = ringColor.copy(alpha = 0.35f + sizeFrac * 0.5f),
                radius = dot,
                center = Offset(px, py)
            )
        }
    }
}
