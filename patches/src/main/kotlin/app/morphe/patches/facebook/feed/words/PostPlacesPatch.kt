/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.words

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patches.facebook.ads.sponsoredprofile.mutableRender
import app.morphe.patches.facebook.ads.sponsoredprofile.skipSponsoredStories
import app.morphe.patches.facebook.ads.sponsoredprofile.timelineStory
import app.morphe.patches.facebook.feed.fillStoryModelStub
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.patchLog

/** What judges a profile or Page timeline row, for the words, link and AI rules (#458, #769). */
internal const val TIMELINE_WORDS = "$EXTENSION_PACKAGE/feed/TimelineWords;->hide(Ljava/lang/Object;)Z"

/** What this patch calls itself in the patch log, whichever filter asked for it. */
internal const val POST_PLACES = "Post filters outside the News feed"

/**
 * The checks that let a post filter work outside the News feed: on profile and Page timelines, in
 * groups and in search results. Hide posts by words (#458) and Hide AI-detected posts (#769) both
 * depend on it, so each check goes in once whichever of them is in the build, and the extension
 * runs the rules of the patches that are.
 *
 * A profile's or Page's timeline draws each post with the component Hide sponsored profile posts
 * finds, and this patch puts its own check first in that render method, so either works without the
 * other. Group posts are drawn by Facebook's story component, which draws a post on every surface,
 * so a check goes first in its render method too, handed the story and the row's environment, and
 * TimelineWords' two list stubs get the getters that name the row's list (see StoryListAnchors.kt).
 * The extension judges only a group's list and a search's. Search's Posts tab and the posts in All
 * come as modules of a search results page instead, so this patch asks for the page hook Hide
 * sponsored search results and Hide Meta AI in search share, and fills TimelineWords' search stubs
 * with the module class and its post (see SearchPostAnchors.kt).
 *
 * Each of the three is optional: a build where one can't be found keeps the other two, and the
 * filters keep the News feed.
 */
internal val postPlacesPatch = patch {
    dependsOn(facebookExtensionPatch)

    execute {
        // Found before anything changes, so a place that's missing leaves the app as it was.
        val timeline = try {
            timelineStory()
        } catch (moved: PatchException) {
            patchLog.warning("$POST_PLACES: ${moved.message}. The patches go on without profile and Page timelines.")
            null
        }
        val lists = try {
            storyComponent()
        } catch (moved: PatchException) {
            patchLog.warning("${moved.message}. The patches go on without groups.")
            null
        }
        val search = try {
            searchPosts()
        } catch (moved: PatchException) {
            patchLog.warning("${moved.message}. The patches go on without search results.")
            null
        }

        if (timeline != null) mutableRender(timeline).skipSponsoredStories(timeline.unit, TIMELINE_WORDS)
        if (lists != null) {
            fillStoryModelStub(TIMELINE_WORDS_CLASS, LIST_TYPE_STUB, lists.listType)
            fillStoryModelStub(TIMELINE_WORDS_CLASS, LIST_NAME_STUB, lists.listName)
            mutableStoryRender(lists).judgeStoryRows(lists)
        }
        if (search != null) judgeSearchPosts(search)
    }
}
