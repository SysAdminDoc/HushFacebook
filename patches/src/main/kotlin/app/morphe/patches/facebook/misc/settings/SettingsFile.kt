/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.settings

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.patch
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.executeResources
import org.w3c.dom.Document
import org.w3c.dom.Element

/** The extension's screen that holds the settings file picker, as the manifest names it. */
internal val SETTINGS_FILE_ACTIVITY = "$EXTENSION_PACKAGE/settings/SettingsFileActivity"
    .removePrefix("L").replace('/', '.')

private fun Document.all(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).mapNotNull { list.item(it) as? Element } }

/**
 * Declares the screen Export settings and Import settings open the file picker from (#623): no
 * window of its own, out of the recent apps, and closed to other apps. The picker used to answer
 * the settings page, which is gone when Android ends Facebook with the picker up, and an export
 * then stayed an empty file. Android brings this screen back with the answer instead. A second
 * run leaves the one declaration it made.
 */
internal fun Document.declareSettingsFile() {
    val application = all("application").singleOrNull()
        ?: throw PatchException("Hushfacebook settings: the manifest has no single <application>")
    if (all("activity").any { it.getAttribute("android:name") == SETTINGS_FILE_ACTIVITY }) return
    val activity = createElement("activity")
    listOf(
        "android:name" to SETTINGS_FILE_ACTIVITY,
        "android:exported" to "false",
        "android:theme" to "@android:style/Theme.Translucent.NoTitleBar",
        "android:excludeFromRecents" to "true",
        // A rotation while the picker is up must not end the screen the answer comes back to.
        "android:configChanges" to "orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden|uiMode",
    ).forEach { (name, value) -> activity.setAttribute(name, value) }
    application.appendChild(activity)
}

/** Writes the declaration. Part of the settings patch, which every other patch needs. */
internal val settingsFilePatch = patch {
    executeResources {
        document("AndroidManifest.xml").use { it.declareSettingsFile() }
    }
}
