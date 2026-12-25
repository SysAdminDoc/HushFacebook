/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.upsells

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.comments.summaries.descriptor
import app.morphe.patches.facebook.comments.summaries.holdSummaries
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.filterBooleanReturns
import app.morphe.patches.facebook.misc.extension.filterObjectReturns
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.feed.tableStringAt
import app.morphe.patches.facebook.shared.readsMobileConfig
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * Where Facebook pushes Meta's other products outside the Menu, read from 577, 580 and 581 on
 * 2026-10-07. The obfuscated names in these comments are for reviewers; the code finds every one by
 * a kept class name or a literal.
 *
 * Edits. The Reels composer's landing screen (InspirationReelsComposerLandingConfiguration, kept)
 * carries two flags, should_show_edits_app_in_header and should_show_edits_app_header_badge, the
 * Edits button in its header and the badge on it. Its kept JSON serializer writes each under its
 * name straight from the field (A09 and A08 on all three builds), and every screen that shows the
 * header reads the fields (581 LX/KPB's constructor, 580 LX/LXK, 577 LX/auZ). Each read answers the
 * extension's way. The pill under videos in the feed that opens Edits comes from the server, asked
 * for with the request parameter fetch_edits_app_deep_dive_pill, which Facebook sets from a
 * MobileConfig gate in the feed's query (581 LX/1bb;->A02), the async ad query (581 LX/2HF) and
 * three video queries that pass it boxed (581 LX/8Vc, LX/8Zf, LX/8aU). The gate's answer goes to
 * the extension before it's sent. 577's LX/3Xp reads the name from a response tree, not a gate, and
 * stays. On 588 a Page's timeline still drew the "Made with Edits" pill with every request flag off
 * (#314): the pill over a feed video is drawn on the client (LX/0WtD) from the video attachment's
 * Edits attribution, which one getter answers (LX/02sr;->A0G). The getter is found by the constant
 * of Facebook's enum of video attachment getters it counts each read with,
 * FEED_UNIT_VIDEO_ATTACHMENT_GET_EDITS_ATTRIBUTION, and answers null while the extension says so,
 * as it does for a video made without Edits. Every caller (the pill, the overlay picker LX/09HG and
 * LX/08kw) checks for a null. That getter never runs for the pill under a Page's timeline video,
 * though: RichVideoAttachmentComponent (LX/05gL;->A1B) asks LX/03tc;->A0D, which hands the pill the
 * server sent to the builder naming DeepDivePillSocket (LX/03tc;->A0B). With no plugin claiming it,
 * the builder draws the server's text and icon as a plain pill. Its first instruction now reads the
 * pill's type (LX/04e3;->HPQ(), the getter it compares with "stars"), and the builder answers null
 * for "edits_app" while the extension says so, as it does for a pill nothing draws.
 *
 * Threads. The composer asks a capability whether to show its Threads cross-posting onboarding: the
 * class whose constructor names itself ComposerThreadsCrossPostOnboardingCapability (581 LX/Bsk),
 * with one no-argument boolean, its only interface method.
 *
 * Meta Verified. After you post, MetaVerifiedFbAfterPostUpsellBottomSheetHandlerImpl (kept) asks
 * the server whether you're eligible for its offer sheet with
 * MetaVerifiedFbAfterPostUpsellEligibility Query, in a suspend method answering a Boolean, and
 * shows the sheet only on a yes. The label under some posts' headers comes from
 * MetaVerifiedLabelPlugin (kept), whose static (props) -> String answers the label's text or null,
 * and the subtitle plugin dispatcher (581 LX/2Ap;->A1v) asks it once to decide whether the label is
 * wanted. Only that call is answered: the plugin's own draw asks again and throws on a null.
 *
 * Avatar stickers. Three Litho components draw the avatar sticker upsells, each naming itself:
 * AvatarStickerHorizonUpsellQPComponent and InstantAvatarNuxComponent (a render method) and
 * CommentAvatarStickerUpsellAttachmentComponent (the layout method). Each draws nothing when the
 * extension says so, and Litho leaves no room for a null.
 *
 * Imagine, Meta AI's image maker: the Imagine me button under posts, the post composer's Imagine
 * and Create story's Imagine tile. See ImagineAnchors.kt.
 *
 * Threads in the share sheet: the button that shares a post to Threads. See ShareSheetAnchors.kt.
 *
 * Forum (#636, read from 588 on 2026-11-30). Facebook can open fb://forum_interstitial as you go
 * into a group: an activity holding ForumInterstitialFragment (kept, built by the fragment factory
 * from its name, so nothing news it). Its onCreateView picks what to show: with Forum installed it
 * opens Forum and finishes; otherwise either an install sheet (ForumInstallFullScreen, LX/0OZE, an
 * InstallFragmentBase LX/0Og7, shown from onViewCreated when onCreateView set A08) or its own
 * scrolling page. The page's close button (LX/0PLI;->onClick) logs and calls
 * getActivity().finish(), and Back logs and lets the activity finish. The hook goes in first thing
 * in onCreateView: on the extension's yes the activity is finished as the close button does and
 * the extension's empty view is returned, so A08 stays false and onViewCreated shows nothing.
 * onCreateView has no switch dispatch for Redex to have merged into it.
 *
 * Forum's cards (#636, read from 589 on 2026-12-07): the Groups tab's Forum card (Get app and a row
 * of your groups) and the "Your groups just got an app" card at the top of a group are Bloks layouts
 * the server sends, so none of their text is in the dex. Bloks in Litho is drawn by the one Kotlin
 * component holding a BloksParseResult (kept) and reading it in its render(ComponentScope) (589
 * arm64 LX/05al): FbBloksRootComponent's host builds it for each Groups tab unit, and nested Bloks
 * and the Bloks screens' own Litho roots build it too. Its render now
 * hands the layout to the extension first, and on a yes answers null, which Litho's resolve turns
 * into an empty node: the card draws nothing and leaves no gap. The render has no switch or
 * instance-of dispatch for Redex to have merged into it. With no such component the patch warns
 * and goes on without the cards.
 *
 * Facebook Plus in stories (#773, read from 591 on 2026-12-25). Holding a story in the stories row
 * (591 LX/03eR;->A01) asks MetaSubsEntrypointExperienceResolver (kept), through a static wrapper,
 * what FB_STORY_TRAY_LONG_PRESS_SHEET_UPSELL offers: on null it opens the usual long-press menu, on
 * an offer a floating viewer with the story blurred under "Unlock story previews". The menu's own
 * "Unlock story previews / Facebook Plus" row (LX/0fQW;->A00) is added only on an offer as well,
 * after the menu checks the account doesn't have STORY_PREVIEW already, and the story viewer's menu
 * asks about FB_STORY_VIEWER_SHEET_DIAMOND_UPSELL the same way. The resolver answers from its cache
 * (A01) and, in a suspend method (A02), asks the server when the cache has nothing, so both are
 * hooked; each takes a Context and then the entry point, on 589 and 591 alike. Each hands the entry
 * point to the extension first and answers null on a yes, as for an account offered nothing.
 * Whether the account has Facebook Plus is asked elsewhere and stays Facebook's, so nothing paid
 * opens. With no such resolver the patch warns and goes on without it.
 */

internal const val PATCH = "Hide Meta upsells"

internal const val META_UPSELLS = "$EXTENSION_PACKAGE/misc/MetaUpsells;"
internal const val EDITS_HEADER = "$META_UPSELLS->editsHeader(Z)Z"
internal const val FETCH_EDITS_PILL = "$META_UPSELLS->fetchEditsPill(Z)Z"
internal const val FETCH_EDITS_PILL_BOXED = "$META_UPSELLS->fetchEditsPill(Ljava/lang/Boolean;)Ljava/lang/Boolean;"
internal const val THREADS_ONBOARDING = "$META_UPSELLS->threadsOnboarding(I)Z"
internal const val META_VERIFIED_SHEET = "$META_UPSELLS->metaVerifiedSheet(Ljava/lang/Object;)Ljava/lang/Object;"
internal const val META_VERIFIED_LABEL = "$META_UPSELLS->metaVerifiedLabel(Ljava/lang/String;)Ljava/lang/String;"
internal const val HIDES_AVATAR_UPSELL = "$META_UPSELLS->hidesAvatarUpsell()Z"
internal const val HIDES_EDITS_ATTRIBUTION = "$META_UPSELLS->hidesEditsAttribution()Z"
internal const val HIDES_DEEP_DIVE_PILL = "$META_UPSELLS->hidesDeepDivePill(Ljava/lang/String;)Z"
internal const val FORUM_OFFER_VIEW =
    "$META_UPSELLS->forumOfferView(Ljava/lang/Object;Landroid/view/LayoutInflater;)Landroid/view/View;"
internal const val HIDES_FORUM_CARD = "$META_UPSELLS->hidesForumCard(Ljava/lang/Object;)Z"
internal const val HIDES_SUBSCRIPTION_OFFER = "$META_UPSELLS->hidesSubscriptionOffer(Ljava/lang/Object;)Z"

/** Facebook's resolver of what a Facebook Plus entry point offers (kept). */
internal const val SUBS_RESOLVER = "Lcom/meta/foa/subs/entrypointexperience/MetaSubsEntrypointExperienceResolver;"

/** The resolver's entry points in stories, constants of its enum: holding a story, and the story viewer's menu. */
internal val STORY_SUBSCRIPTION_ENTRIES = listOf("FB_STORY_TRAY_LONG_PRESS_SHEET_UPSELL", "FB_STORY_VIEWER_SHEET_DIAMOND_UPSELL")

private const val CONTEXT = "Landroid/content/Context;"

/** What a Bloks layout parses into (kept), which the Litho component drawing the layout holds. */
internal const val BLOKS_PARSE_RESULT = "Lcom/instagram/common/bloks/BloksParseResult;"

/** The name Litho keeps for a Kotlin component's render(ComponentScope). */
internal const val LITHO_RENDER = "render"

/** The screen that offers the Forum app as you go into a group. */
internal const val FORUM_INTERSTITIAL = "Lcom/facebook/groups/ember/interstitial/ForumInterstitialFragment;"
private val CREATE_VIEW_PARAMETERS = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;", "Landroid/os/Bundle;")

/** The plugin socket the builder of the pill under a feed video names, and a pill type it compares the pill's type with. */
internal const val DEEP_DIVE_SOCKET = "DeepDivePillSocket"
internal const val STARS_PILL_TYPE = "stars"

internal const val LANDING_CONFIG = "Lcom/facebook/ipc/inspiration/config/InspirationReelsComposerLandingConfiguration;"
internal const val LANDING_SERIALIZER = "Lcom/facebook/ipc/inspiration/config/InspirationReelsComposerLandingConfiguration\$Serializer;"
internal val EDITS_FLAGS = listOf("should_show_edits_app_in_header", "should_show_edits_app_header_badge")
internal const val EDITS_PILL_PARAMETER = "fetch_edits_app_deep_dive_pill"

/** The constant Facebook counts each read of a feed video's Edits attribution with, and one beside it in its enum. */
internal const val EDITS_ATTRIBUTION_GETTER = "FEED_UNIT_VIDEO_ATTACHMENT_GET_EDITS_ATTRIBUTION"
internal val VIDEO_ATTACHMENT_GETTERS = listOf(EDITS_ATTRIBUTION_GETTER, "FEED_UNIT_VIDEO_ATTACHMENT_GET_META_AI_ATTRIBUTION")

internal const val THREADS_CAPABILITY = "ComposerThreadsCrossPostOnboardingCapability"

internal const val VERIFIED_SHEET_HANDLER =
    "Lcom/facebook/nme/fbafterpostupsell/impl/MetaVerifiedFbAfterPostUpsellBottomSheetHandlerImpl;"
internal const val VERIFIED_ELIGIBILITY_QUERY = "MetaVerifiedFbAfterPostUpsellEligibilityQuery"
internal const val VERIFIED_LABEL_PLUGIN =
    "Lcom/facebook/feed/plugins/header/subtitle/impl/metaverifiedlabel/MetaVerifiedLabelPlugin;"

internal val AVATAR_UPSELL_COMPONENTS = listOf(
    "AvatarStickerHorizonUpsellQPComponent",
    "InstantAvatarNuxComponent",
    "CommentAvatarStickerUpsellAttachmentComponent",
)

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

private fun Method.code(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

private fun Instruction.string() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

private fun Instruction.called() = (this as? ReferenceInstruction)?.reference as? MethodReference

/** Whether this instruction puts a value in [register]. */
private fun Instruction.writes(register: Int): Boolean {
    val written = (this as? OneRegisterInstruction)?.registerA ?: return false
    return (opcode.setsRegister() && written == register) || (opcode.setsWideRegister() && written + 1 == register)
}

private fun Instruction.registers(): List<Int> = when (this) {
    is FiveRegisterInstruction -> listOf(registerC, registerD, registerE, registerF, registerG).take(registerCount)
    is RegisterRangeInstruction -> (startRegister until startRegister + registerCount).toList()
    else -> emptyList()
}

private fun MethodReference.sameAs(method: Method) = definingClass == method.definingClass && name == method.name &&
    returnType == method.returnType && parameterTypes.map { it.toString() } == method.parameterTypes.map { it.toString() }

/** The two landing configuration fields the serializer writes under [EDITS_FLAGS], by flag. */
internal fun editsFlagFields(serializer: ClassDef): List<FieldReference> {
    val fields = EDITS_FLAGS.map { flag ->
        serializer.methods.flatMap { method ->
            val code = method.code()
            code.indices.filter { code[it].string() == flag }.mapNotNull { at ->
                (at + 1..minOf(code.lastIndex, at + 2)).firstNotNullOfOrNull { next ->
                    code[next].takeIf { it.opcode == Opcode.IGET_BOOLEAN }
                        ?.let { (it as ReferenceInstruction).reference as FieldReference }
                }
            }
        }.distinctBy { it.toString() }.singleOrNull()
            ?: refuse("expected $LANDING_SERIALIZER to write one boolean field under \"$flag\"")
    }
    if (fields.any { it.definingClass != LANDING_CONFIG || it.type != "Z" } || fields.distinctBy { it.toString() }.size != 2) {
        refuse("the Edits flags aren't two boolean fields of $LANDING_CONFIG: $fields")
    }
    return fields
}

/** The indices of each read of one of [fields] in [method]. */
internal fun editsFlagReads(method: Method, fields: List<FieldReference>): List<Int> = editsFlagReads(method.code(), fields)

private fun editsFlagReads(code: List<Instruction>, fields: List<FieldReference>): List<Int> {
    val names = fields.mapTo(HashSet()) { it.name }
    val wanted = fields.mapTo(HashSet()) { it.toString() }
    return code.indices.filter {
        code[it].opcode == Opcode.IGET_BOOLEAN &&
            ((code[it] as ReferenceInstruction).reference as FieldReference).let { read -> read.name in names && read.toString() in wanted }
    }
}

/** Where a gate's answer is about to go out as [EDITS_PILL_PARAMETER]: the move-result's index, and whether it's boxed. */
internal data class PillGate(val moveResult: Int, val boxed: Boolean)

/**
 * In [method], each load of [EDITS_PILL_PARAMETER] right after a MobileConfig gate's move-result
 * whose register goes into the next call with the name: the feed's queries pass a boolean, the
 * video queries a Boolean. A name read any other way is left alone. 582's feed query
 * (`LX/1a0;->A01`) asks a string table for the name (`LX/6zX;->A00`, see [tableStringsAsked]),
 * which [resolve] finds, and asks the config's interface in place. 588's two feed queries
 * (`LX/02ro;->A05`, `LX/03zb;->A02`) and one video query (`LX/0Bgf;->A03`) ask a static helper
 * taking the config as an Object (`LX/01BN;->A1b`, `LX/01BP;->A0l`), which counts only when
 * [classOf] finds its body (see [readsMobileConfig]). Without it those queries kept asking the
 * server for the pill (#314).
 */
internal fun editsPillGates(
    method: Method,
    resolve: (MethodReference) -> Method? = { null },
    classOf: (String) -> ClassDef? = { null },
): List<PillGate> = editsPillGates(method.code(), resolve, classOf)

private fun editsPillGates(
    code: List<Instruction>,
    resolve: (MethodReference) -> Method?,
    classOf: (String) -> ClassDef?,
): List<PillGate> =
    (2 until code.size - 1).mapNotNull { at ->
        val result = code[at - 1]
        val boxed = when {
            result.opcode == Opcode.MOVE_RESULT && readsMobileConfig(code[at - 2], "Z", classOf) -> false
            result.opcode == Opcode.MOVE_RESULT_OBJECT && readsMobileConfig(code[at - 2], "Ljava/lang/Boolean;", classOf) -> true
            else -> return@mapNotNull null
        }
        val (name, last) = pillNameLoad(code, at, resolve) ?: return@mapNotNull null
        val answer = (result as OneRegisterInstruction).registerA
        val sent = code.getOrNull(last + 1)?.registers().orEmpty()
        if (answer !in sent || name !in sent) return@mapNotNull null
        PillGate(at - 1, boxed)
    }

/**
 * Where [code] loads [EDITS_PILL_PARAMETER] from [at], the register it lands in and the load's last
 * index: a const-string, or an int constant, the string table call that takes it and the
 * move-result-object keeping the answer.
 */
private fun pillNameLoad(code: List<Instruction>, at: Int, resolve: (MethodReference) -> Method?): Pair<Int, Int>? {
    if (code[at].string() == EDITS_PILL_PARAMETER) return (code[at] as OneRegisterInstruction).registerA to at
    if (tableStringAt(code, at + 1, resolve) != EDITS_PILL_PARAMETER) return null
    val result = code.getOrNull(at + 2)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } ?: return null
    return (result as OneRegisterInstruction).registerA to at + 2
}

/** Whether [classDef] is the Threads cross-posting capability: its constructor names it. */
internal fun isThreadsCapability(classDef: ClassDef): Boolean = classDef.methods.any {
    it.name == "<init>" && holdsString(it, THREADS_CAPABILITY)
}

/** The capability's should-show answer: its one instance method taking nothing and answering a boolean. */
internal fun threadsShouldShow(capability: ClassDef): Method {
    if (capability.interfaces.size != 1) refuse("${capability.type} implements ${capability.interfaces}, not one capability")
    val answers = capability.methods.filter {
        it.returnType == "Z" && it.parameterTypes.isEmpty() && !it.name.startsWith("<") &&
            !AccessFlags.STATIC.isSet(it.accessFlags) && it.implementation != null
    }
    return answers.singleOrNull() ?: refuse("expected one should-show answer on ${capability.type}, found ${answers.size}")
}

/** The after-post sheet's eligibility check: the handler's method asking [VERIFIED_ELIGIBILITY_QUERY], a suspend answer. */
internal fun verifiedEligibility(handler: ClassDef): Method {
    val checks = handler.methods.filter { holdsString(it, VERIFIED_ELIGIBILITY_QUERY) && it.returnType == "Ljava/lang/Object;" }
    return checks.singleOrNull() ?: refuse("expected one eligibility check in $VERIFIED_SHEET_HANDLER, found ${checks.size}")
}

/** The label plugin's text: its one static method from the post's props to a String. */
internal fun verifiedLabelText(plugin: ClassDef): Method {
    val texts = plugin.methods.filter {
        AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "Ljava/lang/String;" && it.parameterTypes.size == 1
    }
    return texts.singleOrNull() ?: refuse("expected one static (props) -> String in $VERIFIED_LABEL_PLUGIN, found ${texts.size}")
}

/** The move-result index after each call to [text] in [method], when [method] isn't the plugin's own. */
internal fun verifiedLabelAsks(method: Method, text: Method): List<Int> = verifiedLabelAsks(method, method.code(), text)

private fun verifiedLabelAsks(method: Method, code: List<Instruction>, text: Method): List<Int> {
    if (method.definingClass == VERIFIED_LABEL_PLUGIN) return emptyList()
    return code.indices.filter { at ->
        code[at].called()?.sameAs(text) == true && code.getOrNull(at + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT
    }.map { it + 1 }
}

/** What draws an avatar upsell component: its one instance method from one object to an object. */
internal fun avatarUpsellDraw(component: ClassDef): Method {
    val draws = component.methods.filter {
        !it.name.startsWith("<") && !AccessFlags.STATIC.isSet(it.accessFlags) && it.implementation != null &&
            it.parameterTypes.size == 1 && it.parameterTypes[0].startsWith("L") && it.returnType.startsWith("L")
    }
    return draws.singleOrNull() ?: refuse("expected one draw method on ${component.type}, found ${draws.size}")
}

/** Puts [hook], a static (X)X, after the move-result at [moveResult], on its own register. */
internal fun MutableMethod.answerAfter(moveResult: Int, hook: String) {
    val instruction = getInstruction<OneRegisterInstruction>(moveResult)
    val register = instruction.registerA
    val move = if (instruction.opcode == Opcode.MOVE_RESULT_OBJECT) "move-result-object" else "move-result"
    addInstructions(
        moveResult + 1,
        """
            invoke-static/range { v$register .. v$register }, $hook
            $move v$register
        """,
    )
}

/** Puts [EDITS_HEADER] after each read of the Edits flags, on the read's own register. Last first. */
internal fun MutableMethod.answerEditsFlags(fields: List<FieldReference>) {
    editsFlagReads(this, fields).asReversed().forEach { read -> answerAfter(read, EDITS_HEADER) }
}

/**
 * Puts the pill hook after each gate in this method, its name loaded plainly or from a table [resolve]
 * finds, its gate asked in place or through a helper [classOf] finds. Last first.
 */
internal fun MutableMethod.answerEditsPill(
    resolve: (MethodReference) -> Method? = { null },
    classOf: (String) -> ClassDef? = { null },
) {
    editsPillGates(this, resolve, classOf).asReversed().forEach { gate ->
        answerAfter(gate.moveResult, if (gate.boxed) FETCH_EDITS_PILL_BOXED else FETCH_EDITS_PILL)
    }
}

/**
 * Whether [method] is the getter of a feed video's Edits attribution: outside the enum, it reads
 * [constant] (Facebook counts the read with it) and answers an object.
 */
internal fun isEditsAttributionGetter(method: Method, constant: FieldReference): Boolean =
    method.definingClass != constant.definingClass && method.returnType.startsWith("L") &&
        method.implementation?.instructions?.any {
            it.opcode == Opcode.SGET_OBJECT && (it as ReferenceInstruction).reference.toString() == constant.toString()
        } == true

/**
 * The pill's type getter in [method], the builder of the pill under a feed video: the interface
 * call, on one of the method's own parameters, whose String the builder compares with
 * [STARS_PILL_TYPE] (`"stars".equals(type)`). As (the parameter's index, the getter), or null.
 * The type is traced back from the compare to the call that wrote it, since Hide Meta AI questions
 * under posts puts its own hook between that call and the "stars" load when it runs first.
 */
internal fun deepDivePillType(method: Method): Pair<Int, MethodReference>? {
    val code = method.code()
    val parameters = method.parameterTypes.map(CharSequence::toString)
    for (at in code.indices) {
        if (code[at].string() != STARS_PILL_TYPE) continue
        val name = (code[at] as OneRegisterInstruction).registerA
        val compare = code.getOrNull(at + 1)?.takeIf {
            it.called()?.let { call -> call.definingClass == "Ljava/lang/String;" && call.name == "equals" } == true
        } ?: continue
        val type = compare.registers().takeIf { it.size == 2 && it[0] == name }?.get(1) ?: continue
        val read = (at - 1 downTo 1).firstOrNull { code[it].writes(type) } ?: continue
        if (code[read].opcode != Opcode.MOVE_RESULT_OBJECT) continue
        val call = code[read - 1].takeIf { it.opcode == Opcode.INVOKE_INTERFACE || it.opcode == Opcode.INVOKE_INTERFACE_RANGE } ?: continue
        val getter = call.called() ?: continue
        if (getter.returnType != "Ljava/lang/String;" || getter.parameterTypes.isNotEmpty()) continue
        val pill = parameters.indexOf(getter.definingClass)
        if (pill >= 0 && parameters.lastIndexOf(getter.definingClass) == pill) return pill to getter
    }
    return null
}

/**
 * Asks [HIDES_DEEP_DIVE_PILL] first thing with the type of the pill at parameter [pill], read with
 * [getter], and answers null, as the builder does for a pill nothing draws, on a yes.
 */
internal fun MutableMethod.drawNoPillWhenHidden(pill: Int, getter: MethodReference) {
    if (localRegisterCount() < 1) refuse("$definingClass->$name has no local register")
    val register = "p${if (AccessFlags.STATIC.isSet(accessFlags)) pill else pill + 1}"
    addInstructions(
        0,
        """
            if-eqz $register, :draw
            invoke-interface/range { $register .. $register }, $getter
            move-result-object v0
            invoke-static { v0 }, $HIDES_DEEP_DIVE_PILL
            move-result v0
            if-eqz v0, :draw
            const/4 v0, 0x0
            return-object v0
        """,
        ExternalLabel("draw", getInstruction(0)),
    )
}

/** Asks [hook] first thing and returns null, so nothing is drawn, on a yes. */
internal fun MutableMethod.drawNothingWhenHidden(hook: String = HIDES_AVATAR_UPSELL) {
    if (localRegisterCount() < 1) refuse("$definingClass->$name has no local register")
    addInstructions(
        0,
        """
            invoke-static { }, $hook
            move-result v0
            if-eqz v0, :draw
            const/4 v0, 0x0
            return-object v0
        """,
        ExternalLabel("draw", getInstruction(0)),
    )
}

/** The Forum interstitial's onCreateView(LayoutInflater, ViewGroup, Bundle), where it picks what to show. */
internal fun forumOfferCreateView(fragment: ClassDef): Method = fragment.methods.singleOrNull {
    it.name == "onCreateView" && it.returnType == "Landroid/view/View;" &&
        it.parameterTypes.map(CharSequence::toString) == CREATE_VIEW_PARAMETERS
} ?: refuse("${fragment.type} declares no onCreateView(LayoutInflater, ViewGroup, Bundle)")

/**
 * Hands [FORUM_OFFER_VIEW] the fragment and its inflater (p0 and p1, side by side) first thing,
 * and returns the view it answers, so Facebook shows nothing; on a null Facebook picks as before.
 */
internal fun MutableMethod.skipForumOfferWhenHidden() {
    if (localRegisterCount() < 1) refuse("$definingClass->$name has no local register")
    addInstructions(
        0,
        """
            invoke-static/range { p0 .. p1 }, $FORUM_OFFER_VIEW
            move-result-object v0
            if-eqz v0, :offer
            return-object v0
        """,
        ExternalLabel("offer", getInstruction(0)),
    )
}

/** A Litho component that draws a Bloks layout: the one BloksParseResult it holds and its render, which reads it. */
internal class BloksLayoutRender(val type: String, val layout: FieldReference, val render: Method)

/**
 * [classDef]'s render when it's a Litho component drawing a Bloks layout: a class with one instance
 * BloksParseResult field and an instance render(scope) answering an object that reads that field.
 * Null for anything else.
 */
internal fun bloksLayoutRender(classDef: ClassDef): BloksLayoutRender? {
    if (AccessFlags.ABSTRACT.isSet(classDef.accessFlags) || AccessFlags.INTERFACE.isSet(classDef.accessFlags)) return null
    val layout = classDef.fields.filter { it.type == BLOKS_PARSE_RESULT && !AccessFlags.STATIC.isSet(it.accessFlags) }
        .singleOrNull() ?: return null
    val render = classDef.methods.singleOrNull { method ->
        method.name == LITHO_RENDER && method.parameterTypes.size == 1 && method.returnType.startsWith("L") &&
            !AccessFlags.STATIC.isSet(method.accessFlags) && method.code().any { instruction ->
                val field = (instruction as? ReferenceInstruction)?.reference as? FieldReference
                instruction.opcode == Opcode.IGET_OBJECT && field != null && field.definingClass == classDef.type &&
                    field.name == layout.name && field.type == BLOKS_PARSE_RESULT
            }
    } ?: return null
    return BloksLayoutRender(classDef.type, layout, render)
}

/** Every Litho component drawing a Bloks layout, found by the BloksParseResult field each declares. */
internal fun bloksLayoutRenders(): List<BloksLayoutRender> {
    val found = mutableListOf<BloksLayoutRender>()
    classDefForEachReferencing(types = listOf(BLOKS_PARSE_RESULT)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_PACKAGE)) return@classDefForEachReferencing
        bloksLayoutRender(classDef)?.let(found::add)
    }
    return found
}

/**
 * Hands [HIDES_FORUM_CARD] the layout the component holds first thing in its render, and on a yes
 * answers null, which Litho resolves to an empty node: the component draws nothing and takes no
 * room. On a no the render goes on to Facebook's own first instruction.
 */
internal fun MutableMethod.drawNoForumCard(layout: FieldReference) {
    if (localRegisterCount() < 1) refuse("$definingClass->$name has no local register")
    addInstructions(
        0,
        """
            move-object/from16 v0, p0
            iget-object v0, v0, ${layout.definingClass}->${layout.name}:${layout.type}
            invoke-static { v0 }, $HIDES_FORUM_CARD
            move-result v0
            if-eqz v0, :render
            const/4 v0, 0x0
            return-object v0
        """,
        ExternalLabel("render", getInstruction(0)),
    )
}

/** Whether [method] answers for an entry point: an instance method taking a Context, then an object, and answering one. */
private fun answersForAnEntryPoint(method: Method) =
    !AccessFlags.STATIC.isSet(method.accessFlags) && !method.name.startsWith("<") && method.implementation != null &&
        method.returnType.startsWith("L") && method.parameterTypes.size >= 2 &&
        method.parameterTypes[0].toString() == CONTEXT && method.parameterTypes[1].startsWith("L")

/** The type [resolver]'s answers for an entry point take second, its enum of entry points, unless they differ. */
internal fun subscriptionEntryType(resolver: ClassDef): String? =
    resolver.methods.filter(::answersForAnEntryPoint).map { it.parameterTypes[1].toString() }.distinct().singleOrNull()

/**
 * [resolver]'s answers for an entry point of [entries]: each instance method taking a Context and then one of
 * [entries], answering an object (591 A01 from the cache, and A02, the suspend one that asks the server when the
 * cache has nothing). None unless [entries] is the enum naming both of [STORY_SUBSCRIPTION_ENTRIES].
 */
internal fun subscriptionOfferAnswers(resolver: ClassDef, entries: ClassDef): List<Method> {
    if (!isEnumNaming(entries, STORY_SUBSCRIPTION_ENTRIES)) return emptyList()
    return resolver.methods.filter { answersForAnEntryPoint(it) && it.parameterTypes[1].toString() == entries.type }
}

/**
 * Hands [HIDES_SUBSCRIPTION_OFFER] the entry point first thing, the second parameter (p2, after this and the
 * Context), and on a yes answers null, as the resolver does for an entry point that offers nothing.
 */
internal fun MutableMethod.offerNothingWhenHidden() {
    if (localRegisterCount() < 1) refuse("$definingClass->$name has no local register")
    addInstructions(
        0,
        """
            invoke-static/range { p2 .. p2 }, $HIDES_SUBSCRIPTION_OFFER
            move-result v0
            if-eqz v0, :offer
            const/4 v0, 0x0
            return-object v0
        """,
        ExternalLabel("offer", getInstruction(0)),
    )
}

private fun holders(string: String) =
    classDefByStrings(string, StringComparisonType.EQUALS).filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }

/** The one enum naming every one of [names], found by the first of them. */
private fun enumNaming(names: List<String>): ClassDef {
    val enums = holders(names.first()).filter { isEnumNaming(it, names) }
    return enums.singleOrNull() ?: refuse("expected one enum naming ${names.joinToString()}, found ${enums.size}")
}

/** The resolver's answers for an entry point in this build: none without the resolver or an enum naming both places. */
private fun storyOfferAnswers(): List<Method> {
    val resolver = classDefByOrNull(SUBS_RESOLVER) ?: return emptyList()
    val entries = subscriptionEntryType(resolver)?.let { classDefByOrNull(it) } ?: return emptyList()
    return subscriptionOfferAnswers(resolver, entries)
}

/** Every hook of the patch. Refuses unless each part's anchor is found, but Forum's cards and Facebook Plus in stories. */
internal fun hideMetaUpsells() {
    // Imagine, all found before anything changes: the CTA selector's check, the composer's
    // capability and Create story's tools.
    val ctaTable = ctaTable(holders(IMAGINE_ME_PLUGIN))
    val ctaSockets = holders(IMAGINE_CTA_SOCKET).flatMap { methodsHolding(it, IMAGINE_CTA_SOCKET) }
    val ctaCheck = ctaCheck(ctaTable, ctaSockets) { classDefByOrNull(it) }
    val captionPlugin = classDefByOrNull(CAPTION_DEEP_DIVE_PLUGIN) ?: refuse("this Facebook build has no $CAPTION_DEEP_DIVE_PLUGIN")
    val captionGetter = captionDeepDiveGetter(captionPlugin)
    // Both take a local register; checked here, before the Edits, Threads and Meta Verified hooks go in.
    if (ctaCheck.localRegisterCount() < 1) refuse("${ctaCheck.definingClass}->${ctaCheck.name} has no local register")
    if (captionGetter.localRegisterCount() < 1) refuse("${captionGetter.definingClass}->${captionGetter.name} has no local register")
    val composerImagine = enumConstant(enumNaming(COMPOSER_CAPABILITIES), COMPOSER_IMAGINE)
    val storyImagine = enumConstant(enumNaming(STORY_TOOLS_NAMES), STORY_IMAGINE)

    // Forum: the interstitial's onCreateView, which takes a local register too.
    val forumOffer = forumOfferCreateView(classDefByOrNull(FORUM_INTERSTITIAL) ?: refuse("this Facebook build has no $FORUM_INTERSTITIAL"))
    if (forumOffer.localRegisterCount() < 1) refuse("${forumOffer.definingClass}->${forumOffer.name} has no local register")
    // Forum's cards: every Litho component drawing a Bloks layout asks first. Optional, the cards stay without one.
    val bloksRenders = bloksLayoutRenders()
    if (bloksRenders.isEmpty()) {
        patchLog.warning("$PATCH: found no Litho component drawing a Bloks layout ($BLOKS_PARSE_RESULT), so Forum's cards stay.")
    }
    // Facebook Plus in stories: the entry point resolver's answers, each taking a local register. Optional, the
    // offers stay without them.
    val offerAnswers = storyOfferAnswers()
    if (offerAnswers.isEmpty()) {
        patchLog.warning(
            "$PATCH: found no $SUBS_RESOLVER answering for ${STORY_SUBSCRIPTION_ENTRIES.joinToString()}, so Facebook " +
                "Plus offers in stories stay.",
        )
    }
    offerAnswers.forEach { if (it.localRegisterCount() < 1) refuse("${it.definingClass}->${it.name} has no local register") }

    // Guava's copy Create story's tools hand back through. The share sheet's Threads button is
    // shareSheetHookPatch's, a dependency, which finds its own.
    val immutableList = classDefByOrNull(IMMUTABLE_LIST) ?: refuse("this Facebook build has no $IMMUTABLE_LIST")
    if (!definesImmutableCopy(immutableList)) refuse("$IMMUTABLE_LIST has no copyOf(Collection) here")

    // Edits: the header flags, read wherever they're read, and the pill's request parameter.
    val serializer = classDefByOrNull(LANDING_SERIALIZER) ?: refuse("this Facebook build has no $LANDING_SERIALIZER")
    val fields = editsFlagFields(serializer)
    val label = verifiedLabelText(classDefByOrNull(VERIFIED_LABEL_PLUGIN) ?: refuse("this Facebook build has no $VERIFIED_LABEL_PLUGIN"))
    // A string table holds the pill's name like any other holder, so a table call is looked up among them.
    val pillHolders = holders(EDITS_PILL_PARAMETER).associateBy { it.type }
    val pillTable: (MethodReference) -> Method? = { call -> pillHolders[call.definingClass]?.let { resolveStatic(it, call) } }
    // 588's feed queries ask the gate through a static helper taking the config as an Object.
    val configHelpers: (String) -> ClassDef? = { classDefByOrNull(it) }
    // The pill over a feed video is drawn from the video's Edits attribution, whose getter counts its reads.
    val editsAttribution = enumConstant(enumNaming(VIDEO_ATTACHMENT_GETTERS), EDITS_ATTRIBUTION_GETTER)
    // The pill under a feed video, which a Page's timeline builds from the server's pill on its own (#314).
    val pillBuilders = holders(DEEP_DIVE_SOCKET).flatMap { holder ->
        holder.methods.filter { holdsString(it, DEEP_DIVE_SOCKET) && it.returnType.startsWith("L") }
            .mapNotNull { method -> deepDivePillType(method)?.let { Triple(holder.type, method, it) } }
    }
    val pillBuilder = pillBuilders.singleOrNull()
        ?: refuse("expected one pill builder naming $DEEP_DIVE_SOCKET and reading its pill's type, found ${pillBuilders.map { "${it.first}->${it.second.name}" }}")
    if (pillBuilder.second.localRegisterCount() < 1) refuse("${pillBuilder.first}->${pillBuilder.second.name} has no local register")
    val attributionGetters = mutableListOf<Pair<String, Method>>()
    val pillMethods = mutableListOf<Pair<String, Method>>()
    val flagReaders = mutableListOf<Pair<String, Method>>()
    val labelAskers = mutableListOf<Pair<String, Method>>()
    val imagineAskers = mutableListOf<Pair<String, Method>>()
    val storyBuilders = mutableListOf<Pair<String, Method>>()
    // Each finds a method naming one of these: the flags' class, a pill holder (the name itself or
    // a table it's asked from), the label plugin and the three enums the constants are read from.
    val named = listOf(LANDING_CONFIG, label.definingClass, composerImagine.definingClass, storyImagine.definingClass,
        editsAttribution.definingClass) + pillHolders.keys
    classDefForEachReferencing(types = named, strings = listOf(EDITS_PILL_PARAMETER)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_PACKAGE)) return@classDefForEachReferencing
        for (method in classDef.methods) {
            // Decoded once for the three checks that read the whole body (#216).
            val code = method.code()
            if (editsFlagReads(code, fields).isNotEmpty()) flagReaders += classDef.type to method
            if (editsPillGates(code, pillTable, configHelpers).isNotEmpty()) pillMethods += classDef.type to method
            if (verifiedLabelAsks(method, code, label).isNotEmpty()) labelAskers += classDef.type to method
            if (capabilityAsks(method, composerImagine).isNotEmpty()) imagineAskers += classDef.type to method
            if (storyToolList(method, storyImagine) != null) storyBuilders += classDef.type to method
            if (isEditsAttributionGetter(method, editsAttribution)) attributionGetters += classDef.type to method
        }
    }
    val attributionGetter = attributionGetters.singleOrNull()
        ?: refuse("expected one getter reading $editsAttribution, found ${attributionGetters.map { it.first }}")
    if (attributionGetter.second.localRegisterCount() < 1) refuse("${attributionGetter.first}->${attributionGetter.second.name} has no local register")
    if (imagineAskers.isEmpty()) refuse("nothing asks the composer's capabilities about $COMPOSER_IMAGINE")
    val storyBuilder = storyBuilders.singleOrNull()
        ?: refuse("expected one Create story tile builder reading $storyImagine, found ${storyBuilders.map { it.first }}")
    if (flagReaders.none { !it.first.startsWith(LANDING_CONFIG.removeSuffix(";")) }) {
        refuse("nothing outside $LANDING_CONFIG reads the Edits flags")
    }
    flagReaders.forEach { (type, method) -> mutableClassDefBy(type).findMutableMethodOf(method).answerEditsFlags(fields) }

    if (pillMethods.none { (_, method) -> editsPillGates(method, pillTable, configHelpers).any { !it.boxed } }) {
        refuse("expected the feed's query to set \"$EDITS_PILL_PARAMETER\" from a MobileConfig gate, found ${pillMethods.size} gates")
    }
    pillMethods.forEach { (type, method) ->
        mutableClassDefBy(type).findMutableMethodOf(method).answerEditsPill(pillTable, configHelpers)
    }
    mutableClassDefBy(attributionGetter.first).findMutableMethodOf(attributionGetter.second)
        .drawNothingWhenHidden(HIDES_EDITS_ATTRIBUTION)
    mutableClassDefBy(pillBuilder.first).findMutableMethodOf(pillBuilder.second)
        .drawNoPillWhenHidden(pillBuilder.third.first, pillBuilder.third.second)

    // Threads: the cross-posting onboarding's should-show answer.
    val capabilities = classDefByStrings(THREADS_CAPABILITY, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .filter(::isThreadsCapability)
    val capability = capabilities.singleOrNull()
        ?: refuse("expected one class whose constructor names \"$THREADS_CAPABILITY\", found ${capabilities.size}")
    mutableClassDefBy(capability.type).findMutableMethodOf(threadsShouldShow(capability))
        .filterBooleanReturns(PATCH, THREADS_ONBOARDING)

    // Meta Verified: the after-post sheet's eligibility, and the dispatcher's ask for the label.
    val handler = classDefByOrNull(VERIFIED_SHEET_HANDLER) ?: refuse("this Facebook build has no $VERIFIED_SHEET_HANDLER")
    mutableClassDefBy(handler.type).findMutableMethodOf(verifiedEligibility(handler))
        .filterObjectReturns(PATCH, META_VERIFIED_SHEET)
    if (labelAskers.size != 1) {
        refuse("expected one place outside the plugin to ask $label for the label, found ${labelAskers.map { it.first }}")
    }
    labelAskers.forEach { (type, method) ->
        val mutable = mutableClassDefBy(type).findMutableMethodOf(method)
        verifiedLabelAsks(mutable, label).asReversed().forEach { mutable.answerAfter(it, META_VERIFIED_LABEL) }
    }

    // Avatar stickers: each upsell component draws nothing on a yes.
    for (spec in AVATAR_UPSELL_COMPONENTS) {
        val components = classDefByStrings(spec, StringComparisonType.EQUALS)
            .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        val component = components.singleOrNull() ?: refuse("expected one class naming \"$spec\", found ${components.size}")
        mutableClassDefBy(component.type).findMutableMethodOf(avatarUpsellDraw(component)).drawNothingWhenHidden()
    }

    // Imagine: the Imagine me button's check, every capability question, and Create story's tools.
    mutableClassDefBy(ctaCheck.definingClass).methods.single { it.descriptor() == ctaCheck.descriptor() }
        .holdSummaries(ctaTable, HIDES_IMAGINE_CTA, PATCH)
    mutableClassDefBy(captionPlugin.type).methods.single { it.descriptor() == captionGetter.descriptor() }.dropCaptionDeepDive()
    imagineAskers.forEach { (type, method) ->
        val mutable = mutableClassDefBy(type).findMutableMethodOf(method)
        capabilityAsks(mutable, composerImagine).asReversed().forEach { mutable.answerAfter(it, IMAGINE_CAPABILITY) }
    }
    val builder = mutableClassDefBy(storyBuilder.first).findMutableMethodOf(storyBuilder.second)
    builder.filterStoryTools(storyToolList(builder, storyImagine)!!)

    // Forum: the offer screen finishes before it shows on a yes.
    mutableClassDefBy(FORUM_INTERSTITIAL).findMutableMethodOf(forumOffer).skipForumOfferWhenHidden()
    // Forum's cards: a layout the extension calls one of them draws nothing.
    bloksRenders.forEach { mutableClassDefBy(it.type).findMutableMethodOf(it.render).drawNoForumCard(it.layout) }
    // Facebook Plus in stories: no offer on a yes.
    offerAnswers.forEach { mutableClassDefBy(SUBS_RESOLVER).findMutableMethodOf(it).offerNothingWhenHidden() }
}
