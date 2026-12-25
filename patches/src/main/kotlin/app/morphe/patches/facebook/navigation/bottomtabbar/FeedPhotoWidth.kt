/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.layout.theme.branchTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/*
 * A feed photo's box on a big screen (#531). Read from 591 and 589, arm64, armeabi-v7a and the
 * Android 9 builds (2026-12-25); the obfuscated names are for reviewers, the code never writes one.
 *
 * One private (Rect, float, int, int, int) method of the class that sizes a post's single photo
 * (591 `LX/044N;->A00`, 589 `LX/03y0;->A00`) works the photo's box out from the insets, the
 * narrowest aspect it lets a tall photo keep (2/3), the width to fill and the photo's own width and
 * height, and answers a class of two ints, the box's width and height (591 `LX/044S;`). Both of its
 * callers fill the window's width, read from the app's DisplayMetrics (591 `LX/01tn;->A04`), less
 * the post's insets: one for the GraphQLMedia model of a post (`A01(Rect, FbUserSession,
 * GraphQLMedia, float, int)`), one for the newer tree model (`A02`). On a tablet with Center the
 * feed on big screens on, the post sits in a column narrower than the window, so the photo came
 * out the window's width, taller than the column needs, and the column cut its sides off. The
 * width goes to the extension first thing, and the box is worked out from the column's. The
 * narrowest aspect goes next: with the tablet on its side the column is wider than the window is
 * tall, so it's raised until a tall photo's box is no taller than the window. Read on 591: a photo
 * at least as tall as it's wide is made the width over the larger of its own aspect and that one,
 * and fitted within the width over that one, so the box never gets taller than that.
 */

internal const val GRAPHQL_MEDIA = "Lcom/facebook/graphql/model/GraphQLMedia;"

internal const val PHOTO_WIDTH = "$EXTENSION_PACKAGE/navigation/CenteredFeed;->photoWidth(I)I"

internal const val PHOTO_ASPECT = "$EXTENSION_PACKAGE/navigation/CenteredFeed;->photoAspect(FIII)F"

/** The sizer's parameters: the insets, the narrowest aspect, the width to fill, the photo's width and height. */
internal val PHOTO_SIZER_PARAMETERS = listOf("Landroid/graphics/Rect;", "F", "I", "I", "I")

/**
 * The feed's photo box sizer, and the parameter registers holding the narrowest aspect, the width it
 * fills and the photo's own height, the last of the four that follow the insets.
 */
internal class PhotoSizerSite(val method: Method, val aspect: String, val width: String, val photoHeight: String)

/** Whether [method] takes the sizer's parameters, as an instance method with code, and answers a class. */
internal fun takesPhotoSizerParameters(method: Method): Boolean =
    !AccessFlags.STATIC.isSet(method.accessFlags) && method.implementation != null &&
        method.returnType.startsWith("L") && method.parameterTypes.map(CharSequence::toString) == PHOTO_SIZER_PARAMETERS

/** Whether [classDef] is a photo's box: two int fields and one (int, int) constructor. */
internal fun isPhotoBox(classDef: ClassDef): Boolean {
    val fields = classDef.fields.toList()
    if (fields.size != 2 || fields.any { it.type != "I" }) return false
    val constructors = classDef.methods.filter { it.name == "<init>" }
    return constructors.size == 1 && constructors.single().parameterTypes.map(CharSequence::toString) == listOf("I", "I")
}

/** Whether [method] takes a post's GraphQLMedia and asks [sizer] for its box. */
internal fun asksForPhotoBox(method: Method, sizer: Method): Boolean {
    if (method.parameterTypes.none { it.toString() == GRAPHQL_MEDIA }) return false
    return method.implementation?.instructions?.any { instruction ->
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return@any false
        call.definingClass == sizer.definingClass && call.name == sizer.name &&
            call.parameterTypes.map(CharSequence::toString) == PHOTO_SIZER_PARAMETERS && call.returnType == sizer.returnType
    } == true
}

/**
 * The feed's photo box sizer: the one method taking [PHOTO_SIZER_PARAMETERS] and answering a
 * [isPhotoBox] class that a method of its own class, taking a GraphQLMedia, asks. Throws when this
 * build doesn't have exactly one, or when something jumps back to its first instruction.
 */
internal fun feedPhotoSizer(): PhotoSizerSite {
    val sizers = mutableListOf<Method>()
    classDefForEachReferencing(types = listOf(GRAPHQL_MEDIA)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.filter(::takesPhotoSizerParameters).filterTo(sizers) { sizer ->
            classDefByOrNull(sizer.returnType)?.let(::isPhotoBox) == true && classDef.methods.any { asksForPhotoBox(it, sizer) }
        }
    }
    val sizer = sizers.singleOrNull()
        ?: throw PatchException("$PATCH: expected one feed photo box sizer, found ${sizers.size}")
    val code = sizer.implementation!!.instructions.toList()
    // The width is replaced once, as the method starts. A jump back there would replace it again.
    if (0 in branchTargets(code)) throw PatchException("$PATCH: the feed photo box sizer jumps back to its start")
    if (code.first().opcode == Opcode.MOVE_EXCEPTION) throw PatchException("$PATCH: the feed photo box sizer starts in a catch")
    // p0 is the sizer itself, then the insets, the narrowest aspect and the width.
    return PhotoSizerSite(sizer, "p2", "p3", "p5")
}

/**
 * Hands the width the sizer fills to the extension first thing, then the narrowest aspect with that
 * width and the photo's own size, and works the box out from their answers. The four parameters sit
 * in a row, so one range reads them.
 */
internal fun hookFeedPhotoWidth(site: PhotoSizerSite) {
    val method = mutableClassDefBy(site.method.definingClass).findMutableMethodOf(site.method)
    method.addInstructions(
        0,
        """
            invoke-static/range { ${site.width} .. ${site.width} }, $PHOTO_WIDTH
            move-result ${site.width}
            invoke-static/range { ${site.aspect} .. ${site.photoHeight} }, $PHOTO_ASPECT
            move-result ${site.aspect}
        """,
    )
}
