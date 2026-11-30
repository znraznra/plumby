package com.example.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.BasinDeepSlate
import com.example.ui.theme.BrassDark
import com.example.ui.theme.BrassGold
import com.example.ui.theme.BrassLight
import com.example.ui.theme.HydroGlow
import com.example.ui.theme.HydroTurquoise
import kotlin.math.cos
import kotlin.math.sin

/**
 * Full-screen mechanical 'valve shut' + smooth fade transition overlay between completed stages.
 * [closureProgress] animates 0f (open) -> 1f (valve fully shut) -> 0f (open onto next basin).
 */
@Composable
fun ValveShutTransitionOverlay(
    closureProgress: Float,
    isClosingPhase: Boolean,
    statusLabel: String,
    modifier: Modifier = Modifier
) {
    val p = closureProgress.coerceIn(0f, 1f)
    if (p <= 0.005f) return

    // Spin clockwise (0 -> 180 deg) when shutting, counter-clockwise when opening back up
    val wheelRotationDeg = p * 180f

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("valve_shut_transition_overlay")
            .pointerInput(Unit) {
                // Swallow stray taps during transition
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        ev.changes.forEach { it.consume() }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val halfH = h * 0.5f

            // 1. Soft screen-fade scrim behind shutters
            drawRect(
                color = Color(0xFF071217).copy(alpha = (p * 0.65f).coerceIn(0f, 0.65f)),
                topLeft = Offset.Zero,
                size = size
            )

            // 2. Top & bottom heavy slate bulkhead doors sliding tightly toward center seam
            val shutterTravel = halfH * p
            val seamTrimH = 6.dp.toPx()

            // Top bulkhead gate
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF0F222A), BasinDeepSlate)
                ),
                topLeft = Offset.Zero,
                size = Size(w, shutterTravel)
            )
            if (shutterTravel > seamTrimH) {
                drawRect(
                    brush = Brush.horizontalGradient(listOf(BrassDark, BrassGold, BrassLight, BrassGold, BrassDark)),
                    topLeft = Offset(0f, shutterTravel - seamTrimH),
                    size = Size(w, seamTrimH)
                )
            }

            // Bottom bulkhead gate
            val bottomTop = h - shutterTravel
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(BasinDeepSlate, Color(0xFF0F222A))
                ),
                topLeft = Offset(0f, bottomTop),
                size = Size(w, shutterTravel)
            )
            if (shutterTravel > seamTrimH) {
                drawRect(
                    brush = Brush.horizontalGradient(listOf(BrassDark, BrassGold, BrassLight, BrassGold, BrassDark)),
                    topLeft = Offset(0f, bottomTop),
                    size = Size(w, seamTrimH)
                )
            }
        }

        // 3. Central Brass Main Valve Wheel + Status Pill
        val wheelAlpha = ((p - 0.15f) / 0.5f).coerceIn(0f, 1f)
        if (wheelAlpha > 0.01f) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(24.dp)
            ) {
                Canvas(
                    modifier = Modifier.size(124.dp)
                ) {
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.5f
                    val center = Offset(cx, cy)
                    val outerR = size.minDimension * 0.44f * (0.78f + 0.22f * p)

                    // Outer dark housing ring
                    drawCircle(
                        color = Color(0xFF0A1920).copy(alpha = 0.92f * wheelAlpha),
                        radius = outerR + 8.dp.toPx(),
                        center = center
                    )

                    rotate(degrees = wheelRotationDeg, pivot = center) {
                        // 6 heavy brass spokes
                        for (k in 0 until 6) {
                            val angle = (k * 60.0) * (Math.PI / 180.0)
                            val end = Offset(
                                cx + cos(angle).toFloat() * (outerR * 0.88f),
                                cy + sin(angle).toFloat() * (outerR * 0.88f)
                            )
                            drawLine(
                                color = BrassDark.copy(alpha = wheelAlpha),
                                start = center,
                                end = end,
                                strokeWidth = 10.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                            drawLine(
                                color = BrassGold.copy(alpha = wheelAlpha),
                                start = center,
                                end = end,
                                strokeWidth = 6.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        }

                        // Handwheel outer brass rim
                        drawCircle(
                            color = BrassDark.copy(alpha = wheelAlpha),
                            radius = outerR,
                            center = center,
                            style = Stroke(width = 13.dp.toPx())
                        )
                        drawCircle(
                            color = BrassGold.copy(alpha = wheelAlpha),
                            radius = outerR,
                            center = center,
                            style = Stroke(width = 8.dp.toPx())
                        )
                        drawCircle(
                            color = BrassLight.copy(alpha = 0.75f * wheelAlpha),
                            radius = outerR - 2.dp.toPx(),
                            center = center,
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }

                    // Center pressurized cap
                    drawCircle(
                        color = BrassDark.copy(alpha = wheelAlpha),
                        radius = outerR * 0.34f,
                        center = center
                    )
                    drawCircle(
                        color = if (isClosingPhase) BrassLight.copy(alpha = wheelAlpha) else HydroTurquoise.copy(alpha = wheelAlpha),
                        radius = outerR * 0.22f,
                        center = center
                    )
                    drawCircle(
                        color = HydroGlow.copy(alpha = (1f - p * 0.5f) * wheelAlpha),
                        radius = outerR * 0.11f,
                        center = center
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xFF0C1C24).copy(alpha = 0.92f * wheelAlpha),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        BrassGold.copy(alpha = 0.65f * wheelAlpha)
                    )
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = BrassLight.copy(alpha = wheelAlpha),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}
