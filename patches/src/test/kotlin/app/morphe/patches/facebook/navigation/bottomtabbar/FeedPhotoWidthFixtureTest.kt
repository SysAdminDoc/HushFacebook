/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A feed photo's box on each declared Facebook build (#531): one method takes the insets, the
 * narrowest aspect, the width to fill and the photo's own width and height, and answers the box,
 * a class of two ints, for a method of its class that takes the post's GraphQLMedia. The width it
 * fills goes to the extension first thing, into its own register, and the rest of the method stays
 * as Facebook wrote it. The test names no obfuscated class.
 */
class FeedPhotoWidthFixtureTest {
    private fun bundles(check: (File) -> Unit) {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                check(bundle)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `the extension answers the photo's width from a public static of the same shape`() {
        val method = ExtensionDex.classDef(PHOTO_WIDTH.substringBefore("->")).methods.single { it.name == "photoWidth" }
        assertEquals(PHOTO_WIDTH.substringAfter("->"), "${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}")
        assertTrue("photoWidth is public and static",
            AccessFlags.STATIC.isSet(method.accessFlags) && AccessFlags.PUBLIC.isSet(method.accessFlags))
    }

    @Test
    fun `each declared build's feed photo box is worked out from the extension's width`() = bundles { bundle ->
        // Read on 589 and 591, arm64, armeabi-v7a and Android 9 (2026-12-25): 591's LX/044N;->A00
        // answering LX/044S;, 589's LX/03y0;->A00 answering LX/03y7;, the only methods of that shape.
        val candidates = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == GRAPHQL_MEDIA } },
            ::takesPhotoSizerParameters)
        assertEquals("${bundle.name}: methods of the sizer's shape", 1, candidates.size)
        val sizer = candidates.single()
        val classes = FixtureDex.classes(bundle, setOf(sizer.definingClass, sizer.returnType)).values
        assertTrue("${bundle.name}: the box is two ints", isPhotoBox(classes.single { it.type == sizer.returnType }))
        val context = PatchContexts.of(classes)
        val site = feedPhotoSizer()
        val where = "${bundle.name}: ${site.method.definingClass}->${site.method.name}"
        assertEquals("$where: the sizer found", sizer.definingClass + sizer.name, site.method.definingClass + site.method.name)

        val code = site.method.implementation!!.instructions.toList()
        val registers = site.method.implementation!!.registerCount
        // p0 the sizer, p1 the insets, p2 the narrowest aspect, p3 the width, p4 and p5 the photo's size.
        val width = registers - 6 + 3
        val first = code.first()
        assertEquals("$where: it starts by asking whether the photo is wider than tall", Opcode.IF_LE, first.opcode)
        assertEquals("$where: from the photo's width and height", listOf(width + 1, width + 2),
            listOf((first as TwoRegisterInstruction).registerA, first.registerB))
        assertTrue("$where: the width is read", code.any { it.opcode == Opcode.INT_TO_FLOAT && (it as TwoRegisterInstruction).registerB == width })

        hookFeedPhotoWidth(site)
        val body = context.mutableClassDefBy(site.method.definingClass).methods
            .single { it.name == site.method.name && it.parameterTypes == site.method.parameterTypes }
            .implementation!!.instructions.toList()
        assertEquals("$where: two instructions added", code.size + 2, body.size)
        val ask = body[0]
        assertEquals("$where: the ask's form", Opcode.INVOKE_STATIC_RANGE, ask.opcode)
        assertEquals("$where: the ask", PHOTO_WIDTH, (ask as ReferenceInstruction).reference.toString())
        assertEquals("$where: the ask reads the width", listOf(width, 1),
            listOf((ask as RegisterRangeInstruction).startRegister, ask.registerCount))
        val answer = body[1]
        assertEquals("$where: the answer's form", Opcode.MOVE_RESULT, answer.opcode)
        assertEquals("$where: the answer replaces the width", width, (answer as OneRegisterInstruction).registerA)
        val jumps = setOf(Opcode.GOTO_16, Opcode.GOTO_32)
        for (index in code.indices) {
            val before = code[index].opcode.let { if (it in jumps) Opcode.GOTO else it }
            val after = body[index + 2].opcode.let { if (it in jumps) Opcode.GOTO else it }
            assertEquals("$where: instruction $index", before, after)
        }
    }
}
