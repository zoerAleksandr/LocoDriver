package com.z_company.core.ui.component

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

@Composable
fun LoadingSphere(modifier: Modifier = Modifier, diameter: Dp = 116.dp) {
    val accent = MaterialTheme.colorScheme.tertiary
    val halo = remember(accent) { Brush.radialGradient(listOf(accent.copy(alpha = 0.16f), Color.Transparent)) }
    val rotation = if (ValueAnimator.areAnimatorsEnabled()) {
        rememberInfiniteTransition(label = "Loading sphere").animateFloat(
            initialValue = InitialAngle,
            targetValue = InitialAngle + (2 * PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(durationMillis = 8_000, easing = LinearEasing)),
            label = "Sphere rotation",
        )
    } else null

    Canvas(modifier.size(diameter).progressSemantics()) {
        val angle = rotation?.value ?: InitialAngle
        val spinCos = cos(angle)
        val spinSin = sin(angle)
        val radius = size.minDimension * 0.34f
        val dotRadius = size.minDimension * 0.013f
        drawCircle(brush = halo, radius = size.minDimension * 0.49f)

        for (point in SpherePoints) {
            val x = spinCos * point.x + spinSin * point.z
            val rotatedZ = spinCos * point.z - spinSin * point.x
            val y = 0.98f * point.y - 0.20f * rotatedZ
            val z = 0.20f * point.y + 0.98f * rotatedZ
            val perspective = 3.2f / (3.2f - z)
            val depth = (z + 1f) / 2f
            val alpha = (0.18f + 0.72f * depth + 0.10f * y - 0.08f * x).coerceIn(0.10f, 0.98f)
            drawCircle(
                color = accent.copy(alpha = alpha),
                radius = dotRadius * (0.58f + 0.55f * depth) * perspective,
                center = center + Offset(x * radius * perspective, -y * radius * perspective),
            )
        }
    }
}

private const val InitialAngle = -1.10f

private data class SpherePoint(val x: Float, val y: Float, val z: Float)

private const val SpherePointCount = 144

private val SpherePoints = List(SpherePointCount) { index ->
    val y = 1.0 - 2.0 * (index + 0.5) / SpherePointCount
    val radius = sqrt(1.0 - y * y)
    val angle = index * PI * (3.0 - sqrt(5.0))
    SpherePoint((radius * cos(angle)).toFloat(), y.toFloat(), (radius * sin(angle)).toFloat())
}
