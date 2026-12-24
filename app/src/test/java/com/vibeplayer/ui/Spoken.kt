package com.vibeplayer.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import org.junit.Assert.assertEquals

/** What a screen reader says for a control; it stops at each control inside. */
private fun words(node: SemanticsNode): List<String> = with(node.config) {
    getOrNull(SemanticsProperties.ContentDescription).orEmpty() + getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
        listOfNotNull(getOrNull(SemanticsProperties.EditableText)?.text)
}.filter { it.isNotBlank() }

/** Everything on screen that can be touched has words for a screen reader, and no technical names ("play_pause"). */
fun ComposeTestRule.assertSpoken() {
    val controls = onAllNodes(SemanticsMatcher("a control") { n ->
        listOf(SemanticsActions.OnClick, SemanticsActions.SetProgress, SemanticsActions.SetText).any { it in n.config }
    }).fetchSemanticsNodes()
    val silent = controls.filter { words(it).isEmpty() }.map { it.config.getOrNull(SemanticsProperties.TestTag) ?: "${it.boundsInRoot}" }
    assertEquals("controls without words", emptyList<String>(), silent)
    val technical = onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes()
        .flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }.filter { Regex("[a-z]+(_.*)?").matches(it) }
    assertEquals("technical names read out", emptyList<String>(), technical)
}
