/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postmenu

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.executeBytecode

/**
 * Lets people pick which rows a post's, a reel's or a story's three-dot menu shows (#475), such as
 * Interested, Not interested, Cast or Clear mode, so a stray tap can't land on one. The post menu's
 * hook is postMenuSheetHookPatch's, and this adds the reel More sheet's (ReelMenuSheetAnchors.kt)
 * and the story menu's (StoryMenuAnchors.kt). It turns
 * on the extension's rule and the list under News feed in Hushfacebook settings, where the kinds of
 * row Facebook has shown on the phone are listed beside the common ones. It works by each row's
 * kind or id, never its words, so it holds in every language. Its Open the full post menu switch
 * (#629) has a post's menu open whole where Facebook would show Save post and More options first.
 *
 * A build where the reel sheet or the story menu moved goes on without it. In the default selection,
 * but it changes nothing until rows are picked.
 */
@Suppress("unused")
val postMenuItemsPatch = patch(
    name = "Post menu items",
    description = "Lets you hide rows you never use from the three-dot menu of posts, reels and stories, such as " +
        "Interested, Not interested or Cast, so you can't tap them by accident, and put the rows you use most " +
        "on top. Nothing changes until you pick. " +
        "Two switches can also show a post's whole menu on the first tap and turn the menu to frosted glass. " +
        "They're all in Hushfacebook settings > News feed.",
) {
    category("Interface")
    dependsOn(settingsPatch, facebookExtensionPatch, postMenuSheetHookPatch)
    compatibleWith(*AppCompatibilities.facebook())

    executeBytecode {
        postMenuSheetMissing?.let { throw PatchException(it) }
        val sheet = try {
            findReelMenuSheet().also { hookReelMenuSheet(it) }
        } catch (moved: PatchException) {
            patchLog.warning("${moved.message}. A reel's More sheet keeps all its rows.")
            null
        }
        if (sheet != null) {
            try {
                val builder = findReelRowBuilder(sheet)
                try {
                    hookReelSheetLayout(findReelSheetLayout(sheet, builder), builder, sheet)
                } catch (moved: PatchException) {
                    patchLog.warning("${moved.message}. A reel's More sheet takes 3-dot menu order within each card only.")
                }
                hookReelRowBuilder(builder, sheet)
            } catch (moved: PatchException) {
                patchLog.warning("${moved.message}. A reel's More sheet keeps its top card's rows.")
            }
        }
        try {
            hookReelPreferenceHeader(findReelPreferenceHeader())
        } catch (moved: PatchException) {
            patchLog.warning("${moved.message}. A reel's More sheet keeps Interested and Not interested.")
        }
        try {
            hookStoryMenu(findStoryMenu())
        } catch (moved: PatchException) {
            patchLog.warning("${moved.message}. A story's 3-dot menu keeps all its rows.")
        }
        enableStatus("postMenuItems")
    }
}
