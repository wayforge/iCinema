package com.icinema.ui.brand

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import com.icinema.R

@Composable
internal fun FoldedFilmSplash(onFinished: () -> Unit) {
    val primary = colorResource(R.color.brand_primary)
    val foldColor = colorResource(R.color.brand_fold)
    val logoSize = dimensionResource(R.dimen.brand_splash_logo_size)
    val ribbon = rememberSplashPath(R.string.brand_splash_ribbon_path)
    val fold = rememberSplashPath(R.string.brand_splash_fold_path)
    val play = rememberSplashPath(R.string.brand_splash_play_path)
    val foldScale = remember { Animatable(1f) }
    val finish by rememberUpdatedState(onFinished)

    LaunchedEffect(Unit) {
        foldScale.animateTo(
            targetValue = 1f,
            animationSpec = keyframes {
                durationMillis = 760
                1f at 64 using FastOutSlowInEasing
                -0.2f at 360 using FastOutSlowInEasing
                1.08f at 620 using FastOutSlowInEasing
            }
        )
        finish()
    }

    Box(
        modifier = Modifier.fillMaxSize().testTag("folded-film-splash"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(logoSize)) {
            // Match the viewport and group transform in icinema_splash_logo.xml.
            val unit = minOf(size.width, size.height) / 108f
            translate(center.x - 36.5f * unit, center.y - 40f * unit) {
                scale(unit * 0.5f, pivot = Offset.Zero) {
                    drawPath(ribbon, primary)
                    // The fold is hinged along its top edge at y = 89 in path coordinates.
                    scale(1f, foldScale.value, pivot = Offset(0f, 89f)) {
                        drawPath(fold, foldColor)
                    }
                    drawPath(play, primary)
                }
            }
        }
    }
}

@Composable
private fun rememberSplashPath(id: Int): Path {
    val data = stringResource(id)
    return remember(data) { PathParser().parsePathString(data).toPath() }
}
