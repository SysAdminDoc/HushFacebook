/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.suggested

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hide suggested groups on the Groups tab (#347) on every Facebook build the bundle declares: one
 * layout outside the extension casts its unit to GroupsYouShouldJoinFeedUnit and answers null of its
 * own, and it's the suggested groups card's, the component naming itself
 * "GroupsYouShouldJoinComponentSpec" that builds the card's row of groups. The patch asks the
 * extension first thing there and answers that same null on a yes. Reads the fixture bundles from
 * HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class SuggestedGroupsCardFixtureTest {
    private val groupsUnitName = "GroupsYouShouldJoinFeedUnit"
    private val groupsUnit = "Lcom/facebook/graphql/model/$groupsUnitName;"

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.string() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

    @Test
    fun `each declared build asks the extension before laying out the suggested groups card`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val classes = (FixtureDex.classesHolding(bundle, GROUPS_CARD_CAST) + FixtureDex.classesHolding(bundle, GROUPS_CARD_SPEC))
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                val context = PatchContexts.of(classes)
                val layouts = groupsCardLayouts()
                assertEquals("$name: layouts casting to GroupsYouShouldJoinFeedUnit with a null answer", 1, layouts.size)
                val layout = layouts.single()
                val card = classes.single { it.type == layout.definingClass }
                // Positive control: the class is the card's component, by the spec name it logs.
                assertTrue("$name: ${card.type} isn't GroupsYouShouldJoinComponent", card.methods.any { method ->
                    method.implementation?.instructions?.any { it.string() == "GroupsYouShouldJoinComponentSpec" } == true
                })
                val code = layout.code()
                // And the layout tests its unit for GroupsYouShouldJoinFeedUnit: a cast, or (586) a merged
                // instance-of helper on the class whose type name is GroupsYouShouldJoinFeedUnit, which
                // 586's Android 9 build asks a name table for.
                val references = code.mapNotNull { (it as? ReferenceInstruction)?.reference }
                val helpers = references.filterIsInstance<MethodReference>().filter { call ->
                    call.parameterTypes.map(CharSequence::toString) == listOf("I", "Ljava/lang/Object;") && call.returnType == "Z"
                }
                val unitNames = FixtureDex.classesHolding(bundle, groupsUnitName).associateBy { it.type }
                val resolve: (MethodReference) -> Method? = { call -> unitNames[call.definingClass]?.let { resolveStatic(it, call) } }
                val models = FixtureDex.classes(bundle, helpers.map { it.definingClass }.toSet()).values.filter { model ->
                    model.methods.any { method -> method.name == "getTypeName" && namesString(method, groupsUnitName, resolve) }
                }
                val casts = references.filterIsInstance<TypeReference>().filter { it.type == groupsUnit }
                assertTrue("$name: ${layout.name} doesn't test its unit for $groupsUnitName", casts.isNotEmpty() || models.isNotEmpty())
                // And its layout builds a component of its own type for the row of groups.
                assertTrue("$name: ${layout.name} builds nothing", code.any { it.opcode == Opcode.NEW_INSTANCE })
                val nullAnswer = groupsCardNullAnswer(layout)
                assertNotNull("$name: no null answer", nullAnswer)

                hookSuggestedGroupsCard()
                val patched = context.mutableClassDefBy(layout.definingClass).methods
                    .single { patchedMethod ->
                        patchedMethod.name == layout.name &&
                            patchedMethod.parameterTypes.map(CharSequence::toString) == layout.parameterTypes.map(CharSequence::toString)
                    }.code()
                assertEquals("$name: five instructions added", code.size + 5, patched.size)
                val ask = patched[0]
                assertEquals("$name: the extension asked first", HIDES_GROUPS_CARD,
                    ((ask as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: the guard",
                    listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN_OBJECT),
                    patched.subList(0, 5).map { it.opcode })
                assertEquals("$name: null returned on a yes", (patched[3] as OneRegisterInstruction).registerA,
                    (patched[4] as OneRegisterInstruction).registerA)
                assertEquals("$name: the rest is Facebook's", code.map { it.opcode }, patched.drop(5).map { it.opcode })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `each declared build asks the extension before laying out the Groups tab's own suggestions`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = GROUPS_TAB_SUGGESTIONS.flatMap { FixtureDex.classesHolding(bundle, it) }
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                // 587 asks a string table for "GroupsTabDiscoverSuggestionHScroll" (arm64 LX/0Zqi;->A00),
                // so the renders asking a holder for a name come too.
                val tables = holders.associateBy { it.type }
                val resolve: (MethodReference) -> Method? = { call -> tables[call.definingClass]?.let { resolveStatic(it, call) } }
                val askers = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it in tables } }) { method ->
                    !AccessFlags.STATIC.isSet(method.accessFlags) && GROUPS_TAB_SUGGESTIONS.any { namesString(method, it, resolve) }
                }
                val classes = (holders + FixtureDex.classes(bundle, askers.map { it.definingClass }.toSet()).values)
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                // Positive control: what builds each layout names the end-of-feed block's surface. 589's
                // Android 9 build asks a string table for it (LX/0000;->A00 in LX/0VyR;->A0c).
                val endTables = FixtureDex.classesHolding(bundle, END_OF_FEED).associateBy { it.type }
                val endResolve: (MethodReference) -> Method? = { call -> endTables[call.definingClass]?.let { resolveStatic(it, call) } }
                val endOfFeed = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it in endTables } }) { method ->
                    namesString(method, END_OF_FEED, endResolve)
                }
                val context = PatchContexts.of(classes)
                val layouts = GROUPS_TAB_SUGGESTIONS.map { label ->
                    val found = groupsTabSuggestionLayouts(label)
                    assertEquals("$name: layouts naming $label with a null answer", 1, found.size)
                    val layout = found.single()
                    assertEquals("$name: $label is a Litho render", "render", layout.name)
                    assertTrue("$name: nothing in the end-of-feed block builds ${layout.definingClass}", endOfFeed.any { method ->
                        method.code().any { it.opcode == Opcode.NEW_INSTANCE && (it as ReferenceInstruction).reference.toString() == layout.definingClass }
                    })
                    layout
                }

                hookGroupsTabSuggestions()
                for (layout in layouts) {
                    val code = layout.code()
                    val patched = context.mutableClassDefBy(layout.definingClass).methods
                        .single { patchedMethod ->
                            patchedMethod.name == layout.name &&
                                patchedMethod.parameterTypes.map(CharSequence::toString) == layout.parameterTypes.map(CharSequence::toString)
                        }.code()
                    val where = "$name: ${layout.definingClass}"
                    assertEquals("$where: five instructions added", code.size + 5, patched.size)
                    assertEquals("$where: the extension asked first", HIDES_GROUPS_TAB_SUGGESTIONS,
                        ((patched[0] as ReferenceInstruction).reference as MethodReference).toString())
                    assertEquals("$where: the guard",
                        listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN_OBJECT),
                        patched.subList(0, 5).map { it.opcode })
                    assertEquals("$where: null returned on a yes", (patched[3] as OneRegisterInstruction).registerA,
                        (patched[4] as OneRegisterInstruction).registerA)
                    assertEquals("$where: the rest is Facebook's", code.map { it.opcode }, patched.drop(5).map { it.opcode })
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `each declared build asks the extension before a joined group's feed picks a drawing`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val promotion = "Lcom/facebook/graphql/model/GraphQLQuickPromotionNativeTemplateFeedUnit;"
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val pickers = FixtureDex.methodsWhere(bundle, { dex -> promotion in dex.typeSection }, ::picksGroupFeedRow)
                assertEquals("$name: pickers", 1, pickers.size)
                val picker = pickers.single()
                // Positive control: a group's own section, the one naming itself GroupsFeedCsrSectionSpec, hands
                // its rows to a helper class that asks this picker.
                fun Instruction.asksPicker() = ((this as? ReferenceInstruction)?.reference as? MethodReference)?.let {
                    it.definingClass == picker.definingClass && it.name == picker.name
                } == true
                val callers = FixtureDex.methodsWhere(bundle, { dex -> picker.definingClass in dex.typeSection }) { method ->
                    method.implementation?.instructions?.any { it.asksPicker() } == true
                }
                val askers = callers.map { it.definingClass }.toSet()
                val sections = FixtureDex.classesHolding(bundle, "GroupsFeedCsrSectionSpec")
                assertTrue("$name: the group feed's section never reaches the picker", sections.any { section ->
                    section.methods.any { method ->
                        method.implementation?.instructions?.any { instruction ->
                            ((instruction as? ReferenceInstruction)?.reference as? MethodReference)
                                ?.let { it.definingClass != section.type && it.definingClass in askers } == true
                        } == true
                    }
                })
                // Every caller tests the answer for null right away, so a yes leaves a gap and nothing else.
                for (caller in callers) {
                    val code = caller.code()
                    for (index in code.indices.filter { code[it].asksPicker() }) {
                        val answer = code[index + 1]
                        assertEquals("$name: ${caller.definingClass} takes the answer", Opcode.MOVE_RESULT_OBJECT, answer.opcode)
                        assertEquals("$name: ${caller.definingClass} tests the answer", Opcode.IF_EQZ, code[index + 2].opcode)
                        assertEquals("$name: ${caller.definingClass} tests that register", (answer as OneRegisterInstruction).registerA,
                            (code[index + 2] as OneRegisterInstruction).registerA)
                    }
                }

                val context = PatchContexts.of(FixtureDex.classes(bundle, setOf(picker.definingClass)).values.toList())
                val code = picker.code()
                hookGroupFeedSuggestions()
                val patched = context.mutableClassDefBy(picker.definingClass).methods
                    .single { patchedMethod ->
                        patchedMethod.name == picker.name &&
                            patchedMethod.parameterTypes.map(CharSequence::toString) == picker.parameterTypes.map(CharSequence::toString)
                    }.code()
                assertEquals("$name: five instructions added", code.size + 5, patched.size)
                assertEquals("$name: the extension asked first", HIDES_IN_GROUP_FEED,
                    ((patched[0] as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: it's handed the unit", picker.implementation!!.registerCount - 2,
                    (patched[0] as RegisterRangeInstruction).startRegister)
                assertEquals("$name: the guard",
                    listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN_OBJECT),
                    patched.subList(0, 5).map { it.opcode })
                assertEquals("$name: null returned on a yes", (patched[3] as OneRegisterInstruction).registerA,
                    (patched[4] as OneRegisterInstruction).registerA)
                assertEquals("$name: the rest is Facebook's", code.map { it.opcode }, patched.drop(5).map { it.opcode })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `each declared build hands the Discover page's read to the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val classes = (FixtureDex.classesHolding(bundle, DISCOVER_LANDING) +
                    FixtureDex.classesHolding(bundle, DISCOVER_LANDING_KEY))
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                val context = PatchContexts.of(classes)
                val sections = discoverPageSections()
                assertEquals("$name: Discover page sections reading a page", 1, sections.size)
                val section = sections.single()
                // Positive control: the class is the Discover page's section, by the name its constructor gives it.
                val owner = classes.single { it.type == section.definingClass }
                assertTrue("$name: ${owner.type} isn't $DISCOVER_LANDING", owner.methods.any { method ->
                    method.name == "<init>" && method.code().any { it.string() == DISCOVER_LANDING }
                })
                val code = section.code()
                val at = discoverPageRead(section)!!
                val read = code[at] as TwoRegisterInstruction
                val field = (read as ReferenceInstruction).reference as FieldReference
                assertEquals("$name: the page is read off the section's own prop", section.definingClass, field.definingClass)
                // A section with no page lays out nothing: the test of the read skips to the answer, or
                // on 591's phone builds (arm64 `LX/15Qf`, read 2026-12-22) skips past it to the layout.
                val test = code.drop(at + 1).first { it.opcode in DISCOVER_PAGE_TESTS && (it as OneRegisterInstruction).registerA == read.registerA }
                assertEquals("$name: how the read is tested", if (name.contains("-591.") && !name.contains("-minapi")) Opcode.IF_NEZ else Opcode.IF_EQZ,
                    test.opcode)

                hookGroupsDiscoverPage()
                val patched = context.mutableClassDefBy(section.definingClass).methods
                    .single { patchedMethod ->
                        patchedMethod.name == section.name &&
                            patchedMethod.parameterTypes.map(CharSequence::toString) == section.parameterTypes.map(CharSequence::toString)
                    }.code()
                assertEquals("$name: three instructions added", code.size + 3, patched.size)
                assertEquals("$name: Facebook's code up to the read", code.take(at + 1).map { it.opcode }, patched.take(at + 1).map { it.opcode })
                val added = patched.subList(at + 1, at + 4)
                assertEquals("$name: the hand-over",
                    listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.CHECK_CAST), added.map { it.opcode })
                assertEquals("$name: the extension asked", FILTERS_DISCOVER_PAGE,
                    ((added[0] as ReferenceInstruction).reference as MethodReference).toString())
                for (instruction in added.drop(1)) {
                    assertEquals("$name: the answer goes back where the page was", read.registerA,
                        (instruction as OneRegisterInstruction).registerA)
                }
                assertEquals("$name: cast back to the prop's type", field.type,
                    ((added[2] as ReferenceInstruction).reference as TypeReference).type)
                assertEquals("$name: the rest is Facebook's", code.drop(at + 1).map { it.opcode }, patched.drop(at + 4).map { it.opcode })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `each declared build asks the extension before laying out the Discover subtab`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, DISCOVER_SUBTAB_QUERY)
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                // 590's Android 9 build asks a string table for the query's name in the component's
                // constructor (LX/0PY9;->A00 in LX/0fc0;-><init>, read 2026-12-14), and so does 591's
                // (LX/0000;->A00, 2026-12-22), so the classes asking a holder for it come too.
                val tables = holders.associateBy { it.type }
                val resolve: (MethodReference) -> Method? = { call -> tables[call.definingClass]?.let { resolveStatic(it, call) } }
                val askers = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it in tables } }) { method ->
                    method.name == "<init>" && namesString(method, DISCOVER_SUBTAB_QUERY, resolve)
                }
                val classes = (holders + FixtureDex.classes(bundle, askers.map { it.definingClass }.toSet()).values)
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                assertEquals("$name: a constructor asks a string table for $DISCOVER_SUBTAB_QUERY",
                    name.contains("-591.") && name.contains("-minapi"), askers.any { method -> holders.none { it.type == method.definingClass } })
                val context = PatchContexts.of(classes)
                val renders = discoverSubtabRenders()
                assertEquals("$name: Discover subtab renders", 1, renders.size)
                val render = renders.single()
                assertEquals("$name: a Litho render", "render", render.name)
                // Positive control: it lays out the subtab's own list of groups, by the view name it logs.
                assertTrue("$name: ${render.definingClass} doesn't lay out the subtab's groups",
                    render.code().any { it.string() == DISCOVER_SUBTAB_LIST })
                // The fragment and the data fetch load the same query but draw nothing, so neither is taken.
                val drawing = classes.filter { owner -> owner.methods.any { it.name == "render" } }.map { it.type }
                assertEquals("$name: one class holding the query draws", listOf(render.definingClass), drawing)
                val code = render.code()

                hookGroupsDiscoverSubtab()
                val patched = context.mutableClassDefBy(render.definingClass).methods
                    .single { patchedMethod ->
                        patchedMethod.name == render.name &&
                            patchedMethod.parameterTypes.map(CharSequence::toString) == render.parameterTypes.map(CharSequence::toString)
                    }.code()
                assertEquals("$name: five instructions added", code.size + 5, patched.size)
                assertEquals("$name: the extension asked first", HIDES_DISCOVER_SUBTAB,
                    ((patched[0] as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: the guard",
                    listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN_OBJECT),
                    patched.subList(0, 5).map { it.opcode })
                assertEquals("$name: null returned on a yes", (patched[3] as OneRegisterInstruction).registerA,
                    (patched[4] as OneRegisterInstruction).registerA)
                assertEquals("$name: the rest is Facebook's", code.map { it.opcode }, patched.drop(5).map { it.opcode })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `each declared build hands the Groups tab's saved sub-tabs to the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val loaders = FixtureDex.classesHolding(bundle, SUBTAB_CONFIG_LOAD).filterNot { it.type.startsWith(EXTENSION_PACKAGE) }
                val infos = FixtureDex.classesHolding(bundle, SUBTAB_IDENTIFIER_LABEL).filterNot { it.type.startsWith(EXTENSION_PACKAGE) }
                val built = loaders.flatMap { it.methods }.filter { it.implementation != null }.flatMap { method ->
                    method.code().mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
                        .filter { it.name == "<init>" }.map { it.definingClass }
                }.toSet()
                val classes = (loaders + infos + FixtureDex.classes(bundle, built).values).distinctBy { it.type }
                val context = PatchContexts.of(classes)
                val configs = subtabConfigConstructors()
                assertEquals("$name: Groups tab sub-tab configs", 1, configs.size)
                val config = configs.single()
                // Positive control: the loader builds the config from what it read back under the two keys
                // Facebook saves the sub-tabs with.
                val loader = loaders.flatMap { it.methods }.filter { it.implementation != null }.single { method ->
                    method.code().any { it.string() == SUBTAB_CONFIG_LOAD }
                }
                for (key in listOf("groups_tab_default_landing_subtab_identifier", "groups_tab_eligible_subtabs")) {
                    assertTrue("$name: the loader doesn't read $key", loader.code().any { it.string() == key })
                }
                assertTrue("$name: the loader doesn't build ${config.definingClass}", loader.code().any {
                    it.opcode == Opcode.NEW_INSTANCE && (it as ReferenceInstruction).reference.toString() == config.definingClass
                })
                val owner = classes.single { it.type == config.definingClass }
                assertEquals("$name: the config holds an identifier and a list", listOf("Ljava/lang/String;", "Ljava/util/List;"),
                    owner.instanceFields.map { it.type }.sorted())
                // The identifier field, read off GroupsTabSubtabInfo's toString, is one of its text fields.
                val fields = subtabIdentifierFields()
                assertEquals("$name: sub-tab identifier fields", 1, fields.size)
                val info = classes.single { it.type == SUBTAB_INFO }
                assertTrue("$name: ${fields.single()} isn't a text field of $SUBTAB_INFO", info.instanceFields.any {
                    it.name == fields.single() && it.type == "Ljava/lang/String;"
                })
                val code = config.code()

                hookGroupsSubtabConfig()
                val patched = context.mutableClassDefBy(config.definingClass).methods
                    .single { patchedMethod ->
                        patchedMethod.name == config.name &&
                            patchedMethod.parameterTypes.map(CharSequence::toString) == config.parameterTypes.map(CharSequence::toString)
                    }.code()
                assertEquals("$name: five instructions added", code.size + 5, patched.size)
                assertEquals("$name: the hand-over",
                    listOf(Opcode.CONST_STRING, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT),
                    patched.take(5).map { it.opcode })
                assertEquals("$name: the identifier field passed", fields.single(), patched[0].string())
                assertEquals("$name: where the tab opens asked first", PICKS_GROUPS_LANDING,
                    ((patched[1] as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: then the sub-tabs", FILTERS_GROUPS_SUBTABS,
                    ((patched[3] as ReferenceInstruction).reference as MethodReference).toString())
                // The constructor's own arguments: this, then the identifier and the list in the last two registers.
                val registers = config.implementation!!.registerCount
                val landing = registers - 2
                val subtabs = registers - 1
                val askLanding = patched[1] as FiveRegisterInstruction
                assertEquals("$name: the landing call's arguments",
                    listOf(landing, subtabs, (patched[0] as OneRegisterInstruction).registerA),
                    listOf(askLanding.registerC, askLanding.registerD, askLanding.registerE))
                assertEquals("$name: the answer goes back where the identifier was", landing, (patched[2] as OneRegisterInstruction).registerA)
                assertEquals("$name: the list handed over", subtabs, (patched[3] as FiveRegisterInstruction).registerC)
                assertEquals("$name: the answer goes back where the list was", subtabs, (patched[4] as OneRegisterInstruction).registerA)
                assertEquals("$name: the rest is Facebook's", code.map { it.opcode }, patched.drop(5).map { it.opcode })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `each declared build hands the Groups tab's own sub-tab names to the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val classes = (FixtureDex.classesHolding(bundle, CLIENT_SUBTABS_FALLBACK) + FixtureDex.classesHolding(bundle, DISCOVER_SUBTAB_NAME))
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                val context = PatchContexts.of(classes)
                val helpers = clientSubtabHelpers()
                assertEquals("$name: plink helpers with a list of sub-tab names", 1, helpers.size)
                val helper = helpers.single()
                // Positive control: the helper checks its list against the map of buttons it built, and its
                // class builds Discover's button by its sub-tab name.
                assertTrue("$name: ${helper.definingClass} doesn't check its list against its buttons",
                    helper.code().any { it.string() == "All plinks in the list must be present in the map" })
                // 590 asks a string table for the name (arm64 LX/04rh;->A00), one of the classes holding it.
                val tables = classes.associateBy { it.type }
                val resolve: (MethodReference) -> Method? = { call -> tables[call.definingClass]?.let { resolveStatic(it, call) } }
                assertTrue("$name: ${helper.definingClass} builds no Discover button",
                    classes.single { it.type == helper.definingClass }.methods.filter { it.implementation != null }
                        .any { method -> namesString(method, DISCOVER_SUBTAB_NAME, resolve) })
                val source = clientSubtabSource(helper)
                assertNotNull("$name: the helper's list comes from no static call", source)
                val states = clientSubtabStates(source!!)
                assertEquals("$name: Groups tab states reading the same list", 1, states.size)
                val state = states.single()
                // Positive control: the state maps the client's sub-tab names to its buttons, For you and Discover included,
                // and keeps those buttons in a map the tab's row reads.
                for (subtab in listOf("FOR_YOU", DISCOVER_SUBTAB_NAME)) {
                    assertTrue("$name: ${state.definingClass} doesn't name $subtab", state.code().any { it.string() == subtab })
                }
                assertTrue("$name: ${state.definingClass} keeps no map of buttons",
                    classes.single { it.type == state.definingClass }.instanceFields.any { it.type == "Ljava/util/Map;" })
                val before = listOf(helper, state).map { row -> Triple(row, row.code(), clientSubtabNamesCast(row)!!) }

                hookClientGroupsSubtabs()
                for ((row, code, at) in before) {
                    val names = (code[at] as OneRegisterInstruction).registerA
                    val patched = context.mutableClassDefBy(row.definingClass).methods
                        .single { patchedMethod ->
                            patchedMethod.name == row.name &&
                                patchedMethod.parameterTypes.map(CharSequence::toString) == row.parameterTypes.map(CharSequence::toString)
                        }.code()
                    val where = "$name: ${row.definingClass}->${row.name}"
                    assertEquals("$where: two instructions added", code.size + 2, patched.size)
                    assertEquals("$where: Facebook's code up to the cast", code.take(at + 1).map { it.opcode }, patched.take(at + 1).map { it.opcode })
                    val added = patched.subList(at + 1, at + 3)
                    assertEquals("$where: the hand-over", listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT), added.map { it.opcode })
                    assertEquals("$where: the extension asked", FILTERS_GROUPS_SUBTABS,
                        ((added[0] as ReferenceInstruction).reference as MethodReference).toString())
                    assertEquals("$where: the names handed over", names, (added[0] as FiveRegisterInstruction).registerC)
                    assertEquals("$where: the answer goes back where the names were", names, (added[1] as OneRegisterInstruction).registerA)
                    assertEquals("$where: the rest is Facebook's", code.drop(at + 1).map { it.opcode }, patched.drop(at + 3).map { it.opcode })
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /**
     * #701's second report: when none of the names the tab was handed builds a button, the plink helper
     * and the tab's state fall back to the client's built-in list (For you, Your groups, Posts and
     * Discover), read straight from a static field of the class whose call hands out the pair. That
     * read goes to the extension too.
     */
    @Test
    fun `each declared build hands the Groups tab's built-in sub-tab names to the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val classes = (FixtureDex.classesHolding(bundle, CLIENT_SUBTABS_FALLBACK) + FixtureDex.classesHolding(bundle, DISCOVER_SUBTAB_NAME))
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                val context = PatchContexts.of(classes)
                val helper = clientSubtabHelpers().single()
                val source = clientSubtabSource(helper)!!
                val state = clientSubtabStates(source).single()
                val before = listOf(helper, state).map { row ->
                    val code = row.code()
                    val reads = defaultSubtabReads(code, source)
                    assertEquals("$name: ${row.definingClass}->${row.name} reads of the built-in list at $reads", 1, reads.size)
                    // Positive control: the fallback comes after the cast of the names the tab was handed.
                    assertTrue("$name: ${row.definingClass} falls back before its own list", reads.single() > clientSubtabNamesCast(row)!!)
                    Triple(row, code, reads.single())
                }

                hookDefaultGroupsSubtabs()
                for ((row, code, at) in before) {
                    val names = (code[at] as OneRegisterInstruction).registerA
                    val patched = context.mutableClassDefBy(row.definingClass).methods
                        .single { patchedMethod ->
                            patchedMethod.name == row.name &&
                                patchedMethod.parameterTypes.map(CharSequence::toString) == row.parameterTypes.map(CharSequence::toString)
                        }.code()
                    val where = "$name: ${row.definingClass}->${row.name}"
                    assertEquals("$where: two instructions added", code.size + 2, patched.size)
                    assertEquals("$where: Facebook's code up to the read", code.take(at + 1).map { it.opcode }, patched.take(at + 1).map { it.opcode })
                    val added = patched.subList(at + 1, at + 3)
                    assertEquals("$where: the hand-over", listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT), added.map { it.opcode })
                    assertEquals("$where: the extension asked", FILTERS_GROUPS_SUBTABS,
                        ((added[0] as ReferenceInstruction).reference as MethodReference).toString())
                    assertEquals("$where: the names handed over", names, (added[0] as FiveRegisterInstruction).registerC)
                    assertEquals("$where: the answer goes back where the names were", names, (added[1] as OneRegisterInstruction).registerA)
                    assertEquals("$where: the rest is Facebook's", code.drop(at + 1).map { it.opcode }, patched.drop(at + 3).map { it.opcode })
                }
                // Both hooks together: the cast's and the fallback's, each once.
                hookClientGroupsSubtabs()
                for ((row, code, _) in before) {
                    val patched = context.mutableClassDefBy(row.definingClass).methods.single {
                        it.name == row.name && it.parameterTypes.map(CharSequence::toString) == row.parameterTypes.map(CharSequence::toString)
                    }.code()
                    val asks = patched.count { ((it as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == FILTERS_GROUPS_SUBTABS }
                    assertEquals("$name: ${row.definingClass}->${row.name} asks at the cast and the fallback", 2, asks)
                    assertEquals("$name: ${row.definingClass}->${row.name} four instructions added", code.size + 4, patched.size)
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `the extension has the hooks`() {
        for (reference in listOf(HIDES_GROUPS_CARD, HIDES_GROUPS_TAB_SUGGESTIONS, FILTERS_DISCOVER_PAGE, HIDES_DISCOVER_SUBTAB,
            FILTERS_GROUPS_SUBTABS, PICKS_GROUPS_LANDING)) {
            val type = reference.substringBefore("->")
            val name = reference.substringAfter("->").substringBefore("(")
            val hook = ExtensionDex.classDef(type).methods.singleOrNull { it.name == name }
            assertNotNull("the extension has no SuggestedGroupsCard.$name", hook)
            assertEquals("$name's shape", reference,
                "${hook!!.definingClass}->${hook.name}(${hook.parameterTypes.joinToString("")})${hook.returnType}")
            assertTrue("$name isn't static", AccessFlags.STATIC.isSet(hook.accessFlags))
        }
    }

    private companion object {
        const val END_OF_FEED = "ENGAGE_END_OF_FEED"
        const val SUBTAB_INFO = "Lcom/facebook/groups/tab/subtabs/config/GroupsTabSubtabInfo;"
    }
}
