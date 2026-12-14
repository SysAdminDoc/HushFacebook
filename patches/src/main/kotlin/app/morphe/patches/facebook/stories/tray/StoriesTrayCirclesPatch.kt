/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.stories.tray

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.executeBytecode
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

internal const val STORIES_CIRCLES_PATCH = "Round stories tray"

/** The string Home's stories row component writes into its trace, which names the method that builds the row. */
internal const val STORIES_ROW_RENDER = "StoriesHScrollComponent.render"

internal const val TRAY_ID = "$EXTENSION_PACKAGE/stories/StoriesTrayCircles;->trayId(I)V"
internal const val TRAY_CONTAINER = "$EXTENSION_PACKAGE/stories/StoriesTrayCircles;->container(Landroid/view/View;)V"
internal const val TILE_WIDTH = "$EXTENSION_PACKAGE/stories/StoriesTrayCircles;->tileWidth(Landroid/content/Context;I)I"
internal const val TILE_HEIGHT = "$EXTENSION_PACKAGE/stories/StoriesTrayCircles;->tileHeight(II)I"

private const val SWIPE_REFRESH = "Landroidx/swiperefreshlayout/widget/SwipeRefreshLayout;"
private const val CONTEXT = "Landroid/content/Context;"
private const val OBJECT = "Ljava/lang/Object;"
private const val RECYCLER_CONSTRUCTOR =
    "Landroidx/recyclerview/widget/RecyclerView;-><init>(Landroid/content/Context;Landroid/util/AttributeSet;I)V"

/** Resource ids of an app's own layout files and views sit in this range. */
private const val FIRST_APP_ID = 0x7f000000L
private const val LAST_APP_ID = 0x7fffffffL

/**
 * Draws Home's stories row as round pictures in one row, the way Instagram does, at a size you pick.
 *
 * Facebook builds the row as a horizontal list of Litho tiles and has no round tile to switch to, so
 * the look is applied to the views. The row's component names its list's view id when it renders,
 * and that id is read from the same method, so the extension knows which list is the stories row.
 * Every factory that builds a pull-to-refresh wrapper around a new list hands the wrapper to the
 * extension, which styles the tiles of the list that carries that id as they appear.
 *
 * In the default selection with its switch off, so nothing changes until it's turned on.
 */
@Suppress("unused")
val storiesTrayCirclesPatch = patch(
    name = "Round stories tray",
    description = "Draws the stories row on Home as round pictures at a size you pick, like Instagram. " +
        "Starts off. Turn it on in Hushfacebook settings > Stories.",
) {
    category("Stories")
    dependsOn(settingsPatch, facebookExtensionPatch)
    compatibleWith(*AppCompatibilities.facebook())

    executeBytecode {
        requireStatusMethod("storiesTrayCircles")
        val render = storiesRowRender()
        val idIndex = trayIdIndex(render)
        val factories = trayContainerFactories()
        val width = rowTileWidthCall(render)
        val sizes = classDefBy(width.definingClass)
        val height = tileHeightMethod(sizes)
        storiesMethod(width).let { found ->
            mutableClassDefBy(sizes.type).methods.single { it.name == found.name && it.parameterTypes == found.parameterTypes }
        }.passTileWidth()
        mutableClassDefBy(sizes.type).methods.single { it.name == height.name && it.parameterTypes == height.parameterTypes }
            .passTileHeight()
        mutableClassDefBy(render.definingClass).methods.single { it.name == render.name && it.parameterTypes == render.parameterTypes }
            .reportTrayId(idIndex)
        factories.forEach { factory ->
            mutableClassDefBy(factory.definingClass).methods.single { it.name == factory.name && it.parameterTypes == factory.parameterTypes }
                .passContainer()
        }
        enableStatus("storiesTrayCircles")
    }
}

/** Whether [method] holds the string [text]. */
internal fun mentions(method: Method, text: String): Boolean =
    method.implementation?.instructions?.any {
        it.opcode == Opcode.CONST_STRING && ((it as ReferenceInstruction).reference as? StringReference)?.string == text
    } == true

/** The method that renders Home's stories row. */
internal fun BytecodePatchContext.storiesRowRender(): Method {
    val found = mutableListOf<Method>()
    classDefForEachReferencing(strings = listOf(STORIES_ROW_RENDER)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.filterTo(found) { mentions(it, STORIES_ROW_RENDER) }
    }
    return found.singleOrNull()
        ?: throw PatchException("$STORIES_CIRCLES_PATCH: expected one method that renders the stories row, found ${found.size}")
}

/**
 * Where the row's list view id is set: the one constant in an app id's range that is stored into a
 * field a couple of instructions later. Returns the constant's index.
 */
internal fun trayIdIndex(render: Method): Int {
    val instructions = render.implementation!!.instructions.toList()
    val found = instructions.indices.filter { index ->
        val instruction = instructions[index]
        instruction.opcode == Opcode.CONST && (instruction as NarrowLiteralInstruction).wideLiteral in FIRST_APP_ID..LAST_APP_ID &&
            instructions.drop(index + 1).take(3).any {
                it.opcode == Opcode.IPUT && (it as OneRegisterInstruction).registerA == (instruction as OneRegisterInstruction).registerA
            }
    }
    return found.singleOrNull()
        ?: throw PatchException("$STORIES_CIRCLES_PATCH: expected one view id stored by the stories row, found ${found.size}")
}

/**
 * Whether [method] builds a pull-to-refresh wrapper around a new list: a method taking a Context
 * that calls the list's own constructor, or (589, `LX/03fG;->A0Z`) the Context constructor of a
 * class that extends the list. Up to 589 it's static and answers a class that extends
 * SwipeRefreshLayout. 590.1.0.55.111 (arm64 `LX/0an7;->ACv`, read 2026-12-12) builds it in an
 * instance method answering an Object, so there every value it returns has to be a wrapper it just
 * made. [superOf] answers a class's superclass, or null when the class isn't known.
 */
internal fun isTrayContainerFactory(method: Method, superOf: (String) -> String?): Boolean {
    val code = method.implementation?.instructions?.toList() ?: return false
    if (method.parameterTypes.map(Any::toString) != listOf(CONTEXT)) return false
    val wraps = if (AccessFlags.STATIC.isSet(method.accessFlags)) {
        superOf(method.returnType) == SWIPE_REFRESH
    } else {
        method.returnType == OBJECT && answersNewWrapper(method, code, superOf)
    }
    return wraps && code.any {
        it.opcode == Opcode.INVOKE_DIRECT && ((it as ReferenceInstruction).reference as? MethodReference)?.let { ref ->
            "${ref.definingClass}->${ref.name}(${ref.parameterTypes.joinToString("")})${ref.returnType}" == RECYCLER_CONSTRUCTOR ||
                (ref.name == "<init>" && ref.parameterTypes.map(Any::toString) == listOf(CONTEXT) &&
                    superOf(ref.definingClass) == RECYCLER_CONSTRUCTOR.substringBefore("->"))
        } == true
    }
}

/**
 * Whether every `return-object` in [method] answers a SwipeRefreshLayout subclass [method] made
 * itself with `new-instance`, along every way to the return. A method that never returns one isn't
 * a factory.
 */
private fun answersNewWrapper(method: Method, code: List<Instruction>, superOf: (String) -> String?): Boolean {
    val returns = code.indices.filter { code[it].opcode == Opcode.RETURN_OBJECT }
    return returns.isNotEmpty() && returns.all { at ->
        val writers = method.writersReaching(at, (code[at] as OneRegisterInstruction).registerA)
        writers.isNotEmpty() && writers.all { writer ->
            writer >= 0 && code[writer].opcode == Opcode.NEW_INSTANCE &&
                superOf(((code[writer] as ReferenceInstruction).reference as TypeReference).type) == SWIPE_REFRESH
        }
    }
}

/** Every container factory in the app. */
internal fun BytecodePatchContext.trayContainerFactories(): List<Method> {
    val found = mutableListOf<Method>()
    // A factory calls the list's constructor, so it names the list's class. 589's builds a subclass of
    // the list and hands it to the wrapper's constructor, which takes the list by its class.
    classDefForEachReferencing(types = listOf(RECYCLER_CONSTRUCTOR.substringBefore("->"))) { classDef: ClassDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.filterTo(found) { isTrayContainerFactory(it) { type -> classDefByOrNull(type)?.superclass } }
    }
    if (found.isEmpty()) throw PatchException("$STORIES_CIRCLES_PATCH: found no factory that wraps a new list for pull to refresh")
    return found
}

/** A method reference written the way a call names it. */
private fun MethodReference.signature(): String = "(${parameterTypes.joinToString("")})$returnType"

/** The method [reference] names. */
internal fun BytecodePatchContext.storiesMethod(reference: MethodReference): Method =
    classDefBy(reference.definingClass).methods.single {
        it.name == reference.name && "(${it.parameterTypes.joinToString("")})${it.returnType}" == reference.signature()
    }

/** Every distinct call in [method] whose reference [matches]. */
private fun calls(method: Method, matches: (MethodReference) -> Boolean): List<MethodReference> =
    method.implementation!!.instructions.mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
        .filter(matches).distinctBy { "${it.definingClass}->${it.name}${it.signature()}" }

/**
 * The tile size helper the row's render calls: a static method taking a Context, the helper, an int
 * and a boolean, answering an int. It works out the row's spacing from Facebook's tile width. Null
 * when the render calls none, as from 590, which works the spacing out in the render itself.
 */
internal fun tileSizeHelperCall(render: Method): MethodReference? {
    val helpers = calls(render) { ref ->
        ref.returnType == "I" && ref.parameterTypes.size == 4 && ref.parameterTypes[0] == "Landroid/content/Context;" &&
            ref.parameterTypes[1] == ref.definingClass && ref.parameterTypes[2] == "I" && ref.parameterTypes[3] == "Z"
    }
    if (helpers.size > 1) throw PatchException("$STORIES_CIRCLES_PATCH: expected one tile size helper called by the stories row, found ${helpers.size}")
    return helpers.singleOrNull()
}

/**
 * The call that works out a story tile's width for the row's [render]: in the tile size helper it
 * calls, or in the render itself when it calls none. 590 inlined the helper (arm64 `LX/036Y;->render`
 * asking `LX/01yq;->A01`, read 2026-12-13). Where the helper asks the width through a static wrapper
 * ([tileWidthWrapperCalls]), the width is the call inside that wrapper.
 */
internal fun BytecodePatchContext.rowTileWidthCall(render: Method): MethodReference {
    val helper = tileSizeHelperCall(render)?.let { storiesMethod(it) } ?: render
    tileWidthCalls(helper).singleOrNull()?.let { return it }
    val wrapped = tileWidthWrapperCalls(helper).mapNotNull { wrapper ->
        classDefByOrNull(wrapper.definingClass)?.let { storiesMethod(wrapper) }?.let(::tileWidthCalls)?.singleOrNull()
    }.distinctBy { "${it.definingClass}->${it.name}${it.signature()}" }
    return wrapped.singleOrNull() ?: tileWidthCall(helper)
}

/** The calls inside [helper] shaped like the tile width: Context, the tile's spacing and a float in, pixels out. */
private fun tileWidthCalls(helper: Method): List<MethodReference> =
    calls(helper) { ref ->
        val parameters = ref.parameterTypes.map(Any::toString)
        ref.returnType == "I" && parameters.size == 3 && parameters[0] == CONTEXT && parameters[1].startsWith("L") && parameters[2] == "F"
    }

/** The call inside [helper] that works out a story tile's width: Context, the tile's spacing and a float in, pixels out. */
internal fun tileWidthCall(helper: Method): MethodReference =
    tileWidthCalls(helper).singleOrNull() ?: throw PatchException("$STORIES_CIRCLES_PATCH: expected one tile width call in ${helper.definingClass}->${helper.name}")

/**
 * The static calls in [helper] that answer an int from a Context and two objects, which may wrap the
 * tile width. 590's Android 9 build keeps the tile size helper (`LX/02BQ;->A00`), and it asks the width
 * through `LX/01zb;->A01(Context, LX/01zh;, LX/02BQ;)I`, which reads the spacing and the float off its
 * objects and asks the width, an instance method there (`A04(Context, LX/01zc;, F)I`, read 2026-12-13).
 */
internal fun tileWidthWrapperCalls(helper: Method): List<MethodReference> =
    helper.implementation!!.instructions.filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
        .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
        .filter { ref ->
            val parameters = ref.parameterTypes.map(Any::toString)
            ref.returnType == "I" && parameters.size == 3 && parameters[0] == CONTEXT && parameters.drop(1).all { it.startsWith("L") }
        }.distinctBy { "${it.definingClass}->${it.name}${it.signature()}" }

/** The static method beside the width that turns a tile's width into its height by multiplying it by the tile's shape. */
internal fun tileHeightMethod(sizes: ClassDef): Method =
    sizes.methods.filter { method ->
        AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "I" &&
            method.parameterTypes.map(Any::toString).let { it.size == 2 && it[0].startsWith("L") && it[1] == "I" } &&
            method.implementation?.instructions?.any { it.opcode == Opcode.MUL_FLOAT_2ADDR || it.opcode == Opcode.MUL_FLOAT } == true
    }.singleOrNull() ?: throw PatchException("$STORIES_CIRCLES_PATCH: expected one tile height method in ${sizes.type}")

/**
 * Puts the extension's answer in place of the int [this] returns, from a call that also gets the
 * method's parameter [parameter]. The call goes in at each return's own label.
 */
private fun MutableMethod.passReturnedInt(parameter: Int, extension: String) {
    val returns = implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN }.map { it.index }
    if (returns.isEmpty()) throw PatchException("$STORIES_CIRCLES_PATCH: $definingClass->$name never returns")
    if (parameterTypes.any { it.toString() == "J" || it.toString() == "D" }) {
        throw PatchException("$STORIES_CIRCLES_PATCH: $definingClass->$name takes a wide parameter")
    }
    // Declared parameters fill the last registers, after this for an instance method.
    val register = implementation!!.registerCount - parameterTypes.size + parameter
    for (index in returns.asReversed()) {
        val value = getInstruction<OneRegisterInstruction>(index).registerA
        if (value > 15 || register > 15) throw PatchException("$STORIES_CIRCLES_PATCH: $definingClass->$name uses high registers")
        addInstructionsAtControlFlowLabel(
            index,
            """
                invoke-static { v$register, v$value }, $extension
                move-result v$value
            """,
        )
    }
}

/** Hands the tile width to the extension with the Context it was worked out for. */
internal fun MutableMethod.passTileWidth() = passReturnedInt(0, TILE_WIDTH)

/** Hands the tile height to the extension with the width it came from. */
internal fun MutableMethod.passTileHeight() = passReturnedInt(1, TILE_HEIGHT)

/** Tells the extension the list view id the row sets, right after the constant that holds it. */
internal fun MutableMethod.reportTrayId(constIndex: Int) {
    val id = getInstruction<OneRegisterInstruction>(constIndex).registerA
    addInstructions(
        constIndex + 1,
        "invoke-static/range { v$id .. v$id }, $TRAY_ID",
    )
}

/**
 * Hands each wrapper the factory returns to the extension. The call goes in at the return's own
 * label, so a branch that jumps straight to the return goes through it too.
 */
internal fun MutableMethod.passContainer() {
    val returns = implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_OBJECT }.map { it.index }
    if (returns.isEmpty()) throw PatchException("$STORIES_CIRCLES_PATCH: $definingClass->$name never returns")
    for (index in returns.asReversed()) {
        val view = getInstruction<OneRegisterInstruction>(index).registerA
        addInstructionsAtControlFlowLabel(
            index,
            "invoke-static/range { v$view .. v$view }, $TRAY_CONTAINER",
        )
    }
}
