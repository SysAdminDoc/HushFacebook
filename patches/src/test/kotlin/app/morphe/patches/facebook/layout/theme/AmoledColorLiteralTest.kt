package app.morphe.patches.facebook.layout.theme

import app.morphe.ExtensionDex
import app.morphe.PatchContexts
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction31i
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference
import com.android.tools.smali.dexlib2.iface.value.IntEncodedValue
import com.android.tools.smali.dexlib2.iface.value.LongEncodedValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The AMOLED sweep over colour literals written in code.
 *
 * <p>A `const-wide/32` carries its value as a narrow literal as well, so a dark grey kept in a
 * long matched, and the sweep put a narrow `const` in its place. ART then rejected the class it
 * sat in: on 580 with every patch on, a static initializer failed with "register v0 has type
 * IntegerConstant but expected Long (Low Half)". The width has to survive the rewrite.
 *
 * <p>Issue #214: each grey reads the page's colour from AmoledTheme, so the Background color row
 * reaches it, where it used to get the patch's colour as a literal. Issue #704: each grey reads a
 * field of its own, named for Facebook's grey, so the theme's switch can put that grey back.
 */
class AmoledColorLiteralTest {
    /** 0xFF1D1B20: opaque, every channel at most 0x2A, and five apart at most. */
    private val darkGrey = -14869728

    /** 0xFF0A2A0A: every channel dark enough, but green, so a banner that keeps its colour. */
    private val darkGreen = 0xFF0A2A0A.toInt()

    private val black = -0x1000000

    private val amoled = "Lapp/morphe/extension/facebook/theme/AmoledTheme;"

    private fun palette(vararg instructions: Instruction): MutableMethod = MutableMethod(
        ImmutableMethod(
            "Lcom/example/Palette;",
            "<clinit>",
            emptyList(),
            "V",
            AccessFlags.STATIC.value or AccessFlags.CONSTRUCTOR.value,
            null,
            null,
            ImmutableMethodImplementation(2, instructions.toList(), null, null),
        ),
    )

    private fun store(opcode: Opcode, type: String) =
        ImmutableInstruction21c(opcode, 0, ImmutableFieldReference("Lcom/example/Palette;", "surface", type))

    private fun Instruction.referenceText() = (this as? ReferenceInstruction)?.reference?.toString()

    @Test
    fun aLongColourStaysALong() {
        val method = palette(
            ImmutableInstruction31i(Opcode.CONST_WIDE_32, 0, darkGrey),
            store(Opcode.SPUT_WIDE, "J"),
            ImmutableInstruction10x(Opcode.RETURN_VOID),
        )

        assertEquals(1, method.blackenDarkColors())
        val written = method.implementation!!.instructions.first()
        assertEquals(Opcode.SGET_WIDE, written.opcode)
        assertEquals(0, (written as OneRegisterInstruction).registerA)
        assertEquals(greyField(darkGrey, wide = true), written.referenceText())
    }

    @Test
    fun anIntColourStaysAnInt() {
        val method = palette(
            ImmutableInstruction31i(Opcode.CONST, 1, darkGrey),
            store(Opcode.SPUT, "I"),
            ImmutableInstruction10x(Opcode.RETURN_VOID),
        )

        assertEquals(1, method.blackenDarkColors())
        val written = method.implementation!!.instructions.first()
        assertEquals(Opcode.SGET, written.opcode)
        assertEquals(1, (written as OneRegisterInstruction).registerA)
        assertEquals(greyField(darkGrey, wide = false), written.referenceText())
    }

    /** Facebook's own black isn't a grey the sweep reads over, as route two leaves it. */
    @Test
    fun facebooksBlackStaysBlack() {
        val method = palette(
            ImmutableInstruction31i(Opcode.CONST, 0, darkGrey),
            ImmutableInstruction31i(Opcode.CONST_WIDE_32, 0, darkGrey),
            ImmutableInstruction31i(Opcode.CONST, 1, black),
            ImmutableInstruction10x(Opcode.RETURN_VOID),
        )

        assertEquals(2, method.blackenDarkColors())
        val (int, long, kept) = method.implementation!!.instructions.take(3)
        assertEquals(greyField(darkGrey, wide = false), int.referenceText())
        assertEquals(greyField(darkGrey, wide = true), long.referenceText())
        assertEquals(Opcode.CONST, kept.opcode)
        assertEquals(black.toLong(), (kept as WideLiteralInstruction).wideLiteral)
    }

    @Test
    fun aDarkColourWithAHueIsLeftAlone() {
        val method = palette(
            ImmutableInstruction31i(Opcode.CONST_WIDE_32, 0, darkGreen),
            store(Opcode.SPUT_WIDE, "J"),
            ImmutableInstruction10x(Opcode.RETURN_VOID),
        )

        assertEquals(0, method.blackenDarkColors())
        val kept = method.implementation!!.instructions.first()
        assertEquals(Opcode.CONST_WIDE_32, kept.opcode)
        assertEquals(darkGreen.toLong(), (kept as WideLiteralInstruction).wideLiteral)
    }

    /** Issue #214: the Background color row's table, in AmoledResources.writtenColours's form. */
    @Test
    fun theRowsTableListsWhatRouteTwoWrote() {
        val ids = mapOf("bg" to 0x7f060010L, "card" to 0x7f060002L, "night" to 0x7f060005L,
            "points" to 0x7f060008L, "pointsAway" to 0x7f060009L, "noId" to null, "nightRef" to 0x7f06000aL)
        val table = writtenColoursTable(
            wrote = setOf("bg", "card", "noId"),
            wroteAtNight = setOf("card", "night", "nightRef", "points"),
            literals = mapOf("bg" to 0xFF242526.toInt(), "card" to 0xFF3A3B3C.toInt(), "night" to 0xFFFFFFFF.toInt(),
                "other" to 0xFFF0F2F5.toInt()),
            references = mapOf("points" to "bg", "pointsAway" to "other", "nightRef" to "other", "lost" to "nowhere"),
            id = { ids[it] },
        )

        assertEquals("7f060002=p/p;7f060005=ffffffff/p;7f060008=p/p;7f06000a=fff0f2f5/p;7f060010=p", table)
    }

    /** Issue #704: the fields the sweep reads, one per grey and width, each named for Facebook's grey. */
    @Test
    fun eachGreyReadsAFieldNamedForIt() {
        val lighter = 0xFF242526.toInt()
        val method = palette(
            ImmutableInstruction31i(Opcode.CONST, 0, darkGrey),
            ImmutableInstruction31i(Opcode.CONST, 1, lighter),
            ImmutableInstruction31i(Opcode.CONST_WIDE_32, 0, darkGrey),
            ImmutableInstruction31i(Opcode.CONST, 1, darkGrey),
            ImmutableInstruction10x(Opcode.RETURN_VOID),
        )
        val greys = mutableSetOf<String>()

        assertEquals(4, method.blackenDarkColors(greys))
        assertEquals("$amoled->GREY_FF1D1B20:I", greyField(darkGrey, wide = false))
        assertEquals("$amoled->GREY_WIDE_FF1D1B20:J", greyField(darkGrey, wide = true))
        assertEquals(setOf(greyField(darkGrey, false), greyField(lighter, false), greyField(darkGrey, true)), greys)
        assertEquals(greyField(lighter, false), method.implementation!!.instructions.toList()[1].referenceText())
    }

    /**
     * Issue #704: AmoledTheme gets each field the sweep reads, holding the patch's colour from the
     * start, so a class Facebook sets up before the switch is read draws what the patch wrote. One
     * the class has already isn't added twice.
     */
    @Test
    fun theFieldsStartWithThePatchsColour() {
        val navy = 0xFF0D1117.toInt()
        val app = PatchContexts.of(listOf(ExtensionDex.classDef(amoled)))
        val fields = setOf(greyField(darkGrey, false), greyField(darkGrey, true))
        with(app) {
            addGreyFields(fields, navy)
            addGreyFields(fields, navy)
        }
        // AmoledTheme's own GREY_WIDE prefix constant is a String; route three's fields are ints and longs.
        val added = app.mutableClassDefBy(amoled).staticFields
            .filter { it.name.startsWith("GREY_") && (it.type == "I" || it.type == "J") }
        assertEquals(listOf("GREY_FF1D1B20:I", "GREY_WIDE_FF1D1B20:J"), added.map { "${it.name}:${it.type}" }.sorted())
        val int = added.single { it.type == "I" }
        val long = added.single { it.type == "J" }
        assertEquals(navy, (int.initialValue as IntEncodedValue).value)
        assertEquals(navy.toLong(), (long.initialValue as LongEncodedValue).value)
        for (field in added) {
            assertTrue(field.name, AccessFlags.PUBLIC.isSet(field.accessFlags) && AccessFlags.STATIC.isSet(field.accessFlags) &&
                AccessFlags.VOLATILE.isSet(field.accessFlags))
        }
    }

    /**
     * Issue #704: the switch's table, in AmoledResources.originalColours's form: Facebook's colour
     * for each resource route two wrote over, by default and at night, read through one `@color/`
     * reference where the default is one.
     */
    @Test
    fun theSwitchsTableListsFacebooksColoursWhereRouteTwoWrote() {
        val ids = mapOf("bg" to 0x7f060010L, "card" to 0x7f060002L, "night" to 0x7f060005L,
            "points" to 0x7f060008L, "noId" to null, "nightRef" to 0x7f06000aL, "lost" to 0x7f06000bL)
        val table = originalColoursTable(
            wrote = setOf("bg", "card", "noId"),
            wroteAtNight = setOf("card", "night", "nightRef", "points", "lost"),
            literals = mapOf("bg" to 0xFF242526.toInt(), "card" to 0xFF3A3B3C.toInt(), "night" to 0xFFFFFFFF.toInt(),
                "other" to 0xFFF0F2F5.toInt()),
            nightLiterals = mapOf("card" to 0xFF333334.toInt(), "night" to 0xFF18191A.toInt(),
                "nightRef" to 0xFF1C1C1D.toInt(), "points" to 0xFF101011.toInt(), "lost" to 0xFF101011.toInt()),
            references = mapOf("points" to "bg", "nightRef" to "other", "lost" to "nowhere"),
            id = { ids[it] },
        )

        assertEquals("7f060002=ff3a3b3c/ff333334;7f060005=ffffffff/ff18191a;7f060008=ff242526/ff101011;" +
            "7f06000a=fff0f2f5/ff1c1c1d;7f060010=ff242526", table)
    }

    /** The extension the build merges in has the stubs the patch fills and the names its fields take. */
    @Test
    fun theExtensionHasWhatTheRowNeeds() {
        val resources = "Lapp/morphe/extension/facebook/theme/AmoledResources;"
        val app = PatchContexts.of(listOf(ExtensionDex.classDef(amoled), ExtensionDex.classDef(resources)))
        with(app) {
            fillWrittenColours("7f060010=p")
            fillOriginalColours("7f060010=ff242526")
        }
        assertTrue("AmoledTheme.load()", ExtensionDex.classDef(amoled).methods.any {
            it.name == "load" && it.parameterTypes.isEmpty() && it.returnType == "V" && AccessFlags.STATIC.isSet(it.accessFlags)
        })
        assertEquals(GREY_FIELD, ExtensionDex.stringConstant(amoled, "GREY"))
        assertEquals(GREY_WIDE_FIELD, ExtensionDex.stringConstant(amoled, "GREY_WIDE"))
    }
}
