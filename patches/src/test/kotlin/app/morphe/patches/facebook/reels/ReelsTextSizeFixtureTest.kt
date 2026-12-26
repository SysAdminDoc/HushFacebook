/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Clean up Reels' Text size on the Reels tab hook (#649) on every Facebook build the bundle
 * declares: one method holds the Reels tab's themed context string and returns a final, method-free
 * ContextThemeWrapper subclass. After the patch that class has a public getResources() that hands
 * ContextThemeWrapper's answer and the context itself to the extension and returns what comes back.
 * Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ReelsTextSizeFixtureTest {
    private fun Method.body(): List<Instruction> = implementation?.instructions?.toList() ?: emptyList()

    private fun Instruction.called() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun MethodReference.described() =
        "$definingClass->$name(${parameterTypes.joinToString("") { it.toString() }})$returnType"

    private fun isGetResources(method: Method) = method.name == "getResources" && method.parameterTypes.isEmpty()

    @Test
    fun `each declared build gives the Reels tab's themed context resources through the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val owners = FixtureDex.classesHolding(bundle, REELS_THEMED_CONTEXT).filter { !it.type.startsWith(EXTENSION_PACKAGE) }
                val makers = reelsThemedContextMakers(owners)
                assertTrue("$name: nothing holds \"$REELS_THEMED_CONTEXT\"", makers.isNotEmpty())
                val themedType = makers.map { it.returnType }.distinct().singleOrNull()
                assertNotNull("$name: the methods holding \"$REELS_THEMED_CONTEXT\" return ${makers.map { it.returnType }}", themedType)
                val themed = FixtureDex.classes(bundle, setOf(themedType!!))[themedType]
                assertNotNull("$name: no $themedType", themed)
                themed!!

                // Positive controls: the stock class is the bare final ContextThemeWrapper subclass.
                assertEquals("$name: $themedType's superclass", CONTEXT_THEME_WRAPPER, themed.superclass)
                assertTrue("$name: $themedType isn't final", AccessFlags.FINAL.isSet(themed.accessFlags))
                assertTrue("$name: $themedType already has a getResources()", themed.methods.none(::isGetResources))
                assertNull("$name: $themedType refused", themedContextRefusal(themed))
                val stockMethods = themed.methods.map { "${it.name}${it.parameterTypes}${it.returnType}" }.sorted()

                val context = PatchContexts.of((owners + themed + ExtensionDex.classDef(REELS_TEXT_SIZE)).distinctBy { it.type })
                scaleReelsText()
                val patchedClass = context.mutableClassDefBy(themedType)
                val added = patchedClass.methods.filter(::isGetResources)
                assertEquals("$name: getResources() methods after the patch", 1, added.size)
                val getResources = added.single()
                assertEquals("$name: the rest of $themedType is Facebook's", stockMethods,
                    patchedClass.methods.filterNot(::isGetResources).map { "${it.name}${it.parameterTypes}${it.returnType}" }.sorted())
                assertEquals("Landroid/content/res/Resources;", getResources.returnType)
                assertTrue("$name: getResources() isn't public", AccessFlags.PUBLIC.isSet(getResources.accessFlags))
                assertTrue("$name: getResources() is static", !AccessFlags.STATIC.isSet(getResources.accessFlags))

                val body = getResources.body()
                assertEquals("$name: getResources()",
                    listOf(Opcode.INVOKE_SUPER, Opcode.MOVE_RESULT_OBJECT, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT),
                    body.map { it.opcode })
                val registers = getResources.implementation!!.registerCount
                val self = registers - 1
                val asked = body[0] as FiveRegisterInstruction
                assertEquals("$CONTEXT_THEME_WRAPPER->getResources()Landroid/content/res/Resources;", body[0].called()!!.described())
                assertEquals("$name: invoke-super's this", listOf(self), listOf(asked.registerC).take(asked.registerCount))
                val facebook = (body[1] as OneRegisterInstruction).registerA
                val hook = body[2] as FiveRegisterInstruction
                assertEquals(REELS_RESOURCES, body[2].called()!!.described())
                assertEquals("$name: the extension gets the context and Facebook's resources",
                    listOf(self, facebook), listOf(hook.registerC, hook.registerD).take(hook.registerCount))
                val answer = (body[3] as OneRegisterInstruction).registerA
                assertEquals("$name: the extension's answer is returned", answer, (body[4] as OneRegisterInstruction).registerA)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private fun Instruction.made() = ((this as? ReferenceInstruction)?.reference as? TypeReference)?.type
        ?.takeIf { opcode == Opcode.NEW_INSTANCE }

    /**
     * #721: the Reels tab's context made without the holder, while Facebook's flag skips it, is a
     * plain ContextThemeWrapper the holder's getResources() never reaches. After the patch every one
     * the context method and its Context callees make is the extension's, built on the same base
     * context and theme, and none of Facebook's plain ones is left.
     */
    @Test
    fun `each declared build makes the Reels tab's context without the holder through the extension`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val owners = FixtureDex.classesHolding(bundle, REELS_CONTEXT_UNSET).filter { !it.type.startsWith(EXTENSION_PACKAGE) }
                val anchors = owners.flatMap { it.methods }.filter { app.morphe.patches.facebook.feed.holdsString(it, REELS_CONTEXT_UNSET) }
                assertEquals("$name: methods holding \"$REELS_CONTEXT_UNSET\"", 1, anchors.size)
                val calleeTypes = anchors.single().body().mapNotNull { it.called() }
                    .filter { it.returnType == "Landroid/content/Context;" && !it.definingClass.startsWith("Landroid/") }
                    .map { it.definingClass }.toSet()
                val callees = FixtureDex.classes(bundle, calleeTypes).values.toList()
                val classes = (owners + callees).distinctBy { it.type }
                val makers = reelsContextMakers(anchors) { type -> classes.firstOrNull { it.type == type } }
                val stock = makers.sumOf { plainReelsContexts(it).size }
                // Positive control, probed 2026-12-25: two on each build, one for each theme.
                assertEquals("$name: plain contexts Facebook makes for the Reels tab", 2, stock)

                val context = PatchContexts.of((classes + ExtensionDex.classDef(REELS_THEMED_WRAPPER) +
                    ExtensionDex.classDef(REELS_TEXT_SIZE)).distinctBy { it.type })
                assertEquals("$name: contexts swapped", 2, themePlainReelsContexts())
                for (maker in makers) {
                    val patched = context.mutableClassDefBy(maker.definingClass).methods.single {
                        it.name == maker.name && it.returnType == maker.returnType &&
                            it.parameterTypes.map(CharSequence::toString) == maker.parameterTypes.map(CharSequence::toString)
                    }
                    val code = patched.body()
                    assertTrue("$name: ${maker.definingClass}->${maker.name} still makes a plain context",
                        code.none { it.made() == CONTEXT_THEME_WRAPPER })
                    val built = code.mapNotNull { it.called() }.filter { it.definingClass == REELS_THEMED_WRAPPER }
                    assertEquals("$name: ${maker.definingClass}->${maker.name} makes and builds as many",
                        code.count { it.made() == REELS_THEMED_WRAPPER }, built.size)
                    built.forEach { assertEquals("$REELS_THEMED_WRAPPER->$CONTEXT_THEME_WRAPPER_INIT", it.described()) }
                    assertEquals("$name: Facebook's other calls in ${maker.name}",
                        maker.body().mapNotNull { it.called() }.filterNot { it.definingClass == CONTEXT_THEME_WRAPPER }.map { it.described() },
                        code.mapNotNull { it.called() }.filterNot { it.definingClass == REELS_THEMED_WRAPPER }.map { it.described() })
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /** The extension's context is a public ContextThemeWrapper with the constructor the patch calls and its own getResources(). */
    @Test
    fun `the extension has the Reels tab's own themed context`() {
        val wrapper = ExtensionDex.classDef(REELS_THEMED_WRAPPER)
        assertEquals(CONTEXT_THEME_WRAPPER, wrapper.superclass)
        assertTrue(AccessFlags.PUBLIC.isSet(wrapper.accessFlags))
        val init = wrapper.methods.singleOrNull { "${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == CONTEXT_THEME_WRAPPER_INIT }
        assertNotNull("$REELS_THEMED_WRAPPER has no $CONTEXT_THEME_WRAPPER_INIT", init)
        assertTrue(AccessFlags.PUBLIC.isSet(init!!.accessFlags))
        assertTrue("$REELS_THEMED_WRAPPER has no getResources()", wrapper.methods.any {
            isGetResources(it) && it.implementation != null && !AccessFlags.STATIC.isSet(it.accessFlags)
        })
    }

    /** The extension has the method the hook calls, public and static, so the call resolves at run time. */
    @Test
    fun `the extension answers the hook`() {
        val extension = ExtensionDex.classDef(REELS_TEXT_SIZE)
        val method = extension.methods.singleOrNull { it.name == "resources" &&
            "${extension.type}->${it.name}(${it.parameterTypes.joinToString("") { p -> p.toString() }})${it.returnType}" == REELS_RESOURCES }
        assertNotNull("$REELS_TEXT_SIZE has no $REELS_RESOURCES", method)
        assertTrue(AccessFlags.PUBLIC.isSet(method!!.accessFlags) && AccessFlags.STATIC.isSet(method.accessFlags))
        assertTrue(AccessFlags.PUBLIC.isSet(extension.accessFlags))
    }

    private fun classOf(flags: Int, superclass: String, vararg methods: String): ClassDef = ImmutableClassDef(
        "LX/themed;", flags, superclass, null, null, null, emptyList(),
        methods.map {
            ImmutableMethod("LX/themed;", it, emptyList<ImmutableMethodParameter>(), "Landroid/content/res/Resources;",
                AccessFlags.PUBLIC.value, null, null, null)
        },
    )

    /** The class has to be a bare final ContextThemeWrapper subclass, or the patch refuses. */
    @Test
    fun `a context the hook can't override safely is refused`() {
        val final = AccessFlags.PUBLIC.value or AccessFlags.FINAL.value
        assertNull(themedContextRefusal(classOf(final, CONTEXT_THEME_WRAPPER)))
        assertNull(themedContextRefusal(classOf(final, CONTEXT_THEME_WRAPPER, "getAssets")))
        assertNotNull(themedContextRefusal(classOf(AccessFlags.PUBLIC.value, CONTEXT_THEME_WRAPPER)))
        assertNotNull(themedContextRefusal(classOf(final, "Landroid/content/ContextWrapper;")))
        assertNotNull(themedContextRefusal(classOf(final, "LX/otherThemed;")))
        assertNotNull(themedContextRefusal(classOf(final, CONTEXT_THEME_WRAPPER, "getResources")))
    }
}
