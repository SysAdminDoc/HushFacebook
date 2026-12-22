/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.downloads.photo

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefByOrNull
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.util.MethodUtil

/*
 * How big a copy of a photo Facebook asks its server for as the photo opens (#725).
 *
 * Every photo the viewer pages through comes from one of the subclasses of the kept
 * PaginatedMediaQuery (a post's photos, an album, profile pictures, posted photos). Each builds a
 * GraphQL query and hands it to the helper that logs as SizeAwareImageUtil, which sets the sizes
 * every photo query sends: image_high_width is the screen's width and image_high_height a constant
 * 2048, fitted inside. So a 5592 pixel photo arrives, shows and saves at 2048 at most.
 *
 * The queries leave by one door: the class's one bridge method taking (request, Object) and
 * answering the query, which calls the subclass's builder (589 `E9B`, 591 `EFV`, seven
 * instructions). The patch has a helper set the two sizes again there while the extension's switch
 * is on, through the setter SizeAwareImageUtil itself uses. Every other query in the app, the feed's
 * included, keeps Facebook's sizes.
 */

/** The tag the helper that sizes a photo query logs with, a string Redex keeps. */
internal const val SIZE_AWARE_IMAGES = "SizeAwareImageUtil"

/** The two sizes of the biggest copy of a photo a query asks for. */
internal val HIGH_SIZE_PARAMS = listOf("image_high_width", "image_high_height")

internal const val FULL_SIZE_PHOTOS = "$EXTENSION_PACKAGE/download/FullSizePhotos;"
internal const val FULL_SIZE_SIDE = "$FULL_SIZE_PHOTOS->side()Ljava/lang/Integer;"

/** The helper this patch adds to the query class. */
internal const val FULL_SIZE_HELPER = "hushfacebookFullSize"

private const val TEXT = "Ljava/lang/String;"
private const val ANY = "Ljava/lang/Object;"

/** The bridge method every photo query of [owner] leaves by, with the query as its answer. Null when it isn't one method. */
internal fun photoQueryDoor(owner: ClassDef): Method? {
    val query = owner.methods.singleOrNull {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType.startsWith("L") &&
            it.parameterTypes.map(CharSequence::toString) == listOf(TEXT, "I")
    }?.returnType ?: return null
    return owner.methods.singleOrNull {
        AccessFlags.BRIDGE.isSet(it.accessFlags) && it.returnType == query && it.implementation != null &&
            it.parameterTypes.size == 2 && it.parameterTypes[1].toString() == ANY
    }
}

/** [query]'s setter of a named value, as [method] calls it when it's the one logging as SizeAwareImageUtil. */
internal fun querySetter(method: Method, query: String): MethodReference? {
    val code = method.implementation?.instructions?.toList() ?: return null
    if (code.none { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == SIZE_AWARE_IMAGES }) return null
    return code.filter { it.opcode == Opcode.INVOKE_VIRTUAL }
        .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
        .filter {
            it.definingClass == query && it.returnType == "V" &&
                it.parameterTypes.map(CharSequence::toString) == listOf(ANY, TEXT)
        }
        .distinctBy { it.toString() }.singleOrNull()
}

/**
 * Has every photo query the viewer sends ask the extension how big a copy to ask for. A build whose
 * queries leave another way keeps Facebook's sizes, and the switch stays out of the settings.
 */
internal fun askForFullSizePhotos() {
    try {
        askForFullSize()
    } catch (moved: PatchException) {
        mutableClassDefByOrNull(FULL_SIZE_PHOTOS)?.methods?.single { it.name == "inBuild" }?.returnEarly(false)
        patchLog.warning("${moved.message}. The patch goes on without full size photos in the viewer.")
    }
}

private fun askForFullSize() {
    val owner = mutableClassDefByOrNull(PAGINATED_MEDIA_QUERY)
        ?: throw PatchException("$PHOTO_PATCH: the photo viewer's query isn't in this build")
    val found = photoQueryDoor(owner)
        ?: throw PatchException("$PHOTO_PATCH: the photo viewer's queries don't leave by one method")
    val query = found.returnType
    val setters = mutableListOf<MethodReference>()
    classDefForEachReferencing(strings = listOf(SIZE_AWARE_IMAGES)) { classDef ->
        if (!classDef.type.startsWith(EXTENSION_CLASSES)) classDef.methods.mapNotNullTo(setters) { querySetter(it, query) }
    }
    val setter = setters.distinctBy { it.toString() }.singleOrNull()
        ?: throw PatchException("$PHOTO_PATCH: $SIZE_AWARE_IMAGES sets a photo's size ${setters.size} ways, expected 1")

    val door = owner.methods.single { MethodUtil.methodSignaturesMatch(it, found) }
    val exits = door.implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_OBJECT }
    val exit = exits.singleOrNull()
        ?: throw PatchException("$PHOTO_PATCH: the photo viewer's query leaves ${exits.size} ways, expected 1")
    val answer = (exit.value as OneRegisterInstruction).registerA
    // An invoke names its registers in four bits.
    if (answer > 15) throw PatchException("$PHOTO_PATCH: the photo viewer's query is in v$answer, past v15")
    owner.methods.add(fullSizeHelper(setter))
    door.addInstructions(exit.index, "invoke-static { v$answer }, $PAGINATED_MEDIA_QUERY->$FULL_SIZE_HELPER($query)V")
}

/** The helper: the two sizes set to the extension's answer on the query it's handed, or nothing without one. */
internal fun fullSizeHelper(setter: MethodReference) = ImmutableMethod(
    PAGINATED_MEDIA_QUERY,
    FULL_SIZE_HELPER,
    listOf(ImmutableMethodParameter(setter.definingClass, null, null)),
    "V",
    AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
    null,
    null,
    MutableMethodImplementation(3),
).toMutable().apply {
    addInstructionsWithLabels(
        0,
        """
            invoke-static { }, $FULL_SIZE_SIDE
            move-result-object v0
            if-eqz v0, :facebooks
            const-string v1, "${HIGH_SIZE_PARAMS[0]}"
            invoke-virtual { p0, v0, v1 }, $setter
            const-string v1, "${HIGH_SIZE_PARAMS[1]}"
            invoke-virtual { p0, v0, v1 }, $setter
            :facebooks
            return-void
        """,
    )
}
