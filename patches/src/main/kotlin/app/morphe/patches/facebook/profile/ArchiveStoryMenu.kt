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
import app.morphe.patches.facebook.downloads.story.LIST_BUILDER
import app.morphe.patches.facebook.downloads.story.STORY_CARD
import app.morphe.patches.facebook.downloads.story.STORY_VIEWER_MORE_MENU
import app.morphe.patches.facebook.downloads.story.saveItemSite
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.resignedtrust.FB_USER_SESSION
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val ARCHIVE = "$EXTENSION_PACKAGE/profile/OwnArchivedStories;"
private const val BUCKET = "Lcom/facebook/stories/model/StoryBucket;"
private const val REGULAR_CARD = "Lcom/facebook/audience/snacks/model/RegularStoryCard;"
private const val OWNER = "Lcom/facebook/stories/model/AudienceControlData;"
private const val WINDOW = "Landroid/app/Activity;"
private const val OBJECT = "Ljava/lang/Object;"
private const val STRING = "Ljava/lang/String;"
private const val CLICK = "Landroid/content/DialogInterface\$OnClickListener;"

private fun Method.calls() = implementation?.instructions?.toList().orEmpty().mapNotNull {
    (it as? ReferenceInstruction)?.reference as? MethodReference
}

/** getId and getTimestamp read the same tree. Read that tree only while its JNI model is live. */
private fun storyTree(): FieldReference? {
    val card = classDefByOrNull(REGULAR_CARD) ?: return null
    val fields = listOf("getId", "getTimestamp").map { name ->
        val method = card.methods.singleOrNull { it.name == name && it.parameterTypes.isEmpty() } ?: return null
        val read = method.implementation?.instructions?.firstOrNull() ?: return null
        if (read.opcode != Opcode.IGET_OBJECT) return null
        (read as ReferenceInstruction).reference as? FieldReference ?: return null
    }
    return card.fields.singleOrNull { field ->
        AccessFlags.PUBLIC.isSet(field.accessFlags) && AccessFlags.FINAL.isSet(field.accessFlags) &&
            fields.all { it.name == field.name && it.type == field.type }
    }
}

/** The constructor checks the required 'id' argument for null immediately before writing it. */
private fun ownerId(): FieldReference? {
    val owner = classDefByOrNull(OWNER) ?: return null
    val code = owner.methods.singleOrNull { it.name == "<init>" && holdsString(it, "id") }
        ?.implementation?.instructions?.toList() ?: return null
    val label = code.indices.singleOrNull {
        ((code[it] as? ReferenceInstruction)?.reference as? StringReference)?.string == "id"
    } ?: return null
    if (code.getOrNull(label + 1)?.opcode != Opcode.IF_EQZ) return null
    val write = code.getOrNull(label + 2) ?: return null
    if (write.opcode != Opcode.IPUT_OBJECT) return null
    val field = (write as ReferenceInstruction).reference as? FieldReference ?: return null
    return owner.fields.singleOrNull {
        it.name == field.name && it.type == STRING && AccessFlags.PUBLIC.isSet(it.accessFlags)
    }
}

/**
 * The 589 and 590 menu action chooses between the ordinary confirmation and a crosspost prompt.
 * Only the dialog's buttons get Facebook's mutation listeners. Both prompts must still exist.
 */
private fun confirms(click: Method, helper: String): Boolean {
    val calls = click.calls()
    if (calls.any { it.name == "onClick" || it.name == "getDeletePositionDialogOnClickListener" }) return false
    val routes = calls.filter { it.name == "invoke" && it.parameterTypes.isEmpty() }.map { it.definingClass }.toSet()
    return routes.size == 2 && routes.all { type ->
        if (calls.none { it.definingClass == type && it.name == "<init>" }) return@all false
        val prompt = classDefByOrNull(type)?.methods?.singleOrNull {
            it.name == "invoke" && it.parameterTypes.isEmpty() && it.returnType == OBJECT
        } ?: return@all false
        val body = prompt.calls()
        body.any {
            it.definingClass == helper && it.name == "getDeletePositionDialogOnClickListener" &&
                it.returnType == CLICK && it.parameterTypes.size == 10 &&
                it.parameterTypes[4].toString() == BUCKET && it.parameterTypes[5].toString() == STORY_CARD
        } && body.count { it.parameterTypes.firstOrNull()?.toString() == CLICK && it.returnType == "V" } >= 2
    }
}

/** Add a second row only where the menu has already installed its native Delete action. */
internal fun observeArchiveMenu() {
    val menu = classDefByOrNull(STORY_VIEWER_MORE_MENU) ?: return
    val builder = menu.methods.singleOrNull {
        it.parameterTypes.lastOrNull()?.toString() == LIST_BUILDER && holdsString(it, "Delete_Menu_Test_Key")
    } ?: return
    val make = builder.calls().singleOrNull {
        val types = it.parameterTypes.map(CharSequence::toString)
        it.name == "<init>" && types.size == 8 && types[3] == FB_USER_SESSION && types[5] == BUCKET && types[6] == STORY_CARD
    } ?: return
    val types = make.parameterTypes.map(CharSequence::toString)
    val modes = classDefByOrNull(types[0]) ?: return
    if (modes.methods.none { it.name == "<clinit>" && holdsString(it, "ARCHIVED") &&
            holdsString(it, "ACTIVE") && holdsString(it, "HIGHLIGHTED") }) return
    val action = classDefByOrNull(make.definingClass) ?: return
    if (action.interfaces.size != 1 || !AccessFlags.PUBLIC.isSet(action.accessFlags)) return
    val site = saveItemSite(builder, action)
    val click = action.methods.singleOrNull {
        it.name != "<init>" && it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf(site.init.definingClass)
    } ?: return
    if (!confirms(click, types[1])) return
    val window = click.calls().singleOrNull {
        it.returnType == WINDOW && it.parameterTypes.map(CharSequence::toString) == listOf(types[7])
    } ?: return
    // The action's last field is the viewer context. It supplies both the window and the
    // session used to build this very menu. The viewer Fragment releases it in onDestroy.
    val session = builder.calls().singleOrNull {
        it.returnType == FB_USER_SESSION && it.parameterTypes.map(CharSequence::toString) == listOf(types[7])
    } ?: return
    val viewer = classDefByStrings("StoryViewerContextImpl", StringComparisonType.EQUALS)
        .singleOrNull { types[7] in it.interfaces } ?: return
    val release = viewer.methods.singleOrNull {
        it.name != "<init>" && !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" &&
            it.parameterTypes.isEmpty() && it.calls().any { call -> call.definingClass == "Ljava/util/Map;" && call.name == "get" }
    } ?: return
    val owner = ownerId() ?: return
    val tree = storyTree() ?: return
    val fields = listOf(types[0], FB_USER_SESSION, BUCKET, STORY_CARD, types[7]).map { type ->
        action.fields.singleOrNull { it.type == type && AccessFlags.PUBLIC.isSet(it.accessFlags) &&
            AccessFlags.FINAL.isSet(it.accessFlags) && !AccessFlags.STATIC.isSet(it.accessFlags) } ?: return
    }
    val row = site.init.parameterTypes.map(CharSequence::toString)
    if (row.size != 10 || row[6] != STRING || row[7] != STRING) return

    val reader = mutableClassDefBy(ARCHIVE).methods.single { it.name == "inspect" }
    reader.addInstructions(
        0,
        """
            check-cast p0, ${action.type}
            iget-object p1, p0, ${fields[0]}
            iget-object p2, p0, ${fields[1]}
            iget-object p3, p0, ${fields[2]}
            iget-object p4, p0, ${fields[3]}
            iget-object p8, p0, ${fields[4]}
            if-eqz p8, :absent
            invoke-static { p8 }, $session
            move-result-object p5
            if-ne p2, p5, :absent
            invoke-static { p8 }, $window
            move-result-object p5
            invoke-virtual { p3 }, $BUCKET->getOwner()$OWNER
            move-result-object p6
            if-eqz p6, :absent
            iget-object p6, p6, $owner
            instance-of p7, p4, $REGULAR_CARD
            if-eqz p7, :absent
            move-object p7, p4
            check-cast p7, $REGULAR_CARD
            iget-object p7, p7, $tree
            invoke-static/range { p1 .. p8 }, $ARCHIVE->snapshot($OBJECT$OBJECT$OBJECT$OBJECT$WINDOW$STRING$OBJECT$OBJECT)$OBJECT
            move-result-object p0
            return-object p0
        """,
        ExternalLabel("absent", reader.getInstruction(0)),
    )

    mutableClassDefBy(viewer.type).findMutableMethodOf(release).addInstructions(
        0, "invoke-static/range { p0 .. p0 }, $ARCHIVE->viewerClosed($OBJECT)V",
    )

    // The constructor arguments are still live and the method returns immediately after this add.
    val item = "v${site.itemRegister}"
    val listener = "v${site.actionRegister}"
    val build = mutableClassDefBy(menu.type).findMutableMethodOf(builder)
    build.addInstructions(
        site.addIndex + 1,
        """
            invoke-static { $listener, $item }, $ARCHIVE->offered($OBJECT$OBJECT)$OBJECT
            move-result-object $listener
            if-eqz $listener, :done
            check-cast $listener, ${row.first()}
            invoke-static {}, $ARCHIVE->title()$STRING
            move-result-object v${site.titleRegister}
            const-string v${site.titleRegister + 1}, "Hushfacebook_Archive_Review"
            new-instance $item, ${site.init.definingClass}
            invoke-direct/range { $item .. v${site.lastRegister} }, ${site.init}
            invoke-virtual { v${site.listRegister}, $item }, $LIST_BUILDER->add($OBJECT)$LIST_BUILDER
        """,
        ExternalLabel("done", build.getInstruction(site.addIndex + 1)),
    )
}
