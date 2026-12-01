/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.feed.posttext.loadsString
import app.morphe.patches.facebook.media.buffer.jumpTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * The "AI content" or "AI info" label on a reel made with AI (#574). Read from 588, 2026-11-24, arm64; the obfuscated
 * names here are for reviewers, the code never writes one down.
 *
 * - A reel's attribution models (its location, tagged people, sound and the rest) come from one
 *   method (LX/07r3;->A06(LX/09w7;)), which starts from the story's own list and adds a
 *   XFBFBShortsGenAITransparencyAttribution of its own, labeled "AI info" by default, when a server
 *   flag says the reel is made with AI. It adds a with-tags and a location attribution the same way.
 * - The label under the caption (built by LX/09QQ;->A1B) walks that list for the GenAI type, asks
 *   Facebook's check of whether to show it (the static holding "genai_transparency_label_not_shown",
 *   LX/08kw;->A0M), and builds the label component.
 * - The reel's info row (LX/0A1C;->A1B) and the sponsored info row (LX/0DWf;->A03) look the type up by
 *   name with a static find (LX/08kw;->A02), which walks the same list.
 * - So one filter at that method's returns takes the label out of all three. The chips under a reel
 *   are a list of their own, built by a different method, which never names the GenAI type.
 * - The story's own list, the one that method starts from (LX/09On;->A00(LX/09w7;LX/0AHh;), checked
 *   2026-11-25), is read straight by the footer's chip row too (LX/09HE;->render), which hands it to
 *   the chip builder. A reel whose story carries the GenAI attribution itself, labeled "AI content",
 *   kept that button beside its sound line with only the first filter in (seen on the S22 in the
 *   Reels tab and the viewer a feed reel opens). So that list's returns go through the filter too.
 * - That class has siblings of the same shape built from the same attributions (LX/09On;->A01 and
 *   A02, checked 2026-11-29). 588's reel footer (LX/08yM;->A1B) words the labels on the line under
 *   the author from A02, so a reel opened from the feed's Reels row still showed "AI content" there
 *   with only A00 filtered (seen on the S22). Every one of them goes through the filter.
 */

internal const val FILTER_AI_LABEL = "$EXTENSION_PACKAGE/reels/ReelDeclutter;->filterAiLabel(Ljava/lang/Object;)[Ljava/lang/Object;"

/** The attribution type Facebook draws as the "AI content" or "AI info" label. */
internal const val AI_LABEL_ATTRIBUTION = "XFBFBShortsGenAITransparencyAttribution"

/** The two other attributions the same method adds on its own, which tell it from the label's readers. */
internal val ADDED_ATTRIBUTIONS = listOf("XFBFBShortsWithTagsAttribution", "XFBFBShortsLocationAttribution")

private const val PATCH = "Clean up Reels"

/**
 * Whether [method] hands out a reel's attribution models: one argument that isn't a list in, an
 * ImmutableList out, and the GenAI type and both [ADDED_ATTRIBUTIONS] loaded. The label's readers
 * name the GenAI type alone, and the chip list builder takes the list as its argument.
 */
internal fun isAttributionList(method: Method): Boolean {
    if (method.returnType != IMMUTABLE_LIST || method.parameterTypes.size != 1) return false
    if (method.parameterTypes.single().toString() == IMMUTABLE_LIST) return false
    val loaded = method.implementation?.instructions
        ?.mapNotNull { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string }?.toSet()
        ?: return false
    return AI_LABEL_ATTRIBUTION in loaded && loaded.containsAll(ADDED_ATTRIBUTIONS)
}

/**
 * The story's own attributions [list] starts from: its first static call that takes the reel, the
 * list's one argument, first and answers an ImmutableList. Null when it makes none.
 */
internal fun storyAttributions(list: Method): MethodReference? {
    val reel = list.parameterTypes.singleOrNull()?.toString() ?: return null
    return list.implementation?.instructions
        ?.filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
        ?.mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
        ?.firstOrNull { it.returnType == IMMUTABLE_LIST && it.parameterTypes.firstOrNull()?.toString() == reel }
}

/**
 * The story's own attribution lists among [methods], the methods of [story]'s class: every static
 * one taking what [story] takes and answering what it answers, [story] included.
 */
internal fun <M : Method> storyLists(methods: Iterable<M>, story: MethodReference): List<M> {
    val parameters = story.parameterTypes.map(CharSequence::toString)
    return methods.filter {
        AccessFlags.STATIC.isSet(it.accessFlags) && it.implementation != null && it.returnType == story.returnType &&
            it.parameterTypes.map(CharSequence::toString) == parameters
    }
}

/** Every return of the attribution list, and of each of the story's own lists, goes through the extension's AI label filter. */
internal fun BytecodePatchContext.hideAiLabel() {
    val lists = classDefByStrings(AI_LABEL_ATTRIBUTION, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .flatMap { classDef -> classDef.methods.filter(::isAttributionList).map { classDef.type to it } }
    val (owner, list) = lists.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one method adding $AI_LABEL_ATTRIBUTION and ${ADDED_ATTRIBUTIONS.joinToString()} " +
            "to a reel's attributions, found ${lists.size}",
    )
    val story = storyAttributions(list) ?: throw PatchException(
        "$PATCH: the reel's attribution list $owner->${list.name} starts from no list of the story's own",
    )
    classDefByOrNull(story.definingClass) ?: throw PatchException("$PATCH: ${story.definingClass}, the story's attributions, isn't in this APK")
    mutableClassDefBy(owner).methods.single {
        it.name == list.name && it.returnType == list.returnType &&
            it.parameterTypes.map(CharSequence::toString) == list.parameterTypes.map(CharSequence::toString)
    }.filterChipsBeforeEveryReturn(FILTER_AI_LABEL)
    val own = storyLists(mutableClassDefBy(story.definingClass).methods, story)
    if (own.none { it.name == story.name }) {
        throw PatchException("$PATCH: ${story.definingClass}->${story.name}, the story's attributions, isn't in this APK")
    }
    own.forEach { it.filterChipsBeforeEveryReturn(FILTER_AI_LABEL) }
}

/*
 * The line under a reel's author (#574, read from 588 on 2026-11-30, arm64 and armeabi-v7a). The reel
 * footer's builder (arm64 LX/08yM;->A1B, v7 LX/08yP;->A1B, the method naming [SUBTITLE_LABEL]) walks
 * a list of attributions and asks one static method (arm64 LX/09Gj;->A07, v7 LX/09Gm;->A07) for each
 * one's words, leaving out a label it gets no words for. That method words the GenAI type from the
 * attribution itself: its branch for [AI_LABEL_ATTRIBUTION] returns what one call answers, "AI
 * content" or "AI info". On the S22 a Reels tab reel still showed "AI content" there, left of the
 * sound line, with every list [hideAiLabel] filters going through the filter, so the words of that
 * branch go through the extension too, which answers null while the switch is on. The method's one
 * other caller (arm64 LX/09Gj;->A09) asks it for the soundtrack's words alone and skips a null too.
 */

internal const val AI_LABEL_WORDS = "$EXTENSION_PACKAGE/reels/ReelDeclutter;->aiLabelWords(Ljava/lang/String;)Ljava/lang/String;"

/**
 * Where [method] returns its words for [AI_LABEL_ATTRIBUTION]: the first return-object past its one
 * load of that type, when what it returns is the String the call right before it answered. Null when
 * [method] answers no String or has no such branch.
 */
internal fun aiWordsReturn(method: Method): Int? {
    if (method.returnType != "Ljava/lang/String;") return null
    val code = method.implementation?.instructions?.toList() ?: return null
    val named = code.indices.singleOrNull {
        ((code[it] as? ReferenceInstruction)?.reference as? StringReference)?.string == AI_LABEL_ATTRIBUTION
    } ?: return null
    val back = (named + 1 until code.size).firstOrNull { code[it].opcode == Opcode.RETURN_OBJECT } ?: return null
    if (back < named + 3 || code[back - 1].opcode != Opcode.MOVE_RESULT_OBJECT) return null
    if ((code[back - 1] as OneRegisterInstruction).registerA != (code[back] as OneRegisterInstruction).registerA) return null
    val call = (code[back - 2] as? ReferenceInstruction)?.reference as? MethodReference ?: return null
    return back.takeIf { call.returnType == "Ljava/lang/String;" }
}

/** Whether [method] is the one [call] names. */
private fun Method.isAiWordingCall(call: MethodReference) = name == call.name && returnType == call.returnType &&
    parameterTypes.map(CharSequence::toString) == call.parameterTypes.map(CharSequence::toString)

/**
 * The static methods [footer] asks for a String that have an [aiWordsReturn], each once. [resolve]
 * finds the method a call names, or null when it isn't in the APK.
 */
internal fun aiLabelWording(footer: Method, resolve: (MethodReference) -> Method?): List<MethodReference> =
    (footer.implementation?.instructions?.toList() ?: emptyList())
        .filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
        .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
        .filter { it.returnType == "Ljava/lang/String;" }
        .distinctBy { it.toString() }
        .filter { call -> resolve(call)?.let(::aiWordsReturn) != null }

/**
 * The words of a reel's AI label on the line under its author go through the extension right before
 * they're returned: one method among those the reel footers call for a String has the GenAI branch.
 */
internal fun BytecodePatchContext.hideAiLabelWords() {
    val extension = classDefByOrNull("$EXTENSION_PACKAGE/reels/ReelDeclutter;")
        ?: throw PatchException("$PATCH: the extension has no ReelDeclutter")
    if (extension.methods.none { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == AI_LABEL_WORDS }) {
        throw PatchException("$PATCH: the extension has no $AI_LABEL_WORDS")
    }
    val resolve = { call: MethodReference -> classDefByOrNull(call.definingClass)?.methods?.firstOrNull { it.isAiWordingCall(call) } }
    val footers = classDefByStrings(SUBTITLE_LABEL, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .flatMap { classDef -> classDef.methods.filter { loadsString(it, SUBTITLE_LABEL) } }
    val wording = footers.flatMap { aiLabelWording(it, resolve) }.distinctBy { it.toString() }
    val call = wording.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one method wording the labels under a reel's author with a branch for $AI_LABEL_ATTRIBUTION, " +
            "found ${wording.size}",
    )
    val method = mutableClassDefBy(call.definingClass).methods.single { it.isAiWordingCall(call) }
    val back = aiWordsReturn(method)!!
    if (back in jumpTargets(method)) {
        throw PatchException("$PATCH: something jumps onto ${call.definingClass}->${call.name}'s return of its AI label words")
    }
    val words = method.getInstruction<OneRegisterInstruction>(back).registerA
    method.addInstructions(
        back,
        """
            invoke-static/range { v$words .. v$words }, $AI_LABEL_WORDS
            move-result-object v$words
        """,
    )
}
