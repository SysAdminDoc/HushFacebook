/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.options

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.comments.summaries.HOLDS
import app.morphe.patches.facebook.comments.summaries.POST_SOCKET
import app.morphe.patches.facebook.comments.summaries.POST_SUMMARY
import app.morphe.patches.facebook.comments.summaries.descriptor
import app.morphe.patches.facebook.comments.summaries.holdSummaries
import app.morphe.patches.facebook.comments.summaries.nameTable
import app.morphe.patches.facebook.comments.summaries.switchKeys
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.refresh.enumConstant
import app.morphe.patches.facebook.reels.gesture.COMPOSER_ACTION
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.ControlFlow
import app.morphe.util.namedRegisters
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Comment sheet options on every Facebook build the bundle declares. The comment box's button
 * socket is found by the name it gives itself, its name table by the GIF and sticker buttons, and
 * its check, in another class, by the numbers it shares with the table. The reaction picker is the
 * one method that builds the UFI dock and logs its name. Then each hook: the button's name from
 * the table with the check's own number as a range, the extension asked, a yes answering no; and
 * the picker asking first and returning on a yes. A no lands on Facebook's first instruction, and
 * nothing of Facebook's code moves. The socket under a post's comments is found by its own name and
 * the Related groups plugin, its check is another one than the button check, and it's hooked the
 * same way with its own extension method (#101). The thumbs-down under each comment has its own
 * plugin, a kept class found by name, whose one static builder asks the extension first and builds
 * nothing on a yes, so the row around it stays Facebook's (#241). Like is written through one method
 * the kept Like plugin's builder calls, and the plugin table, which names LikePlugin (the Like
 * button beside the thumbs-down), calls it too; that method asks first and writes nothing on a yes
 * (#241). The socket of the buttons under each comment is found by its own name and the two Reply
 * plugins, its table also names Like and the thumbs-down, and its check is hooked like the button
 * check with its own extension method (#447). The comment section is found by its name, its reply flag
 * through the expandReplySection update, and the flag goes through the extension, as a range
 * call, just before the initial state returns. The section's draw method asks about its comment
 * first, read off its props, and returns no children on a yes (#118). An open reply thread's section
 * is found by its name, and the one paging flag of the comment list it builds goes through the
 * extension just before it's written (#140). The View more replies row is found by its render's
 * name, and the boolean that picks whether its words alone or the whole row take a tap goes
 * through the extension right after Facebook reads it (#219). So does the nameless pager under an
 * open reply thread, found as the one thing the thread's comment list makes that reads it. The video viewer's comment bar is found by the names
 * of its sticker and GIF buttons (585: the sticker's name and the GIF button's flyout composer action), and once both are built the extension is asked and a yes clears
 * them. The whole bar around them is the class naming its layout transition that builds that row,
 * and its render asks first and returns nothing on a yes (#213). A Hide replies row goes in five
 * places, each read from the code as the comment and whole-row hooks left it: the state's update
 * writes the flag false on its own number, the sender takes the arm naming expandReplySection and
 * sends that number instead, the draw builds a second collapsed section when the extension says so,
 * that section gives its row a count of -1, and the row takes the extension's words and the up arrow
 * on that count (#325). For Show only comments that match, the comment list's build hands the
 * extension the list first, its state returns on the filter's own update number, and both the list's
 * and the comment section's equality ask the extension first and answer "not equal" on a yes, with
 * the two helpers the patch adds beside them. Reads the fixture bundles from
 * HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
/** The plugin that draws Like as a button beside the thumbs-down, as the plugin table names it. */
private const val LIKE_PLUGIN = "com.facebook.feedback.comments.plugins.commentufi.like.LikePlugin"

/** The update a tap on View replies sends, where a build numbers it other than 1 (587 arm64 2). */
private val EXPAND_NUMBERS = mapOf("589.0.0.103.55" to 2, "590.1.0.55.111" to 2)

/**
 * The bundles, by file name past "facebook-", whose reply sender calls a factory taking the Object[]
 * alone, which sets the number itself: 589's Android 9 build (`LX/07eJ;->A0Q` making `LX/03jF;`), as
 * 589's 707827143 probe build did on arm64 (`LX/0Amd;->A0Z`). 589's 707827137 and 707827136 hand the
 * number over. Both 590 phone builds take it alone too (`LX/0KnV;->invoke` calling `LX/0Aix;->A0T`,
 * read 2026-12-13), where 590's Android 9 build hands it over (`LX/0GhO;->A0H`).
 */
private val EXPAND_INLINED = setOf(
    "589.0.0.103.55-arm64-v8a-minapi28-storeless.apkm",
    "590.1.0.55.111-arm64-v8a.apkm",
    "590.1.0.55.111-armeabi-v7a.apkm",
)

/** Whether the bundle [name] is one of [EXPAND_INLINED]. */
private fun expandInlined(name: String) = name.removePrefix("facebook-") in EXPAND_INLINED

/**
 * The bundles whose reply sender makes the update in the lambda's own register right before it builds
 * it, so the Hide replies hook goes in front of that new-instance: 590's Android 9 build
 * (`LX/0GhO;->A0H`, read 2026-12-13).
 */
private val LAMBDA_OVERWRITTEN = setOf("facebook-590.1.0.55.111-arm64-v8a-minapi28-storeless.apkm")

/**
 * The builds whose comment draw makes the reply sender with a static factory. None of the declared
 * bundles does; 589's 707827143 probe build did (arm64 `LX/07cI;->A0y`).
 */
private val SENDER_FACTORIES = emptySet<String>()

/**
 * The bundles whose View replies row loads its arrow in a helper the render calls (589 arm64 `LX/0Cei;->A08`).
 * 589's Android 9 build loads it in the render itself, as 588 does, so this names the phone bundles' files.
 */
private val ARROW_HELPERS = setOf("facebook-589.0.0.103.55-arm64-v8a.apkm", "facebook-589.0.0.103.55-armeabi-v7a.apkm")

/** What only the instruction right after a call may be, so nothing goes in front of one. */
private val RESULT_MOVES = setOf(Opcode.MOVE_RESULT, Opcode.MOVE_RESULT_WIDE, Opcode.MOVE_RESULT_OBJECT)

class CommentSheetOptionsFixtureTest {
    private fun bundles(check: (File) -> Unit) {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                check(bundle)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference?.toString()

    private val FUNCTION0 = "Lkotlin/jvm/functions/Function0;"

    /**
     * An opcode with a goto at any width. Added instructions can push a goto past its reach, and the
     * patcher then widens it (584's reply list build has gotos either side of the flag's write).
     */
    private fun List<Instruction>.opcodes() =
        map { if (it.opcode == Opcode.GOTO_16 || it.opcode == Opcode.GOTO_32) Opcode.GOTO else it.opcode }

    private fun holders(bundle: File, string: String) =
        FixtureDex.classesHolding(bundle, string).filterNot { it.type.startsWith(EXTENSION_CLASSES) }

    private fun buttons(bundle: File) {
        val name = bundle.name
        val sockets = holders(bundle, BUTTON_SOCKET).flatMap { methodsHolding(it, BUTTON_SOCKET) }
        assertTrue("$name: nothing names \"$BUTTON_SOCKET\"", sockets.isNotEmpty())
        val found = buttonSocket(holders(bundle, GIF_BUTTON), sockets) { types -> FixtureDex.classes(bundle, types) }
        val table = found.table
        val check = found.check
        val where = "$name: ${check.descriptor()}"
        assertNotEquals("$where: the check was expected in another class than the table",
            table.definingClass, check.definingClass)
        assertTrue("$where isn't static", AccessFlags.STATIC.isSet(check.accessFlags))
        assertEquals("$where: the button's number isn't last", "I", check.parameterTypes.last().toString())
        assertTrue("$where: the table has fewer than the two buttons", switchKeys(table).single().size >= 2)

        val owner = FixtureDex.classes(bundle, setOf(check.definingClass)).values.single()
        val context = PatchContexts.of(listOf(owner))
        val method = context.mutableClassDefBy(owner.type).methods.single { it.descriptor() == check.descriptor() }
        val original = method.implementation!!.instructions.toList()
        val number = method.implementation!!.registerCount - 1
        method.holdButtons(table)
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains seven instructions", original.size + 7, patched.size)
        assertEquals("$where: the table is read with a range call", Opcode.INVOKE_STATIC_RANGE, patched[0].opcode)
        assertEquals("$where: the button's name comes from the table", table.descriptor(), patched[0].reference())
        val range = patched[0] as RegisterRangeInstruction
        assertEquals("$where: with the check's own number, its last register", listOf(number, 1),
            listOf(range.startRegister, range.registerCount))
        assertEquals("$where: the name is kept", Opcode.MOVE_RESULT_OBJECT, patched[1].opcode)
        val register = (patched[1] as OneRegisterInstruction).registerA
        assertTrue("$where: the hook writes v$register, which isn't a local", register < method.localRegisterCount())
        assertEquals("$where: the extension is asked", Opcode.INVOKE_STATIC, patched[2].opcode)
        assertEquals("$where: the extension is asked", HOLDS_BUTTON, patched[2].reference())
        val ask = patched[2] as FiveRegisterInstruction
        assertEquals("$where: with the name it was handed", listOf(1, register), listOf(ask.registerCount, ask.registerC))
        assertEquals("$where: its answer is kept", Opcode.MOVE_RESULT, patched[3].opcode)
        assertEquals("$where: a no goes on to Facebook", Opcode.IF_EQZ, patched[4].opcode)
        assertEquals("$where: a yes answers no", listOf(Opcode.CONST_4, Opcode.RETURN), patched.subList(5, 7).map { it.opcode })
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(7).map { it.opcode })
        assertEquals("$where: a no lands on Facebook's first instruction", setOf(5, 7), ControlFlow.of(method).normal[4].toSet())
    }

    private fun bottom(bundle: File) {
        val name = bundle.name
        val sockets = holders(bundle, BOTTOM_SOCKET).flatMap { methodsHolding(it, BOTTOM_SOCKET) }
        assertTrue("$name: nothing names \"$BOTTOM_SOCKET\"", sockets.isNotEmpty())
        val found = bottomSocket(holders(bundle, RELATED_GROUPS), sockets) { types -> FixtureDex.classes(bundle, types) }
        val buttons = buttonSocket(
            holders(bundle, GIF_BUTTON),
            holders(bundle, BUTTON_SOCKET).flatMap { methodsHolding(it, BUTTON_SOCKET) },
        ) { types -> FixtureDex.classes(bundle, types) }
        val table = found.table
        val check = found.check
        val where = "$name: ${check.descriptor()}"
        assertNotEquals("$where is the comment box's button check", buttons.check.descriptor(), check.descriptor())
        assertNotEquals("$where: the name table is the comment box's", buttons.table.descriptor(), table.descriptor())
        assertTrue("$where isn't static", AccessFlags.STATIC.isSet(check.accessFlags))
        assertEquals("$where: the plugin's number isn't last", "I", check.parameterTypes.last().toString())
        assertTrue("$where: the table has only Related groups", switchKeys(table).single().size >= 2)

        val owner = FixtureDex.classes(bundle, setOf(check.definingClass)).values.single()
        val context = PatchContexts.of(listOf(owner))
        val method = context.mutableClassDefBy(owner.type).methods.single { it.descriptor() == check.descriptor() }
        val original = method.implementation!!.instructions.toList()
        val number = method.implementation!!.registerCount - 1
        method.holdButtons(table, HOLDS_BOTTOM_CONTENT)
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains seven instructions", original.size + 7, patched.size)
        assertEquals("$where: the plugin's name comes from the table", table.descriptor(), patched[0].reference())
        val range = patched[0] as RegisterRangeInstruction
        assertEquals("$where: with the check's own number, its last register", listOf(number, 1),
            listOf(range.startRegister, range.registerCount))
        val register = (patched[1] as OneRegisterInstruction).registerA
        assertTrue("$where: the hook writes v$register, which isn't a local", register < method.localRegisterCount())
        assertEquals("$where: its own extension method is asked", HOLDS_BOTTOM_CONTENT, patched[2].reference())
        assertEquals("$where: a yes answers no", listOf(Opcode.CONST_4, Opcode.RETURN), patched.subList(5, 7).map { it.opcode })
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(7).map { it.opcode })
        assertEquals("$where: a no lands on Facebook's first instruction", setOf(5, 7), ControlFlow.of(method).normal[4].toSet())
    }

    private fun post(bundle: File) {
        val name = bundle.name
        val sockets = holders(bundle, POST_SOCKET).flatMap { methodsHolding(it, POST_SOCKET) }
        assertTrue("$name: nothing names \"$POST_SOCKET\"", sockets.isNotEmpty())
        val found = postSocket(holders(bundle, INLINE_COMMENTS), sockets) { types -> FixtureDex.classes(bundle, types) }
        val bottom = bottomSocket(
            holders(bundle, RELATED_GROUPS),
            holders(bundle, BOTTOM_SOCKET).flatMap { methodsHolding(it, BOTTOM_SOCKET) },
        ) { types -> FixtureDex.classes(bundle, types) }
        val table = found.table
        val check = found.check
        val where = "$name: ${check.descriptor()}"
        assertNotEquals("$where is the check under a post's comments", bottom.check.descriptor(), check.descriptor())
        for (plugin in listOf(INLINE_COMMENTS_DWELL_TIME, INLINE_COMMENTS_CLIENT_RANKING, POST_SUMMARY)) {
            assertTrue("$where: ${table.descriptor()} doesn't name $plugin", holdsString(table, plugin))
        }
        assertEquals("$where: Meta AI's inline summary isn't in the same name table",
            nameTable(holders(bundle, POST_SUMMARY), POST_SUMMARY).descriptor(), table.descriptor())

        val owner = FixtureDex.classes(bundle, setOf(check.definingClass)).values.single()
        val context = PatchContexts.of(listOf(owner))
        val method = context.mutableClassDefBy(owner.type).methods.single { it.descriptor() == check.descriptor() }
        val original = method.implementation!!.instructions.toList()
        val number = method.implementation!!.registerCount - 1
        // Hide Meta AI comment summaries hooks the same check first when both patches are selected.
        method.holdSummaries(table)
        method.holdButtons(table, HOLDS_POST_COMMENTS)
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains seven instructions per hook", original.size + 14, patched.size)
        val range = patched[0] as RegisterRangeInstruction
        assertEquals("$where: with the check's own number, its last register", listOf(number, 1),
            listOf(range.startRegister, range.registerCount))
        assertEquals("$where: the plugin's name comes from the table", table.descriptor(), patched[0].reference())
        assertEquals("$where: its own extension method is asked", HOLDS_POST_COMMENTS, patched[2].reference())
        assertEquals("$where: a yes answers no", listOf(Opcode.CONST_4, Opcode.RETURN), patched.subList(5, 7).map { it.opcode })
        assertEquals("$where: a no goes on to the Meta AI summary hook", setOf(5, 7), ControlFlow.of(method).normal[4].toSet())
        assertEquals("$where: the Meta AI summary hook is next", HOLDS, patched[9].reference())
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(14).map { it.opcode })
    }

    private fun dislike(bundle: File) {
        val name = bundle.name
        val plugin = FixtureDex.classes(bundle, setOf(COMMENT_DOWNVOTE)).values.singleOrNull()
        assertNotNull("$name: nothing is $COMMENT_DOWNVOTE", plugin)
        val build = dislikeBuild(plugin) { FixtureDex.methodsWhere(bundle, { true }, ::callsDislikeConstructor) }
        val version = dislikeInSwitch.keys.single { name.contains("-$it-") }
        assertEquals("$name: the thumbs-down is built in a switch case", dislikeInSwitch.getValue(version), build.at != 0)
        if (build.at != 0) return dislikeCase(bundle, build)
        val builder = build.method
        val where = "$name: ${builder.descriptor()}"
        assertEquals("$where: the component is what it returns", builder.returnType, build.component)
        assertTrue("$where isn't static", AccessFlags.STATIC.isSet(builder.accessFlags))
        assertEquals("$where: it takes the comment's context and props", 2, builder.parameterTypes.size)
        assertTrue("$where: it builds nothing", builder.returnType.startsWith("L"))
        assertTrue("$where: it doesn't make what it returns", builder.implementation!!.instructions.any { instruction ->
            instruction.opcode == Opcode.NEW_INSTANCE &&
                ((instruction as ReferenceInstruction).reference as TypeReference).type == builder.returnType
        })

        held(plugin!!, builder, HOLDS_COMMENT_DISLIKE, where)
    }

    private fun like(bundle: File) {
        val name = bundle.name
        val plugin = FixtureDex.classes(bundle, setOf(COMMENT_LIKE)).values.singleOrNull()
        assertNotNull("$name: nothing is $COMMENT_LIKE", plugin)
        val builder = likeBuilder(plugin)
        val where = "$name: ${builder.descriptor()}"
        assertEquals("$where: it takes the comment's context", 1, builder.parameterTypes.size)
        val code = builder.implementation!!.instructions.toList()
        assertTrue("$where: it already answers nothing for a comment it can't like", code.any { it.opcode == Opcode.CONST_4 } &&
            code.count { it.opcode == Opcode.RETURN_OBJECT } == 1)

        val text = likeText(builder)
        val writer = FixtureDex.classes(bundle, setOf(text.definingClass)).values.singleOrNull()
        assertNotNull("$name: nothing is ${text.definingClass}", writer)
        val method = writer!!.methods.single { it.descriptor() == text.descriptor() }
        // The Like button beside the thumbs-down comes from LikePlugin, folded into the plugin table.
        val table = holders(bundle, LIKE_PLUGIN)
        assertEquals("$name: one class names $LIKE_PLUGIN", 1, table.size)
        fun writesLike(owner: ClassDef) = owner.methods.filter { candidate ->
            candidate.implementation?.instructions?.any { it.reference() == text.descriptor() } == true
        }
        // 588's Android 9 build keeps LikePlugin as its own class, which writes Like itself.
        val kept = "L${LIKE_PLUGIN.replace('.', '/')};"
        val folded = writesLike(table.single()).ifEmpty {
            FixtureDex.classes(bundle, setOf(kept)).values.singleOrNull()?.let(::writesLike).orEmpty()
        }
        assertEquals("$name: the plugin table, or LikePlugin kept, writes LikePlugin's Like through ${text.descriptor()}",
            1, folded.size)
        held(writer, method, HOLDS_COMMENT_LIKE, "$name: ${text.descriptor()}")
    }

    private fun reply(bundle: File) {
        val name = bundle.name
        val sockets = holders(bundle, COMMENT_UFI_SOCKET).flatMap { methodsHolding(it, COMMENT_UFI_SOCKET) }
        assertTrue("$name: nothing names \"$COMMENT_UFI_SOCKET\"", sockets.isNotEmpty())
        val found = commentUfiSocket(holders(bundle, COMMENT_REPLY), sockets) { types -> FixtureDex.classes(bundle, types) }
        val others = listOf(
            buttonSocket(
                holders(bundle, GIF_BUTTON),
                holders(bundle, BUTTON_SOCKET).flatMap { methodsHolding(it, BUTTON_SOCKET) },
            ) { types -> FixtureDex.classes(bundle, types) },
            bottomSocket(
                holders(bundle, RELATED_GROUPS),
                holders(bundle, BOTTOM_SOCKET).flatMap { methodsHolding(it, BOTTOM_SOCKET) },
            ) { types -> FixtureDex.classes(bundle, types) },
            postSocket(
                holders(bundle, INLINE_COMMENTS),
                holders(bundle, POST_SOCKET).flatMap { methodsHolding(it, POST_SOCKET) },
            ) { types -> FixtureDex.classes(bundle, types) },
        )
        val table = found.table
        val check = found.check
        val where = "$name: ${check.descriptor()}"
        for (other in others) {
            assertNotEquals("$where is another socket's check", other.check.descriptor(), check.descriptor())
            assertNotEquals("$where: the name table is another socket's", other.table.descriptor(), table.descriptor())
        }
        // The same table names Like and the thumbs-down, which keep their own hooks and get Facebook's answer here.
        for (plugin in listOf(LIKE_PLUGIN, COMMENT_LIKE, COMMENT_DOWNVOTE)) {
            val named = plugin.removePrefix("L").removeSuffix(";").replace('/', '.')
            assertTrue("$where: ${table.descriptor()} doesn't name $named", holdsString(table, named))
        }
        assertTrue("$where isn't static", AccessFlags.STATIC.isSet(check.accessFlags))
        assertEquals("$where: the plugin's number isn't last", "I", check.parameterTypes.last().toString())

        val owner = FixtureDex.classes(bundle, setOf(check.definingClass)).values.single()
        val context = PatchContexts.of(listOf(owner))
        val method = context.mutableClassDefBy(owner.type).methods.single { it.descriptor() == check.descriptor() }
        val original = method.implementation!!.instructions.toList()
        val number = method.implementation!!.registerCount - 1
        method.holdButtons(table, HOLDS_COMMENT_REPLY)
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains seven instructions", original.size + 7, patched.size)
        assertEquals("$where: the plugin's name comes from the table", table.descriptor(), patched[0].reference())
        val range = patched[0] as RegisterRangeInstruction
        assertEquals("$where: with the check's own number, its last register", listOf(number, 1),
            listOf(range.startRegister, range.registerCount))
        val register = (patched[1] as OneRegisterInstruction).registerA
        assertTrue("$where: the hook writes v$register, which isn't a local", register < method.localRegisterCount())
        assertEquals("$where: its own extension method is asked", HOLDS_COMMENT_REPLY, patched[2].reference())
        assertEquals("$where: a yes answers no", listOf(Opcode.CONST_4, Opcode.RETURN), patched.subList(5, 7).map { it.opcode })
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(7).map { it.opcode })
        assertEquals("$where: a no lands on Facebook's first instruction", setOf(5, 7), ControlFlow.of(method).normal[4].toSet())
    }

    /** [builder] of [plugin] asks [call] first and returns nothing on a yes, its own code following. */
    /** Whether each build makes the thumbs-down in a case of a switch (589 inlined 588's plugin builder). */
    private val dislikeInSwitch = mapOf("589.0.0.103.55" to true, "590.1.0.55.111" to true)

    /** 589: the hook takes the case's label, a yes answers nothing, a no runs the case as it was. */
    private fun dislikeCase(bundle: File, build: DislikeBuild) {
        val where = "${bundle.name}: ${build.method.descriptor()}@${build.at}"
        val owner = FixtureDex.classes(bundle, setOf(build.method.definingClass)).getValue(build.method.definingClass)
        val original = build.method.implementation!!.instructions.toList()
        assertTrue("$where: the case makes the component", original.drop(build.at).any { instruction ->
            instruction.opcode == Opcode.NEW_INSTANCE && (instruction as ReferenceInstruction).reference.toString() == build.component
        })
        assertEquals("$where: the case starts with a constant into the hook's register", build.free,
            (original[build.at] as OneRegisterInstruction).registerA)
        val keys = switchTargets(build.method).filterValues { it == build.at }.keys
        assertTrue("$where: the switch lands on the case", keys.isNotEmpty())

        val context = PatchContexts.of(listOf(owner))
        val method = context.mutableClassDefBy(owner.type).methods.single { it.descriptor() == build.method.descriptor() }
        method.holdDislike(build)
        val patched = method.implementation!!.instructions.toList()
        // The switch payload's alignment nop can come or go with the insert, so nops aren't counted.
        fun List<Instruction>.unpadded() = filter { it.opcode != Opcode.NOP }
        assertEquals("$where gains five instructions and a nop", original.unpadded().size + 5, patched.unpadded().size)
        assertEquals("$where: the extension is asked first in the case", HOLDS_COMMENT_DISLIKE, patched[build.at].reference())
        assertEquals("$where: with nothing handed over", 0, (patched[build.at] as FiveRegisterInstruction).registerCount)
        assertEquals("$where: its answer goes to the case's free register", build.free,
            (patched[build.at + 1] as OneRegisterInstruction).registerA)
        assertEquals("$where: a yes builds nothing",
            listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN_OBJECT, Opcode.NOP),
            patched.subList(build.at + 1, build.at + 6).map { it.opcode })
        assertEquals("$where: a no goes on through the nop to the case", setOf(build.at + 3, build.at + 5),
            ControlFlow.of(method).normal[build.at + 2].toSet())
        val landed = switchTargets(method)
        assertTrue("$where: the switch lands on the hook", keys.all { landed[it] == build.at })
        assertEquals("$where: Facebook's code stays", original.unpadded().map { it.opcode },
            (patched.take(build.at) + patched.drop(build.at + 6)).unpadded().map { it.opcode })
    }

    /** Each key of [method]'s one switch and the instruction index it lands on. */
    private fun switchTargets(method: Method): Map<Int, Int> {
        val code = method.implementation!!.instructions.toList()
        val addresses = code.runningFold(0) { address, instruction -> address + instruction.codeUnits }
        val index = addresses.withIndex().associate { (at, address) -> address to at }
        val at = code.indexOfFirst { it.opcode == Opcode.PACKED_SWITCH || it.opcode == Opcode.SPARSE_SWITCH }
        val payload = code[index.getValue(addresses[at] + (code[at] as OffsetInstruction).codeOffset)] as SwitchPayload
        return payload.switchElements.associate { it.key to index.getValue(addresses[at] + it.offset) }
    }

    private fun held(plugin: ClassDef, builder: Method, call: String, where: String) {
        val context = PatchContexts.of(listOf(plugin))
        val method = context.mutableClassDefBy(plugin.type).methods.single { it.descriptor() == builder.descriptor() }
        val original = method.implementation!!.instructions.toList()
        method.holdBuild(call)
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains five instructions", original.size + 5, patched.size)
        assertEquals("$where: the extension is asked first", Opcode.INVOKE_STATIC, patched[0].opcode)
        assertEquals("$where: the extension is asked first", call, patched[0].reference())
        assertEquals("$where: with nothing handed over", 0, (patched[0] as FiveRegisterInstruction).registerCount)
        assertEquals("$where: its answer is kept", Opcode.MOVE_RESULT, patched[1].opcode)
        val register = (patched[1] as OneRegisterInstruction).registerA
        assertTrue("$where: the hook writes v$register, which isn't a local", register < method.localRegisterCount())
        assertEquals("$where: a no goes on to Facebook", Opcode.IF_EQZ, patched[2].opcode)
        assertEquals("$where: a yes builds nothing", listOf(Opcode.CONST_4, Opcode.RETURN_OBJECT),
            patched.subList(3, 5).map { it.opcode })
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(5).map { it.opcode })
        assertEquals("$where: a no lands on Facebook's first instruction", setOf(3, 5), ControlFlow.of(method).normal[2].toSet())
    }

    private fun picker(bundle: File) {
        val picker = reactionPicker(holders(bundle, DOCK_NAME))
        val where = "${bundle.name}: ${picker.descriptor()}"
        assertTrue("$where isn't the reaction picker", isReactionPicker(picker))

        val owner = FixtureDex.classes(bundle, setOf(picker.definingClass)).values.single()
        val context = PatchContexts.of(listOf(owner))
        val method = context.mutableClassDefBy(owner.type).methods.single { it.descriptor() == picker.descriptor() }
        val original = method.implementation!!.instructions.toList()
        method.skipPicker()
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains four instructions", original.size + 4, patched.size)
        assertEquals("$where: the extension is asked first", Opcode.INVOKE_STATIC, patched[0].opcode)
        assertEquals("$where: the extension is asked first", SKIP_PICKER, patched[0].reference())
        assertEquals("$where: with nothing handed over", 0, (patched[0] as FiveRegisterInstruction).registerCount)
        assertEquals("$where: its answer is kept", Opcode.MOVE_RESULT, patched[1].opcode)
        val register = (patched[1] as OneRegisterInstruction).registerA
        assertTrue("$where: the hook writes v$register, which isn't a local", register < method.localRegisterCount())
        assertEquals("$where: a no goes on to Facebook", Opcode.IF_EQZ, patched[2].opcode)
        assertEquals("$where: a yes returns before the picker opens", Opcode.RETURN_VOID, patched[3].opcode)
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(4).map { it.opcode })
        assertEquals("$where: a no lands on Facebook's first instruction", setOf(3, 4), ControlFlow.of(method).normal[2].toSet())
    }

    private fun replies(bundle: File) {
        val name = bundle.name
        val updates = holders(bundle, EXPAND_REPLIES).flatMap { methodsHolding(it, EXPAND_REPLIES) }
        assertEquals("$name: one method sends \"$EXPAND_REPLIES\"", 1, updates.size)
        val expand = expandUpdate(updates.single()) { types -> FixtureDex.classes(bundle, types) }
        // 587 numbers the section's state updates one further along.
        val expected = EXPAND_NUMBERS.entries.firstOrNull { name.contains("-${it.key}-") }?.value ?: 1
        assertEquals("$name: the update a tap on View replies sends", expected, expand.number)
        assertEquals("$name: the number is set inside the factory the sender calls",
            expandInlined(name), expand.inlined != null)
        val sent = updates.single().implementation!!.instructions.toList()
        assertTrue("$name: the build is in the run that names \"$EXPAND_REPLIES\"",
            sent.subList(expand.at, sent.indexOfFirst { (it.reference() ?: "") == EXPAND_REPLIES }).none {
                it.opcode == Opcode.GOTO || it.opcode == Opcode.GOTO_16 || it.opcode == Opcode.RETURN_OBJECT
            })
        val threads = replyThreads(holders(bundle, COMMENT_SECTION), updates) { types -> FixtureDex.classes(bundle, types) }
        val start = threads.initialState
        val where = "$name: ${start.descriptor()}"
        val flag = threads.flag
        assertEquals("$where: the reply flag isn't a boolean", "Z", flag.type)
        assertNotEquals("$where: the reply flag sits on the section, not its state", start.definingClass, flag.definingClass)

        val section = FixtureDex.classes(bundle, setOf(start.definingClass)).values.single()
        fun reads(method: Method) = method.implementation?.instructions?.any {
            it.opcode == Opcode.IGET_BOOLEAN && ((it as ReferenceInstruction).reference as FieldReference).let { field ->
                field.definingClass == flag.definingClass && field.name == flag.name
            }
        } == true
        assertTrue("$where: the method drawing the comment doesn't read the reply flag",
            methodsHolding(section, COMMENT_SECTION).any { it.name != "<init>" && reads(it) })

        val context = PatchContexts.of(listOf(section))
        val method = context.mutableClassDefBy(section.type).methods.single { it.descriptor() == start.descriptor() }
        val original = method.implementation!!.instructions.toList()
        val put = original[threads.write] as TwoRegisterInstruction
        assertEquals("$where: the flag is written false", Opcode.IPUT_BOOLEAN, original[threads.write].opcode)
        assertEquals("$where: the hook goes before the return", Opcode.RETURN_VOID, original[threads.end].opcode)
        val state = put.registerB
        val free = freeRegister(state)
        assertTrue("$where: the hook borrows v$free, which isn't a local", free < method.localRegisterCount())

        method.openReplyThreads(threads)
        val patched = method.implementation!!.instructions.toList()
        val end = threads.end
        val field = "${flag.definingClass}->${flag.name}:${flag.type}"
        assertEquals("$where gains four instructions", original.size + 4, patched.size)
        assertEquals("$where: Facebook's code up to the return stays", original.take(end).map { it.opcode },
            patched.take(end).map { it.opcode })
        assertEquals("$where: the flag is read back", Opcode.IGET_BOOLEAN, patched[end].opcode)
        assertEquals("$where: the flag is read back", field, patched[end].reference())
        assertEquals("$where: from the state, into the borrowed register", listOf(free, state),
            (patched[end] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
        assertEquals("$where: the extension is asked with a range call", Opcode.INVOKE_STATIC_RANGE, patched[end + 1].opcode)
        assertEquals("$where: the extension is asked", OPEN_REPLY_THREADS, patched[end + 1].reference())
        val range = patched[end + 1] as RegisterRangeInstruction
        assertEquals("$where: with the flag it was handed", listOf(free, 1), listOf(range.startRegister, range.registerCount))
        assertEquals("$where: its answer is kept", Opcode.MOVE_RESULT, patched[end + 2].opcode)
        assertEquals("$where: its answer is kept", free, (patched[end + 2] as OneRegisterInstruction).registerA)
        assertEquals("$where: and written back", Opcode.IPUT_BOOLEAN, patched[end + 3].opcode)
        assertEquals("$where: and written back", field, patched[end + 3].reference())
        assertEquals("$where: to the state", listOf(free, state),
            (patched[end + 3] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
        assertEquals("$where: then Facebook returns", Opcode.RETURN_VOID, patched[end + 4].opcode)
        assertEquals("$where: the code before the return runs into the hook", listOf(end), ControlFlow.of(method).normal[end - 1])
    }

    private fun comments(bundle: File) {
        val drawn = commentDraw(holders(bundle, COMMENT_SECTION))
        val render = drawn.render
        val where = "${bundle.name}: ${render.descriptor()}"
        assertEquals("$where: the props are a field of the section", render.definingClass, drawn.props.definingClass)
        assertEquals("$where: the comment is read off the props", drawn.props.type, drawn.comment.definingClass)
        assertEquals("$where: the comment is read as an Object", "Ljava/lang/Object;", drawn.comment.type)

        val section = FixtureDex.classes(bundle, setOf(render.definingClass)).values.single()
        val context = PatchContexts.of(listOf(section))
        val method = context.mutableClassDefBy(section.type).methods.single { it.descriptor() == render.descriptor() }
        val original = method.implementation!!.instructions.toList()
        val self = method.implementation!!.registerCount - 2
        method.hideComments(drawn)
        val patched = method.implementation!!.instructions.toList()
        val props = drawn.props.let { "${it.definingClass}->${it.name}:${it.type}" }
        val comment = drawn.comment.let { "${it.definingClass}->${it.name}:${it.type}" }
        assertEquals("$where: the hook's shape", listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.IF_EQZ,
            Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4,
            Opcode.RETURN_OBJECT), patched.take(9).map { it.opcode })
        assertEquals("$where gains nine instructions", original.size + 9, patched.size)
        assertEquals("$where: the section is copied into v0", listOf(0, self),
            (patched[0] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
        assertEquals("$where: the props are read off it", listOf(0, 0),
            (patched[1] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
        assertEquals("$where: the props are read", props, patched[1].reference())
        assertEquals("$where: then the comment off them", comment, patched[3].reference())
        assertEquals("$where: the extension is asked", HIDES_COMMENT, patched[4].reference())
        assertTrue("$where: the hook writes v0, which isn't a local", method.localRegisterCount() > 0)
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(9).map { it.opcode })
        val flow = ControlFlow.of(method)
        assertEquals("$where: no props go on to Facebook's first instruction", setOf(3, 9), flow.normal[2].toSet())
        assertEquals("$where: a no goes on to Facebook's first instruction", setOf(7, 9), flow.normal[6].toSet())
    }

    private fun commentFilters(bundle: File) {
        val name = bundle.name
        val classes = { types: Set<String> -> FixtureDex.classes(bundle, types) }
        val drawn = commentDraw(holders(bundle, COMMENT_SECTION))
        assertNull("$name: a build these places don't fit keeps the rest of the patch", commentFilter(emptyList(), drawn, classes))
        val filter = commentFilter(holders(bundle, COMMENT_LIST), drawn, classes)
        assertNotNull("$name: the comment list's update and equality are found", filter)
        filter!!

        // What's found, against the 586 read: the list names the paging update, and the build takes the section context.
        val build = filter.build
        val listClass = classes(setOf(build.definingClass)).values.single()
        assertTrue("$name: the list names the paging update", methodsHolding(listClass, LIST_STOP_PAGING).isNotEmpty())
        assertEquals("$name: the build takes the section context", listOf(filter.context), build.parameterTypes.map { it.toString() })
        assertTrue("$name: and returns its rows", build.returnType.startsWith("L"))
        assertEquals("$name: the section is asked of the context", filter.context, filter.scope.definingClass)
        assertTrue("$name: with nothing", filter.scope.parameterTypes.isEmpty())
        val update = filter.queue.parameterTypes.first().toString()
        assertEquals("$name: the queue takes the update and its name", listOf(update, "Ljava/lang/String;"),
            filter.queue.parameterTypes.map { it.toString() })
        // 590's pager hands its value alone to a factory that wraps it (`LX/03bv;->A0M`, read
        // 2026-12-13), so the filter builds the update with its constructor. 590's Android 9 build
        // still hands the value and the number to one (`LX/04w3;->A0H`), as 589 does.
        val constructed = filter.factory.name == "<init>"
        assertEquals("$name: the update is built with its constructor", name.contains("-590.") && !name.contains("-minapi"), constructed)
        if (constructed) {
            assertEquals("$name: the constructor takes the values and a number", listOf("[Ljava/lang/Object;", "I"),
                filter.factory.parameterTypes.map { it.toString() })
            assertEquals("$name: and is the update's", update, filter.factory.definingClass)
        } else {
            assertEquals("$name: the factory takes a value and a number", listOf("Ljava/lang/Object;", "I"),
                filter.factory.parameterTypes.map { it.toString() })
            assertEquals("$name: and builds the update", update, filter.factory.returnType)
        }
        assertEquals("$name: the state applies the update", listOf(update), filter.apply.parameterTypes.map { it.toString() })
        assertEquals("$name: by its int", listOf(update, "I"), listOf(filter.number.definingClass, filter.number.type))
        assertEquals("$name: the list's equality is the list's", build.definingClass, filter.listEqual.definingClass)
        assertEquals("$name: the comment's is the comment section's", drawn.render.definingClass, filter.equal.definingClass)

        val found = listOf(build, filter.apply, filter.listEqual, filter.equal)
        val originals = found.associate { it.descriptor() to it.implementation!!.instructions.toList().opcodes() }
        val context = PatchContexts.of(classes(found.map { it.definingClass }.toSet()).values.toList())
        fun patched(method: Method) =
            context.mutableClassDefBy(method.definingClass).methods.single { it.descriptor() == method.descriptor() }
        context.filterComments(filter)

        // The build hands over the list and its context first.
        val buildWhere = "$name: ${build.descriptor()}"
        val buildCode = patched(build).implementation!!.instructions.toList()
        assertEquals("$buildWhere: the extension is told first", Opcode.INVOKE_STATIC_RANGE, buildCode[0].opcode)
        assertEquals("$buildWhere: about the list", LIST_DRAWN, buildCode[0].reference())
        assertEquals("$buildWhere: the list and its context as a range", listOf(patched(build).implementation!!.registerCount - 2, 2),
            (buildCode[0] as RegisterRangeInstruction).let { listOf(it.startRegister, it.registerCount) })

        // The prop for paging on by itself is the flag an open reply thread writes on the list it makes.
        val prop = "${filter.autoPaging.definingClass}->${filter.autoPaging.name}:${filter.autoPaging.type}"
        assertTrue("$buildWhere: the prop is the flag an open reply thread writes on its list",
            holders(bundle, "ExpandedReplySection").flatMap { it.methods }.any { method ->
                method.implementation?.instructions?.any { it.opcode == Opcode.IPUT_BOOLEAN && it.reference() == prop } == true
            })
        assertEquals("$name: on the list", build.definingClass, filter.autoPaging.definingClass)
        // Right after the build reads it, a true value asks the extension and reads false while paging is held.
        val read = buildCode.indexOfFirst { it.opcode == Opcode.IGET_BOOLEAN && it.reference() == prop }
        assertTrue("$buildWhere: the prop is read", read > 0)
        val value = (buildCode[read] as TwoRegisterInstruction).registerA
        val hold = buildCode.subList(read + 1, read + 8)
        assertEquals("$buildWhere: the paging hook's shape", listOf(Opcode.IF_EQZ, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ,
            Opcode.CONST_16, Opcode.GOTO, Opcode.CONST_16), hold.opcodes())
        assertEquals("$buildWhere: the extension is asked", "Lapp/morphe/extension/facebook/comments/CommentSearch;->pagingHeld()Z",
            hold[1].reference())
        assertEquals("$buildWhere: everything in the prop's own register", List(5) { value },
            listOf(hold[0], hold[2], hold[3], hold[4], hold[6]).map { (it as OneRegisterInstruction).registerA })
        assertEquals("$buildWhere: held reads false, else true", listOf(0, 1),
            listOf(hold[4], hold[6]).map { (it as NarrowLiteralInstruction).narrowLiteral })
        val buildFlow = ControlFlow.of(patched(build))
        assertEquals("$buildWhere: false goes on to Facebook's next instruction", setOf(read + 2, read + 8), buildFlow.normal[read + 1].toSet())
        assertEquals("$buildWhere: not held keeps it true", setOf(read + 5, read + 7), buildFlow.normal[read + 4].toSet())
        assertEquals("$buildWhere: held joins Facebook's next instruction", listOf(read + 8), buildFlow.normal[read + 6])
        assertEquals("$buildWhere: Facebook's code stays", originals[build.descriptor()],
            (buildCode.subList(1, read + 1) + buildCode.drop(read + 8)).opcodes())

        // The state's apply returns on the filter's own number before reading anything else.
        val apply = patched(filter.apply)
        val applyWhere = "$name: ${filter.apply.descriptor()}"
        val applyCode = apply.implementation!!.instructions.toList()
        assertEquals("$applyWhere: the hook's shape", listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET, Opcode.CONST_16, Opcode.IF_NE,
            Opcode.RETURN_VOID), applyCode.take(5).map { it.opcode })
        assertEquals("$applyWhere: the update is copied into v0", listOf(0, apply.implementation!!.registerCount - 1),
            (applyCode[0] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
        assertEquals("$applyWhere: its number is read",
            filter.number.let { "${it.definingClass}->${it.name}:${it.type}" }, applyCode[1].reference())
        assertEquals("$applyWhere: against the filter's own", 1001, (applyCode[2] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals("$applyWhere: any other goes on to Facebook's first instruction", setOf(4, 5), ControlFlow.of(apply).normal[3].toSet())
        assertTrue("$applyWhere: the hook writes v0 and v1, which are locals", apply.localRegisterCount() >= 2)
        assertEquals("$applyWhere: Facebook's code stays", originals[filter.apply.descriptor()], applyCode.drop(5).opcodes())

        // Both equality methods ask first, and a yes answers "not equal".
        fun asks(method: Method, ask: String) {
            val where = "$name: ${method.descriptor()}"
            val hooked = patched(method)
            val code = hooked.implementation!!.instructions.toList()
            assertEquals("$where: the hook's shape", listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.IF_EQZ,
                Opcode.CONST_4, Opcode.RETURN), code.take(5).map { it.opcode })
            assertEquals("$where: the extension is asked", ask, code[0].reference())
            assertEquals("$where: about the section and the other one, as a range", listOf(hooked.implementation!!.registerCount - 2, 2),
                (code[0] as RegisterRangeInstruction).let { listOf(it.startRegister, it.registerCount) })
            assertEquals("$where: a yes answers not equal", 0, (code[3] as NarrowLiteralInstruction).narrowLiteral)
            assertEquals("$where: a no goes on to Facebook's first instruction", setOf(3, 5), ControlFlow.of(hooked).normal[2].toSet())
            assertTrue("$where: the hook writes v0, which is a local", hooked.localRegisterCount() >= 1)
            assertEquals("$where: Facebook's code stays", originals[method.descriptor()], code.drop(5).opcodes())
        }
        asks(filter.listEqual, REDRAWS)
        asks(filter.equal, "${filter.equal.definingClass}->hushfacebookRedraws(Ljava/lang/Object;Ljava/lang/Object;)Z")

        // The helpers: the list queues the update on a context, the comment section reads both comments.
        val refresh = context.mutableClassDefBy(build.definingClass).methods.single { it.name == "hushfacebookRefreshList" }
        assertEquals("$name: the refresh helper takes a context", listOf("Ljava/lang/Object;"), refresh.parameterTypes.map { it.toString() })
        assertEquals("$name: and answers whether it queued", "Z", refresh.returnType)
        assertTrue("$name: it's static", AccessFlags.STATIC.isSet(refresh.accessFlags))
        val refreshCode = refresh.implementation!!.instructions.toList()
        val refreshRefs = refreshCode.mapNotNull { it.reference() }
        val method = { it: MethodReference -> "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" }
        listOf(filter.scope, filter.factory, filter.queue).forEach {
            assertTrue("$name: the refresh helper calls ${method(it)}", method(it) in refreshRefs)
        }
        assertTrue("$name: the update is named", "updateState:CommentListSection.hushfacebookRefresh" in refreshRefs)
        assertTrue("$name: with the filter's own number", refreshCode.any { (it as? NarrowLiteralInstruction)?.narrowLiteral == 1001 })

        val redraws = context.mutableClassDefBy(filter.equal.definingClass).methods.single { it.name == "hushfacebookRedraws" }
        assertEquals("$name: the redraw helper takes two sections", listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
            redraws.parameterTypes.map { it.toString() })
        assertTrue("$name: it's static", AccessFlags.STATIC.isSet(redraws.accessFlags))
        val redrawsRefs = redraws.implementation!!.instructions.mapNotNull { it.reference() }
        assertEquals("$name: each side's props and comment are read, then the extension asked", listOf(
            drawn.props, drawn.comment, drawn.props, drawn.comment,
        ).map { "${it.definingClass}->${it.name}:${it.type}" } + REDRAWS, redrawsRefs.filter { "->" in it })
    }

    private fun replyRow(bundle: File, name: String): ReplyRowTap = hookedRow(bundle, replyRowTap(holders(bundle, name), name))

    private fun hookedRow(bundle: File, found: ReplyRowTap): ReplyRowTap {
        val render = found.render
        val where = "${bundle.name}: ${render.descriptor()}"
        val row = FixtureDex.classes(bundle, setOf(render.definingClass)).values.single()
        val context = PatchContexts.of(listOf(row))
        val method = context.mutableClassDefBy(row.type).methods.single { it.descriptor() == render.descriptor() }
        val original = method.implementation!!.instructions.toList()
        val kept = found.kept
        assertEquals("$where: Facebook's answer is kept", Opcode.MOVE_RESULT, original[kept].opcode)
        assertEquals("$where: in the flag's register", found.flag, (original[kept] as OneRegisterInstruction).registerA)
        // 589's feed row (arm64 `LX/06yC;->A18`) checks the flag one way before the words and the other before the row.
        val checks = original.indices.filter {
            (original[it].opcode == Opcode.IF_EQZ || original[it].opcode == Opcode.IF_NEZ) &&
                (original[it] as OneRegisterInstruction).registerA == found.flag
        }
        assertTrue("$where: the flag is checked on both sides of the tap target", checks.size >= 2)

        method.tapWholeReplyRow(found)
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains two instructions", original.size + 2, patched.size)
        assertEquals("$where: Facebook's code up to its answer stays", original.take(kept + 1).opcodes(),
            patched.take(kept + 1).opcodes())
        assertEquals("$where: the extension is asked with a range call", Opcode.INVOKE_STATIC_RANGE, patched[kept + 1].opcode)
        assertEquals("$where: the extension is asked", VIEW_MORE_REPLIES_TEXT_ONLY, patched[kept + 1].reference())
        val range = patched[kept + 1] as RegisterRangeInstruction
        assertEquals("$where: with Facebook's answer", listOf(found.flag, 1), listOf(range.startRegister, range.registerCount))
        assertEquals("$where: its answer replaces Facebook's", Opcode.MOVE_RESULT, patched[kept + 2].opcode)
        assertEquals("$where: its answer replaces Facebook's", found.flag, (patched[kept + 2] as OneRegisterInstruction).registerA)
        assertEquals("$where: Facebook's code after its answer stays", original.drop(kept + 1).opcodes(),
            patched.drop(kept + 3).opcodes())
        assertEquals("$where: Facebook's answer runs into the hook", listOf(kept + 1), ControlFlow.of(method).normal[kept])
        return found
    }

    /** The GIF button's flyout composer action, as the patch finds it, or null on a build without the enum's constant. */
    private fun gifAction(bundle: File): String? =
        FixtureDex.classes(bundle, setOf(COMPOSER_ACTION)).values.singleOrNull()?.let { enumConstant(it, VIEWER_GIF_ACTION) }

    /**
     * The classes calling one of [holders]' sticker labels, the classes the patch's
     * stickerLabelCallers hands on: from 587 the render asks a static label for the sticker's name.
     */
    private fun stickerLabelCallersOf(bundle: File, holders: List<ClassDef>): List<ClassDef> {
        val labels = holders.flatMap { owner -> owner.methods.filter(::isStickerLabel) }
        if (labels.isEmpty()) return emptyList()
        val owners = labels.map { it.definingClass }.toSet()
        val descriptors = labels.map { it.descriptor() }.toSet()
        val callers = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it.toString() in owners } }) { method ->
            method.implementation?.instructions?.any {
                ((it as? ReferenceInstruction)?.reference as? MethodReference)?.descriptor() in descriptors
            } == true
        }
        return FixtureDex.classes(bundle, callers.map { it.definingClass }.toSet()).values
            .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
    }

    private fun viewerButtonsOf(bundle: File): ViewerButtons {
        val gif = gifAction(bundle)
        val stickers = holders(bundle, VIEWER_STICKER)
        val found = viewerButtons(stickers, gif, stickerLabelCallersOf(bundle, stickers))
        val code = found.render.implementation!!.instructions.toList()
        if (!holdsString(found.render, VIEWER_GIF)) {
            // Without the GIF button's name the enum constant must be what the kept GIF button was built from.
            assertNotNull("${bundle.name}: no $VIEWER_GIF_ACTION constant in $COMPOSER_ACTION", gif)
            val kept = (found.at - 1 downTo 1).first {
                code[it].opcode == Opcode.MOVE_RESULT_OBJECT && (code[it] as OneRegisterInstruction).registerA == found.gif
            }
            val handed = when (val call = code[kept - 1]) {
                is RegisterRangeInstruction -> (call.startRegister until call.startRegister + call.registerCount).toList()
                is FiveRegisterInstruction ->
                    listOf(call.registerC, call.registerD, call.registerE, call.registerF, call.registerG).take(call.registerCount)
                else -> emptyList()
            }
            val constant = code.indices.single { code[it].opcode == Opcode.SGET_OBJECT && code[it].reference() == gif }
            assertTrue("${bundle.name}: the GIF button's builder is handed $gif",
                constant < kept && (code[constant] as OneRegisterInstruction).registerA in handed)
            assertEquals("${bundle.name}: the sticker and GIF buttons share a builder", code[kept - 1].reference(),
                code[(found.at - 1 downTo 1).first {
                    code[it].opcode == Opcode.MOVE_RESULT_OBJECT && (code[it] as OneRegisterInstruction).registerA == found.sticker
                } - 1].reference())
        }
        return found
    }

    private fun viewer(bundle: File) {
        val name = bundle.name
        val found = viewerButtonsOf(bundle)
        val render = found.render
        val where = "$name: ${render.descriptor()}"
        assertTrue("$where: the hook's register is a button's", found.free != found.sticker && found.free != found.gif)
        assertTrue("$where: the hook's register isn't local", found.free < render.localRegisterCount())

        val bar = FixtureDex.classes(bundle, setOf(render.definingClass)).values.single()
        val context = PatchContexts.of(listOf(bar))
        val method = context.mutableClassDefBy(bar.type).methods.single { it.descriptor() == render.descriptor() }
        val original = method.implementation!!.instructions.toList()
        val at = found.at
        assertEquals("$where: the hook follows a kept button", Opcode.MOVE_RESULT_OBJECT, original[at - 1].opcode)

        method.holdViewerButtons(found)
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains five instructions", original.size + 5, patched.size)
        assertEquals("$where: Facebook's code up to the buttons stays", original.take(at).map { it.opcode },
            patched.take(at).map { it.opcode })
        assertEquals("$where: the extension is asked", HOLDS_VIEWER_BUTTONS, patched[at].reference())
        assertEquals("$where: its answer", found.free, (patched[at + 1] as OneRegisterInstruction).registerA)
        val check = patched[at + 2]
        assertEquals("$where: a no keeps the buttons", Opcode.IF_EQZ, check.opcode)
        assertEquals("$where: the check reads the answer", found.free, (check as OneRegisterInstruction).registerA)
        assertEquals("$where: and skips to Facebook's next instruction", at + 5,
            (check as BuilderOffsetInstruction).target.location.index)
        val cleared = listOf(patched[at + 3], patched[at + 4])
        assertTrue("$where: a yes clears with literal zeros", cleared.all {
            it.opcode in setOf(Opcode.CONST_4, Opcode.CONST_16) && (it as NarrowLiteralInstruction).narrowLiteral == 0
        })
        assertEquals("$where: both buttons", setOf(found.sticker, found.gif),
            cleared.map { (it as OneRegisterInstruction).registerA }.toSet())
        assertEquals("$where: Facebook's code after the buttons stays", original.drop(at).map { it.opcode },
            patched.drop(at + 5).map { it.opcode })
    }

    private fun videoComposer(bundle: File) {
        val row = viewerButtonsOf(bundle).render
        if (videoCommentBarRenders(holders(bundle, VIDEO_COMMENT_BAR), row).isEmpty()) return inlineVideoComposer(bundle, row)
        val render = videoCommentBar(holders(bundle, VIDEO_COMMENT_BAR), row)
        val where = "${bundle.name}: ${render.descriptor()}"
        assertNotEquals("$where: the bar was expected in another class than its button row",
            row.definingClass, render.definingClass)
        val bar = FixtureDex.classes(bundle, setOf(render.definingClass)).values.single()
        val context = PatchContexts.of(listOf(bar))
        val method = context.mutableClassDefBy(bar.type).methods.single { it.descriptor() == render.descriptor() }
        val original = method.implementation!!.instructions.toList()

        method.hideVideoCommentComposer()
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains five instructions", original.size + 5, patched.size)
        assertEquals("$where: the extension is asked first", HIDES_VIDEO_COMMENT_COMPOSER, patched[0].reference())
        assertEquals("$where: its answer", 0, (patched[1] as OneRegisterInstruction).registerA)
        assertEquals("$where: a no goes on to Facebook", Opcode.IF_EQZ, patched[2].opcode)
        assertEquals("$where: and lands on Facebook's first instruction", 5,
            (patched[2] as BuilderOffsetInstruction).target.location.index)
        assertEquals("$where: a yes returns nothing", listOf(Opcode.CONST_4, Opcode.RETURN_OBJECT),
            patched.subList(3, 5).map { it.opcode })
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(5).map { it.opcode })
    }

    /** 585: the bar is built inside the player chrome's own method and handed alone to one call that takes null. */
    private fun inlineVideoComposer(bundle: File, row: Method) {
        val found = inlineCommentBar(holders(bundle, VIDEO_COMMENT_BAR), row)
        val where = "${bundle.name}: ${found.render.descriptor()} at ${found.at}"
        assertNotEquals("$where: the bar was expected in another class than its button row",
            row.definingClass, found.render.definingClass)
        val code = found.render.implementation!!.instructions.toList()
        val writers = found.render.writersReaching(found.at, found.bar)
        assertTrue("$where: the bar's register is set on every way in ($writers)", -1 !in writers)
        assertTrue("$where: a literal null already reaches the call ($writers)", writers.any {
            code[it].opcode in setOf(Opcode.CONST_4, Opcode.CONST_16) && (code[it] as NarrowLiteralInstruction).narrowLiteral == 0
        })
        val owner = FixtureDex.classes(bundle, setOf(found.render.definingClass)).values.single()
        fun makesRow(called: MethodReference) = owner.methods.any { m ->
            m.descriptor() == called.descriptor() && m.implementation?.instructions?.any {
                it.opcode == Opcode.NEW_INSTANCE && ((it as ReferenceInstruction).reference as TypeReference).type == row.definingClass
            } == true
        }
        assertTrue("$where: and so does a builder of the row's own class ($writers)", writers.any {
            it > 0 && code[it].opcode == Opcode.MOVE_RESULT_OBJECT &&
                ((code[it - 1] as? ReferenceInstruction)?.reference as? MethodReference)?.let(::makesRow) == true
        })

        val context = PatchContexts.of(listOf(owner))
        val method = context.mutableClassDefBy(owner.type).methods.single { it.descriptor() == found.render.descriptor() }
        val original = method.implementation!!.instructions.toList()
        method.hideInlineCommentBar(found)
        val patched = method.implementation!!.instructions.toList()
        val at = found.at
        fun shape(list: List<Instruction>) = list.filter { it.opcode != Opcode.NOP }
            .map { if (it.opcode in setOf(Opcode.GOTO_16, Opcode.GOTO_32)) Opcode.GOTO else it.opcode }
        assertEquals("$where gains four instructions", shape(original).size + 4, shape(patched).size)
        assertEquals("$where: the extension is asked first", HIDES_VIDEO_COMMENT_COMPOSER, patched[at].reference())
        assertEquals("$where: into a free register", found.free, (patched[at + 1] as OneRegisterInstruction).registerA)
        assertEquals("$where: a no goes on to Facebook", Opcode.IF_EQZ, patched[at + 2].opcode)
        assertEquals("$where: reading that answer", found.free, (patched[at + 2] as OneRegisterInstruction).registerA)
        assertEquals("$where: and lands on Facebook's call", at + 4, (patched[at + 2] as BuilderOffsetInstruction).target.location.index)
        val clear = patched[at + 3]
        assertTrue("$where: a yes clears the bar with a literal null",
            clear.opcode in setOf(Opcode.CONST_4, Opcode.CONST_16) && (clear as NarrowLiteralInstruction).narrowLiteral == 0)
        assertEquals("$where: in the bar's own register", found.bar, (clear as OneRegisterInstruction).registerA)
        assertEquals("$where: Facebook's call follows", original[at].reference(), patched[at + 4].reference())
        assertEquals("$where: Facebook's code stays", shape(original), shape(patched.take(at) + patched.drop(at + 4)))
        val flow = ControlFlow.of(method)
        val into = patched.indices.filter { at in flow.normal[it] || at in flow.exceptional[it] }
        assertEquals("$where: only the instruction before runs into the hook", listOf(at - 1), into)
    }

    private fun emojiRow(bundle: File) {
        val check = emojiRowCheck(holders(bundle, EMOJI_ROW))
        assertNotNull("${bundle.name}: the pre-input socket's applies check wasn't found", check)
        val where = "${bundle.name}: ${check!!.descriptor()}"
        val owner = FixtureDex.classes(bundle, setOf(check.definingClass)).values.single()
        val context = PatchContexts.of(listOf(owner))
        val method = context.mutableClassDefBy(owner.type).methods.single { it.descriptor() == check.descriptor() }
        val original = method.implementation!!.instructions.toList()
        val number = method.implementation!!.registerCount - 1

        method.holdEmojiRow()
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains six instructions", original.size + 6, patched.size)
        assertEquals("$where: Meta AI's pills skip the hook", Opcode.IF_NEZ, patched[0].opcode)
        assertEquals("$where: on the plugin's number", number, (patched[0] as OneRegisterInstruction).registerA)
        assertEquals("$where: and land on Facebook's first instruction", 6,
            (patched[0] as BuilderOffsetInstruction).target.location.index)
        assertEquals("$where: the emoji row asks the extension", HOLDS_EMOJI_ROW, patched[1].reference())
        assertEquals("$where: its answer", 0, (patched[2] as OneRegisterInstruction).registerA)
        assertEquals("$where: a no goes on to Facebook", 6, (patched[3] as BuilderOffsetInstruction).target.location.index)
        assertEquals("$where: a yes answers no", listOf(Opcode.CONST_4, Opcode.RETURN), patched.subList(4, 6).map { it.opcode })
        assertEquals("$where: Facebook's code stays", original.map { it.opcode }, patched.drop(6).map { it.opcode })
    }

    private fun commentBox(bundle: File) {
        val found = commentBoxBackground(holders(bundle, COMMENT_BOX_INIT))
        assertNotNull("${bundle.name}: the comment box's constructor wasn't found", found)
        val where = "${bundle.name}: ${found!!.init.descriptor()}"
        val owner = FixtureDex.classes(bundle, setOf(found.init.definingClass)).values.single()
        val context = PatchContexts.of(listOf(owner))
        val method = context.mutableClassDefBy(owner.type).methods.single { it.descriptor() == found.init.descriptor() }
        val original = method.implementation!!.instructions.toList()
        assertEquals("$where: the theme's drawable and the top border resource",
            listOf("setBackground", "setBackgroundResource"),
            found.calls.map { ((original[it] as ReferenceInstruction).reference as MethodReference).name })
        // The box is this: p0 itself, or one copy of it made before anything else writes that register.
        val self = method.localRegisterCount()
        if (found.init.name == "<init>") {
            val superCall = original.indexOfFirst {
                it.opcode == Opcode.INVOKE_DIRECT && ((it as ReferenceInstruction).reference as MethodReference).let { called ->
                    called.name == "<init>" && called.definingClass == owner.superclass
                }
            }
            val copies = setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16)
            val writers = method.writersReaching(superCall, found.box)
            assertTrue("$where: v${found.box} isn't this", found.box == self && writers == listOf(-1) ||
                writers.singleOrNull()?.let { at ->
                    original[at].opcode in copies && (original[at] as TwoRegisterInstruction).registerB == self
                } == true)
        } else {
            // 588's Android 9 build: a private helper the constructor calls on the box, on its own this.
            assertTrue("$where isn't a private instance method", AccessFlags.PRIVATE.isSet(found.init.accessFlags) &&
                !AccessFlags.STATIC.isSet(found.init.accessFlags))
            assertEquals("$where: the box is the helper's this", self, found.box)
            found.calls.forEach { assertEquals("$where: this kept up to $it", listOf(-1), method.writersReaching(it, self)) }
            val init = owner.methods.single { it.name == "<init>" && holdsString(it, COMMENT_BOX_INIT) }
            assertTrue("$where: the constructor doesn't call the helper", init.implementation!!.instructions.any {
                ((it as? ReferenceInstruction)?.reference as? MethodReference)?.descriptor() == found.init.descriptor()
            })
        }

        method.flattenCommentBox(found)
        val patched = method.implementation!!.instructions.toList()
        assertEquals("$where gains one call per background", original.size + found.calls.size, patched.size)
        val flow = ControlFlow.of(method)
        val hooks = found.calls.mapIndexed { n, call -> call + 1 + n }
        for (at in hooks) {
            val hook = patched[at]
            assertEquals("$where: the extension is called at $at", Opcode.INVOKE_STATIC_RANGE, hook.opcode)
            assertEquals("$where: the box's line goes through the extension", FLATTEN_COMMENT_BOX, hook.reference())
            assertEquals("$where: with the box", found.box, (hook as RegisterRangeInstruction).startRegister)
            assertEquals("$where: and nothing else", 1, hook.registerCount)
            assertTrue("$where: right after a background call",
                ((patched[at - 1] as ReferenceInstruction).reference as MethodReference).name in BACKGROUND_SETTERS)
            val into = patched.indices.filter { at in flow.normal[it] || at in flow.exceptional[it] }
            assertEquals("$where: only the background call runs into the hook at $at", listOf(at - 1), into)
        }
        assertEquals("$where: Facebook's code stays", original.opcodes(), patched.filterIndexed { i, _ -> i !in hooks }.opcodes())
    }

    private fun socketLine(bundle: File) {
        val found = socketBackground(holders(bundle, EMOJI_ROW))
        assertNotNull("${bundle.name}: the pre-input socket's background wasn't found", found)
        val where = "${bundle.name}: ${found!!.render.descriptor()}"
        val owner = FixtureDex.classes(bundle, setOf(found.render.definingClass)).values.single()
        val context = PatchContexts.of(listOf(owner))
        val method = context.mutableClassDefBy(owner.type).methods.single { it.descriptor() == found.render.descriptor() }
        val original = method.implementation!!.instructions.toList()
        val load = (original[found.moveResult - 1] as ReferenceInstruction).reference as MethodReference
        assertEquals("$where: the drawable comes from the context", "getDrawable", load.name)
        val id = original[found.moveResult - 2]
        assertEquals("$where: the line's drawable, loaded right before", Opcode.CONST, id.opcode)

        method.flattenSocketLine(found)
        val patched = method.implementation!!.instructions.toList()
        val at = found.moveResult + 1
        assertEquals("$where gains two instructions", original.size + 2, patched.size)
        val hook = patched[at]
        assertEquals("$where: the socket's drawable goes through the extension", FLATTEN_SOCKET_LINE, hook.reference())
        assertEquals("$where: as a range", Opcode.INVOKE_STATIC_RANGE, hook.opcode)
        assertEquals("$where: with the drawable", found.register, (hook as RegisterRangeInstruction).startRegister)
        assertEquals("$where: and its answer back in the same register", Opcode.MOVE_RESULT_OBJECT, patched[at + 1].opcode)
        assertEquals("$where: the same register", found.register, (patched[at + 1] as OneRegisterInstruction).registerA)
        val flow = ControlFlow.of(method)
        val into = patched.indices.filter { at in flow.normal[it] || at in flow.exceptional[it] }
        assertEquals("$where: only the drawable's move-result runs into the hook", listOf(at - 1), into)
        assertEquals("$where: Facebook's code stays", original.opcodes(), (patched.take(at) + patched.drop(at + 2)).opcodes())
    }

    /**
     * Puts [part] into [method] and returns each block it added, in order. Whatever the block, the
     * code around it stays Facebook's, its jumps land on the instruction after it, and only the
     * instruction before it runs into it. [sizes] gives each block's length, left out for one block.
     */
    private fun added(where: String, method: MutableMethod, part: HideRepliesPart, sizes: List<Int>? = null): List<List<Instruction>> {
        val original = method.implementation!!.instructions.toList()
        method.insertAll(part.insertions)
        val patched = method.implementation!!.instructions.toList()
        // A payload's alignment nop comes or goes when the code before it changes by an odd number of
        // units (585's Android 9 sender widens a goto), so nops are left out of the counts.
        fun List<Instruction>.withoutNops() = filter { it.opcode != Opcode.NOP }
        val lengths = sizes ?: listOf(patched.withoutNops().size - original.withoutNops().size)
        assertEquals("$where: one length for each place", part.insertions.size, lengths.size)
        assertEquals("$where gains the blocks alone", original.withoutNops().size + lengths.sum(), patched.withoutNops().size)
        val flow = ControlFlow.of(method)
        var shift = 0
        val blocks = part.insertions.sortedBy { it.at }.zip(lengths).map { (insertion, length) ->
            val start = insertion.at + shift
            shift += length
            val block = patched.subList(start, start + length)
            block.filterIsInstance<BuilderOffsetInstruction>().forEach {
                assertEquals("$where: the block at $start jumps to Facebook's next instruction", start + length, it.target.location.index)
            }
            patched.indices.filter { it != start - 1 && start in flow.normal[it] }.let {
                assertEquals("$where: only the instruction before runs into the block at $start", emptyList<Int>(), it)
            }
            block.toList() to start
        }
        val facebooks = patched.indices.filter { index -> blocks.none { (block, start) -> index in start until start + block.size } }
        assertEquals("$where: Facebook's code stays", original.withoutNops().opcodes(), facebooks.map { patched[it] }.withoutNops().opcodes())
        return blocks.map { it.first }
    }

    private fun Instruction.literal() = (this as NarrowLiteralInstruction).narrowLiteral

    private fun hideReplies(bundle: File) {
        val name = bundle.name
        val updates = holders(bundle, EXPAND_REPLIES).flatMap { methodsHolding(it, EXPAND_REPLIES) }
        val classes = { types: Set<String> -> FixtureDex.classes(bundle, types) }
        val flag = replyThreads(holders(bundle, COMMENT_SECTION), updates, classes).flag
        val drawn = commentDraw(holders(bundle, COMMENT_SECTION))
        val tap = replyRowTap(holders(bundle, VIEW_MORE_REPLIES))
        val collapsedHolders = holders(bundle, COLLAPSED_REPLIES)

        // As the patch has them when it looks: the comment hook and the whole-row hook are already in.
        val hooked = PatchContexts.of(classes(setOf(drawn.render.definingClass, tap.render.definingClass)).values.toList())
        fun hookedMethod(method: Method) =
            hooked.mutableClassDefBy(method.definingClass).methods.single { it.descriptor() == method.descriptor() }
        val draw = hookedMethod(drawn.render).apply { hideComments(drawn) }
        val row = hookedMethod(tap.render).apply { tapWholeReplyRow(tap) }

        assertNull("$name: a build these places don't fit keeps the rest of the patch",
            hideRepliesParts(updates.single(), flag, draw, emptyList(), row, classes))
        val parts = findHideRepliesParts(updates.single(), flag, draw, collapsedHolders, row, classes)
        // 589 loads the row's arrow in a helper of the row (arm64 `LX/0Cei;->A08`), a sixth place.
        val arrowHelper = name in ARROW_HELPERS
        assertEquals("$name: the places", if (arrowHelper) 6 else 5, parts.size)
        val (state, sender, section, list, words) = parts.let { listOf(it[0], it[1], it[2], it[3], it[4]) }
        val rest = PatchContexts.of(classes(setOf(state.method.definingClass, sender.method.definingClass, list.method.definingClass)).values.toList())
        fun restMethod(method: Method) =
            rest.mutableClassDefBy(method.definingClass).methods.single { it.descriptor() == method.descriptor() }
        val field = { it: FieldReference -> "${it.definingClass}->${it.name}:${it.type}" }

        // The state answers the number by writing the flag false, and nothing else runs.
        val stateWhere = "$name: ${state.method.descriptor()}"
        val switchRead = state.method.implementation!!.instructions.first { it.opcode == Opcode.IGET }
        val (stateBlock) = added(stateWhere, restMethod(state.method), state, listOf(6))
        assertEquals("$stateWhere: the shape", listOf(Opcode.IGET, Opcode.CONST_16, Opcode.IF_NE, Opcode.CONST_4, Opcode.IPUT_BOOLEAN, Opcode.RETURN_VOID),
            stateBlock.map { it.opcode })
        assertEquals("$stateWhere: reads the number the switch reads", switchRead.reference(), stateBlock[0].reference())
        assertEquals("$stateWhere: the number", HIDE_REPLIES, stateBlock[1].literal())
        assertEquals("$stateWhere: writes false", 0, stateBlock[3].literal())
        assertEquals("$stateWhere: into the reply flag", field(flag), stateBlock[4].reference())

        // The sender takes expand's arm for the number, then sends the number in place of expand's.
        val senderWhere = "$name: ${sender.method.descriptor()}"
        val inlined = expandInlined(name)
        // 589's Android 9 sender (`LX/0bXx;->invoke`) copies the lambda down first, then keeps what
        // the factory makes in that copy, so past the build the kind is read off the parameter.
        val stockSender = sender.method.implementation!!.instructions.toList()
        val lambdaCopy = stockSender.first().takeIf { it.opcode in setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16) }
            as TwoRegisterInstruction?
        val copyOverwritten = lambdaCopy != null && stockSender.indices.any { at ->
            stockSender[at].opcode == Opcode.MOVE_RESULT_OBJECT && (stockSender[at] as OneRegisterInstruction).registerA == lambdaCopy.registerA &&
                ((stockSender.getOrNull(at - 1) as? ReferenceInstruction)?.reference as? MethodReference)
                    ?.parameterTypes?.map { it.toString() } == listOf("[Ljava/lang/Object;")
        }
        val (toArm, block) = added(senderWhere, restMethod(sender.method), sender,
            listOf(3, (if (inlined) 6 else 4) + (if (copyOverwritten) 1 else 0)))
        val toUpdate = if (!copyOverwritten) block else {
            assertEquals("$senderWhere: copies the lambda from the parameter again", Opcode.MOVE_OBJECT_FROM16, block[0].opcode)
            val copied = block[0] as TwoRegisterInstruction
            assertEquals("$senderWhere: from the parameter the sender copied it from", lambdaCopy!!.registerB, copied.registerB)
            assertEquals("$senderWhere: and reads the kind off it", copied.registerA, (block[1] as TwoRegisterInstruction).registerB)
            block.drop(1)
        }
        assertEquals("$senderWhere: the switch's shape", listOf(Opcode.CONST_16, Opcode.IF_NE, Opcode.CONST_16), toArm.map { it.opcode })
        assertEquals("$senderWhere: looks for the number", HIDE_REPLIES, toArm[0].literal())
        // The arm taken is the stock switch's arm that reaches "expand replies" before another arm
        // starts: 7 up to 585, 70 in 585's Android 9 merged lambda, 22 in 586's (`LX/0mfF;->invoke` arm64).
        val senderCode = sender.method.implementation!!.instructions.toList()
        val senderAddresses = senderCode.runningFold(0) { address, instruction -> address + instruction.codeUnits }
        val senderSwitch = senderCode.indexOfFirst { it.opcode == Opcode.PACKED_SWITCH || it.opcode == Opcode.SPARSE_SWITCH }
        val senderPayload = senderCode[senderAddresses.indexOf(senderAddresses[senderSwitch] +
            (senderCode[senderSwitch] as com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction).codeOffset)]
            as com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
        val senderArms = senderPayload.switchElements.associate { it.key to senderAddresses.indexOf(senderAddresses[senderSwitch] + it.offset) }
        val expandNamed = senderCode.indexOfFirst { (it.reference() ?: "") == EXPAND_REPLIES }
        val expandArm = senderArms[toArm[2].literal()] ?: -1
        assertTrue("$senderWhere: takes an arm of the switch", expandArm > senderSwitch)
        assertTrue("$senderWhere: takes the arm that names the update",
            expandArm <= expandNamed && senderArms.values.none { it in expandArm + 1..expandNamed })
        // With one low register free at the build (585's and 586's merged lambdas), the number is
        // compared by subtracting it.
        val merged = toUpdate[1].opcode == Opcode.ADD_INT_LIT16
        if (merged) {
            assertEquals("$senderWhere: the update's shape", listOf(Opcode.IGET, Opcode.ADD_INT_LIT16, Opcode.IF_NEZ, Opcode.CONST_16), toUpdate.take(4).map { it.opcode })
            assertEquals("$senderWhere: looks for the number", -HIDE_REPLIES, toUpdate[1].literal())
            val read = (toUpdate[0] as TwoRegisterInstruction).registerA
            assertEquals("$senderWhere: subtracts it from what it read", listOf(read, read),
                (toUpdate[1] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
            assertEquals("$senderWhere: tests the difference", read, (toUpdate[2] as OneRegisterInstruction).registerA)
        } else {
            assertEquals("$senderWhere: the update's shape", listOf(Opcode.IGET, Opcode.CONST_16, Opcode.IF_NE, Opcode.CONST_16), toUpdate.take(4).map { it.opcode })
            assertEquals("$senderWhere: looks for the number", HIDE_REPLIES, toUpdate[1].literal())
        }
        assertEquals("$senderWhere: sends the number", HIDE_REPLIES, toUpdate[3].literal())
        val kind = toUpdate[0].reference()
        // Up to 586 the sender reads the number into its switch first thing. 587's sender is a
        // static (lambda, int) method switching on the int, which the lambda's invoke reads from
        // the field and hands over.
        // 589's Android 9 sender (`LX/0bXx;->invoke`) copies the lambda down first and reads off the copy.
        val opening = sender.method.implementation!!.instructions.take(2).let { (first, second) ->
            if (first.opcode in setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16)) second else first
        }
        val switchKind = if (opening.opcode == Opcode.IGET) opening.reference() else {
            val lambdaType = sender.method.definingClass
            val invoke = classes(setOf(lambdaType)).getValue(lambdaType).methods.single { it.name == "invoke" && it.implementation != null }
            val invokeCode = invoke.implementation!!.instructions.toList()
            assertTrue("$senderWhere: the lambda's invoke hands the sender its number",
                invokeCode.any { (it.reference() ?: "").startsWith("$lambdaType->${sender.method.name}(") })
            invokeCode.first { it.opcode == Opcode.IGET }.reference()
        }
        assertEquals("$senderWhere: reads what its switch reads", switchKind, kind)
        val built = restMethod(sender.method).implementation!!.instructions.toList()
        val sentNumber = (toUpdate[3] as OneRegisterInstruction).registerA
        if (!inlined) {
            val after = built.indexOf(toUpdate[3]) + 1
            // 590's Android 9 sender makes the update in the lambda's register right before the build,
            // so the hook sits in front of that new-instance, while the lambda is still there.
            val overwritten = name in LAMBDA_OVERWRITTEN
            assertEquals("$senderWhere: the hook sits in front of the lambda's overwrite", overwritten,
                built[after].opcode == Opcode.NEW_INSTANCE && (built[after] as OneRegisterInstruction).registerA == (toUpdate[0] as TwoRegisterInstruction).registerB)
            val builds = if (overwritten) after + 1 else after
            assertEquals("$senderWhere: into the register the update is built from", sentNumber, built[builds].namedRegisters().last())
        } else {
            // The factory took the Object[] alone, so the update is made again just past it, the way
            // the factory makes it, over the register Facebook keeps it in.
            val starts = built.indexOf(block[0])
            val stockBuild = built[starts - 2]
            val factory = (stockBuild as ReferenceInstruction).reference as MethodReference
            assertEquals("$senderWhere: right past a call to a factory of an Object[] alone",
                listOf("[Ljava/lang/Object;"), factory.parameterTypes.map { it.toString() })
            assertEquals("$senderWhere: and the move-result keeping what it made", Opcode.MOVE_RESULT_OBJECT, built[starts - 1].opcode)
            val kept = (built[starts - 1] as OneRegisterInstruction).registerA
            assertEquals("$senderWhere: then makes the update", listOf(Opcode.NEW_INSTANCE, Opcode.INVOKE_DIRECT), toUpdate.drop(4).map { it.opcode })
            assertEquals("$senderWhere: into that register", kept, (toUpdate[4] as OneRegisterInstruction).registerA)
            val made = (toUpdate[5] as ReferenceInstruction).reference as MethodReference
            assertEquals("$senderWhere: of the type the factory returns", factory.returnType, made.definingClass)
            assertEquals("$senderWhere: with the constructor taking the Object[] and the number",
                listOf("[Ljava/lang/Object;", "I"), made.parameterTypes.map { it.toString() })
            assertEquals("$senderWhere: from the Object[] the factory took and the number",
                listOf(kept, stockBuild.namedRegisters().single(), sentNumber), toUpdate[5].namedRegisters())
        }

        // The draw builds a second collapsed section after asking the extension.
        val drawWhere = "$name: ${draw.descriptor()}"
        val facebookDraw = draw.implementation!!.instructions.toList()
        val (drawBlock) = added(drawWhere, draw, section)
        val asked = drawBlock.indexOfFirst { it.reference() == DRAWS_HIDE_REPLIES_ROW }
        assertTrue("$drawWhere: asks the extension", asked >= 0)
        assertEquals("$drawWhere: answered by a skip", listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ), drawBlock.subList(asked + 1, asked + 3).map { it.opcode })
        val made = (drawBlock[asked + 3] as ReferenceInstruction).reference.toString()
        assertEquals("$drawWhere: then makes the section", Opcode.NEW_INSTANCE, drawBlock[asked + 3].opcode)
        assertEquals("$drawWhere: the section that draws the row", collapsedHolders.single { holder ->
            holder.methods.any { it.name == "<init>" && holdsString(it, COLLAPSED_REPLIES) }
        }.type, made)
        fun puts(code: List<Instruction>) = code.filter { it.opcode == Opcode.IPUT || it.opcode == Opcode.IPUT_OBJECT }
            .mapNotNull { it.reference() }.filter { it.startsWith("$made->") }.toSet()
        val facebookStart = facebookDraw.indexOfFirst { it.opcode == Opcode.NEW_INSTANCE && (it as ReferenceInstruction).reference.toString() == made }
        val facebookFills = puts(facebookDraw.drop(facebookStart))
        val ours = puts(drawBlock)
        assertEquals("$drawWhere: fills what Facebook fills but the preview rows", 1, (facebookFills - ours).size)
        assertTrue("$drawWhere: fills nothing Facebook doesn't", (ours - facebookFills).isEmpty())
        assertTrue("$drawWhere: keyed apart from the View replies row", drawBlock.any { (it as? ReferenceInstruction)?.reference?.toString() == HIDE_REPLIES_KEY })
        assertTrue("$drawWhere: starts its sender with the number", drawBlock.any { it.opcode == Opcode.CONST_16 && it.literal() == HIDE_REPLIES })
        // 589 starts the sender through a static (context, arm) factory, which has to hand both to its constructor.
        val factories = drawBlock.filter { makesSender(it, sender.method.definingClass) }
        assertEquals("$drawWhere: makes the sender through a factory", SENDER_FACTORIES.any { name.contains("-$it-") }, factories.isNotEmpty())
        factories.forEach { call ->
            val factory = (call as ReferenceInstruction).reference as MethodReference
            val body = classes(setOf(factory.definingClass)).getValue(factory.definingClass).methods.single {
                it.name == factory.name && it.parameterTypes.map(CharSequence::toString) == factory.parameterTypes.map(CharSequence::toString)
            }.implementation!!
            val factoryCode = body.instructions.toList()
            assertEquals("$drawWhere: ${factory.name} only makes the sender",
                listOf(Opcode.NEW_INSTANCE, Opcode.INVOKE_DIRECT, Opcode.RETURN_OBJECT), factoryCode.map { it.opcode })
            assertEquals("$drawWhere: ${factory.name} starts it with its context and arm",
                listOf(body.registerCount - 2, body.registerCount - 1), factoryCode[1].namedRegisters().drop(1))
        }
        assertEquals("$drawWhere: last hands the section over", Opcode.INVOKE_VIRTUAL, drawBlock.last().opcode)

        // The section marks a row it builds for the sender with a count of -1.
        val listWhere = "$name: ${list.method.descriptor()}"
        val listMethod = restMethod(list.method)
        val (listBlock) = added(listWhere, listMethod, list, listOf(9))
        assertEquals("$listWhere: the shape", listOf(Opcode.INSTANCE_OF, Opcode.IF_EQZ, Opcode.MOVE_OBJECT, Opcode.CHECK_CAST, Opcode.IGET,
            Opcode.ADD_INT_LIT16, Opcode.IF_NEZ, Opcode.CONST_16, Opcode.SGET_OBJECT), listBlock.map { it.opcode })
        assertEquals("$listWhere: looks at the sender's own number", kind, listBlock[4].reference())
        assertEquals("$listWhere: takes the number off", -HIDE_REPLIES, listBlock[5].literal())
        assertEquals("$listWhere: writes a count below any real one", -1, listBlock[7].literal())
        assertEquals("$listWhere: loads a kind", "Ljava/lang/Integer;", (listBlock[8].reference() ?: "").substringAfterLast(':'))
        val code = listMethod.implementation!!.instructions.toList()
        val init = code.indexOfFirst {
            it.opcode == Opcode.INVOKE_DIRECT_RANGE && (it as ReferenceInstruction).reference.toString().startsWith(row.definingClass + "-><init>")
        }
        val parameters = ((code[init] as ReferenceInstruction).reference as MethodReference).parameterTypes.map { it.toString() }
        val first = (code[init] as RegisterRangeInstruction).startRegister + 1
        assertEquals("$listWhere: writes the row's count", first + parameters.indexOf("I"), (listBlock[7] as OneRegisterInstruction).registerA)
        assertEquals("$listWhere: writes the row's kind", first + parameters.indexOf("Ljava/lang/Integer;"), (listBlock[8] as OneRegisterInstruction).registerA)

        // The row swaps its words and its arrow on that count.
        val rowWhere = "$name: ${row.descriptor()}"
        val wordsBlock: List<Instruction>
        val arrowBlock: List<Instruction>
        val arrowCode: List<Instruction>
        if (!arrowHelper) {
            val (inWords, inArrow) = added(rowWhere, row, words, listOf(5, 3))
            wordsBlock = inWords
            arrowBlock = inArrow
            arrowCode = row.implementation!!.instructions.toList()
        } else {
            wordsBlock = added(rowWhere, row, words, listOf(5)).single()
            val helperPart = parts[5]
            val helper = hookedMethod(helperPart.method)
            val helperWhere = "$name: ${helper.descriptor()}"
            assertEquals("$helperWhere: a method of the row", row.definingClass, helper.definingClass)
            assertTrue("$helperWhere: the row's render calls it", row.implementation!!.instructions.any {
                (it.reference() ?: "") == helper.descriptor()
            })
            // The helper writes over its this before the arrow, so the count is read into a low local first
            // thing and the arrow tests that local, which nothing else writes on the way.
            val self = helper.localRegisterCount()
            val (entry, test) = added(helperWhere, helper, helperPart, listOf(2, 2))
            assertEquals("$helperWhere: its this is moved within reach first thing", Opcode.MOVE_OBJECT_FROM16, entry[0].opcode)
            assertEquals("$helperWhere: from its this", self, (entry[0] as TwoRegisterInstruction).registerB)
            val held = (entry[0] as TwoRegisterInstruction).registerA
            assertEquals("$helperWhere: the count is read from there", listOf(held, held), (entry[1] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
            assertEquals("$helperWhere: the arrow's shape", listOf(Opcode.IF_GEZ, Opcode.SGET_OBJECT), test.map { it.opcode })
            assertEquals("$helperWhere: on that count", held, (test[0] as OneRegisterInstruction).registerA)
            val helperCode = helper.implementation!!.instructions.toList()
            assertEquals("$helperWhere: nothing else writes it on the way", listOf(helperCode.indexOf(entry[1])),
                helper.writersReaching(helperCode.indexOf(test[0]), held))
            arrowBlock = listOf(entry[1]) + test
            arrowCode = helperCode
        }
        assertEquals("$rowWhere: the words' shape", listOf(Opcode.IGET, Opcode.IF_GEZ, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.MOVE_OBJECT_FROM16),
            wordsBlock.map { it.opcode })
        assertEquals("$rowWhere: the extension's words", HIDE_REPLIES_WORDS, wordsBlock[2].reference())
        // 589 arm64's render joins its spoken text right after a call: the words go past that call's
        // move-result, never between the two (ART rejects the class, a branch can't land on one either).
        val rowCode = row.implementation!!.instructions.toList()
        val afterWords = rowCode[rowCode.indexOf(wordsBlock.last()) + 1]
        assertTrue("$rowWhere: the words come between a call and its ${afterWords.opcode}",
            afterWords.opcode !in RESULT_MOVES)
        assertEquals("$rowWhere: the arrow's shape", listOf(Opcode.IGET, Opcode.IF_GEZ, Opcode.SGET_OBJECT), arrowBlock.map { it.opcode })
        assertEquals("$rowWhere: both read the count", wordsBlock[0].reference(), arrowBlock[0].reference())
        val arrowLoad = arrowBlock[2]
        val icons = classes(setOf((arrowLoad as ReferenceInstruction).reference.toString().substringAfterLast(':'))).values.single()
        assertEquals("$rowWhere: the arrow points up", enumConstant(icons, CHEVRON_UP), arrowLoad.reference())
        assertEquals("$rowWhere: right after Facebook loads the arrow pointing down", enumConstant(icons, CHEVRON_DOWN),
            arrowCode[arrowCode.indexOf(if (arrowHelper) arrowBlock[1] else arrowBlock[0]) - 1].reference())
    }

    @Test
    fun `each declared build can close an open reply thread with a Hide replies row`() = bundles { bundle ->
        hideReplies(bundle)
    }

    @Test
    fun `each declared build can keep the emoji row out from over the comment box`() = bundles { bundle ->
        emojiRow(bundle)
    }

    @Test
    fun `each declared build can take the line off the top of the comment box`() = bundles { bundle ->
        commentBox(bundle)
    }

    @Test
    fun `each declared build can take the line off the top of the socket over the comment box`() = bundles { bundle ->
        socketLine(bundle)
    }

    @Test
    fun `each declared build keeps the thumbs-down out from under a comment`() = bundles { bundle ->
        dislike(bundle)
    }

    @Test
    fun `each declared build can keep Like out of the row under a comment`() = bundles { bundle ->
        like(bundle)
    }

    @Test
    fun `each declared build can keep Reply out of the row under a comment`() = bundles { bundle ->
        reply(bundle)
    }

    @Test
    fun `each declared build keeps a feed post's inline comments out from under its buttons`() = bundles { bundle ->
        post(bundle)
    }

    @Test
    fun `each declared build can hide the full-screen video comment composer`() = bundles { bundle ->
        videoComposer(bundle)
    }

    @Test
    fun `each declared build keeps the GIF and sticker buttons out of the video viewer's comment bar`() = bundles { bundle ->
        viewer(bundle)
    }

    @Test
    fun `each declared build asks before View more replies picks which part of it takes a tap`() = bundles { bundle ->
        replyRow(bundle, VIEW_MORE_REPLIES)
    }

    @Test
    fun `each declared build asks before the View more replies row under a feed post picks which part of it takes a tap`() =
        bundles { bundle ->
            val row = replyRow(bundle, FEED_VIEW_MORE_REPLIES)
            val sheet = replyRowTap(holders(bundle, VIEW_MORE_REPLIES))
            assertTrue("${bundle.name}: the feed row isn't the comment sheet's", row.render.definingClass != sheet.render.definingClass)
            val sheetAsks = sheet.render.implementation!!.instructions.toList()[sheet.kept - 1].reference()
            val feedAsks = row.render.implementation!!.instructions.toList()[row.kept - 1].reference()
            assertEquals("${bundle.name}: both rows read the same server answer", sheetAsks, feedAsks)
        }

    @Test
    fun `each declared build asks before the View more replies pager under an open thread picks which part of it takes a tap`() =
        bundles { bundle ->
            val sheet = replyRowTap(holders(bundle, VIEW_MORE_REPLIES))
            val found = threadPagerTap(holders(bundle, COMMENT_LIST), sheet) { types -> FixtureDex.classes(bundle, types) }
            val pager = hookedRow(bundle, found)
            assertNotEquals("${bundle.name}: the pager isn't the View replies row", sheet.render.definingClass,
                pager.render.definingClass)
            val sheetAsks = sheet.render.implementation!!.instructions.toList()[sheet.kept - 1].reference()
            val pagerAsks = pager.render.implementation!!.instructions.toList()[pager.kept - 1].reference()
            assertEquals("${bundle.name}: both rows read the same server answer", sheetAsks, pagerAsks)
            val list = holders(bundle, COMMENT_LIST).single { holder ->
                holder.methods.any { it.name == "<init>" && holdsString(it, COMMENT_LIST) }
            }
            assertTrue("${bundle.name}: the thread's list makes the pager", list.methods.any { method ->
                method.implementation?.instructions?.any {
                    it.opcode == Opcode.NEW_INSTANCE && it.reference() == pager.render.definingClass
                } == true
            })
        }

    @Test
    fun `each declared build hands the extension the View more replies pager under an open thread first in its render`() =
        bundles { bundle ->
            val sheet = replyRowTap(holders(bundle, VIEW_MORE_REPLIES))
            val found = threadPagerTap(holders(bundle, COMMENT_LIST), sheet) { types -> FixtureDex.classes(bundle, types) }
            val render = found.render
            val where = "${bundle.name}: ${render.descriptor()}"
            assertTrue("$where: the render is the pager's own", !AccessFlags.STATIC.isSet(render.accessFlags))
            val pager = FixtureDex.classes(bundle, setOf(render.definingClass)).values.single()
            assertTrue("$where: the pager keeps a loader in a field", pager.fields.any { it.type == FUNCTION0 })

            // The extension finds the loader by the captures it names, so the list must make exactly one such loader.
            // 588's pager also keeps a lambda logging that it was seen, naming the list and depth but no model adapter.
            val list = holders(bundle, COMMENT_LIST).single { holder ->
                holder.methods.any { it.name == "<init>" && holdsString(it, COMMENT_LIST) }
            }
            val made = list.methods.flatMap { method ->
                method.implementation?.instructions?.filter { it.opcode == Opcode.NEW_INSTANCE }?.mapNotNull { it.reference() }.orEmpty()
            }.toSet()
            val loaders = FixtureDex.classes(bundle, made).values.filter { type ->
                FUNCTION0 in type.interfaces && type.fields.any { it.name == "\$paginableList" } &&
                    type.fields.any { it.name == "\$depth" && it.type == "I" } && type.fields.any { it.name == "\$modelAdapter" }
            }
            assertEquals("${bundle.name}: the list makes one page loader naming its list, depth and model adapter", 1, loaders.size)
            assertTrue("${bundle.name}: the loader runs as a no-argument invoke", loaders.single().methods.any {
                it.name == "invoke" && it.parameterTypes.isEmpty()
            })
            // Show hidden comments (#678) tells the View hidden comments row from the other pagers by this capture.
            assertTrue("${bundle.name}: the loader marks a View hidden comments row as folded", loaders.single().fields.any {
                it.name == "\$isFoldedPager" && it.type == "Z"
            })

            val context = PatchContexts.of(listOf(pager))
            val method = context.mutableClassDefBy(pager.type).methods.single { it.descriptor() == render.descriptor() }
            val original = method.implementation!!.instructions.toList()
            method.tapWholeReplyRow(found)
            method.loadRestOfThread()
            val patched = method.implementation!!.instructions.toList()
            assertEquals("$where gains three instructions", original.size + 3, patched.size)
            assertEquals("$where: the extension is asked first, with a range call", Opcode.INVOKE_STATIC_RANGE, patched[0].opcode)
            assertEquals("$where: about the pager", LOAD_REST_OF_THREAD, patched[0].reference())
            val words = render.parameterTypes.map { if (it.toString() == "J" || it.toString() == "D") 2 else 1 }.sum()
            assertEquals("$where: with the pager itself", listOf(method.implementation!!.registerCount - words - 1, 1),
                (patched[0] as RegisterRangeInstruction).let { listOf(it.startRegister, it.registerCount) })
            assertEquals("$where: the tap hook still follows Facebook's answer", VIEW_MORE_REPLIES_TEXT_ONLY,
                patched[found.kept + 2].reference())
            assertEquals("$where: Facebook's code stays", original.opcodes(),
                (patched.drop(1).take(found.kept + 1) + patched.drop(found.kept + 4)).opcodes())
        }

    @Test
    fun `each declared build asks about each comment before the comment section draws it`() = bundles { bundle ->
        comments(bundle)
    }

    @Test
    fun `each declared build can build the comment list again when the search words change`() = bundles { bundle ->
        commentFilters(bundle)
    }

    @Test
    fun `each declared build opens every reply thread through the comment section's first state`() = bundles { bundle ->
        replies(bundle)
    }

    @Test
    fun `each declared build keeps Related groups out from under a post's comments`() = bundles { bundle ->
        bottom(bundle)
    }

    @Test
    fun `each declared build keeps the GIF and sticker buttons out and the reaction picker closed`() = bundles { bundle ->
        buttons(bundle)
        picker(bundle)
    }
}
