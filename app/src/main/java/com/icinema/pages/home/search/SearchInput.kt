package com.icinema.pages.home.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import com.icinema.ui.components.ICinemaIconAction
import com.icinema.ui.components.ICinemaPrimaryButton
import com.icinema.ui.theme.ICinemaDesign
import com.icinema.ui.theme.pageContentPadding

@Composable
internal fun SearchInput(
    query: String,
    showSubmit: Boolean,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClearQuery: () -> Unit,
    fieldModifier: Modifier
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    // Keep the IME composition/selection local; only plain input text belongs in Home state.
    var editing by remember { mutableStateOf(TextFieldValue(query)) }
    LaunchedEffect(query) {
        if (query != editing.text) editing = TextFieldValue(query)
    }
    val submit = {
        if (query.isNotBlank() && editing.composition == null) {
            focusManager.clearFocus()
            keyboard?.hide()
            onSearch()
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = LocalDensity.current.fontScale >= 1.8f
        val field: @Composable (Modifier) -> Unit = { layout ->
            OutlinedTextField(
                value = editing,
                onValueChange = { editing = it; onQueryChange(it.text) },
                modifier = layout.then(fieldModifier).heightIn(min = ICinemaDesign.sizes.primaryButtonMin)
                    .semantics { contentDescription = "搜索关键词" },
                label = { Text("影片名称") },
                placeholder = { Text("搜索片名或关键词") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant),
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                trailingIcon = if (query.isEmpty()) null else ({
                    ICinemaIconAction("清空搜索内容", Icons.Outlined.Close, {
                        focusManager.clearFocus()
                        keyboard?.hide()
                        onClearQuery()
                    })
                }),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() })
            )
        }
        val button: @Composable () -> Unit = {
            if (showSubmit) ICinemaPrimaryButton("搜索", submit,
                modifier = Modifier.semantics { contentDescription = "提交搜索" })
        }
        val padding = Modifier.padding(horizontal = pageContentPadding(maxWidth), vertical = ICinemaDesign.spacing.xs)
        if (stacked) {
            Column(padding, verticalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.xs)) {
                field(Modifier.fillMaxWidth())
                button()
            }
        } else {
            Row(padding, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.xs)) {
                field(Modifier.weight(1f))
                button()
            }
        }
    }
}
