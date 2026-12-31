/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.profile

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.ads.sponsoredprofile.mutableRender
import app.morphe.patches.facebook.ads.sponsoredprofile.skipSponsoredStories
import app.morphe.patches.facebook.ads.sponsoredprofile.timelineStory
import app.morphe.patches.facebook.comments.options.GLIMPSE_BUBBLE
import app.morphe.patches.facebook.comments.options.OPTION_REPORT_TO_ADMIN
import app.morphe.patches.facebook.comments.options.glimpseHandler
import app.morphe.patches.facebook.comments.options.optionHelper
import app.morphe.patches.facebook.comments.options.optionKinds
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.resignedtrust.FB_USER_SESSION
import app.morphe.patches.facebook.misc.resignedtrust.sessionLookup
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.facebook.notifications.madeFromNothing
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.findMutableMethodOf
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method

/*
 * Delete your posts, read from 589 and 590 on 2026-12-13 (#635). The obfuscated
 * names are for reviewers; the code finds the places by kept class names and Facebook's own strings.
 *
 * Facebook's Activity log is a React Native screen, so the list of your posts comes from your own
 * profile's timeline instead: the timeline story component Hide sponsored profile posts finds draws
 * one post at a time, and its render method hands each one to OwnPosts.saw first, which answers
 * false so the row is drawn as it came. The extension keeps the posts whose first actor is you.
 *
 * A post's Delete in its own menu runs one helper (589 arm64 LX/0JXF, 590 LX/0zwV) through
 * A00(DeleteStoryMethod$Params, FbUserSession), which names itself "DeleteStoryHelper" for its
 * logs and answers a Guava future. The helper's class is public with a public constructor taking
 * nothing, so the fill makes a new one the way Mark all as read makes its controller. Its future
 * class (589 LX/04wH, 590 LX/05fP) extends AbstractFuture and implements ListenableFuture.
 * DeleteStoryMethod$Params is kept by name; the extension builds it from a Parcel, which its
 * Parcel constructor reads as the legacy API post id, the story id and the delete mode's name.
 *
 * Who can see the picked posts changes through Facebook's own save for it: PostAudienceSave.kt.
 */

private const val DELETE_POSTS_PATCH = "Delete your posts"

internal const val OWN_POSTS = "$EXTENSION_PACKAGE/profile/OwnPosts;"
internal const val OWN_POSTS_HOOK = "$OWN_POSTS->saw(Ljava/lang/Object;)Z"

/** What Facebook's story delete calls itself, in the helper's delete method. */
internal const val DELETE_STORY_HELPER = "DeleteStoryHelper"

internal const val DELETE_STORY_PARAMS = "Lcom/facebook/api/feed/method/DeleteStoryMethod\$Params;"

private const val DELETE_CONTEXT = "Landroid/content/Context;"
private const val DELETE_OBJECT = "Ljava/lang/Object;"

/** The futures a delete may answer: Guava's, or anything else that's a java Future. */
private val FUTURES = setOf(
    "Lcom/google/common/util/concurrent/ListenableFuture;",
    "Lcom/google/common/util/concurrent/AbstractFuture;",
    "Ljava/util/concurrent/Future;",
)

/** Facebook's story delete helper, its delete method, and a Context-to-session lookup. */
internal class DeleteStoryAnchors(val helper: ClassDef, val delete: Method, val session: Method)

private fun refuseDelete(message: String): Nothing = throw PatchException("$DELETE_POSTS_PATCH: $message")

/**
 * Whether [method] is the helper's delete: public, not static, (DeleteStoryMethod$Params,
 * FbUserSession) answering an object, holding [DELETE_STORY_HELPER].
 */
internal fun isDeleteStory(method: Method): Boolean =
    AccessFlags.PUBLIC.isSet(method.accessFlags) && !AccessFlags.STATIC.isSet(method.accessFlags) &&
        method.returnType.startsWith("L") &&
        method.parameterTypes.map(CharSequence::toString) == listOf(DELETE_STORY_PARAMS, FB_USER_SESSION) &&
        holdsString(method, DELETE_STORY_HELPER)

/** Whether [type] is, extends or implements one of [FUTURES], as far as this app's classes say. */
private fun answersAFuture(type: String): Boolean {
    val seen = mutableSetOf<String>()
    val pending = ArrayDeque(listOf(type))
    while (pending.isNotEmpty()) {
        val next = pending.removeFirst()
        if (next in FUTURES) return true
        if (!seen.add(next)) continue
        val classDef = classDefByOrNull(next) ?: continue
        classDef.superclass?.let { pending += it }
        pending += classDef.interfaces
    }
    return false
}

/**
 * The helper Facebook's post menu Delete runs: the one class with a delete ([isDeleteStory]) that
 * can be made from nothing, whose delete answers a future. Changes nothing.
 */
internal fun findDeleteStoryAnchors(): DeleteStoryAnchors {
    val found = classDefByStrings(DELETE_STORY_HELPER, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { classDef -> classDef.methods.filter(::isDeleteStory).map { classDef to it } }
        .filter { (classDef, _) -> madeFromNothing(classDef) }
    val (helper, delete) = found.singleOrNull() ?: refuseDelete(
        "expected one public ($DELETE_STORY_PARAMS$FB_USER_SESSION) holding \"$DELETE_STORY_HELPER\" in a class " +
            "made from nothing, found ${found.size}",
    )
    if (!answersAFuture(delete.returnType)) {
        refuseDelete("${helper.type}->${delete.name} answers ${delete.returnType}, which isn't a future the extension can wait on")
    }
    return DeleteStoryAnchors(helper, delete, sessionLookup())
}

/**
 * Fills OwnPosts' stubs. Each uses only its parameter registers: the delete stub builds the helper
 * in its spare parameter, since its empty body has no local to borrow.
 */
internal fun fillOwnPosts(anchors: DeleteStoryAnchors) {
    val extension = mutableClassDefBy(OWN_POSTS)
    fun stub(name: String, parameters: List<String>, answer: String): MutableMethod = extension.methods.singleOrNull {
        it.name == name && it.returnType == answer && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == parameters
    } ?: refuseDelete("$OWN_POSTS has no static $answer $name(${parameters.joinToString("")})")

    val session = anchors.session
    stub("userSession", listOf(DELETE_CONTEXT), DELETE_OBJECT).addInstructions(
        0,
        """
            invoke-static/range { p0 .. p0 }, ${session.definingClass}->${session.name}($DELETE_CONTEXT)$FB_USER_SESSION
            move-result-object p0
            return-object p0
        """,
    )
    val helper = anchors.helper.type
    val delete = anchors.delete
    stub("deleteStory", listOf(DELETE_OBJECT, DELETE_OBJECT, DELETE_OBJECT), DELETE_OBJECT).addInstructions(
        0,
        """
            check-cast p0, $DELETE_STORY_PARAMS
            check-cast p1, $FB_USER_SESSION
            new-instance p2, $helper
            invoke-direct { p2 }, $helper-><init>()V
            invoke-virtual { p2, p0, p1 }, $helper->${delete.name}($DELETE_STORY_PARAMS$FB_USER_SESSION)${delete.returnType}
            move-result-object p0
            return-object p0
        """,
    )
    // Last, so a stub this build couldn't fill never runs.
    stub("patched", emptyList(), "Z").returnEarly(true)
}

/**
 * In the held-comment menu Facebook offers DELETE separately from a moderator's REMOVE. The
 * former's Function0 opens the confirmation. Observe the original option and its callback without
 * changing the menu. A build without this menu keeps the post list.
 */
private fun observeHeldComments() {
    fun holders(key: String) = classDefByStrings(key, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
    val kinds = optionKinds(holders(OPTION_REPORT_TO_ADMIN).filter { owner ->
        owner.methods.any { holdsString(it, "DELETE") && holdsString(it, "REMOVE") }
    })
    if (kinds.size != 1) return
    val handler = glimpseHandler(holders(GLIMPSE_BUBBLE), kinds) ?: return
    val call = optionHelper(handler, kinds) ?: return
    val parameters = call.parameterTypes.map(CharSequence::toString)
    if (parameters.size != 6 || parameters.take(2).any { !it.startsWith("L") } ||
        parameters.drop(2) != listOf(kinds.single(), "Ljava/lang/String;", "Ljava/util/LinkedHashMap;", "Lkotlin/jvm/functions/Function0;")
    ) return
    val helper = classDefByOrNull(call.definingClass)?.methods?.singleOrNull {
        it.name == call.name && it.parameterTypes.map(CharSequence::toString) == parameters &&
            it.returnType == "V" && AccessFlags.STATIC.isSet(it.accessFlags) && it.implementation != null
    } ?: return
    val hook = "$EXTENSION_PACKAGE/profile/OwnComments;->offered(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)V"
    mutableClassDefBy(helper.definingClass).findMutableMethodOf(helper)
        .addInstructions(0, "invoke-static/range { p2 .. p5 }, $hook")
}

@Suppress("unused")
val deleteOwnPostsPatch = patch(
    // The README table check reads this literal; DELETE_POSTS_PATCH carries the same text for the messages.
    name = "Delete your posts",
    description = "Keeps a list of the posts and shares of yours that your own profile shows while you scroll " +
        "it, and deletes the ones you pick through Facebook's own Delete or changes who can see them, 3 to 6 " +
        "seconds apart, up to a daily limit you set. Nothing happens until you read the list and tap a button under it, unless you also " +
        "turn on Delete old posts on a schedule, which once a day deletes those older than the days you set, " +
        "at the same pace. Both start off. Turn them on in Hushfacebook settings > News feed, where the list is.",
) {
    category("Privacy")
    dependsOn(settingsPatch, facebookExtensionPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        val anchors = findDeleteStoryAnchors()
        val story = timelineStory()
        val audience = findAudienceSave()
        requireStatusMethod("deleteOwnPosts")
        fillOwnPosts(anchors)
        fillAudience(audience)
        mutableRender(story).skipSponsoredStories(story.unit, OWN_POSTS_HOOK)
        observeHeldComments()
        observeCommentSheetDelete()
        observeArchiveMenu()
        enableStatus("deleteOwnPosts")
    }
}
