/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.downloads.photo

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefByOrNull
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.shared.redexOriginalName
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.util.MethodUtil

/*
 * Which copy of a photo the photo page loads (#725).
 *
 * A photo tapped anywhere, in a feed, an album or a profile, opens on MediaGalleryPageFragment
 * (a name Redex keeps, 589 `LX/0CDc;`, 591 `LX/0D5P;`), one per photo. Its bind (589 `K5g`, 591
 * `KNM`) is handed the photo's model, takes the address of its imageHigh, or the feed's own for the
 * photo that was tapped, and hands a small and a large address to its one static loader
 * (`A04(Uri, Uri, page)V` on both), which pairs them into one image request and gives the view that
 * request with its options. The zoom listener calls that loader too, with a bigger address, so the
 * loader is the one place every photo passes, and the bind has always run first.
 *
 * The patch hands the photo to the extension's FullSizePhotos as the bind starts and both addresses
 * as the loader does, with the page to tell whose they are. The bind only loads when an address
 * differs from the last one it loaded, so a photo that turns out to lead to a bigger copy empties the
 * page's note of the small one, and the bind loads again. It also
 * writes a decode size into the options just before they're built, since Facebook's image decoder
 * halves any picture past 2048 pixels a side when the request names no size (Fresco's
 * DownsampleUtil, 591 `LX/02Dl;->A00`; its ResizeOptions are 589 `LX/05wx;`, 591 `LX/05ik;`).
 */

/** The page of one photo, by the name it had before Redex. */
internal const val PHOTO_PAGE = "MediaGalleryPageFragment"

internal const val FULL_SIZE_PHOTOS = "$EXTENSION_PACKAGE/download/FullSizePhotos;"
private const val URI = "Landroid/net/Uri;"
private const val OBJECT = "Ljava/lang/Object;"
internal const val FULL_SIZE_PHOTO = "$FULL_SIZE_PHOTOS->photo($OBJECT$OBJECT)I"
internal const val FULL_SIZE_FIRST = "$FULL_SIZE_PHOTOS->first($URI$URI$OBJECT)$URI"
internal const val FULL_SIZE_SHOWN = "$FULL_SIZE_PHOTOS->shown($URI$OBJECT)$URI"
internal const val FULL_SIZE_ROOM = "$FULL_SIZE_PHOTOS->room()I"

/** The helpers this patch adds to the photo page. */
internal const val FULL_SIZE_HELPER = "hushfacebookDecodeRoom"
internal const val FULL_SIZE_BIND_HELPER = "hushfacebookPagePhoto"

/** Fresco's own round-up fraction for a decode size, 2/3, as the bits of a float. */
private const val ROUND_UP = "0x3f2aaaab"

/** The photo page's loader and the spot in it where the image options are about to be built. */
internal class PhotoPageLoad(
    /** `(small, large, page)`, static, answering nothing. */
    val loader: Method,
    /** The index of the options' `new-instance`. */
    val at: Int,
    /** The register their builder is in there. */
    val builder: Int,
    /** The builder's field for the decode size. */
    val size: FieldReference,
)

/** The loader of [page]: its one static method of two addresses and the page. */
internal fun photoLoader(page: ClassDef): Method? = page.methods.singleOrNull {
    AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" && it.implementation != null &&
        it.parameterTypes.map(CharSequence::toString) == listOf(URI, URI, page.type)
}

/** Where the photo page is handed its photo. */
internal class PhotoPageBind(
    /** `(photo)`, on the page, answering nothing. */
    val bind: Method,
    /** The page's note of the small address it loaded last. The bind loads whenever it's empty. */
    val loaded: FieldReference,
)

/**
 * The bind of [page]: its one method of a single object that calls [loader], writing the two
 * addresses it's about to load into the page right before.
 */
internal fun photoPageBind(page: ClassDef, loader: Method): PhotoPageBind? = page.methods.mapNotNull { method ->
    if (AccessFlags.STATIC.isSet(method.accessFlags) || method.returnType != "V") return@mapNotNull null
    if (method.parameterTypes.singleOrNull()?.startsWith("L") != true) return@mapNotNull null
    val code = method.implementation?.instructions?.toList() ?: return@mapNotNull null
    val at = code.indices.filter { index ->
        val called = (code[index] as? ReferenceInstruction)?.reference as? MethodReference
        called != null && MethodUtil.methodSignaturesMatch(called, loader) && called.definingClass == page.type
    }.singleOrNull() ?: return@mapNotNull null
    val small = (code[at] as? FiveRegisterInstruction)?.registerC ?: return@mapNotNull null
    val written = code.subList(maxOf(0, at - 2), at).filter { it.opcode == Opcode.IPUT_OBJECT }
        .associate { (it as OneRegisterInstruction).registerA to ((it as ReferenceInstruction).reference as FieldReference) }
        .filterValues { it.definingClass == page.type && it.type == URI }
    if (written.size != 2) return@mapNotNull null
    PhotoPageBind(method, written[small] ?: return@mapNotNull null)
}.singleOrNull()

/** Whether [type] is built from two whole sizes, a largest side and a round-up fraction, as a decode size is. */
private fun isDecodeSize(type: ClassDef) = type.methods.any {
    it.name == "<init>" && it.parameterTypes.map(CharSequence::toString) == listOf("I", "I", "F", "F")
}

/**
 * Where [page] loads its photo, [classDefOf] answering any other class of the app. The options are
 * the one object its loader builds from a builder that holds a decode size.
 */
internal fun photoPageLoad(page: ClassDef, classDefOf: (String) -> ClassDef?): PhotoPageLoad? {
    val loader = photoLoader(page) ?: return null
    val code = loader.implementation!!.instructions.toList()
    return code.indices.drop(1).mapNotNull { at ->
        val made = code[at].takeIf { it.opcode == Opcode.INVOKE_DIRECT } as? FiveRegisterInstruction ?: return@mapNotNull null
        val init = (made as ReferenceInstruction).reference as MethodReference
        val builder = init.parameterTypes.singleOrNull()?.toString()
        if (init.name != "<init>" || builder == null || !builder.startsWith("L") || builder == page.type) return@mapNotNull null
        val created = code[at - 1]
        if (created.opcode != Opcode.NEW_INSTANCE || (created as OneRegisterInstruction).registerA != made.registerC) return@mapNotNull null
        val size = classDefOf(builder)?.instanceFields?.filter { field ->
            AccessFlags.PUBLIC.isSet(field.accessFlags) && !AccessFlags.FINAL.isSet(field.accessFlags) &&
                field.type.startsWith("L") && classDefOf(field.type)?.let(::isDecodeSize) == true
        }?.singleOrNull() ?: return@mapNotNull null
        PhotoPageLoad(loader, at - 1, made.registerD, size)
    }.singleOrNull()
}

/**
 * Has the photo page ask the extension which copy to load and how big it may be decoded. A build
 * whose page loads its photo another way keeps Facebook's copy, and the switch stays out of the
 * settings.
 */
internal fun openPhotosAtFullSize() {
    try {
        openAtFullSize()
    } catch (moved: PatchException) {
        mutableClassDefByOrNull(FULL_SIZE_PHOTOS)?.methods?.single { it.name == "inBuild" }?.returnEarly(false)
        patchLog.warning("${moved.message}. The patch goes on without full size photos in the viewer.")
    }
}

private fun openAtFullSize() {
    val pages = mutableListOf<ClassDef>()
    // Only a static field's value holds the name, which the reference index has no key for.
    classDefForEach { if (redexOriginalName(it) == PHOTO_PAGE) pages += it }
    val page = pages.singleOrNull()
        ?: throw PatchException("$PHOTO_PATCH: ${pages.size} classes named $PHOTO_PAGE, expected 1")
    val load = photoPageLoad(page) { classDefByOrNull(it) }
        ?: throw PatchException("$PHOTO_PATCH: the photo page doesn't load its photo in one place")
    val bound = photoPageBind(page, load.loader)
        ?: throw PatchException("$PHOTO_PATCH: the photo page isn't handed its photo in one place")
    // Two registers of its own to answer in, before anything else has used them.
    if (load.loader.implementation!!.registerCount - load.loader.parameterTypes.size < 2) {
        throw PatchException("$PHOTO_PATCH: the photo page's loader has no registers to spare")
    }

    val owner = mutableClassDefByOrNull(page.type)!!
    val loader = owner.methods.single { MethodUtil.methodSignaturesMatch(it, load.loader) }
    val bind = owner.methods.single { MethodUtil.methodSignaturesMatch(it, bound.bind) }
    val photo = bound.bind.parameterTypes.single().toString()
    owner.methods.add(decodeRoomHelper(page.type, load.size))
    owner.methods.add(pagePhotoHelper(page.type, photo, bound.loaded))
    bind.addInstructions(
        0,
        "invoke-static/range { p0 .. p1 }, ${page.type}->$FULL_SIZE_BIND_HELPER(${page.type}$photo)V",
    )
    loader.addInstructions(
        load.at,
        "invoke-static { v${load.builder} }, ${page.type}->$FULL_SIZE_HELPER(${load.size.definingClass})V",
    )
    loader.addInstructions(
        0,
        """
            invoke-static/range { p0 .. p2 }, $FULL_SIZE_FIRST
            move-result-object v0
            invoke-static/range { p1 .. p2 }, $FULL_SIZE_SHOWN
            move-result-object v1
            move-object/from16 p0, v0
            move-object/from16 p1, v1
        """,
    )
}

/** The helper: the extension gets the page and its photo, and the page forgets what it loaded when it has to load again. */
private fun pagePhotoHelper(page: String, photo: String, loaded: FieldReference) = ImmutableMethod(
    page,
    FULL_SIZE_BIND_HELPER,
    listOf(ImmutableMethodParameter(page, null, null), ImmutableMethodParameter(photo, null, null)),
    "V",
    AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
    null,
    null,
    MutableMethodImplementation(3),
).toMutable().apply {
    addInstructionsWithLabels(
        0,
        """
            invoke-static { p0, p1 }, $FULL_SIZE_PHOTO
            move-result v0
            if-eqz v0, :same
            const/4 v0, 0x0
            iput-object v0, p0, $loaded
            :same
            return-void
        """,
    )
}

/** The helper: the builder it's handed gets the extension's decode size, or keeps what it has at 0. */
private fun decodeRoomHelper(page: String, size: FieldReference) = ImmutableMethod(
    page,
    FULL_SIZE_HELPER,
    listOf(ImmutableMethodParameter(size.definingClass, null, null)),
    "V",
    AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
    null,
    null,
    MutableMethodImplementation(5),
).toMutable().apply {
    addInstructionsWithLabels(
        0,
        """
            invoke-static { }, $FULL_SIZE_ROOM
            move-result v0
            if-lez v0, :facebooks
            int-to-float v1, v0
            const v2, $ROUND_UP
            new-instance v3, ${size.type}
            invoke-direct { v3, v0, v0, v1, v2 }, ${size.type}-><init>(IIFF)V
            iput-object v3, p0, $size
            :facebooks
            return-void
        """,
    )
}
