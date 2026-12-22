/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.suggested

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.methodsNaming
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/*
 * The "Suggested for you" groups card with "Discover more groups" under it on the Groups tab (#347).
 * Read from 585, 2026-11-02; the obfuscated names are for reviewers, the code never writes one down.
 *
 * Home's copy is a GroupsYouShouldJoinFeedUnit edge the feed filter drops. The Groups tab builds its
 * feed without that funnel, and no "Feed edge" line shows up there with Debug logging on, so the card
 * stayed. Both draw it with GroupsYouShouldJoinComponent (LX/0N8B;), whose layout (A17) casts its unit
 * to GroupsYouShouldJoinFeedUnit, and that cast's Kotlin message is in no other method (586 drops the
 * message, so its layout, LX/0TIb;->A1E, is found by the component's GROUPS_CARD_SPEC name). The layout
 * answers null itself when its props say there's nothing to show (const/4 v4 0, then return-object v4
 * after a check), so the hook goes first and gives the same null while the switch is on.
 *
 * The Groups tab also closes its feed with an ENGAGE_END_OF_FEED block (LX/0k8w;, read 2026-11-06),
 * and that block draws its "Suggested for you" row with a family of its own that never reaches
 * GroupsYouShouldJoinComponent: GroupsTabDiscoverSuggestionHScroll (LX/0k3c;, the header with its X,
 * the row of groups and the link under it) and GroupsTabDiscoverSuggestionRowUnitComponent (LX/0k2l;,
 * one suggested group on its own). Both are Litho renders that answer null when there's nothing to
 * show, so each gets the same guard, asking hideDiscoverRow so a diagnostic tells the two paths apart.
 * The block's scroll section only ever picks the row on that surface, so the list variant
 * (GroupsTabDiscoverSuggestionListSection) is left alone.
 *
 * A joined group's feed (GroupsFeedCsrSection, LX/0FBj; on 591, read 2026-12-21) turns each edge into
 * a feed unit and asks one picker what draws it (LX/0F5W;->A00(FeedUnit, Z), 589 LX/0EWA;->A00). The
 * picker knows a GroupsYouShouldJoinFeedUnit, which ends in the component above, a post, and the
 * server-drawn CustomizedStory and GraphQLQuickPromotionNativeTemplateFeedUnit, the form Home's groups
 * row has come in since 580, which nothing here judged. It answers null for a unit it has no drawing
 * for and all of its callers skip a null, so the hook hands the unit to the extension first and gives
 * that same null on a yes.
 *
 * The Groups tab's Discover page (#625, read from 588 on 2026-11-28) is one server-built native
 * template under GroupsTabDiscoverLandingSection (LX/0RPQ; in smali13). Its children method (A0l)
 * reads its page off a prop (iget-object v1, p0, A02), and when that's null adds no child and answers
 * the empty children it started with. The hook hands that read to the extension right after it, so
 * with Hide suggested groups in Discover on the page lays out the way it does before it has loaded.
 *
 * The Discover subtab (Groups tab > Discover, GroupsTabDiscoverSubtabFragment, read from 588 on
 * 2026-12-01) is drawn by a KComponent of its own (LX/0WEV;) whose constructor loads
 * GroupsTabDiscoverSubtabQuery. Its render lays out the "Suggested for you" header and the two-column
 * grid of groups with Join buttons, and never reaches the landing section, so #625's reporters still
 * saw the grid. A KComponent's render answers Component?, and null lays out nothing, so the hook goes
 * first there and answers null while the same switch is on.
 */

private const val PATCH = "Hide suggested and promoted posts"

/** The message of the layout's cast of its unit, which only the suggested groups card's layout holds. */
internal const val GROUPS_CARD_CAST =
    "null cannot be cast to non-null type com.facebook.graphql.model.GroupsYouShouldJoinFeedUnit"

internal const val HIDES_GROUPS_CARD = "$EXTENSION_PACKAGE/feed/SuggestedGroupsCard;->hide()Z"

private val BRANCHES = setOf(
    Opcode.IF_EQZ, Opcode.IF_NEZ, Opcode.IF_LTZ, Opcode.IF_GEZ, Opcode.IF_GTZ, Opcode.IF_LEZ,
    Opcode.IF_EQ, Opcode.IF_NE, Opcode.IF_LT, Opcode.IF_GE, Opcode.IF_GT, Opcode.IF_LE,
)

/**
 * The index of the `return-object` in [method] that answers null on Facebook's own: a `const/4` of 0
 * into a register, then only branches, then that register returned. Null when there's none, which
 * would mean null was never a layout this method gives.
 */
internal fun groupsCardNullAnswer(method: Method): Int? {
    val code = method.implementation?.instructions?.toList() ?: return null
    for (index in code.indices) {
        val zero = code[index]
        if (zero.opcode != Opcode.CONST_4 || (zero as NarrowLiteralInstruction).narrowLiteral != 0) continue
        val register = (zero as OneRegisterInstruction).registerA
        val returned = (index + 1 until minOf(code.size, index + 4)).firstOrNull { code[it].opcode == Opcode.RETURN_OBJECT }
            ?: continue
        if ((code[returned] as OneRegisterInstruction).registerA != register) continue
        if ((index + 1 until returned).all { code[it].opcode in BRANCHES }) return returned
    }
    return null
}

/**
 * The name the card's component gives its CallerContext in its static initializer. 586 strips the
 * cast's Kotlin message and tests the unit through a merged instance-of helper
 * (`LX/04Ah;->A00(ILjava/lang/Object;)Z` on arm64), so the component's own name is what's left.
 */
internal const val GROUPS_CARD_SPEC = "GroupsYouShouldJoinComponentSpec"

/**
 * The layouts outside the extension holding [GROUPS_CARD_CAST], or on a class naming itself
 * [GROUPS_CARD_SPEC]: instance methods taking one argument and answering an object, with a null
 * answer of their own.
 */
internal fun groupsCardLayouts(): List<Method> {
    fun layout(method: Method) = !AccessFlags.STATIC.isSet(method.accessFlags) && method.parameterTypes.size == 1 &&
        method.returnType.startsWith("L") && groupsCardNullAnswer(method) != null
    val casting = classDefByStrings(GROUPS_CARD_CAST, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .distinctBy { it.type }
        .flatMap { methodsHolding(it, GROUPS_CARD_CAST) }
    val named = classDefByStrings(GROUPS_CARD_SPEC, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .distinctBy { it.type }
        .flatMap { it.methods }
    return (casting + named).filter(::layout).distinctBy { "${it.definingClass}->${it.name}${it.parameterTypes}${it.returnType}" }
}

/**
 * First thing in the suggested groups card's layout: a yes from [HIDES_GROUPS_CARD] answers null,
 * the layout Facebook gives a card with nothing to show. Refuses unless one layout fits.
 */
internal fun hookSuggestedGroupsCard() {
    val layouts = groupsCardLayouts()
    val layout = layouts.singleOrNull()
        ?: throw PatchException("expected one layout casting to GroupsYouShouldJoinFeedUnit with a null answer, found ${layouts.size}")
    answerNullOnYes(layout, HIDES_GROUPS_CARD)
}

/** The names the Groups tab's own suggestion layouts give themselves, one layout each. */
internal val GROUPS_TAB_SUGGESTIONS = listOf(
    "GroupsTabDiscoverSuggestionHScroll",
    "GroupsTabDiscoverSuggestionRowUnitComponentSpec",
)

internal const val HIDES_GROUPS_TAB_SUGGESTIONS = "$EXTENSION_PACKAGE/feed/SuggestedGroupsCard;->hideDiscoverRow()Z"

private val ZERO_CONSTANTS = setOf(Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST)

private fun Instruction.writes(register: Int): Boolean {
    if (this !is OneRegisterInstruction) return false
    return (opcode.setsRegister() && registerA == register) || (opcode.setsWideRegister() && registerA + 1 == register)
}

/**
 * The register [method] returns null in on its own: one a `return-object` hands back whose last
 * write in the method is a constant 0. Null when there's none, which would mean null was never a
 * layout this method gives.
 */
internal fun nullAnswerRegister(method: Method): Int? {
    val code = method.implementation?.instructions?.toList() ?: return null
    return code.filter { it.opcode == Opcode.RETURN_OBJECT }
        .map { (it as OneRegisterInstruction).registerA }
        .distinct()
        .firstOrNull { register ->
            val last = code.lastOrNull { it.writes(register) }
            last != null && last.opcode in ZERO_CONSTANTS && (last as NarrowLiteralInstruction).narrowLiteral == 0
        }
}

/**
 * The layouts outside the extension naming themselves [name], holding it or asking a string table for
 * it (587 moved "GroupsTabDiscoverSuggestionHScroll" into one, arm64 LX/0Zqi;->A00): instance methods
 * taking one argument and answering an object, with a null answer of their own.
 */
internal fun groupsTabSuggestionLayouts(name: String): List<Method> =
    methodsNaming(name) { method ->
        !AccessFlags.STATIC.isSet(method.accessFlags) && method.parameterTypes.size == 1 &&
            method.returnType.startsWith("L") && nullAnswerRegister(method) != null
    }.distinctBy { "${it.definingClass}->${it.name}${it.parameterTypes.map(CharSequence::toString)}${it.returnType}" }

/**
 * First thing in each of the Groups tab's own suggestion layouts: a yes from
 * [HIDES_GROUPS_TAB_SUGGESTIONS] answers null. Hooks every one it finds once, then refuses naming
 * any it couldn't.
 */
internal fun hookGroupsTabSuggestions() {
    val missing = GROUPS_TAB_SUGGESTIONS.filter { name ->
        val layout = groupsTabSuggestionLayouts(name).singleOrNull() ?: return@filter true
        answerNullOnYes(layout, HIDES_GROUPS_TAB_SUGGESTIONS)
        false
    }
    if (missing.isNotEmpty()) {
        throw PatchException("expected one layout with a null answer naming each of ${missing.joinToString()}")
    }
}

private fun answerNullOnYes(layout: Method, hook: String) {
    mutableClassDefBy(layout.definingClass).findMutableMethodOf(layout).apply {
        requireLocals(PATCH, 1)
        addInstructions(
            0,
            """
                invoke-static { }, $hook
                move-result v0
                if-eqz v0, :lay_out
                const/4 v0, 0x0
                return-object v0
            """,
            ExternalLabel("lay_out", getInstruction(0)),
        )
    }
}

private const val STORY = "Lcom/facebook/graphql/model/GraphQLStory;"
private const val SERVER_CARD = "Lcom/facebook/graphql/model/GraphQLCustomizedStory;"
private const val PROMOTION_CARD = "Lcom/facebook/graphql/model/GraphQLQuickPromotionNativeTemplateFeedUnit;"

internal const val HIDES_IN_GROUP_FEED =
    "$EXTENSION_PACKAGE/feed/SuggestedGroupsCard;->hideInGroupFeed(Ljava/lang/Object;)Z"

/**
 * Where a joined group's feed picks what draws a unit: an instance method taking the unit and a
 * boolean and answering an object, that tests its unit for a post, a server-drawn card and a
 * server-drawn promotion, and answers null of its own for a unit it doesn't know.
 */
internal fun picksGroupFeedRow(method: Method): Boolean {
    if (AccessFlags.STATIC.isSet(method.accessFlags) || !method.returnType.startsWith("L")) return false
    val parameters = method.parameterTypes.map(CharSequence::toString)
    if (parameters.size != 2 || !parameters[0].startsWith("L") || parameters[1] != "Z") return false
    val code = method.implementation?.instructions?.toList() ?: return false
    val tested = code.filter { it.opcode == Opcode.INSTANCE_OF }
        .mapNotNull { ((it as ReferenceInstruction).reference as? TypeReference)?.type }.toSet()
    return tested.containsAll(listOf(STORY, SERVER_CARD, PROMOTION_CARD)) && nullAnswerRegister(method) != null
}

/** Every method outside the extension [picksGroupFeedRow] knows. */
internal fun groupFeedRowPickers(): List<Method> {
    val pickers = mutableListOf<Method>()
    classDefForEachReferencing(types = listOf(PROMOTION_CARD)) { classDef ->
        if (!classDef.type.startsWith(EXTENSION_CLASSES)) pickers += classDef.methods.filter(::picksGroupFeedRow)
    }
    return pickers
}

/**
 * First thing where a joined group's feed picks what draws a unit: a yes from [HIDES_IN_GROUP_FEED]
 * answers null, the picker's own answer for a unit nothing draws. Refuses unless one picker fits.
 */
internal fun hookGroupFeedSuggestions() {
    val pickers = groupFeedRowPickers()
    val picker = pickers.singleOrNull()
        ?: throw PatchException("expected one method picking what draws a group feed's unit, found ${pickers.size}")
    mutableClassDefBy(picker.definingClass).findMutableMethodOf(picker).apply {
        // The picker has no local of its own and writes over `this` before it reads anything else.
        val free = freeLocalsAt(PATCH, 0, 1, parameters = true).single()
        addInstructions(
            0,
            """
                invoke-static/range { p1 .. p1 }, $HIDES_IN_GROUP_FEED
                move-result v$free
                if-eqz v$free, :pick
                const/4 v$free, 0x0
                return-object v$free
            """,
            ExternalLabel("pick", getInstruction(0)),
        )
    }
}

/** The query the Discover subtab loads its groups with, named in its component's constructor. */
internal const val DISCOVER_SUBTAB_QUERY = "GroupsTabDiscoverSubtabQuery"

/** The view name the Discover subtab's render gives its list of groups. */
internal const val DISCOVER_SUBTAB_LIST = "groups_tab_discover_subtab_related_groups_view"

internal const val HIDES_DISCOVER_SUBTAB = "$EXTENSION_PACKAGE/feed/SuggestedGroupsCard;->hideDiscoverSubtab()Z"

/**
 * The Discover subtab's renders: `render` on a class outside the extension whose constructor names
 * [DISCOVER_SUBTAB_QUERY], an instance method taking its scope and answering a component. The subtab's
 * fragment and data fetch load the query too but have no render. 590's Android 9 build's constructor
 * (`LX/0fc0;`) asks a string table for the name, which [methodsNaming] follows.
 */
internal fun discoverSubtabRenders(): List<Method> {
    val owners = methodsNaming(DISCOVER_SUBTAB_QUERY) { it.name == "<init>" }.map { it.definingClass }.toSet()
    return owners.flatMap { owner ->
        classDefBy(owner).methods.filter { method ->
            method.name == "render" && !AccessFlags.STATIC.isSet(method.accessFlags) && method.implementation != null &&
                method.parameterTypes.size == 1 && method.returnType.startsWith("L")
        }
    }
}

/**
 * First thing in the Discover subtab's render: a yes from [HIDES_DISCOVER_SUBTAB] answers null, which
 * lays out nothing. Refuses unless one render fits.
 */
internal fun hookGroupsDiscoverSubtab() {
    val renders = discoverSubtabRenders()
    val render = renders.singleOrNull()
        ?: throw PatchException("expected one render on a component loading $DISCOVER_SUBTAB_QUERY, found ${renders.size}")
    answerNullOnYes(render, HIDES_DISCOVER_SUBTAB)
}

/** The name the Groups tab's Discover page gives its section. */
internal const val DISCOVER_LANDING = "GroupsTabDiscoverLandingSection"

/** The key the Discover page's section gives the one child it lays out. */
internal const val DISCOVER_LANDING_KEY = "groups_discover_tab_section_key"

internal const val FILTERS_DISCOVER_PAGE =
    "$EXTENSION_PACKAGE/feed/SuggestedGroupsCard;->discoverPage(Ljava/lang/Object;)Ljava/lang/Object;"

private fun Instruction.literal(): String? = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

/** How the Discover page's section tests the page it read for null. */
internal val DISCOVER_PAGE_TESTS = setOf(Opcode.IF_EQZ, Opcode.IF_NEZ)

/**
 * Where [method] reads the page it lays out: the index of an `iget-object` off `this` whose register
 * an `if-eqz` tests, unchanged, before [DISCOVER_LANDING_KEY] is loaded. 590's Android 9 build tests
 * it the other way round, `if-nez` past the empty answer to the layout (`LX/0Qek;->A0d`, read
 * 2026-12-13). Null when there's none.
 */
internal fun discoverPageRead(method: Method): Int? {
    val implementation = method.implementation ?: return null
    if (AccessFlags.STATIC.isSet(method.accessFlags)) return null
    val code = implementation.instructions.toList()
    val key = code.indexOfFirst { it.opcode == Opcode.CONST_STRING && it.literal() == DISCOVER_LANDING_KEY }
    if (key < 0) return null
    val parameterRegisters = method.parameterTypes.sumOf { if (it.toString() == "J" || it.toString() == "D") 2 else 1 }
    val self = implementation.registerCount - parameterRegisters - 1
    for (index in 0 until key) {
        val read = code[index]
        if (read.opcode != Opcode.IGET_OBJECT) continue
        read as TwoRegisterInstruction
        if (read.registerB != self) continue
        val page = read.registerA
        val tested = (index + 1 until key).firstOrNull {
            code[it].opcode in DISCOVER_PAGE_TESTS && (code[it] as OneRegisterInstruction).registerA == page
        } ?: continue
        if ((index + 1 until tested).any { code[it].writes(page) }) continue
        return index
    }
    return null
}

/**
 * The Discover page's children methods: on a class naming itself [DISCOVER_LANDING], holding
 * [DISCOVER_LANDING_KEY], with a page read [discoverPageRead] finds.
 */
internal fun discoverPageSections(): List<Method> {
    val named = methodsNaming(DISCOVER_LANDING) { true }.map { it.definingClass }.toSet()
    return methodsNaming(DISCOVER_LANDING_KEY) { method -> method.definingClass in named && discoverPageRead(method) != null }
        .distinctBy { "${it.definingClass}->${it.name}${it.parameterTypes.map(CharSequence::toString)}${it.returnType}" }
}

/**
 * Right after the Discover page's section reads its page, hands it to [FILTERS_DISCOVER_PAGE] and
 * keeps what that answers, cast back to the prop's type. Refuses unless one section fits.
 */
internal fun hookGroupsDiscoverPage() {
    val sections = discoverPageSections()
    val section = sections.singleOrNull()
        ?: throw PatchException("expected one $DISCOVER_LANDING laying out $DISCOVER_LANDING_KEY off a prop, found ${sections.size}")
    val index = discoverPageRead(section)!!
    val read = section.implementation!!.instructions.toList()[index] as TwoRegisterInstruction
    val page = read.registerA
    if (page > 15) throw PatchException("$DISCOVER_LANDING reads its page into v$page, past what a call can pass")
    val type = ((read as ReferenceInstruction).reference as FieldReference).type
    mutableClassDefBy(section.definingClass).findMutableMethodOf(section).addInstructions(
        index + 1,
        """
            invoke-static { v$page }, $FILTERS_DISCOVER_PAGE
            move-result-object v$page
            check-cast v$page, $type
        """,
    )
}

/*
 * The row of buttons at the top of the Groups tab (For you, Your groups, Posts, Discover; #701, read
 * from 589 on 2026-12-08) is built from a list of sub-tabs the server sends with
 * GroupsTabSubtabConfigQuery. The client saves that answer, the identifier of the sub-tab to open on
 * and the list of GroupsTabSubtabInfo, and every load, the first one after a fresh answer included,
 * reads it back into one config (LX/050Q; on arm64, built only by the loader that reports
 * "..._load_subtab_config_partial_null"), whose constructor takes the identifier and the list. The
 * Groups tab's row and its pages are made from that config. The hook goes first in that constructor
 * and hands both to the extension, which leaves Discover's entry out of the list and, when the tab
 * opened on Discover, answers the first other entry's identifier. GroupsTabSubtabInfo's fields are
 * Redex names, so the patch reads which one is the identifier from its toString, the field appended
 * after ", subtabIdentifier=", and passes that name along.
 *
 * Without a saved answer the tab falls back to the client's own list of GraphQLGroupsSubTab names, a
 * pair a static call hands out (LX/04vi;->A00(): a MobileConfig's list, or FOR_YOU, YOUR_GROUPS,
 * POSTS and DISCOVER_MAIN). Two places read it. The plink helper (LX/076w;, which reports
 * "tab_plink_helper_fallback_to_eligible_subtabs_from_client") builds the row when the tab isn't
 * server-driven; its constructor builds a map of buttons from that list and throws when the two
 * disagree. The tab's state (LX/04vf;, which names DISCOVER_MAIN in its map of sub-tab names) builds
 * the server-driven row from the saved config and, when nothing was saved yet, from that same list.
 * In both the hook goes right after the list is cast out of its pair, before anything is built from
 * it, so neither row has Discover. Both open on the MobileConfig's sub-tab when the row has it and on
 * the first entry when not.
 */

/** The legacy name of Discover's sub-tab, which the tab's state maps to its button. */
internal const val DISCOVER_SUBTAB_NAME = "DISCOVER_MAIN"

/** What the loader of the Groups tab's saved sub-tabs reports when only one of their two parts is saved. */
internal const val SUBTAB_CONFIG_LOAD = "groups_tab_subtab_config_persistence_manager_load_subtab_config_partial_null"

/** What the Groups tab's own row reports when it falls back to the client's list of sub-tabs. */
internal const val CLIENT_SUBTABS_FALLBACK = "tab_plink_helper_fallback_to_eligible_subtabs_from_client"

/** The label GroupsTabSubtabInfo's toString puts in front of the sub-tab's identifier. */
internal const val SUBTAB_IDENTIFIER_LABEL = ", subtabIdentifier="

internal const val FILTERS_GROUPS_SUBTABS =
    "$EXTENSION_PACKAGE/feed/SuggestedGroupsCard;->groupsSubtabs(Ljava/util/List;)Ljava/util/List;"

internal const val PICKS_GROUPS_LANDING =
    "$EXTENSION_PACKAGE/feed/SuggestedGroupsCard;->groupsLanding(Ljava/lang/String;Ljava/util/List;Ljava/lang/String;)Ljava/lang/String;"

private val SUBTAB_CONFIG_PARAMETERS = listOf("Ljava/lang/String;", "Ljava/util/List;")

private fun Method.code(): List<Instruction> = implementation?.instructions?.toList() ?: emptyList()

/**
 * The Groups tab's sub-tab configs: the constructor taking an identifier and a list, of each class
 * a method naming [SUBTAB_CONFIG_LOAD] builds.
 */
internal fun subtabConfigConstructors(): List<Method> {
    val built = methodsNaming(SUBTAB_CONFIG_LOAD) { true }.flatMap { loader ->
        loader.code().mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }.filter { call ->
            call.name == "<init>" && call.returnType == "V" &&
                call.parameterTypes.map(CharSequence::toString) == SUBTAB_CONFIG_PARAMETERS
        }.map { it.definingClass }
    }.toSet()
    return built.mapNotNull { type ->
        classDefByOrNull(type)?.methods?.singleOrNull { method ->
            method.name == "<init>" && method.implementation != null &&
                method.parameterTypes.map(CharSequence::toString) == SUBTAB_CONFIG_PARAMETERS
        }
    }
}

private fun Instruction.isStringAppend(): Boolean {
    if (opcode != Opcode.INVOKE_VIRTUAL) return false
    val call = (this as ReferenceInstruction).reference as MethodReference
    return call.definingClass == "Ljava/lang/StringBuilder;" && call.name == "append" &&
        call.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;")
}

/**
 * The name of the field [toString] appends right after [SUBTAB_IDENTIFIER_LABEL]: a text field of its
 * own class, read off `this`. Null when it doesn't read that way.
 */
internal fun subtabIdentifierField(toString: Method): String? {
    val code = toString.code()
    val label = code.indexOfFirst { it.opcode in setOf(Opcode.CONST_STRING, Opcode.CONST_STRING_JUMBO) && it.literal() == SUBTAB_IDENTIFIER_LABEL }
    if (label < 0) return null
    val appends = (label + 1 until code.size).filter { code[it].isStringAppend() }
    if (appends.size < 2) return null
    if ((code[appends[0]] as FiveRegisterInstruction).registerD != (code[label] as OneRegisterInstruction).registerA) return null
    val register = (code[appends[1]] as FiveRegisterInstruction).registerD
    val read = (0 until appends[1]).lastOrNull { code[it].writes(register) } ?: return null
    if (code[read].opcode != Opcode.IGET_OBJECT) return null
    val field = (code[read] as ReferenceInstruction).reference as FieldReference
    if (field.definingClass != toString.definingClass || field.type != "Ljava/lang/String;") return null
    return field.name
}

/** The identifier fields of the sub-tab infos naming [SUBTAB_IDENTIFIER_LABEL] in their toString. */
internal fun subtabIdentifierFields(): List<String> =
    methodsNaming(SUBTAB_IDENTIFIER_LABEL) { method ->
        method.name == "toString" && method.parameterTypes.isEmpty() && method.returnType == "Ljava/lang/String;"
    }.mapNotNull(::subtabIdentifierField).distinct()

/**
 * First thing in the Groups tab's sub-tab config: hands the identifier to open on and the list of
 * sub-tabs to the extension, which can leave Discover out (#701). Refuses unless one config and one
 * identifier field fit.
 */
internal fun hookGroupsSubtabConfig() {
    val configs = subtabConfigConstructors()
    val config = configs.singleOrNull()
        ?: throw PatchException("expected one Groups tab sub-tab config built where $SUBTAB_CONFIG_LOAD is reported, found ${configs.size}")
    val fields = subtabIdentifierFields()
    val field = fields.singleOrNull()
        ?: throw PatchException("expected one Groups tab sub-tab info naming its identifier after \"$SUBTAB_IDENTIFIER_LABEL\", found ${fields.size}")
    mutableClassDefBy(config.definingClass).findMutableMethodOf(config).apply {
        requireLocals(PATCH, 1)
        addInstructions(
            0,
            """
                const-string v0, "$field"
                invoke-static { p1, p2, v0 }, $PICKS_GROUPS_LANDING
                move-result-object p1
                invoke-static { p2 }, $FILTERS_GROUPS_SUBTABS
                move-result-object p2
            """,
        )
    }
}

/**
 * Where [constructor] casts its pair's first half to the list of sub-tab names: the index of that
 * `check-cast`, right after an `iget-object` of the pair's `first`. Null when there's none.
 */
internal fun clientSubtabNamesCast(constructor: Method): Int? {
    val code = constructor.code()
    for (index in 0 until code.size - 1) {
        val read = code[index]
        if (read.opcode != Opcode.IGET_OBJECT) continue
        val field = (read as ReferenceInstruction).reference as FieldReference
        if (field.name != "first" || field.type != "Ljava/lang/Object;") continue
        val cast = code[index + 1]
        if (cast.opcode != Opcode.CHECK_CAST) continue
        if (((cast as ReferenceInstruction).reference as TypeReference).type != "Ljava/util/List;") continue
        if ((cast as OneRegisterInstruction).registerA != (read as TwoRegisterInstruction).registerA) continue
        return index + 1
    }
    return null
}

/**
 * The no-argument static call whose pair [method] casts its list of sub-tab names out of, the client's
 * list. Null when the cast [clientSubtabNamesCast] finds doesn't read a pair that call just answered.
 */
internal fun clientSubtabSource(method: Method): MethodReference? {
    val at = clientSubtabNamesCast(method) ?: return null
    if (at < 3) return null
    val code = method.code()
    val pair = (code[at - 1] as TwoRegisterInstruction).registerB
    val answer = code[at - 2]
    if (answer.opcode != Opcode.MOVE_RESULT_OBJECT || (answer as OneRegisterInstruction).registerA != pair) return null
    val call = code[at - 3]
    if (call.opcode != Opcode.INVOKE_STATIC) return null
    return ((call as ReferenceInstruction).reference as MethodReference).takeIf { it.parameterTypes.isEmpty() }
}

private fun Method.key() = "$definingClass->$name${parameterTypes.map(CharSequence::toString)}"

/** The plink helper's constructors: naming [CLIENT_SUBTABS_FALLBACK], with a list [clientSubtabSource] traces. */
internal fun clientSubtabHelpers(): List<Method> =
    methodsNaming(CLIENT_SUBTABS_FALLBACK) { it.name == "<init>" && clientSubtabSource(it) != null }.distinctBy { it.key() }

/** The Groups tab's states: methods naming [DISCOVER_SUBTAB_NAME] that read their sub-tab names from [source] too. */
internal fun clientSubtabStates(source: MethodReference): List<Method> =
    methodsNaming(DISCOVER_SUBTAB_NAME) { clientSubtabSource(it)?.toString() == source.toString() }.distinctBy { it.key() }

/**
 * Right after the plink helper and the tab's state cast out the client's list of sub-tab names, hands
 * the list to [FILTERS_GROUPS_SUBTABS] and keeps what that answers (#701). Refuses unless one of each
 * fits.
 */
internal fun hookClientGroupsSubtabs() {
    val helpers = clientSubtabHelpers()
    val helper = helpers.singleOrNull()
        ?: throw PatchException("expected one Groups tab row reporting $CLIENT_SUBTABS_FALLBACK with a list of sub-tab names, found ${helpers.size}")
    val source = clientSubtabSource(helper)!!
    val states = clientSubtabStates(source)
    val state = states.singleOrNull()
        ?: throw PatchException("expected one Groups tab state naming $DISCOVER_SUBTAB_NAME with sub-tab names from $source, found ${states.size}")
    val rows = listOf(helper, state).map { row ->
        val at = clientSubtabNamesCast(row)!!
        val names = (row.code()[at] as OneRegisterInstruction).registerA
        if (names > 15) throw PatchException("${row.definingClass} holds its sub-tab names in v$names, past what a call can pass")
        Triple(row, at, names)
    }
    for ((row, at, names) in rows) {
        mutableClassDefBy(row.definingClass).findMutableMethodOf(row).addInstructions(
            at + 1,
            """
                invoke-static { v$names }, $FILTERS_GROUPS_SUBTABS
                move-result-object v$names
            """,
        )
    }
}

/**
 * Where [code] reads the client's built-in list of sub-tab names (For you, Your groups, Posts and
 * Discover) straight from a static List field of [source]'s class, which the plink helper and the
 * tab's state fall back to when none of the names they were handed builds a button (#701's second
 * report, 589 and 590).
 */
internal fun defaultSubtabReads(code: List<Instruction>, source: MethodReference): List<Int> =
    code.indices.filter { index ->
        val read = code[index]
        read.opcode == Opcode.SGET_OBJECT && ((read as ReferenceInstruction).reference as FieldReference).let {
            it.definingClass == source.definingClass && it.type == "Ljava/util/List;"
        }
    }

/**
 * Right after the plink helper and the tab's state read the client's built-in list of sub-tab names,
 * hands it to [FILTERS_GROUPS_SUBTABS] and keeps what that answers, so a row built from the fallback
 * has no Discover either (#701). Refuses unless each reads the list once.
 */
internal fun hookDefaultGroupsSubtabs() {
    val helper = clientSubtabHelpers().singleOrNull()
        ?: throw PatchException("expected one Groups tab row reporting $CLIENT_SUBTABS_FALLBACK with a list of sub-tab names")
    val source = clientSubtabSource(helper)!!
    val state = clientSubtabStates(source).singleOrNull()
        ?: throw PatchException("expected one Groups tab state naming $DISCOVER_SUBTAB_NAME with sub-tab names from $source")
    val rows = listOf(helper, state).map { row ->
        val method = mutableClassDefBy(row.definingClass).findMutableMethodOf(row)
        val code = method.implementation!!.instructions.toList()
        val reads = defaultSubtabReads(code, source)
        val at = reads.singleOrNull()
            ?: throw PatchException("${row.definingClass}->${row.name} reads the built-in sub-tab names ${reads.size} times, not once")
        val names = (code[at] as OneRegisterInstruction).registerA
        if (names > 15) throw PatchException("${row.definingClass} holds the built-in sub-tab names in v$names, past what a call can pass")
        if (method.implementation!!.instructions[at + 1].location.labels.isNotEmpty()) {
            throw PatchException("${row.definingClass}->${row.name} jumps past its read of the built-in sub-tab names")
        }
        Triple(method, at, names)
    }
    for ((method, at, names) in rows) {
        method.addInstructions(
            at + 1,
            """
                invoke-static { v$names }, $FILTERS_GROUPS_SUBTABS
                move-result-object v$names
            """,
        )
    }
}
