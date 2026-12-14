package com.icinema.pages.home.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.icinema.R
import com.icinema.ui.theme.ICinemaDesign
import com.icinema.ui.theme.pageGutter

@Composable
internal fun PageHeader(sectionTitle: String, modifier: Modifier = Modifier, actions: @Composable () -> Unit = {}) {
    // Root tabs share the same left-aligned brand header.
    BoxWithConstraints(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = ICinemaDesign.sizes.topBarMin)
            .padding(horizontal = pageGutter(maxWidth)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.xs)) {
            Image(painterResource(R.drawable.icinema_splash_logo), null,
                Modifier.size(32.dp).graphicsLayer { scaleX = 2f; scaleY = 2f })
            Text(sectionTitle, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            actions()
        }
    }
}
