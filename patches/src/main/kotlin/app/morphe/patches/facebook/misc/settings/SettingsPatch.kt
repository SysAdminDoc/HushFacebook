/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Built on SysAdminDoc/hushfeed (GPL-3.0).
 */
package app.morphe.patches.facebook.misc.settings

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.ImageSize
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.imageOption
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.mutableClassDefByOrNull
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.stringOption
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.coexist.MAX_APP_NAME
import app.morphe.patches.facebook.coexist.TaskLabel
import app.morphe.patches.facebook.coexist.appLabelPatch
import app.morphe.patches.facebook.coexist.clonedPackagePatch
import app.morphe.patches.facebook.coexist.forEachTaskDescriptionClass
import app.morphe.patches.facebook.coexist.labelsTaskWithAppName
import app.morphe.patches.facebook.coexist.pickedAppName
import app.morphe.patches.facebook.coexist.taskLabels
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.media.hdr.playbackFormatEvidencePatch
import app.morphe.patches.facebook.misc.appicons.LauncherIconStyle
import app.morphe.patches.facebook.misc.appicons.MAX_PICTURE_SIDE
import app.morphe.patches.facebook.misc.appicons.MIN_PICTURE_SIDE
import app.morphe.patches.facebook.misc.appicons.NotificationIconStyle
import app.morphe.patches.facebook.misc.appicons.SHARP_PICTURE_SIDE
import app.morphe.patches.facebook.misc.appicons.launcherIconPatch
import app.morphe.patches.facebook.misc.appicons.notificationIconPatch
import app.morphe.patches.facebook.misc.extension.FACEBOOK_APPLICATION
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.requireThisIntact
import app.morphe.patches.facebook.misc.resignedtrust.fbnsSignersPatch
import app.morphe.patches.facebook.misc.resignedtrust.ownSignersPatch
import app.morphe.patches.facebook.notifications.pushDiagnosticsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findMutableMethodOf
import app.morphe.util.superclassChain
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import java.util.Locale

internal const val ENTRY = "$EXTENSION_PACKAGE/settings/SettingsEntry;"

/** The activity the manifest's launcher alias targets. A manifest name is never obfuscated. */
internal const val MAIN_TAB_ACTIVITY = "Lcom/facebook/katana/activity/FbMainTabActivity;"

/**
 * Why this APK can't be patched at all, said before the settings patch changes anything, or null
 * when nothing here stands in the way. [hasApplication] says the APK's readable dex carries
 * FacebookApplication, and [mainTab] is the main tab activity as it carries it, or null.
 *
 * Meta's Facebook builds for Android 9 (arm64-v8a) and Android 8 (armeabi-v7a) ship one startup
 * dex, 4,420 classes in 580.0.0.51.74 for Android 9, and pack the rest of the code into a compressed
 * Superpack archive, `assets/secondary-program-dex-jars/store-0.dex.spo`, which the patcher can't
 * read (checked 2026-09-26: 0 of 26 patches apply). The application class is in the startup dex and
 * the main tab activity isn't, so without this the settings patch stopped saying no class of the
 * activity's hierarchy declares onCreate, which named the symptom and not the build.
 *
 * [readableClasses], when given, counts the classes the patcher could read, and the refusal says
 * how many (#630): about 4,400 for the Android 9 build, over 200,000 for the Android 11+ one, so a
 * report of it shows which build reached the patcher whatever the reporter picked.
 */
internal fun compressedCodeRefusal(hasApplication: Boolean, mainTab: ClassDef?, readableClasses: (() -> Int)? = null): String? {
    if (!hasApplication) return null
    if (mainTab != null && mainTab.methods.any { it.implementation != null }) return null
    val count = readableClasses?.invoke()?.let { classes ->
        val noun = if (classes == 1) "class" else "classes"
        "The patcher could read ${String.format(Locale.US, "%,d", classes)} $noun of code in it, where the " +
            "Android 11+ build has over 200,000. "
    }.orEmpty()
    return "This Facebook build has FacebookApplication but no readable code for FbMainTabActivity, the screen " +
        "Facebook opens on. ${count}That's what a Facebook build for Android 9 or older looks like. Meta packs all but " +
        "its startup code into a compressed archive (assets/secondary-program-dex-jars/store-0.dex.spo) that " +
        "the patcher can't read, so none of Hushfacebook's patches can apply. Hushfacebook supports Android 11 " +
        "and newer. Patch the (arm64-v8a) (Android 11+) build of Facebook instead."
}

/**
 * The first class in [type]'s hierarchy, as far as the APK carries it, that declares this
 * method with a body.
 */
internal fun declaredInHierarchy(
    type: String,
    name: String,
    vararg parameters: String,
): MutableMethod = superclassChain(type)
    .mapNotNull { mutableClassDefByOrNull(it) }
    .firstNotNullOfOrNull { classDef ->
        classDef.methods.singleOrNull { method ->
            method.name == name && method.returnType == "V" && method.implementation != null &&
                method.parameterTypes.map { it.toString() } == parameters.toList()
        }
    } ?: throw PatchException("No class of $type's hierarchy declares $name(${parameters.joinToString("")})V")

/**
 * Calls the entry's onApplicationCreate before each return-void of the application's [onCreate],
 * after Facebook's own startup: the application overrides registerActivityLifecycleCallbacks, and
 * the override is only safe to call once Facebook has set itself up. Each call goes in at the
 * return's label, so a branch that jumps straight to a return runs it too (590's one return is
 * reached by falling through, but a build that jumps to it would otherwise skip the call).
 */
internal fun hookApplicationCreateReturns(onCreate: MutableMethod) {
    val returns = onCreate.implementation!!.instructions.withIndex()
        .filter { it.value.opcode == Opcode.RETURN_VOID }
        .map { it.index }
    if (returns.isEmpty()) throw PatchException("${onCreate.definingClass}.onCreate never returns")
    onCreate.requireThisIntact("Hushfacebook settings", returns)
    returns.asReversed().forEach { index ->
        onCreate.addInstructionsAtControlFlowLabel(
            index,
            "invoke-static/range { p0 .. p0 }, $ENTRY->onApplicationCreate(Landroid/content/Context;)V",
        )
    }
}

/**
 * Makes the Hushfacebook screen reachable two ways. Inside Facebook, a long press on the Facebook
 * logo at the top of the home feed opens it, and so does one on the title bar at the top of the
 * other tabs (#374). From the home screen, a long-press shortcut on
 * Facebook's launcher icon opens Facebook with an extra, the activity reports it, and the screen
 * opens over the next Facebook activity to resume. Every name used here is a manifest component,
 * a framework override or call, or a class name and trace string Facebook keeps. The one screen it
 * adds to the manifest holds the settings file picker (see SettingsFile.kt, #623).
 */
@Suppress("unused")
val settingsPatch = patch(
    name = "Hushfacebook settings",
    description = "Adds Hushfacebook settings to Facebook, where you turn features on or off, pause Hushfacebook " +
        "and back up your choices. To open them, long-press the Facebook logo at the top of your feed, the " +
        "title at the top of another tab, or Facebook's app icon. Its App name option shows a name you pick under the icon, Icon style can make " +
        "the icon Hushfacebook's logo in color or black and white, Icon picture and Icon background use your own picture " +
        "(PNG or SVG) and color, and Notification icon puts Hushfacebook's H on notifications. Other patches need it, " +
        "so keep it selected.",
    default = true,
) {
    category("Settings")
    val appName by stringOption(
        key = "appName",
        default = null,
        title = "App name",
        description = "A name to show under the app icon, in App info and in recent apps instead of Facebook, up to $MAX_APP_NAME " +
            "characters, so this copy is easy to tell apart. Leave it empty to keep Facebook's name. It only changes " +
            "the name. Clone app is what lets a copy install next to the official Facebook.",
    )
    val iconStyle by stringOption(
        key = "iconStyle",
        default = LauncherIconStyle.FACEBOOK.key,
        values = LauncherIconStyle.entries.associate { it.label to it.key },
        title = "Icon style",
        description = "Facebook colors keeps the home screen icon as it is. Hushfacebook draws Hushfacebook's blue H " +
            "logo instead, so this copy is easy to tell apart from the official app, and its white on black and black on " +
            "white versions draw the H alone. White on black and Black on white draw Facebook's \"f\" in one color on a " +
            "plain icon. Themed icons on Android 13 and up still work.",
    )
    val iconBackground by stringOption(
        key = "iconBackground",
        default = null,
        title = "Icon background",
        description = "A color like #1E88E5 to put behind the icon's logo, or behind your picture, instead of the " +
            "style's own. Leave it empty to keep the style's.",
    )
    // Morphe Manager 2.10.2 and up offer an image picker for this option. imageOption's default check
    // always passes, so a picture that can't be used is left out with a warning in the patch log (#592).
    val iconPicture by imageOption(
        key = "iconPicture",
        default = null,
        title = "Icon picture",
        description = "A PNG or SVG picture of your own to use as the home screen icon instead of the style's logo. " +
            "It fills the middle of the icon, and your home screen rounds its corners to the same shape as every " +
            "other icon. A PNG can be any shape from $MIN_PICTURE_SIDE to $MAX_PICTURE_SIDE pixels a side and stays sharp " +
            "from $SHARP_PICTURE_SIDE up. An SVG has to be shapes in plain colors: text, gradients and pictures inside " +
            "it can't be drawn. If the picture can't be used, the patch log says why and the icon is patched without " +
            "it. With a picture, the style only sets the color behind it and there's no themed icon. A folder works " +
            "too when the picture is the only one in it or is named icon.png or icon.svg. Leave it empty to keep the logo.",
        required = false,
        allowedExtensions = listOf("png", "svg"),
        recommendedSize = ImageSize(512, 512),
    )
    val notificationIcon by stringOption(
        key = "notificationIcon",
        default = NotificationIconStyle.FACEBOOK.key,
        values = NotificationIconStyle.entries.associate { it.label to it.key },
        title = "Notification icon",
        description = "Facebook keeps Facebook's \"f\" on notifications and in the status bar. Hushfacebook puts " +
            "Hushfacebook's H there instead. Icons that show what a notification is about, like a friend request's, stay.",
    )
    // The name goes into the manifest and the resources, which only a resource patch can write.
    dependsOn(appLabelPatch { appName })
    // So does the icon's look (#278, #467).
    dependsOn(launcherIconPatch(iconStyle = { iconStyle }, iconBackground = { iconBackground }, iconPicture = { iconPicture }))
    // And the notification icon's (#467). See NotificationIconStyle.kt.
    dependsOn(notificationIconPatch { notificationIcon })
    // The settings page's header shows Hushfacebook's logo, which ships with this patch into
    // drawable-nodpi. See SettingsLogo.kt.
    dependsOn(settingsLogoPatch)
    // Export settings and Import settings open the file picker from a screen of their own, which
    // Android brings back with the answer even after it ended Facebook (#623). See SettingsFile.kt.
    dependsOn(settingsFilePatch)
    dependsOn(facebookExtensionPatch)
    // Every patch depends on this one, so a copy renamed with Clone app works whatever is picked,
    // and the patches Morphe runs before Clone app bring it in early enough. See ClonedPackage.kt.
    dependsOn(clonedPackagePatch)
    // With Debug logging on, a report names the video formats Facebook's decoders were set up
    // with, so it says whether a video was HDR whatever was picked. See PlaybackFormatEvidencePatch.kt.
    dependsOn(playbackFormatEvidencePatch)
    // With Debug logging on, a module download's line says what Facebook's downloader did before
    // its screen closed (#168). See ModuleDownloadEvidencePatch.kt.
    dependsOn(moduleDownloadEvidencePatch)
    // Google Play can't serve a re-signed build's game modules, so Facebook's own downloader fetches
    // them, whatever was picked (#168). See ModuleDownloaderPatch.kt.
    dependsOn(moduleDownloaderPatch)
    // A re-signed build's push service rejects Facebook and restarts itself in a loop unless its
    // signer read gets the original certificate, whatever was picked. See FbnsSignersPatch.kt.
    dependsOn(fbnsSignersPatch)
    // A re-signed build doesn't trust its own package, so screens Facebook guards, a Marketplace
    // listing from the feed among them, don't open unless its signers reader gets the original
    // certificate, whatever was picked (#676). See ownSignersPatch in RestoreTrustPatch.kt.
    dependsOn(ownSignersPatch)
    // Fixed private outcomes from the notification process are readable in the main report.
    dependsOn(pushDiagnosticsPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        // A build whose code the patcher can't read is refused first, naming the build it most
        // likely is, before anything in it changes.
        compressedCodeRefusal(classDefByOrNull(FACEBOOK_APPLICATION) != null, classDefByOrNull(MAIN_TAB_ACTIVITY)) {
            var classes = 0
            classDefForEach { classes++ }
            classes
        }?.let { throw PatchException(it) }

        hookApplicationCreateReturns(declaredInHierarchy(FACEBOOK_APPLICATION, "onCreate"))

        declaredInHierarchy(MAIN_TAB_ACTIVITY, "onCreate", "Landroid/os/Bundle;").addInstruction(
            0,
            "invoke-static/range { p0 .. p0 }, $ENTRY->onActivityCreate(Landroid/app/Activity;)V",
        )
        declaredInHierarchy(MAIN_TAB_ACTIVITY, "onNewIntent", "Landroid/content/Intent;").addInstruction(
            0,
            "invoke-static/range { p0 .. p1 }, $ENTRY->onNewIntent(Landroid/app/Activity;Landroid/content/Intent;)V",
        )

        // Facebook pushes its own shortcuts at rank 0 whenever it posts some notifications, and the
        // newest push goes first, so the shortcut above ended up last, where a launcher that shows
        // only a few cut it off. Each of those calls now goes through the extension, which puts it
        // back in front afterwards. Framework names only, which the obfuscator keeps.
        rerouteShortcutCalls()

        // Some launchers have no shortcut menu at all (#2), so there's a way in from inside
        // Facebook too: the call that gives the feed's Facebook logo its touch listener goes
        // through the extension, which gives the logo a long press that opens the screen.
        hookLogoLongPress()
        // The other tabs show a menu button and a title in that bar, with no logo (#374), so every new title bar is
        // handed to the extension too, which gives the bar the same long press.
        hookTitleBarLongPress()
        // A title Facebook gave a tap takes the touch before that listener hears it (#691), so the bar also shows the
        // extension each touch on its way in.
        hookTitleBarTouches()

        // A picked App name also goes on the task, the label the recent apps screen shows, which
        // Facebook sets from its brand string. See AppLabel.kt.
        if (pickedAppName(appName) != null) {
            val labels = mutableListOf<TaskLabel>()
            forEachTaskDescriptionClass { if (!it.type.startsWith(EXTENSION_CLASSES)) labels += taskLabels(it) }
            if (labels.isEmpty()) throw PatchException("Hushfacebook settings, App name: Facebook makes no task description from a label")
            // Highest index first, so the ones before it in the same method stay where they were.
            for (label in labels.sortedByDescending { it.at }) {
                mutableClassDefBy(label.method.definingClass).findMutableMethodOf(label.method)
                    .labelsTaskWithAppName(label.at, label.label)
            }
        }
    }
}
