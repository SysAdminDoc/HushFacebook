/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.options

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.downloads.video.MENU
import app.morphe.patches.facebook.downloads.video.PostMenu
import app.morphe.patches.facebook.downloads.video.VIEW
import app.morphe.patches.facebook.downloads.video.callAfterMenuFill
import app.morphe.patches.facebook.downloads.video.postMenu
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.resignedtrust.FB_USER_SESSION
import app.morphe.patches.facebook.misc.resignedtrust.sessionLookup
import app.morphe.util.executeBytecode
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

private const val PATCH = "Comment sheet options (post menu block)"

private const val POST_BLOCK_CONTEXT = "Landroid/content/Context;"
private const val POST_BLOCK_OBJECT = "Ljava/lang/Object;"
private const val POST_BLOCK_CLASS_TYPE = "Ljava/lang/Class;"

internal const val POST_BLOCK = "$EXTENSION_PACKAGE/comments/PostBlock;"

/** The extension call that adds Block to a post's menu once Facebook has filled it. */
internal const val ADD_POST_BLOCK_ITEM =
    "$POST_BLOCK->add($MENU$VIEW$POST_BLOCK_OBJECT$POST_BLOCK_CLASS_TYPE$POST_BLOCK_CLASS_TYPE$POST_BLOCK_CLASS_TYPE)V"

/** The helper this patch adds to the class that builds every post menu, beside the download patches'. */
internal const val POST_BLOCK_MENU_HELPER = "hushfacebookPostBlockMenuItem"

/** The extension's stub the patch fills with Facebook's Context-to-session lookup. */
internal const val POST_BLOCK_SESSION = "userSession"

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

/**
 * Block in a post's menu (#714). A post's three-dot menu gets Block and the poster's name through
 * the place Download any video adds its item ([postMenu]), and a tap runs Block button on comments'
 * flow: Facebook's profile Block helper ([blockHelper]), which asks in Facebook's own dialog before
 * anything is blocked. The helper needs the signed-in session, so the extension's [POST_BLOCK_SESSION]
 * stub gets Facebook's own lookup of it for the menu's screen ([sessionLookup]).
 *
 * Nameless, so Comment sheet options carries it beside the other Block buttons. Everything is
 * found before anything changes, and a build missing a part keeps its menus as they were, with a
 * warning, rather than failing Comment sheet options.
 */
internal val postBlockPatch = patch {
    dependsOn(facebookExtensionPatch)

    executeBytecode {
        try {
            addPostBlock()
        } catch (failure: PatchException) {
            patchLog.warning("${failure.message}. Block in a post's menu does nothing in this build")
        } catch (failure: IllegalStateException) {
            // postMenu() checks what it reads with check(), which throws this.
            patchLog.warning("$PATCH: ${failure.message}. Block in a post's menu does nothing in this build")
        }
    }
}

private fun BytecodePatchContext.addPostBlock() {
    val block = blockHelper(
        blockHolders(BLOCK_SHEET_QUERY).flatMap { holder -> holder.methods.filter { holdsString(it, BLOCK_SHEET_QUERY) } },
        { type -> classDefByOrNull(type) },
        ::refuse,
    )
    val menu = postMenu()
    // The helper's const-class lines run in the menu builder's class.
    listOf(block.helper, block.profile, block.source).forEach { type ->
        val classDef = classDefByOrNull(type) ?: refuse("no class $type")
        if (!classReachableFrom(classDef.accessFlags, type, menu.creatorType)) {
            refuse("$type is neither public nor in ${menu.creatorType}'s package")
        }
    }
    val lookup = sessionLookup()
    val stub = mutableClassDefBy(POST_BLOCK).methods.singleOrNull {
        it.name == POST_BLOCK_SESSION && AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == POST_BLOCK_OBJECT &&
            it.parameterTypes.map(CharSequence::toString) == listOf(POST_BLOCK_CONTEXT)
    } ?: refuse("$POST_BLOCK has no static Object $POST_BLOCK_SESSION(Context)")

    // ---- found; from here on it changes ------------------------------------------------------
    stub.fillPostBlockSession(lookup)
    callAfterMenuFill(menu, postBlockHelper(menu, block))
}

/** Whether a class with [flags] named [type] can be named in code of [from]: public, or in its package. */
internal fun classReachableFrom(flags: Int, type: String, from: String): Boolean =
    AccessFlags.PUBLIC.isSet(flags) || type.substringBeforeLast('/') == from.substringBeforeLast('/')

/**
 * The stub answers Facebook's session for the Context it's handed. Only its parameter register is
 * used: a stub whose unfilled body only returns null has no local to borrow.
 */
internal fun MutableMethod.fillPostBlockSession(lookup: Method) = addInstructions(
    0,
    """
        invoke-static/range { p0 .. p0 }, ${lookup.definingClass}->${lookup.name}($POST_BLOCK_CONTEXT)$FB_USER_SESSION
        move-result-object p0
        return-object p0
    """,
)

/**
 * A static helper for the creator's class taking the menu, the view and the props, as the download
 * patches' helpers do, that hands [ADD_POST_BLOCK_ITEM] the menu, the view, what the menu is for and
 * Facebook's block helper, profile and source classes. Its own method, so it has fresh registers:
 * the builder runs with more than eighty.
 */
internal fun postBlockHelper(menu: PostMenu, block: BlockHelper): MutableMethod = ImmutableMethod(
    menu.creatorType,
    POST_BLOCK_MENU_HELPER,
    listOf(
        ImmutableMethodParameter(MENU, null, null),
        ImmutableMethodParameter(VIEW, null, null),
        ImmutableMethodParameter(menu.propsType, null, null),
    ),
    "V",
    AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
    null,
    null,
    MutableMethodImplementation(6 + 3),
).toMutable().apply {
    addInstructionsWithLabels(
        0,
        """
            if-eqz p2, :none
            move-object v0, p0
            move-object v1, p1
            iget-object v2, p2, ${menu.propsType}->${menu.itemField}:$POST_BLOCK_OBJECT
            const-class v3, ${block.helper}
            const-class v4, ${block.profile}
            const-class v5, ${block.source}
            invoke-static/range { v0 .. v5 }, $ADD_POST_BLOCK_ITEM
            :none
            return-void
        """,
    )
}
