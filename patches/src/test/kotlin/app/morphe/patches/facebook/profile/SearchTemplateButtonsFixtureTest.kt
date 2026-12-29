/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.profile

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Add friend and Follow on people in search results drawn as native templates (#778), on every
 * declared Facebook build and ABI: the friend request and follow actions' template types resolve to
 * registry cases of their own, each node class that answers a template type gets TemplateNode, and
 * TemplateButtons gets the types.
 */
class SearchTemplateButtonsFixtureTest {
    /** The app as a fixture bundle holds it, each answer kept for the bundle. */
    private class FixtureTemplateDex(private val bundle: File) : TemplateDex {
        private val loading = HashMap<String, List<ClassDef>>()
        private val named = HashMap<String, ClassDef?>()
        private val naming = HashMap<String, List<ClassDef>>()

        override fun classesLoading(string: String) = loading.getOrPut(string) { FixtureDex.classesHolding(bundle, string) }

        override fun classNamed(type: String) = named.getOrPut(type) { FixtureDex.classes(bundle, setOf(type))[type] }

        override fun classesNaming(type: String) = naming.getOrPut(type) { FixtureDex.classesNaming(bundle, type) }
    }

    /** The friend request type read by hand from 591 arm64's registry (LX/05No;->JgA), 2026-12-28. */
    private val knownAddFriend = mapOf("facebook-591.1.0.61.56-arm64-v8a.apkm" to setOf(49792))

    @Test
    fun `native template friend and follow actions resolve, on each declared build and ABI`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val actions = resolveTemplateActions(FixtureTemplateDex(bundle))
                println(
                    "$name: type getter ${actions.typeGetter}, add friend ${actions.addFriend}, follow ${actions.follow} " +
                        "(following ${actions.following}), ${actions.actions.size} action types",
                )
                assertEquals("$name: the type getter takes nothing", 0, actions.typeGetter.parameterTypes.size)
                assertEquals("$name: the type getter answers an int", "I", actions.typeGetter.returnType)
                assertTrue("$name: the friend request has a type", actions.addFriend.isNotEmpty())
                assertTrue("$name: following has a type", actions.following.isNotEmpty())
                assertTrue("$name: follow has a type of its own", (actions.follow - actions.following).isNotEmpty())
                assertTrue("$name: every found type is an action", actions.actions.containsAll(actions.addFriend + actions.follow))
                assertTrue("$name: the friend request shares no type with follow", actions.addFriend.none { it in actions.follow })
                assertTrue("$name: most action types are neither", actions.actions.size > 10 * (actions.addFriend.size + actions.follow.size))
                knownAddFriend[name]?.let { assertEquals("$name: the friend request type read by hand", it, actions.addFriend) }

                val found = mutableListOf<ClassDef>()
                FixtureDex.forEach(bundle) { dex -> dex.classes.filterTo(found, ::isBloksNode) }
                val nodes = found.map { ImmutableClassDef.of(it) }
                val context = PatchContexts.of(nodes + ExtensionDex.classDef(TEMPLATE_BUTTONS))
                val given = with(context) {
                    fillTemplateTypes(actions)
                    giveTemplateNodes(actions.typeGetter)
                }
                assertTrue("$name: a Bloks node class answers template types", given.isNotEmpty())
                for (type in given) {
                    val patched = context.mutableClassDefBy(type)
                    assertTrue("$name: $type implements TemplateNode", TEMPLATE_NODE in patched.interfaces)
                    val added = patched.methods.single { it.name == TEMPLATE_TYPE }
                    val code = added.implementation!!.instructions.toList()
                    assertEquals("$name: $type->$TEMPLATE_TYPE's code",
                        listOf(Opcode.INVOKE_INTERFACE, Opcode.MOVE_RESULT, Opcode.RETURN), code.map { it.opcode })
                    assertEquals("$name: $type->$TEMPLATE_TYPE asks the node's own type getter",
                        actions.typeGetter.toString(), (code[0] as ReferenceInstruction).reference.toString())
                }
                val buttons = context.mutableClassDefBy(TEMPLATE_BUTTONS)
                for ((stub, types) in listOf(
                    TEMPLATE_ADD_FRIEND_TYPES to actions.addFriend,
                    TEMPLATE_FOLLOW_TYPES to actions.follow,
                    TEMPLATE_ACTION_TYPES to actions.actions,
                )) {
                    val first = buttons.methods.single { it.name == stub }.implementation!!.instructions.first()
                    assertEquals("$name: TemplateButtons.$stub answers the types",
                        types.sorted().joinToString(","), ((first as ReferenceInstruction).reference as StringReference).string)
                }
                checked += version
                abis += name.substringAfter("-$version-").removeSuffix(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("a declared ABI has no fixture", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /** Where each branch of [code] lands, by index, switches left out. */
    private fun landings(code: List<Instruction>): List<Int> {
        val address = IntArray(code.size)
        var next = 0
        code.forEachIndexed { at, instruction ->
            address[at] = next
            next += instruction.codeUnits
        }
        val indexAt = address.withIndex().associate { (at, codeAddress) -> codeAddress to at }
        return code.indices.filter {
            code[it] is OffsetInstruction && code[it].opcode != Opcode.PACKED_SWITCH && code[it].opcode != Opcode.SPARSE_SWITCH
        }.map { indexAt.getValue(address[it] + (code[it] as OffsetInstruction).codeOffset) }
    }

    private fun called(instruction: Instruction): String? =
        ((instruction as? ReferenceInstruction)?.reference as? MethodReference)
            ?.takeIf { instruction.opcode == Opcode.INVOKE_STATIC }
            ?.let { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" }

    /**
     * The People tab of 591 drew Add friend with nothing logged from the child lists (#778, the second
     * S22 pass). Every template node goes through one method on its way to the component registry,
     * so the hook sits right before that call, reads the node the registry gets, and jumps to the
     * empty component the method draws for a node marked gone.
     */
    @Test
    fun `each native template node is asked about right before the component registry, on each declared build and ABI`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val dex = FixtureTemplateDex(bundle)
                val owners = dex.classesLoading(NOT_A_COMPONENT)
                val holder = owners.flatMap { owner -> owner.methods.filter { holdsString(it, NOT_A_COMPONENT) } }.single()
                val site = componentSite(holder)
                assertNotNull("$name: ${holder.definingClass}->${holder.name} has no one registry call after an empty component", site)
                site!!
                val code = holder.implementation!!.instructions.toList()
                // The component the unwrapping hands back when a wrapper holds no node: a static call
                // whose answer is returned right away, before the registry is asked.
                val noNode = code.indices.first { code[it].opcode == Opcode.INVOKE_STATIC && code.getOrNull(it + 2)?.opcode == Opcode.RETURN_OBJECT }
                assertTrue("$name: the unwrapping's empty component comes before the registry", noNode < site.ask)
                assertEquals("$name: a gone node gets the same empty component", called(code[noNode]), called(code[site.empty]))
                val before = landings(code)
                assertTrue("$name: a branch lands on the registry's load", before.count { it == site.load } > 0)

                val context = PatchContexts.of(owners.map { ImmutableClassDef.of(it) } + ExtensionDex.classDef(TEMPLATE_BUTTONS))
                with(context) { hideTemplateComponents(dex) }
                val after = context.mutableClassDefBy(holder.definingClass).methods.single {
                    it.name == holder.name && it.parameterTypes.map(Any::toString) == holder.parameterTypes.map(Any::toString)
                }.implementation!!.instructions.toList()
                assertEquals("$name: instructions added", code.size + 3, after.size)
                assertEquals("$name: the hook, where the registry was loaded", TEMPLATE_LEFT_OUT, called(after[site.load]))
                val registry = after[site.ask + 3] as FiveRegisterInstruction
                assertEquals("$name: the registry call follows", code[site.ask].opcode, after[site.ask + 3].opcode)
                assertEquals("$name: the hook reads the node the registry gets", listOf(registry.registerE), after[site.load].namedRegisters())
                assertEquals("$name: its answer", Opcode.MOVE_RESULT, after[site.load + 1].opcode)
                assertEquals("$name: into the register the load writes next", site.scratch, (after[site.load + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: a left-out node jumps", Opcode.IF_NEZ, after[site.load + 2].opcode)
                assertEquals("$name: to the empty component", site.empty + 3,
                    (after[site.load + 2] as BuilderOffsetInstruction).target.location.index)
                assertEquals("$name: the registry's load follows", Opcode.IGET_OBJECT, after[site.load + 3].opcode)
                assertEquals("$name: the same field",
                    (code[site.load] as ReferenceInstruction).reference.toString(), (after[site.load + 3] as ReferenceInstruction).reference.toString())
                assertEquals("$name: the load writes the hook's answer register next", site.scratch,
                    (after[site.load + 3] as OneRegisterInstruction).registerA)
                val landed = after.filterIsInstance<BuilderOffsetInstruction>()
                    .filter { it.opcode != Opcode.PACKED_SWITCH && it.opcode != Opcode.SPARSE_SWITCH }
                    .map { it.target.location.index }
                assertEquals("$name: every branch that landed on the load lands on the hook",
                    before.count { it == site.load }, landed.count { it == site.load })
                assertEquals("$name: no branch skips the hook", 0, landed.count { it == site.load + 3 })
                assertEquals("$name: one hook", 1, after.count { called(it) == TEMPLATE_LEFT_OUT })
                checked += version
                abis += name.substringAfter("-$version-").removeSuffix(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("a declared ABI has no fixture", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /**
     * Search rows on 591 reached neither hook above (#778, the third S22 pass), so the native template
     * container, which draws a model as Bloks when it has a Bloks payload and as a template when it
     * has none, hands TemplateButtons that payload right after reading it and before the test that
     * picks a way. The test still lands just before the message Facebook logs for the template way.
     */
    @Test
    fun `the native template container hands over its Bloks payload before picking a way, on each declared build and ABI`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val dex = FixtureTemplateDex(bundle)
                val owners = dex.classesLoading(TEMPLATE_CONTAINER_LAYOUT)
                val holder = owners.flatMap { owner -> owner.methods.filter { holdsString(it, TEMPLATE_CONTAINER_LAYOUT) } }.single()
                val branch = containerBranch(holder)
                assertNotNull("$name: ${holder.definingClass}->${holder.name} has no one test of a Bloks payload", branch)
                val (at, register) = branch!!
                val code = holder.implementation!!.instructions.toList()
                assertEquals("$name: the payload was just read", Opcode.MOVE_RESULT_OBJECT, code[at - 1].opcode)

                val context = PatchContexts.of(owners.map { ImmutableClassDef.of(it) } + ExtensionDex.classDef(TEMPLATE_BUTTONS))
                with(context) { probeTemplateContainers(dex) }
                val after = context.mutableClassDefBy(holder.definingClass).methods.single {
                    it.name == holder.name && it.parameterTypes.map(Any::toString) == holder.parameterTypes.map(Any::toString)
                }.implementation!!.instructions.toList()
                assertEquals("$name: instructions added", code.size + 1, after.size)
                val hook = after[at]
                assertTrue("$name: a static call", hook.opcode == Opcode.INVOKE_STATIC || hook.opcode == Opcode.INVOKE_STATIC_RANGE)
                val reference = (hook as ReferenceInstruction).reference as MethodReference
                assertEquals("$name: the hook", TEMPLATE_CONTAINER_DRAWN,
                    "${reference.definingClass}->${reference.name}(${reference.parameterTypes.joinToString("")})${reference.returnType}")
                assertEquals("$name: it reads the payload", listOf(register), hook.namedRegisters())
                assertEquals("$name: the test follows", Opcode.IF_EQZ, after[at + 1].opcode)
                assertEquals("$name: on the payload", register, (after[at + 1] as OneRegisterInstruction).registerA)
                val nowNt = after.indexOfFirst {
                    ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == TEMPLATE_CONTAINER_NOW_NT
                }
                val target = (after[at + 1] as BuilderOffsetInstruction).target.location.index
                assertTrue("$name: the test lands just before the template way's message", target in nowNt - 4..nowNt)
                checked += version
                abis += name.substringAfter("-$version-").removeSuffix(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("a declared ABI has no fixture", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }
}
