package com.vibeplayer.ui.common

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId

/**
 * [tag] is the name the phone checks (tools/devcheck) find a control by; Android sees it as a resource id. [spoken] is what a screen
 * reader says. Without it the reader takes the texts inside, so only controls that are just an icon need one.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun SemanticsPropertyReceiver.tag(tag: String, spoken: String? = null) {
    testTag = tag
    testTagsAsResourceId = true
    if (spoken != null) contentDescription = spoken
}

/** "clear_search" -> "Clear search": the words for an icon whose tag says it already. */
internal fun spokenOf(tag: String): String = tag.replace('_', ' ').replaceFirstChar { it.uppercase() }
