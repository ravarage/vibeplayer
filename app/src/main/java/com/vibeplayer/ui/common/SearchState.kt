package com.vibeplayer.ui.common

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/** The search in the top bar of a list. */
internal class SearchState(active: Boolean = false, query: String = "") {
    var active by mutableStateOf(active)
        private set
    var query by mutableStateOf(query)

    fun start() {
        active = true
    }

    fun stop() {
        active = false
        query = ""
    }

    companion object {
        val Saver = Saver<SearchState, List<Any>>(save = { listOf(it.active, it.query) }, restore = { SearchState(it[0] as Boolean, it[1] as String) })
    }
}

/** Kept while the phone turns; Back ends the search first. */
@Composable
internal fun rememberSearch(): SearchState {
    val search = rememberSaveable(saver = SearchState.Saver) { SearchState() }
    BackHandler(enabled = search.active, onBack = search::stop)
    return search
}
