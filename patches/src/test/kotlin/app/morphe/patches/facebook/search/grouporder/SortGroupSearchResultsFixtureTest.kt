/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.search.grouporder

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.ads.sponsoredsearch.IMMUTABLE_LIST
import app.morphe.patches.facebook.ads.sponsoredsearch.isModuleClass
import app.morphe.patches.facebook.ads.sponsoredsearch.isPageBuilder
import app.morphe.patches.facebook.ads.sponsoredsearch.isRoleEnum
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.search.KEPT_MODULES
import app.morphe.patches.facebook.search.filterPageModulesFirst
import app.morphe.patches.facebook.search.hasPageModulesHook
import app.morphe.patches.facebook.search.pageConstructorOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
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

                val pool = (reached.values + listOf(role, module) + builderClasses + support.values + converters +
                    groupSearchOrder()).associateBy { it.type }
                val context = PatchContexts.of(pool.values)
                val rows = with(context) { groupRows() }

                assertEquals("$name: the module", module.type, rows.pages.module)
                assertEquals("$name: the edge is the module's own field", module.type, rows.edge.definingClass)
                assertTrue("$name: the extension can read the edge",
                    AccessFlags.PUBLIC.isSet(module.fields.single { it.name == rows.edge.name }.accessFlags))
                assertEquals("$name: the node answers the edge's results", rows.node.returnType, rows.results.definingClass)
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
                val order = with(context) { mutableClassDefBy(GROUP_SEARCH_ORDER_CLASS) }
                val line = order.methods.single { it.name == GROUP_LINE_STUB }
                assertEquals("$name: the stub's registers", GROUP_LINE_REGISTERS, line.implementation!!.registerCount)
                val code = line.implementation!!.instructions.toList()
                assertEquals("$name: the stub starts by asking whether it was handed a search module",
                    listOf(Opcode.INSTANCE_OF, module.type),
                    listOf(code[0].opcode, ((code[0] as ReferenceInstruction).reference as TypeReference).type))
                val read = code.mapNotNull { (it as? ReferenceInstruction)?.reference as? FieldReference }.map(::smali)
                assertEquals("$name: the stub reads the module's edge and the reader",
                    listOf(smali(rows.edge), smali(rows.reader)), read)
                val stubCalls = calls(line).map(::smali)
                val route = listOf(
                    rows.node, rows.results, rows.items, rows.entity, rows.typeName, rows.parent, rows.child, rows.lines,
                    rows.lineList.call, rows.lineTree.call, rows.lineText,
                ).map(::smali)
                assertEquals("$name: the stub takes the converter's steps in order", route, stubCalls.filter { it in route })
                assertTrue("$name: only a group is read", code.any {
                    ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == GROUP_TYPE_NAME
                })
                assertEquals("$name: the stub ends answering null for anything else",
                    listOf(Opcode.CONST_4, Opcode.RETURN_OBJECT), code.takeLast(2).map { it.opcode })

                val pageClass = with(context) { mutableClassDefBy(page) }
                val constructor = pageConstructorOf(pageClass.methods, pageClass.superclass, PATCH)
                assertTrue("$name: the page hook went in", constructor.hasPageModulesHook())
                val first = (constructor.implementation!!.instructions.first() as ReferenceInstruction).reference as MethodReference
                assertEquals(name, KEPT_MODULES, smali(first))
                val size = constructor.implementation!!.instructions.count()
                constructor.filterPageModulesFirst("Hide sponsored search results")
                constructor.filterPageModulesFirst("Hide Meta AI in search")
                assertEquals("$name: one hook for every search patch", size, constructor.implementation!!.instructions.count())
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
