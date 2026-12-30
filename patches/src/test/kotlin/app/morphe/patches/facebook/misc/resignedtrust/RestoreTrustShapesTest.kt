/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.resignedtrust

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.misc.settings.settingsPatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import app.morphe.patches.facebook.misc.externalbrowser.openLinksExternallyPatch

/**
 * The code every build puts at the top of the signers method, on methods shaped like the builds'
 * one and on the shapes a later build could give it.
 */
class RestoreTrustShapesTest {
    private val originalSigners = "Lapp/morphe/extension/facebook/misc/FacebookSignature;->" +
        "originalSigners(Landroid/content/pm/PackageInfo;)Ljava/util/List;"

    /** The signers method: an instance method taking nothing, like `A00()` on both builds. */
    private fun signersMethod(registers: Int): MutableMethod = MutableMethod(
        ImmutableMethod(
            "Lfixture/Trust;",
            "signers",
            emptyList(),
            "Lfixture/Signers;",
            AccessFlags.PUBLIC.value or AccessFlags.FINAL.value,
            null,
            null,
            ImmutableMethodImplementation(registers, emptyList(), null, null),
        ),
    ).apply { addInstructions(0, "const/4 v0, 0x0\nreturn-object v0") }

    private fun MutableMethod.body(): List<Instruction> = implementation!!.instructions.toList()

    /** The index a branch at [index] lands on. */
    private fun MutableMethod.target(index: Int): Int {
        val body = body()
        var address = 0
        val addresses = body.map { instruction -> address.also { address += instruction.codeUnits } }
        return addresses.indexOf(addresses[index] + (body[index] as OffsetInstruction).codeOffset)
    }

    private val Instruction.reference get() = (this as ReferenceInstruction).reference

    /** Both builds give the method six registers: five locals and `this` in v5. */
    @Test
    fun `the answer is read through a copy of this and Facebook's path is kept`() {
        val method = signersMethod(6)
        method.answerOriginalSigners("packageInfo", "Lfixture/Signers;")
        val body = method.body()

        assertEquals(Opcode.MOVE_OBJECT_FROM16, body[0].opcode)
        assertEquals(0, (body[0] as TwoRegisterInstruction).registerA)
        assertEquals("this", 5, (body[0] as TwoRegisterInstruction).registerB)
        assertEquals(Opcode.IGET_OBJECT, body[1].opcode)
        assertEquals(0, (body[1] as TwoRegisterInstruction).registerB)
        assertEquals("packageInfo", (body[1].reference as FieldReference).name)
        assertEquals(originalSigners, (body[2].reference as MethodReference).toString())
        assertEquals(Opcode.IF_EQZ, body[4].opcode)
        assertEquals("null runs Facebook's own code", 9, method.target(4))
        assertEquals(Opcode.RETURN_OBJECT, body[8].opcode)
        assertEquals(Opcode.CONST_4, body[9].opcode)
    }

    /**
     * `iget-object` takes 4-bit registers. Read straight from `p0`, a method with twenty registers
     * has `this` in v19, which the instruction can't name. The patcher's smali compiler left the
     * read out without a word, so the injected call read a v0 nothing had written, which ART
     * rejects when it verifies the class.
     */
    @Test
    fun `a method whose this sits above v15 still gets the answer`() {
        val method = signersMethod(20)
        method.answerOriginalSigners("packageInfo", "Lfixture/Signers;")
        val body = method.body()
        assertEquals(Opcode.MOVE_OBJECT_FROM16, body[0].opcode)
        assertEquals(19, (body[0] as TwoRegisterInstruction).registerB)
        assertEquals(Opcode.IGET_OBJECT, body[1].opcode)
        assertEquals(0, (body[1] as TwoRegisterInstruction).registerB)
    }

    /**
     * v0 to v2 are borrowed. With fewer than three locals one of them is `this`, which the
     * injection overwrites before Facebook's own code reads it. The hidden patch turns the refusal
     * into a patch log warning.
     */
    @Test
    fun `a method with fewer than three locals is refused`() {
        for (registers in 1..3) {
            assertThrows("$registers registers", PatchException::class.java) {
                signersMethod(registers).answerOriginalSigners("packageInfo", "Lfixture/Signers;")
            }
        }
    }

    /**
     * A re-signed build left without Restore screens dropped a Marketplace listing tapped in the
     * feed, as Facebook didn't trust its own package (#676). The reader's answer for this app is
     * part of every build: no name to deselect it by, and the settings patch every other patch
     * needs depends on it.
     */
    @Test
    fun `every build answers its own signers whatever is picked`() {
        assertNull("a named patch can be deselected", ownSignersPatch.name)
        assertTrue(settingsPatch.dependencies.any { it === ownSignersPatch })
    }

    /**
     * Facebook's `<queries>` names Instagram and Threads by package only, so Android hid a copy of
     * Instagram under another package and `Instagram links open in` never listed it (#679, the S22's
     * package table on 591). Both patches that hand Instagram links to the pick ask about the apps
     * that take instagram.com links, in the queries Facebook already has, once per host.
     */
    @Test
    fun `facebook asks android about every app that takes instagram links`() {
        val document = manifest(
            """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.facebook.katana">
                <queries><package android:name="com.instagram.android"/></queries>
                <application/>
            </manifest>
            """,
        )
        askAboutInstagramLinkApps(document)
        askAboutInstagramLinkApps(document)

        assertEquals(1, document.getElementsByTagName("queries").length)
        val intents = document.getElementsByTagName("intent").let { list -> (0 until list.length).map { list.item(it) as Element } }
        assertEquals(listOf("https://instagram.com", "https://www.instagram.com"), intents.map { intent ->
            assertEquals("android.intent.action.VIEW", (intent.getElementsByTagName("action").item(0) as Element).getAttribute("android:name"))
            val data = intent.getElementsByTagName("data")
            assertEquals("a query intent carries one data element", 1, data.length)
            (data.item(0) as Element).let { it.getAttribute("android:scheme") + "://" + it.getAttribute("android:host") }
        })
        assertEquals("com.instagram.android", (document.getElementsByTagName("package").item(0) as Element).getAttribute("android:name"))

        val bare = manifest("""<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application/></manifest>""")
        askAboutInstagramLinkApps(bare)
        val queries = bare.getElementsByTagName("queries").item(0) as Element
        assertEquals("a new queries element goes before the application", "application", (queries.nextSibling as Element).tagName)
        assertEquals(2, queries.getElementsByTagName("intent").length)

        assertTrue(restoreTrustPatch.dependencies.any { it === instagramLinkAppsPatch })
        assertTrue(openLinksExternallyPatch.dependencies.any { it === instagramLinkAppsPatch })
    }

    private fun manifest(text: String): Document =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(StringReader(text.trimIndent())))
}
