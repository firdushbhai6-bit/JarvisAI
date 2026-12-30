package com.jarvis.ai.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.ai.ui.theme.JarvisAmber
import com.jarvis.ai.ui.theme.JarvisCrimson
import com.jarvis.ai.ui.theme.JarvisCyan
import com.jarvis.ai.ui.theme.JarvisGreen

@Composable
fun ArcReactorCore(
    isListening: Boolean,
    isSpeaking: Boolean,
    isThinking: Boolean,
    isScreenWatching: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "arc_reactor")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isListening || isThinking) 2400 else 7000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rotation"
    )
    val pulse by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isSpeaking) 450 else 1300),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    val coreColor = when {
        isListening -> JarvisGreen
        isSpeaking -> JarvisAmber
        isThinking -> Color(0xFF80D8FF)
        isScreenWatching -> JarvisCrimson
        else -> JarvisCyan
    }

    val labelText = when {
        isListening -> "LISTENING"
        isSpeaking -> "SPEAKING"
        isThinking -> "THINKING"
        else -> "TAP MIC"
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(164.dp)
            .clickable { onClick() }
    ) {
        Canvas(modifier = Modifier.size(164.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension / 2f

            // Outer glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(coreColor.copy(alpha = 0.28f), Color.Transparent),
                    center = center,
                    radius = radius * pulse
                ),
                radius = radius * pulse,
                center = center
            )

            // Outer segmented ring
            drawArc(
                color = coreColor.copy(alpha = 0.85f),
                startAngle = rotation,
                sweepAngle = 240f,
                useCenter = false,
                style = Stroke(width = 5f, cap = StrokeCap.Round)
            )

            // Inner counter-rotating ring
            drawArc(
                color = coreColor.copy(alpha = 0.55f),
                startAngle = -rotation * 1.4f,
                sweepAngle = 200f,
                useCenter = false,
                topLeft = Offset(center.x - radius * 0.72f, center.y - radius * 0.72f),
                size = androidx.compose.ui.geometry.Size(radius * 1.44f, radius * 1.44f),
                style = Stroke(width = 3.5f, cap = StrokeCap.Round)
            )

            // Center core
            drawCircle(
                color = coreColor.copy(alpha = 0.22f),
                radius = radius * 0.48f * pulse,
                center = center
            )
            drawCircle(
                color = coreColor,
                radius = radius * 0.48f,
                center = center,
                style = Stroke(width = 2.5f)
            )
        }

        Text(
            text = labelText,
            color = coreColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.4.sp
        )
    }
}
