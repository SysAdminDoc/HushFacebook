/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels.gesture

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.comments.options.DOCK_NAME
import app.morphe.patches.facebook.comments.options.UFI_DOCK
import app.morphe.patches.facebook.comments.options.reactionPicker
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.parameterRegister
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.patches.facebook.misc.extension.requireParameterIntact
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.extension.requireThisIntact
import app.morphe.patches.facebook.media.taptoplay.FRAGMENT_ACTIVITY
import app.morphe.patches.facebook.media.taptoplay.touchDispatches
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.facebook.reels.doubletap.GESTURE_REACTION
import app.morphe.patches.facebook.reels.doubletap.MUTATE_LIKE
import app.morphe.patches.facebook.reels.doubletap.doubleTapLikes
import app.morphe.patches.facebook.reels.doubletap.hearts
import app.morphe.patches.facebook.reels.doubletap.isGestureReactionComponent
import app.morphe.patches.facebook.reels.doubletap.isReelLike
import app.morphe.patches.facebook.reels.doubletap.mountedView
import app.morphe.patches.facebook.reels.doubletap.turnOffDoubleTapLikePatch
import app.morphe.patches.facebook.reels.hold.SPEED_UP_LOG
import app.morphe.patches.facebook.reels.hold.holdReelFor2xPatch
import app.morphe.patches.facebook.reels.hold.isLongPressHandler
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.executeBytecode
import app.morphe.util.findMutableMethodOf
import app.morphe.util.readsAfter
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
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
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

/**
 * Open a reel's comments with a double tap or a long press, and a feed post's with a long press
 * (issue #179). See GestureAnchors.kt for where each hook goes and what it relies on.
 *
 * It rides on two patches that are already there. Turn off double tap to like puts the hooks that
 * stop a double tap from liking or showing a heart, which the extension's DoubleTapLike also answers
 * for this patch's switch. Hold a reel for 2x hooks the long-press handler's speed-up path by
 * instruction index, so this patch goes in after it and puts its own hook at the handler's first
 * instruction, which moves nothing that one recorded.
 */
@Suppress("unused")
val openCommentsWithGesturePatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Open comments with a gesture",
    description = "Open a reel's comments with a double tap or a long press, on the sheet the Comment button opens, " +
        "instead of liking or holding, and a feed post's with a long press on its photo or name line. Starts off. " +
        "Turn it on in Hushfacebook settings > Reels and Watch. It also lets a long press on a post's text open " +
        "that text to select part of it, a switch in Hushfacebook settings > News feed. Two more switches there make " +
        "holding a post's photo, or its video, open its reactions or give one reaction you pick.",
) {
    category("Reels")
    dependsOn(settingsPatch, turnOffDoubleTapLikePatch, holdReelFor2xPatch)
    compatibleWith(*AppCompatibilities.facebook())

    executeBytecode {
        // Every anchor is found, and every register this patch borrows is checked, before one
        // instruction changes. A build that fails anywhere in the find phase is refused untouched.
        requireStatusMethod("reelGestures")
        val anchors = findGestureAnchors()
        val clipboardWriters = clipboardWriters()
        val copyPopups = copyPopups(clipboardWriters)
        applyGestureAnchors(anchors)
        sendClipboardWrites(clipboardWriters)
        guardCopyPopups(copyPopups)
        enableStatus("reelGestures")
    }
}

private fun refuse(detail: String): Nothing = throw PatchException("$GESTURE_PATCH: $detail")

/** What [findGestureAnchors] found, for [applyGestureAnchors] to change. */
internal class GestureAnchors(
    /** The Comment button object's class and its click handler, the static method taking a view, the object and a boolean. */
    val button: ClassDef,
    val click: Method,
    /** The button object's constructor, and the index among its parameters of the reel it is made for. */
    val constructor: Method,
    val itemParameter: Int,
    /** The reel like helper's double-tap like, and the gesture view's heart. */
    val doubleTapLike: Method,
    val heart: Method,
    /** Each long-press handler's invoke, and the Unit field it ends by returning. */
    val handlers: List<LongPressHook>,
    /** FbFragmentActivity's touch dispatch, where a feed post's long press is timed. */
    val dispatch: Method,
    /** The comment sheet parameters' constructor taking the builder, and the keyboard flag it sets. */
    val params: Method,
    val keyboard: FieldReference,
    /** How the click builds and shows the comment sheet, for a reel with no button object. */
    val sheet: SheetCalls,
    /** The story holder's constructor taking the reel and an Integer, for a handler that keeps no holder. */
    val holderInit: Method,
    /** The reaction tray's constructors, which hand each tray to Hold a feed photo or video to react. */
    val docks: List<Method>,
    /** The onTouch of the touch interceptor the reaction picker gives the tray's popup, and how it reads the tray's pill. */
    val trayTouch: TrayTouch,
    /** How the extension reads which reaction each place in a tray's list holds. */
    val trayReactions: TrayReactions,
)

/**
 * What the extension reads a reaction tray's places through (#607): the tray's [list] of places, the
 * list its accessibility helper numbers its nodes by; the [item] each place is and its [face] field,
 * what the place shows (an interface with isPlaceholder); the one kind of face keeping a
 * FeedbackReaction, by its [reaction] field; and that reaction's [id].
 */
internal class TrayReactions(
    val list: FieldReference,
    val item: String,
    val face: FieldReference,
    val reaction: FieldReference,
    val id: FieldReference,
) {
    val faceType: String get() = face.type
    val model: String get() = reaction.definingClass
}

/**
 * The tray popup's touch interceptor's [touch], and the fields it reads the tray's pill through: its
 * own [controller] field holding the picker, the picker's [dock] field holding the tray, and the
 * tray's [pill] drawable, the one whose bounds [touch] tests a press against.
 */
internal class TrayTouch(val touch: Method, val controller: FieldReference, val dock: FieldReference, val pill: FieldReference)

/**
 * One long-press handler's `invoke` and the static field of the Unit it returns, and its constructor
 * with the index among its parameters of the reel it captures.
 */
internal class LongPressHook(val invoke: Method, val unit: FieldReference, val constructor: Method, val itemParameter: Int)

/**
 * The calls the Comment button's click makes to build the comment sheet and show it, and the log
 * names and number it hands the builder: [build] takes the context, the view, the session, the reel
 * (twice from 590), the reel's feedback (null here), the environment's [surface], the reel's props
 * ([wrap] of [merge] of the reel and its holder's [story]) and the viewer config among nulls. Each
 * invoke is written in its range form.
 */
internal class SheetCalls(
    val build: MethodReference,
    val show: MethodReference,
    val surface: MethodReference,
    val surfaceInvoke: String,
    val story: MethodReference,
    val storyInvoke: String,
    val merge: MethodReference,
    val wrap: MethodReference,
    val names: List<String>,
    val number: Int,
) {
    val environment: String get() = surface.definingClass
    val holder: String get() = story.definingClass
    val config: String get() = build.parameterTypes[configArgument].toString()

    /** How many arguments the builder takes, and where its number goes. */
    val arguments: Int get() = build.parameterTypes.size
    val numberArgument: Int get() = numberArgumentOf(build)

    /** 1 when the builder takes the reel a second time right after the first (590), 0 before. */
    val repeatsReel: Int get() = repeatsReelOf(build)

    /** Where the builder takes the feedback, the surface, the props, the config and the two log names. */
    val feedbackArgument: Int get() = FEEDBACK_ARGUMENT + repeatsReel
    val surfaceArgument: Int get() = SURFACE_ARGUMENT + repeatsReel
    val propsArgument: Int get() = PROPS_ARGUMENT + repeatsReel
    val configArgument: Int get() = CONFIG_ARGUMENT + repeatsReel
    val nameArguments: List<Int> get() = NAME_ARGUMENTS.map { it + repeatsReel }
}

/** Where [build] takes its number: right before the two booleans it ends with. */
private fun numberArgumentOf(build: MethodReference) = build.parameterTypes.size - 3

/** How many arguments [build], a comment sheet builder, takes past [SHEET_BUILD_SIZE]: the reel's second copy from 590. */
private fun repeatsReelOf(build: MethodReference) = build.parameterTypes.size - SHEET_BUILD_SIZE

/**
 * Where the comment sheet's builder takes the reel's feedback, the surface, the props, the viewer
 * config and its two log names. 587 moved the feedback from argument 8 to 4, ahead of the surface
 * and the props, and left the rest where 586 had them. 590 (`LX/0D79;->A00`, read 2026-12-12) takes
 * the reel again at 4, which the click hands the same reel, and moves each of these one further on.
 */
private const val FEEDBACK_ARGUMENT = 4
private const val SURFACE_ARGUMENT = 5
private const val PROPS_ARGUMENT = 6
private const val CONFIG_ARGUMENT = 11
private val NAME_ARGUMENTS = listOf(12, 13)

// 585 put a List after the four log names (the click passes null), so the builder takes 20 arguments
// with the number at 17. 590's second reel makes it 21.
private const val SHEET_BUILD_SIZE = 20

private val STATIC_INVOKES = setOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE)

private fun Instruction.methodReference() = (this as? ReferenceInstruction)?.reference as? MethodReference

private fun MethodReference.parameters() = parameterTypes.map(CharSequence::toString)

private fun MethodReference.key() = "$definingClass->$name${parameters().joinToString("", "(", ")")}$returnType"

private fun FieldReference.fieldKey() = "$definingClass->$name:$type"

/** The range form of a virtual or interface [call]'s opcode, or null for any other. */
private fun rangeInvoke(call: Instruction) = when (call.opcode) {
    Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE -> "invoke-virtual/range"
    Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE -> "invoke-interface/range"
    else -> null
}

/**
 * The comment sheet's builder as [click] calls it, once, with its shape checked: the context, the
 * view, the session and the reel ([itemType]) first, from 590 the reel again, then the reel's
 * feedback, the surface and the props (objects), the two comments, the composer action and the search
 * prompt, the config, four log names, a List, then a number and two booleans.
 */
private fun isSheetBuild(call: MethodReference, itemType: String): Boolean {
    val types = call.parameters()
    val again = repeatsReelOf(call)
    if (again !in 0..1 || types.take(4) != listOf(CONTEXT, VIEW, FB_USER_SESSION, itemType)) return false
    if (again == 1 && types[4] != itemType) return false
    fun at(argument: Int) = types[argument + again]
    return listOf(FEEDBACK_ARGUMENT, SURFACE_ARGUMENT, PROPS_ARGUMENT, CONFIG_ARGUMENT).all { at(it).startsWith("L") } &&
        at(7) == GRAPHQL_COMMENT && at(8) == GRAPHQL_COMMENT && at(9) == COMPOSER_ACTION &&
        at(10) == SEARCH_PROMPT && (12 until 16).all { at(it) == STRING } && at(16) == LIST &&
        types.takeLast(3) == listOf("I", "Z", "Z") && call.returnType.startsWith("L")
}

/** The literal [code] last puts in [register] before [at], when that write is a constant; null otherwise. */
private fun literalBefore(code: List<Instruction>, at: Int, register: Int): Any? {
    for (index in at - 1 downTo 0) {
        val write = code[index]
        if (!write.opcode.setsRegister() || (write as? OneRegisterInstruction)?.registerA != register) continue
        return when (write.opcode) {
            Opcode.CONST_STRING, Opcode.CONST_STRING_JUMBO -> ((write as ReferenceInstruction).reference as StringReference).string
            Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST -> (write as NarrowLiteralInstruction).narrowLiteral
            else -> null
        }
    }
    return null
}

/** What [click] builds the comment sheet from, for the reel type [itemType]. Refuses unless every call is found once. */
internal fun sheetCalls(click: Method, itemType: String): SheetCalls {
    val code = click.implementation!!.instructions.toList()
    val where = "the Comment button's click"
    val builds = code.indices.filter { at ->
        code[at].opcode in STATIC_INVOKES && code[at].methodReference()?.let { isSheetBuild(it, itemType) } == true
    }
    val buildAt = builds.singleOrNull()
        ?: refuse("expected $where to build the comment sheet once, with a $COMPOSER_ACTION and a $SEARCH_PROMPT, found ${builds.size}")
    val build = code[buildAt].methodReference()!!
    val first = (code[buildAt] as? RegisterRangeInstruction)?.startRegister
        ?: refuse("$where builds the comment sheet without a register range")
    val names = NAME_ARGUMENTS.map { literalBefore(code, buildAt, first + it + repeatsReelOf(build)) as? String }
    val number = literalBefore(code, buildAt, first + numberArgumentOf(build)) as? Int
    if (names.any { it == null } || number == null) refuse("$where hands the comment sheet's builder no constant log names and number")

    fun distinct(what: String, matches: (Instruction, MethodReference) -> Boolean): Pair<Instruction, MethodReference> {
        val calls = code.mapNotNull { call -> call.methodReference()?.takeIf { matches(call, it) }?.let { call to it } }
            .distinctBy { it.second.key() }
        return calls.singleOrNull() ?: refuse("expected $where to make one $what, found ${calls.size}")
    }
    // 590 hands the show the session too, between the context and the sheet (arm64 `LX/0D79;->A02`).
    val (_, show) = distinct("call showing the sheet (${CONTEXT}, ${build.returnType})") { call, it ->
        call.opcode in STATIC_INVOKES && it.parameters() in listOf(
            listOf(CONTEXT, build.returnType),
            listOf(CONTEXT, FB_USER_SESSION, build.returnType),
        )
    }
    val surfaceType = build.parameterTypes[SURFACE_ARGUMENT + repeatsReelOf(build)].toString()
    val propsType = build.parameterTypes[PROPS_ARGUMENT + repeatsReelOf(build)].toString()
    val (surfaceCall, surface) = distinct("call answering the sheet's surface ($surfaceType)") { call, it ->
        rangeInvoke(call) != null && it.parameterTypes.isEmpty() && it.returnType == surfaceType
    }
    val (mergeCall, merge) = distinct("static merging the reel and its story") { call, it ->
        call.opcode in STATIC_INVOKES && it.parameters() == listOf(itemType, GRAPHQL_STORY) && it.returnType == GRAPHQL_STORY
    }
    // The story comes from the holder right before the merge, and the merge goes straight into the wrap.
    val mergeAt = code.indexOf(mergeCall)
    val storyCall = code.getOrNull(mergeAt - 2)
    val story = storyCall?.methodReference()
    val wrap = code.getOrNull(mergeAt + 2)?.methodReference()
    if (storyCall == null || story == null || rangeInvoke(storyCall) == null || story.parameterTypes.isNotEmpty() ||
        story.returnType != GRAPHQL_STORY || code[mergeAt - 1].opcode != Opcode.MOVE_RESULT_OBJECT
    ) {
        refuse("$where doesn't ask the reel's story holder for its story right before merging it")
    }
    if (wrap == null || code[mergeAt + 2].opcode !in STATIC_INVOKES || wrap.parameters() !in listOf(listOf(GRAPHQL_STORY), listOf(OBJECT)) ||
        wrap.returnType != propsType || code[mergeAt + 1].opcode != Opcode.MOVE_RESULT_OBJECT
    ) {
        refuse("$where doesn't wrap the merged story as the sheet's props ($propsType) right after merging it")
    }
    return SheetCalls(
        build, show, surface, rangeInvoke(surfaceCall)!!, story, rangeInvoke(storyCall)!!, merge, wrap,
        names.map { it!! }, number!!,
    )
}

internal fun BytecodePatchContext.findGestureAnchors(): GestureAnchors {
    val likes = classDefByStrings(MUTATE_LIKE, StringComparisonType.EQUALS).flatMap { owner -> owner.methods.filter(::isReelLike) }
    val like = likes.singleOrNull()
        ?: refuse("expected one reel like holding \"$MUTATE_LIKE\", found ${likes.size}")
    val helper = classDefBy(like.definingClass)
    val doubleTapLike = doubleTapLikes(helper).singleOrNull()
        ?: refuse("expected the reel like helper to have one double-tap like taking two objects and a boolean")
    val itemType = doubleTapLike.parameterTypes[0].toString()

    val buttons = classDefByStrings(COMMENT_TAP, StringComparisonType.EQUALS).mapNotNull { owner ->
        owner.methods.singleOrNull { isCommentClick(it, owner) }?.let { owner to it }
    }
    val (button, click) = buttons.singleOrNull()
        ?: refuse("expected one class with a static click handler holding \"$COMMENT_TAP\" taking a view, itself and a boolean, found ${buttons.size}")
    // The extension's stub calls the handler from outside Facebook's package.
    if (!AccessFlags.PUBLIC.isSet(button.accessFlags) || !AccessFlags.PUBLIC.isSet(click.accessFlags)) {
        refuse("the Comment button's ${button.type}->${click.name} isn't public, so the extension can't call it")
    }
    val constructors = button.methods.filter { it.name == "<init>" }
    val constructor = constructors.singleOrNull() ?: refuse("expected ${button.type} to have one constructor, found ${constructors.size}")
    val items = constructor.parameterTypes.withIndex().filter { it.value.toString() == itemType }
    val itemParameter = items.singleOrNull()?.index
        ?: refuse("expected ${button.type}'s constructor to take the reel ($itemType) once, found ${items.size}")
    val returns = constructor.implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }.map { it.index }
    if (returns.isEmpty()) refuse("${button.type}'s constructor never returns")
    // The hook reads the object ({@code p0}) in a 4-bit register next to the scratch v0, which needs 1 local.
    if (constructor.localRegisterCount() !in 1..14) {
        refuse("${button.type}'s constructor has ${constructor.localRegisterCount()} local register(s), needs 1 to 14")
    }
    // Facebook's constructors reuse a register once they're done with what it held, the object's included.
    constructor.requireThisIntact(GESTURE_PATCH, returns)
    constructor.requireParameterIntact(GESTURE_PATCH, itemParameter, returns)
    val sheet = sheetCalls(click, itemType)
    val holderInit = holderInit(classDefByOrNull(sheet.holder) ?: refuse("this build has no ${sheet.holder}"), itemType)

    val components = classDefByStrings(GESTURE_REACTION, StringComparisonType.EQUALS).filter(::isGestureReactionComponent)
    val component = components.singleOrNull()
        ?: refuse("expected one class whose constructor holds \"$GESTURE_REACTION\", found ${components.size}")
    val viewType = mountedView(component) ?: refuse("$GESTURE_REACTION's onCreateMountContent doesn't make one view")
    val view = classDefByOrNull(viewType) ?: refuse("this build has no $viewType")
    val heart = hearts(view).singleOrNull()
        ?: refuse("expected the gesture view to have one static heart holding \"shortFormVideoUnit\"")

    val handlerClasses = classDefByStrings(SPEED_UP_LOG, StringComparisonType.EQUALS).filter(::isLongPressHandler)
    if (handlerClasses.isEmpty()) refuse("no long-press handler holds \"$SPEED_UP_LOG\"")
    // What the extension reads off a handler to open the sheet of a reel with no button, by name, and the type the helper casts it to.
    val kept = mapOf(
        ITEM_FIELD to itemType,
        SESSION_FIELD to FB_USER_SESSION,
        ENVIRONMENT_FIELD to sheet.environment,
        STORY_FIELD to sheet.holder,
        CONFIG_FIELD to sheet.config,
    )
    val handlers = handlerClasses.map { handler ->
        kept.forEach { (name, type) ->
            val field = handler.fields.singleOrNull { it.name == name && !AccessFlags.STATIC.isSet(it.accessFlags) }
            if (field?.type != type) refuse("the long-press handler ${handler.type} keeps no $name of type $type")
        }
        val invokes = handler.methods.filter(::isInvoke)
        val invoke = invokes.singleOrNull() ?: refuse("expected ${handler.type} to have one invoke(Object)Object, found ${invokes.size}")
        val units = unitReturns(invoke)
        val unit = units.singleOrNull()
            ?: refuse("expected ${handler.type}->invoke to return one Unit field, found ${units.size}")
        val made = handler.methods.filter { it.name == "<init>" }
        val init = made.singleOrNull() ?: refuse("expected ${handler.type} to have one constructor, found ${made.size}")
        val reels = init.parameterTypes.withIndex().filter { it.value.toString() == itemType }
        val reel = reels.singleOrNull()?.index
            ?: refuse("expected ${handler.type}'s constructor to take the reel ($itemType) once, found ${reels.size}")
        val ends = init.implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }.map { it.index }
        if (ends.isEmpty()) refuse("${handler.type}'s constructor never returns")
        if (init.localRegisterCount() !in 1..14) {
            refuse("${handler.type}'s constructor has ${init.localRegisterCount()} local register(s), needs 1 to 14")
        }
        init.requireThisIntact(GESTURE_PATCH, ends)
        init.requireParameterIntact(GESTURE_PATCH, reel, ends)
        LongPressHook(invoke, unit, init, reel)
    }

    val activity = classDefByOrNull(FRAGMENT_ACTIVITY) ?: refuse("this build has no $FRAGMENT_ACTIVITY")
    val dispatches = touchDispatches(activity)
    val dispatch = dispatches.singleOrNull()
        ?: refuse("expected $FRAGMENT_ACTIVITY to declare one dispatchTouchEvent(MotionEvent)Z, found ${dispatches.size}")

    val feedbackParams = classDefByOrNull(FEEDBACK_PARAMS) ?: refuse("this build has no $FEEDBACK_PARAMS")
    val keyboard = keyboardFlag(feedbackParams) ?: refuse("$FEEDBACK_PARAMS's toString reads no boolean after \"$KEYBOARD_LABEL\"")
    val builds = feedbackParams.methods.filter { it.name == "<init>" && it.parameterTypes.map(CharSequence::toString) != listOf(PARCEL) }
    val params = builds.singleOrNull()
        ?: refuse("expected $FEEDBACK_PARAMS to have one constructor besides the Parcel one, found ${builds.size}")
    keyboardStore(params, keyboard)
        ?: refuse("expected $FEEDBACK_PARAMS's constructor to store ${keyboard.name} once, from a register nothing reads after the store")
    val dock = classDefByOrNull(UFI_DOCK) ?: refuse("this build has no $UFI_DOCK")
    val docks = dockConstructors(dock)
    val picker = reactionPicker(
        classDefByStrings(DOCK_NAME, StringComparisonType.EQUALS).filterNot { it.type.startsWith(EXTENSION_CLASSES) },
    )
    val trayTouch = trayTouch(picker) { type -> classDefByOrNull(type) }
    val trayReactions = trayReactions(
        dock,
        classDefBy(picker.definingClass),
        classOf = { type -> classDefByOrNull(type) },
        reactions = classDefByStrings(FEEDBACK_REACTION_LABEL, StringComparisonType.EQUALS).filterNot { it.type.startsWith(EXTENSION_CLASSES) },
        keeping = { type ->
            buildList {
                classDefForEachReferencing(types = listOf(type)) { owner -> if (!owner.type.startsWith(EXTENSION_CLASSES)) add(owner) }
            }
        },
    )
    return GestureAnchors(
        button, click, constructor, itemParameter, doubleTapLike, heart, handlers, dispatch, params, keyboard, sheet, holderInit, docks,
        trayTouch, trayReactions,
    )
}

/**
 * How the extension reads which reaction each place in [dock]'s list holds: the list, the class each
 * place is (made in [picker], the class opening the reaction picker), what the place shows, the one
 * kind of that keeping a FeedbackReaction (among the classes [keeping] that type) and the reaction's
 * id (from its toString, among [reactions], the classes holding its label). Each class and field the
 * extension reads is public, since it reads them from its own package.
 */
internal fun trayReactions(
    dock: ClassDef,
    picker: ClassDef,
    classOf: (String) -> ClassDef?,
    reactions: List<ClassDef>,
    keeping: (String) -> List<ClassDef>,
): TrayReactions {
    val list = trayList(dock)
    val made = trayPlaceMade(picker)
    val item = classOf(made.definingClass) ?: refuse("this build has no ${made.definingClass}, a place in the reaction tray")
    val faceType = made.parameterTypes[1].toString()
    val faces = item.fields.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == faceType }
    val face = faces.singleOrNull()
        ?: refuse("expected ${item.type} to keep what it shows ($faceType) in one field, found ${faces.size}")
    val shown = classOf(faceType) ?: refuse("this build has no $faceType, what a tray's place shows")
    if (!AccessFlags.INTERFACE.isSet(shown.accessFlags)) refuse("$faceType, what a tray's place shows, isn't an interface")
    if (shown.methods.none { it.name == PLACEHOLDER && it.returnType == "Z" && it.parameterTypes.isEmpty() }) {
        refuse("$faceType has no $PLACEHOLDER()Z")
    }
    val (reaction, id) = reactionId(reactions)
    val models = keeping(reaction.type).filter { owner -> owner.interfaces.any { it.toString() == faceType } }
        .flatMap { owner -> owner.fields.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == reaction.type } }
        .distinctBy { "${it.definingClass}->${it.name}" }
    val model = models.singleOrNull()
        ?: refuse("expected one $faceType to keep a FeedbackReaction (${reaction.type}) in one field, found ${models.size}")
    val owners = listOf(dock, item, shown, reaction) + (classOf(model.definingClass) ?: refuse("this build has no ${model.definingClass}"))
    owners.filterNot { AccessFlags.PUBLIC.isSet(it.accessFlags) }.forEach { refuse("${it.type} isn't public, so the extension can't read it") }
    listOf(list, face, model, id).filterNot { field ->
        owners.first { it.type == field.definingClass }.fields.any { it.name == field.name && AccessFlags.PUBLIC.isSet(it.accessFlags) }
    }.forEach { refuse("${it.definingClass}->${it.name} isn't public, so the extension can't read it") }
    return TrayReactions(list, item.type, face, model, id)
}

/** [dock]'s one instance list, its places in the order its accessibility helper numbers its nodes. */
internal fun trayList(dock: ClassDef): FieldReference {
    val lists = dock.fields.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == TRAY_LIST }
    return lists.singleOrNull() ?: refuse("expected ${dock.type} to keep one $TRAY_LIST, found ${lists.size}")
}

/** The one constructor [picker] calls for a place in the tray: taking the tray, what the place shows and a number. */
internal fun trayPlaceMade(picker: ClassDef): MethodReference {
    val made = picker.methods.flatMap { method -> method.implementation?.instructions?.toList().orEmpty() }
        .filter { it.opcode == Opcode.INVOKE_DIRECT || it.opcode == Opcode.INVOKE_DIRECT_RANGE }
        .mapNotNull { it.methodReference() }
        .filter { call ->
            val types = call.parameters()
            call.name == "<init>" && types.size == 3 && types[0] == UFI_DOCK && types[1].startsWith("L") && types[2] == "I"
        }
        .distinctBy { it.key() }
    return made.singleOrNull()
        ?: refuse("expected ${picker.type} to make one kind of place in the tray, taking it, an object and a number, found ${made.size}")
}

/**
 * The class of FeedbackReaction, the one among [holders] whose own toString holds
 * [FEEDBACK_REACTION_LABEL], and its id: the one int field of its own that toString reads.
 */
internal fun reactionId(holders: List<ClassDef>): Pair<ClassDef, FieldReference> {
    val labelled = holders.flatMap { owner ->
        owner.methods.filter { method ->
            method.name == "toString" && method.parameterTypes.isEmpty() && method.returnType == STRING &&
                method.implementation?.instructions?.any {
                    ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == FEEDBACK_REACTION_LABEL
                } == true
        }.map { owner to it }
    }
    val (reaction, written) = labelled.singleOrNull()
        ?: refuse("expected one toString holding \"$FEEDBACK_REACTION_LABEL\", found ${labelled.size}")
    val ids = written.implementation!!.instructions.filter { it.opcode == Opcode.IGET }
        .mapNotNull { (it as ReferenceInstruction).reference as? FieldReference }
        .filter { it.definingClass == reaction.type && it.type == "I" }
        .distinctBy { it.name }
    val id = ids.singleOrNull() ?: refuse("expected ${reaction.type}'s toString to read one int of its own, found ${ids.size}")
    return reaction to id
}

/**
 * The onTouch of the touch interceptor [picker], the method that opens the reaction tray, gives the
 * tray's popup: the class it news up last before its one call to setTouchInterceptor, which
 * implements OnTouchListener. Its onTouch needs four free locals for the hook, and reads the tray's
 * pill as [trayPill] says.
 */
internal fun trayTouch(picker: Method, classOf: (String) -> ClassDef?): TrayTouch {
    val code = picker.implementation!!.instructions.toList()
    val sets = code.withIndex().filter { (_, instruction) ->
        instruction.opcode == Opcode.INVOKE_VIRTUAL &&
            ((instruction as ReferenceInstruction).reference as? MethodReference)?.let {
                it.definingClass == POPUP_WINDOW && it.name == SET_TOUCH_INTERCEPTOR
            } == true
    }
    val set = sets.singleOrNull()
        ?: refuse("expected ${picker.definingClass}->${picker.name} to set one touch interceptor, found ${sets.size}")
    val made = code.subList(0, set.index).lastOrNull { it.opcode == Opcode.NEW_INSTANCE }
        ?: refuse("${picker.definingClass}->${picker.name} news up nothing before setTouchInterceptor")
    val type = ((made as ReferenceInstruction).reference as TypeReference).type
    val listener = classOf(type) ?: refuse("this build has no $type, the tray's touch interceptor")
    if (listener.interfaces.none { it.toString() == ON_TOUCH_LISTENER }) refuse("$type isn't an OnTouchListener")
    val touches = listener.methods.filter { method ->
        method.name == "onTouch" && method.returnType == "Z" && method.implementation != null &&
            method.parameterTypes.map(CharSequence::toString) == listOf(VIEW, MOTION)
    }
    val touch = touches.singleOrNull() ?: refuse("expected $type to have one onTouch(View, MotionEvent), found ${touches.size}")
    if (touch.localRegisterCount() < 4) refuse("$type's onTouch has ${touch.localRegisterCount()} local registers, the hook needs 4")
    return trayPill(touch)
}

/**
 * How [touch], the tray popup's touch interceptor, reads the tray's pill: the one drawable it calls
 * getBounds on, read from a field just before; the one field it reads the tray (that field's class)
 * from; and its own one field holding what the tray is read from.
 */
internal fun trayPill(touch: Method): TrayTouch {
    val type = touch.definingClass
    val body = touch.implementation!!.instructions.toList()
    val measures = body.withIndex().filter { (_, instruction) ->
        instruction.opcode == Opcode.INVOKE_VIRTUAL &&
            ((instruction as ReferenceInstruction).reference as? MethodReference)?.let {
                it.definingClass == DRAWABLE && it.name == GET_BOUNDS
            } == true
    }
    val measure = measures.singleOrNull()
        ?: refuse("expected $type's onTouch to measure one drawable, found ${measures.size}")
    val read = body.getOrNull(measure.index - 1)?.takeIf { it.opcode == Opcode.IGET_OBJECT }
    val pill = (read as? ReferenceInstruction)?.reference as? FieldReference
    if (pill == null || pill.type != DRAWABLE ||
        (read as TwoRegisterInstruction).registerA != (measure.value as FiveRegisterInstruction).registerC
    ) refuse("$type's onTouch doesn't read the drawable it measures from a field just before")
    fun fieldsRead(wanted: (FieldReference) -> Boolean) = body.filter { it.opcode == Opcode.IGET_OBJECT }
        .mapNotNull { (it as ReferenceInstruction).reference as? FieldReference }.filter(wanted).distinct()
    val docks = fieldsRead { it.type == pill.definingClass }
    val dock = docks.singleOrNull()
        ?: refuse("expected $type's onTouch to read the tray (${pill.definingClass}) from one field, found ${docks.size}")
    val controllers = fieldsRead { it.definingClass == type && it.type == dock.definingClass }
    val controller = controllers.singleOrNull()
        ?: refuse("expected $type to read ${dock.definingClass} from one field of its own, found ${controllers.size}")
    return TrayTouch(touch, controller, dock, pill)
}

/** Every constructor of the reaction tray, each still holding the tray in this at every return. */
internal fun dockConstructors(dock: ClassDef): List<Method> {
    val inits = dock.methods.filter { it.name == "<init>" }
    if (inits.isEmpty()) refuse("${dock.type} has no constructor")
    inits.forEach { init ->
        val ends = returnsOf(init)
        if (ends.isEmpty()) refuse("${dock.type}'s constructor never returns")
        init.requireThisIntact(GESTURE_PATCH, ends)
    }
    return inits
}

private fun returnsOf(method: Method): List<Int> =
    method.implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }.map { it.index }

/**
 * [holder]'s one public constructor taking the reel ([itemType]) and an Integer, which leaves the story
 * unset so the holder derives it from the reel when asked. The video controls' long-press handler, the
 * only one Clean mode makes, keeps no holder, so the sheet helper makes one with it.
 */
internal fun holderInit(holder: ClassDef, itemType: String): Method {
    if (!AccessFlags.PUBLIC.isSet(holder.accessFlags)) refuse("the story holder ${holder.type} isn't public, so the extension can't make one")
    val inits = holder.methods.filter {
        it.name == "<init>" && AccessFlags.PUBLIC.isSet(it.accessFlags) && it.parameterTypes.map(CharSequence::toString) == listOf(itemType, INTEGER)
    }
    return inits.singleOrNull()
        ?: refuse("expected the story holder ${holder.type} to have one public constructor taking the reel ($itemType) and an Integer, found ${inits.size}")
}

internal fun BytecodePatchContext.applyGestureAnchors(anchors: GestureAnchors) {
    // The registers and the stub are checked before anything changes.
    val stub = mutableClassDefBy(REEL_GESTURES).methods.singleOrNull {
        it.name == OPEN_STUB && it.returnType == "Z" && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == listOf(OBJECT, OBJECT, "Z")
    } ?: refuse("$REEL_GESTURES has no static Z $OPEN_STUB(Object, Object, boolean)")
    val sheetStub = mutableClassDefBy(REEL_GESTURES).methods.singleOrNull {
        it.name == SHEET_STUB && it.returnType == "Z" && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == List(6) { OBJECT }
    } ?: refuse("$REEL_GESTURES has no static Z $SHEET_STUB taking six objects")
    val keyStub = mutableClassDefBy(REACTION_HOLD).methods.singleOrNull {
        it.name == REACTION_KEY_STUB && it.returnType == "I" && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == listOf(OBJECT, "I")
    } ?: refuse("$REACTION_HOLD has no static I $REACTION_KEY_STUB(Object, int)")
    if (mutableClassDefBy(REACTION_HOLD).methods.any { it.name == REACTION_KEY_HELPER }) {
        refuse("$REACTION_HOLD already has a $REACTION_KEY_HELPER")
    }
    val doubleTap =mutableClassDefBy(anchors.doubleTapLike.definingClass).findMutableMethodOf(anchors.doubleTapLike)
    doubleTap.requireLocals(GESTURE_PATCH, 1)
    val itemRegister = doubleTap.parameterRegister(0)
    val handlers = anchors.handlers.map { hook ->
        mutableClassDefBy(hook.invoke.definingClass).findMutableMethodOf(hook.invoke).also { it.requireLocals(GESTURE_PATCH, 1) }
    }

    // The Comment button's click handler, pressed from the extension.
    val button = anchors.button.type
    stub.addInstructions(
        0,
        """
            check-cast p0, $VIEW
            check-cast p1, $button
            invoke-static { p0, p1, p2 }, $button->${anchors.click.name}($VIEW${button}Z)V
            const/4 p0, 0x1
            return p0
        """,
    )

    // Each new Comment button object, with the reel it is made for, at every return of its constructor.
    val constructor = mutableClassDefBy(button).findMutableMethodOf(anchors.constructor)
    val item = constructor.parameterRegister(anchors.itemParameter)
    constructor.implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }.map { it.index }
        .asReversed().forEach { index ->
            constructor.addInstructionsAtControlFlowLabel(
                index,
                """
                    move-object/from16 v0, $item
                    invoke-static { p0, v0 }, $REMEMBER
                """,
            )
        }

    // A reel with no button object: its sheet built and shown the way the click does, from what its
    // long-press handler keeps, by a helper with registers of its own.
    val sheet = anchors.sheet
    val itemType = anchors.constructor.parameterTypes[anchors.itemParameter].toString()
    val helperTypes = listOf(VIEW, FB_USER_SESSION, itemType, sheet.environment, sheet.holder, sheet.config)
    val helper = "$REEL_GESTURES->$SHEET_HELPER(${helperTypes.joinToString("")})Z"
    mutableClassDefBy(REEL_GESTURES).methods.add(sheetHelper(sheet, helperTypes, anchors.holderInit))
    sheetStub.addInstructions(
        0,
        helperTypes.withIndex().joinToString("\n") { (index, type) -> "check-cast p$index, $type" } +
            """

                invoke-static/range { p0 .. p5 }, $helper
                move-result p0
                return p0
            """,
    )

    // Each long-press handler, with the reel it captured, at every return of its constructor.
    anchors.handlers.forEach { hook ->
        val made = mutableClassDefBy(hook.constructor.definingClass).findMutableMethodOf(hook.constructor)
        val reel = made.parameterRegister(hook.itemParameter)
        made.implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }.map { it.index }
            .asReversed().forEach { index ->
                made.addInstructionsAtControlFlowLabel(
                    index,
                    """
                        move-object/from16 v0, $reel
                        invoke-static { p0, v0 }, $REMEMBER_HANDLER
                    """,
                )
            }
    }

    // A double tap's reel, first thing in the reel like helper's double-tap like: taken here, it returns without liking.
    doubleTap.addInstructionsWithLabels(
        0,
        """
            move-object/from16 v0, $itemRegister
            invoke-static { v0 }, $DOUBLE_TAP
            move-result v0
            if-eqz v0, :stock
            return-void
        """,
        ExternalLabel("stock", doubleTap.getInstruction(0)),
    )

    // The view a double tap landed on, first thing in the gesture view's heart (its second parameter).
    mutableClassDefBy(anchors.heart.definingClass).findMutableMethodOf(anchors.heart)
        .addInstruction(0, "invoke-static/range { p1 .. p1 }, $NOTE_VIEW")

    // A long press, first thing in each handler: taken here, it returns Unit, as the handler does when it has nothing to do.
    handlers.forEachIndexed { index, handler ->
        val unit = anchors.handlers[index].unit
        handler.addInstructionsWithLabels(
            0,
            """
                invoke-static/range { p0 .. p1 }, $LONG_PRESS
                move-result v0
                if-eqz v0, :stock
                sget-object v0, ${unit.definingClass}->${unit.name}:${unit.type}
                return-object v0
            """,
            ExternalLabel("stock", handler.getInstruction(0)),
        )
    }

    // Each reaction tray, as its constructor returns, for Hold a feed photo or video to react to click a chosen reaction in.
    anchors.docks.forEach { init ->
        val made = mutableClassDefBy(init.definingClass).findMutableMethodOf(init)
        returnsOf(made).asReversed().forEach { index ->
            made.addInstructionsAtControlFlowLabel(index, "invoke-static/range { p0 .. p0 }, $DOCK_MADE")
        }
    }

    // What a tray's place holds, by the FeedbackReaction id of the reaction there, so the extension
    // clicks a chosen reaction by what it is, never by where it sits (#607): the stub hands the tray
    // and the place to a helper with a register of its own, since the stub may have none.
    val keyHelper = "$REACTION_HOLD->$REACTION_KEY_HELPER(${OBJECT}I)I"
    mutableClassDefBy(REACTION_HOLD).methods.add(reactionKeyHelper(anchors.trayReactions))
    keyStub.addInstructions(
        0,
        """
            invoke-static { p0, p1 }, $keyHelper
            move-result p0
            return p0
        """,
    )

    // First thing in the tray popup's touch interceptor: a press off a hold's tray closes it, and the
    // interceptor returns true before Facebook reads the touch as a pick. The tray's pill is read the
    // way the interceptor reads it, null when there's no tray to read it from.
    val tray = anchors.trayTouch
    fun FieldReference.descriptor() = fieldKey()
    val trayTouch = mutableClassDefBy(tray.touch.definingClass).findMutableMethodOf(tray.touch)
    trayTouch.addInstructionsWithLabels(
        0,
        """
            const/4 v3, 0x0
            move-object/from16 v0, p0
            iget-object v0, v0, ${tray.controller.descriptor()}
            if-eqz v0, :ask
            iget-object v0, v0, ${tray.dock.descriptor()}
            if-eqz v0, :ask
            iget-object v3, v0, ${tray.pill.descriptor()}
            :ask
            move-object/from16 v1, p1
            move-object/from16 v2, p2
            invoke-static/range { v1 .. v3 }, $TRAY_TOUCHED
            move-result v0
            if-eqz v0, :stock
            const/4 v0, 0x1
            return v0
        """,
        ExternalLabel("stock", trayTouch.getInstruction(0)),
    )

    // Every touch on a Facebook screen, with the activity, for a press held on a feed post. The
    // extension may turn the rest of a gesture it took into a cancel; the range form borrows no register.
    mutableClassDefBy(FRAGMENT_ACTIVITY).findMutableMethodOf(anchors.dispatch)
        .addInstruction(0, "invoke-static/range { p0 .. p1 }, $FEED_PRESS")

    // Whether each comment sheet raises the keyboard when it first loads, as the constructor that builds
    // its parameters stores it: the sheet a feed hold opened keeps it down. Only the register the store
    // reads changes; the constructor reuses the object's register before it returns.
    val params = mutableClassDefBy(FEEDBACK_PARAMS).findMutableMethodOf(anchors.params)
    val store = keyboardStore(params, anchors.keyboard)
        ?: refuse("$FEEDBACK_PARAMS's constructor no longer stores ${anchors.keyboard.name} once from a register it drops")
    val value = (params.implementation!!.instructions[store] as TwoRegisterInstruction).registerA
    params.addInstructionsAtControlFlowLabel(
        store,
        """
            invoke-static { v$value }, $KEYBOARD
            move-result v$value
        """,
    )
}

/**
 * The builder's arguments from the comments on, in the register after the props up to its last: the
 * config, the click's own log names and number, and null or false for the rest. The click passes
 * sometimes a search prompt and null for the List.
 */
private fun sheetArguments(sheet: SheetCalls): String = (sheet.propsArgument + 1 until sheet.arguments).joinToString("\n") { argument ->
    val register = "v$argument"
    val zero = if (argument < 16) "const/4" else "const/16"
    when (argument) {
        sheet.configArgument -> "move-object/from16 $register, p5"
        in sheet.nameArguments -> {
            val name = sheet.names[sheet.nameArguments.indexOf(argument)].replace("\\", "\\\\").replace("\"", "\\\"")
            "const-string $register, \"$name\""
        }
        sheet.numberArgument -> "const $register, ${sheet.number}"
        else -> "$zero $register, 0x0"
    }
}

/**
 * The extension's helper taking [types] (the view, the session, the reel, the environment, the
 * story holder and the config): it builds the comment sheet with the values the click passes, shows
 * it, and answers whether there was one. v0 up are the builder's arguments, one register each. With no story holder
 * it makes one from the reel with [holderInit], as Facebook does for a reel it has no story for yet;
 * the register after the props is free until the arguments fill it. The reel goes in v3, and again
 * in v4 for a builder that takes it twice (590). The feedback (v4, v5 from 590) goes in null: the
 * click passes the button's copy of the reel's feedback, but the builder takes the props' own when it
 * gets none.
 */
private fun sheetHelper(sheet: SheetCalls, types: List<String>, holderInit: Method): MutableMethod {
    val build = sheet.build
    val surface = sheet.surface
    val story = sheet.story
    val holder = "${sheet.holder}-><init>(${holderInit.parameterTypes.joinToString("")})V"
    val reelAgain = if (sheet.repeatsReel == 1) "move-object v4, v3" else ""
    // The session is the builder's third argument, still in v2 when the sheet is shown.
    val shown = if (sheet.show.parameterTypes.size == 3) "v0, v2, v1" else "v0, v1"
    val feedback = sheet.feedbackArgument
    val surfaced = sheet.surfaceArgument
    val props = sheet.propsArgument
    val spare = props + 1
    return ImmutableMethod(
        REEL_GESTURES,
        SHEET_HELPER,
        types.map { ImmutableMethodParameter(it, null, null) },
        "Z",
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(sheet.arguments + types.size),
    ).toMutable().apply {
        addInstructions(
            0,
            """
                move-object/from16 v1, p0
                invoke-virtual { v1 }, $VIEW->getContext()$CONTEXT
                move-result-object v0
                move-object/from16 v2, p1
                move-object/from16 v3, p2
                $reelAgain
                const/4 v$feedback, 0x0
                move-object/from16 v$surfaced, p3
                ${sheet.surfaceInvoke} { v$surfaced .. v$surfaced }, ${surface.key()}
                move-result-object v$surfaced
                move-object/from16 v$props, p4
                if-nez v$props, :holder
                new-instance v$props, ${sheet.holder}
                const/4 v$spare, 0x0
                invoke-direct { v$props, v3, v$spare }, $holder
                :holder
                ${sheet.storyInvoke} { v$props .. v$props }, ${story.key()}
                move-result-object v$props
                invoke-static { v3, v$props }, ${sheet.merge.key()}
                move-result-object v$props
                invoke-static { v$props }, ${sheet.wrap.key()}
                move-result-object v$props
${sheetArguments(sheet)}
                invoke-static/range { v0 .. v${sheet.arguments - 1} }, ${build.key()}
                move-result-object v1
                if-eqz v1, :none
                invoke-static { $shown }, ${sheet.show.key()}
                const/4 v0, 0x1
                return v0
                :none
                const/4 v0, 0x0
                return v0
            """,
        )
    }
}

/**
 * The helper [REACTION_KEY_HELPER] the patch adds to the extension: given a tray and a place (p0
 * and p1, with v0 its own), the FeedbackReaction id of the reaction at that place of the tray's list
 * ([places]), -1 for a place holding anything else (a placeholder still loading included), and -2,
 * the stub's own answer, for anything not a tray or a place past the list's end.
 */
private fun reactionKeyHelper(places: TrayReactions): MutableMethod = ImmutableMethod(
    REACTION_HOLD,
    REACTION_KEY_HELPER,
    listOf(ImmutableMethodParameter(OBJECT, null, null), ImmutableMethodParameter("I", null, null)),
    "I",
    AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
    null,
    null,
    MutableMethodImplementation(3),
).toMutable().apply {
    addInstructions(
        0,
        """
            instance-of v0, p0, $UFI_DOCK
            if-eqz v0, :end
            check-cast p0, $UFI_DOCK
            iget-object p0, p0, ${places.list.fieldKey()}
            if-eqz p0, :end
            if-ltz p1, :end
            invoke-interface { p0 }, $LIST->size()I
            move-result v0
            if-ge p1, v0, :end
            invoke-interface { p0, p1 }, $LIST->get(I)$OBJECT
            move-result-object p0
            instance-of v0, p0, ${places.item}
            if-eqz v0, :other
            check-cast p0, ${places.item}
            iget-object p0, p0, ${places.face.fieldKey()}
            if-eqz p0, :other
            invoke-interface { p0 }, ${places.faceType}->$PLACEHOLDER()Z
            move-result v0
            if-nez v0, :other
            instance-of v0, p0, ${places.model}
            if-eqz v0, :other
            check-cast p0, ${places.model}
            iget-object p0, p0, ${places.reaction.fieldKey()}
            if-eqz p0, :other
            iget v0, p0, ${places.id.fieldKey()}
            return v0
            :other
            const/4 v0, -0x1
            return v0
            :end
            const/4 v0, -0x2
            return v0
        """,
    )
}

/**
 * The index of [params]' one store of [flag], when nothing reads the register it stores from once
 * the store has run, so a hook just before it can change that register for the store alone; null otherwise.
 */
internal fun keyboardStore(params: Method, flag: FieldReference): Int? {
    val code = params.implementation?.instructions?.toList() ?: return null
    val stores = code.indices.filter { index ->
        val field = (code[index] as? ReferenceInstruction)?.reference as? FieldReference
        code[index].opcode == Opcode.IPUT_BOOLEAN && field != null &&
            field.definingClass == flag.definingClass && field.name == flag.name && field.type == flag.type
    }
    val store = stores.singleOrNull() ?: return null
    val value = (code[store] as TwoRegisterInstruction).registerA
    return store.takeIf { params.readsAfter(store, value).isEmpty() }
}

/** The boolean field [params]' toString appends after [KEYBOARD_LABEL], the flag that raises the comment sheet's keyboard. */
internal fun keyboardFlag(params: ClassDef): FieldReference? {
    val code = params.methods.singleOrNull { it.name == "toString" && it.parameterTypes.isEmpty() }
        ?.implementation?.instructions?.toList() ?: return null
    val label = code.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == KEYBOARD_LABEL }
    if (label < 0) return null
    val read = code.drop(label + 1).firstOrNull { it.opcode == Opcode.IGET_BOOLEAN } ?: return null
    val field = (read as ReferenceInstruction).reference as FieldReference
    return field.takeIf { it.definingClass == params.type && it.type == "Z" && params.fields.any { declared -> declared.name == it.name } }
}

/** The static Unit fields [invoke] returns: a static read of a field of its own type, returned straight away. */
internal fun unitReturns(invoke: Method): List<FieldReference> {
    val code = invoke.implementation?.instructions?.toList().orEmpty()
    return code.withIndex().mapNotNull { (index, instruction) ->
        val next = code.getOrNull(index + 1) ?: return@mapNotNull null
        val field = (instruction as? ReferenceInstruction)?.reference as? FieldReference
        if (instruction.opcode != Opcode.SGET_OBJECT || field == null || field.type != field.definingClass ||
            next.opcode != Opcode.RETURN_OBJECT ||
            (next as OneRegisterInstruction).registerA != (instruction as OneRegisterInstruction).registerA
        ) {
            null
        } else {
            field
        }
    }.distinctBy { it.toString() }
}

internal fun isInvoke(method: Method): Boolean =
    method.name == "invoke" && !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == OBJECT &&
        method.parameterTypes.map(CharSequence::toString) == listOf(OBJECT) && method.implementation != null

/** The Comment button's click handler: static, taking a view, its own class and a boolean, holding [COMMENT_TAP]. */
internal fun isCommentClick(method: Method, owner: ClassDef): Boolean =
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
        method.parameterTypes.map(CharSequence::toString) == listOf(VIEW, owner.type, "Z") &&
        app.morphe.patches.facebook.feed.holdsString(method, COMMENT_TAP)
