package com.icinema.pages.home.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.icinema.domain.model.Video
import com.icinema.ui.components.ICinemaPosterCard
import com.icinema.ui.theme.ICinemaDesign

@Composable
internal fun PosterCard(video: Video, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ICinemaPosterCard(
        title = video.name,
        imageUrl = video.picThumb?.takeIf { it.isNotBlank() } ?: video.pic,
        metadata = listOfNotNull(video.year?.takeIf { it.isNotBlank() },
            video.typeName?.takeIf { it.isNotBlank() }).joinToString(" · ").takeIf { it.isNotBlank() },
        onClick = onClick,
        modifier = modifier
    )
}

@Composable
internal fun VideoCardSkeleton(modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.xs)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh))
        Box(Modifier.fillMaxWidth(0.75f).height(14.dp).clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh))
    }
}
