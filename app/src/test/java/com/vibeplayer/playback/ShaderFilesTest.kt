package com.vibeplayer.playback

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShaderFilesTest {
    @Test
    fun `unpacked once for each version, and again when it broke off`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val folder = ShaderFiles.extract(context, "8")
        val names = File("src/main/assets/shaders").list()!!.sorted()
        assertEquals(names, folder.list()!!.filter { it != ".version" }.sorted())
        val one = File(folder, names.first { it.endsWith(".glsl") })
        val length = one.length()
        assertTrue(length > 0)

        one.writeText("changed")
        ShaderFiles.extract(context, "8")
        assertEquals("the same version is left alone", 7L, one.length())
        ShaderFiles.extract(context, "9")
        assertEquals("a new version brings its own", length, one.length())

        one.delete()
        File(folder, ".version").delete()
        ShaderFiles.extract(context, "9")
        assertEquals(length, one.length())
    }
}
