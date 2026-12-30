/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.menu

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.PatchLogCapture
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #276 on every Facebook bundle of every declared build: the Menu's root section binds its page
 * stack to its section context once, in its children build, which now tells the extension each
 * binding, and the stack's push and pop ask every other Menu on it for the page first. Reads the
 * fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class MenuSubpagesFixtureTest {
    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.field() = (this as? ReferenceInstruction)?.reference as? FieldReference

    private fun Instruction.method() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun Collection<Method>.like(method: Method) = single {
        it.name == method.name && it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
    }

    /**
     * The stack's methods asking for the page update, per build. 587 moved the push's and the pop's
     * shared body into one static taking the stack (`LX/0B3f;->A00` on arm64, `LX/0B37;->A00` on
     * 32-bit), so it has one where earlier builds have two. 588 is back to a push and a pop of their
     * own (`LX/0AWY;->A00` and `A01`, 32-bit `LX/0AWb;`), each asking for the update, and 589 keeps
     * the two. A build listed here has another count.
     */
    private val pageChangeCounts = emptyMap<String, Int>()

    /** Builds whose Menu makes the stack's WeakReference through a static factory: 589 arm64 `LX/03fh;->A14`. None of the declared builds does since 589 left. */
    private val weakFactoryBuilds = emptySet<String>()

    /**
     * Builds whose push and pop make the page update through a static factory: 589 arm64
     * `LX/0Amp;->A0X`, which takes the empty array alone and loads the literal itself.
     * None of the declared builds does since 589 left.
     */
    private val updateFactoryBuilds = emptySet<String>()

    private fun pageChangeCount(bundle: String): Int =
        pageChangeCounts.entries.singleOrNull { bundle.contains("-${it.key}-") }?.value ?: 2

    @Test
    fun `each declared bundle asks every Menu on the page stack for the page`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val bundles = versions.flatMap { version -> Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") } }
        val checked = mutableMapOf<String, String>()
        for (bundle in bundles) {
            val name = bundle.name
            val holding = FixtureDex.classesHolding(bundle, ROOT_SECTION_QUERY)
                .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.distinctBy { it.type }
            val roots = holding.mapNotNull(::rootBinding)
            if (name.contains("-591.")) {
                // 591's page stack keeps a WeakReference to every bound Menu and its push and pop ask
                // them all, as 590's did (arm64 `LX/0BKG;`, read 2026-12-22), so the patch leaves it to Facebook.
                assertEquals("$name: root sections binding their page stack", 0, roots.size)
                val builds = holding.flatMap { it.methods }.filter { holdsString(it, ROOT_SECTION_QUERY) }
                val handed = builds.flatMap { it.code() }.mapNotNull { it.method() }
                    .filter { it.returnType == "V" && it.parameterTypes.size == 1 }.map { it.definingClass }.toSet()
                val registries = FixtureDex.classes(bundle, handed)
                val found = builds.mapNotNull { build -> menuRegistry(build) { registries[it] } }.distinctBy { it.type }
                assertEquals("$name: the registry keeping every Menu", 1, found.size)
                // Negative control: a registry that can't ask every Menu isn't one.
                val registry = found.single()
                val asksNone = ImmutableClassDef(registry.type, registry.accessFlags, registry.superclass, registry.interfaces,
                    null, null, registry.fields, registry.methods.filterNot { method ->
                        method.parameterTypes.map(CharSequence::toString) == listOf("Lkotlin/jvm/functions/Function1;")
                    })
                assertNull("$name: a registry asking no Menu passed", builds.firstNotNullOfOrNull { build ->
                    menuRegistry(build) { if (it == registry.type) asksNone else registries[it] }
                })
                val context = PatchContexts.of((holding + registries.values).distinctBy { it.type })
                assertEquals("$name: warned", emptyList<String>(), PatchLogCapture.warnings { assertNull(keepMenuSubpagesLive()) })
                checked[name] = "registry ${found.single().type}"
                continue
            }
            assertEquals("$name: root sections binding their page stack", 1, roots.size)
            val (build, binding) = roots.single()
            // Positive control: what the build stores is a new WeakReference to the context, made in
            // place or by a static factory doing only that.
            val made = build.code()[binding.store - 2]
            if (weakFactoryBuilds.any { name.contains("-$it-") }) {
                val factory = made.method()
                assertEquals("$name: the WeakReference factory call", Opcode.INVOKE_STATIC, made.opcode)
                val body = FixtureDex.classes(bundle, setOf(factory!!.definingClass)).getValue(factory.definingClass)
                    .methods.single { it.name == factory.name && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;") }
                    .code()
                assertEquals("$name: ${factory.name} only makes a WeakReference of its argument",
                    listOf(Opcode.NEW_INSTANCE, Opcode.INVOKE_DIRECT, Opcode.RETURN_OBJECT), body.map { it.opcode })
                assertEquals("$name: ${factory.name}'s constructor", listOf(WEAK_REFERENCE, "<init>"),
                    body[1].method()?.let { listOf(it.definingClass, it.name) })
            } else {
                assertEquals("$name: a new WeakReference", Opcode.NEW_INSTANCE, made.opcode)
            }
            val others = FixtureDex.classes(bundle, setOf(binding.contextType, binding.stack))
            assertEquals("$name: the context and the stack classes", 2, others.size)
            val context = PatchContexts.of((holding + others.values).distinctBy { it.type })

            val found = menuSubpages()
            assertNotNull("$name: the parts the patch needs", found)
            found!!
            // Positive controls: Facebook's push and pop, or the static they share, each asking for the page update with one literal.
            assertEquals("$name: the stack's push and pop", pageChangeCount(name), found.pages.size)
            assertEquals("$name: the tree field's owner", binding.contextType, found.tree.definingClass)
            val stackBefore = others.getValue(binding.stack)
            val pagesBefore = found.pages.map { (page, read) -> page.code() to read }
            val buildBefore = build.code()

            assertEquals("$name: what the patch changed", found, keepMenuSubpagesLive())
            val stack = context.mutableClassDefBy(binding.stack)
            assertEquals("$name: two helpers added to the stack", stackBefore.methods.count() + 2, stack.methods.size)
            assertTrue("$name: the helpers are there",
                stack.methods.map { it.name }.containsAll(listOf(BOUND_HELPER, OTHERS_HELPER)))
            // The helper makes each update the way the push and pop do: 589 through a static factory.
            val makers = stack.methods.single { it.name == OTHERS_HELPER }.code().mapNotNull { instruction ->
                instruction.method()?.takeIf { it.returnType == found.update.type || it.definingClass == found.update.type }
            }
            if (updateFactoryBuilds.any { name.contains("-$it-") }) {
                val factory = found.update.factory
                assertNotNull("$name: no update factory", factory)
                assertEquals("$name: the helper's update maker", listOf("$factory"), makers.map { "$it" })
                val body = FixtureDex.classes(bundle, setOf(factory!!.definingClass)).getValue(factory.definingClass)
                    .methods.single { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == "$factory" }
                    .code()
                // A factory taking the array alone loads the update's literal first, and the helper hands it the array alone too.
                val literal = if (found.update.kind == null) listOf(Opcode.CONST_4) else emptyList()
                assertEquals("$name: ${factory.name}'s parameters", if (found.update.kind == null) 1 else 2, factory.parameterTypes.size)
                assertEquals("$name: ${factory.name} only makes a ${found.update.type}",
                    literal + listOf(Opcode.NEW_INSTANCE, Opcode.INVOKE_DIRECT, Opcode.RETURN_OBJECT), body.map { it.opcode })
            } else {
                assertEquals("$name: an update factory", null, found.update.factory)
                assertEquals("$name: the helper's update maker", listOf("<init>"), makers.map { it.name })
            }

            val patchedBuild = context.mutableClassDefBy(build.definingClass).methods.like(build).code()
            assertEquals("$name: one instruction added to the children build", buildBefore.size + 1, patchedBuild.size)
            val bound = patchedBuild[binding.store + 1]
            assertEquals("$name: the binding goes to the helper right after the store",
                listOf(Opcode.INVOKE_STATIC, BOUND_HELPER), listOf(bound.opcode, bound.method()?.name))
            bound as FiveRegisterInstruction
            assertEquals("$name: with the stack and the context",
                listOf(binding.stackRegister, binding.contextRegister), listOf(bound.registerC, bound.registerD))
            assertEquals("$name: the store is Facebook's", binding.reference, patchedBuild[binding.store].field())

            for ((index, page) in found.pages.withIndex()) {
                val (code, read) = pagesBefore[index]
                val patched = stack.methods.like(page.first)
                val patchedCode = patched.code()
                assertEquals("$name: one instruction added to ${page.first.name}", code.size + 1, patchedCode.size)
                val ask = patchedCode[read]
                assertEquals("$name: ${page.first.name} asks the other Menus before it reads its own",
                    listOf(Opcode.INVOKE_STATIC_RANGE, OTHERS_HELPER), listOf(ask.opcode, ask.method()?.name))
                val stackRegister = (code[read] as TwoRegisterInstruction).registerB
                assertEquals("$name: with the stack", stackRegister, (ask as RegisterRangeInstruction).startRegister)
                assertEquals("$name: then Facebook's read", binding.reference, patchedCode[read + 1].field())
                // The jump past the header callback lands on the call, so a page change with no callback asks too.
                val landing = patched.implementation!!.instructions.filterIsInstance<BuilderOffsetInstruction>()
                    .count { it.target.location.index == read }
                assertTrue("$name: a jump in ${page.first.name} lands on the call", landing > 0)
            }
            checked[name] = "${build.definingClass}->${build.name}, stack ${binding.stack}, update ${found.update}"
        }
        assertEquals("a declared bundle went unchecked: $checked", bundles.map { it.name }.toSet(), checked.keys)
        assertTrue("no declared build has a fixture bundle", checked.isNotEmpty())
    }
}
