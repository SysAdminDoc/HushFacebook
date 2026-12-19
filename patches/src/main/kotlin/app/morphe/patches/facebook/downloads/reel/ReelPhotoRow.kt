/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.downloads.reel

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.media.pip.sheetContext
import app.morphe.patches.facebook.misc.extension.parameterRegister
import app.morphe.patches.facebook.misc.extension.requireFreeAt
import app.morphe.patches.facebook.misc.upsells.enumConstant
import app.morphe.util.singleOrPatchException
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

/** The extension class that answers the row and handles its tap. */
internal const val PHOTO_ROW_HANDLER = "Lapp/morphe/extension/facebook/download/ReelPhoto;"

/** The id the added row carries, in the place Facebook's rows carry theirs. */
internal const val PHOTO_ROW_ID = "hushfacebook_save_reel_photo"

/** The helper this adds to the sheet builder's class. */
internal const val PHOTO_ROW_HELPER = "hushfacebookReelPhotoRow"

/**
 * The name of the icon constant the row draws: Facebook's photo with a download arrow. The icon
 * enum names it beside COPY, which Copy caption draws, on 589 and 590 alike.
 */
internal const val PHOTO_ICON = "PHOTO_DOWNLOAD"

internal const val LENS_HANDLER = "Lapp/morphe/extension/facebook/download/PhotoSearch;"
internal fun BytecodePatchContext.addLensRow(patch: String, sheet: MoreSheet) =
    addPhotoAction(patch, sheet, LENS_HANDLER, "hushfacebookLensRow", "hushfacebook_copy_text_lens", "COPY")

private const val CONTEXT = "Landroid/content/Context;"
private const val STRING = "Ljava/lang/String;"
private const val LIST = "Ljava/util/List;"
private const val OBJECT = "Ljava/lang/Object;"

/**
 * Puts a Save photo row in a reel's More sheet, under Download (#715), drawn with Facebook's photo
 * download icon (the plain download icon when the build names none). A helper on the builder's class hands the
 * sheet's Context and the reel's video id to [PHOTO_ROW_HANDLER] and builds the row when it gets a
 * handler back, which it does while Download any reel is on. The tap saves the picture the reel
 * shows at that moment. The handler class is made to implement the row's click interface, with the
 * interface's one method calling its `run()`.
 *
 * Added after Copy caption's helper call and before Download's, so it runs between them and lands
 * between them: Download, Save photo, Copy caption.
 */
internal fun BytecodePatchContext.addReelPhotoRow(patch: String, sheet: MoreSheet) =
    addPhotoAction(patch, sheet, PHOTO_ROW_HANDLER, PHOTO_ROW_HELPER, PHOTO_ROW_ID, PHOTO_ICON)

private fun BytecodePatchContext.addPhotoAction(
    patch: String, sheet: MoreSheet, handler: String, helperName: String, rowId: String, iconName: String,
) {
    // Checked before anything changes, so a class set without the extension leaves the sheet as it was.
    if (classDefByOrNull(handler) == null) throw PatchException("$patch: no $handler to answer $rowId")
    val builder = sheet.builder
    val parameters = builder.parameterTypes.map(CharSequence::toString)
    val context = sheetContext(sheet)
    val id = parameters.indices.filter { parameters[it] == STRING }
        .singleOrPatchException("$patch: the one video id parameter of ${builder.definingClass}->${builder.name}")
    val list = parameters.indices.filter { parameters[it] == LIST }
        .singleOrPatchException("$patch: the one row list parameter of ${builder.definingClass}->${builder.name}")
    val wrap = sheet.iconWrap
    val icon = classDefByOrNull(wrap.parameterTypes.single().toString())
        ?.let { runCatching { enumConstant(it, iconName) }.getOrNull() }
        ?: sheet.downloadIcon

    // The three values go to v0 to v2 first thing in the builder, proved free there before anything changes.
    builder.requireFreeAt(patch, 0, listOf(0, 1, 2))
    implementClick(sheet, handler)

    // The helper, with fresh registers: v0 to v7 for the handler, v8 up for the row.
    val rowParameters = sheet.row.parameterTypes.map(CharSequence::toString)
    val helperParameters = listOf(context.type, STRING, LIST)
    val locals = maxOf(16, 9 + rowParameters.size)
    val helper = ImmutableMethod(
        builder.definingClass,
        helperName,
        helperParameters.map { ImmutableMethodParameter(it, null, null) },
        "V",
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(locals + helperParameters.size),
    ).toMutable().apply {
        addInstructions(
            0,
            """
                move-object/from16 v0, p0
                if-eqz v0, :done
                iget-object v1, v0, ${context.field}
                move-object/from16 v2, p1
                invoke-static { v1, v2 }, $handler->forReel($CONTEXT$STRING)$handler
                move-result-object v7
                if-eqz v7, :done
                check-cast v7, ${sheet.click}
                sget-object v6, ${icon.definingClass}->${icon.name}:${icon.type}
                invoke-static { v6 }, ${wrap.definingClass}->${wrap.name}(${wrap.parameterTypes.single()})${wrap.returnType}
                move-result-object v6
                invoke-static { }, $handler->label()$STRING
                move-result-object v5
                new-instance v8, ${sheet.row.definingClass}
${rowArguments(rowParameters, sheet.click, wrap.returnType, rowId)}
                invoke-direct/range { v8 .. v${8 + rowParameters.size} }, ${sheet.row.definingClass}-><init>(${rowParameters.joinToString("")})V
                move-object/from16 v0, p2
                invoke-interface { v0, v8 }, $LIST->add($OBJECT)Z
                :done
                return-void
            """,
        )
    }
    mutableClassDefBy(builder.definingClass).methods.add(helper)

    // First thing in the builder, before its own checks.
    builder.addInstructions(
        0,
        """
            move-object/from16 v0, ${builder.parameterRegister(context.parameter)}
            move-object/from16 v1, ${builder.parameterRegister(id)}
            move-object/from16 v2, ${builder.parameterRegister(list)}
            invoke-static/range { v0 .. v2 }, ${builder.definingClass}->$helperName(${helperParameters.joinToString("")})V
        """,
    )
}
