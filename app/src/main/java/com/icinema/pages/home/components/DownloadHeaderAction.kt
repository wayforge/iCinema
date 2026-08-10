package com.icinema.pages.home.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * Toolbar download entry:
 * - No count badge
 * - Icon glyph stays fixed
 * - While downloading, icon **pixels** are recolored top→bottom via SrcIn gradient
 *   (same primary blue as the outer progress ring)
 */
@Composable
internal fun DownloadHeaderAction(
    activeCount: Int,
    running: Boolean,
    progress: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val baseTint = scheme.onSurface
    val fillTint = scheme.primary
    val clamped = progress.coerceIn(0, 100)
    val active = running || activeCount > 0
    val useDeterminate = running && clamped > 0

    // Keep top→bottom color wipe looping whenever any download is active.
    val infinite = rememberInfiniteTransition(label = "downloadFill")
    val sweep by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "downloadSweep"
    )

    // Active: always animate fill. Idle: solid base (no blue).
    val fillFraction = if (active) sweep else 0f

    IconButton(onClick = onClick, modifier = modifier) {
        Box(
            modifier = Modifier.size(40.dp),
            contentAlignment = Alignment.Center
        ) {
            when {
                useDeterminate -> {
                    CircularProgressIndicator(
                        progress = { clamped / 100f },
                        modifier = Modifier.size(30.dp),
                        strokeWidth = 2.dp,
                        color = fillTint,
                        trackColor = baseTint.copy(alpha = 0.12f)
                    )
                }
                active -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(30.dp),
                        strokeWidth = 2.dp,
                        color = fillTint,
                        trackColor = baseTint.copy(alpha = 0.12f)
                    )
                }
            }

            Icon(
                imageVector = Icons.Outlined.Download,
                contentDescription = "下载管理",
                // White alpha mask; real colors come from SrcIn gradient below.
                tint = Color.White,
                modifier = Modifier
                    .size(22.dp)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithCache {
                        val brush = if (fillFraction <= 0.001f) {
                            Brush.verticalGradient(listOf(baseTint, baseTint))
                        } else if (fillFraction >= 0.999f) {
                            Brush.verticalGradient(listOf(fillTint, fillTint))
                        } else {
                            // Hard edge at fillFraction: above = primary, below = base.
                            // Soft 1px band avoids shimmer on low-dpi.
                            val edge = fillFraction
                            val soft = (2f / size.height).coerceIn(0.002f, 0.02f)
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0f to fillTint,
                                    (edge - soft).coerceAtLeast(0f) to fillTint,
                                    edge to baseTint,
                                    1f to baseTint
                                )
                            )
                        }
                        onDrawWithContent {
                            drawContent()
                            drawRect(brush = brush, blendMode = BlendMode.SrcIn)
                        }
                    }
            )
        }
    }
}
