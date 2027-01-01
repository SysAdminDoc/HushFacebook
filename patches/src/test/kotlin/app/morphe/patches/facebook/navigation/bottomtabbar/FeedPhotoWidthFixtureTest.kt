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
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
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
 * fills goes to the extension first thing, into its own register, then the narrowest aspect with
 * it, and the rest of the method stays as Facebook wrote it. The test names no obfuscated class.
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
    fun `the extension answers the photo's width and aspect from public statics of the same shape`() {
        for (call in listOf(PHOTO_WIDTH, PHOTO_ASPECT)) {
            val name = call.substringAfter("->").substringBefore("(")
            val method = ExtensionDex.classDef(call.substringBefore("->")).methods.single { it.name == name }
            assertEquals(call.substringAfter("->"), "${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}")
            assertTrue("$name is public and static",
                AccessFlags.STATIC.isSet(method.accessFlags) && AccessFlags.PUBLIC.isSet(method.accessFlags))
        }
    }

    /** Center the feed knows Facebook's page screens by class name (#531: a Page on the upright one stayed wide). */
    @Test
    fun `each declared build has the page screens whose lists are centered`() = bundles { bundle ->
        val page = "Lcom/facebook/katana/immersiveactivity/ImmersiveActivity;"
        val others = setOf("ImmersivePortraitActivity", "ImmersiveDeeplinkingActivity").map { page.replace("ImmersiveActivity", it) }
        val classes = FixtureDex.classes(bundle, others.toSet() + page)
        assertEquals("${bundle.name}: its page screens", others.toSet() + page, classes.keys)
        for (other in others) assertEquals("${bundle.name}: $other is a page screen", page, classes.getValue(other).superclass)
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
        // The narrowest aspect is what a tall photo's own aspect is held to, through Math.max(F, F).
        assertTrue("$where: the narrowest aspect is a floor on the photo's own", code.any {
            it.opcode == Opcode.INVOKE_STATIC && (it as ReferenceInstruction).reference.toString() == "Ljava/lang/Math;->max(FF)F" &&
                (it as FiveRegisterInstruction).registerD == width - 1
        })

        hookFeedPhotoWidth(site)
        val body = context.mutableClassDefBy(site.method.definingClass).methods
            .single { it.name == site.method.name && it.parameterTypes == site.method.parameterTypes }
            .implementation!!.instructions.toList()
        assertEquals("$where: four instructions added", code.size + 4, body.size)
        val ask = body[0]
        assertEquals("$where: the ask's form", Opcode.INVOKE_STATIC_RANGE, ask.opcode)
        assertEquals("$where: the ask", PHOTO_WIDTH, (ask as ReferenceInstruction).reference.toString())
        assertEquals("$where: the ask reads the width", listOf(width, 1),
            listOf((ask as RegisterRangeInstruction).startRegister, ask.registerCount))
        val answer = body[1]
        assertEquals("$where: the answer's form", Opcode.MOVE_RESULT, answer.opcode)
        assertEquals("$where: the answer replaces the width", width, (answer as OneRegisterInstruction).registerA)
        val askAspect = body[2]
        assertEquals("$where: the aspect ask's form", Opcode.INVOKE_STATIC_RANGE, askAspect.opcode)
        assertEquals("$where: the aspect ask", PHOTO_ASPECT, (askAspect as ReferenceInstruction).reference.toString())
        assertEquals("$where: it reads the aspect, the new width and the photo's size", listOf(width - 1, 4),
            listOf((askAspect as RegisterRangeInstruction).startRegister, askAspect.registerCount))
        val aspectAnswer = body[3]
        assertEquals("$where: the aspect answer's form", Opcode.MOVE_RESULT, aspectAnswer.opcode)
        assertEquals("$where: it replaces the aspect", width - 1, (aspectAnswer as OneRegisterInstruction).registerA)
        val jumps = setOf(Opcode.GOTO_16, Opcode.GOTO_32)
        for (index in code.indices) {
            val before = code[index].opcode.let { if (it in jumps) Opcode.GOTO else it }
            val after = body[index + 4].opcode.let { if (it in jumps) Opcode.GOTO else it }
            assertEquals("$where: instruction $index", before, after)
        }
    }
}
