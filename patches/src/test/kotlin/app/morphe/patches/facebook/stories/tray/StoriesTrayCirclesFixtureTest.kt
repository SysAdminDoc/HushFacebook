/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.stories.tray

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The round stories tray on every declared build and ABI: the row's render method, the list view id
 * it stores and the pull-to-refresh container factories are found by the patch's own lookups, and
 * after the hooks the render reports the id right after the constant and each factory hands its
 * wrapper to the extension before it returns.
 *
 * Read from 585 (2026-10-31): the render method mentions "StoriesHScrollComponent.render", and the
 * factory builds the list with its three-argument constructor. 589's (`LX/03fG;->A0Z`) builds a
 * subclass of the list through that subclass's Context constructor. The test names no obfuscated
 * class, every one is found by shape.
 */
class StoriesTrayCirclesFixtureTest {
    private val versions = Fixtures.versions()

    /**
     * Whether every container factory is an instance method answering an Object, per build. 590's
     * are (arm64 `LX/0an7;->ACv` and two more build the wrapper `LX/01f1;` around a new list and
     * answer it), where 589's `LX/03fG;->A0Z` is static and answers the wrapper's own class.
     */
    private val instanceFactoriesOnly = mapOf(
        "589.0.0.103.55" to false,
        "590.1.0.55.111" to true,
    )

    @Test
    fun `the row reports its list id and each container goes to the extension, on each declared build`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val picked = mutableListOf<ClassDef>()
                val supers = mutableMapOf<String, String?>()
                FixtureDex.forEach(bundle) { dex ->
                    for (classDef in dex.classes) {
                        supers[classDef.type] = classDef.superclass
                        if (classDef.methods.any { mentions(it, STORIES_ROW_RENDER) }) picked += classDef
                    }
                }
                // A factory's return type, or the list subclass it builds (589), may be read from a later dex
                // than the factory, so factories are judged with every superclass known.
                val sizeTypes = picked.flatMap { c -> c.methods.filter { mentions(it, STORIES_ROW_RENDER) } }
                    .map { tileSizeHelperCall(it)?.definingClass ?: tileWidthCall(it).definingClass }.toMutableSet()
                FixtureDex.forEach(bundle) { dex ->
                    picked += dex.classes.filter { c -> c.methods.any { isTrayContainerFactory(it) { type -> supers[type] } } }
                    dex.classes.filter { it.type in sizeTypes }.forEach { helperClass ->
                        picked += helperClass
                        helperClass.methods.filter { it.implementation != null }.forEach { helper ->
                            runCatching { tileWidthCall(helper) }.getOrNull()?.let { sizeTypes += it.definingClass }
                            // 590's Android 9 helper asks the width through a static wrapper (`LX/01zb;->A01`).
                            tileWidthWrapperCalls(helper).forEach { sizeTypes += it.definingClass }
                        }
                    }
                }
                FixtureDex.forEach(bundle) { dex -> picked += dex.classes.filter { it.type in sizeTypes } }
                val classes = picked.distinctBy { it.type }.map { ImmutableClassDef.of(it) }
                val renders = classes.flatMap { c -> c.methods.filter { mentions(it, STORIES_ROW_RENDER) } }
                assertEquals("$name: one row render", 1, renders.size)
                val factories = classes.flatMap { c -> c.methods.filter { isTrayContainerFactory(it) { type -> supers[type] } } }
                assertTrue("$name: at least one container factory", factories.isNotEmpty())
                val instance = factories.filterNot { AccessFlags.STATIC.isSet(it.accessFlags) }
                assertEquals("$name: every factory is an instance method", instanceFactoriesOnly.getValue(version),
                    instance.size == factories.size)
                assertTrue("$name: an instance factory answers something other than an Object",
                    instance.all { it.returnType == "Ljava/lang/Object;" })

                val render = renders.single()
                val constIndex = trayIdIndex(render)
                val renderBefore = render.implementation!!.instructions.toList()

                // 590 works the row's spacing out in the render (arm64 `LX/036Y;->render`, read 2026-12-13).
                // Its Android 9 build keeps the helper (`LX/02BQ;->A00`), which asks the width through a
                // static wrapper on the sizes class (`LX/01zb;->A01`) and has no width call of its own.
                val android9 = name.contains("-minapi")
                assertEquals("$name: the render asks the tile width itself", version.startsWith("590.") && !android9,
                    tileSizeHelperCall(render) == null)
                val context = PatchContexts.of(classes)
                tileSizeHelperCall(render)?.let { context.storiesMethod(it) }?.let { helper ->
                    assertEquals("$name: the helper asks the width through a wrapper", version.startsWith("590.") && android9,
                        runCatching { tileWidthCall(helper) }.isFailure)
                }
                val (widthMethod, heightMethod) = with(context) {
                    val width = storiesMethod(rowTileWidthCall(render))
                    width to tileHeightMethod(classDefBy(width.definingClass))
                }
                val widthBefore = widthMethod.implementation!!.instructions.toList()
                val heightBefore = heightMethod.implementation!!.instructions.toList()
                with(context) {
                    mutableClassDefBy(widthMethod.definingClass).methods
                        .single { it.name == widthMethod.name && it.parameterTypes == widthMethod.parameterTypes }.passTileWidth()
                    mutableClassDefBy(heightMethod.definingClass).methods
                        .single { it.name == heightMethod.name && it.parameterTypes == heightMethod.parameterTypes }.passTileHeight()
                }
                // The width call gets the Context (declared parameter 0), the height call the width (declared parameter 1).
                for ((sized, extension, parameter) in listOf(Triple(widthMethod, TILE_WIDTH, 0), Triple(heightMethod, TILE_HEIGHT, 1))) {
                    val before = if (sized === widthMethod) widthBefore else heightBefore
                    val after = context.mutableClassDefBy(sized.definingClass).methods
                        .single { it.name == sized.name && it.parameterTypes == sized.parameterTypes }.implementation!!
                    val code = after.instructions.toList()
                    val returns = code.indices.filter { code[it].opcode == Opcode.RETURN }
                    assertTrue("$name: ${sized.name} returns", returns.isNotEmpty())
                    for (index in returns) {
                        val call = code[index - 2] as FiveRegisterInstruction
                        assertEquals("$name: ${sized.name} asks the extension before it returns", extension,
                            (call as ReferenceInstruction).reference.toString())
                        assertEquals("$name: ${sized.name} passes its parameter",
                            after.registerCount - sized.parameterTypes.size + parameter, call.registerC)
                        val returned = (code[index] as OneRegisterInstruction).registerA
                        assertEquals("$name: ${sized.name} passes the value it returns", returned, call.registerD)
                        assertEquals("$name: and returns the extension's answer", returned, (code[index - 1] as OneRegisterInstruction).registerA)
                    }
                    assertEquals("$name: ${sized.name} is otherwise as it was",
                        before.count { it.opcode != Opcode.NOP } + 2 * returns.size, code.count { it.opcode != Opcode.NOP })
                }
                with(context) {
                    assertEquals("$name: the lookup finds the same render", render.name, storiesRowRender().name)
                    mutableClassDefBy(render.definingClass).methods.single { it.name == render.name && it.parameterTypes == render.parameterTypes }
                        .reportTrayId(constIndex)
                    factories.forEach { factory ->
                        mutableClassDefBy(factory.definingClass).methods
                            .single { it.name == factory.name && it.parameterTypes == factory.parameterTypes }.passContainer()
                    }
                }

                val rendered = context.mutableClassDefBy(render.definingClass).methods
                    .single { it.name == render.name && it.parameterTypes == render.parameterTypes }.implementation!!.instructions.toList()
                val call = rendered[constIndex + 1]
                assertEquals("$name: the id goes to the extension right after the constant", Opcode.INVOKE_STATIC_RANGE, call.opcode)
                assertEquals("$name: the extension's trayId", TRAY_ID, (call as ReferenceInstruction).reference.toString())
                assertEquals("$name: it hands over the constant's register",
                    (rendered[constIndex] as com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction).registerA,
                    (call as RegisterRangeInstruction).startRegister)
                assertEquals("$name: the render is otherwise as it was",
                    renderBefore.count { it.opcode != Opcode.NOP } + 1, rendered.count { it.opcode != Opcode.NOP })

                for (factory in factories) {
                    val method: Method = context.mutableClassDefBy(factory.definingClass).methods
                        .single { it.name == factory.name && it.parameterTypes == factory.parameterTypes }
                    val after = method.implementation!!.instructions.toList()
                    val returns = after.indices.filter { after[it].opcode == Opcode.RETURN_OBJECT }
                    assertTrue("$name: ${factory.name} returns", returns.isNotEmpty())
                    for (index in returns) {
                        val hook = after[index - 1]
                        assertEquals("$name: the container goes to the extension before the return",
                            TRAY_CONTAINER, (hook as ReferenceInstruction).reference.toString())
                        assertEquals(Opcode.INVOKE_STATIC_RANGE, hook.opcode)
                    }
                    assertEquals("$name: the factory is otherwise as it was",
                        factory.implementation!!.instructions.count { it.opcode != Opcode.NOP } + returns.size,
                        after.count { it.opcode != Opcode.NOP })
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
