/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.settings

import app.morphe.patcher.patch.PatchException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The screen that holds the settings file picker (#623) is declared once, closed to other apps,
 * with no window and out of the recent apps, and names the extension class that exists.
 */
class SettingsFileManifestTest {
    private fun manifest(body: String): Document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
        ("<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\" package=\"com.facebook.katana\">" +
            body + "</manifest>").byteInputStream(),
    )

    private fun Document.screens(): List<Element> = getElementsByTagName("activity").let { list ->
        (0 until list.length).map { list.item(it) as Element }.filter { it.getAttribute("android:name") == SETTINGS_FILE_ACTIVITY }
    }

    @Test
    fun `the screen is declared once, closed to other apps and without a window`() {
        val document = manifest("<application><activity android:name=\"com.facebook.katana.LoginActivity\"/></application>")
        document.declareSettingsFile()
        document.declareSettingsFile()
        val screen = document.screens().singleOrNull() ?: error("${document.screens().size} settings file screens")
        assertEquals("false", screen.getAttribute("android:exported"))
        assertEquals("@android:style/Theme.Translucent.NoTitleBar", screen.getAttribute("android:theme"))
        assertEquals("true", screen.getAttribute("android:excludeFromRecents"))
        assertEquals("application", (screen.parentNode as Element).tagName)
    }

    @Test
    fun `the name is the extension's class`() {
        assertEquals("app.morphe.extension.facebook.settings.SettingsFileActivity", SETTINGS_FILE_ACTIVITY)
        val repo = if (File("src/main/kotlin").isDirectory) File("..") else File(".")
        val source = File(repo, "extensions/facebook/src/main/java/app/morphe/extension/facebook/settings/SettingsFileActivity.java")
        assertEquals("the extension has the class the manifest names", true, source.isFile)
    }

    @Test
    fun `a manifest without one application is refused`() {
        assertThrows(PatchException::class.java) { manifest("").declareSettingsFile() }
    }
}
