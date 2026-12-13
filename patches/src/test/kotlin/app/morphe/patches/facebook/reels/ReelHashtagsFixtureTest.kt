/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.isStringTable
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.posttext.CAPTION_COMPONENT
import app.morphe.patches.facebook.feed.posttext.CAPTION_DESCRIPTION
import app.morphe.patches.facebook.feed.posttext.CAPTION_ROLE
import app.morphe.patches.facebook.feed.posttext.findCaptionBuild
import app.morphe.patches.facebook.feed.posttext.loadsString
import app.morphe.patches.facebook.feed.posttext.writes
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import app.morphe.util.namedRegisters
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
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Hide hashtags in reel captions (#594) on every Facebook build the bundle declares: the one static
 * method building a reel caption's text hands the builder to a helper right after the caption goes
 * into it, and the helper puts back what the extension answers for that caption. The caption's label
 * for screen readers goes through the extension first thing in the same method. Reads the fixture
 * bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
private const val CHAR_SEQUENCE_TYPE = "Ljava/lang/CharSequence;"

class ReelHashtagsFixtureTest {
    private val declutter = "$EXTENSION_PACKAGE/reels/ReelDeclutter;"

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.names(call: String) = (this as? ReferenceInstruction)?.reference?.toString() == call

    private fun declaredBundles(): Map<String, List<File>> {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        return versions.associateWith { version -> Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") } }
    }

    private fun captionBuilder(method: Method) = AccessFlags.STATIC.isSet(method.accessFlags) &&
        loadsString(method, CAPTION_COMPONENT) && loadsString(method, CAPTION_ROLE) && loadsString(method, CAPTION_DESCRIPTION)

    @Test
    fun `each declared build hands a reel caption to the extension right after its builder gets it`() {
        val checked = mutableSetOf<String>()
        for ((version, bundles) in declaredBundles()) {
            for (bundle in bundles) {
                val name = bundle.name
                val builders = FixtureDex.methodsWhere(bundle, { true }) {
                    !it.definingClass.startsWith(EXTENSION_CLASSES) && captionBuilder(it)
                }
                assertEquals("$name: static methods building a reel caption's text", 1, builders.size)
                val host = builders.single().definingClass
                val classes = FixtureDex.classes(bundle, setOf(host))
                val extension = ExtensionDex.classDef(declutter)

                // Negative control: an extension without the hook stops this part, and only this part.
                val bare = ImmutableClassDef(
                    extension.type, extension.accessFlags, extension.superclass, extension.interfaces, extension.sourceFile,
                    extension.annotations, extension.fields.toList(), extension.methods.filter { it.name != "captionText" },
                )
                assertThrows("$name: hooked with no captionText in the extension", PatchException::class.java) {
                    PatchContexts.of(classes.values.toList() + bare).hideCaptionHashtags()
                }
                val noLabel = ImmutableClassDef(
                    extension.type, extension.accessFlags, extension.superclass, extension.interfaces, extension.sourceFile,
                    extension.annotations, extension.fields.toList(), extension.methods.filter { it.name != "captionLabel" },
                )
                assertThrows("$name: hooked with no captionLabel in the extension", PatchException::class.java) {
                    PatchContexts.of(classes.values.toList() + noLabel).hideCaptionHashtags()
                }

                val context = PatchContexts.of(classes.values.toList() + extension)
                val caption = context.findCaptionBuild()
                val original = caption.builder.code()
                val put = original[caption.textIndex]
                assertEquals("$name: the caption goes into the builder first", Opcode.IPUT_OBJECT, put.opcode)
                assertEquals("$name: into the builder's register", caption.register, (put as TwoRegisterInstruction).registerB)

                // The caption's label (#594): the one caption parameter read as a string, Facebook's full caption
                // for screen readers and the large text viewer, never set again in the method.
                val label = captionLabelRead(caption.builder)
                val read = original[label.index] as ReferenceInstruction
                assertTrue("$name: the label is read as a string", read.reference.toString().endsWith(";->toString()Ljava/lang/String;"))
                assertTrue("$name: the label is read after the caption's put", label.index > caption.textIndex)
                context.hideCaptionHashtags()

                // The helper reads the caption, asks the extension, and puts its answer back.
                val text = "${caption.text.definingClass}->${caption.text.name}:${caption.text.type}"
                val helper = context.mutableClassDefBy(host).methods.singleOrNull { it.name == HASHTAGS_HELPER }
                assertNotNull("$name: no helper on $host", helper)
                assertEquals("$name: the helper takes the text builder", listOf(caption.builderType),
                    helper!!.parameterTypes.map { it.toString() })
                val helperCode = helper.code()
                assertEquals("$name: the helper's body",
                    listOf(Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.IPUT_OBJECT, Opcode.RETURN_VOID),
                    helperCode.map { it.opcode })
                assertTrue("$name: it reads the caption", helperCode[0].names(text))
                assertTrue("$name: it asks the extension", helperCode[1].names(CAPTION_TEXT))
                assertTrue("$name: and puts the answer back", helperCode[3].names(text))

                // First thing, the label goes through the extension and back into its own register. Then the
                // builder goes through the helper right after the put, and nothing else moves.
                val patched = context.mutableClassDefBy(host).methods.single {
                    it.name == caption.builder.name && it.parameterTypes == caption.builder.parameterTypes
                }.code()
                assertEquals("$name: three instructions for the hooks", original.size + 3, patched.size)
                val ask = patched[0]
                assertTrue("$name: the label hook asks the extension", ask.names(CAPTION_LABEL))
                assertEquals("$name: the label handed over", label.register to 1,
                    (ask as RegisterRangeInstruction).let { it.startRegister to it.registerCount })
                assertEquals("$name: and its answer kept", Opcode.MOVE_RESULT_OBJECT, patched[1].opcode)
                assertEquals("$name: in the label's register", label.register,
                    (patched[1] as OneRegisterInstruction).registerA)
                val call = patched[caption.textIndex + 3]
                assertTrue("$name: the hook calls the helper", call.names("$host->$HASHTAGS_HELPER(${caption.builderType})V"))
                assertEquals("$name: the text builder handed over", caption.register to 1,
                    (call as RegisterRangeInstruction).let { it.startRegister to it.registerCount })
                assertEquals("$name: the rest is Facebook's", original.map { it.opcode },
                    patched.filterIndexed { at, _ -> at > 1 && at != caption.textIndex + 3 }.map { it.opcode })

                // The dark box behind an open caption still finds the same build, three instructions on.
                val after = context.findCaptionBuild()
                assertEquals("$name: the caption's put", caption.textIndex + 2, after.textIndex)
                assertEquals("$name: the caption's build", caption.buildIndex + 3, after.buildIndex)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", declaredBundles().keys, checked)
    }

    /** The classes with a method naming a literal, and which of their methods do. */
    private class Naming(val classes: List<ClassDef>, val names: (Method) -> Boolean)

    /** The classes holding [literal], plus, where a string table holds it (588's Android 9 build), those asking the table. */
    private fun naming(bundle: File, literal: String): Naming {
        val holders = FixtureDex.classesHolding(bundle, literal)
        val tables = holders.filter { owner -> owner.methods.any { isStringTable(it) && holdsString(it, literal) } }.associateBy { it.type }
        val resolve: (MethodReference) -> Method? = { call -> tables[call.definingClass]?.let { resolveStatic(it, call) } }
        val names: (Method) -> Boolean = { method ->
            !isStringTable(method) && (holdsString(method, literal) || tables.isNotEmpty() && namesString(method, literal, resolve))
        }
        if (tables.isEmpty()) return Naming(holders, names)
        val asking = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it in tables } }) {
            !isStringTable(it) && !holdsString(it, literal) && namesString(it, literal, resolve)
        }.map { it.definingClass }.toSet()
        return Naming((holders + FixtureDex.classes(bundle, asking).values).distinctBy { it.type }, names)
    }

    private fun Instruction.field() = (this as? ReferenceInstruction)?.reference as? FieldReference

    /** Each put of a CharSequence into a field its class sets with a one-line bridge setter, a component builder's label. */
    private fun labelPuts(method: Method, classOf: (String) -> ClassDef?): List<Int> {
        val code = method.code()
        return code.indices.filter { at ->
            val field = code[at].field()
            code[at].opcode == Opcode.IPUT_OBJECT && field != null && field.type == CHAR_SEQUENCE_TYPE &&
                classOf(field.definingClass)?.methods?.toList().orEmpty().any { setter ->
                    val body = setter.implementation?.instructions?.toList().orEmpty()
                    AccessFlags.BRIDGE.isSet(setter.accessFlags) && body.size == 2 && body[1].opcode == Opcode.RETURN_VOID &&
                        body[0].opcode == Opcode.IPUT_OBJECT && body[0].field().toString() == field.toString()
                }
        }
    }

    private fun mutableIn(context: BytecodePatchContext, method: Method): Method =
        context.mutableClassDefBy(method.definingClass).methods.single {
            it.name == method.name && it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
        }

    private fun nothingBranchesOnto(method: Method, inside: IntRange): Boolean {
        val flow = ControlFlow.of(method)
        return inside.all { at -> flow.normal.indices.none { from -> from != at - 1 && at in flow.normal[from] } && flow.exceptional.none { at in it } }
    }

    /**
     * #594: the two other places a reel's caption reaches screen readers, read from 588 by a probe on
     * Litho's label setter, go through the extension on every declared build and ABI. The caption's
     * render puts the caption into its row builder's label twice, and each put now puts the
     * extension's answer from a register nothing still needs. The video row a reel's page is reads its
     * header's caption once, and that read's register gets the extension's answer right after.
     */
    @Test
    fun `each declared build hands a reel's row and page labels to the extension`() {
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for ((version, bundles) in declaredBundles()) {
            for (bundle in bundles) {
                val name = bundle.name
                val captions = naming(bundle, "FbShortsViewerDescriptionComponentSpec_Text_Component_").classes
                val putOwners = captions.flatMap { owner -> owner.methods.flatMap { method ->
                    method.implementation?.instructions?.toList().orEmpty().filter { it.opcode == Opcode.IPUT_OBJECT }
                        .mapNotNull { it.field()?.takeIf { field -> field.type == CHAR_SEQUENCE_TYPE }?.definingClass }
                } }.toSet()
                val rows = naming(bundle, "WatchFeedRowSpec")
                val classes = (captions + FixtureDex.classes(bundle, putOwners).values + rows.classes).distinctBy { it.type }
                val extension = ExtensionDex.classDef(declutter)

                // Negative controls: no extension hook, or no reel classes at all, stops this part.
                val noLabel = ImmutableClassDef(
                    extension.type, extension.accessFlags, extension.superclass, extension.interfaces, extension.sourceFile,
                    extension.annotations, extension.fields.toList(), extension.methods.filter { it.name != "captionLabel" },
                )
                assertThrows("$name: hooked with no captionLabel in the extension", PatchException::class.java) {
                    PatchContexts.of(classes + noLabel).labelReelCaptions()
                }
                assertThrows("$name: hooked with no reel caption render", PatchException::class.java) {
                    PatchContexts.of(listOf(extension)).labelReelCaptions()
                }

                // Read off the unpatched dex: the render's label puts, and the video row's one read of another
                // class's caption, which it goes on to hand to a CharSequence setter.
                val byType = classes.associateBy { it.type }
                val before = PatchContexts.of(classes)
                val render = before.captionRender()
                val renderCode = render.code()
                val puts = labelPuts(render) { byType[it] }
                assertEquals("$name: the caption's render labels its row at each of the row's two builds", 2, puts.size)
                fun foreignCaptionReads(method: Method) = method.code().let { code ->
                    code.indices.filter { at ->
                        code[at].opcode == Opcode.IGET_OBJECT && code[at].field()?.type == CHAR_SEQUENCE_TYPE &&
                            code[at].field()!!.definingClass != method.definingClass
                    }
                }
                val videoRows = rows.classes.flatMap { owner ->
                    owner.methods.filter { rows.names(it) && foreignCaptionReads(it).isNotEmpty() }
                }
                assertEquals("$name: one video row reads another class's caption", 1, videoRows.size)
                val videoRow = mutableIn(before, videoRows.single())
                val rowCode = videoRow.code()
                val read = foreignCaptionReads(videoRow).single()
                val caption = (rowCode[read] as TwoRegisterInstruction).registerA
                assertTrue("$name: the video row hands what it read to a CharSequence setter", (read + 1 until rowCode.size).any { at ->
                    val call = (rowCode[at] as? ReferenceInstruction)?.reference as? MethodReference
                    call != null && caption in rowCode[at].namedRegisters() &&
                        call.parameterTypes.map(CharSequence::toString).contains(CHAR_SEQUENCE_TYPE)
                })

                val context = PatchContexts.of(classes + extension)
                context.labelReelCaptions()

                // The row labels: the put becomes the call on the label, its answer goes to a register below 16
                // that nothing reads from there on, and that answer goes into the same field of the same builder.
                val patchedRender = mutableIn(context, render)
                val patched = patchedRender.code()
                val asks = patched.indices.filter { patched[it].names(CAPTION_LABEL) }
                assertEquals("$name: one label hook per row label", puts.size, asks.size)
                val liveness = RegisterLiveness.of(patchedRender)
                for ((ask, put) in asks.zip(puts.sorted())) {
                    val original = renderCode[put] as TwoRegisterInstruction
                    assertEquals("$name: the hook at $ask hands over the label", listOf(original.registerA), patched[ask].namedRegisters())
                    assertEquals("$name: its answer comes back", Opcode.MOVE_RESULT_OBJECT, patched[ask + 1].opcode)
                    val answer = (patched[ask + 1] as OneRegisterInstruction).registerA
                    assertTrue("$name: into a register the put can name", answer < 16)
                    assertEquals("$name: then the put", Opcode.IPUT_OBJECT, patched[ask + 2].opcode)
                    val moved = patched[ask + 2] as TwoRegisterInstruction
                    assertEquals("$name: of the answer into the same builder", answer to original.registerB, moved.registerA to moved.registerB)
                    assertEquals("$name: and the same field", renderCode[put].field().toString(), patched[ask + 2].field().toString())
                    assertTrue("$name: nothing branches past the hook at $ask", nothingBranchesOnto(patchedRender, ask + 1..ask + 2))
                    assertTrue("$name: the answer's register held nothing still needed", answer !in liveness.liveInto(ask + 3))
                }
                assertEquals("$name: two instructions per row label", renderCode.count { it.opcode != Opcode.NOP } + 2 * puts.size,
                    patched.count { it.opcode != Opcode.NOP })

                // The page label: right after the read, the extension's answer goes back into the read's register.
                val patchedRow = mutableIn(context, videoRow)
                val rowPatched = patchedRow.code()
                assertEquals("$name: the read stays", rowCode[read].field().toString(), rowPatched[read].field().toString())
                assertTrue("$name: the page label hook follows it", rowPatched[read + 1].names(CAPTION_LABEL))
                assertEquals("$name: handing over what was read", listOf(caption), rowPatched[read + 1].namedRegisters())
                assertEquals("$name: and its answer comes back", Opcode.MOVE_RESULT_OBJECT, rowPatched[read + 2].opcode)
                assertEquals("$name: into the same register", caption, (rowPatched[read + 2] as OneRegisterInstruction).registerA)
                assertTrue("$name: nothing branches past the page label hook", nothingBranchesOnto(patchedRow, read + 1..read + 2))
                assertEquals("$name: two instructions for the page label", rowCode.count { it.opcode != Opcode.NOP } + 2,
                    rowPatched.count { it.opcode != Opcode.NOP })
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", declaredBundles().keys, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /**
     * #594: the open description some reels show their caption in, a component of its own that never
     * calls the caption builder (588 `LX/0RLO;`), hands each text it puts into its text builder to the
     * extension, and its row's label too, on every declared build and ABI. Each put becomes the
     * extension call on its value and puts the answer into the same field from a register nothing still
     * needs, so every way to a put goes through the extension.
     */
    @Test
    fun `each declared build hands a reel's open description to the extension`() {
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for ((version, bundles) in declaredBundles()) {
            for (bundle in bundles) {
                val name = bundle.name
                val builders = FixtureDex.methodsWhere(bundle, { true }) {
                    !it.definingClass.startsWith(EXTENSION_CLASSES) && captionBuilder(it)
                }
                assertEquals("$name: static methods building a reel caption's text", 1, builders.size)
                val host = FixtureDex.classes(bundle, setOf(builders.single().definingClass)).values.toList()
                val descriptions = naming(bundle, OPEN_DESCRIPTION)
                val putOwners = descriptions.classes.flatMap { owner -> owner.methods.flatMap { method ->
                    method.implementation?.instructions?.toList().orEmpty().filter { it.opcode == Opcode.IPUT_OBJECT }
                        .mapNotNull { it.field()?.takeIf { field -> field.type == CHAR_SEQUENCE_TYPE }?.definingClass }
                } }.toSet()
                val classes = (host + descriptions.classes + FixtureDex.classes(bundle, putOwners).values).distinctBy { it.type }
                val byType = classes.associateBy { it.type }
                val extension = ExtensionDex.classDef(declutter)

                // Read off the unpatched dex: the one method naming the description that puts a text into the
                // caption builder's text field, once or twice, and labels its row once.
                val before = PatchContexts.of(classes)
                val text = before.findCaptionBuild().text
                val renders = descriptions.classes.flatMap { owner ->
                    owner.methods.filter { descriptions.names(it) && textPuts(it, text).isNotEmpty() }
                }
                assertEquals("$name: one render of a reel's open description puts its text", 1, renders.size)
                val render = mutableIn(before, renders.single())
                val renderCode = render.code()
                val texts = textPuts(render, text)
                assertTrue("$name: it puts its text once or twice, not ${texts.size} times", texts.size in 1..2)
                val labels = labelPuts(render) { byType[it] }
                assertEquals("$name: it labels its row once", 1, labels.size)

                val context = PatchContexts.of(classes + extension)
                context.hideDescriptionHashtags()
                val patched = mutableIn(context, render)
                val patchedCode = patched.code()
                val liveness = RegisterLiveness.of(patched)
                for ((hook, puts) in listOf(CAPTION_TEXT to texts, CAPTION_LABEL to labels)) {
                    val asks = patchedCode.indices.filter { patchedCode[it].names(hook) }
                    assertEquals("$name: one call of $hook per put", puts.size, asks.size)
                    for ((ask, put) in asks.zip(puts.sorted())) {
                        val original = renderCode[put] as TwoRegisterInstruction
                        assertEquals("$name: the call at $ask hands over the put's value", listOf(original.registerA), patchedCode[ask].namedRegisters())
                        assertEquals("$name: its answer comes back", Opcode.MOVE_RESULT_OBJECT, patchedCode[ask + 1].opcode)
                        val answer = (patchedCode[ask + 1] as OneRegisterInstruction).registerA
                        assertTrue("$name: into a register the put can name", answer < 16)
                        assertEquals("$name: then the put", Opcode.IPUT_OBJECT, patchedCode[ask + 2].opcode)
                        val moved = patchedCode[ask + 2] as TwoRegisterInstruction
                        assertEquals("$name: of the answer into the same builder", answer to original.registerB, moved.registerA to moved.registerB)
                        assertEquals("$name: and the same field", renderCode[put].field().toString(), patchedCode[ask + 2].field().toString())
                        assertTrue("$name: nothing branches past the call at $ask", nothingBranchesOnto(patched, ask + 1..ask + 2))
                        assertTrue("$name: the answer's register held nothing still needed", answer !in liveness.liveInto(ask + 3))
                    }
                }
                assertEquals("$name: two instructions per put", renderCode.count { it.opcode != Opcode.NOP } + 2 * (texts.size + labels.size),
                    patchedCode.count { it.opcode != Opcode.NOP })

                // Negative controls: an extension without captionText, or no open description, stops this part.
                val bare = ImmutableClassDef(
                    extension.type, extension.accessFlags, extension.superclass, extension.interfaces, extension.sourceFile,
                    extension.annotations, extension.fields.toList(), extension.methods.filter { it.name != "captionText" },
                )
                assertThrows("$name: hooked with no captionText in the extension", PatchException::class.java) {
                    PatchContexts.of(classes + bare).hideDescriptionHashtags()
                }
                assertThrows("$name: hooked with no open description", PatchException::class.java) {
                    PatchContexts.of(host + extension).hideDescriptionHashtags()
                }
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", declaredBundles().keys, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    /** The register each of [method]'s declared parameters arrives in, a long or double taking two. */
    private fun parameterRegistersOf(method: Method): List<Int> {
        val sizes = method.parameterTypes.map { if (it.toString() == "J" || it.toString() == "D") 2 else 1 }
        var register = method.implementation!!.registerCount - sizes.sum()
        return sizes.map { size -> register.also { register += size } }
    }

    /**
     * Which of [method]'s parameters v[register] holds at [at]: its own register untouched from the top,
     * or the last write before [at] a move-object from one. Null for anything else.
     */
    private fun parameterAt(method: Method, code: List<Instruction>, at: Int, register: Int): Int? {
        val write = (at - 1 downTo 0).firstOrNull { writes(code[it], register) }
        val source = when {
            write == null -> register
            code[write].opcode in setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16) ->
                (code[write] as TwoRegisterInstruction).registerB
            else -> return null
        }
        return parameterRegistersOf(method).indexOf(source).takeIf { it >= 0 }
    }

    /** Whether [instruction] makes an object from two CharSequences. */
    private fun wrapsTwo(instruction: Instruction): Boolean {
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return false
        return instruction.opcode == Opcode.INVOKE_DIRECT && call.name == "<init>" &&
            call.parameterTypes.map { it.toString() } == listOf(CHAR_SEQUENCE_TYPE, CHAR_SEQUENCE_TYPE)
    }

    /**
     * #594: the other method building a reel's caption, a static sibling of the caption builder the
     * Reels footer calls behind a server switch (588 `LX/09GM;->A01`), wraps the caption with its label
     * for the large text viewer and hands the caption to a text component of its own. It takes both
     * in the parameters the builder takes them in up to 589 and one place earlier on 590, and first
     * thing each goes through the extension and
     * back into the register it arrived in, on every declared build and ABI. 589 reuses the caption's
     * register for an int later on, so the hook has to read it there.
     */
    @Test
    fun `each declared build hands the other way a reel caption is built to the extension`() {
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for ((version, bundles) in declaredBundles()) {
            for (bundle in bundles) {
                val name = bundle.name
                val builders = FixtureDex.methodsWhere(bundle, { true }) {
                    !it.definingClass.startsWith(EXTENSION_CLASSES) && captionBuilder(it)
                }
                assertEquals("$name: static methods building a reel caption's text", 1, builders.size)
                val host = builders.single().definingClass
                val classes = FixtureDex.classes(bundle, setOf(host)).values.toList()
                val extension = ExtensionDex.classDef(declutter)

                // Read off the unpatched dex: the parameters the builder takes the caption (the value its text
                // field gets) and the label (the one it reads as a string) in.
                val caption = PatchContexts.of(classes).findCaptionBuild()
                val builderCode = caption.builder.code()
                val put = builderCode[caption.textIndex] as TwoRegisterInstruction
                val textParameter = parameterAt(caption.builder, builderCode, caption.textIndex, put.registerA)
                assertNotNull("$name: the builder puts one of its parameters into the caption's text", textParameter)
                val labelParameter = parameterRegistersOf(caption.builder).indexOf(captionLabelRead(caption.builder).register)
                assertTrue("$name: the builder's label is one of its parameters", labelParameter >= 0)

                // The one other static method of the builder's class, taking that class first, that loads the
                // caption's role and description but not the builder's component, and wraps two CharSequences.
                val siblings = classes.single { it.type == host }.methods.filter { method ->
                    AccessFlags.STATIC.isSet(method.accessFlags) && method.implementation != null &&
                        method.parameterTypes.firstOrNull()?.toString() == host &&
                        loadsString(method, CAPTION_ROLE) && loadsString(method, CAPTION_DESCRIPTION) &&
                        !loadsString(method, CAPTION_COMPONENT) && method.code().any { wrapsTwo(it) }
                }
                assertEquals("$name: other methods building a reel caption", 1, siblings.size)
                val sibling = siblings.single()
                val siblingCode = sibling.code()
                val wraps = siblingCode.indices.filter { wrapsTwo(siblingCode[it]) }
                assertEquals("$name: it wraps the caption with its label once", 1, wraps.size)
                val wrap = siblingCode[wraps.single()] as FiveRegisterInstruction
                // Up to 589 the sibling takes them in the builder's places. 590's takes each one place
                // earlier (the label sixth and the caption fourth, where the builder has them seventh and
                // fifth, the builder's fourth being a component context there), so the sibling's own places
                // are read off its wrap, as the patch reads them.
                val held = listOf(wrap.registerD, wrap.registerE).map { parameterAt(sibling, siblingCode, wraps.single(), it) }
                val siblingLabel = held[0]
                val siblingText = held[1]
                assertNotNull("$name: the wrap's label is one of the sibling's parameters", siblingLabel)
                assertNotNull("$name: the wrap's caption is one of the sibling's parameters", siblingText)
                if (version == "589.0.0.103.55") {
                    assertEquals("$name: the label, then the caption, in the parameters the builder takes them in",
                        listOf(labelParameter, textParameter), held)
                }
                val registers = parameterRegistersOf(sibling)
                val text = registers[siblingText!!]
                val label = registers[siblingLabel!!]
                assertEquals("$name: both are CharSequences", listOf(CHAR_SEQUENCE_TYPE, CHAR_SEQUENCE_TYPE),
                    listOf(siblingText, siblingLabel).map { sibling.parameterTypes[it].toString() })

                // In the patch's order: the builder's hooks first, then this one.
                val context = PatchContexts.of(classes + extension)
                context.hideCaptionHashtags()
                val other = context.findOtherCaptionBuild()
                assertEquals("$name: the finder's method", sibling.name to sibling.parameterTypes.map { it.toString() },
                    other.method.name to other.method.parameterTypes.map { it.toString() })
                assertEquals("$name: the finder's registers", text to label, other.text to other.label)
                context.hideOtherCaptionHashtags()

                val patchedMethod = mutableIn(context, sibling)
                val patched = patchedMethod.code()
                for ((at, pair) in listOf(0 to (CAPTION_TEXT to text), 2 to (CAPTION_LABEL to label))) {
                    val (hook, register) = pair
                    assertTrue("$name: instruction $at asks $hook", patched[at].names(hook))
                    assertEquals("$name: handing over v$register", register to 1,
                        (patched[at] as RegisterRangeInstruction).let { it.startRegister to it.registerCount })
                    assertEquals("$name: its answer kept", Opcode.MOVE_RESULT_OBJECT, patched[at + 1].opcode)
                    assertEquals("$name: back in v$register", register, (patched[at + 1] as OneRegisterInstruction).registerA)
                }
                assertTrue("$name: nothing branches onto the hooks", nothingBranchesOnto(patchedMethod, 0..4))
                assertEquals("$name: the rest is Facebook's", siblingCode.filter { it.opcode != Opcode.NOP }.map { it.opcode },
                    patched.drop(4).filter { it.opcode != Opcode.NOP }.map { it.opcode })

                // Negative controls: an extension without either call, or no other method building a caption,
                // stops this part.
                for (missing in listOf("captionText", "captionLabel")) {
                    val bare = ImmutableClassDef(
                        extension.type, extension.accessFlags, extension.superclass, extension.interfaces, extension.sourceFile,
                        extension.annotations, extension.fields.toList(), extension.methods.filter { it.name != missing },
                    )
                    assertThrows("$name: hooked with no $missing in the extension", PatchException::class.java) {
                        PatchContexts.of(classes + bare).hideOtherCaptionHashtags()
                    }
                }
                val alone = classes.map { owner ->
                    if (owner.type != host) owner else ImmutableClassDef(
                        owner.type, owner.accessFlags, owner.superclass, owner.interfaces, owner.sourceFile,
                        owner.annotations, owner.fields.toList(), owner.methods.filter { it != sibling },
                    )
                }
                assertThrows("$name: hooked with no other method building a caption", PatchException::class.java) {
                    PatchContexts.of(alone + extension).hideOtherCaptionHashtags()
                }
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", declaredBundles().keys, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }
}
