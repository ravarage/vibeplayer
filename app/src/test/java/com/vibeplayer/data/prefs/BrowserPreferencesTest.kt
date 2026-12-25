package com.vibeplayer.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BrowserPreferencesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val preferences = BrowserPreferences(context)

    @Before
    fun empty() = runBlocking<Unit> { context.browserDataStore.edit { it.clear() } }

    @Test
    fun `nothing is stored yet`() = runBlocking {
        assertEquals(VideoSortOrder.DATE_DESC, preferences.sortOrderFlow.first())
        assertEquals(true, preferences.folderGridFlow.first())
        assertEquals(false, preferences.videoGridFlow.first())
        assertEquals(emptyList<String>(), preferences.recentLinksFlow.first())
    }

    @Test
    fun `an order this version does not know`() = runBlocking {
        preferences.setSortOrder(VideoSortOrder.SIZE_ASC)
        assertEquals(VideoSortOrder.SIZE_ASC, preferences.sortOrderFlow.first())
        context.browserDataStore.edit { it[stringPreferencesKey("video_sort_order")] = "BY_LENGTH" }
        assertEquals(VideoSortOrder.DATE_DESC, preferences.sortOrderFlow.first())
    }

    @Test
    fun `the last ten links, newest first and each once`() = runBlocking {
        for (i in 1..12) preferences.addRecentLink("http://host/$i")
        preferences.addRecentLink("http://host/5")
        preferences.removeRecentLink("http://host/12")
        assertEquals(listOf(5, 11, 10, 9, 8, 7, 6, 4, 3).map { "http://host/$it" }, preferences.recentLinksFlow.first())
    }

    @Test
    fun `a hidden folder is there once, under its new name`() = runBlocking {
        preferences.setFolderHidden(HiddenFolder("1", "old"), hidden = true)
        preferences.setFolderHidden(HiddenFolder("2", "B"), hidden = true)
        preferences.setFolderHidden(HiddenFolder("1", "new"), hidden = true)
        assertEquals(listOf(HiddenFolder("2", "B"), HiddenFolder("1", "new")), preferences.hiddenFoldersFlow.first())
        preferences.setFolderHidden(HiddenFolder("1", ""), hidden = false)
        assertEquals(listOf("B"), preferences.hiddenFoldersFlow.first().map { it.name })
    }
}
