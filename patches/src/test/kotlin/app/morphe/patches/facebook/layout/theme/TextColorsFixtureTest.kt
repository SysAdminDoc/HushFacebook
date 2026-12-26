/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.layout.theme

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.downloads.video.GRAPHQL_MEDIA
import app.morphe.patches.facebook.downloads.video.GRAPHQL_STORY
import app.morphe.patches.facebook.downloads.video.GRAPHQL_STORY_ATTACHMENT
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.actionrow.LIST
import app.morphe.patches.facebook.feed.actionrow.SAVE_TAG
import app.morphe.patches.facebook.feed.actionrow.actionRow
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.postprompts.PILLS_BLING_BAR
import app.morphe.patches.facebook.feed.posttext.FEED_TITLE_TRACE
import app.morphe.patches.facebook.feed.posttext.TRANSLATION_TEXT
import app.morphe.patches.facebook.feed.posttext.TRAY_NAME_KEY
import app.morphe.patches.facebook.feed.posttext.callerShaped
import app.morphe.patches.facebook.feed.posttext.findFeedNamePuts
import app.morphe.patches.facebook.feed.posttext.findTrayNames
import app.morphe.patches.facebook.feed.posttext.postTextBuilders
import app.morphe.patches.facebook.feed.posttext.translatePostsPatch
import app.morphe.patches.facebook.feed.posttext.wholeTextStep
import app.morphe.patches.facebook.media.taptoplay.FRAGMENT_ACTIVITY
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.util.namedRegisters
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.util.MethodUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Text and splash colors (#721) on every Facebook build the bundle declares: each part's text, paint
 * or drawable goes through the extension where Facebook makes it. Reads the fixture bundles from
 * HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 *
 * Read from 591 and 589 arm64 (2026-12-25): the starting logo is made in `LX/00HV;->A00` (589
 * `LX/00Na;->A00`), which loads `fb_logo_blue_primarydex` and hands it to the AnimatedLogoView or, with
 * the animation off, a plain ImageView. The reactions bar's count segments come from PillsBlingBarView's
 * `A00(II)` reading its `A08` TextPaint. The button under a post is `LX/03tF;` (589 `LX/03vW;`), whose
 * `A09` (`A07`) makes its words' FDSText twice: from the token it holds, and for a pressed reaction from
 * PRIMARY_TEXT and a color of its own. `LX/03sq;->render` and `LX/03sp;->render` (589 `LX/03v8;` and
 * `LX/03v7;`) make it from a row item; four other places make it for other screens.
 */
class TextColorsFixtureTest {
    private val versions = Fixtures.versions()

    private fun Method.code(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

    private fun Instruction.calls(): String? = ((this as? ReferenceInstruction)?.reference as? MethodReference)?.toString()

    private fun each(test: (version: String, bundle: File) -> Unit) {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                test(version, bundle)
                checked += version
            }
        }
        assertEquals("a fixture for each declared build", versions, checked)
    }

    private fun after(context: app.morphe.patcher.patch.BytecodePatchContext, method: Method): Method =
        context.mutableClassDefBy(method.definingClass).methods.single {
            it.name == method.name && MethodUtil.methodSignaturesMatch(it, method)
        }

    /** That [code] at [at] hands [register] alone to [call] and takes the answer back into it. */
    private fun assertHook(name: String, code: List<Instruction>, at: Int, call: String, register: Int) {
        assertEquals("$name: the hook at $at", call, code[at].calls())
        val range = code[at] as RegisterRangeInstruction
        assertEquals("$name: hands v$register over", register to 1, range.startRegister to range.registerCount)
        assertEquals(Opcode.MOVE_RESULT_OBJECT, code[at + 1].opcode)
        assertEquals("$name: takes the answer back", register, (code[at + 1] as OneRegisterInstruction).registerA)
    }

    @Test
    fun `the starting logo goes through the extension as it loads, on each declared build`() = each { _, bundle ->
        val name = bundle.name
        val makers = FixtureDex.methodsWhere(bundle, { true }) { !it.definingClass.startsWith(EXTENSION_CLASSES) && isSplashMaker(it) }
        assertEquals("$name: one method makes the starting logo", 1, makers.size)
        val maker = makers.single()
        val loads = logoLoads(maker)
        assertTrue("$name: it loads its logo", loads.isNotEmpty())
        val context = PatchContexts.of(FixtureDex.classes(bundle, setOf(maker.definingClass)).values)
        with(context) { hookSplashLogo() }
        val patched = after(context, maker)
        val code = patched.code()
        val hooks = code.indices.filter { code[it].calls() == SPLASH_LOGO }
        assertEquals("$name: one hook per load", loads.size, hooks.size)
        assertEquals("$name: and nothing else added", maker.code().size + 2 * loads.size, code.size)
        for (at in hooks) {
            val loaded = (code[at - 1] as OneRegisterInstruction).registerA
            assertTrue("$name: right after a drawable loads", code[at - 2].calls()!!.endsWith("->getDrawable(I)Landroid/graphics/drawable/Drawable;"))
            assertHook(name, code, at, SPLASH_LOGO, loaded)
        }
        // What the logo view and the plain ImageView are handed is what the extension answered.
        val handovers = code.indices.filter { at ->
            code[at].calls() == "Landroid/widget/ImageView;->setImageDrawable(Landroid/graphics/drawable/Drawable;)V" ||
                (code[at].opcode == Opcode.IPUT_OBJECT && ((code[at] as ReferenceInstruction).reference as FieldReference).let {
                    it.definingClass == ANIMATED_LOGO_VIEW && it.type == "Landroid/graphics/drawable/Drawable;"
                })
        }
        assertTrue("$name: the logo is handed to a view", handovers.isNotEmpty())
        for (at in handovers) {
            val logo = if (code[at].opcode == Opcode.IPUT_OBJECT) (code[at] as TwoRegisterInstruction).registerA
            else (code[at] as FiveRegisterInstruction).registerD
            val writers = patched.writersReaching(at, logo)
            assertTrue("$name: the logo at $at comes from the extension", writers.isNotEmpty() && writers.all {
                it > 0 && code[it].opcode == Opcode.MOVE_RESULT_OBJECT && code[it - 1].calls() == SPLASH_LOGO
            })
        }
    }

    @Test
    fun `the reactions bar's count paint goes through the extension, on each declared build`() = each { _, bundle ->
        val name = bundle.name
        val bar = FixtureDex.classes(bundle, setOf(PILLS_BLING_BAR)).getValue(PILLS_BLING_BAR)
        val (maker, reads) = countPaintReads(bar)
        assertTrue("$name: the count's maker reads a paint", reads.isNotEmpty())
        val context = PatchContexts.of(listOf(bar))
        with(context) { hookCountPaint() }
        val code = after(context, maker).code()
        val hooks = code.indices.filter { code[it].calls() == COUNT_PAINT }
        assertEquals("$name: one hook per read", reads.size, hooks.size)
        assertEquals("$name: and nothing else added", maker.code().size + 2 * reads.size, code.size)
        for (at in hooks) {
            val read = code[at - 1]
            assertEquals("$name: right after a paint is read", Opcode.IGET_OBJECT, read.opcode)
            assertEquals("Landroid/text/TextPaint;", ((read as ReferenceInstruction).reference as FieldReference).type)
            assertHook(name, code, at, COUNT_PAINT, (read as TwoRegisterInstruction).registerA)
        }
    }

    @Test
    fun `a post's text goes through the extension after Translate posts, on each declared build`() = each { _, bundle ->
        val name = bundle.name
        val found = FixtureDex.methodsWhere(bundle, { true }) { !it.definingClass.startsWith(EXTENSION_CLASSES) && callerShaped(it) }
        val (builder, cut) = postTextBuilders(bundle, found).single()
        val step = wholeTextStep(builder) ?: throw AssertionError("$name: the builder runs its text through no step of its class")
        val callers = FixtureDex.methodsWhere(bundle, { true }) { method ->
            !method.definingClass.startsWith(EXTENSION_CLASSES) &&
                !(method.definingClass == builder.definingClass && MethodUtil.methodSignaturesMatch(method, builder)) &&
                method.code().any { it.calls() == step.toString() }
        }
        val classes = FixtureDex.classes(bundle,
            callers.map { it.definingClass }.toSet() + builder.definingClass + FRAGMENT_ACTIVITY + setOfNotNull(cut?.definingClass))
        val textRegister = builder.implementation!!.registerCount - builder.parameterTypes.size

        // Alone, the text's hook comes first.
        val alone = PatchContexts.of((classes.values + ExtensionDex.classDef(SETTINGS_STATUS)).toList())
        val wholeText = with(alone) { hookPostTextColor() }
        assertTrue("$name: a post opened to its whole text is hooked", wholeText > 0)
        val first = after(alone, builder).code()
        assertHook(name, first, 0, POST_TEXT_COLOR, textRegister)
        assertEquals("$name: two instructions in the builder", builder.code().size + 2, first.size)

        // After Translate posts, the text is translated first, in the builder and before each whole-text step.
        val both = PatchContexts.of((classes.values + ExtensionDex.classDef(SETTINGS_STATUS)).toList())
        translatePostsPatch.execute(both)
        assertEquals("$name: the same whole-text calls", wholeText, with(both) { hookPostTextColor() })
        val patched = after(both, builder).code()
        assertEquals("$name: the translation first", TRANSLATION_TEXT, patched[0].calls())
        assertHook(name, patched, 2, POST_TEXT_COLOR, textRegister)
        var hooked = 0
        for (caller in callers) {
            val code = after(both, caller).code()
            for (at in code.indices.filter { code[it].calls() == step.toString() && code.getOrNull(it + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT }) {
                if (code[at - 2].calls() != POST_TEXT_COLOR) continue
                val text = code[at].namedRegisters()[if (code[at].opcode == Opcode.INVOKE_STATIC || code[at].opcode == Opcode.INVOKE_STATIC_RANGE) 0 else 1]
                assertHook(name, code, at - 2, POST_TEXT_COLOR, text)
                assertEquals("$name: translated before it's colored", TRANSLATION_TEXT, code[at - 4].calls())
                hooked++
            }
        }
        assertEquals("$name: every whole-text call colored", wholeText, hooked)
    }

    @Test
    fun `names on posts and under the stories go through the extension, on each declared build`() = each { _, bundle ->
        val name = bundle.name
        val holders = (FixtureDex.classesHolding(bundle, TRAY_NAME_KEY) + FixtureDex.classesHolding(bundle, FEED_TITLE_TRACE))
            .filter { !it.type.startsWith(EXTENSION_CLASSES) }.distinctBy { it.type }
        val text = with(PatchContexts.of(holders)) { findTrayNames() }.text
        val build = holders.flatMap { it.methods }.single { method ->
            method.code().any { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == FEED_TITLE_TRACE }
        }
        val made = build.code().filter { it.opcode == Opcode.NEW_INSTANCE }.map { ((it as ReferenceInstruction).reference as TypeReference).type }
        val extra = FixtureDex.classes(bundle, made.toSet() + text.definingClass).values.filter { extra -> holders.none { it.type == extra.type } }
        val context = PatchContexts.of(holders + extra)
        val (tray, feed) = with(context) {
            val tray = findTrayNames()
            val feed = findFeedNamePuts(tray.text)
            addNameColors(tray.text, tray.places, STORY_NAME_COLOR_HELPER, STORY_NAME_COLOR)
            addNameColors(tray.text, feed.names, NAME_COLOR_HELPER, NAME_COLOR)
            tray to feed
        }
        assertTrue("$name: the stories row names someone", tray.places.isNotEmpty())
        assertTrue("$name: a post's header names someone", feed.names.isNotEmpty())

        val builder = context.mutableClassDefBy(text.definingClass)
        for ((helper, hook) in listOf(STORY_NAME_COLOR_HELPER to STORY_NAME_COLOR, NAME_COLOR_HELPER to NAME_COLOR)) {
            val body = builder.methods.single { it.name == helper }.code()
            assertEquals("$name: $helper reads the text", Opcode.IGET_OBJECT, body[0].opcode)
            assertEquals(text.toString(), (body[0] as ReferenceInstruction).reference.toString())
            assertEquals("$name: $helper hands it over", hook, body[1].calls())
            assertEquals(Opcode.MOVE_RESULT_OBJECT, body[2].opcode)
            assertEquals("$name: $helper puts the answer back", Opcode.IPUT_OBJECT, body[3].opcode)
            assertEquals(text.toString(), (body[3] as ReferenceInstruction).reference.toString())
        }
        for ((places, helper) in listOf(tray.places to STORY_NAME_COLOR_HELPER, feed.names to NAME_COLOR_HELPER)) {
            val call = "${text.definingClass}->$helper(${text.definingClass})V"
            places.groupBy { it.method }.forEach { (method, at) ->
                val code = after(context, method).code()
                val hooks = code.indices.filter { code[it].calls() == call }
                assertEquals("$name: one $helper per name in ${method.definingClass}->${method.name}", at.size, hooks.size)
                for (hook in hooks) {
                    val handed = (code[hook] as RegisterRangeInstruction).startRegister
                    val place = code[hook - 1]
                    val builderRegister = if (place.opcode == Opcode.IPUT_OBJECT) (place as TwoRegisterInstruction).registerB
                    else place.namedRegisters().first()
                    assertEquals("$name: right after the name goes into the builder it hands over", builderRegister, handed)
                }
            }
        }
    }

    /** Every class [classDef]'s code names, so the context holds what the row's code builds and reads. */
    private fun typesNamed(classDef: ClassDef): Set<String> {
        val types = mutableSetOf<String>()
        for (method in classDef.methods) {
            types += method.parameterTypes.map(CharSequence::toString)
            for (instruction in method.code()) {
                when (val reference = (instruction as? ReferenceInstruction)?.reference) {
                    is MethodReference -> {
                        types += reference.definingClass
                        types += reference.parameterTypes.map(CharSequence::toString)
                    }
                    is FieldReference -> {
                        types += reference.definingClass
                        types += reference.type
                    }
                    is TypeReference -> types += reference.type
                }
            }
        }
        return types.filter { it.startsWith("L") }.toSet()
    }

    @Test
    fun `the buttons under a post are marked and their words go through the extension, on each declared build`() = each { _, bundle ->
        val name = bundle.name
        // The row under a post, as Post action buttons finds it.
        val owners = FixtureDex.classesHolding(bundle, SAVE_TAG).filter { owner ->
            owner.methods.any { AccessFlags.STATIC.isSet(it.accessFlags) && it.code().any { i -> ((i as? ReferenceInstruction)?.reference as? StringReference)?.string == SAVE_TAG } } &&
                owner.methods.any { AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == LIST }
        }
        val rowClasses = FixtureDex.classes(bundle, owners.flatMap(::typesNamed).toSet() + setOf(GRAPHQL_STORY, GRAPHQL_STORY_ATTACHMENT, GRAPHQL_MEDIA))
        val row = with(PatchContexts.of((owners + rowClasses.values).distinctBy { it.type })) { actionRow() }

        // The FDS buttons: a private method making FDS text, and the classes making one.
        val texts = FixtureDex.methodsWhere(bundle, { true }) {
            it.returnType == FDS_TEXT && AccessFlags.PRIVATE.isSet(it.accessFlags) && !it.definingClass.startsWith(EXTENSION_CLASSES)
        }
        val buttonClasses = FixtureDex.classes(bundle, texts.map { it.definingClass }.toSet())
        val button = buttonClasses.values.single { candidate ->
            candidate.instanceFields.any { it.type == row.textInit.definingClass } && candidate.methods.count { it.returnType == FDS_TEXT } == 1
        }
        val makers = FixtureDex.methodsWhere(bundle, { true }) { method ->
            method.definingClass != button.type && method.code().any { it.calls()?.startsWith("${button.type}-><init>(") == true }
        }
        val makerClasses = FixtureDex.classes(bundle, makers.map { it.definingClass }.toSet())
        val context = PatchContexts.of((owners + rowClasses.values + button + makerClasses.values).distinctBy { it.type })
        val found = with(context) { findUfiButtons() }
        assertEquals("$name: the button", button.type, found.type)
        assertEquals("$name: two renders make it from a row item", 2, found.renders.size)
        assertTrue("$name: and the other places don't", makers.size > found.renders.size)
        val textMethod = found.textMethod
        val makes = textMethod.code().count { it.calls()?.startsWith("$FDS_TEXT-><init>(") == true }
        assertEquals("$name: one FDS text in a held token, one pressed", 2 to 1, makes to found.calls.size)

        with(context) { hookButtonColors(found) }
        val patched = context.mutableClassDefBy(button.type)
        assertTrue("$name: the mark", patched.instanceFields.any { it.name == UNDER_POST && it.type == "Z" })
        assertTrue("$name: and its helper", patched.methods.any { it.name == MARK_UNDER_POST })
        val code = after(context, textMethod).code()
        val asks = code.indices.filter { code[it].calls() == BUTTON_TEXT_COLOR }
        assertEquals("$name: one ask per held-token text", found.calls.size, asks.size)
        assertEquals("$name: and nothing else added", textMethod.code().size + 7 * found.calls.size, code.size)
        for (at in asks) {
            val make = code[at + 3] as RegisterRangeInstruction
            assertEquals("$name: right before the FDS text is made", true, code[at + 3].calls()?.startsWith("$FDS_TEXT-><init>("))
            val ask = code[at] as FiveRegisterInstruction
            assertEquals("$name: asks with the mark", Opcode.IGET_BOOLEAN, code[at - 3].opcode)
            assertEquals("$name: of this button", "${button.type}->$UNDER_POST:Z", (code[at - 3] as ReferenceInstruction).reference.toString())
            assertEquals(ask.registerC, (code[at - 3] as TwoRegisterInstruction).registerA)
            assertEquals("$name: with the token", make.startRegister + 1, (code[at - 2] as TwoRegisterInstruction).registerB)
            assertEquals(ask.registerD, (code[at - 2] as TwoRegisterInstruction).registerA)
            assertEquals("$name: and the words", make.startRegister + make.registerCount - 1, (code[at - 1] as TwoRegisterInstruction).registerB)
            assertEquals(ask.registerE, (code[at - 1] as TwoRegisterInstruction).registerA)
            assertEquals("$name: the answer goes back", make.startRegister + make.registerCount - 1, (code[at + 2] as TwoRegisterInstruction).registerA)
        }
        for ((render, index) in found.renders) {
            val body = after(context, render).code()
            val marks = body.indices.filter { body[it].calls() == "${button.type}->$MARK_UNDER_POST(${button.type})V" }
            assertEquals("$name: ${render.definingClass} marks its button once", 1, marks.size)
            val made = body[marks.single() - 1]
            assertTrue("$name: right after it's made", made.calls()!!.startsWith("${button.type}-><init>("))
            assertEquals(made.namedRegisters().first(), (body[marks.single()] as RegisterRangeInstruction).startRegister)
            assertEquals("$name: where the finder said", index, marks.single() - 1)
        }
    }
}
