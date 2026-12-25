package com.vibeplayer.ui.common

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.vibeplayer.R

/** Search box for a top bar title slot; focused (keyboard up) when it appears. */
@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(placeholder) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconAction(R.drawable.ic_close, "clear_search", { onQueryChange("") }, size = 20.dp)
            }
        },
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent
        ),
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focus)
            .semantics { tag("search_field", "Search") }
    )
}

/** The top bar of a screen with a search: [title] and [actions], or the search box in their place. A start screen has no [onBack]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchTopBar(
    search: SearchState,
    placeholder: String,
    title: @Composable () -> Unit,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    TopAppBar(
        title = { if (search.active) SearchField(query = search.query, onQueryChange = { search.query = it }, placeholder = placeholder) else title() },
        navigationIcon = {
            if (onBack != null) IconAction(R.drawable.ic_arrow_back, "back", if (search.active) search::stop else onBack)
            else if (search.active) IconAction(R.drawable.ic_arrow_back, "close_search", search::stop)
        },
        actions = {
            if (!search.active) {
                IconAction(R.drawable.ic_search, "search", search::start)
                actions()
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
    )
}

/** Switches a list of videos or folders between rows and pictures. */
@Composable
internal fun GridToggle(grid: Boolean, onGridChange: (Boolean) -> Unit) = IconAction(
    if (grid) R.drawable.ic_view_list else R.drawable.ic_grid_view, if (grid) "view_list" else "view_grid", { onGridChange(!grid) }
)
