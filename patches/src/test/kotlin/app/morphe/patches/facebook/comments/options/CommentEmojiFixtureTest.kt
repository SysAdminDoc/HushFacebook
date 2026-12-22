/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.options

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.shared.redexOriginalName
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Plain emoji in comments and Hide stickers in comments (#624) on every declared build: the comment
 * box's drawer opener hands the extension the comment box first thing, the drawer's stickers' page
 * flag takes the extension's answer, and the stickers' page hands the extension its frame before
 * answering it. Read from 588 (2026-11-28); only the opener's per-build pin names obfuscated members.
 */
class CommentEmojiFixtureTest {
    private val versions = Fixtures.versions()

    /** Each fixture's opener, where its hook goes, the register the box is read into, and the box's field. */
    private val openerSites = mapOf(
        "facebook-589.0.0.103.55-arm64-v8a.apkm" to "LX/09xA;->Bl3@430/v0, box LX/08I7;->A05:Landroid/view/View;",
        "facebook-589.0.0.103.55-armeabi-v7a.apkm" to "LX/09xA;->Bl3@430/v0, box LX/08I7;->A05:Landroid/view/View;",
        "facebook-589.0.0.103.55-arm64-v8a-minapi28-storeless.apkm" to "LX/09yc;->BlE@430/v0, box LX/08Ja;->A05:Landroid/view/View;",
        // 590 read 2026-12-13, armv7 the same as arm64.
        "facebook-591.1.0.61.56-arm64-v8a.apkm" to "LX/08nE;->A00@5/v0, box LX/08nE;->A08:Landroid/view/View;",
        "facebook-591.1.0.61.56-armeabi-v7a.apkm" to "LX/08nE;->A00@5/v0, box LX/08nE;->A08:Landroid/view/View;",
        "facebook-591.1.0.61.56-arm64-v8a-minapi28-storeless.apkm" to "LX/094r;->A00@5/v0, box LX/094r;->A08:Landroid/view/View;",
    )

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()
    private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference?.toString()

    /** [this] as opcodes, without the nop the dex writer puts before a payload and with a widened goto read as a goto. */
    private fun List<Instruction>.unpadded() =
        filterIndexed { i, it -> it.opcode != Opcode.NOP || getOrNull(i + 1)?.opcode?.format?.isPayloadFormat != true }
            .map { if (it.opcode == Opcode.GOTO_16 || it.opcode == Opcode.GOTO_32) Opcode.GOTO else it.opcode }

    private fun holders(bundle: File, string: String) =
        FixtureDex.classesHolding(bundle, string).filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }

    private fun Method.same(other: Method) = name == other.name && returnType == other.returnType &&
        parameterTypes.map(CharSequence::toString) == other.parameterTypes.map(CharSequence::toString)

    /** Whether [instruction] is a test of [register], against zero or against another register. */
    private fun tests(instruction: Instruction, register: Int) = when (instruction.opcode) {
        Opcode.IF_EQZ, Opcode.IF_NEZ -> (instruction as OneRegisterInstruction).registerA == register
        Opcode.IF_EQ, Opcode.IF_NE -> (instruction as TwoRegisterInstruction).let { register == it.registerA || register == it.registerB }
        else -> false
    }

    @Test
    fun `each declared build's comment drawer hands its box, stickers' flag and stickers' page to the extension`() {
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                // The sticker and avatar buttons go through the comment box's socket check by name, like the GIF button.
                val sockets = holders(bundle, BUTTON_SOCKET).flatMap { methodsHolding(it, BUTTON_SOCKET) }
                val table = buttonSocket(holders(bundle, GIF_BUTTON), sockets) { types -> FixtureDex.classes(bundle, types) }.table
                for (button in listOf(STICKER_BUTTON, AVATAR_BUTTON)) {
                    assertTrue("$name: the comment box's button table doesn't name $button", holdsString(table, button))
                }

                val openers = holders(bundle, DRAWER_OPENS)
                val opener = drawerOpener(openers)
                assertNotNull("$name: no opener of $DRAWER_OPENS reading the comment box from its manager", opener)
                opener!!
                // Positive control: it's the opener that makes the drawer, and the box is a View field of the manager.
                assertTrue("$name: the opener doesn't make $SPROUTS_DRAWER", SPROUTS_DRAWER in typesMadeIn(opener.method))
                assertEquals("$name: the comment box isn't a View", "Landroid/view/View;", opener.box.type)
                // 588's static opener; 589 inlines it into the box's state collector, where the manager is a local. 591 has the static opener back.
                assertEquals("$name: the opener moved", openerSites[name],
                    "${opener.method.definingClass}->${opener.method.name}@${opener.at}/v${opener.register}, box ${opener.box}")

                val flags = holders(bundle, STICKER_PAGE_INIT)
                val flag = stickerPageFlag(flags)
                assertNotNull("$name: no read of a flag between $STICKER_PAGE_INIT and $GIF_PAGE_INIT", flag)
                flag!!
                assertTrue("$name: the flag's method doesn't add the GIF page", holdsString(flag.method, GIF_PAGE_INIT))
                val flagStock = flag.method.code()
                // Positive control: Facebook tests the flag it just read before adding the page.
                assertTrue("$name: the flag isn't tested right after it's read",
                    flagStock.subList(flag.at, flag.at + 3).any { tests(it, flag.register) })

                val providers = holders(bundle, PAGE_PROVIDER)
                val page = stickerPage(providers) { types -> FixtureDex.classes(bundle, types) }
                assertNotNull("$name: no page made in $PAGE_PROVIDER keeping $STICKER_KEYBOARD_PREFS", page)
                page!!
                assertEquals("$name: the page found isn't the stickers' page", "SproutsDrawerStickerPageFragment", redexOriginalName(page))
                val view = onCreateViewOf(page)!!
                val viewStock = view.code()

                // Negative control: without the stickers' page the opener is left alone, and the flag is still hooked.
                val partial = PatchContexts.of((openers + flags + providers).distinctBy { it.type })
                plainCommentEmoji("test")
                assertEquals("$name: the opener was hooked with no stickers' page to lay the emoji over",
                    opener.method.code().unpadded(),
                    partial.mutableClassDefBy(opener.method.definingClass).methods.single { it.same(opener.method) }.code().unpadded())
                assertEquals("$name: the flag wasn't hooked without the stickers' page", KEEPS_STICKER_PAGE,
                    partial.mutableClassDefBy(flag.method.definingClass).methods.single { it.same(flag.method) }.code()[flag.at].reference())

                val classes: List<ClassDef> = (openers + flags + providers + page).distinctBy { it.type }
                val context = PatchContexts.of(classes)
                plainCommentEmoji("test")
                fun patched(method: Method) = context.mutableClassDefBy(method.definingClass).methods.single { it.same(method) }.code()

                // The opener: the comment box goes to the extension right after the opener reads it from its manager.
                val openStock = opener.method.code()
                val open = patched(opener.method)
                val box = openStock[opener.at - 1]
                assertEquals("$name: the hook isn't right after the box read", opener.box.toString(), box.reference())
                assertEquals("$name: the box read goes elsewhere", opener.register, (box as TwoRegisterInstruction).registerA)
                assertTrue("$name: the box is read after the trace section opens", openStock.take(opener.at - 1).any {
                    it is ReferenceInstruction && it.reference.let { r -> r is StringReference && r.string == DRAWER_OPENS }
                })
                assertEquals("$name: the opener's hook isn't after the box read", Opcode.INVOKE_STATIC_RANGE, open[opener.at].opcode)
                assertEquals("$name: the opener's hook calls something else", DRAWER_OPENS_FROM, open[opener.at].reference())
                val handed = open[opener.at] as RegisterRangeInstruction
                assertEquals("$name: the opener's hook gets another register than the box", opener.register, handed.startRegister)
                assertEquals("$name: the opener's hook gets more than the box", 1, handed.registerCount)
                assertEquals("$name: the box's root view isn't looked up next",
                    "Landroid/view/View;->getRootView()Landroid/view/View;", open[opener.at + 1].reference())
                val around = open.withIndex().filter { (_, it) ->
                    (it as? BuilderOffsetInstruction)?.target?.location?.index in setOf(opener.at, opener.at + 1)
                }
                assertTrue("$name: a branch lands on or skips the opener's hook: ${around.map { it.index }}", around.isEmpty())
                assertEquals("$name: the rest of the opener is Facebook's", openStock.unpadded(),
                    (open.take(opener.at) + open.drop(opener.at + 1)).unpadded())

                // The flag: the answer Facebook read goes through the extension before Facebook tests it.
                val read = patched(flag.method)
                assertEquals("$name: the flag's hook isn't where it's read",
                    listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT), read.subList(flag.at, flag.at + 2).map { it.opcode })
                assertEquals("$name: the flag's hook calls something else", KEEPS_STICKER_PAGE, read[flag.at].reference())
                val call = read[flag.at] as RegisterRangeInstruction
                assertEquals("$name: the flag's hook gets another register", flag.register, call.startRegister)
                assertEquals("$name: the flag's hook gets more than the flag", 1, call.registerCount)
                assertEquals("$name: the answer goes elsewhere", flag.register, (read[flag.at + 1] as OneRegisterInstruction).registerA)
                val into = read.withIndex().filter { (_, it) ->
                    (it as? BuilderOffsetInstruction)?.target?.location?.index in setOf(flag.at, flag.at + 1)
                }
                assertTrue("$name: a branch lands on the flag's hook: ${into.map { it.index }}", into.isEmpty())
                assertEquals("$name: the rest of the drawer's init is Facebook's", flagStock.unpadded(),
                    (read.take(flag.at) + read.drop(flag.at + 2)).unpadded())

                // The page: its frame goes to the extension right before it's answered.
                val made = patched(view)
                val returns = made.indices.filter { made[it].opcode == Opcode.RETURN_OBJECT }
                assertEquals("$name: the page answers from more than one place", 1, returns.size)
                val at = returns.single() - 1
                val frame = (viewStock.single { it.opcode == Opcode.RETURN_OBJECT } as OneRegisterInstruction).registerA
                assertEquals("$name: the page's hook isn't right before its answer", Opcode.INVOKE_STATIC_RANGE, made[at].opcode)
                assertEquals("$name: the page's hook calls something else", PLAIN_EMOJI_PAGE, made[at].reference())
                assertEquals("$name: the page's hook gets another register than the frame", frame, (made[at] as RegisterRangeInstruction).startRegister)
                assertEquals("$name: the page's hook gets more than the frame", 1, (made[at] as RegisterRangeInstruction).registerCount)
                val skipping = made.withIndex().filter { (_, it) -> (it as? BuilderOffsetInstruction)?.target?.location?.index == at + 1 }
                assertTrue("$name: a branch skips the page's hook: ${skipping.map { it.index }}", skipping.isEmpty())
                assertEquals("$name: the rest of the page's onCreateView is Facebook's", viewStock.unpadded(),
                    (made.take(at) + made.drop(at + 1)).unpadded())
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        val options = ExtensionDex.classDef("$EXTENSION_PACKAGE/comments/CommentSheetOptions;")
        for (hook in listOf(DRAWER_OPENS_FROM, KEEPS_STICKER_PAGE, PLAIN_EMOJI_PAGE)) {
            val found = options.methods.singleOrNull {
                "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == hook
            }
            assertTrue("the extension has no static $hook", found != null && AccessFlags.STATIC.isSet(found.accessFlags))
        }
    }
}
