/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefByOrNull
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.ads.affiliate.writesRegister
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

private const val REEL_ITEMS = "watch_items"
private const val RESIZED = "hushfacebookReelsResized"
private const val LIST = "Ljava/util/List;"

private fun Instruction.ref() = (this as? ReferenceInstruction)?.reference
private fun Method.code() = implementation?.instructions?.toList().orEmpty()

/** The Reels root stores the data and then the literal key on the same list section. */
private fun Method.reelListKeys() = code().windowed(3).mapNotNull { (data, literal, key) ->
    if ((literal.ref() as? StringReference)?.string != REEL_ITEMS ||
        data.opcode != Opcode.IPUT_OBJECT || key.opcode != Opcode.IPUT_OBJECT ||
        (data as TwoRegisterInstruction).registerB != (key as TwoRegisterInstruction).registerB ||
        key.registerA != (literal as OneRegisterInstruction).registerA
    ) return@mapNotNull null
    val rows = data.ref() as FieldReference
    val field = key.ref() as FieldReference
    if (rows.type == LIST && field.type == "Ljava/lang/String;") rows.definingClass to field else null
}

/**
 * #531. A turn changes the root's height. DataDiffSection compares only the list and two flags,
 * then its callback treats the same reel object as unchanged. Check the parent heights at both
 * steps. The bit belongs to this one diff, so concurrent lists never borrow it. Leave the item
 * identity check alone so the player stays on the same reel.
 */
internal fun hookReelPageResize(height: FieldReference, warn: (String) -> Unit) {
    val root = classDefByOrNull(height.definingClass) ?: return warn("no Reels root for $height")
    val section = root.superclass?.let { classDefByOrNull(it) } ?: return warn("no base section for ${root.type}")
    val parent = section.instanceFields.singleOrNull { it.type == section.type && AccessFlags.PUBLIC.isSet(it.accessFlags) }
        ?: return warn("no single section parent in ${section.type}")
    val (type, key) = root.methods.filter { holdsString(it, REEL_ITEMS) }.flatMap { it.reelListKeys() }.distinct()
        .singleOrNull() ?: return warn("no single $REEL_ITEMS list key in ${root.type}")
    val list = mutableClassDefByOrNull(type) ?: return warn("no $REEL_ITEMS list class $type")
    if (list.superclass != section.type || list.methods.none { it.name == "<init>" && holdsString(it, "DataDiffSection") } ||
        root.instanceFields.none { it == height && AccessFlags.PUBLIC.isSet(it.accessFlags) } ||
        section.instanceFields.none { it == key && AccessFlags.PUBLIC.isSet(it.accessFlags) }
    ) return warn("no readable Reels height and key on ${root.type} and $type")

    val same = list.methods.singleOrNull { method ->
        !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "Z" &&
            method.parameterTypes.map(Any::toString) == listOf(section.type) &&
            method.code().any { it.ref().toString() == "$LIST->equals(Ljava/lang/Object;)Z" }
    } ?: return warn("no list equality check in $type")
    val diff = list.methods.singleOrNull {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" && it.parameterTypes.size == 4 &&
            it.parameterTypes.slice(1..2).map(Any::toString) == listOf(section.type, section.type)
    } ?: return warn("no list diff in $type")
    val code = diff.code()
    val init = code.withIndex().singleOrNull { (_, instruction) ->
        val call = instruction.ref() as? MethodReference
        instruction.opcode == Opcode.INVOKE_DIRECT && call?.name == "<init>" &&
            call.parameterTypes.map(Any::toString) == listOf(diff.parameterTypes.last().toString(), LIST, LIST)
    } ?: return warn("no single diff callback in $type")
    val old = diff.implementation!!.registerCount - 3
    if (same.implementation!!.registerCount !in 3..16 || old !in 2..14 ||
        code.take(init.index).any { it.opcode != Opcode.CHECK_CAST && (writesRegister(it, old) || writesRegister(it, old + 1)) }
    ) return warn("no usable pair of sections in $type")

    val callbackType = (init.value.ref() as MethodReference).definingClass
    val callback = mutableClassDefByOrNull(callbackType) ?: return warn("no diff callback $callbackType")
    val checks = callback.superclass?.let { mutableClassDefByOrNull(it) } ?: return warn("no base for $callbackType")
    val contents = checks.methods.singleOrNull { method ->
        !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "Z" &&
            method.parameterTypes.map(Any::toString) == listOf("I", "I") &&
            method.code().let { body ->
                body.count { it.ref().toString() == "$LIST->get(I)Ljava/lang/Object;" } == 2 &&
                    body.any { it.opcode == Opcode.IF_NE } &&
                    body.any { it.ref().toString() == "Ljava/lang/Object;->equals(Ljava/lang/Object;)Z" }
            }
    } ?: return warn("no content check for $callbackType")
    val cast = contents.code().withIndex().singleOrNull { (_, it) ->
        it.opcode == Opcode.CHECK_CAST && it.ref().toString() == callbackType
    } ?: return warn("no cast to $callbackType in the content check")
    val self = (cast.value as OneRegisterInstruction).registerA
    if (self > 15 || list.methods.any { it.name == RESIZED } || callback.fields.any { it.name == RESIZED }) {
        return warn("cannot mark a Reels resize on $callbackType")
    }
    val local: Int
    val changed: Int
    try {
        local = diff.freeLocalsAt(RESIZED, init.index + 1, 1).single()
        changed = contents.freeLocalsAt(RESIZED, cast.index + 1, 1).single()
    } catch (failure: PatchException) {
        return warn("no free register for a Reels resize: ${failure.message}")
    }

    val gate = resizeGate(type, key, parent, height)
    val flag = ImmutableField(callbackType, RESIZED, "Z", AccessFlags.PUBLIC.value, null, null, null).toMutable()
    list.methods.add(gate)
    // Both views are cached independently, and another patch may already have read either.
    callback.fields.add(flag)
    callback.instanceFields.add(flag)
    same.addInstructions(
        0,
        """
            invoke-static { p0, p1 }, $gate
            move-result v0
            if-eqz v0, :facebook
            const/4 v0, 0x0
            return v0
        """,
        ExternalLabel("facebook", same.getInstruction(0)),
    )
    diff.addInstructions(
        init.index + 1,
        """
            invoke-static { p2, p3 }, $gate
            move-result v$local
            iput-boolean v$local, v${(init.value as FiveRegisterInstruction).registerC}, $flag
        """,
    )
    contents.addInstructions(
        cast.index + 1,
        """
            iget-boolean v$changed, v$self, $flag
            if-eqz v$changed, :facebook
            const/4 v$changed, 0x0
            return v$changed
        """,
        ExternalLabel("facebook", contents.getInstruction(cast.index + 1)),
    )
}

/** Only the two interned watch_items keys can reach the Reels classes or the extension. */
private fun resizeGate(type: String, key: FieldReference, parent: FieldReference, height: FieldReference) =
    ImmutableMethod(
        type, RESIZED, List(2) { ImmutableMethodParameter(parent.type, null, null) }, "Z",
        AccessFlags.PRIVATE.value or AccessFlags.STATIC.value, null, null, MutableMethodImplementation(5),
    ).toMutable().apply {
        addInstructions(
            0,
            """
                if-eqz p0, :keep
                if-eqz p1, :keep
                const-string/jumbo v0, "$REEL_ITEMS"
                iget-object v1, p0, $key
                if-ne v0, v1, :keep
                iget-object v1, p1, $key
                if-ne v0, v1, :keep
                iget-object v0, p0, $parent
                iget-object v1, p1, $parent
                instance-of v2, v0, ${height.definingClass}
                if-eqz v2, :keep
                instance-of v2, v1, ${height.definingClass}
                if-eqz v2, :keep
                check-cast v0, ${height.definingClass}
                check-cast v1, ${height.definingClass}
                iget v0, v0, $height
                iget v1, v1, $height
                if-eq v0, v1, :keep
                invoke-static { v0, v1 }, $TAB_BAR_SCROLL_AWAY->refreshReels(II)Z
                move-result v2
                return v2
                :keep
                const/4 v2, 0x0
                return v2
            """,
        )
    }
