/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.hook

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.methodsNaming
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.util.ControlFlow
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import app.morphe.util.getReference
import app.morphe.util.readOnly
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val CLOSED_FETCHER = "Calling method of closed() fetcher"
private const val ADD_LISTENER = "Ljava/util/concurrent/CopyOnWriteArrayList;->add(Ljava/lang/Object;)Z"
private const val MEDIA_ATTACH = "Feed filter (media listener)"

/**
 * Litho can attach a row again after the media fetcher captured by its effect has closed (#755).
 * The two effects share a switch. One already skips registration on CLOSED. Give the other the
 * same test, leaving both detach callbacks intact. Detach removes a listener even after close,
 * which just finds an empty list. The fetcher's own checks still apply to every other caller.
 */
internal fun BytecodePatchContext.guardMediaFetcherAttach() {
    val register = methodsNaming(CLOSED_FETCHER) { method ->
        method.returnType == "V" && method.parameterTypes.size == 1 &&
            method.readOnly().implementation?.instructions?.any {
                it.getReference<MethodReference>()?.toString() == ADD_LISTENER
            } == true
    }.singleOrNull() ?: throw PatchException("$MEDIA_ATTACH: expected one listener registration checking CLOSED")

    val effects = mutableListOf<Method>()
    classDefForEachReferencing(types = listOf(register.definingClass)) { owner ->
        owner.methods.filterTo(effects) { method ->
            method.name == "invoke" && method.parameterTypes.isEmpty() && method.returnType == "Ljava/lang/Object;" &&
                method.readOnly().implementation?.instructions?.count { it.getReference<MethodReference>() == register } == 2
        }
    }
    val effect = effects.singleOrNull()
        ?: throw PatchException("$MEDIA_ATTACH: expected one pair of attach callbacks, found ${effects.size}")
    val flow = ControlFlow.of(effect)
    val code = flow.instructions
    val calls = code.indices.filter { code[it].getReference<MethodReference>() == register }
    val guarded = calls.singleOrNull { at ->
        at >= 5 && code[at - 5].opcode == Opcode.IGET_OBJECT && code[at - 4].opcode == Opcode.SGET_OBJECT &&
            code[at - 3].opcode == Opcode.IF_EQ && at + 1 in flow.normal[at - 3]
    } ?: throw PatchException("$MEDIA_ATTACH: expected one callback already skipping registration")
    val status = code[guarded - 5].getReference<FieldReference>()!!
    val closed = code[guarded - 4].getReference<FieldReference>()!!
    val fields = register.readOnly().implementation!!.instructions.mapNotNull { it.getReference<FieldReference>() }
    if (status.definingClass != register.definingClass || status.type != "Ljava/lang/Integer;" ||
        closed.type != status.type || fields.take(2) != listOf(status, closed)
    ) {
        throw PatchException("$MEDIA_ATTACH: the callback and the fetcher no longer check the same status")
    }

    val at = calls.single { it != guarded }
    if (at < 3 || code[at - 3].opcode != Opcode.CHECK_CAST || code[at - 1].opcode != Opcode.CHECK_CAST ||
        code[at].opcode != Opcode.INVOKE_VIRTUAL || flow.normal[at] != listOf(at + 1) ||
        code.indices.any { it != at - 1 && at in flow.normal[it] }
    ) throw PatchException("$MEDIA_ATTACH: expected registration directly after the fetcher and listener casts")

    val receiver = (code[at] as FiveRegisterInstruction).registerC
    val (current, sentinel) = effect.freeLocalsAt(MEDIA_ATTACH, at, 2, targets = listOf(at + 1))
    mutableClassDefBy(effect.definingClass).findMutableMethodOf(effect).apply {
        addInstructionsWithLabels(
            at,
            """
                iget-object v$current, v$receiver, $status
                sget-object v$sentinel, $closed
                if-eq v$current, v$sentinel, :detach
            """,
            ExternalLabel("detach", getInstruction(at + 1)),
        )
    }
}
