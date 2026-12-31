/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/*
 * Like, Comment, Share and Save down a long video's right side in the Reels viewer (#525). Read
 * from 588 arm64 and seen on the S22; obfuscated names here are for reviewers, the code never
 * writes one down.
 *
 * - A long video (a 57:55 live replay from Saved, the reporter's films from the Reels library) gets
 *   a viewer config with a preset button list. Facebook's config providers (LX/0Cbt, LX/06Cn and
 *   LX/06HY ->HTL) hand a story their long-form check says yes to the config LX/06gB;->A00 makes,
 *   whose list is DOTS_3_HORIZONTAL alone. The others get a config without a list.
 * - The side column's list builder (LX/09rg;->A03) returns a config's list as it is, ahead of
 *   building its usual one (LIKE, COMMENT, SHARE, BOOKMARK and the dots), so a long video's column
 *   walks the three dots and nothing else. Its Like, Comment, Share and Save need nothing else:
 *   handed the usual list, the column draws them with their counts, as for a short reel.
 * - Right after the builder reads the config's list, the extension is handed it and answers null
 *   for a preset holding none of the four, while the switch is on. The builder's own null check
 *   then goes on to build the usual list. Everything else, the switch off included, keeps the list.
 */

internal const val PRESET_BUTTONS =
    "$EXTENSION_PACKAGE/reels/ReelDeclutter;->presetButtons(Ljava/lang/Object;)Ljava/lang/Object;"

/** The viewer config a side column's list builder takes its preset buttons from. Not obfuscated. */
internal const val VIEWER_CONFIG = "Lcom/facebook/fbshorts/viewer/ui/config/api/VDDViewerUIConfig;"
private const val BUTTON_LIST = "Lcom/google/common/collect/ImmutableList;"
private const val PATCH = "Clean up Reels"

/**
 * Where [method] hands back the viewer config's own button list: the list's read, an if-eqz on it
 * right after, and its return right after that. Null unless that happens exactly once.
 */
internal fun presetReturn(method: Method): Int? {
    val code = method.implementation?.instructions?.toList() ?: return null
    return code.indices.filter { at ->
        val read = code[at]
        val field = (read as? ReferenceInstruction)?.reference as? FieldReference
        if (read.opcode != Opcode.IGET_OBJECT || field?.definingClass != VIEWER_CONFIG || field.type != BUTTON_LIST) {
            return@filter false
        }
        val list = (read as TwoRegisterInstruction).registerA
        val check = code.getOrNull(at + 1)
        val back = code.getOrNull(at + 2)
        check?.opcode == Opcode.IF_EQZ && (check as OneRegisterInstruction).registerA == list &&
            back?.opcode == Opcode.RETURN_OBJECT && (back as OneRegisterInstruction).registerA == list
    }.singleOrNull()
}

/**
 * Has a long video's side column built from Facebook's usual button list instead of its
 * three-dots preset, so it gets Like, Comment, Share and Save. Refuses unless exactly one method
 * hands back a viewer config's list, and that list sits in a register a plain call can name.
 */
internal fun showLongVideoButtons() {
    val found = mutableListOf<Pair<String, Method>>()
    classDefForEachReferencing(types = listOf(VIEWER_CONFIG)) { classDef ->
        classDef.methods.filter { it.returnType == BUTTON_LIST && presetReturn(it) != null }.forEach { found += classDef.type to it }
    }
    val (owner, builder) = found.singleOrNull()
        ?: throw PatchException("$PATCH: expected one method handing back the $VIEWER_CONFIG button list, found ${found.size}")
    val method = mutableClassDefBy(owner).methods.single {
        it.name == builder.name && it.parameterTypes == builder.parameterTypes && it.returnType == builder.returnType
    }
    val at = presetReturn(method)!!
    val list = (method.getInstruction(at) as TwoRegisterInstruction).registerA
    if (list > 15) throw PatchException("$PATCH: the preset list sits in v$list, past what a plain call can name")
    method.addInstructions(
        at + 1,
        """
            invoke-static { v$list }, $PRESET_BUTTONS
            move-result-object v$list
            check-cast v$list, $BUTTON_LIST
        """,
    )
}

/** The state update Facebook posts as a side column's feedback (UFI) state comes. Not obfuscated. */
internal const val FEEDBACK_STATE_UPDATE = "updateState:UDDSideBarComponent.onUpdateUfiState"

internal const val SIDE_COLUMN_DRAWN =
    "$EXTENSION_PACKAGE/reels/ReelDeclutter;->sideColumnDrawn(Ljava/lang/Object;Ljava/lang/Object;)V"

private const val STRING = "Ljava/lang/String;"
private const val STRING_EQUALS = "Ljava/lang/String;->equals(Ljava/lang/Object;)Z"

private fun Instruction.called() = (this as? ReferenceInstruction)?.reference as? MethodReference

private fun Instruction.field() = (this as? ReferenceInstruction)?.reference as? FieldReference

private fun MethodReference.text() = "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"

/**
 * Where the side column's [render] has its story's id and its feedback (UFI) state, both as it
 * found them: the instruction right after the story's id is made, the read of the state, and
 * the two registers. The state is the one the render matches against the story by id: a String of
 * its class compared with String.equals to the story's id (591 LX/0A6U;->A17 reads LX/0A87;->A07
 * at 37, makes the id at 108 and compares at 120; 589 LX/09NU;->A18 at 37, 105 and 117). Proved:
 * the id's one write is the move-result right before, and the state's register can hold nothing
 * but that one read there. Null unless all of it holds exactly once.
 */
internal fun feedbackStatePlace(render: Method): FeedbackStatePlace? {
    val code = render.implementation?.instructions?.toList() ?: return null
    val compared = code.indices.mapNotNull { at ->
        val call = code[at].called()
        if (code[at].opcode != Opcode.INVOKE_VIRTUAL || call?.text() != STRING_EQUALS) return@mapNotNull null
        val read = code.getOrNull(at - 1) ?: return@mapNotNull null
        val field = read.field()
        if (read.opcode != Opcode.IGET_OBJECT || field?.type != STRING || field.definingClass == STRING) return@mapNotNull null
        val arguments = (code[at] as FiveRegisterInstruction).let { listOf(it.registerC, it.registerD) }
        val text = (read as TwoRegisterInstruction).registerA
        if (text !in arguments || arguments[0] == arguments[1]) return@mapNotNull null
        Triple(at, field.definingClass, arguments.single { it != text })
    }
    val (equals, type, story) = compared.singleOrNull() ?: return null
    val reads = code.indices.filter { at ->
        code[at].opcode == Opcode.IGET_OBJECT && code[at].field()?.let { it.type == type && it.definingClass != type } == true
    }
    val read = reads.singleOrNull() ?: return null
    val made = render.writersReaching(equals, story).singleOrNull() ?: return null
    if (made < 1 || code[made].opcode != Opcode.MOVE_RESULT_OBJECT || code[made - 1].called()?.returnType != STRING) return null
    val feedback = (code[read] as TwoRegisterInstruction).registerA
    if (feedback == story || render.writersReaching(made + 1, feedback) != listOf(read)) return null
    return FeedbackStatePlace(index = made + 1, story = story, feedback = feedback)
}

/** Where [logSideColumnFeedback] goes: in front of [index], handing the extension [story] and [feedback]. */
internal data class FeedbackStatePlace(val index: Int, val story: Int, val feedback: Int)

/**
 * Has the side column's render hand the extension its story's id and its feedback (UFI) state on
 * every draw, so a report says whether a reel's column was drawn and whether its feedback had come
 * yet (#525). Facebook's render doesn't stop without that state: it goes on without the feedback
 * id. So this only logs. The column is the component Facebook's feedback update names, its render
 * the one method drawing it from the scoped context alone. Refuses, having written nothing, unless
 * all of it is found ([feedbackStatePlace]) and both registers fit a plain call.
 */
internal fun logSideColumnFeedback() {
    val columns = mutableSetOf<String>()
    classDefForEachReferencing(strings = listOf(FEEDBACK_STATE_UPDATE)) { classDef ->
        classDef.methods.forEach { method ->
            val code = method.implementation?.instructions?.toList() ?: return@forEach
            code.indices.filter { ((code[it] as? ReferenceInstruction)?.reference as? StringReference)?.string == FEEDBACK_STATE_UPDATE }
                .forEach { at ->
                    (maxOf(0, at - 3)..minOf(code.lastIndex, at + 3)).filter { code[it].opcode == Opcode.CONST_CLASS }
                        .forEach { columns += ((code[it] as ReferenceInstruction).reference as TypeReference).type }
                }
        }
    }
    val column = columns.singleOrNull()
        ?: throw PatchException("$PATCH: expected one side column named by $FEEDBACK_STATE_UPDATE, found ${columns.size}")
    val owner = mutableClassDefBy(column)
    val drawn = owner.methods.filter { it.name == "makeShallowCopy" && it.parameterTypes.isEmpty() }.map { it.returnType }.toSet()
    val renders = owner.methods.filter { method ->
        !AccessFlags.STATIC.isSet(method.accessFlags) && method.parameterTypes.size == 1 && method.returnType in drawn &&
            method.implementation != null
    }
    val render = renders.singleOrNull()
        ?: throw PatchException("$PATCH: expected one render on $column, found ${renders.size}")
    val place = feedbackStatePlace(render)
        ?: throw PatchException("$PATCH: $column->${render.name} has no one feedback state matched to its story's id")
    val call = when {
        place.story <= 15 && place.feedback <= 15 -> "invoke-static { v${place.story}, v${place.feedback} }, $SIDE_COLUMN_DRAWN"
        place.feedback == place.story + 1 -> "invoke-static/range { v${place.story} .. v${place.feedback} }, $SIDE_COLUMN_DRAWN"
        else -> throw PatchException(
            "$PATCH: the side column's story id sits in v${place.story} and its feedback state in v${place.feedback}, " +
                "which no plain call can name",
        )
    }
    render.addInstructions(place.index, call)
}

/*
 * The first reel opened from Saved, without its name, caption and side buttons until it ends (#525).
 * Read from 591, where both ABIs have it the same way; obfuscated names are for reviewers only.
 *
 * - The viewer's pack of player plugins (LX/09V7) holds the one that draws a reel's whole overlay
 *   (LX/09Nn, UnifiedPlayerPluginDescriptor). For the reel a viewer opens on, position 0, the player
 *   (LX/08wP;->A17) can swap it for LX/0ASZ, which names itself
 *   UnifiedPlayerPlaybackCompletionPluginDescriptor. It makes the same overlay inside LX/0cmH, whose
 *   render answers an empty column until the player says FINISH_ONE_LOOP, PLAYBACK_COMPLETE or ERROR
 *   or has looped, or the overlay was already shown for that video.
 * - Server flags pick who gets it, and one of them names the save_bookmark entry point, so it's a
 *   test some accounts are in. Stock Facebook does the same there.
 * - The swap goes through one static factory on LX/0ASZ that answers null when the reel shouldn't
 *   wait, and the player then keeps the usual pack. So the plugin it makes is handed to the
 *   extension on its way out, and with the switch on the answer is null: the first reel gets the
 *   overlay every other reel has, with Facebook's own reasons for leaving that one out, ads and
 *   clear mode untouched.
 */

/** What the plugin that holds a reel's overlay back until it ends calls itself. Not obfuscated. */
internal const val COMPLETION_PLUGIN = "UnifiedPlayerPlaybackCompletionPluginDescriptor"

internal const val FIRST_REEL_OVERLAY =
    "$EXTENSION_PACKAGE/reels/ReelDeclutter;->firstReelOverlay(Ljava/lang/Object;)Ljava/lang/Object;"

/**
 * Where [factory], a static method answering its own class, returns the one plugin it makes: right
 * after the constructor, from a register nothing else can have written. Null unless that happens
 * exactly once and every other return answers null, which is what shows its caller takes a null.
 */
internal fun completionPluginReturn(factory: Method): Int? {
    val type = factory.definingClass
    if (!AccessFlags.STATIC.isSet(factory.accessFlags) || factory.returnType != type) return null
    val code = factory.implementation?.instructions?.toList() ?: return null
    val made = code.indices.singleOrNull { at ->
        code[at].opcode == Opcode.NEW_INSTANCE && ((code[at] as ReferenceInstruction).reference as TypeReference).type == type
    } ?: return null
    val plugin = (code[made] as OneRegisterInstruction).registerA
    val writers = code.indices.filter { code[it].opcode == Opcode.RETURN_OBJECT }
        .associateWith { factory.writersReaching(it, (code[it] as OneRegisterInstruction).registerA) }
    val back = writers.keys.singleOrNull { made in writers.getValue(it) } ?: return null
    if (writers.getValue(back) != listOf(made) || (code[back] as OneRegisterInstruction).registerA != plugin) return null
    val constructor = code[back - 1]
    val built = when (constructor.opcode) {
        Opcode.INVOKE_DIRECT -> (constructor as FiveRegisterInstruction).registerC
        Opcode.INVOKE_DIRECT_RANGE -> (constructor as RegisterRangeInstruction).startRegister
        else -> return null
    }
    if (built != plugin || constructor.called()?.let { it.name == "<init>" && it.definingClass == type } != true) return null
    val others = writers.filterKeys { it != back }.values
    val allNull = others.all { from ->
        from.isNotEmpty() && from.all { (code.getOrNull(it) as? NarrowLiteralInstruction)?.narrowLiteral == 0 }
    }
    return back.takeIf { others.isNotEmpty() && allNull }
}

/**
 * Hands the extension the plugin that holds the first reel's overlay back until the reel ends, as
 * its factory returns it, and returns the answer in its place. Refuses, having written nothing,
 * unless one class names itself [COMPLETION_PLUGIN] and one factory on it has that shape
 * ([completionPluginReturn]).
 */
internal fun showFirstReelOverlay() {
    val plugins = mutableSetOf<String>()
    classDefForEachReferencing(strings = listOf(COMPLETION_PLUGIN)) { classDef ->
        val named = classDef.methods.any { method ->
            method.returnType == STRING && method.parameterTypes.isEmpty() &&
                method.implementation?.instructions?.any {
                    ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == COMPLETION_PLUGIN
                } == true
        }
        if (named) plugins += classDef.type
    }
    val plugin = plugins.singleOrNull()
        ?: throw PatchException("$PATCH: expected one player plugin named $COMPLETION_PLUGIN, found ${plugins.size}")
    val factories = mutableClassDefBy(plugin).methods.filter { completionPluginReturn(it) != null }
    val factory = factories.singleOrNull()
        ?: throw PatchException("$PATCH: expected one factory making the $COMPLETION_PLUGIN, found ${factories.size}")
    val at = completionPluginReturn(factory)!!
    val made = factory.getInstruction<OneRegisterInstruction>(at).registerA
    factory.addInstructions(
        at,
        """
            invoke-static/range { v$made .. v$made }, $FIRST_REEL_OVERLAY
            move-result-object v$made
            check-cast v$made, $plugin
        """,
    )
}
