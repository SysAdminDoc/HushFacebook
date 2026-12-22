/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.transitions

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefByOrNull
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.misc.extension.requireThisIntact
import app.morphe.patches.facebook.shared.redexOriginalName
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.util.MethodUtil

/*
 * The zoom a photo opens and closes with. Facebook's photo viewer (SutroPhotoAnimationDialogFragment,
 * a kept name) grows a feed photo from its place to full screen, and shrinks it back on Back. On a
 * phone Facebook rates 2015 or newer, both go through one method that sets a Rebound spring going
 * (583 `LX/AeD;->A01(Drawable, odx, Adc from, Adc to)`, the spring `LX/2vR;`), and it ends:
 *
 *     iget-object v2, p0, LX/AeD;->A03:LX/2vR;
 *     if-eqz v2, :done
 *     const-wide/high16 v0, 0x3ff0000000000000L      # 1.0
 *     invoke-virtual {v2, v0, v1}, LX/2vR;->A02(D)V   # setEndValue
 *     :done
 *     return-void
 *
 * Each frame the spring moves, its listener draws the photo between the two places, and once the
 * spring rests the listener tells the viewer the zoom is done. With the switch on, the patch moves
 * the spring to its end value at once (setCurrentValue, not at rest) and gives it a speed just over
 * the one it rests below. Rebound's loop passes over a spring that rests and rested the frame before
 * without calling its listener, so a spring put straight at rest would leave the viewer waiting for
 * a zoom that never ends. With the nudge, the next frames call the listener as always, with the
 * photo already in place, and the spring rests a few frames later. (A rest speed of 0 would leave
 * the nudge at 0 too, but then Facebook's own zoom would never rest either; Rebound's is 0.005.)
 *
 * A phone rated older than 2015 takes a ValueAnimator instead (583 `LX/AeB;->A00`), the one a
 * multi-photo post's photo page zooms with, and PhotoPage.kt has its length go through the
 * extension. A viewer whose photo can't go back to its place slides away over 250 ms instead (583
 * `A0C`), and one opened without its thumbnail slides up from the bottom (`A0G`), each with a fade
 * of its background, and their lengths go through the extension the way the photo page's do.
 */

internal const val PHOTO_VIEWER = "Lcom/facebook/photos/dialog/SutroPhotoAnimationDialogFragment;"
internal const val PHOTO_ZOOMS = "$SCREEN_TRANSITIONS->photoZooms()Z"
internal const val PHOTO_BLUR = "$SCREEN_TRANSITIONS->blurAroundPhoto(Z)Z"
internal const val PHOTO_COLOR = "$SCREEN_TRANSITIONS->photoBackground(I)I"
internal const val GALLERY_BLUR = "$SCREEN_TRANSITIONS->blurBehindGallery(Z)Z"

/** The name Redex keeps on the fragment both viewers show their photos in (589 `LX/0CCG;`, 591 `LX/0CM0;`). */
internal const val GALLERY = "MediaGalleryFragment"

/** The config the gallery asks about its background, by the name Kotlin gives a field that isn't set yet. */
internal const val GALLERY_CONFIG = "mediaGalleryConfig"

/** What the gallery logs its view as while it sets it up. */
private const val GALLERY_VIEW = "photos_view"
internal const val PHOTO_VIEWER_LENGTH = "$SCREEN_TRANSITIONS->photoViewerLength(J)J"

/** The year class the photo viewer compares the phone's with, 2015, before it picks the spring. */
internal const val SPRING_YEAR = 0x7df

private const val DRAWABLE = "Landroid/graphics/drawable/Drawable;"

private val Instruction.called: MethodReference?
    get() = (this as? ReferenceInstruction)?.reference as? MethodReference

private val Instruction.field: FieldReference?
    get() = (this as? ReferenceInstruction)?.reference as? FieldReference

private fun MethodReference.shape() = parameterTypes.map(CharSequence::toString)

private fun MethodReference.smali() = "$definingClass->$name${parameterTypes.joinToString("", "(", ")")}$returnType"

private fun FieldReference.smali() = "$definingClass->$name:$type"

private fun Method.code(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

private fun Instruction.text() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

/**
 * The check [gallery] makes before it blurs behind its photos: a static (config)Z both the method
 * that picks its layout and the one that sets its view up call first on [GALLERY_CONFIG], each
 * skipping the blur on false. The page listener, the pager and each photo's page ask it too.
 */
internal fun galleryBlurCheck(gallery: ClassDef): MethodReference {
    val asking = gallery.methods.filter { method -> method.code().any { it.text() == GALLERY_CONFIG } }
    val layout = asking.filter {
        val shape = it.parameterTypes.map(CharSequence::toString)
        it.returnType == "Landroid/view/View;" && "Landroid/view/LayoutInflater;" in shape && "Landroid/view/ViewGroup;" in shape
    }
    val setup = asking.filter { method -> method.code().any { it.text() == GALLERY_VIEW } }
    if (layout.size != 1 || setup.size != 1) {
        throw PatchException("$PATCH: ${gallery.type} picks a layout in ${layout.size} methods and sets its view up in ${setup.size}, expected one of each")
    }
    val checks = listOf(layout.single(), setup.single()).map { method ->
        val code = method.code()
        val config = code.indexOfFirst { it.text() == GALLERY_CONFIG }
        val at = (config until minOf(code.size, config + 12)).firstOrNull {
            code[it].opcode == Opcode.INVOKE_STATIC && code[it].called?.let { call -> call.returnType == "Z" && call.shape().size == 1 } == true
        } ?: throw PatchException("$PATCH: ${gallery.type}->${method.name} asks nothing about its blur")
        val answer = (code.getOrNull(at + 1) as? OneRegisterInstruction)?.takeIf { it.opcode == Opcode.MOVE_RESULT }?.registerA
        val skips = (at + 2..at + 3).any {
            code.getOrNull(it)?.opcode == Opcode.IF_EQZ && (code[it] as OneRegisterInstruction).registerA == answer
        }
        if (answer == null || !skips) throw PatchException("$PATCH: ${gallery.type}->${method.name} doesn't skip its blur on a no")
        code[at].called!!
    }
    if (checks[0].smali() != checks[1].smali()) {
        throw PatchException("$PATCH: ${gallery.type} asks ${checks[0].smali()} for its layout and ${checks[1].smali()} for its view")
    }
    return checks[0]
}

/**
 * The photo viewer, the page a multi-photo post opens and the gallery inside them each have a
 * background. The viewer uses the same flag to load a blur, pick a layout, bind the background and
 * observe updates. Find it by the load in onCreate, then check all four before touching any. The
 * other flag next to it chooses between two ways to draw a blur. Changing that one would still
 * leave the second renderer.
 *
 * The gallery lies over either one and blurs behind its photos on a flag of its own, so it covered
 * a viewer told to stay plain (#721). It asks in one place, [galleryBlurCheck], and on a no it
 * makes no blur at all and lets the viewer's background show.
 */
internal fun photoBackgrounds() {
    val viewer = mutableClassDefByOrNull(PHOTO_VIEWER) ?: throw PatchException("$PATCH: no $PHOTO_VIEWER")
    val page = mutableClassDefByOrNull(PHOTO_PAGE) ?: throw PatchException("$PATCH: no $PHOTO_PAGE")
    val create = viewer.methods.singleOrNull { it.name == "onCreate" }?.code().orEmpty()
    val config = create.indexOfFirst { it.text() == "blurredBackgroundConfig" }
    val flag = (maxOf(0, config - 24) until config).singleOrNull { create[it].opcode == Opcode.CONST_WIDE }
        ?.let { (create[it] as WideLiteralInstruction).wideLiteral }
        ?: throw PatchException("$PATCH: no unique flag for the photo blur")

    val reads = viewer.methods.mapNotNull { method ->
        val code = method.code()
        val at = code.indexOfFirst { it.opcode == Opcode.CONST_WIDE && (it as WideLiteralInstruction).wideLiteral == flag }
        if (at < 0) return@mapNotNull null
        val call = code.getOrNull(at + 1)?.called
        if (call == null || call.shape() != listOf("Ljava/lang/Object;", "J") || call.returnType != "Z" ||
            code.getOrNull(at + 2)?.opcode != Opcode.MOVE_RESULT || code.getOrNull(at + 3)?.opcode != Opcode.IF_EQZ) {
            throw PatchException("$PATCH: unexpected photo blur check in ${method.name}")
        }
        val result = (code[at + 2] as OneRegisterInstruction).registerA
        if (result > 15 || (code[at + 3] as OneRegisterInstruction).registerA != result) {
            throw PatchException("$PATCH: unexpected photo blur register in ${method.name}")
        }
        Triple(method, at + 3, result)
    }
    if (reads.size != 4 || !reads.map { it.first.name }.containsAll(listOf("onCreate", "onCreateView", "onViewCreated"))) {
        throw PatchException("$PATCH: expected four photo blur checks, found ${reads.size}")
    }

    val galleries = mutableListOf<ClassDef>()
    classDefForEach { classDef -> if (redexOriginalName(classDef) == GALLERY) galleries.add(classDef) }
    val gallery = galleries.singleOrNull() ?: throw PatchException("$PATCH: ${galleries.size} classes named $GALLERY, expected one")
    val check = galleryBlurCheck(gallery)
    val blurs = mutableClassDefByOrNull(check.definingClass)?.methods?.singleOrNull { MethodUtil.methodSignaturesMatch(it, check) }
        ?: throw PatchException("$PATCH: ${check.definingClass} doesn't declare ${check.name}")
    // It reads one flag and returns the answer as it is.
    val blursCode = blurs.code()
    val blursEnd = blursCode.size - 1
    val blursAnswer = (blursCode.getOrNull(blursEnd) as? OneRegisterInstruction)?.takeIf { it.opcode == Opcode.RETURN }?.registerA
    if (blursAnswer == null || blursCode.count { it.opcode == Opcode.CONST_WIDE } != 1 || blursCode.count { it.opcode == Opcode.RETURN } != 1 ||
        blursCode.getOrNull(blursEnd - 1)?.opcode != Opcode.MOVE_RESULT || (blursCode[blursEnd - 1] as OneRegisterInstruction).registerA != blursAnswer) {
        throw PatchException("$PATCH: ${check.smali()} doesn't return one flag")
    }

    // The plain layout stores the background View, then reads its own color for the drawable.
    // A multi-photo post uses a second viewer with the same pair and a "background" string between.
    val colors = listOf(viewer, page).map { owner ->
        val bind = owner.methods.singleOrNull { it.name == "onViewCreated" }
            ?: throw PatchException("$PATCH: no photo binding in ${owner.type}")
        val code = bind.code()
        val color = code.indices.singleOrNull { at ->
            val view = at - if (code.getOrNull(at - 1)?.text() == "background") 2 else 1
            code[at].opcode == Opcode.IGET && code[at].field?.type == "I" &&
                code.getOrNull(view)?.opcode == Opcode.IPUT_OBJECT && code[view].field?.type == "Landroid/view/View;" &&
                (code.getOrNull(at + 1)?.called?.shape() == listOf("Landroid/view/View;", "I") ||
                    code.getOrNull(at + 2)?.called?.definingClass == "Landroid/graphics/drawable/ColorDrawable;")
        } ?: throw PatchException("$PATCH: no plain background color in ${owner.type}")
        Triple(bind, color + 1, (code[color] as TwoRegisterInstruction).registerA)
    }
    // Both inserts in the viewer's onViewCreated use the original indices, last one first.
    for ((method, index, register) in colors) {
        method.addInstructions(index, "invoke-static { v$register }, $PHOTO_COLOR\nmove-result v$register")
    }
    for ((method, index, register) in reads) {
        method.addInstructions(index, "invoke-static { v$register }, $PHOTO_BLUR\nmove-result v$register")
    }
    blurs.addInstructions(blursEnd, "invoke-static { v$blursAnswer }, $GALLERY_BLUR\nmove-result v$blursAnswer")
}

/** A call that sets the zoom going: (Drawable, listener, from, to)V, the two places of one type. */
private fun MethodReference.startsAZoom(): Boolean {
    val shape = shape()
    return returnType == "V" && shape.size == 4 && shape[0] == DRAWABLE && shape[2] == shape[3] && shape[2].startsWith("L")
}

/** The method [open] calls to set the zoom going (583 `LX/AeD;->A01`). */
internal fun photoZoomStart(open: Method): MethodReference {
    val starts = open.code().filter { it.opcode == Opcode.INVOKE_VIRTUAL }.mapNotNull { it.called }
        .filter { it.startsAZoom() }.distinctBy { it.smali() }
    return starts.singleOrNull()
        ?: throw PatchException("$PATCH: ${open.definingClass}->${open.name} sets ${starts.size} zooms going, expected one")
}

/** What the patch needs of the spring: where the zoom keeps it, and what it calls on it. */
internal class PhotoSpring(
    val field: FieldReference,
    val endValue: FieldReference,
    val setCurrentValue: MethodReference,
    val setVelocity: MethodReference,
    val restSpeed: FieldReference,
)

private fun ClassDef.instanceMethods(returnType: String, shape: List<String>) =
    methods.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == returnType && it.shape() == shape }

/**
 * The spring [start] sets going, read from [start] and the spring's class [spring]. [setEndValue]
 * is the call [start] ends with.
 */
internal fun photoSpring(start: Method, setEndValue: MethodReference, spring: ClassDef): PhotoSpring {
    val where = "${start.definingClass}->${start.name}"
    val kept = start.code().filter { it.opcode == Opcode.IPUT_OBJECT }.mapNotNull { it.field }
        .filter { it.definingClass == start.definingClass && it.type == spring.type }.distinctBy { it.smali() }
    val field = kept.singleOrNull() ?: throw PatchException("$PATCH: $where keeps ${kept.size} springs, expected one")

    // setEndValue keeps its argument, the wide pair after `this` in its last three registers, in a field of the spring.
    val ends = spring.methods.filter { MethodUtil.methodSignaturesMatch(it, setEndValue) }
    val end = ends.singleOrNull() ?: throw PatchException("$PATCH: ${spring.type} has ${ends.size} ${setEndValue.name}(D)V")
    val argument = (end.implementation ?: throw PatchException("$PATCH: ${spring.type}->${end.name} has no code")).registerCount - 2
    val endValues = end.code().filter { it.opcode == Opcode.IPUT_WIDE && (it as OneRegisterInstruction).registerA == argument }
        .mapNotNull { it.field }.filter { it.definingClass == spring.type }.distinctBy { it.smali() }
    val endValue = endValues.singleOrNull()
        ?: throw PatchException("$PATCH: ${spring.type}->${end.name} keeps its value in ${endValues.size} fields, expected one")

    val currents = spring.instanceMethods("V", listOf("D", "Z"))
    val setCurrentValue = currents.singleOrNull()
        ?: throw PatchException("$PATCH: ${spring.type} has ${currents.size} (DZ)V methods, expected setCurrentValue alone")
    val velocities = spring.instanceMethods("V", listOf("D")).filter { it.name != setEndValue.name }
    val setVelocity = velocities.singleOrNull()
        ?: throw PatchException("$PATCH: ${spring.type} has ${velocities.size} (D)V methods besides ${setEndValue.name}, expected setVelocity alone")
    // isAtRest compares the speed with the spring's rest speed before anything else of the spring's own.
    val atRests = spring.instanceMethods("Z", emptyList())
    val atRest = atRests.singleOrNull() ?: throw PatchException("$PATCH: ${spring.type} has ${atRests.size} ()Z methods, expected isAtRest alone")
    val restSpeed = atRest.code().filter { it.opcode == Opcode.IGET_WIDE }.mapNotNull { it.field }
        .firstOrNull { it.definingClass == spring.type }
        ?: throw PatchException("$PATCH: ${spring.type}->${atRest.name} reads no speed of the spring's own")
    if (restSpeed == endValue) throw PatchException("$PATCH: ${spring.type}->${atRest.name} reads the end value first")
    return PhotoSpring(field, endValue, setCurrentValue, setVelocity, restSpeed)
}

/**
 * Has the photo viewer's zoom ask the extension, as it sets its spring going, whether it plays.
 * While the extension says no, the spring is put at its end value with a nudge over its rest speed.
 */
internal fun quietPhotoZoom(open: Method) {
    val reference = photoZoomStart(open)
    val start = mutableClassDefByOrNull(reference.definingClass)?.methods?.singleOrNull { MethodUtil.methodSignaturesMatch(it, reference) }
        ?: throw PatchException("$PATCH: ${reference.definingClass} doesn't declare ${reference.name}")
    val where = "${start.definingClass}->${start.name}"
    val implementation = start.implementation ?: throw PatchException("$PATCH: $where has no code")
    val code = implementation.instructions.toList()
    // The spring's end value is the last thing set before the method returns.
    val at = code.indexOfLast { it.opcode == Opcode.INVOKE_VIRTUAL && it.called?.let { call -> call.returnType == "V" && call.shape() == listOf("D") } == true }
    if (at < 0) throw PatchException("$PATCH: $where sets no end value")
    if (code.getOrNull(at + 1)?.opcode != Opcode.RETURN_VOID) throw PatchException("$PATCH: $where doesn't return right after setting the end value")
    val setEndValue = code[at].called!!
    val spring = photoSpring(start, setEndValue, classDefByOrNull(setEndValue.definingClass)
        ?: throw PatchException("$PATCH: no ${setEndValue.definingClass} for the spring"))

    // Right before the return no local is read again; the answer, the spring and the flag take four.
    val types = start.parameterTypes.map(CharSequence::toString)
    val parameters = 1 + types.size + types.count { it == "J" || it == "D" }
    val locals = implementation.registerCount - parameters
    if (locals < 4) throw PatchException("$PATCH: $where has $locals locals, expected four or more")
    // p0 is v<locals>, and iget-object names its object in four bits.
    if (locals > 15) throw PatchException("$PATCH: $where keeps the zoom in v$locals, past v15")
    start.requireThisIntact(PATCH, listOf(at + 1))
    start.addInstructions(
        at + 1,
        """
            invoke-static { }, $PHOTO_ZOOMS
            move-result v0
            if-nez v0, :zooms
            iget-object v2, p0, ${spring.field.smali()}
            if-eqz v2, :zooms
            iget-wide v0, v2, ${spring.endValue.smali()}
            const/4 v3, 0x0
            invoke-virtual { v2, v0, v1, v3 }, ${spring.setCurrentValue.smali()}
            iget-wide v0, v2, ${spring.restSpeed.smali()}
            add-double/2addr v0, v0
            invoke-virtual { v2, v0, v1 }, ${spring.setVelocity.smali()}
        """,
        ExternalLabel("zooms", start.getInstruction(at + 1)),
    )
}

/** The photo viewer's methods that slide it, away on Back and up for a photo opened without its place (583 `A0C` and `A0G`). */
internal fun photoViewerSlides(viewer: ClassDef): List<Method> {
    val slides = viewer.methods.filter { method -> method.code().any { it.called?.makesASlide() == true } }
    if (slides.isEmpty()) throw PatchException("$PATCH: no method of ${viewer.type} slides it")
    return slides
}

/**
 * Has the photo viewer's slides, and the fade of its background that goes with each, ask the
 * extension for their length, as the photo page's do (see PhotoPage.kt).
 */
internal fun quietPhotoViewerSlides() {
    val viewer = mutableClassDefByOrNull(PHOTO_VIEWER) ?: throw PatchException("$PATCH: no $PHOTO_VIEWER")
    wrapLengths(checkedLengths(photoViewerSlides(viewer)), PHOTO_VIEWER_LENGTH)
}
