/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.profile

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.comments.options.sheetRender
import app.morphe.patches.facebook.comments.options.sheetRowBuilder
import app.morphe.patches.facebook.downloads.photo.COMMENT_SHEET_SOCKET
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.resignedtrust.FB_USER_SESSION
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val COMMENTS = "$EXTENSION_PACKAGE/profile/OwnComments;"
private const val CONTEXT = "Landroid/content/Context;"
private const val LOGGING = "Lcom/facebook/api/ufiservices/common/FeedbackLoggingParams;"
private const val OBJ = "Ljava/lang/Object;"

/**
 * The older sheet (#635) builds Delete and Remove with the same trash icon. Only Delete supplies a
 * second string for accessibility. It reads the comment, session and listener from the sheet
 * fragment and opens a two-button dialog. Keep those inputs before the sheet detaches.
 */
internal fun observeCommentSheetDelete() {
    val sheets = classDefByStrings(COMMENT_SHEET_SOCKET, StringComparisonType.EQUALS)
    val render = sheetRender(sheets) ?: return
    val row = sheetRowBuilder(render) ?: return
    val code = render.implementation?.instructions?.toList() ?: return
    fun ref(i: Int) = (code.getOrNull(i) as? ReferenceInstruction)?.reference
    val at = code.indices.singleOrNull {
        ref(it) == row && it >= 10 && it + 3 < code.size &&
            code[it - 1].opcode == Opcode.MOVE_RESULT_OBJECT && ref(it - 2) == ref(it - 10) &&
            code[it + 2].opcode == Opcode.IF_EQZ && (ref(it + 3) as? MethodReference)?.name == "add"
    } ?: return
    val ctor = ref(at - 6) as? MethodReference ?: return
    if (ctor.name != "<init>" || ctor.parameterTypes.joinToString("") != "$OBJ${OBJ}I") return
    val owner = (code[at - 6] as? FiveRegisterInstruction)?.registerD ?: return

    // 589 0WqU and 590 0glH both pass these arguments to the prompt. No other option does.
    val click = classDefByOrNull(ctor.definingClass)?.methods?.singleOrNull {
        it.name == "invoke" && it.parameterTypes.map { p -> p.toString() } == listOf(OBJ)
    }?.implementation?.instructions?.toList() ?: return
    fun target(i: Int) = (click.getOrNull(i) as? ReferenceInstruction)?.reference
    val callAt = click.indices.singleOrNull {
        val method = target(it) as? MethodReference ?: return@singleOrNull false
        method.returnType == "V" && method.parameterTypes.size == 5 &&
            method.parameterTypes.take(3).map(CharSequence::toString) == listOf(CONTEXT, LOGGING, FB_USER_SESSION)
    } ?: return
    val show = target(callAt) as MethodReference
    val dialog = classDefByOrNull(show.definingClass)?.methods?.singleOrNull { it == show } ?: return
    if (!AccessFlags.PUBLIC.isSet(dialog.accessFlags) || dialog.implementation?.instructions?.count {
            val method = (it as? ReferenceInstruction)?.reference as? MethodReference
            method?.parameterTypes?.firstOrNull()?.toString() == "Landroid/content/DialogInterface\$OnClickListener;"
        } != 2) return
    val logAt = (callAt - 14 until callAt).singleOrNull {
        (target(it) as? MethodReference)?.returnType == LOGGING
    } ?: return
    val log = target(logAt) as MethodReference
    val source = target(logAt - 3) as? FieldReference ?: return
    val host = target(logAt - 6) as? MethodReference ?: return
    if (host.name != "getContext" || host.returnType != CONTEXT || log.parameterTypes.isNotEmpty()) return
    val listener = target(logAt - 8) as? FieldReference ?: return
    val wrapper = target(logAt - 10) as? FieldReference ?: return
    val fragment = target(logAt - 11) as? FieldReference ?: return
    val session = target(callAt - 6) as? FieldReference ?: return
    if (listOf(source, session, wrapper, listener).any { it.definingClass != fragment.type } ||
        listOf(session.type, wrapper.type, listener.type) != show.parameterTypes.drop(2).map(CharSequence::toString)) return
    val holder = classDefByOrNull(render.definingClass)?.fields?.singleOrNull {
        it.type == fragment.definingClass && AccessFlags.PUBLIC.isSet(it.accessFlags)
    } ?: return

    // 589 calls a static accessor. 590 passes the fragment's provider to a lazy getter.
    val helper = when (val part = target(logAt + 3)) {
        is MethodReference -> if (part.returnType == show.definingClass) "invoke-static { p0 }, $part" else return
        is FieldReference -> {
            val get = target(logAt + 4) as? MethodReference ?: return
            if (part.definingClass != fragment.type || get.parameterTypes.size != 1) return
            "iget-object p6, p0, $part\ninvoke-static { p6 }, $get"
        }
        else -> return
    }
    val extension = mutableClassDefBy(COMMENTS)
    val inspect = extension.methods.single { it.name == "inspectSheet" }
    val inputs = OBJ.repeat(6)
    inspect.addInstructions(
        0,
        """
            check-cast p0, ${render.definingClass}
            iget-object p0, p0, $holder
            if-eqz p0, :skip
            iget-object p0, p0, $fragment
            if-eqz p0, :skip
            invoke-virtual { p0 }, $host
            move-result-object p1
            if-eqz p1, :skip
            iget-object p2, p0, $source
            instance-of p6, p2, ${log.definingClass}
            if-eqz p6, :skip
            check-cast p2, ${log.definingClass}
            invoke-interface { p2 }, $log
            move-result-object p2
            iget-object p3, p0, $session
            iget-object p4, p0, $wrapper
            iget-object p5, p0, $listener
            $helper
            move-result-object p0
            invoke-static {}, $EXTENSION_PACKAGE/profile/OwnPosts;->viewer()Ljava/lang/String;
            move-result-object p6
            invoke-static/range { p0 .. p6 }, ${COMMENTS}->rememberSheet($OBJ$CONTEXT${OBJ.repeat(4)}Ljava/lang/String;)$EXTENSION_PACKAGE/profile/BulkDelete${'$'}Item;
            return-void
        """,
        ExternalLabel("skip", inspect.getInstruction(0)),
    )
    val casts = (listOf(show.definingClass) + show.parameterTypes.map(CharSequence::toString))
        .mapIndexed { i, type -> "check-cast p$i, $type" }.joinToString("\n")
    extension.methods.single { it.name == "openSheet" && it.parameterTypes.joinToString("") == inputs }.addInstructions(
        0,
        """
            $casts
            invoke-virtual/range { p0 .. p5 }, $show
            const/4 p0, 1
            return p0
        """,
    )
    mutableClassDefBy(render.definingClass).findMutableMethodOf(render)
        .addInstructions(at + 4, "invoke-static { v$owner }, ${COMMENTS}->offeredSheet($OBJ)V")
}
