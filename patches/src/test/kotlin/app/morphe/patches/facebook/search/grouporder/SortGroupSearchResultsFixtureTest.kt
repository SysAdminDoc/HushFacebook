/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.search.grouporder

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.ads.sponsoredsearch.IMMUTABLE_LIST
import app.morphe.patches.facebook.ads.sponsoredsearch.isModuleClass
import app.morphe.patches.facebook.ads.sponsoredsearch.isPageBuilder
import app.morphe.patches.facebook.ads.sponsoredsearch.isRoleEnum
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.words.SEARCH_CARD_KEY
import app.morphe.patches.facebook.feed.words.builds
import app.morphe.patches.facebook.feed.words.castThenCalled
import app.morphe.patches.facebook.search.KEPT_MODULES
import app.morphe.patches.facebook.search.filterPageModulesFirst
import app.morphe.patches.facebook.search.hasPageModulesHook
import app.morphe.patches.facebook.search.pageConstructorOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sort group search results (#683), on every declared Facebook build: the route Facebook's search
 * results converter takes from a search module to a group result's lines, GroupSearchOrder's
 * groupLine rebuilt to take it, and the shared page hook first in the page constructor once,
 * however many search patches ask for it.
 */
class SortGroupSearchResultsFixtureTest {
    private companion object {
        const val ARRAY_LIST = "Ljava/util/ArrayList;"

        /** What Facebook's results list logs when the rows on screen change. */
        const val VIEWPORT = "on_viewport_changed"
    }

    /** The GraphQL key of a native template view's bundles, as GroupTemplates reads it: its name's hash. */
    private val templateBundles = "native_template_bundles".hashCode()

    /** GroupSearchOrder as the extension ships it: groupLine answering null. */
    private fun groupSearchOrder(): ClassDef = ImmutableClassDef(
        GROUP_SEARCH_ORDER_CLASS, AccessFlags.PUBLIC.value or AccessFlags.FINAL.value, "Ljava/lang/Object;",
        null, null, null, emptyList(),
        listOf(
            MutableMethod(
                ImmutableMethod(
                    GROUP_SEARCH_ORDER_CLASS,
                    GROUP_LINE_STUB,
                    listOf(ImmutableMethodParameter("Ljava/lang/Object;", null, null)),
                    "Ljava/lang/CharSequence;",
                    AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                    null,
                    null,
                    ImmutableMethodImplementation(2, emptyList(), null, null),
                ),
            ).apply { addInstructions(0, "const/4 v0, 0x0\nreturn-object v0") },
        ),
    )

    private fun calls(method: Method): List<MethodReference> =
        method.implementation?.instructions?.mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
            ?: emptyList()

    /** The classes [methods] name: what they call, read, cast to and build. */
    private fun named(methods: List<Method>): Set<String> = methods.flatMap { method ->
        method.implementation?.instructions?.flatMap { instruction ->
            when (val reference = (instruction as? ReferenceInstruction)?.reference) {
                is MethodReference -> listOf(reference.definingClass, reference.returnType) + reference.parameterTypes.map { it.toString() }
                is FieldReference -> listOf(reference.definingClass, reference.type)
                is TypeReference -> listOf(reference.type)
                else -> emptyList()
            }
        } ?: emptyList()
    }.filter { it.startsWith("L") }.toSet()

    /** [found] with the superclasses of each of its classes, and theirs, that the bundle carries. */
    private fun withSuperclasses(bundle: java.io.File, found: MutableMap<String, ClassDef>) {
        while (true) {
            val missing = found.values.mapNotNull { it.superclass }.filter { it !in found }.toSet()
            val more = FixtureDex.classes(bundle, missing)
            if (more.isEmpty()) return
            found += more
        }
    }

    private fun smali(call: MethodReference) =
        "${call.definingClass}->${call.name}(${call.parameterTypes.joinToString("")})${call.returnType}"

    private fun smali(field: FieldReference) = "${field.definingClass}->${field.name}:${field.type}"

    /**
     * 590's way (no converter there): the tree is the module's own public field, each step asks what
     * the one before answered, and the app itself reads the entity's kind's type name into a method
     * that tells "Group" apart and reads each line's words, so the stub reads what the card shows.
     */
    private fun assertEntityRows(bundle: java.io.File, version: String, module: ClassDef, rows: EntityGroupRows) {
        val name = bundle.name
        assertTrue("$name: only 590 on draws group results without the converter", version.substringBefore('.').toInt() >= 590)
        assertEquals("$name: the tree is the module's own field", module.type, rows.tree.definingClass)
        assertTrue("$name: the extension can read the tree",
            AccessFlags.PUBLIC.isSet(module.fields.single { it.name == rows.tree.name }.accessFlags))
        val steps = listOf(rows.view) + rows.entity
        steps.zipWithNext().forEach { (asked, next) ->
            assertEquals("$name: ${smali(next)} is asked of what ${smali(asked)} answers", asked.returnType, next.definingClass)
        }
        assertEquals("$name: the kind is the entity's", steps.last().returnType, rows.kind.definingClass)
        assertEquals("$name: the type name is the kind's", listOf(rows.kind.returnType, "getTypeName"),
            listOf(rows.typeName.definingClass, rows.typeName.name))
        assertTrue("$name: the entity has lines", rows.lines.isNotEmpty())
        for ((line, text) in rows.lines) {
            assertEquals("$name: ${smali(line)} is the entity's", steps.last().returnType, line.definingClass)
            assertEquals("$name: and its words are read with getText", listOf(line.returnType, "getText"),
                listOf(text.definingClass, text.name))
        }
        // Positive control: the app reads the kind's type name and hands it to a method telling "Group"
        // apart (590 arm64 LX/0oKV;->A00), and reads each line's words the same way.
        val kindReaders = FixtureDex.methodsWhere(bundle, { true }) { method -> calls(method).any { smali(it) == smali(rows.typeName) } }
        val sorters = kindReaders.flatMap { method ->
            val code = method.implementation!!.instructions.toList()
            code.indices.filter { at ->
                ((code[at] as? ReferenceInstruction)?.reference as? MethodReference)?.let { smali(it) } == smali(rows.typeName)
            }.mapNotNull { at -> ((code.getOrNull(at + 2) as? ReferenceInstruction)?.reference as? MethodReference) }
        }.filter { it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;") }
        val sorterClasses = FixtureDex.classes(bundle, sorters.map { it.definingClass }.toSet())
        assertTrue("$name: the app tells a group by ${smali(rows.typeName)}", sorters.any { sorter ->
            sorterClasses[sorter.definingClass]?.methods?.any { method ->
                method.name == sorter.name && method.implementation?.instructions?.any {
                    ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == GROUP_TYPE_NAME
                } == true
            } == true
        })
        for ((line, text) in rows.lines) {
            assertTrue("$name: the app reads ${smali(line)}'s words", kindReaders.any { method ->
                val read = calls(method).map(::smali)
                smali(line) in read && smali(text) in read
            })
        }
    }

    /**
     * #683, device pass 32 (S22, 590 arm64): the Groups tab draws each group as a search module
     * holding one native template view (LX/0E03's A07, drawn by the template card LX/0Dxw), which
     * neither the converter's way nor the entity card's reads. Pass 32 saw nine ENTITY_GROUPS modules
     * kept there and no group read, so the page kept Facebook's order. The stub has to end by handing
     * each module it didn't read to GroupSearchOrder's templateLine with the module's role and the
     * list the template card's builders take their view from, and answer what that answers. Returns
     * the two fields it reads, role first.
     */
    private fun assertStubReadsTemplateRows(
        name: String,
        module: ClassDef,
        roleType: String,
        context: BytecodePatchContext,
        templateLists: Set<String>,
        bundleReaders: Set<String>,
    ): List<String> {
        assertTrue("$name: a class drawn as the template card's view reads its template bundles " +
            "(\"native_template_bundles\", the hash GroupTemplates reads)", bundleReaders.isNotEmpty())
        assertTrue("$name: the template card's builders take their view from a list of the module", templateLists.isNotEmpty())
        val order = with(context) { mutableClassDefBy(GROUP_SEARCH_ORDER_CLASS) }
        val line = order.methods.single { it.name == GROUP_LINE_STUB }
        val code = line.implementation!!.instructions.toList()
        val asks = code.indices.filter { at ->
            ((code[at] as? ReferenceInstruction)?.reference as? MethodReference)
                ?.let { it.definingClass == GROUP_SEARCH_ORDER_CLASS && it.name == TEMPLATE_LINE } == true
        }
        assertEquals("$name: the stub never hands a module to the template reader, the way 590's Groups tab draws " +
            "every group, so no group there was read", 1, asks.size)
        val at = asks.single()
        val call = (code[at] as ReferenceInstruction).reference as MethodReference
        assertEquals("$name: the template reader takes two objects and answers the lines",
            listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/CharSequence;"),
            call.parameterTypes.map { it.toString() } + call.returnType)
        val handed = (code[at] as FiveRegisterInstruction).let { listOf(it.registerC, it.registerD) }
        val reads = listOf(code[at - 2], code[at - 1])
        val parameter = line.implementation!!.registerCount - 1
        for ((index, read) in reads.withIndex()) {
            assertEquals("$name: the template reader's argument $index is read off the module", Opcode.IGET_OBJECT, read.opcode)
            assertEquals("$name: into the register handed over", handed[index], (read as TwoRegisterInstruction).registerA)
            assertEquals("$name: from the stub's parameter", parameter, read.registerB)
        }
        val fields = reads.map { (it as ReferenceInstruction).reference as FieldReference }
        assertEquals("$name: the role handed over is the module's own result role", listOf(module.type, roleType),
            listOf(fields[0].definingClass, fields[0].type))
        assertTrue("$name: the list handed over, ${smali(fields[1])}, is the one the template card's builders read " +
            "its view from, $templateLists", smali(fields[1]) in templateLists)
        for (field in fields) {
            val declared = module.fields.single { it.name == field.name && it.type == field.type }
            assertTrue("$name: the extension can read ${smali(field)}",
                AccessFlags.PUBLIC.isSet(declared.accessFlags) && !AccessFlags.STATIC.isSet(declared.accessFlags))
        }
        assertEquals("$name: the stub answers what the template reader answers",
            listOf(Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT), listOf(code[at + 1].opcode, code[at + 2].opcode))
        assertEquals("$name: the answer is the one returned", (code[at + 1] as OneRegisterInstruction).registerA,
            (code[at + 2] as OneRegisterInstruction).registerA)
        return fields.map(::smali)
    }

    /** The stub for 590's way: a module's tree, each step in order, a group only, every line, null otherwise. */
    private fun assertEntityStub(name: String, module: ClassDef, rows: EntityGroupRows, context: BytecodePatchContext, tail: List<String>) {
        val order = context.mutableClassDefBy(GROUP_SEARCH_ORDER_CLASS)
        val line = order.methods.single { it.name == GROUP_LINE_STUB }
        assertEquals("$name: the stub's registers", GROUP_LINE_REGISTERS, line.implementation!!.registerCount)
        val code = line.implementation!!.instructions.toList()
        assertEquals("$name: the stub starts by asking whether it was handed a search module",
            listOf(Opcode.INSTANCE_OF, module.type),
            listOf(code[0].opcode, ((code[0] as ReferenceInstruction).reference as TypeReference).type))
        assertEquals("$name: the stub reads the module's tree, then its role and template views", listOf(smali(rows.tree)) + tail,
            code.mapNotNull { (it as? ReferenceInstruction)?.reference as? FieldReference }.map(::smali))
        val route = (listOf(rows.view) + rows.entity + listOf(rows.kind, rows.typeName) + rows.lines.flatMap { it.toList() }).map(::smali)
        assertEquals("$name: the stub takes the card's steps in order", route, calls(line).map(::smali).filter { it in route })
        assertTrue("$name: only a group is read", code.any {
            ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == GROUP_TYPE_NAME
        })
        assertEquals("$name: the stub ends answering null for anything else",
            listOf(Opcode.CONST_4, Opcode.RETURN_OBJECT), code.takeLast(2).map { it.opcode })
    }

    /**
     * #683, device pass 31 (S22, 590 arm64): the Groups tab shows each group as a result with buttons
     * (its Join), not a plain result. The card picker (LX/0DyQ;->render) asks the tree for that kind
     * with another call (LX/0H2h;->APr), and its card (LX/0vNy;) draws the entity of each result it
     * lists, asking each item for the same result the plain card reads (LX/0xyE;->APu). The stub read
     * only the plain result, answered null for every group there, and the page kept Facebook's order.
     * Each such way the picker has, found here from the app, has to be in the stub, in that order.
     */
    private fun assertStubReadsResultsWithButtons(
        name: String,
        rows: EntityGroupRows,
        context: BytecodePatchContext,
        makers: List<ClassDef>,
        cards: List<ClassDef>,
    ) {
        val view = rows.view
        val pickers = makers.flatMap { it.methods }.filter { method -> castThenCalled(method).any { smali(it) == smali(view) } }
        val wrapped = pickers.flatMap { picker ->
            val built = picker.implementation!!.instructions.filter { it.opcode == Opcode.NEW_INSTANCE }
                .map { ((it as ReferenceInstruction).reference as TypeReference).type }.toSet()
            castThenCalled(picker).filter { smali(it) != smali(view) }.flatMap { result ->
                cards.filter { card -> card.type in built && card.fields.any { it.type == result.returnType } }.flatMap { card ->
                    card.methods.flatMap { method ->
                        val code = method.implementation?.instructions?.toList() ?: emptyList()
                        code.indices.mapNotNull { at ->
                            if (code[at].opcode != Opcode.CHECK_CAST) return@mapNotNull null
                            val item = ((code[at] as ReferenceInstruction).reference as TypeReference).type
                            val ask = (code.getOrNull(at + 1) as? ReferenceInstruction)?.reference as? MethodReference
                            ask?.takeIf { it.definingClass == item && it.parameterTypes.isEmpty() && it.returnType == view.returnType }
                                ?.let { result to it }
                        }
                    }
                }
            }
        }.distinctBy { (result, item) -> smali(result) + smali(item) }
        assertTrue("$name: 590 draws a result with buttons whose results the plain card reads", wrapped.isNotEmpty())
        val order = with(context) { mutableClassDefBy(GROUP_SEARCH_ORDER_CLASS) }
        val stubCalls = calls(order.methods.single { it.name == GROUP_LINE_STUB }).map(::smali)
        for ((result, item) in wrapped) {
            val asked = stubCalls.indexOf(smali(result))
            assertTrue(
                "$name: the stub never reads the group a result with buttons holds (${smali(result)}, then ${smali(item)}), " +
                    "the way 590's Groups tab shows every group, so no group there was read",
                asked >= 0 && stubCalls.subList(asked, stubCalls.size).contains(smali(item)),
            )
        }
    }

    /** Whether a method takes a page of search results of type [page] and answers nothing, as the results list's own does. */
    private fun takesPage(page: String): (Method) -> Boolean = { method ->
        method.returnType == "V" && method.parameterTypes.map { it.toString() } == listOf(page) &&
            !AccessFlags.STATIC.isSet(method.accessFlags)
    }

    private fun fieldsRead(code: List<com.android.tools.smali.dexlib2.iface.instruction.Instruction>) =
        code.mapNotNull { (it as? ReferenceInstruction)?.reference as? FieldReference }.map(::smali)

    /**
     * #715: the results list each page's modules go into (591 arm64 LX/0EU5;->A00 adding them to
     * LX/0GLw's A02) hands that list to GroupSearchOrder.merged right after Facebook adds them, and
     * the list's viewport callback (LX/0GM1's invoke) hands GroupSearchOrder.shown the same list and
     * its second argument, the last row on screen, first thing. Positive control: Facebook's own
     * callback logs that argument as on_viewport_changed's and reads the list itself.
     */
    private fun assertResultsListHooks(
        name: String,
        context: BytecodePatchContext,
        page: String,
        takers: List<ClassDef>,
        viewports: List<ClassDef>,
    ) {
        val merged = "$GROUP_SEARCH_ORDER_CLASS->merged(Ljava/util/List;)V"
        val shown = "$GROUP_SEARCH_ORDER_CLASS->shown(Ljava/util/List;Ljava/lang/Object;)V"
        val appenders = takers.map { with(context) { mutableClassDefBy(it.type) } }.flatMap { it.methods }
            .filter(takesPage(page)).filter { method -> calls(method).any { smali(it) == merged } }
        assertEquals("$name: one results list hands GroupSearchOrder each page it takes", 1, appenders.size)
        val code = appenders.single().implementation!!.instructions.toList()
        val hook = code.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? MethodReference)?.let(::smali) == merged }
        val add = code[hook - 1]
        val added = (add as ReferenceInstruction).reference as MethodReference
        assertEquals("$name: right after Facebook adds the page's modules to its list",
            listOf("addAll", listOf("Ljava/util/Collection;")), listOf(added.name, added.parameterTypes.map { it.toString() }))
        val list = (add as FiveRegisterInstruction).registerC
        val handed = code[hook]
        val handedRegister = if (handed is com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction) {
            assertEquals("$name: one register", 1, handed.registerCount)
            handed.startRegister
        } else {
            (handed as FiveRegisterInstruction).registerC
        }
        assertEquals("$name: the hook gets the list Facebook added to", list, handedRegister)
        val lists = fieldsRead(code).filter { it.endsWith(":$ARRAY_LIST") }
        assertTrue("$name: the list is a field Facebook reads there", lists.isNotEmpty())

        val callbacks = viewports.map { with(context) { mutableClassDefBy(it.type) } }.flatMap { it.methods }
            .filter { method -> calls(method).any { smali(it) == shown } }
        assertEquals("$name: one viewport callback hands GroupSearchOrder what's on screen", 1, callbacks.size)
        val callback = callbacks.single()
        val body = callback.implementation!!.instructions.toList()
        val call = body.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? MethodReference)?.let(::smali) == shown }
        assertEquals("$name: first thing, before the callback's own code",
            listOf(Opcode.IGET_OBJECT, Opcode.INSTANCE_OF), body.take(2).map { it.opcode })
        assertTrue("$name: it reads the list Facebook adds each page to",
            fieldsRead(body.take(call)).last() in lists)
        val arguments = body[call] as FiveRegisterInstruction
        val last = body[call - 1]
        assertEquals("$name: the index is copied from the callback's second argument",
            listOf(Opcode.MOVE_OBJECT_FROM16, arguments.registerD, callback.implementation!!.registerCount - 4),
            listOf(last.opcode, (last as TwoRegisterInstruction).registerA, last.registerB))
        val own = body.drop(call + 1)
        assertTrue("$name: Facebook's own callback logs it as on_viewport_changed's", own.any {
            ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == VIEWPORT
        })
    }

    @Test
    fun `each declared build reads a group result's lines and sorts the page through the shared hook`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val role = FixtureDex.classesHolding(bundle, "TOP_POSITION_SHOPPABLE_ADS").filter(::isRoleEnum).single()
                val modules = mutableListOf<ClassDef>()
                val builderClasses = mutableListOf<ClassDef>()
                FixtureDex.forEach(bundle) { dex ->
                    for (classDef in dex.classes) {
                        if (isModuleClass(classDef, role.type)) modules += ImmutableClassDef.of(classDef)
                        if (classDef.methods.any(::isPageBuilder)) builderClasses += ImmutableClassDef.of(classDef)
                    }
                }
                val module = modules.single()
                val page = builderClasses.flatMap { it.methods }.filter(::isPageBuilder).map { it.returnType }.toSet().single()
                val support = FixtureDex.classes(bundle, setOf(page, IMMUTABLE_LIST))
                assertEquals("$name: a support class is missing", setOf(page, IMMUTABLE_LIST), support.keys)

                // The converter, what it names, what the methods it calls name, and their superclasses.
                val converters = FixtureDex.classesHolding(bundle, GROUP_ROW_KEY)
                val converterMethods = converters.flatMap { it.methods }
                val reached = FixtureDex.classes(bundle, named(converterMethods)).toMutableMap()
                val called = converterMethods.flatMap(::calls).mapNotNull { call ->
                    reached[call.definingClass]?.methods?.firstOrNull {
                        it.name == call.name && it.returnType == call.returnType &&
                            it.parameterTypes.map { type -> type.toString() } == call.parameterTypes.map { type -> type.toString() }
                    }
                }
                reached += FixtureDex.classes(bundle, named(called) - reached.keys)
                withSuperclasses(bundle, reached)

                // 590's way: the cards loading the result key, the methods that build them from a
                // module's tree and what builds those, and what each names, two steps out.
                val cards = FixtureDex.classesHolding(bundle, SEARCH_CARD_KEY)
                val cardTypes = cards.map { it.type }.toSet()
                // The cards drawing a result from a native template, built from the module and its view,
                // the lists of the module their builders read, and the view's classes reading its bundles.
                val templateCards = FixtureDex.classesHolding(bundle, TEMPLATE_CARD_KEY)
                val templateTypes = templateCards.map { it.type }.toSet()
                val viewTypes = templateCards.flatMap { it.methods }
                    .filter { it.name == "<init>" && module.type in it.parameterTypes.map { type -> type.toString() } }
                    .flatMap { it.parameterTypes.map { type -> type.toString() } }
                    .filter { it != module.type && it.startsWith("L") }.toSet()
                val templateLists = mutableSetOf<String>()
                val bundleReaders = mutableSetOf<String>()
                val makers = mutableListOf<ClassDef>()
                FixtureDex.forEach(bundle) { dex ->
                    for (classDef in dex.classes) {
                        if (classDef.methods.any { builds(it, cardTypes) }) makers += ImmutableClassDef.of(classDef)
                        for (method in classDef.methods.filter { builds(it, templateTypes) }) {
                            templateLists += method.implementation!!.instructions
                                .mapNotNull { (it as? ReferenceInstruction)?.reference as? FieldReference }
                                .filter { it.definingClass == module.type && it.type == IMMUTABLE_LIST }.map(::smali)
                        }
                        val drawnAs = classDef.interfaces + listOfNotNull(classDef.superclass, classDef.type)
                        if (drawnAs.any { it in viewTypes } && classDef.methods.any { method ->
                                method.implementation?.instructions?.any {
                                    (it as? NarrowLiteralInstruction)?.narrowLiteral == templateBundles
                                } == true
                            }
                        ) {
                            bundleReaders += classDef.type
                        }
                    }
                }
                val makerTypes = makers.map { it.type }.toSet()
                val makersOfMakers = mutableListOf<ClassDef>()
                FixtureDex.forEach(bundle) { dex ->
                    for (classDef in dex.classes) {
                        if (classDef.methods.any { builds(it, makerTypes) }) makersOfMakers += ImmutableClassDef.of(classDef)
                    }
                }
                val drawn = FixtureDex.classes(bundle, named((cards + makers).flatMap { it.methods }))
                val answered = FixtureDex.classes(bundle, drawn.values.flatMap { it.methods }.map { it.returnType }.toSet() - drawn.keys)
                val entities = FixtureDex.classes(bundle,
                    answered.values.flatMap { it.methods }.map { it.returnType }.toSet() - drawn.keys - answered.keys)
                val further = FixtureDex.classes(bundle,
                    entities.values.flatMap { it.methods }.map { it.returnType }.toSet() - drawn.keys - answered.keys - entities.keys)

                // #715: the classes with a method taking a page (the one that adds its modules to the
                // results list among them), the classes of the list fields they read (the list's
                // holder), and the list's viewport callback with the classes it casts to (its component).
                val takers = mutableListOf<ClassDef>()
                FixtureDex.forEach(bundle) { dex ->
                    for (classDef in dex.classes) {
                        if (classDef.methods.any(takesPage(page))) takers += ImmutableClassDef.of(classDef)
                    }
                }
                val holders = takers.flatMap { it.methods }.flatMap { method ->
                    method.implementation?.instructions?.mapNotNull { (it as? ReferenceInstruction)?.reference as? FieldReference }
                        ?.filter { it.type == ARRAY_LIST }?.map { it.definingClass } ?: emptyList()
                }.toSet()
                val viewports = FixtureDex.classesHolding(bundle, VIEWPORT)
                val casts = viewports.flatMap { it.methods }.flatMap { method ->
                    method.implementation?.instructions?.filter { it.opcode == Opcode.CHECK_CAST }
                        ?.map { ((it as ReferenceInstruction).reference as TypeReference).type } ?: emptyList()
                }.toSet()
                val listed = FixtureDex.classes(bundle, holders + casts)

                val pool = (listOf(groupSearchOrder()) + reached.values + listOf(role, module) + builderClasses + support.values +
                    converters + cards + makers + makersOfMakers + drawn.values + answered.values + entities.values + further.values +
                    templateCards + takers + viewports + listed.values)
                    .distinctBy { it.type }
                val context = PatchContexts.of(pool)
                val found = with(context) { groupLines() }
                assertEquals("$name: the module", module.type, found.pages.module)
                if (found is EntityGroupRows) {
                    assertEntityRows(bundle, version, module, found)
                } else {
                    val rows = found as GroupRows
                    assertEquals("$name: the module", module.type, rows.pages.module)
                    assertEquals("$name: the edge is the module's own field", module.type, rows.edge.definingClass)
                    assertTrue("$name: the extension can read the edge",
                        AccessFlags.PUBLIC.isSet(module.fields.single { it.name == rows.edge.name }.accessFlags))
                    val results = rows.results
                    if (results.constants.isEmpty()) {
                        assertEquals("$name: the node answers the edge's results", rows.node.returnType, results.call.definingClass)
                    } else {
                        // The Android 9 converter reads them off the node's tree with two keys, the ones it loads itself.
                        assertEquals("$name: the results are read off the node's tree, with its keys",
                            listOf(reached.getValue(rows.node.returnType).superclass, "I", "I"), results.call.parameterTypes.map { it.toString() })
                        assertEquals("$name: the read answers an edge", rows.edge.type, results.call.returnType)
                        assertEquals("$name: two keys", 2, results.constants.filterIsInstance<Int>().distinct().size)
                    }
                    assertEquals("$name: an item is an edge", rows.edge.type, rows.entity.definingClass)
                    assertEquals("$name: an item's entity is a node", rows.node.returnType, rows.entity.returnType)
                    assertEquals("$name: the row holder is built from the edge and its node",
                        listOf(rows.edge.type, "Ljava/lang/Object;", "I"), rows.parent.parameterTypes.map { it.toString() })
                    assertEquals("$name: an item's row is a row holder", rows.parent.definingClass, rows.child.returnType)
                    assertEquals("$name: the reader is a singleton", rows.reader.definingClass, rows.reader.type)
                    assertEquals("$name: the reader reads a row", listOf(rows.parent.definingClass),
                        rows.lines.parameterTypes.map { it.toString() })
                    assertEquals(name, "getTypeName", rows.typeName.name)

                    // The subtitle, line 0, is read with the same list and words calls as the meta lines,
                    // so the stub's lines are the ones the row shows.
                    val reader = reached.getValue(rows.reader.definingClass)
                    val subtitles = reader.methods.filter {
                        it.returnType == "Ljava/lang/CharSequence;" &&
                            it.parameterTypes.map { type -> type.toString() }.contains(rows.lines.returnType)
                    }
                    assertTrue("$name: the reader builds a subtitle from the lines", subtitles.isNotEmpty())
                    val subtitleCalls = subtitles.flatMap(::calls).map(::smali)
                    for (call in listOf(rows.lineList.call, rows.lineTree.call, rows.lineText)) {
                        assertTrue("$name: the subtitle reads ${smali(call)}", smali(call) in subtitleCalls)
                    }
                    val subtitleConstants = subtitles.flatMap { method ->
                        method.implementation!!.instructions.mapNotNull { (it as? NarrowLiteralInstruction)?.narrowLiteral }
                    }.toSet()
                    assertTrue("$name: the subtitle reads the list and its words with the same keys, ${rows.lineList.constants} " +
                        "${rows.lineTree.constants}",
                        (rows.lineList.constants + rows.lineTree.constants).filterIsInstance<Int>().all { it in subtitleConstants })

                    with(context) { sortGroupRows(rows) }
                    val tail = assertStubReadsTemplateRows(name, module, role.type, context, templateLists, bundleReaders)
                    val order = with(context) { mutableClassDefBy(GROUP_SEARCH_ORDER_CLASS) }
                    val line = order.methods.single { it.name == GROUP_LINE_STUB }
                    assertEquals("$name: the stub's registers", GROUP_LINE_REGISTERS, line.implementation!!.registerCount)
                    val code = line.implementation!!.instructions.toList()
                    assertEquals("$name: the stub starts by asking whether it was handed a search module",
                        listOf(Opcode.INSTANCE_OF, module.type),
                        listOf(code[0].opcode, ((code[0] as ReferenceInstruction).reference as TypeReference).type))
                    val read = code.mapNotNull { (it as? ReferenceInstruction)?.reference as? FieldReference }.map(::smali)
                    assertEquals("$name: the stub reads the module's edge and the reader, then its role and template views",
                        listOf(smali(rows.edge), smali(rows.reader)) + tail, read)
                    val stubCalls = calls(line).map(::smali)
                    val route = listOf(
                        rows.node, rows.results.call, rows.items, rows.entity, rows.typeName, rows.parent, rows.child, rows.lines,
                        rows.lineList.call, rows.lineTree.call, rows.lineText,
                    ).map(::smali)
                    assertEquals("$name: the stub takes the converter's steps in order", route, stubCalls.filter { it in route })
                    assertTrue("$name: only a group is read", code.any {
                        ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == GROUP_TYPE_NAME
                    })
                    assertEquals("$name: the stub ends answering null for anything else",
                        listOf(Opcode.CONST_4, Opcode.RETURN_OBJECT), code.takeLast(2).map { it.opcode })
                }
                if (found is EntityGroupRows) {
                    with(context) { sortGroupRows(found) }
                    val tail = assertStubReadsTemplateRows(name, module, role.type, context, templateLists, bundleReaders)
                    assertEntityStub(name, module, found, context, tail)
                    assertStubReadsResultsWithButtons(name, found, context, makers, cards)
                }

                val pageClass = with(context) { mutableClassDefBy(page) }
                val constructor = pageConstructorOf(pageClass.methods, pageClass.superclass, PATCH)
                assertTrue("$name: the page hook went in", constructor.hasPageModulesHook())
                val first = (constructor.implementation!!.instructions.first() as ReferenceInstruction).reference as MethodReference
                assertEquals(name, KEPT_MODULES, smali(first))
                val size = constructor.implementation!!.instructions.count()
                constructor.filterPageModulesFirst("Hide sponsored search results")
                constructor.filterPageModulesFirst("Hide Meta AI in search")
                assertEquals("$name: one hook for every search patch", size, constructor.implementation!!.instructions.count())
                assertResultsListHooks(name, context, page, takers, viewports)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
