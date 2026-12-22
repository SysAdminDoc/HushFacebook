/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels.hold

import app.morphe.patcher.PackageMetadata
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.media.reelspeed.originGetters
import app.morphe.patches.facebook.media.reelspeed.speedSetters
import app.morphe.patches.facebook.media.taptoplay.FRAGMENT_ACTIVITY
import app.morphe.patches.facebook.media.taptoplay.GROOT_PLAY
import app.morphe.patches.facebook.media.taptoplay.MOTION_EVENT
import app.morphe.patches.facebook.media.taptoplay.grootPlays
import app.morphe.patches.facebook.media.taptoplay.touchDispatches
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.parameterRegister
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import java.util.WeakHashMap

internal const val PATCH = "Hold a reel for 2x"

/**
 * What [reelLiftGuardPatch] found in each patching run, for Hold a reel for 2x, which runs after it
 * and can't find the release listeners again once their flags are hooked.
 */
private val foundAnchors = WeakHashMap<PackageMetadata, ReelHoldAnchors>()

/**
 * The hooks Hold a reel for 2x and Keep the reel speed share, put in once whichever is picked: every
 * touch on a Facebook screen, each long-press handler's speed-up path, the release listeners' two
 * flags, and FbGrootPlayer's speed setter, with the extension's speed getter stub filled. On the
 * accounts Facebook gives its own hold, the release listener sits on every reel, hears every lift
 * and puts back the speed the reel was drawn at, so without these a tap took a reel picked at 1.5x
 * back to normal speed (issue #25). The extension's ReelHold says what each answers.
 *
 * Declared before Hold a reel for 2x, whose dependsOn would otherwise read it as null while this
 * file initializes.
 */
internal val reelLiftGuardPatch = patch {
    dependsOn(settingsPatch)

    execute {
        val anchors = findReelHoldAnchors()
        synchronized(foundAnchors) { foundAnchors[packageMetadata] = anchors }
        applyReelLiftGuard(anchors)
    }
}

/**
 * A reel you hold plays at double speed until you let go, through the speed-up Facebook's Reels
 * controls already have behind server flags. See ReelHoldAnchors.kt for where the controls decide,
 * and the extension's ReelHold for each answer.
 *
 * The long-press handlers' speed-up flag, the overlay's check of it before it gives a reel its
 * release listener, the release listeners' two flags and the edge check each hand their answer to
 * the extension on its way out, and so does the read of the hold speed. The edge check also hands
 * the extension its press and the reel's view first thing, for the switch that keeps the hold to a
 * reel's right third. Each handler tells the
 * extension when it takes the speed-up path, every touch on a Facebook screen when a gesture starts
 * and ends, so the release listener puts the speed back only after a hold, and FbGrootPlayer's
 * speed setter each player and speed it gets, going on with the speed the extension answers: a
 * hold's lift gets the speed the reel played at before the hold, which the extension reads through
 * the player's speed getter, filled into its stub.
 *
 * In the default selection with its switch off: while it's on, a hold on a reel speeds it up
 * instead of opening Facebook's long-press menu, which is a choice to make.
 *
 * The touch dispatch, the speed-up paths, the release listeners' flags and the speed setter come
 * from [reelLiftGuardPatch], which Keep the reel speed brings too; this patch adds the rest.
 *
 * Its second switch, Hold a feed video for 2x, times a hold on a video playing in a feed itself, since
 * a feed video has no long press: see [applyFeedVideoHold]. Hold a video story for 2x (#700) is the
 * same hold in the story viewer, whose StoryViewerActivity extends FbFragmentActivity and hands its
 * touches to it, so it needs no hook of its own: the extension tells the story viewer apart by its
 * activity and a story's player by its origin.
 */
@Suppress("unused")
val holdReelFor2xPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Hold a reel for 2x",
    description = "Hold a reel to play it at double speed, and let go to go back to normal. Handy for skimming. " +
        "The reel's more button still opens Facebook's long-press menu. A second switch does the same for videos " +
        "playing in the feed and in Watch, and a third keeps the plain 2x pill without Facebook's \"Pull down to lock " +
        "2x speed\" hint. All start off. Turn them on in Hushfacebook settings > Reels and Watch. Hold a video story " +
        "for 2x, under Stories, does it for the right side of a video story.",
) {
    category("Playback")
    dependsOn(settingsPatch, reelLiftGuardPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        // The guard found every anchor, and checked every flag call's answer, before anything changed.
        val anchors = synchronized(foundAnchors) { foundAnchors[packageMetadata] }
            ?: refuse("the release guard it depends on didn't run first")
        val feed = findFeedVideoAnchors(anchors)
        applyReelHoldAnchors(anchors)
        applyFeedVideoHold(anchors, feed)
        applyLockHint()
        enableStatus("reelHold")
    }
}

/** What [findFeedVideoAnchors] found, for [applyFeedVideoHold]. */
internal class FeedVideoAnchors(val attach: Method, val playerParameter: Int, val container: FieldReference, val origin: Method)

/**
 * Hold a feed video for 2x's anchors: FbGrootPlayer's attach of its view, the one ViewGroup field of
 * the player it writes, its PlayerOrigin getter, which tells a Reels viewer's player from a feed's,
 * and the speed setter. The extension's stubs reach the field, the getter and the setter from
 * outside Facebook's package, so all three must be public.
 */
internal fun findFeedVideoAnchors(anchors: ReelHoldAnchors): FeedVideoAnchors {
    val player = anchors.setter.definingClass
    val attaches = classDefByStrings(ATTACH_VIEW_LOG, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { holder -> holder.methods.mapNotNull { m -> attachedPlayerParameter(m, player)?.let { m to it } } }
    val (attach, playerParameter) = attaches.singleOrNull()
        ?: refuse("expected one static attach holding \"$ATTACH_VIEW_LOG\" taking a ViewGroup and $player, found ${attaches.size}")
    if (attach.localRegisterCount() < 2) refuse("the attach ${attach.name} has fewer than two locals to hand its arguments over in")
    val written = containersWritten(attach, classDefBy(player))
    val container = written.singleOrNull()
        ?: refuse("expected the attach to write one ViewGroup field of $player, found ${written.map { it.name }}")
    val field = classDefBy(player).fields.singleOrNull { it.name == container.name && it.type == container.type }
        ?: refuse("$player declares no ${container.name}")
    if (!AccessFlags.PUBLIC.isSet(field.accessFlags) || AccessFlags.STATIC.isSet(field.accessFlags)) {
        refuse("$player's ${container.name} isn't a public instance field, so the extension can't read it")
    }
    if (!AccessFlags.PUBLIC.isSet(anchors.setter.accessFlags) || AccessFlags.STATIC.isSet(anchors.setter.accessFlags)) {
        refuse("the speed setter ${anchors.setter.name} isn't a public instance method, so the extension can't call it")
    }
    val origins = originGetters(classDefBy(player))
    val origin = origins.singleOrNull() ?: refuse("expected one PlayerOrigin getter on $player, found ${origins.size}")
    if (!AccessFlags.PUBLIC.isSet(origin.accessFlags)) {
        refuse("the PlayerOrigin getter ${origin.name} isn't public, so the extension can't call it")
    }
    return FeedVideoAnchors(attach, playerParameter, container, origin)
}

/**
 * First in the attach, the container and the player, read into its first two locals, which nothing
 * has written at the method's start; first in the touch dispatch, the activity and the event, ahead
 * of the guard's hook, so a hold that sped a video up turns the rest of its gesture into a cancel
 * before Facebook sees it. The extension's playerView stub reads the container field, its
 * playerOrigin stub calls the getter, and its setPlayerSpeed stub calls the setter, which the guard
 * hooked, so a reel's hold still hears it.
 */
internal fun applyFeedVideoHold(anchors: ReelHoldAnchors, feed: FeedVideoAnchors) {
    val player = anchors.setter.definingClass
    val hold = mutableClassDefBy(FEED_VIDEO_HOLD)
    fun stub(name: String, returnType: String, parameters: List<String>) = hold.methods.singleOrNull {
        it.name == name && it.returnType == returnType && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == parameters
    } ?: refuse("$FEED_VIDEO_HOLD has no static $returnType $name(${parameters.joinToString("")})")
    val view = stub(PLAYER_VIEW_STUB, VIEW_GROUP, listOf("Ljava/lang/Object;"))
    val origin = stub(PLAYER_ORIGIN_STUB, "Ljava/lang/Object;", listOf("Ljava/lang/Object;"))
    val speed = stub(SET_PLAYER_SPEED_STUB, "V", listOf("Ljava/lang/Object;", "F"))

    val attach = mutableClassDefBy(feed.attach.definingClass).findMutableMethodOf(feed.attach)
    attach.addInstructions(
        0,
        """
            move-object/from16 v0, ${attach.parameterRegister(0)}
            move-object/from16 v1, ${attach.parameterRegister(feed.playerParameter)}
            invoke-static { v0, v1 }, $FEED_ATTACHED
        """,
    )
    mutableClassDefBy(FRAGMENT_ACTIVITY).findMutableMethodOf(anchors.dispatch)
        .addInstruction(0, "invoke-static/range { p0 .. p1 }, $FEED_TOUCH")
    view.addInstructions(
        0,
        """
            check-cast p0, $player
            iget-object p0, p0, $player->${feed.container.name}:$VIEW_GROUP
            return-object p0
        """,
    )
    origin.addInstructions(
        0,
        """
            check-cast p0, $player
            invoke-virtual/range { p0 .. p0 }, $player->${feed.origin.name}()${feed.origin.returnType}
            move-result-object p0
            return-object p0
        """,
    )
    speed.addInstructions(
        0,
        """
            check-cast p0, $player
            invoke-virtual/range { p0 .. p1 }, $player->${anchors.setter.name}(F)V
            return-void
        """,
    )
}

/**
 * Hide the pull down to lock hint's two hooks: first in the 2x pill's constructor, its state goes
 * through the extension's LockHint and back, and first in the Reels pill's, its hints flag does.
 * A build where either pill moved keeps the rest of Hold a reel for 2x, with that pill's hint left
 * as Facebook draws it and a warning saying why. Hide the 2x popups hooks the same two pills' renders,
 * the reel gesture's two toasts, the seek bar plugin's component, the feed video "2x speed" tip and
 * the "2x speed" chip Facebook's own feed video hold draws while it plays a video at 2x.
 */
internal fun applyLockHint() {
    applyVideoLockHint()
    applyReelLockHint()
    applyReelLockPopups()
    applyVideoLockPopup()
    applyFeedHoldNux()
    applyFeedHoldChip()
}

/**
 * Facebook's own feed video hold (#343) turns on one boolean of the feed video component's state
 * while it plays the video at 2x, and the component's render draws a "2x speed" chip while that
 * boolean is on. Right after the render's one read of it, the extension's LockHint answers, so the
 * chip isn't drawn with Hide the 2x popups on. The hold, its speed and its haptic stay Facebook's.
 * The boolean is found from the hold itself (see [holdChipUpdates]), never by its name.
 */
private fun applyFeedHoldChip() {
    fun skip(why: String) = patchLog.warning(
        "$PATCH: $why. Hide the 2x popups leaves the 2x chip of Facebook's own feed video hold alone in this build",
    )
    val components = classDefByStrings(HOLD_NUX_UPDATE, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
    val component = components.singleOrNull() ?: return skip("expected one feed video component, found ${components.size}")
    val updates = classDefByStrings(FEED_HOLD_LOG, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { holder ->
            holder.methods.flatMap { method ->
                holdChipUpdates(method, component.type) { call ->
                    classDefByOrNull(call.definingClass)?.methods?.firstOrNull {
                        it.name == call.name && it.returnType == call.returnType &&
                            it.parameterTypes.map(CharSequence::toString) == call.parameterTypes.map(CharSequence::toString)
                    }
                }
            }
        }
        .distinct()
    val update = updates.singleOrNull() ?: return skip("expected one state update in Facebook's feed video hold, found ${updates.size}")
    val applies = madeTypes(component).mapNotNull(::classDefByOrNull).mapNotNull { stateUpdateMethod(it, update.type) }
    val apply = applies.singleOrNull() ?: return skip("expected one state container for that update, found ${applies.size}")
    val flag = caseFlag(apply, update.case) ?: return skip("its state container sets no flag for case ${update.case}")
    val reads = component.methods.flatMap { method -> flagReads(method, flag).map { method to it } }
    val (render, read) = reads.singleOrNull() ?: return skip("expected one read of the 2x chip's flag, found ${reads.size}")
    val mutable = mutableClassDefBy(component.type).findMutableMethodOf(render)
    // A branch onto the instruction after the read would go past the extension and draw the chip.
    if ((mutable.getInstruction(read + 1) as BuilderInstruction).location.labels.isNotEmpty()) {
        return skip("${render.definingClass}->${render.name} has a jump right after the 2x chip's flag read")
    }
    val shows = mutable.getInstruction<OneRegisterInstruction>(read).registerA
    mutable.addInstructions(
        read + 1,
        """
            invoke-static/range { v$shows .. v$shows }, $HOLD_CHIP_SHOWS
            move-result v$shows
        """,
    )
}

/**
 * First in the feed video "2x speed" tip's check, a yes from the extension answers false, ahead of
 * the lock the check takes, so its timer is neither read nor saved.
 */
private fun applyFeedHoldNux() {
    val holders = classDefByStrings(HOLD_NUX_SHOWN, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
    val checks = holders.flatMap { holder -> holder.methods.filter(::isHoldNuxCheck) }
    if (checks.isEmpty() && holders.size == 1) return applyInlinedHoldNux(holders.single())
    val check = checks.singleOrNull() ?: return patchLog.warning(
        "$PATCH: expected one feed video 2x tip check, found ${checks.size}. Hide the 2x popups leaves that tip alone in this build",
    )
    val mutable = mutableClassDefBy(check.definingClass).findMutableMethodOf(check)
    if (mutable.localRegisterCount() < 1) return patchLog.warning(
        "$PATCH: the feed video 2x tip check has no register free. Hide the 2x popups leaves that tip alone in this build",
    )
    mutable.addInstructions(
        0,
        """
            invoke-static { }, $HIDES_HOLD_NUX
            move-result v0
            if-eqz v0, :check
            const/4 v0, 0x0
            return v0
        """,
        ExternalLabel("check", mutable.getInstruction(0)),
    )
}

/**
 * 586's Android 9 build and 587's arm64 build have no check to hook (587's 32-bit build still does): the player's setup reads the
 * tip's flag under the class's lock and skips the tip when it's set. Right after that read, a yes from the extension
 * reads as set too, so the tip is skipped the same way and its timer is neither read nor saved.
 */
private fun applyInlinedHoldNux(holder: ClassDef) {
    val flags = holdNuxFlags(holder)
    val sites = mutableListOf<Pair<Method, Int>>()
    classDefForEachReferencing(types = listOf(holder.type)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.forEach { method -> holdNuxReads(method, holder, flags).forEach { sites += method to it } }
    }
    val (method, read) = sites.singleOrNull() ?: return patchLog.warning(
        "$PATCH: expected one feed video 2x tip check or one read of its flag, found ${sites.size} reads. " +
            "Hide the 2x popups leaves that tip alone in this build",
    )
    val mutable = mutableClassDefBy(method.definingClass).findMutableMethodOf(method)
    // A branch onto the read's own check would go past the extension and show the tip.
    if ((mutable.getInstruction(read + 1) as BuilderInstruction).location.labels.isNotEmpty()) return patchLog.warning(
        "$PATCH: ${method.definingClass}->${method.name} has a jump onto its 2x tip flag's check. " +
            "Hide the 2x popups leaves that tip alone in this build",
    )
    val flag = mutable.getInstruction<OneRegisterInstruction>(read).registerA
    mutable.addInstructions(
        read + 1,
        """
            if-nez v$flag, :read
            invoke-static { }, $HIDES_HOLD_NUX
            move-result v$flag
        """,
        ExternalLabel("read", mutable.getInstruction(read + 1)),
    )
}

private fun applyReelLockPopups() {
    val gestures = mutableListOf<Method>()
    classDefForEachReferencing(strings = REEL_LOCK_GESTURE_TAGS) { classDef ->
        gestures += classDef.methods.filter(::isReelLockGesture)
    }
    val gesture = gestures.singleOrNull() ?: return patchLog.warning(
        "$PATCH: expected one reel lock gesture, found ${gestures.size}. Hide the 2x popups leaves its popup alone in this build",
    )
    val gates = reelLockPopupGates(gesture)
    if (gates.size != 2) return patchLog.warning(
        "$PATCH: expected two popups in the reel lock gesture, found ${gates.size}. Hide the 2x popups leaves them alone in this build",
    )
    val mutable = mutableClassDefBy(gesture.definingClass).findMutableMethodOf(gesture)
    gates.sortedDescending().forEach { gate ->
        val flag = mutable.getInstruction<OneRegisterInstruction>(gate).registerA
        mutable.addInstructionsAtControlFlowLabel(
            gate,
            """
                invoke-static/range { v$flag .. v$flag }, $LOCK_POPUP_SHOWS
                move-result v$flag
            """,
        )
    }
}

private fun applyVideoLockPopup() {
    val showers = mutableListOf<Method>()
    classDefForEachReferencing(names = listOf(LOCK_POPUP_ANNOUNCE)) { classDef ->
        showers += classDef.methods.filter(::isLockPopupShower)
    }
    val component = showers.singleOrNull()?.let(::lockPopupComponent) ?: return patchLog.warning(
        "$PATCH: expected one seek bar lock popup, found ${showers.size}. Hide the 2x popups leaves it alone in this build",
    )
    hidePillOnAsk(component)
}

private fun applyReelLockHint() {
    val states = mutableListOf<String>()
    classDefForEachReferencing(strings = REEL_PILL_STATES) { if (isReelPillStates(it)) states += it.type }
    val state = states.singleOrNull() ?: return patchLog.warning(
        "$PATCH: expected one Reels 2x pill state enum, found ${states.size}. Hide the pull down to lock hint leaves Reels alone in this build",
    )
    val pills = mutableListOf<Method>()
    classDefForEachReferencing(types = listOf(state)) { classDef ->
        if (!classDef.type.startsWith(EXTENSION_CLASSES)) pills += classDef.methods.filter { isReelPillConstructor(it, state) }
    }
    val pill = pills.singleOrNull() ?: return patchLog.warning(
        "$PATCH: expected one Reels 2x pill constructor taking $state, found ${pills.size}. Hide the pull down to lock hint leaves Reels alone in this build",
    )
    if (pill.parameterRegisterNumber(3) > 15) return patchLog.warning(
        "$PATCH: the Reels 2x pill's hints flag sits past register 15. Hide the pull down to lock hint leaves Reels alone in this build",
    )
    mutableClassDefBy(pill.definingClass).findMutableMethodOf(pill).addInstructions(
        0,
        """
            invoke-static { p2, p4 }, $LOCK_HINT_REEL_PILL
            move-result p4
        """,
    )
    hidePillOnAsk(pill.definingClass)
}

private fun applyVideoLockHint() {
    val states = mutableListOf<String>()
    classDefForEachReferencing(strings = PILL_STATES) { if (isPillStates(it)) states += it.type }
    val state = states.singleOrNull() ?: return patchLog.warning(
        "$PATCH: expected one 2x pill state enum, found ${states.size}. Hide the pull down to lock hint does nothing in this build",
    )
    val pills = mutableListOf<Method>()
    classDefForEachReferencing(types = listOf(state)) { classDef ->
        if (!classDef.type.startsWith(EXTENSION_CLASSES)) pills += classDef.methods.filter { isPillConstructor(it, state) }
    }
    val pill = pills.singleOrNull() ?: return patchLog.warning(
        "$PATCH: expected one 2x pill constructor taking $state, found ${pills.size}. Hide the pull down to lock hint does nothing in this build",
    )
    mutableClassDefBy(pill.definingClass).findMutableMethodOf(pill).addInstructions(
        0,
        """
            invoke-static/range { p1 .. p1 }, $LOCK_HINT_PILL
            move-result-object p1
            check-cast p1, $state
        """,
    )
    hidePillOnAsk(pill.definingClass)
}

/** First in the render of the pill [component]: a yes from the extension returns no component. */
private fun hidePillOnAsk(component: String) {
    val classDef = mutableClassDefBy(component)
    val render = pillRender(classDef)?.let(classDef::findMutableMethodOf) ?: return patchLog.warning(
        "$PATCH: the 2x pill $component has no one render method. Hide the 2x popups leaves that pill alone in this build",
    )
    if (render.localRegisterCount() < 1) return patchLog.warning(
        "$PATCH: the 2x pill's render has no register free. Hide the 2x popups leaves that pill alone in this build",
    )
    render.addInstructions(
        0,
        """
            invoke-static { }, $HIDES_2X_PILL
            move-result v0
            if-eqz v0, :draw
            const/4 v0, 0x0
            return-object v0
        """,
        ExternalLabel("draw", render.getInstruction(0)),
    )
}

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

/**
 * The name [reelLiftGuardPatch] refuses under, not Hold's: it has none of its own in the catalog,
 * and Keep the reel speed brings it as often as Hold does, so a refusal names the guard and both.
 */
private const val GUARD = "Reel release guard (Keep the reel speed, Hold a reel for 2x)"

private fun refuseGuard(detail: String): Nothing = throw PatchException("$GUARD: $detail")

/** One method whose flag calls at [calls] hand their answers to [hook]. */
internal class FlagPlan(val method: Method, val hook: String, val calls: List<Int>)

/** What [findReelHoldAnchors] found, for [applyReelHoldAnchors] to change. */
internal class ReelHoldAnchors(
    val config: String,
    val speedUpFlag: String,
    val releaseFlag: String,
    val plans: List<FlagPlan>,
    val edgeCheck: EdgeCheck,
    val dispatch: Method,
    val speedUpPaths: List<Method>,
    /**
     * The hold speed's getter (587 armeabi-v7a: a static one taking the config's answer); on 587
     * arm64-v8a, which inlined it, null and [inlinedSpeeds] instead. Null with no inlined reads on
     * 588, whose speed-ups set a fixed 2x ([fixedHoldSpeeds]).
     */
    val holdSpeed: Method?,
    val inlinedSpeeds: List<HoldSpeedRead>,
    val setter: Method,
    val speedGetter: Method,
)

/** The long-press handlers and their speed-up paths, the release listeners, the overlay's check, the edge check and the touch dispatch. */
internal fun findReelHoldAnchors(): ReelHoldAnchors {
    val handlers = classDefByStrings(SPEED_UP_LOG, StringComparisonType.EQUALS).filter(::isLongPressHandler)
    if (handlers.isEmpty()) refuseGuard("no long-press handler holds \"$SPEED_UP_LOG\" and keeps $DISPATCH_DIRECTLY_FIELD")
    val configs = handlers.mapNotNull(::configType).toSet()
    val config = configs.singleOrNull() ?: refuseGuard("the long-press handlers capture ${configs.size} config types")

    // Each handler loads its log name once, on the speed-up path only; the hold starts there.
    val speedUpPaths = handlers.map { handler ->
        val loading = handler.methods.filter { speedUpLoads(it).isNotEmpty() }
        loading.singleOrNull()?.takeIf { speedUpLoads(it).size == 1 }
            ?: refuseGuard("expected the long-press handler ${handler.type} to load \"$SPEED_UP_LOG\" once, found " +
                loading.sumOf { speedUpLoads(it).size })
    }

    val speedUps = handlers.flatMap { handler -> handler.methods.flatMap { flagCalls(it, config).values } }.toSet()
    val speedUpFlag = speedUps.singleOrNull()
        ?: refuseGuard("expected the long-press handlers to ask $config one flag, found ${speedUps.sorted()}")

    val listeners = mutableListOf<ClassDef>()
    classDefForEach { if (isReleaseListener(it) && configType(it) == config) listeners += it }
    if (listeners.isEmpty()) refuseGuard("no release listener keeps $IN_LONG_PRESS_FIELD and $CONFIG_FIELD")
    // 586's Android 9 build moves a listener's work into one method it hands every captured value to.
    val listenerMethods = listeners.associate { listener ->
        val handed = handedRelease(listener, config)?.let { call ->
            classDefByOrNull(call.definingClass)?.methods?.singleOrNull { isMethod(it, call) }
                ?: refuseGuard("the release listener ${listener.type} hands its work to $call, which has no body in this build")
        }
        listener.type to listener.methods.toList() + listOfNotNull(handed)
    }
    val releaseFlags = listenerMethods.values.flatten().flatMap { flagsBefore(it, config, speedUpFlag) }.toSet()
    val releaseFlag = releaseFlags.singleOrNull()
        ?: refuseGuard("expected the release listeners to ask one flag before $speedUpFlag, found ${releaseFlags.sorted()}")

    val lambdas = (handlers + listeners).map { it.type }.toSet()
    val builders = CONTROL_COMPONENTS.flatMap { classDefByStrings(it, StringComparisonType.EQUALS) }
        .distinctBy { it.type }.flatMap { component -> component.methods.filter { makesOneOf(it, lambdas) } }

    // A call whose answer nothing takes decides nothing (Kotlin leaves one in a long-press handler),
    // so only the calls whose answer the next instruction takes are changed.
    fun plan(method: Method, hook: String, flags: Set<String>): FlagPlan? {
        val calls = flagCalls(method, config).filterValues { it in flags }.keys.filter { answerTakenAt(method, it) != null }
        return if (calls.isEmpty()) null else FlagPlan(method, hook, calls.sorted())
    }
    val handlerPlans = handlers.flatMap { it.methods.mapNotNull { m -> plan(m, LONG_PRESS, setOf(speedUpFlag)) } }
    handlers.firstOrNull { handler -> handlerPlans.none { it.method.definingClass == handler.type } }?.let {
        refuseGuard("the long-press handler ${it.type} takes no answer of $speedUpFlag")
    }
    val listenerPlans = listeners.flatMap { listener ->
        listenerMethods.getValue(listener.type).mapNotNull { plan(it, RELEASE, setOf(speedUpFlag, releaseFlag)) }
            .ifEmpty { refuseGuard("the release listener ${listener.type} takes the answer of neither flag") }
    }
    val builderPlans = builders.mapNotNull { plan(it, SPEED_UP, setOf(speedUpFlag, releaseFlag)) }

    // Up to 582 a handler calls the edge check, a method of its own. 583 inlined it into a lambda a
    // handler makes, so where no handler calls one, the check is looked for in what they make.
    val edgeChecks = handlers.flatMap { handler -> handler.methods.flatMap { edgeChecksCalled(it, config) } }
        .distinctBy { it.toString() }
    val edgeCheck = if (edgeChecks.isNotEmpty()) {
        val edgeCall = edgeChecks.singleOrNull()
            ?: refuseGuard("expected the long-press handlers to call one edge check, found ${edgeChecks.size}")
        val method = classDefByOrNull(edgeCall.definingClass)?.methods?.singleOrNull { isMethod(it, edgeCall) }
            ?: refuseGuard("the edge check $edgeCall has no body in this build")
        ownEdgeCheck(method) ?: refuseGuard("the edge check never returns")
    } else {
        val made = handlers.flatMap { handler -> handler.methods.flatMap(::typesMade) }.toSet()
        val inlined = made.mapNotNull(::classDefByOrNull).flatMap { lambda -> lambda.methods.mapNotNull { inlinedEdgeCheck(it, config) } }
        inlined.singleOrNull()
            ?: refuseGuard("expected the long-press handlers to call one edge check or make one lambda holding it, found ${inlined.size}")
    }

    // FbGrootPlayer's speed setter, and the one double the speed-ups read from the config and set it
    // to, or on 588 the fixed 2x they set it to, which leaves the extension nothing to answer.
    val plays = classDefByStrings(GROOT_PLAY, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.flatMap(::grootPlays)
    val player = classDefBy(plays.singleOrNull()?.definingClass ?: refuseGuard("expected one player play holding \"$GROOT_PLAY\", found ${plays.size}"))
    val setter = speedSetters(player).singleOrNull() ?: refuseGuard("expected one speed setter in ${player.type}")
    val setterKey = "${player.type}->${setter.name}(F)V"
    val configClass = classDefByOrNull(config) ?: refuseGuard("this build has no $config")
    val configAnswers = configClass.methods.filter { it.parameterTypes.isEmpty() }.map { it.returnType }.toSet()
    val speedUpComponents = SPEED_UP_COMPONENTS.flatMap { classDefByStrings(it, StringComparisonType.EQUALS) }.distinctBy { it.type }
    val speedReads = speedUpComponents.flatMap { component -> component.methods.flatMap { holdSpeedReads(it, setterKey, configAnswers) } }
    val speedKey = speedReads.map { it.key }.toSet().singleOrNull()
    val handedSpeedUps = speedUpComponents.flatMap(::speedUpsHandedTo).distinctBy { it.toString() }
        .mapNotNull { call -> classDefByOrNull(call.definingClass)?.methods?.singleOrNull { isMethod(it, call) } }
    val fixedSpeed = speedReads.isEmpty() &&
        (speedUpComponents.flatMap { it.methods } + handedSpeedUps).sumOf { fixedHoldSpeeds(it, setterKey).size } == SPEED_UP_COMPONENTS.size
    if (speedKey == null && !fixedSpeed) {
        refuseGuard("expected the speed-ups to set the speed from one read of the config or a fixed 2x, found ${speedReads.map { it.key }.toSet()}")
    }
    val speedRead = speedReads.firstOrNull()?.getter
    val holdSpeed = speedRead?.let { read ->
        classDefByOrNull(read.definingClass)?.methods?.singleOrNull { isMethod(it, read) }
            ?: refuseGuard("the hold speed $read has no body in this build")
    }
    if (holdSpeed != null && holdSpeed.implementation!!.instructions.none { it.opcode == Opcode.RETURN_WIDE }) {
        refuseGuard("the hold speed never returns")
    }
    // 587's arm64 build inlined the getter, so every read of the same config value in the speed-ups' components,
    // the compares included, takes the extension's answer where the getter's returns did.
    val inlinedSpeeds = if (holdSpeed != null || fixedSpeed) emptyList() else {
        speedUpComponents.flatMap { component -> component.methods.flatMap { inlinedConfigReads(it, configAnswers) } }
            .filter { it.key == speedKey }
    }

    // The player's speed getter, which the release listeners compare with the speed to put back.
    val getterCalls = listenerMethods.values.flatten().flatMap { speedGettersCalled(it, player.type) }
        .distinctBy { it.toString() }
    val getterCall = getterCalls.singleOrNull()
        ?: refuseGuard("expected the release listeners to read ${player.type}'s speed with one method, found ${getterCalls.map { it.toString() }}")
    val speedGetter = player.methods.singleOrNull { isMethod(it, getterCall) } ?: refuseGuard("the speed getter $getterCall has no body in this build")
    // The extension's stub calls it from outside Facebook's package.
    if (!AccessFlags.PUBLIC.isSet(player.accessFlags) || !AccessFlags.PUBLIC.isSet(speedGetter.accessFlags) ||
        AccessFlags.STATIC.isSet(speedGetter.accessFlags)
    ) {
        refuseGuard("the speed getter $getterCall isn't a public instance method of a public class, so the extension can't call it")
    }

    val activity = classDefByOrNull(FRAGMENT_ACTIVITY) ?: refuseGuard("this build has no $FRAGMENT_ACTIVITY")
    val dispatch = touchDispatches(activity).singleOrNull()
        ?: refuseGuard("expected $FRAGMENT_ACTIVITY to declare one dispatchTouchEvent($MOTION_EVENT)Z")
    return ReelHoldAnchors(config, speedUpFlag, releaseFlag, handlerPlans + listenerPlans + builderPlans, edgeCheck, dispatch,
        speedUpPaths, holdSpeed, inlinedSpeeds, setter, speedGetter)
}

/**
 * After each flag call's move-result, the extension's answer in its place, in the same register,
 * which the range form names whatever its number; the branch that follows reads it as Facebook's.
 * Here for the long-press handlers' and the overlay's flags, and before each of the edge check's
 * answers going out (its returns, or 583's Boolean.valueOf of it), the same, and before each of the
 * hold speed's returns, for its register pair (587 arm64: after each read inlined in its place). Where the edge check has its press and view in hand
 * (first thing in a check of its own), both. The release listeners' flags and the rest are
 * [applyReelLiftGuard]'s.
 */
internal fun applyReelHoldAnchors(anchors: ReelHoldAnchors) {
    for (plan in anchors.plans.filter { it.hook != RELEASE }) hookAnswers(plan)
    val check = anchors.edgeCheck
    val edge = mutableClassDefBy(check.method.definingClass).findMutableMethodOf(check.method)
    // The answers all lie past the press and view, so they go in first and the entry keeps its index.
    check.answers.keys.sortedDescending().forEach { index ->
        val register = check.answers.getValue(index)
        edge.addInstructionsAtControlFlowLabel(
            index,
            """
                invoke-static/range { v$register .. v$register }, $ANYWHERE
                move-result v$register
            """,
        )
    }
    // A check of its own takes the press and the view as its first two parameters, in neighbouring
    // registers the range form names whatever their numbers; 583's inlined one reads them into two
    // low locals, which the plain form names.
    edge.addInstruction(
        check.entry,
        if (check.view == check.press + 1) {
            "invoke-static/range { v${check.press} .. v${check.view} }, $EDGE_TOUCH"
        } else {
            "invoke-static { v${check.press}, v${check.view} }, $EDGE_TOUCH"
        },
    )
    val holdSpeed = anchors.holdSpeed
    if (holdSpeed != null) {
        val speed = mutableClassDefBy(holdSpeed.definingClass).findMutableMethodOf(holdSpeed)
        speed.implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_WIDE }.map { it.index }
            .asReversed().forEach { index ->
                val register = speed.getInstruction<OneRegisterInstruction>(index).registerA
                speed.addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static/range { v$register .. v${register + 1} }, $HOLD_SPEED
                        move-result-wide v$register
                    """,
                )
            }
    }
    // 587 arm64's inlined reads: straight after each move-result-wide taking the double, the same,
    // for its pair. A branch landing after a read lands on the call, with a double in that pair too.
    anchors.inlinedSpeeds.groupBy { it.method }.forEach { (method, reads) ->
        val speed = mutableClassDefBy(method.definingClass).findMutableMethodOf(method)
        reads.map { it.taken }.sortedDescending().forEach { taken ->
            val register = speed.getInstruction<OneRegisterInstruction>(taken).registerA
            speed.addInstructionsAtControlFlowLabel(
                taken + 1,
                """
                    invoke-static/range { v$register .. v${register + 1} }, $HOLD_SPEED
                    move-result-wide v$register
                """,
            )
        }
    }
}

/**
 * The release listeners' flag answers through the extension, as [applyReelHoldAnchors] hooks the
 * others. Straight after each handler's "speed_up" load, which falls through to it, a call naming no
 * register. First in the touch dispatch, the event, which the extension only reads, and first in the
 * speed setter, the player and the speed, with the extension's answer in the speed's parameter
 * register. The extension's playerSpeed stub is filled with the player's speed getter.
 */
internal fun applyReelLiftGuard(anchors: ReelHoldAnchors) {
    // Found before anything changes, like every anchor.
    val player = anchors.speedGetter.definingClass
    val stub = mutableClassDefBy(REEL_HOLD).methods.singleOrNull {
        it.name == PLAYER_SPEED_STUB && it.returnType == "F" && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")
    } ?: refuseGuard("$REEL_HOLD has no static F $PLAYER_SPEED_STUB(Ljava/lang/Object;)")
    for (plan in anchors.plans.filter { it.hook == RELEASE }) hookAnswers(plan)
    for (path in anchors.speedUpPaths) {
        val mutable = mutableClassDefBy(path.definingClass).findMutableMethodOf(path)
        mutable.addInstruction(speedUpLoads(mutable).single() + 1, "invoke-static {}, $HELD")
    }
    hookSpeedSetter(anchors.setter)
    stub.addInstructions(
        0,
        """
            check-cast p0, $player
            invoke-virtual/range { p0 .. p0 }, $player->${anchors.speedGetter.name}()F
            move-result p0
            return p0
        """,
    )
    val dispatch = mutableClassDefBy(FRAGMENT_ACTIVITY).findMutableMethodOf(anchors.dispatch)
    val event = dispatch.parameterRegister(0)
    dispatch.addInstruction(0, "invoke-static/range { $event .. $event }, $TOUCH")
}

/**
 * First in FbGrootPlayer's speed setter, the player and the speed, going on with the speed the
 * extension answers in the speed's parameter register. Keep the reel speed's own hook goes after it.
 */
internal fun hookSpeedSetter(setter: Method) {
    mutableClassDefBy(setter.definingClass).findMutableMethodOf(setter).addInstructions(
        0,
        """
            invoke-static/range { p0 .. p1 }, $SPEED_SET
            move-result p1
        """,
    )
}

/** [plan]'s flag answers through its hook, each in its own register, last call first so the indices hold. */
private fun hookAnswers(plan: FlagPlan) {
    val mutable = mutableClassDefBy(plan.method.definingClass).findMutableMethodOf(plan.method)
    plan.calls.sortedDescending().forEach { call ->
        val register = mutable.getInstruction<OneRegisterInstruction>(call + 1).registerA
        mutable.addInstructions(
            call + 2,
            """
                invoke-static/range { v$register .. v$register }, ${plan.hook}
                move-result v$register
            """,
        )
    }
}
