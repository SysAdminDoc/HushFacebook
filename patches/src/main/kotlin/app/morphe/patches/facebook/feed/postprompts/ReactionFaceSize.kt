/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postprompts

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.layout.theme.INLINE_REACTIONS
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.ControlFlow
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/*
 * Reaction face size (#721, the 2026-12-28 ask for bigger faces). Read from 591 arm64, 2026-12-28;
 * the obfuscated names here are for reviewers, the code never writes one down.
 *
 * Two drawables hold every reaction preview's faces. Each works out one pixel size, sets every face
 * to it and answers it as its own height, and Litho lays the drawable out from that:
 * - FDSInlineReactions' facepile, under posts and on comments: the component's static factory (591
 *   LX/03to;->A09) reads the size it was handed, or its 16 dp default, as a long and turns it into
 *   pixels with a call answering int (LX/0ySx;->MIy). Its second such call turns the 2 dp ring into
 *   pixels from a literal. The hook goes on the first call's answer.
 * - The token pile (591 LX/0D1v), the bling bar's and the comment sheet header's: its constructor's
 *   first getDimensionPixelSize is the face size, kept in the int field its getIntrinsicHeight
 *   answers. The hook goes on that read.
 * The extension answers the pixels scaled by Reaction face size, so the faces are laid out bigger
 * rather than drawn bigger in the room Facebook gave them.
 */

internal const val FACE_SIZE = "$EXTENSION_PACKAGE/feed/ReactionFaceSize;->pixels(I)I"

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

private fun Instruction.methodReference(): MethodReference? = (this as? ReferenceInstruction)?.reference as? MethodReference

private fun Instruction.fieldReference(): FieldReference? = (this as? ReferenceInstruction)?.reference as? FieldReference

/** Where a size in pixels is taken: the method, the index of its move-result and the register it lands in. */
internal class FaceSizeSite(val method: Method, val result: Int, val register: Int)

/** [site] when only its move-result runs into the instruction after it, so the hook put there runs on every way in. */
private fun reachedOnlyInOrder(site: FaceSizeSite): FaceSizeSite? {
    val flow = ControlFlow.of(site.method)
    val next = site.result + 1
    val jumpedTo = flow.normal.indices.any { from -> from != site.result && (next in flow.normal[from] || next in flow.exceptional[from]) }
    return site.takeUnless { jumpedTo }
}

/**
 * The facepile [factory]'s face size: the move-result of the first of its two `(J)I` calls, the one
 * handed a long read from a field right before it. Null in any other shape.
 */
internal fun facepileSizeSite(factory: Method): FaceSizeSite? {
    val code = factory.implementation?.instructions?.toList() ?: return null
    val calls = code.indices.filter { at ->
        val reference = code[at].methodReference() ?: return@filter false
        (code[at].opcode == Opcode.INVOKE_INTERFACE || code[at].opcode == Opcode.INVOKE_VIRTUAL) &&
            reference.returnType == "I" && reference.parameterTypes.map(CharSequence::toString) == listOf("J")
    }
    if (calls.size != 2) return null
    val first = calls.first()
    if (code.getOrNull(first - 1)?.opcode != Opcode.IGET_WIDE) return null
    val result = code.getOrNull(first + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT } as? OneRegisterInstruction ?: return null
    return reachedOnlyInOrder(FaceSizeSite(factory, first + 1, result.registerA))
}

/**
 * The token [pile]'s face size: in its one constructor, the move-result of the first
 * getDimensionPixelSize, put straight into the int field getIntrinsicHeight answers. Null otherwise.
 */
internal fun pileSizeSite(pile: ClassDef): FaceSizeSite? {
    val height = pile.methods.firstOrNull {
        it.name == "getIntrinsicHeight" && it.parameterTypes.isEmpty() && it.returnType == "I" && it.implementation != null
    }?.implementation?.instructions?.toList() ?: return null
    val field = height.firstOrNull { it.opcode == Opcode.IGET }?.fieldReference() ?: return null
    val constructors = pile.methods.filter { it.name == "<init>" && it.implementation != null }
    if (constructors.size != 1) return null
    val constructor = constructors.single()
    val code = constructor.implementation!!.instructions.toList()
    val read = code.indexOfFirst {
        val reference = it.methodReference()
        it.opcode == Opcode.INVOKE_VIRTUAL && reference?.definingClass == RESOURCES && reference.name == "getDimensionPixelSize"
    }
    if (read < 0) return null
    val result = code.getOrNull(read + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT } as? OneRegisterInstruction ?: return null
    val put = code.getOrNull(read + 2)?.takeIf { it.opcode == Opcode.IPUT } ?: return null
    val putField = put.fieldReference() ?: return null
    if ((put as TwoRegisterInstruction).registerA != result.registerA) return null
    if (putField.definingClass != field.definingClass || putField.name != field.name || putField.type != "I") return null
    return reachedOnlyInOrder(FaceSizeSite(constructor, read + 1, result.registerA))
}

/** The facepile's static factory on FDSInlineReactions, as [hideReactionPreview] finds it. */
internal fun facepileFactory(): Method {
    val components = classDefByStrings(INLINE_REACTIONS, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
    val component = components.singleOrNull() ?: refuse("expected one component named $INLINE_REACTIONS, found ${components.size}")
    val faces = facepileTypes(component) { type ->
        classDefByOrNull(type)?.let { it.superclass == DRAWABLE && it.methods.any { m -> isDrawMethod(m, "draw") } } == true
    }
    val facepile = faces.singleOrNull() ?: refuse("expected one Drawable built by ${component.type}'s static factory, found ${faces.size}")
    val factories = component.methods.filter { AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == facepile }
    return factories.singleOrNull() ?: refuse("expected one static method on ${component.type} returning $facepile, found ${factories.size}")
}

/** Puts the extension's scaled pixels in [site]'s register right after Facebook works them out. */
private fun hookSize(site: FaceSizeSite) {
    val method = mutableClassDefBy(site.method.definingClass).methods.first {
        it.name == site.method.name && it.returnType == site.method.returnType &&
            it.parameterTypes.map(CharSequence::toString) == site.method.parameterTypes.map(CharSequence::toString)
    }
    val register = site.register
    method.addInstructions(
        site.result + 1,
        """
            invoke-static/range { v$register .. v$register }, $FACE_SIZE
            move-result v$register
        """,
    )
}

/**
 * Lays every reaction preview's faces out at Reaction face size (#721). Refuses unless both
 * drawables' sizes are found; nothing is changed until they are.
 */
internal fun sizeReactionFaces() {
    val factory = facepileFactory()
    val facepile = facepileSizeSite(factory) ?: refuse("${factory.definingClass}->${factory.name} works out its face size in another way")
    val pileType = findLeftOutSites().pile
    val pile = classDefByOrNull(pileType) ?: refuse("$pileType isn't in this build")
    val piled = pileSizeSite(pile) ?: refuse("$pileType reads its face size in another way")
    hookSize(facepile)
    hookSize(piled)
}
