/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.posttext

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Dark box behind open captions (#419) on every Facebook build the bundle declares: the one static
 * method building a reel caption's text, the Litho text builder it sets the line limit on, and
 * Litho's background style. Then the patch on them: a helper on the method's class gets the builder
 * right before it's built, reads its line limit, and hands the extension's drawable to the builder as
 * a background style. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class CaptionBackdropFixtureTest {
    /** Where one build keeps the caption's builder method, its text builder, the style type and the background style. */
    private data class Place(val host: String, val builder: String, val style: String, val background: String, val text: String)

    /** Each declared build's places, by ABI, read from the dex with the probe. */
    private val expected = mapOf(
        // 588, read 2026-11-18: the builder method is `A02` on its class, its line limit `LX/0458;->A01:I`.
        // Its caption's text goes into `A0A` right after the builder is made (read 2026-11-23, #490).
        "588.0.0.42.55" to mapOf(
            "arm64-v8a" to Place("LX/09GM;", "LX/0458;", "LX/01SY;", "LX/02FS;", "LX/0458;->A0A:Ljava/lang/CharSequence;"),
        ),
        "589.0.0.103.55" to mapOf("arm64-v8a" to Place("LX/09EN;", "LX/03qj;", "LX/01TY;", "LX/02Jq;", "LX/03qj;->A0A:Ljava/lang/CharSequence;")),
    )

    /**
     * Each declared build's class holding the caption's builder method, by ABI, read from the dex with
     * the probe.
     */
    private val expectedHost = mapOf(
        "588.0.0.42.55" to mapOf(
            "arm64-v8a" to "LX/09GM;",
            "armeabi-v7a" to "LX/09GP;",
            "arm64-v8a-minapi28-storeless" to "LX/09LA;",
        ),
        "589.0.0.103.55" to mapOf(
            "arm64-v8a" to "LX/09EN;",
            "armeabi-v7a" to "LX/09EN;",
            "arm64-v8a-minapi28-storeless" to "LX/09Fp;",
        ),
    )

    /**
     * Each declared build's Litho alignSelf on the caption's style and YogaAlign's FLEX_START, by ABI,
     * read from the dex with the probe (#490).
     */
    private val expectedAlign = mapOf(
        // 588, read 2026-12-03: `LX/02go;->A05` adds an `LX/02mo;->A02` item, `LX/02mn;` names AUTO to SPACE_EVENLY.
        "588.0.0.42.55" to mapOf(
            "arm64-v8a" to ("LX/02go;->A05(LX/01SY;LX/02mn;)LX/01SY;" to "LX/02mn;->A07:LX/02mn;"),
        ),
    )

    /**
     * Each declared build's "more" on the caption's builder and its text layout build, by ABI, read from
     * the dex with the probe (#490).
     */
    private val expectedFold = mapOf(
        // 588, read 2026-12-03: `LX/0458;->A14` hands `A0B` to the text as its custom ellipsis; `LX/01ae;->A00`
        // loads "TextLayoutBuilder" and sizes text from getDesiredWidth twice.
        "588.0.0.42.55" to mapOf(
            "arm64-v8a" to ("LX/0458;->A0B:Ljava/lang/CharSequence;" to "LX/01ae;->A00"),
        ),
    )

    /**
     * Each declared build's switch for where Facebook cuts a folded caption's last line for its "more",
     * by ABI, read from the dex with the probe (#490).
     */
    private val expectedSwitch = mapOf(
        // 588, read 2026-12-03: `LX/01KI;->A01` sets it, `LX/02vm;->truncateText` and `LX/01SU;->A1B` read it.
        "588.0.0.42.55" to mapOf(
            "arm64-v8a" to "LX/01G6;->enableFixForTextEllipsisOffset:Z",
            "armeabi-v7a" to "LX/01G6;->enableFixForTextEllipsisOffset:Z",
        ),
    )

    /** The switch [instruction] reads, if it reads Facebook's [ELLIPSIS_OFFSET_FIX]. */
    private fun switchRead(instruction: Instruction): String? {
        if (instruction.opcode != Opcode.SGET_BOOLEAN) return null
        val field = (instruction as ReferenceInstruction).reference as FieldReference
        return if (field.name == ELLIPSIS_OFFSET_FIX && field.type == "Z") "$field" else null
    }

    private fun readsSwitch(method: Method) = method.implementation?.instructions?.any { switchRead(it) != null } == true

    /** A static method taking a style of [styleTypes] and one more app type, and giving that style back. */
    private fun alignShaped(method: Method, styleTypes: Set<String>) = AccessFlags.STATIC.isSet(method.accessFlags) &&
        method.returnType in styleTypes && method.parameterTypes.size == 2 &&
        method.parameterTypes[0].toString() == method.returnType && method.parameterTypes[1].toString().startsWith("LX/")

    /** The registers [call] hands over, whichever form it takes. */
    private fun callRegisters(call: Instruction): List<Int> = when (call) {
        is RegisterRangeInstruction -> (call.startRegister until call.startRegister + call.registerCount).toList()
        is FiveRegisterInstruction ->
            listOf(call.registerC, call.registerD, call.registerE, call.registerF, call.registerG).take(call.registerCount)
        else -> emptyList()
    }

    /** The index of the instruction [branch] jumps to, in the helper as the patch built it. */
    private fun target(branch: Instruction) = (branch as BuilderOffsetInstruction).target.location.index

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.names(call: String) = (this as? ReferenceInstruction)?.reference?.toString() == call

    /** The CharSequence field [method] first puts into v[register]: where the caption's text goes, read straight from the dex. */
    private fun textPut(method: Method, register: Int) = method.code().first {
        it.opcode == Opcode.IPUT_OBJECT && (it as TwoRegisterInstruction).registerB == register &&
            ((it as ReferenceInstruction).reference as FieldReference).type == "Ljava/lang/CharSequence;"
    }.let { ((it as ReferenceInstruction).reference as FieldReference).let { field -> "${field.definingClass}->${field.name}:${field.type}" } }

    private fun declaredBundles(): Map<String, List<File>> {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        return versions.associateWith { version -> Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") } }
    }

    private fun captionBuilder(method: Method) = AccessFlags.STATIC.isSet(method.accessFlags) &&
        loadsString(method, CAPTION_COMPONENT) && loadsString(method, CAPTION_ROLE) && loadsString(method, CAPTION_DESCRIPTION)

    /** Every static method shaped like a background style anywhere in the app: a drawable and a style in, that style out. */
    private fun backgroundShaped(method: Method) = AccessFlags.STATIC.isSet(method.accessFlags) &&
        method.parameterTypes.size == 2 && method.parameterTypes[0].toString() == DRAWABLE &&
        method.parameterTypes[1].toString() == method.returnType && method.returnType.startsWith("LX/")

    /** [type] and its superclasses the bundle carries. */
    private fun hierarchy(bundle: File, type: String): Map<String, ClassDef> {
        val found = linkedMapOf<String, ClassDef>()
        var next: String? = type
        while (next != null && next !in found) {
            val classDef = FixtureDex.classes(bundle, setOf(next))[next] ?: break
            found[next] = classDef
            next = classDef.superclass
        }
        return found
    }

    @Test
    fun `each declared build builds a reel caption once, and an open one gets its background through the extension`() {
        val checked = mutableSetOf<String>()
        for ((version, bundles) in declaredBundles()) {
            for (bundle in bundles) {
                val name = bundle.name
                val abi = name.substringAfter("-$version-").substringBefore(".apkm")
                val found = FixtureDex.methodsWhere(bundle, { true }) {
                    !it.definingClass.startsWith(EXTENSION_CLASSES) && (captionBuilder(it) || backgroundShaped(it) || readsSwitch(it))
                }
                // Every reader of Facebook's switch for where it cuts a folded caption for its "more", and its class (#490).
                val switchClasses = found.filter(::readsSwitch).flatMap { reader ->
                    listOf(reader.definingClass) + reader.code().mapNotNull { switchRead(it)?.substringBefore("->") }
                }.toSet()
                val builders = found.filter(::captionBuilder)
                assertEquals("$name: static methods building a reel caption's text", 1, builders.size)
                val host = builders.single().definingClass
                assertEquals("$name: the caption's builder method's class", expectedHost[version]?.get(abi), host)
                val limit = builders.single().code().single {
                    it.opcode == Opcode.IPUT && ((it as ReferenceInstruction).reference as FieldReference).type == "I"
                }
                val builderType = ((limit as ReferenceInstruction).reference as FieldReference).definingClass
                val chain = hierarchy(bundle, builderType)
                val backgroundClasses = found.filter(::backgroundShaped).map { it.definingClass }.toSet()
                val styleTypes = found.filter(::backgroundShaped).map { it.returnType }.toSet()
                val styles = FixtureDex.classes(bundle, styleTypes)
                val emptyStyles = styles.values.flatMap { it.staticFields }.map { it.type }.filter { it.startsWith("LX/") }.toSet()
                // Every style combinator taking one more app type, and those types: alignSelf and YogaAlign among them.
                val aligners = FixtureDex.methodsWhere(bundle, { true }) {
                    !it.definingClass.startsWith(EXTENSION_CLASSES) && alignShaped(it, styleTypes)
                }
                val alignClasses = aligners.map { it.definingClass }.toSet() + aligners.map { it.parameterTypes[1].toString() }
                // Every class loading the text layout builder's log tag: its build method among them (#490).
                val measurers = FixtureDex.classesHolding(bundle, TEXT_LAYOUT_BUILDER).associateBy { it.type }
                val classes = FixtureDex.classes(bundle, setOf(host) + backgroundClasses + emptyStyles + alignClasses + switchClasses) +
                    chain + styles + measurers
                val extension = listOf(ExtensionDex.classDef(CAPTION_BACKDROP))

                val context = PatchContexts.of(classes.values.toList() + extension)
                val backdrop = context.findCaptionBackdrop()
                val background = backdrop.background.substringBefore("->")
                val style = backdrop.emptyStyle.substringBefore("->")
                expected[version]?.get(abi)?.let { place ->
                    assertEquals("$name: where the caption's text and its background style are built", place,
                        Place(backdrop.builder.definingClass, backdrop.builderType, style, background, backdrop.text))
                }
                assertEquals("$name: the caption's builder method", host, backdrop.builder.definingClass)
                assertEquals("$name: the text builder", builderType, backdrop.builderType)
                assertTrue("$name: the setter is on the text builder's classes", backdrop.setter.substringBefore("->") in chain)
                assertEquals("$name: the setter takes the style", "($style)V", backdrop.setter.substringAfter(backdrop.setter.substringBefore("(")))

                // alignSelf takes the caption's style and YogaAlign, and FLEX_START is one of YogaAlign's constants (#490).
                val alignSelf = backdrop.alignSelf
                val flexStart = backdrop.flexStart
                assertNotNull("$name: no alignSelf for the caption's style", alignSelf)
                assertNotNull("$name: no FLEX_START", flexStart)
                val align = flexStart!!.substringAfterLast(':')
                assertEquals("$name: alignSelf's shape", "($style$align)$style", "(" + alignSelf!!.substringAfter("("))
                assertEquals("$name: FLEX_START is a YogaAlign", align, flexStart.substringBefore("->"))
                expectedAlign[version]?.get(abi)?.let { assertEquals("$name: alignSelf and FLEX_START", it, alignSelf to flexStart) }

                // Negative control: without Litho's background style, nothing is hooked.
                val bare = PatchContexts.of(classes.filterKeys { it != background }.values.toList() + extension)
                assertThrows("$name: a background style was found without its class", PatchException::class.java) {
                    bare.findCaptionBackdrop()
                }
                // Without YogaAlign the box still goes on, as wide as the reel.
                val noAlign = PatchContexts.of(classes.filterKeys { it != align }.values.toList() + extension).findCaptionBackdrop()
                assertEquals("$name: an alignSelf was found without YogaAlign", null, noAlign.alignSelf)
                assertEquals("$name: the box without YogaAlign", backdrop.background, noAlign.background)
                assertEquals("$name: a folded caption was fitted without alignSelf", null, noAlign.fold)

                // A folded caption's box fits what it shows: the builder's "more" and the one text layout
                // build sizing text from its widest paragraph (#490).
                val fold = backdrop.fold
                assertNotNull("$name: no fit for a folded caption", fold)
                assertEquals("$name: the \"more\" is a text of the caption's builder", "$builderType->",
                    fold!!.more.substringBefore("->") + "->")
                assertTrue("$name: the \"more\" isn't the caption", fold.more != backdrop.text)
                expectedFold[version]?.get(abi)?.let { (more, measurer) ->
                    assertEquals("$name: the \"more\" and the text layout build", more to measurer,
                        fold.more to "${fold.measurer.definingClass}->${fold.measurer.name}")
                }
                val measured = fold.measurer.code()
                assertTrue("$name: the text layout build sizes nothing from the widest paragraph", fold.calls.isNotEmpty())
                assertEquals("$name: every widest-paragraph size is fitted", measured.indices.filter { measured[it].names(DESIRED_WIDTH) },
                    fold.calls)
                // Without the text layout build, the box still fits an open caption and a one-paragraph folded one.
                val noMeasurer = PatchContexts.of(classes.filterKeys { it !in measurers }.values.toList() + extension).findCaptionBackdrop()
                assertEquals("$name: a fit was found without the text layout build", null, noMeasurer.fold)
                assertEquals("$name: alignSelf without the text layout build", alignSelf, noMeasurer.alignSelf)
                // Facebook's switch for where it cuts the last line shown for the "more" goes to the extension (#490).
                val keepsLast = fold.keepsLast
                assertNotNull("$name: no $ELLIPSIS_OFFSET_FIX", keepsLast)
                assertTrue("$name: the switch read is $keepsLast", keepsLast!!.endsWith("->$ELLIPSIS_OFFSET_FIX:Z"))
                expectedSwitch[version]?.get(abi)?.let { assertEquals("$name: the switch", it, keepsLast) }
                // Without the switch's class the box still fits a folded caption, with the switch not known.
                val noSwitch = PatchContexts.of(classes.filterKeys { it != keepsLast.substringBefore("->") }.values.toList() + extension)
                    .findCaptionBackdrop().fold
                assertNotNull("$name: no fit without the switch", noSwitch)
                assertEquals("$name: a switch was found without its class", null, noSwitch!!.keepsLast)

                val original = backdrop.builder.code()
                val build = original[backdrop.buildIndex]
                context.addCaptionBackdrop(backdrop)

                // The helper reads the line limit, asks the extension, and sets a drawable as a background style.
                val helper = context.mutableClassDefBy(host).methods.singleOrNull { it.name == BACKDROP_HELPER }
                assertNotNull("$name: no helper on $host", helper)
                assertEquals("$name: the helper takes the text builder", listOf(builderType), helper!!.parameterTypes.map { it.toString() })
                val helperCode = helper.code()
                assertEquals("$name: the helper reads the line limit first", backdrop.maxLines,
                    (helperCode[0] as ReferenceInstruction).reference.toString())
                // An empty caption gets no box, so the extension sees the text the builder was handed (#490).
                assertEquals("$name: then the caption's text", backdrop.text,
                    (helperCode[1] as? ReferenceInstruction)?.reference?.toString())
                assertEquals("$name: the text field the caption is put into", textPut(backdrop.builder, backdrop.register), backdrop.text)
                assertTrue("$name: the helper asks the extension with both", helperCode[2].names(FOR_CAPTION))
                assertEquals("$name: the line limit and the text handed over", listOf(1, 0),
                    (helperCode[2] as FiveRegisterInstruction).let { listOf(it.registerC, it.registerD) })
                assertEquals("$name: a null answer leaves the caption alone", Opcode.IF_EQZ, helperCode[4].opcode)
                assertTrue("$name: the empty style under the background", helperCode[5].names(backdrop.emptyStyle))
                assertTrue("$name: the background style is made", helperCode[6].names(backdrop.background))
                // The extension says whether the caption may be as wide as its text; yes adds alignSelf at FLEX_START (#490).
                assertTrue("$name: the caption's text read again", helperCode[8].names(backdrop.text))
                assertTrue("$name: the extension asks about the text", helperCode[9].names(HUGS_TEXT))
                assertEquals("$name: a no skips alignSelf", Opcode.IF_EQZ, helperCode[11].opcode)
                assertTrue("$name: FLEX_START", helperCode[12].names(flexStart))
                assertTrue("$name: alignSelf on the background style", helperCode[13].names(alignSelf))
                assertEquals("$name: the background style and FLEX_START handed over", listOf(0, 1),
                    (helperCode[13] as FiveRegisterInstruction).let { listOf(it.registerC, it.registerD) })
                // A fitted caption goes back marked with its line limit and its "more" (#490).
                assertTrue("$name: the caption's text read for the fold", helperCode[15].names(backdrop.text))
                assertTrue("$name: its line limit", helperCode[16].names(backdrop.maxLines))
                assertTrue("$name: its \"more\"", helperCode[17].names(fold.more))
                assertEquals("$name: Facebook's switch for the cut", Opcode.SGET_BOOLEAN to 4,
                    helperCode[18].opcode to (helperCode[18] as OneRegisterInstruction).registerA)
                assertTrue("$name: the switch is $keepsLast", helperCode[18].names(keepsLast))
                assertTrue("$name: the extension marks it", helperCode[19].names(FOLDED_TEXT))
                assertEquals("$name: the text, the line limit, the \"more\" and the switch handed over", listOf(1, 2, 3, 4),
                    callRegisters(helperCode[19]))
                assertEquals("$name: the answer goes back", Opcode.MOVE_RESULT_OBJECT, helperCode[20].opcode)
                assertEquals("$name: into the caption's text", Opcode.IPUT_OBJECT to backdrop.text,
                    helperCode[21].opcode to (helperCode[21] as ReferenceInstruction).reference.toString())
                assertEquals("$name: the answer is what goes back", 1, (helperCode[21] as TwoRegisterInstruction).registerA)
                assertTrue("$name: the style goes on the builder", helperCode[22].names(backdrop.setter))
                assertEquals("$name: a no lands on the setter", 22, target(helperCode[11]))

                // The text layout build sizes text through the extension, with the same registers, and nothing else moves.
                val fitted = context.mutableClassDefBy(fold.measurer.definingClass).methods.single {
                    it.name == fold.measurer.name && it.parameterTypes == fold.measurer.parameterTypes
                }.code()
                assertEquals("$name: the text layout build's opcodes", measured.map { it.opcode }, fitted.map { it.opcode })
                for (at in fold.calls) {
                    assertTrue("$name: the size at $at goes through the extension", fitted[at].names(FIT_WIDTH))
                    assertEquals("$name: the size at $at keeps its text and paint", callRegisters(measured[at]), callRegisters(fitted[at]))
                }
                assertTrue("$name: a widest-paragraph size is left", fitted.none { it.names(DESIRED_WIDTH) })
                assertEquals(Opcode.RETURN_VOID, helperCode.last().opcode)
                assertEquals("$name: no box lands on the return", helperCode.size - 1, target(helperCode[4]))

                // The builder goes through the helper right before it's built, and nothing else moves.
                val patched = context.mutableClassDefBy(host).methods.single {
                    it.name == backdrop.builder.name && it.parameterTypes == backdrop.builder.parameterTypes
                }.code()
                assertEquals("$name: one instruction for the hook", original.size + 1, patched.size)
                val call = patched[backdrop.buildIndex]
                assertTrue("$name: the hook calls the helper", call.names("$host->$BACKDROP_HELPER($builderType)V"))
                assertEquals("$name: the text builder handed over", backdrop.register to 1,
                    (call as RegisterRangeInstruction).let { it.startRegister to it.registerCount })
                assertEquals("$name: the build right after", (build as ReferenceInstruction).reference.toString(),
                    (patched[backdrop.buildIndex + 1] as ReferenceInstruction).reference.toString())
                assertEquals("$name: the rest is Facebook's", original.map { it.opcode },
                    patched.filterIndexed { at, _ -> at != backdrop.buildIndex }.map { it.opcode })

                val inBuild = context.mutableClassDefBy(CAPTION_BACKDROP).methods.single { it.name == "inBuild" }.code()
                assertEquals("$name: CaptionBackdrop.inBuild() isn't switched on", 1,
                    (inBuild[0] as NarrowLiteralInstruction).narrowLiteral)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", declaredBundles().keys, checked)
    }
}
