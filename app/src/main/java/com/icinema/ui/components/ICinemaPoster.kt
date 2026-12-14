package com.icinema.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocalMovies
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import coil.compose.AsyncImage
import com.icinema.ui.theme.ICinemaDesign

/** Blank URLs never create an image request. Use an empty fallback title when adjacent text names the artwork. */
@Composable
fun ICinemaPoster(imageUrl: String?, titleForFallback: String, modifier: Modifier = Modifier) {
    val url = imageUrl?.takeIf { it.isNotBlank() }
    var loaded by remember(url) { mutableStateOf(false) }
    Box(modifier.aspectRatio(2f / 3f).clip(MaterialTheme.shapes.small)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        if (!loaded) {
            Column(Modifier.padding(ICinemaDesign.spacing.xs), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.xs)) {
                Icon(Icons.Outlined.LocalMovies, null, Modifier.size(ICinemaDesign.sizes.iconPlay),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                if (titleForFallback.isNotBlank()) Text(titleForFallback, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        }
        if (url != null) AsyncImage(
            model = url, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(), onSuccess = { loaded = true }, onError = { loaded = false }
        )
    }
}

@Composable
fun ICinemaPosterCard(
    title: String,
    imageUrl: String?,
    metadata: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Column(modifier.heightIn(min = ICinemaDesign.sizes.touchMin).widthIn(min = ICinemaDesign.sizes.touchMin)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.xs)) {
        ICinemaPoster(imageUrl, "", Modifier.fillMaxWidth())
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (metadata != null) Text(metadata, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
