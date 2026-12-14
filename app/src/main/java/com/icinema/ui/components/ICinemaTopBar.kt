package com.icinema.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import com.icinema.ui.theme.ICinemaDesign
import com.icinema.ui.theme.pageGutter
import kotlin.math.max

/** Insets belong to ICinemaScaffold, not to this header. Actions should use 48dp controls. */
@Composable
fun ICinemaTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    backLabel: String = "返回",
    enabled: Boolean = true,
    actions: (@Composable RowScope.() -> Unit)? = null
) {
    val sizes = ICinemaDesign.sizes
    val spacing = ICinemaDesign.spacing
    val titleStyle = MaterialTheme.typography.titleLarge
    SubcomposeLayout(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) { constraints ->
        val width = constraints.maxWidth
        // 48dp target extends 12dp on either side of the 24dp icon visual.
        val edge = (pageGutter(width.toDp()) - (sizes.touchMin - sizes.icon) / 2).roundToPx()
        val loose = Constraints(maxWidth = (width - edge * 2).coerceAtLeast(0))
        val back = subcompose("back") {
            if (onBack != null) ICinemaIconAction(backLabel, Icons.AutoMirrored.Filled.ArrowBack, onBack, enabled = enabled)
        }.firstOrNull()?.measure(loose)
        val actionRow = subcompose("actions") { Row { actions?.invoke(this) } }.single().measure(loose)
        val separateActions = actionRow.width > 0 && (fontScale >= 1.8f || actionRow.width > width / 4)
        val side = max(back?.width ?: 0, if (separateActions) 0 else actionRow.width)
        val titleWidth = (width - 2 * (edge + side + spacing.xxs.roundToPx())).coerceAtLeast(0)
        val text = subcompose("title") {
            Text(title, style = titleStyle, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        }.single().measure(Constraints(maxWidth = titleWidth))
        val headerHeight = max(sizes.topBarMin.roundToPx(), max(text.height + spacing.md.roundToPx(), back?.height ?: 0))
        val height = headerHeight + if (separateActions) actionRow.height else 0
        layout(width, constraints.constrainHeight(height)) {
            back?.placeRelative(edge, (headerHeight - back.height) / 2)
            text.placeRelative((width - text.width) / 2, (headerHeight - text.height) / 2)
            actionRow.placeRelative(width - edge - actionRow.width,
                if (separateActions) headerHeight else (headerHeight - actionRow.height) / 2)
        }
    }
}
