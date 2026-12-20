/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.hook

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.methodsNaming
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.util.ControlFlow
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import app.morphe.util.getReference
import app.morphe.util.readOnly
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction10t
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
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
internal fun guardMediaFetcherAttach() {
    val register = methodsNaming(CLOSED_FETCHER) { method ->
        method.returnType == "V" && method.parameterTypes.size == 1 &&
            method.readOnly().implementation?.instructions?.any {
                it.getReference<MethodReference>()?.toString() == ADD_LISTENER
            } == true
    }.singleOrNull() ?: throw PatchException("$MEDIA_ATTACH: expected one listener registration checking CLOSED")

    val close = classDefByOrNull(register.definingClass)?.methods?.singleOrNull { method ->
        method.parameterTypes.isEmpty() && method.returnType == "V" &&
            method.readOnly().implementation?.instructions?.any {
                it.getReference<MethodReference>()?.toString() == "Ljava/util/concurrent/CopyOnWriteArrayList;->clear()V"
            } == true
    } ?: throw PatchException("$MEDIA_ATTACH: expected one close clearing the listener list")

    val effects = mutableListOf<Method>()
    val cleanups = mutableListOf<Method>()
    classDefForEachReferencing(types = listOf(register.definingClass)) { owner ->
        for (method in owner.methods) {
            if (method.name != "invoke" || method.parameterTypes.isNotEmpty() || method.returnType != "Ljava/lang/Object;") continue
            val code = method.readOnly().implementation?.instructions ?: continue
            if (code.count { it.getReference<MethodReference>() == register } == 2) effects += method
            if (code.any { it.getReference<MethodReference>() == close }) cleanups += method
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

    val cleanup = cleanups.singleOrNull()
        ?: throw PatchException("$MEDIA_ATTACH: expected one cleanup switch, found ${cleanups.size}")
    guardMediaFetcherClose(cleanup, close, status, closed)

    val at = calls.single { it != guarded }
    if (at < 3 || code[at - 3].opcode != Opcode.CHECK_CAST || code[at - 1].opcode != Opcode.CHECK_CAST ||
        code[at].opcode != Opcode.INVOKE_VIRTUAL || flow.normal[at] != listOf(at + 1) ||
        code.indices.any { it != at - 1 && at in flow.normal[it] }
    ) throw PatchException("$MEDIA_ATTACH: expected registration directly after the fetcher and listener casts")

    val receiver = (code[at] as FiveRegisterInstruction).registerC
    val (current, sentinel) = effect.freeLocalsAt(MEDIA_ATTACH, at, 2, targets = listOf(at + 1))
    mutableClassDefBy(effect.definingClass).findMutableMethodOf(effect).apply {
        addInstructions(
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

/**
 * A Page's media card can leave the visible range twice (#760). Two branches close the same
 * kind of fetcher. The first jumps directly to close(), bypassing the second's CLOSED check.
 * Reuse that check so the first close still cancels the request and releases its listeners.
 */
private fun guardMediaFetcherClose(cleanup: Method, close: Method, status: FieldReference, closed: FieldReference) {
    val flow = ControlFlow.of(cleanup)
    val code = flow.instructions
    val call = code.indices.singleOrNull { code[it].getReference<MethodReference>() == close }
        ?: throw PatchException("$MEDIA_ATTACH: expected one shared close")
    val jump = call - 6
    val check = call - 3
    if (jump < 1 || call + 1 >= code.size || code[call].opcode != Opcode.INVOKE_VIRTUAL ||
        code[jump].opcode != Opcode.GOTO || flow.normal[jump] != listOf(call) ||
        code[jump - 1].opcode != Opcode.CHECK_CAST || code[check - 1].opcode != Opcode.CHECK_CAST ||
        code[check].opcode != Opcode.IGET_OBJECT || code[check].getReference<FieldReference>() != status ||
        code[check + 1].opcode != Opcode.SGET_OBJECT || code[check + 1].getReference<FieldReference>() != closed ||
        code[call - 1].opcode != Opcode.IF_EQ || flow.normal[call + 1].size != 1 ||
        flow.normal[call - 1].toSet() != setOf(call, flow.normal[call + 1].single())
    ) throw PatchException("$MEDIA_ATTACH: expected two paths to close, one checking CLOSED")

    val receiver = (code[call] as FiveRegisterInstruction).registerC
    val read = code[check] as TwoRegisterInstruction
    val branch = code[call - 1] as TwoRegisterInstruction
    if (read.registerB != receiver || (code[jump - 1] as OneRegisterInstruction).registerA != receiver ||
        (code[check - 1] as OneRegisterInstruction).registerA != receiver || branch.registerA != read.registerA ||
        branch.registerB != (code[check + 1] as OneRegisterInstruction).registerA
    ) throw PatchException("$MEDIA_ATTACH: cleanup cases no longer share the fetcher register")

    val body = mutableClassDefBy(cleanup.definingClass).findMutableMethodOf(cleanup).implementation!!
    body.replaceInstruction(jump, BuilderInstruction10t(Opcode.GOTO, body.newLabelForIndex(check)))
}
