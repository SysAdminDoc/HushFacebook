/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The Home feed's Reels shelf on each declared Facebook build (#531): the shelf's builder, known by
 * its scroll trace, takes one card size of two floats, and one lambda makes it from the screen's
 * width. That width, turned into dp by a static (Context, float) helper, goes to the extension with
 * the same Context right after the helper answers, and Facebook's math goes on from the extension's
 * answer: 12 dp of padding and the gaps off, divided by the cards across, each 16 by 9 tall. The
 * rest of the lambda stays as Facebook wrote it. The test names no obfuscated class.
 */
class ReelsShelfCardsFixtureTest {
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

    private companion object {
        /** The build whose card size maker asks a static of another class for the card's height. */
        const val HEIGHT_FROM_A_STATIC = "-591."
    }

    @Test
    fun `the extension answers the shelf's width from a public static of the same shape`() {
        val method = ExtensionDex.classDef(SHELF_WIDTH.substringBefore("->")).methods.single { it.name == "shelfWidth" }
        assertEquals(SHELF_WIDTH.substringAfter("->"), "${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}")
        assertTrue("shelfWidth is public and static",
            AccessFlags.STATIC.isSet(method.accessFlags) && AccessFlags.PUBLIC.isSet(method.accessFlags))
    }

    @Test
    fun `each declared build's Reels shelf sizes its cards from the extension's width`() = bundles { bundle ->
        val builders = FixtureDex.classesHolding(bundle, REELS_SHELF_TRACE)
        val shelfBuilders = builders.flatMap { c -> c.methods.filter { holdsString(it, REELS_SHELF_TRACE) } }
        val parameters = shelfBuilders.flatMap { method -> shelfBuilderTypes(method) }.toSet()
        val cardSizes = FixtureDex.classes(bundle, parameters).values.filter(::isCardSize)
        // Probed on 589 (2026-12-09): LX/05t0;->A08 takes LX/05t8;, its A01 the width and A00 the height in dp.
        // 591's phone builds take it the same way (LX/05z2;->A09 taking LX/08oQ;, read 2026-12-22). Both Android 9
        // builds' renderers build the shelf themselves and cast the size out of their state.
        assertEquals("${bundle.name}: card size types the shelf builder takes", 1, cardSizes.size)
        assertEquals("${bundle.name}: the shelf builder takes the size as a parameter",
            !bundle.name.contains("-minapi"),
            shelfBuilders.any { method -> method.parameterTypes.any { it.toString() == cardSizes.single().type } })
        val cardSize = cardSizes.single().type
        val makers = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            if (dex.typeSection.none { it == cardSize }) return@forEach
            dex.classes.filter { owner -> owner.methods.any { makesCardSize(it, cardSize) } }.mapTo(makers) { ImmutableClassDef.of(it) }
        }
        val making = makers.flatMap { it.methods }.filter { makesCardSize(it, cardSize) }
        val statics = FixtureDex.classes(bundle, making.flatMap(::cardHeightAsks).map { it.definingClass }.toSet()).values
        val context = PatchContexts.of((builders + cardSizes + makers + statics).distinctBy { it.type })
        val site = reelsShelfWidthSite()
        val where = "${bundle.name}: ${site.method.definingClass}->${site.method.name}"
        val code = site.method.implementation!!.instructions.toList()

        val helper = code[site.resultIndex - 1]
        val helperReference = (helper as ReferenceInstruction).reference as MethodReference
        assertEquals("$where: the width helper takes a Context and a float", listOf("Landroid/content/Context;", "F"),
            helperReference.parameterTypes.map(CharSequence::toString))
        assertEquals("$where: the helper gets the Context the hook passes", site.context, (helper as FiveRegisterInstruction).registerC)
        val next = code[site.resultIndex + 1]
        assertEquals("$where: Facebook turns the width into a float next", Opcode.INT_TO_FLOAT, next.opcode)
        assertEquals("$where: from the helper's answer", site.width, (next as TwoRegisterInstruction).registerB)
        fun Method.sizesTallCards() = implementation!!.instructions.any {
            it.opcode == Opcode.CONST_HIGH16 && (it as NarrowLiteralInstruction).narrowLiteral == java.lang.Float.floatToIntBits(0.5625f)
        }
        val inStatic = !makesCardSize(site.method, cardSize)
        assertEquals("$where: the width call is in a static the maker asks", bundle.name.contains(HEIGHT_FROM_A_STATIC), inStatic)
        if (inStatic) {
            // Everything that asks the static sizes these cards, so the hook reaches nothing else.
            val helperName = "${site.method.definingClass}->${site.method.name}(${site.method.parameterTypes.joinToString("")})F"
            val askers = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == site.method.definingClass } }) { method ->
                method.implementation?.instructions?.any { (it as? ReferenceInstruction)?.reference?.toString() == helperName } == true
            }
            assertEquals("$where: the methods asking it", 2, askers.size)
            assertTrue("$where: the maker isn't one of them", askers.any { makesCardSize(it, cardSize) })
            assertTrue("$where: one of them sizes something else than 16 by 9 cards", askers.all { it.sizesTallCards() })
        } else {
            assertTrue("$where: each card is 16 by 9", site.method.sizesTallCards())
        }
        assertTrue("$where: 12 dp of padding comes off", code.any {
            it.opcode == Opcode.CONST_HIGH16 && (it as NarrowLiteralInstruction).narrowLiteral == java.lang.Float.floatToIntBits(12f)
        })

        hookReelsShelfCards(site)
        val body = context.mutableClassDefBy(site.method.definingClass).methods
            .single { it.name == site.method.name && it.parameterTypes == site.method.parameterTypes }
            .implementation!!.instructions.toList()
        assertEquals("$where: two instructions added", code.size + 2, body.size)
        val ask = body[site.resultIndex + 1]
        assertEquals("$where: the ask", SHELF_WIDTH, (ask as ReferenceInstruction).reference.toString())
        val asked = ask as FiveRegisterInstruction
        assertEquals("$where: the ask gets the Context and the width", listOf(2, site.context, site.width),
            listOf(asked.registerCount, asked.registerC, asked.registerD))
        val answer = body[site.resultIndex + 2]
        assertEquals("$where: the answer replaces the width", Opcode.MOVE_RESULT, answer.opcode)
        assertEquals("$where: in the width's register", site.width, (answer as OneRegisterInstruction).registerA)
        val jumps = setOf(Opcode.GOTO_16, Opcode.GOTO_32)
        for (index in code.indices) {
            val before = code[index].opcode.let { if (it in jumps) Opcode.GOTO else it }
            val after = body[if (index > site.resultIndex) index + 2 else index].opcode.let { if (it in jumps) Opcode.GOTO else it }
            assertEquals("$where: instruction $index", before, after)
        }
    }
}
