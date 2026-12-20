/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.mutableClassDefByOrNull
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.aidetected.SELF_DISCLOSED_FLAG
import app.morphe.patches.facebook.feed.aidetected.SELF_DISCLOSURE_INFO_FIELD
import app.morphe.patches.facebook.feed.posttext.loadsString
import app.morphe.patches.facebook.feed.treeFieldKey
import app.morphe.patches.facebook.media.buffer.jumpTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.util.addInstructionsAtControlFlowLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.ReferenceType
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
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
internal fun hideAiLabel() {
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

/*
 * The "AI content" button itself (#574, read from 588 on 2026-12-02, arm64). The words hook above
 * never logged on the S22, and the dex says why: the footer's label loop words only what its type
 * filter (arm64 LX/09Go;->A00) lets through, and that filter has no case for the GenAI type, so the
 * GenAI branch is never asked from there. The button on the line under the author, left of the date
 * and sound, is a component of its own (arm64 LX/0Cgo;), an android.widget.Button worded with the
 * same call the GenAI branch returns. The footer asks one builder for it (arm64 LX/09Gq;->A03,
 * handed the session and the reel), which reads the reel's own AI fields, not its attributions, and
 * answers null for a reel that isn't labeled. That's why the over-Home scroller's Royal Ghore reel
 * kept "AI content" with every attribution list filtered and nothing logged. So the builder's answer
 * goes through the extension at every return, and a reel with the switch on gets Facebook's answer
 * for an unlabeled reel. The builder's one other caller (arm64 LX/09Gj;->A0C) only asks whether
 * there is a button.
 */

internal const val AI_LABEL_BUTTON = "$EXTENSION_PACKAGE/reels/ReelDeclutter;->hideAiLabelButton(Ljava/lang/Object;)Z"

/** The call [wording]'s GenAI branch returns the answer of, Facebook's words for any GenAI label; null without that branch. */
internal fun genAiWordsCall(wording: Method): MethodReference? {
    val back = aiWordsReturn(wording) ?: return null
    return (wording.implementation!!.instructions.toList()[back - 2] as ReferenceInstruction).reference as MethodReference
}

/**
 * The methods [footer] calls for an object whose class words a label with [genAiWords], or that read
 * the reel's own creator label ([readsOwnAiLabel]): the builder of a reel's AI label button. [classOf]
 * finds a class by its type, or null when it isn't in the APK.
 */
internal fun aiLabelButtonBuilders(footer: Method, genAiWords: MethodReference, classOf: (String) -> ClassDef?): List<MethodReference> {
    val words = genAiWords.toString()
    return (footer.implementation?.instructions?.toList() ?: emptyList())
        .filter { it.opcode.referenceType == ReferenceType.METHOD }
        .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
        .filter { it.returnType.startsWith("L") && !it.returnType.startsWith("Ljava/") }
        .distinctBy { it.toString() }
        .filter { call ->
            classOf(call.returnType)?.methods?.any { method ->
                method.implementation?.instructions?.any { (it as? ReferenceInstruction)?.reference?.toString() == words } == true
            } == true ||
                classOf(call.definingClass)?.methods?.firstOrNull { it.isAiWordingCall(call) }?.let(::readsOwnAiLabel) == true
        }
}

/**
 * Whether [method] reads the reel's own creator label, as the AI label button's builder does: it
 * loads the keys of `ai_generated_self_disclosure_info` and its `was_self_disclosed_as_ai_generated`.
 * 590's button (arm64 `LX/0BLe`, built by `LX/09Ru;->A02`, read 2026-12-13) gets its words through
 * a lambda its render hands the words helper, so the GenAI words call no longer shows in its class,
 * while the builder still reads those two fields as 588's and 589's do.
 */
internal fun readsOwnAiLabel(method: Method): Boolean {
    val literals = method.implementation?.instructions
        ?.mapNotNull { (it as? NarrowLiteralInstruction)?.narrowLiteral }?.toSet() ?: return false
    return treeFieldKey(SELF_DISCLOSURE_INFO_FIELD) in literals && treeFieldKey(SELF_DISCLOSED_FLAG) in literals
}

/**
 * Sends what [this] returns through [AI_LABEL_BUTTON] at every return, and returns null instead when
 * it answers yes. Each hook goes in at the return's own control-flow label, so a branch that jumped
 * to the return runs it too, and one local other than the returned one holds the answer.
 */
private fun MutableMethod.leaveOutAiLabelButton() {
    val implementation = implementation ?: throw PatchException("$PATCH: $definingClass->$name has no body")
    val code = implementation.instructions.toList()
    val returns = code.indices.filter { code[it].opcode == Opcode.RETURN_OBJECT }
    if (returns.isEmpty()) throw PatchException("$PATCH: $definingClass->$name returns no button")
    val address = IntArray(code.size + 1).also { at -> code.indices.forEach { at[it + 1] = at[it] + code[it].codeUnits } }
    val tried = implementation.tryBlocks.map { it.startCodeAddress until it.startCodeAddress + it.codeUnitCount }
    if (returns.any { back -> tried.any { address[back] in it } }) {
        throw PatchException("$PATCH: $definingClass->$name returns its button inside a try block")
    }
    val locals = localRegisterCount()
    returns.asReversed().forEach { back ->
        val button = (code[back] as OneRegisterInstruction).registerA
        val answer = (0 until minOf(locals, 256)).firstOrNull { it != button }
            ?: throw PatchException("$PATCH: $definingClass->$name has no local besides v$button to hold the extension's answer")
        addInstructionsAtControlFlowLabel(
            back,
            """
                invoke-static/range { v$button .. v$button }, $AI_LABEL_BUTTON
                move-result v$answer
                if-eqz v$answer, :facebooks_button
                const/16 v$button, 0x0
                :facebooks_button
                nop
            """,
        )
    }
}

/**
 * The AI label on the line under a reel's author: the button the footer asks its builder for answers
 * null while the switch is on, and the words one method among those the reel footers call for a
 * String has a GenAI branch for go through the extension right before they're returned.
 */
internal fun hideAiLabelWords() {
    val extension = classDefByOrNull("$EXTENSION_PACKAGE/reels/ReelDeclutter;")
        ?: throw PatchException("$PATCH: the extension has no ReelDeclutter")
    val hooks = extension.methods.map { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" }
    listOf(AI_LABEL_WORDS, AI_LABEL_BUTTON).filterNot { it in hooks }.firstOrNull()?.let {
        throw PatchException("$PATCH: the extension has no $it")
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
    val genAiWords = genAiWordsCall(resolve(call)!!)!!
    val builders = footers.flatMap { footer -> aiLabelButtonBuilders(footer, genAiWords) { classDefByOrNull(it) } }
        .distinctBy { it.toString() }
    val builder = builders.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one method the reel footer asks for a button worded like a GenAI label, found ${builders.size}",
    )
    (mutableClassDefByOrNull(builder.definingClass)?.methods?.singleOrNull { it.isAiWordingCall(builder) }
        ?: throw PatchException("$PATCH: ${builder.definingClass}->${builder.name}, the AI label button's builder, isn't in this APK"))
        .leaveOutAiLabelButton()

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
