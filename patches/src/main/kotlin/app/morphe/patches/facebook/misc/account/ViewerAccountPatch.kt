/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.account

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.resignedtrust.FB_USER_SESSION
import app.morphe.patches.facebook.misc.resignedtrust.sessionLookup
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.Method

internal const val VIEWER_ACCOUNT = "Lapp/morphe/extension/facebook/misc/ViewerAccount;"

private const val CONTEXT = "Landroid/content/Context;"

/**
 * Tells the extension which account is signed in, for every patch that keeps a list on the phone of
 * what you've seen or watched, so each account has its own. A build whose session lookup can't be
 * told keeps one list for every account, as all of them did before.
 */
internal val viewerAccountPatch = patch {
    dependsOn(facebookExtensionPatch)
    execute {
        try {
            fillViewerAccount(sessionLookup())
        } catch (missing: PatchException) {
            patchLog.warning(
                "${missing.message}. Every account on the phone shares one list of seen posts, watched videos and " +
                    "watched stories, and the rest of the patch goes on.",
            )
        }
    }
}

/** Fills ViewerAccount's stubs with [lookup], one of Facebook's Context-to-session lookups. */
internal fun fillViewerAccount(lookup: Method) {
    val extension = mutableClassDefBy(VIEWER_ACCOUNT)
    fun stub(name: String, parameters: List<String>, answer: String): MutableMethod = extension.methods.singleOrNull {
        it.name == name && it.returnType == answer && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == parameters
    } ?: throw PatchException("$VIEWER_ACCOUNT has no static $answer $name(${parameters.joinToString("")})")

    val patched = stub("patched", emptyList(), "Z")
    // Only its parameter register: a stub that returns null has no local to borrow.
    stub("userSession", listOf(CONTEXT), "Ljava/lang/Object;").addInstructions(
        0,
        """
            invoke-static/range { p0 .. p0 }, ${lookup.definingClass}->${lookup.name}($CONTEXT)$FB_USER_SESSION
            move-result-object p0
            return-object p0
        """,
    )
    // Last, so a lookup this build couldn't fill is never asked.
    patched.returnEarly(true)
}
