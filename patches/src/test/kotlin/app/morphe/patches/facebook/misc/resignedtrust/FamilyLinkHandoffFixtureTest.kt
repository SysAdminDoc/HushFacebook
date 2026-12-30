/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.resignedtrust

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.FixtureDex
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Facebook's family scope filter on each declared build asks the extension before it answers its
 * null refusal, with the intent and target list it was given, and keeps its fail-open answer after
 * it; a filter shaped so the call can't be placed is refused with a reason (#287). Every intent
 * scope's activity resolver, the family's among them, asks at its first instruction which Instagram
 * an Instagram link goes to (#679).
 */
class FamilyLinkHandoffFixtureTest {
    @Before
    @After
    fun forgetTheMatch() = FamilyScopeFilterFingerprint.clearMatch()

    @Test
    fun `each declared build's scope filter asks the extension before refusing`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                forgetTheMatch()
                val context = PatchContexts.of(FixtureDex.classesHolding(bundle, FAMILY_SCOPE_DROP))
                val method = with(context) { FamilyScopeFilterFingerprint.method }
                val stock = method.implementation!!.instructions.toList()
                val (at, refusal) = method.familyScopeRefusal()
                val base = method.implementation!!.registerCount - 5

                method.handOffDroppedFamilyLinks()
                val body = method.implementation!!.instructions.toList()
                val call = body[at]
                assertEquals(bundle.name, Opcode.INVOKE_STATIC, call.opcode)
                assertEquals(bundle.name, FAMILY_LINK_HANDOFF, (call as ReferenceInstruction).reference.toString())
                assertEquals("${bundle.name}: the intent", base + 2, (call as FiveRegisterInstruction).registerC)
                assertEquals("${bundle.name}: the targets", base + 4, call.registerD)
                assertEquals(bundle.name, Opcode.MOVE_RESULT_OBJECT, body[at + 1].opcode)
                assertEquals(bundle.name, refusal, (body[at + 1] as OneRegisterInstruction).registerA)
                assertEquals("${bundle.name}: the refusal", Opcode.RETURN_OBJECT, body[at + 2].opcode)
                assertEquals("${bundle.name}: the refusal register", refusal, (body[at + 2] as OneRegisterInstruction).registerA)
                assertEquals("${bundle.name}: the fail-open answer", base + 2, (body[at + 3] as OneRegisterInstruction).registerA)
                assertEquals("${bundle.name}: nothing else moved", stock.size + 2, body.size)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /** No drop line, nothing returned after it, or a refusal without its fail-open answer has no safe place for the call. */
    @Test
    fun `a filter the call can't be placed in is refused with the reason`() {
        val noLine = filter("const/4 v0, 0x0\nreturn-object v0")
        assertTrue(assertThrows(PatchException::class.java) { noLine.handOffDroppedFamilyLinks() }.message!!.contains("no drop log line"))
        val noReturn = filter("const-string v0, \"$FAMILY_SCOPE_DROP\"\nthrow v0")
        assertTrue(assertThrows(PatchException::class.java) { noReturn.handOffDroppedFamilyLinks() }.message!!.contains("nothing returns"))
        val noFailOpen = filter("const-string v0, \"$FAMILY_SCOPE_DROP\"\nconst/4 v0, 0x0\nreturn-object v0")
        assertTrue(assertThrows(PatchException::class.java) { noFailOpen.handOffDroppedFamilyLinks() }.message!!.contains("fail-open"))
    }

    @Test
    fun `a well-shaped filter gets the call before its refusal`() {
        val method = filter("const-string v0, \"$FAMILY_SCOPE_DROP\"\nconst/4 v0, 0x0\nreturn-object v0\nreturn-object p2")
        method.handOffDroppedFamilyLinks()
        val body = method.implementation!!.instructions.toList()
        assertEquals(Opcode.INVOKE_STATIC, body[2].opcode)
        assertEquals(Opcode.MOVE_RESULT_OBJECT, body[3].opcode)
        assertEquals(0, (body[3] as OneRegisterInstruction).registerA)
        assertEquals(Opcode.RETURN_OBJECT, body[4].opcode)
    }

    /**
     * #679: every intent scope's activity resolver asks which Instagram first, with its context and
     * intent, and runs as it was on a null answer. A story's Instagram link goes out through
     * Facebook's external intent handler, whose scope (accessible by any app, on 591) never reaches
     * the family filter, so the pick sits where each scope resolves an activity, the family's own
     * included. The family filter keeps only the #287 handoff at its refusal, and no scope's service
     * resolver asks. Nothing in a stock resolver jumps back to its first instruction or dispatches on
     * a switch, so the call at index 0 runs once per launch, and a return there skips only that
     * resolver.
     */
    @Test
    fun `every scope's activity resolver asks which Instagram first`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                forgetTheMatch()
                val where = bundle.name
                val holding = FixtureDex.classesHolding(bundle, FAMILY_SCOPE_DROP)
                val base = holding.single().superclass!!
                val parents = HashMap<String, String?>()
                FixtureDex.forEach(bundle) { dex -> dex.classes.forEach { parents[it.type] = it.superclass } }
                fun under(type: String): Boolean {
                    var at: String? = parents[type]
                    while (at != null) {
                        if (at == base) return true
                        at = parents[at]
                    }
                    return false
                }
                val tree = parents.keys.filter(::under).toSet() + base
                val context = PatchContexts.of(FixtureDex.classes(bundle, tree).values.toList())
                val filter = with(context) { FamilyScopeFilterFingerprint.method }
                val family = mutableClassDefBy(filter.definingClass)

                // The family's activity resolver: of its methods handing the filter a target list,
                // the one whose list is built from ResolveInfo.activityInfo.
                val shape = listOf("Landroid/content/Context;", "Landroid/content/Intent;", "Ljava/lang/String;")
                fun resolverShaped(method: Method) = method.implementation != null &&
                    method.parameterTypes.map { it.toString() } == shape && method.returnType == "Landroid/content/Intent;"
                fun calls(method: Method) = method.implementation!!.instructions.mapNotNull {
                    (it as? ReferenceInstruction)?.reference as? MethodReference
                }
                val handing = family.methods.filter { method ->
                    resolverShaped(method) && calls(method).any { it.definingClass == filter.definingClass && it.name == filter.name }
                }
                // 591's resolver calls the lookup reading activityInfo; 589's calls a wrapper around it.
                fun lookupReads(callee: MethodReference, depth: Int): String? {
                    if (callee.definingClass !in tree) return null
                    val body = mutableClassDefBy(callee.definingClass).methods.firstOrNull {
                        it.name == callee.name && it.parameterTypes.map { type -> type.toString() } == callee.parameterTypes.map { type -> type.toString() }
                    }?.takeIf { it.implementation != null } ?: return null
                    val read = body.implementation!!.instructions.mapNotNull {
                        ((it as? ReferenceInstruction)?.reference as? FieldReference)?.takeIf { field -> field.definingClass == "Landroid/content/pm/ResolveInfo;" }?.name
                    }
                    return read.firstOrNull { it == "activityInfo" || it == "serviceInfo" }
                        ?: if (depth > 0) calls(body).firstNotNullOfOrNull { lookupReads(it, depth - 1) } else null
                }
                val activities = handing.single { method -> calls(method).any { lookupReads(it, 1) == "activityInfo" } }
                val services = handing.single { it !== activities }
                val expected = tree.flatMap { type -> mutableClassDefBy(type).methods.filter { it.name == activities.name && resolverShaped(it) } }
                assertTrue("$where: only ${expected.size} scopes resolve activities", expected.size >= 6)
                val stock = expected.associate { it.definingClass to it.implementation!!.instructions.toList() }
                val serviceStock = services.implementation!!.instructions.toList()
                val filterStock = filter.implementation!!.instructions.toList()

                // In the patch's order: the handoff at the refusal, then the pick in every resolver.
                val (at, _) = filter.familyScopeRefusal()
                filter.handOffDroppedFamilyLinks()
                val resolvers = scopeActivityResolvers(filter)
                assertEquals("$where: the resolvers found", expected.map { "${it.definingClass}->${it.name}" }.toSet(),
                    resolvers.map { "${it.definingClass}->${it.name}" }.toSet())
                resolvers.forEach { it.pickInstagramApp() }

                for (method in resolvers) {
                    val before = stock.getValue(method.definingClass)
                    val owner = "$where ${method.definingClass}"
                    val landings = before.mapNotNull { (it as? BuilderOffsetInstruction)?.target?.location?.index }
                    assertFalse("$owner: something branches onto the resolver's first instruction", 0 in landings)
                    assertTrue("$owner: the resolver dispatches on a switch", before.none {
                        it.opcode == Opcode.PACKED_SWITCH || it.opcode == Opcode.SPARSE_SWITCH
                    })
                    val self = method.implementation!!.registerCount - 4
                    val body = method.implementation!!.instructions.toList()
                    val call = body[0]
                    assertEquals(owner, Opcode.INVOKE_STATIC, call.opcode)
                    assertEquals(owner, INSTAGRAM_APP_PICK, (call as ReferenceInstruction).reference.toString())
                    assertEquals("$owner: the context", self + 1, (call as FiveRegisterInstruction).registerC)
                    assertEquals("$owner: the intent", self + 2, call.registerD)
                    assertEquals(owner, Opcode.MOVE_RESULT_OBJECT, body[1].opcode)
                    assertEquals(owner, 0, (body[1] as OneRegisterInstruction).registerA)
                    assertEquals(owner, Opcode.IF_EQZ, body[2].opcode)
                    assertEquals(owner, 0, (body[2] as OneRegisterInstruction).registerA)
                    assertEquals("$owner: a null answer runs the resolver from its own first instruction", 4,
                        (body[2] as BuilderOffsetInstruction).target.location.index)
                    assertEquals(owner, Opcode.RETURN_OBJECT, body[3].opcode)
                    assertEquals(owner, 0, (body[3] as OneRegisterInstruction).registerA)
                    assertEquals("$owner: the resolver stays as it was", before.filter { it.opcode != Opcode.NOP }.map { kind(it.opcode) },
                        body.drop(4).filter { it.opcode != Opcode.NOP }.map { kind(it.opcode) })
                }
                assertEquals("$where: the family's service resolver asked", serviceStock.map { it.opcode },
                    services.implementation!!.instructions.map { it.opcode })
                val filterBody = filter.implementation!!.instructions.toList()
                assertEquals("$where: the filter took more than the handoff", filterStock.size + 2, filterBody.size)
                assertEquals("$where: the handoff still asks at the refusal", FAMILY_LINK_HANDOFF,
                    (filterBody[at] as ReferenceInstruction).reference.toString())
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `a filter the pick can't be placed in is refused with the reason`() {
        val noLocals = filter("return-object p2", registers = 5)
        assertTrue(assertThrows(PatchException::class.java) { noLocals.pickInstagramApp() }.message!!.contains("local register"))
        val high = filter("return-object p2", registers = 20)
        assertTrue(assertThrows(PatchException::class.java) { high.pickInstagramApp() }.message!!.contains("can't name"))
    }

    @Test
    fun `a static filter hands over its first two parameters`() {
        val method = filter("return-object p1", static = true)
        method.pickInstagramApp()
        val call = method.implementation!!.instructions.first() as FiveRegisterInstruction
        assertEquals(listOf(2, 3), listOf(call.registerC, call.registerD))
    }

    /** A goto the insert pushed out of reach is widened; it's still the same goto. */
    private fun kind(opcode: Opcode) = if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode

    /** A private filter shaped like Facebook's, one local unless [registers] says otherwise, with [code] as its body. */
    private fun filter(code: String, registers: Int = 6, static: Boolean = false): MutableMethod = MutableMethod(
        ImmutableMethod(
            "Lfixture/Scope;",
            "A00",
            listOf("Landroid/content/Context;", "Landroid/content/Intent;", "Ljava/lang/String;", "Ljava/util/List;")
                .map { ImmutableMethodParameter(it, null, null) },
            "Landroid/content/Intent;",
            AccessFlags.PRIVATE.value or (if (static) AccessFlags.STATIC.value else 0),
            null,
            null,
            ImmutableMethodImplementation(registers, emptyList(), null, null),
        ),
    ).apply { addInstructions(0, code) }
}
