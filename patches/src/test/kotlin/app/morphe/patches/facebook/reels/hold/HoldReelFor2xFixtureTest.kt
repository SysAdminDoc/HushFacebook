/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels.hold

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.media.reelspeed.originGetters
import app.morphe.patches.facebook.media.reelspeed.speedSetters
import app.morphe.patches.facebook.media.taptoplay.FRAGMENT_ACTIVITY
import app.morphe.patches.facebook.media.taptoplay.GROOT_PLAY
import app.morphe.patches.facebook.media.taptoplay.MOTION_EVENT
import app.morphe.patches.facebook.media.taptoplay.grootPlays
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Hold a reel for 2x's anchors on every Facebook build the bundle declares: a long-press handler
 * for each speed-up component (FbShortsVideoControlComponent's only on 583, which dropped
 * UddPlayerControlComponent's) holding "speed_up", which asks the immersive player config one flag
 * and loads the log name once, after it takes the flag's answer; as many release
 * listeners, which ask a second flag straight before that one (the Android 9 build's in the one
 * method it hands its work to); the overlay's one check of the
 * speed-up flag before it gives a reel its release listener; the one edge check of the build, which
 * a handler calls (583: inlined into a lambda the handler makes); and nothing else in the build
 * asking either flag but three places the patch
 * leaves alone, none of which makes a handler or a listener; and a speed-up in each speed-up
 * component, setting FbGrootPlayer's speed from one read of the config (588: to a fixed 2x); and every release listener
 * reading the player's speed with one public getter. Then the patch itself, run on those
 * classes: every flag call's answer through the extension in the same register before its branch,
 * every answer of the edge check and return of the hold speed (587 on arm64-v8a: each read inlined
 * in the speed-up) through the extension, the edge
 * check's press and view handed over once it has them, the hold's start
 * straight after each "speed_up" load, the touch dispatch handing the event over first, the speed
 * setter handing the player and the speed over first and going on with the speed it gets back, and
 * the extension's speed stub calling the getter. For Hold a feed video for 2x, the player's one attach
 * of its view and the one public ViewGroup field it writes, then the attach handing the container and
 * the player over first, the touch dispatch handing the activity and the event over ahead of the
 * guard, and the extension's stubs reading that field and calling the setter. Reads the fixture
 * bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class HoldReelFor2xFixtureTest {
    private val Instruction.call: MethodReference?
        get() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun Instruction.registers(): List<Int> = when (this) {
        is RegisterRangeInstruction -> (startRegister until startRegister + registerCount).toList()
        is FiveRegisterInstruction -> listOf(registerC, registerD, registerE, registerF, registerG).take(registerCount)
        else -> emptyList()
    }

    private fun key(method: Method) =
        method.definingClass + "->" + method.name + method.parameterTypes.joinToString("", "(", ")") + method.returnType

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    /**
     * The builds whose speed-up inlines the hold speed's getter, and how many reads of it it makes.
     * 587's arm64-v8a LX/08kZ;->A0X set the speed from one and compared the player's with two.
     */
    private val inlinedHoldSpeeds = emptyMap<String, Int>()

    /**
     * The builds whose speed-up reads no hold speed and sets a fixed 2x (588: LX/08n7;->A0b on
     * arm64-v8a, LX/08rx;->A0Z on the Android 9 build; 589 the same on all three).
     */
    private val fixedHoldSpeedBuilds = setOf(
        "589.0.0.103.55-arm64-v8a", "589.0.0.103.55-armeabi-v7a", "589.0.0.103.55-arm64-v8a-minapi28-storeless",
        "591.1.0.61.56-arm64-v8a", "591.1.0.61.56-armeabi-v7a", "591.1.0.61.56-arm64-v8a-minapi28-storeless",
    )

    /** The builds whose speed-up is a static the Reels controls hand the press to (591: LX/15ml;->A00). */
    private val handedSpeedUpBuilds = setOf(
        "591.1.0.61.56-arm64-v8a", "591.1.0.61.56-armeabi-v7a", "591.1.0.61.56-arm64-v8a-minapi28-storeless",
    )

    /**
     * The phone builds that inline the feed video 2x tip's check into the player's setup, as 586's
     * Android 9 build does: 587 dropped LX/05dZ;->A00 and read the flag in LX/05iD;->A1D. 588 has
     * the check back (LX/05xv;->A00); 589 drops it again and reads LX/06GO;->A01 in LX/06Du;->A0L.
     * 590 has the check back (arm64 LX/05s1;->A00, read 2026-12-13).
     */
    private val inlinedHoldNux = setOf("589.0.0.103.55-arm64-v8a", "589.0.0.103.55-armeabi-v7a")

    /**
     * The Android 9 builds whose release listeners ask the flags themselves, as the phone builds' do,
     * instead of handing their work to the reel lock gesture (588's `LX/0C5r;->A03`).
     */
    private val selfReleasingAndroid9 = setOf("589.0.0.103.55", "591.1.0.61.56")

    /** Builds whose feed video hold makes its state update through a static taking the array alone (589: LX/0Ame;->A0T; 590 makes it in the lambda again, read 2026-12-13). */
    private val arrayFactoryHolds = setOf("589.0.0.103.55")

    /** The ten instructions before [taken] in [code], as their opcodes with what they reference or load, registers left out. */
    private fun readShape(code: List<Instruction>, taken: Int): List<String> = code.subList(maxOf(0, taken - 10), taken).map {
        "${it.opcode} ${(it as? ReferenceInstruction)?.reference ?: (it as? NarrowLiteralInstruction)?.narrowLiteral ?: ""}"
    }

    /**
     * The block an if-eqz on [read]'s value skips, once the value is moved to the register the render
     * keeps it in: the types it makes and the resource ids (0x7f......) it loads. 588's Android 9 render
     * tests neither flag itself but hands both to its spec's builder (LX/05m3;->A05), which tests the
     * parameter; there [callee] gives the method the value goes into, and the block is read from it.
     */
    private fun gatedBlock(code: List<Instruction>, read: Int, callee: (MethodReference) -> Method?): Pair<Set<String>, Set<Int>> {
        var register = (code[read] as OneRegisterInstruction).registerA
        val moved = code[read + 1]
        if (moved.opcode in setOf(Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16) && (moved as TwoRegisterInstruction).registerB == register) {
            register = moved.registerA
        }
        val test = (read + 1 until code.size).firstOrNull {
            code[it].opcode == Opcode.IF_EQZ && (code[it] as OneRegisterInstruction).registerA == register
        }
        if (test != null) return gatedBlockAt(code, test)
        val holding = mutableSetOf(register)
        for (at in read + 1 until code.size) {
            val next = code[at]
            if (next.opcode in setOf(Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16) && (next as TwoRegisterInstruction).registerB in holding) {
                holding += next.registerA
                continue
            }
            val passed = when (next) {
                is RegisterRangeInstruction -> (next.startRegister until next.startRegister + next.registerCount).toList()
                is FiveRegisterInstruction -> listOf(next.registerC, next.registerD, next.registerE, next.registerF, next.registerG).take(next.registerCount)
                else -> continue
            }
            val reference = (next as? ReferenceInstruction)?.reference as? MethodReference ?: continue
            val slot = passed.indexOfFirst { it in holding }
            if (slot < 0) continue
            val target = callee(reference) ?: throw AssertionError("the render hands the flag to $reference, which isn't in the build")
            val targetCode = target.code()
            val parameter = target.implementation!!.registerCount - passed.size + slot
            val targetTest = targetCode.indices.first {
                targetCode[it].opcode == Opcode.IF_EQZ && (targetCode[it] as OneRegisterInstruction).registerA == parameter
            }
            return gatedBlockAt(targetCode, targetTest)
        }
        throw AssertionError("no if-eqz tests the flag read at $read, and it goes into no call")
    }

    private fun gatedBlockAt(code: List<Instruction>, test: Int): Pair<Set<String>, Set<Int>> {
        val address = IntArray(code.size + 1)
        for (index in code.indices) address[index + 1] = address[index] + code[index].codeUnits
        val end = address.indexOf(address[test] + (code[test] as OffsetInstruction).codeOffset)
        val block = code.subList(test + 1, end)
        val made = block.filter { it.opcode == Opcode.NEW_INSTANCE }.map { ((it as ReferenceInstruction).reference as TypeReference).type }
        val strings = block.filter { it.opcode == Opcode.CONST }.map { (it as NarrowLiteralInstruction).narrowLiteral }.filter { it ushr 24 == 0x7f }
        return made.toSet() to strings.toSet()
    }

    private fun declaredBundles(): Map<String, List<File>> {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        return versions.associateWith { version -> Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") } }
    }

    @Test
    fun `each declared build has every anchor, and the patch goes in on its own classes`() {
        val checked = mutableSetOf<String>()
        for ((version, bundles) in declaredBundles()) {
            for (bundle in bundles) {
                val name = bundle.name
                // One handler, one release listener and one speed-up for each speed-up component: 583 dropped
                // UddPlayerControlComponent (582 LX/XIg;) and its handler and listener (LX/Z4h; and LX/Z4d;).
                val handlers = FixtureDex.classesHolding(bundle, SPEED_UP_LOG).filter(::isLongPressHandler)
                assertEquals("$name: long-press handlers", SPEED_UP_COMPONENTS.size, handlers.size)
                val config = handlers.mapNotNull(::configType).toSet().single()
                val speedUp = handlers.flatMap { h -> h.methods.flatMap { flagCalls(it, config).values } }.toSet().single()

                val listenerTypes = mutableSetOf<String>()
                FixtureDex.forEach(bundle) { dex ->
                    dex.classes.filter { isReleaseListener(it) && configType(it) == config }.forEach { listenerTypes += it.type }
                }
                assertEquals("$name: release listeners", SPEED_UP_COMPONENTS.size, listenerTypes.size)
                val listeners = FixtureDex.classes(bundle, listenerTypes).values.toList()
                // The Android 9 build's listener hands every captured value to one method elsewhere
                // (LX/0C5r;->A03), which asks the flags. The phone builds' listeners ask them themselves.
                val handedCalls = listeners.mapNotNull { handedRelease(it, config) }
                val android9 = name.substringAfter("-$version-").contains("-minapi")
                val handsRelease = android9 && version !in selfReleasingAndroid9
                assertEquals("$name: release listeners handing their work elsewhere", if (handsRelease) listeners.size else 0, handedCalls.size)
                val handedClasses = FixtureDex.classes(bundle, handedCalls.map { it.definingClass }.toSet()).values.toList()
                val bodies = listeners.associate { listener ->
                    val handed = handedRelease(listener, config)?.let { call ->
                        handedClasses.single { it.type == call.definingClass }.methods.single { isMethod(it, call) }
                    }
                    listener.type to listener.methods.toList() + listOfNotNull(handed)
                }
                val release = bodies.values.flatten().flatMap { flagsBefore(it, config, speedUp) }.toSet().single()
                assertTrue("$name: the release flag is the speed-up flag", release != speedUp)
                for (listener in listeners) {
                    val asks = bodies.getValue(listener.type).flatMap { flagsBefore(it, config, speedUp) }
                    assertEquals("$name: ${listener.type} asks the release flag before the speed-up flag", listOf(release), asks)
                }

                val lambdas = (handlers + listeners).map { it.type }.toSet()
                val components = CONTROL_COMPONENTS.flatMap { FixtureDex.classesHolding(bundle, it) }.distinctBy { it.type }
                val builders = components.flatMap { c -> c.methods.filter { makesOneOf(it, lambdas) } }
                val flags = setOf(speedUp, release)
                val checks = builders.filter { flagCalls(it, config).values.any { flag -> flag in flags } }
                assertEquals("$name: component renders asking either flag", 1, checks.size)
                assertEquals("$name: the render's calls of either flag", listOf(speedUp),
                    flagCalls(checks.single(), config).values.filter { it in flags })

                // Everything else in the build that asks either flag, left alone: none of it makes a
                // handler or a listener, and there are two. 586 had three (LX/09vk;->A06 and the pair
                // LX/09x9;->A0X and A0Y), and 587 merged the pair into one taking a boolean (LX/09mI;->A02).
                val flagKeys = setOf("$config->$speedUp()Z", "$config->$release()Z")
                val askers = FixtureDex.methodsWhere(bundle, dexFilter = { dex ->
                    dex.methodSection.any { it.definingClass == config && (it.name == speedUp || it.name == release) }
                }) { method -> method.implementation?.instructions?.any { it.call?.toString() in flagKeys } == true }
                val patched = (handlers + listeners).map { it.type }.toSet()
                val bodyKeys = bodies.values.flatten().map(::key).toSet()
                val others = askers.filter { it.definingClass !in patched && key(it) !in bodyKeys && checks.none { c -> key(c) == key(it) } }
                assertEquals("$name: other methods asking the flags: ${others.map(::key)}", 2, others.size)
                assertTrue("$name: another method makes a handler or a listener", others.none { makesOneOf(it, lambdas) })
                assertTrue("$name: the release flag is asked outside the release listeners",
                    others.none { m -> m.code().any { it.call?.toString() == "$config->$release()Z" } })

                // Up to 582 a handler calls the edge check, the one method of its shape. 583 and 584 have
                // none: they inline the check into one case of a merged lambda the handler makes
                // (583's LX/CnX;->invoke).
                val edgeCalls = handlers.flatMap { h -> h.methods.flatMap { edgeChecksCalled(it, config) } }.distinctBy { it.toString() }
                val shaped = FixtureDex.methodsWhere(bundle, dexFilter = { dex -> dex.typeSection.any { it == config } }) {
                    isEdgeCheckShape(it.parameterTypes.map(CharSequence::toString), it.returnType, config)
                }
                val edgeCheck: EdgeCheck
                val edgeClass: ClassDef
                if (edgeCalls.isEmpty()) {
                    assertEquals("$name: methods of the edge check's shape", 0, shaped.size)
                    val made = FixtureDex.classes(bundle, handlers.flatMap { h -> h.methods.flatMap(::typesMade) }.toSet()).values
                    val inlined = made.flatMap { c -> c.methods.mapNotNull { inlinedEdgeCheck(it, config) } }
                    assertEquals("$name: lambdas the handlers make holding the edge check", 1, inlined.size)
                    edgeCheck = inlined.single()
                    edgeClass = made.single { it.type == edgeCheck.method.definingClass }
                    assertTrue("$name: the press and view aren't neighbours", edgeCheck.view != edgeCheck.press + 1)
                } else {
                    assertEquals("$name: edge checks the handlers call", 1, edgeCalls.size)
                    assertEquals("$name: methods of the edge check's shape", 1, shaped.size)
                    edgeClass = FixtureDex.classes(bundle, setOf(edgeCalls.single().definingClass)).values.single()
                    edgeCheck = ownEdgeCheck(edgeClass.methods.single { isMethod(it, edgeCalls.single()) })!!
                }
                val edge = edgeCheck.method

                // The speed-ups set FbGrootPlayer's speed from one double read of the config's answer.
                val playerHolders = FixtureDex.classesHolding(bundle, GROOT_PLAY).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val play = playerHolders.flatMap(::grootPlays).single()
                val player = playerHolders.single { it.type == play.definingClass }
                val setter = speedSetters(player).single()
                val configClass = FixtureDex.classes(bundle, setOf(config)).values.single()
                val configAnswers = configClass.methods.filter { it.parameterTypes.isEmpty() }.map { it.returnType }.toSet()
                val speedUpClasses = SPEED_UP_COMPONENTS.flatMap { FixtureDex.classesHolding(bundle, it) }.distinctBy { it.type }
                val setterKey = "${player.type}->${setter.name}(F)V"
                val reads = speedUpClasses.flatMap { c -> c.methods.flatMap { m -> holdSpeedReads(m, setterKey, configAnswers) } }
                val build = name.removePrefix("facebook-").removeSuffix(".apkm")
                val fixedSpeed = build in fixedHoldSpeedBuilds
                assertEquals("$name: speed-ups setting the speed from a read of the config: ${reads.map { key(it.method) }}",
                    if (fixedSpeed) 0 else SPEED_UP_COMPONENTS.size, reads.size)
                // 591 sets it in a static the component hands the press to, not in the component itself.
                val handed = speedUpClasses.flatMap(::speedUpsHandedTo).distinctBy { it.toString() }
                val speedUpStatics = FixtureDex.classes(bundle, handed.map { it.definingClass }.toSet()).values
                val handedMethods = speedUpStatics.flatMap { it.methods }.filter { m -> handed.any { isMethod(m, it) } }
                val fixedSets = (speedUpClasses.flatMap { it.methods } + handedMethods).flatMap { m -> fixedHoldSpeeds(m, setterKey).map { m } }
                assertEquals("$name: whether the speed-up is the component's own", build !in handedSpeedUpBuilds,
                    fixedSets.none { set -> handedMethods.any { it === set } })
                if (fixedSpeed) assertEquals("$name: speed-ups setting a fixed 2x", SPEED_UP_COMPONENTS.size, fixedSets.size)
                val speedUps = if (fixedSpeed) fixedSets.map { it.definingClass } else reads.map { it.method.definingClass }
                assertEquals("$name: the speed-ups' components", SPEED_UP_COMPONENTS.size, speedUps.toSet().size)
                val speedRead = reads.map { it.key }.toSet().singleOrNull()
                assertEquals("$name: one read of the hold speed", !fixedSpeed, speedRead != null)
                val getter = reads.firstOrNull()?.getter
                val inlinedCount = inlinedHoldSpeeds[build] ?: 0
                assertEquals("$name: whether the speed-ups call a getter of the hold speed", !fixedSpeed && inlinedCount == 0, getter != null)
                val speedClass = getter?.let { FixtureDex.classes(bundle, setOf(it.definingClass)).values.single() }
                val holdSpeed = getter?.let { g -> speedClass!!.methods.single { isMethod(it, g) } }
                // Where the getter is inlined, every read of it: the instructions before the double is
                // taken match those before the read the setter gets, references and constants alike.
                val fed = reads.firstOrNull()
                val fedShape = fed?.let { readShape(it.method.code(), it.taken) }
                val inlinedSites = if (getter != null || fed == null) emptyList() else speedUpClasses.flatMap { c ->
                    c.methods.filter { it.implementation != null }.flatMap { m ->
                        val code = m.code()
                        code.indices.filter { code[it].opcode == Opcode.MOVE_RESULT_WIDE && readShape(code, it) == fedShape }.map { m to it }
                    }
                }
                assertEquals("$name: the speed-ups' inlined reads of the hold speed", inlinedCount, inlinedSites.size)

                // Each release listener reads the player's speed with the same one getter.
                for (listener in listeners) {
                    val getters = bodies.getValue(listener.type).flatMap { speedGettersCalled(it, player.type) }.map { it.toString() }.toSet()
                    assertEquals("$name: ${listener.type}'s reads of ${player.type}'s speed", 1, getters.size)
                }
                val getterCall = bodies.values.flatten().flatMap { speedGettersCalled(it, player.type) }
                    .distinctBy { it.toString() }.single()
                val speedGetter = player.methods.single { isMethod(it, getterCall) }
                assertTrue("$name: ${key(speedGetter)} isn't public", AccessFlags.PUBLIC.isSet(speedGetter.accessFlags))

                // Hold a feed video for 2x: one static attach of the player's view, taking the container first
                // and the player once, writing one ViewGroup field of the player, public like the setter.
                val attachHolders = FixtureDex.classesHolding(bundle, ATTACH_VIEW_LOG).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val attaches = attachHolders.flatMap { c -> c.methods.mapNotNull { m -> attachedPlayerParameter(m, player.type)?.let { m to it } } }
                assertEquals("$name: attaches of ${player.type}'s view: ${attaches.map { key(it.first) }}", 1, attaches.size)
                val (attach, playerParameter) = attaches.single()
                val written = containersWritten(attach, player)
                assertEquals("$name: ViewGroup fields of ${player.type} the attach writes: $written", 1, written.size)
                val container = written.single()
                val containerField = player.fields.single { it.name == container.name && it.type == container.type }
                assertTrue("$name: ${player.type}'s ${container.name} isn't a public instance field",
                    AccessFlags.PUBLIC.isSet(containerField.accessFlags) && !AccessFlags.STATIC.isSet(containerField.accessFlags))
                assertTrue("$name: ${key(setter)} isn't public", AccessFlags.PUBLIC.isSet(setter.accessFlags))
                assertTrue("$name: the attach has fewer than two locals", attach.localRegisterCount() >= 2)
                // Its PlayerOrigin getter, public too, tells a Reels viewer's player from a feed's.
                val originGetter = originGetters(player).single()
                assertTrue("$name: ${key(originGetter)} isn't public", AccessFlags.PUBLIC.isSet(originGetter.accessFlags))

                // Hide the pull down to lock hint: one enum naming the 2x pill's seven states, and one
                // constructor taking it, a float and a boolean, the state first.
                val stateEnums = FixtureDex.classesHolding(bundle, "LOCK_HINT").filter(::isPillStates)
                assertEquals("$name: 2x pill state enums: ${stateEnums.map { it.type }}", 1, stateEnums.size)
                val pillStates = stateEnums.single()
                val pills = FixtureDex.methodsWhere(bundle, { true }) { isPillConstructor(it, pillStates.type) }
                assertEquals("$name: 2x pill constructors: ${pills.map(::key)}", 1, pills.size)
                val pill = pills.single()
                val pillClass = FixtureDex.classes(bundle, setOf(pill.definingClass)).values.single()
                // Reels draw their own pill: one enum naming its six states, and one constructor taking
                // the session, that enum, one more object and two booleans, the hints flag first.
                val reelStateEnums = FixtureDex.classesHolding(bundle, "INITIATING_LOCK").filter(::isReelPillStates)
                assertEquals("$name: Reels 2x pill state enums: ${reelStateEnums.map { it.type }}", 1, reelStateEnums.size)
                val reelPillStates = reelStateEnums.single()
                val reelPills = FixtureDex.methodsWhere(bundle, { true }) { isReelPillConstructor(it, reelPillStates.type) }
                assertEquals("$name: Reels 2x pill constructors: ${reelPills.map(::key)}", 1, reelPills.size)
                val reelPill = reelPills.single()
                val reelPillClass = FixtureDex.classes(bundle, setOf(reelPill.definingClass)).values.single()
                // Hide the 2x popups: the reel gesture's two toasts, and the seek bar plugin's component.
                val gestures = FixtureDex.classesHolding(bundle, REEL_LOCK_GESTURE_TAGS[0]).flatMap { it.methods.filter(::isReelLockGesture) }
                assertEquals("$name: reel lock gestures: ${gestures.map(::key)}", 1, gestures.size)
                val gesture = gestures.single()
                val gates = reelLockPopupGates(gesture)
                assertEquals("$name: the reel lock gesture's toasts: $gates", 2, gates.size)
                val gestureClass = FixtureDex.classes(bundle, setOf(gesture.definingClass)).values.single()
                val showers = FixtureDex.methodsWhere(bundle, { true }, ::isLockPopupShower)
                assertEquals("$name: seek bar lock popups: ${showers.map(::key)}", 1, showers.size)
                val popupClass = FixtureDex.classes(bundle, setOf(lockPopupComponent(showers.single())!!)).values.single()
                // And the feed video "2x speed" tip: one check in the class keeping when it last showed.
                // 586's Android 9 build and both 587 builds inline it into the player's setup, which reads the class's flag.
                val inlinedNux = android9 || name.removePrefix("facebook-").removeSuffix(".apkm") in inlinedHoldNux
                val nuxHolders = FixtureDex.classesHolding(bundle, HOLD_NUX_SHOWN)
                assertEquals("$name: classes keeping the 2x tip's time: ${nuxHolders.map { it.type }}", 1, nuxHolders.size)
                val nuxHolder = nuxHolders.single()
                val nuxChecks = nuxHolder.methods.filter(::isHoldNuxCheck)
                assertEquals("$name: feed video 2x tip checks: ${nuxChecks.map(::key)}", if (inlinedNux) 0 else 1, nuxChecks.size)
                if (inlinedNux) assertEquals("$name: the flags ending the 2x tip: ${holdNuxFlags(nuxHolder)}", 1, holdNuxFlags(nuxHolder).size)
                val nuxSites = if (inlinedNux) {
                    FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == nuxHolder.type } }) {
                        holdNuxReads(it, nuxHolder).isNotEmpty()
                    }
                } else nuxChecks
                assertEquals("$name: feed video 2x tip sites: ${nuxSites.map(::key)}", 1, nuxSites.size)
                val nuxCheck = nuxSites.single()
                val nuxRead = if (inlinedNux) holdNuxReads(nuxCheck, nuxHolder).single() else -1
                val nuxClass = FixtureDex.classes(bundle, setOf(nuxCheck.definingClass)).values.single()

                // Facebook's own feed video hold (#343): the lambda logging its name updates the feed video
                // component's state with one case, the state container sets one boolean for it, the render reads it once.
                val chipComponents = FixtureDex.classesHolding(bundle, HOLD_NUX_UPDATE).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                assertEquals("$name: feed video components: ${chipComponents.map { it.type }}", 1, chipComponents.size)
                val chipComponent = chipComponents.single()
                val holdLambdas = FixtureDex.classesHolding(bundle, FEED_HOLD_LOG).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                // 589 makes the hold's update through a static taking the array alone (LX/0Ame;->A0T, case 3).
                val looked = mutableListOf<ClassDef>()
                val chipUpdates = holdLambdas.flatMap { c ->
                    c.methods.flatMap { method ->
                        holdChipUpdates(method, chipComponent.type) { ref ->
                            FixtureDex.classes(bundle, setOf(ref.definingClass)).values.singleOrNull()?.also { looked += it }?.methods?.singleOrNull {
                                it.name == ref.name && it.returnType == ref.returnType &&
                                    it.parameterTypes.map(CharSequence::toString) == ref.parameterTypes.map(CharSequence::toString)
                            }
                        }
                    }
                }
                assertEquals("$name: state updates in Facebook's feed video hold: $chipUpdates", 1, chipUpdates.size)
                assertEquals("$name: the hold's update made by a static taking the array alone", version in arrayFactoryHolds, looked.isNotEmpty())
                val chipUpdate = chipUpdates.single()
                val stateClasses = FixtureDex.classes(bundle, madeTypes(chipComponent)).values
                    .filter { stateUpdateMethod(it, chipUpdate.type) != null }
                assertEquals("$name: the component's state containers: ${stateClasses.map { it.type }}", 1, stateClasses.size)
                val stateClass = stateClasses.single()
                val applyUpdate = stateUpdateMethod(stateClass, chipUpdate.type)!!
                val chipFlag = caseFlag(applyUpdate, chipUpdate.case)
                    ?: throw AssertionError("$name: ${stateClass.type} sets no flag for case ${chipUpdate.case}")
                // The 2x tip's update, made in the component through a static factory, sets another flag of the same state.
                val tipUpdates = chipComponent.methods.filter { holdsString(it, HOLD_NUX_UPDATE) }.flatMap { stateUpdates(it, chipComponent.type) }
                assertEquals("$name: the 2x tip's state updates: $tipUpdates", 1, tipUpdates.size)
                val tipFlag = caseFlag(applyUpdate, tipUpdates.single().case)
                    ?: throw AssertionError("$name: ${stateClass.type} sets no flag for the 2x tip's case ${tipUpdates.single().case}")
                assertTrue("$name: the hold's chip and the 2x tip share ${chipFlag.name}", chipFlag.name != tipFlag.name)
                val chipReads = chipComponent.methods.flatMap { m -> flagReads(m, chipFlag).map { m to it } }
                assertEquals("$name: reads of the hold's chip flag: ${chipReads.map { key(it.first) + "@" + it.second }}", 1, chipReads.size)
                val (chipRender, chipRead) = chipReads.single()
                val tipReads = flagReads(chipRender, tipFlag)
                assertEquals("$name: ${key(chipRender)}'s reads of the 2x tip's flag", 1, tipReads.size)
                // Apart from the anchors: each flag skips a block building the same chip from its own string.
                val handedTo = { ref: MethodReference ->
                    FixtureDex.classes(bundle, setOf(ref.definingClass)).values.singleOrNull()?.methods?.singleOrNull {
                        it.name == ref.name && it.returnType == ref.returnType &&
                            it.parameterTypes.map(CharSequence::toString) == ref.parameterTypes.map(CharSequence::toString)
                    }
                }
                val chipBlock = gatedBlock(chipRender.code(), chipRead, handedTo)
                val tipBlock = gatedBlock(chipRender.code(), tipReads.single(), handedTo)
                assertTrue("$name: the hold's chip flag gates nothing made", chipBlock.first.isNotEmpty())
                assertEquals("$name: what the hold's chip and the 2x tip blocks make", tipBlock.first, chipBlock.first)
                assertEquals("$name: resource strings in the hold's chip block", 1, chipBlock.second.size)
                assertEquals("$name: resource strings in the 2x tip block", 1, tipBlock.second.size)
                assertTrue("$name: the hold's chip says what the 2x tip says", chipBlock.second != tipBlock.second)

                val activity = FixtureDex.classes(bundle, setOf(FRAGMENT_ACTIVITY)).values.single()
                val componentClasses = components.filter { c -> checks.any { it.definingClass == c.type } }
                val classes: List<ClassDef> = (handlers + listeners + handedClasses + componentClasses + edgeClass + activity + player + configClass +
                    speedUpClasses + speedUpStatics + listOfNotNull(speedClass) + attachHolders + pillStates + pillClass + reelPillStates + reelPillClass + gestureClass + popupClass + nuxClass + nuxHolder +
                    chipComponent + holdLambdas + stateClass + looked +
                    FixtureDex.classes(bundle, setOf(showers.single().definingClass)).values.single() + ExtensionDex.classDef(REEL_HOLD) +
                    ExtensionDex.classDef(FEED_VIDEO_HOLD) + ExtensionDex.classDef(SETTINGS_STATUS))
                    .distinctBy { it.type }
                // A guard-only build, as Keep the reel speed has without this patch: the listeners'
                // answers, the hold's start, the setter and the touch dispatch, and none of the rest.
                val guardOnly = PatchContexts.of(classes)
                reelLiftGuardPatch.execute(guardOnly)
                fun hooks(method: Method, hook: String) = guardOnly.mutableClassDefBy(method.definingClass).methods
                    .single { key(it) == key(method) }.code().count { it.call?.toString() == hook }
                val asking = bodies.values.flatten().filter { flagCalls(it, config).isNotEmpty() }
                assertEquals("$name: release listeners asking a flag themselves or through the method they hand to", listeners.size,
                    listeners.count { l -> bodies.getValue(l.type).any { it in asking } })
                assertTrue("$name: the guard leaves a release listener alone", asking.all { hooks(it, RELEASE) > 0 })
                assertEquals("$name: the guard hooks a long-press flag", 0,
                    handlers.flatMap { it.methods }.sumOf { hooks(it, LONG_PRESS) })
                assertEquals("$name: the guard hooks the overlay's flag", 0, hooks(checks.single(), SPEED_UP))
                assertEquals("$name: the guard hooks the edge check", 0, hooks(edge, ANYWHERE))
                assertEquals("$name: the guard measures the edge check's press", 0, hooks(edge, EDGE_TOUCH))
                if (holdSpeed != null) assertEquals("$name: the guard hooks the hold speed", 0, hooks(holdSpeed, HOLD_SPEED))
                for (method in inlinedSites.map { it.first }.distinctBy(::key)) {
                    assertEquals("$name: the guard hooks the hold speed in ${key(method)}", 0, hooks(method, HOLD_SPEED))
                }
                assertEquals("$name: the guard's setter hook", 1, hooks(setter, SPEED_SET))
                assertEquals("$name: the guard's touch hook", 1,
                    hooks(activity.methods.single { it.name == "dispatchTouchEvent" && it.implementation != null }, TOUCH))
                assertEquals("$name: the guard's hold starts", handlers.size,
                    handlers.flatMap { it.methods }.sumOf { hooks(it, HELD) })
                assertEquals("$name: the guard hooks the feed video touch", 0,
                    hooks(activity.methods.single { it.name == "dispatchTouchEvent" && it.implementation != null }, FEED_TOUCH))
                assertEquals("$name: the guard hooks the attach", 0, hooks(attach, FEED_ATTACHED))
                assertEquals("$name: the guard hooks the 2x pill", 0, hooks(pill, LOCK_HINT_PILL))
                assertEquals("$name: the guard hooks the Reels 2x pill", 0, hooks(reelPill, LOCK_HINT_REEL_PILL))
                assertEquals("$name: the guard hooks the feed video 2x tip", 0, hooks(nuxCheck, HIDES_HOLD_NUX))
                assertEquals("$name: the guard hooks the hold's 2x chip", 0, hooks(chipRender, HOLD_CHIP_SHOWS))

                // The patcher runs the guard first, as a dependency, then the patch.
                val context = PatchContexts.of(classes)
                reelLiftGuardPatch.execute(context)
                holdReelFor2xPatch.execute(context)

                fun patched(method: Method): List<Instruction> = context.mutableClassDefBy(method.definingClass).methods.single {
                    key(it) == key(method)
                }.code()

                // First in the pill's constructor, its state through LockHint and back into the same register.
                val pillCode = patched(pill)
                assertEquals("$name: the 2x pill's hook", LOCK_HINT_PILL, pillCode[0].call.toString())
                assertEquals("$name: the 2x pill hands over its state", listOf(pill.parameterRegisterNumber(0)), pillCode[0].registers())
                assertEquals("$name: the 2x pill takes its state back", pill.parameterRegisterNumber(0),
                    (pillCode[1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the 2x pill casts its state back", Opcode.CHECK_CAST, pillCode[2].opcode)
                assertEquals("$name: the 2x pill's code after its hook", pill.code().map { it.opcode }, pillCode.drop(3).map { it.opcode })

                // First in the Reels pill's constructor, its state and hints flag through LockHint, the flag back.
                val reelPillCode = patched(reelPill)
                assertEquals("$name: the Reels 2x pill's hook", LOCK_HINT_REEL_PILL, reelPillCode[0].call.toString())
                assertEquals("$name: the Reels 2x pill hands over its state and hints flag",
                    listOf(reelPill.parameterRegisterNumber(1), reelPill.parameterRegisterNumber(3)), reelPillCode[0].registers())
                assertEquals("$name: the Reels 2x pill takes its flag back", reelPill.parameterRegisterNumber(3),
                    (reelPillCode[1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the Reels 2x pill's code after its hook", reelPill.code().map { it.opcode },
                    reelPillCode.drop(2).map { it.opcode })

                // The gesture passes each toast's flag through LockHint, and its code past that is as it was.
                val gestureCode = patched(gesture)
                val popupAsks = gestureCode.indices.filter { gestureCode[it].call?.toString() == LOCK_POPUP_SHOWS }
                assertEquals("$name: the gesture's popup hooks", 2, popupAsks.size)
                popupAsks.forEachIndexed { at, ask ->
                    val flag = (gesture.code()[gates[at]] as OneRegisterInstruction).registerA
                    assertEquals("$name: popup hook $at reads the flag", listOf(flag), gestureCode[ask].registers())
                    assertEquals("$name: popup hook $at takes the answer back", flag, (gestureCode[ask + 1] as OneRegisterInstruction).registerA)
                    assertEquals("$name: popup hook $at sits on the gate", Opcode.IF_EQZ, gestureCode[ask + 2].opcode)
                }
                // The Android 9 build's listeners hand their work to the gesture itself (LX/0C5r;->A03), so it
                // also carries their flags' hooks, ahead of the toasts, which assertAnswers checks below.
                assertEquals("$name: the gesture is where the release listeners hand their work", handsRelease, key(gesture) in bodyKeys)
                val releaseAsks = gestureCode.indices.filter { gestureCode[it].call?.toString() == RELEASE }
                if (!handsRelease) assertEquals("$name: the gesture's release hooks", 0, releaseAsks.size)
                assertTrue("$name: the gesture's release hooks come before its popup hooks", releaseAsks.all { it < popupAsks.first() })
                val gestureHooks = popupAsks + releaseAsks
                assertEquals("$name: the gesture's code past its hooks", gesture.code().map { it.opcode },
                    gestureCode.filterIndexed { at, _ -> gestureHooks.none { at == it || at == it + 1 } }.map { it.opcode })

                // First in the pills' renders: a yes from the extension returns no component.
                listOf(pillClass, reelPillClass, popupClass).forEach { component ->
                    val render = pillRender(component) ?: throw AssertionError("$name: ${component.type} has no render")
                    val before = render.code()
                    val after = patched(render)
                    assertEquals("$name: ${component.type} asks", HIDES_2X_PILL, after[0].call.toString())
                    assertEquals("$name: ${component.type} takes the answer", Opcode.MOVE_RESULT, after[1].opcode)
                    assertEquals("$name: ${component.type} branches", Opcode.IF_EQZ, after[2].opcode)
                    assertEquals("$name: ${component.type} answers nothing", Opcode.RETURN_OBJECT, after[4].opcode)
                    assertEquals("$name: ${component.type} draws as before past the hook",
                        before.map { it.opcode }, after.drop(5).map { it.opcode })
                }

                // First in the tip's check, ahead of the lock it takes: a yes from the extension answers false.
                val nuxBefore = nuxCheck.code()
                val nuxAfter = patched(nuxCheck)
                if (inlinedNux) {
                    // Right after the flag's read, unless it's set already, the extension's answer takes its place.
                    val flag = (nuxBefore[nuxRead] as OneRegisterInstruction).registerA
                    assertEquals("$name: the 2x tip's flag read stays", nuxBefore[nuxRead].opcode, nuxAfter[nuxRead].opcode)
                    assertEquals("$name: a set flag skips the ask", listOf(Opcode.IF_NEZ, flag),
                        listOf(nuxAfter[nuxRead + 1].opcode, (nuxAfter[nuxRead + 1] as OneRegisterInstruction).registerA))
                    assertEquals("$name: the 2x tip asks", HIDES_HOLD_NUX, nuxAfter[nuxRead + 2].call.toString())
                    assertEquals("$name: the answer takes the flag's place", listOf(Opcode.MOVE_RESULT, flag),
                        listOf(nuxAfter[nuxRead + 3].opcode, (nuxAfter[nuxRead + 3] as OneRegisterInstruction).registerA))
                    assertEquals("$name: the player's setup runs as before past the hook", nuxBefore.map { it.opcode },
                        nuxAfter.filterIndexed { at, _ -> at !in nuxRead + 1..nuxRead + 3 }.map { it.opcode })
                    assertEquals("$name: one ask", 1, nuxAfter.count { it.call?.toString() == HIDES_HOLD_NUX })
                } else {
                    assertEquals("$name: the 2x tip check asks", HIDES_HOLD_NUX, nuxAfter[0].call.toString())
                    assertEquals("$name: the 2x tip check takes the answer", Opcode.MOVE_RESULT, nuxAfter[1].opcode)
                    assertEquals("$name: the 2x tip check branches", Opcode.IF_EQZ, nuxAfter[2].opcode)
                    assertEquals("$name: the 2x tip check answers no", Opcode.RETURN, nuxAfter[4].opcode)
                    assertEquals("$name: the 2x tip check runs as before past the hook",
                        nuxBefore.map { it.opcode }, nuxAfter.drop(5).map { it.opcode })
                }

                // Right after the render's read of the hold's chip flag, its value through LockHint and back.
                val renderBefore = chipRender.code()
                val renderAfter = patched(chipRender)
                val shows = (renderBefore[chipRead] as OneRegisterInstruction).registerA
                assertEquals("$name: the chip flag's read stays", renderBefore[chipRead].opcode, renderAfter[chipRead].opcode)
                assertEquals("$name: the hold's 2x chip asks", HOLD_CHIP_SHOWS, renderAfter[chipRead + 1].call.toString())
                assertEquals("$name: the hold's 2x chip hands over its flag", listOf(shows), renderAfter[chipRead + 1].registers())
                assertEquals("$name: the answer takes the flag's place", listOf(Opcode.MOVE_RESULT, shows),
                    listOf(renderAfter[chipRead + 2].opcode, (renderAfter[chipRead + 2] as OneRegisterInstruction).registerA))
                assertEquals("$name: the render runs as before past the hook", renderBefore.map { it.opcode },
                    renderAfter.filterIndexed { at, _ -> at !in chipRead + 1..chipRead + 2 }.map { it.opcode })
                assertEquals("$name: one ask in the render", 1, renderAfter.count { it.call?.toString() == HOLD_CHIP_SHOWS })

                fun assertAnswers(method: Method, hook: String, flags: Set<String>) {
                    val before = method.code()
                    val after = patched(method)
                    val calls = flagCalls(method, config).filterValues { it in flags }.keys
                        .filter { answerTakenAt(method, it) != null }.sorted()
                    assertTrue("$name: ${key(method)} asks none of $flags", calls.isNotEmpty())
                    calls.forEachIndexed { hooked, call ->
                        val at = call + 2 * hooked
                        val register = (before[call + 1] as OneRegisterInstruction).registerA
                        assertEquals("$name: ${key(method)} lost its flag call", before[call].call.toString(), after[at].call.toString())
                        assertEquals("$name: ${key(method)} after the flag's answer", hook, after[at + 2].call.toString())
                        assertEquals("$name: ${key(method)} hands over another register", listOf(register), after[at + 2].registers())
                        assertEquals("$name: ${key(method)} takes the answer back", register,
                            (after[at + 3] as OneRegisterInstruction).registerA)
                        assertEquals("$name: ${key(method)} lost what came after the answer", before[call + 2].opcode, after[at + 4].opcode)
                    }
                    assertEquals("$name: ${key(method)} hooks", calls.size, after.count { it.call?.toString() == hook })
                }
                handlers.flatMap { it.methods }.filter { flagCalls(it, config).isNotEmpty() }
                    .forEach { assertAnswers(it, LONG_PRESS, setOf(speedUp)) }
                bodies.values.flatten().filter { flagCalls(it, config).isNotEmpty() }
                    .forEach { assertAnswers(it, RELEASE, setOf(speedUp, release)) }
                assertAnswers(checks.single(), SPEED_UP, setOf(speedUp, release))

                // Each handler loads its log name once, only past the flag, and the hold starts right after.
                for (handler in handlers) {
                    val loading = handler.methods.filter { speedUpLoads(it).isNotEmpty() }
                    assertEquals("$name: ${handler.type}'s methods loading \"$SPEED_UP_LOG\"", 1, loading.size)
                    val method = loading.single()
                    val load = speedUpLoads(method).single()
                    val flag = flagCalls(method, config).filterValues { it == speedUp }.keys.filter { answerTakenAt(method, it) != null }
                    assertTrue("$name: ${key(method)} loads \"$SPEED_UP_LOG\" before it takes the speed-up flag's answer",
                        flag.isNotEmpty() && flag.all { it < load })
                    val before = method.code()
                    val after = patched(method)
                    val at = speedUpLoads(context.mutableClassDefBy(method.definingClass).methods.single { key(it) == key(method) }).single()
                    assertEquals("$name: ${key(method)} after its \"$SPEED_UP_LOG\" load", HELD, after[at + 1].call.toString())
                    assertEquals("$name: ${key(method)} hands the hold a register", emptyList<Int>(), after[at + 1].registers())
                    assertEquals("$name: ${key(method)} lost what came after the load", before[load + 1].opcode, after[at + 2].opcode)
                    assertEquals("$name: ${key(method)} holds", 1, after.count { it.call?.toString() == HELD })
                }

                val edgeBefore = edge.code()
                val edgeAfter = patched(edge)
                // Before each way the edge check's answer goes out (its returns, or 583's Boolean.valueOf of
                // it), all past the press call, the answer through the extension in its own register.
                assertEquals("$name: the edge check's answers", edgeCheck.answers.size, edgeAfter.count { it.call?.toString() == ANYWHERE })
                edgeCheck.answers.keys.sorted().forEachIndexed { hooked, index ->
                    val register = edgeCheck.answers.getValue(index)
                    val at = index + 1 + 2 * hooked
                    assertEquals("$name: before the edge check's answer at $index", ANYWHERE, edgeAfter[at].call.toString())
                    assertEquals("$name: the register the edge check hands over", listOf(register), edgeAfter[at].registers())
                    assertEquals("$name: the edge check takes the answer back", register, (edgeAfter[at + 1] as OneRegisterInstruction).registerA)
                    assertEquals("$name: the edge check's answer goes out as before", edgeBefore[index].opcode, edgeAfter[at + 2].opcode)
                }
                // Where the edge check has the press and the reel's view it measures in hand: first in a check
                // of its own, its first two parameters, named by the range form whatever their numbers.
                val entry = edgeCheck.entry
                assertTrue("$name: an answer goes out before the press call", edgeCheck.answers.keys.all { it > entry })
                assertEquals("$name: the edge check's press call", EDGE_TOUCH, edgeAfter[entry].call.toString())
                assertEquals("$name: the edge check's press call's form",
                    if (edgeCheck.view == edgeCheck.press + 1) Opcode.INVOKE_STATIC_RANGE else Opcode.INVOKE_STATIC, edgeAfter[entry].opcode)
                assertEquals("$name: the press and view the edge check hands over", listOf(edgeCheck.press, edgeCheck.view),
                    edgeAfter[entry].registers())
                if (entry == 0) {
                    assertEquals("$name: the edge check's parameters", listOf(edge.parameterRegisterNumber(0), edge.parameterRegisterNumber(1)),
                        listOf(edgeCheck.press, edgeCheck.view))
                }
                assertEquals("$name: the edge check's press calls", 1, edgeAfter.count { it.call?.toString() == EDGE_TOUCH })
                assertEquals("$name: the edge check lost what came after the press call", edgeBefore[entry].opcode, edgeAfter[entry + 1].opcode)
                assertEquals("$name: the edge check's code before the press call moved", edgeBefore.take(entry).map { it.opcode },
                    edgeAfter.take(entry).map { it.opcode })

                if (holdSpeed != null) {
                    val speedBefore = holdSpeed.code()
                    val speedAfter = patched(holdSpeed)
                    val wideReturns = speedAfter.withIndex().filter { it.value.opcode == Opcode.RETURN_WIDE }
                    assertEquals("$name: $speedRead's returns", speedBefore.count { it.opcode == Opcode.RETURN_WIDE }, wideReturns.size)
                    for ((index, instruction) in wideReturns) {
                        val register = (instruction as OneRegisterInstruction).registerA
                        assertEquals("$name: before the hold speed's return at $index", HOLD_SPEED, speedAfter[index - 2].call.toString())
                        assertEquals("$name: the register pair the hold speed hands over", listOf(register, register + 1),
                            speedAfter[index - 2].registers())
                        assertEquals("$name: the hold speed takes the answer back", Opcode.MOVE_RESULT_WIDE, speedAfter[index - 1].opcode)
                        assertEquals("$name: the hold speed's answer register", register, (speedAfter[index - 1] as OneRegisterInstruction).registerA)
                    }
                }
                // Each inlined read: the pair it takes handed over straight after, and taken back into it.
                for ((method, sites) in inlinedSites.groupBy { it.first }) {
                    val before = method.code()
                    val after = patched(method)
                    assertEquals("$name: ${key(method)}'s hold speed calls", sites.size, after.count { it.call?.toString() == HOLD_SPEED })
                    sites.map { it.second }.sorted().forEachIndexed { done, taken ->
                        val at = taken + 2 * done
                        val register = (before[taken] as OneRegisterInstruction).registerA
                        assertEquals("$name: ${key(method)} at $taken", before[taken].opcode, after[at].opcode)
                        assertEquals("$name: after the read at $taken", HOLD_SPEED, after[at + 1].call.toString())
                        assertEquals("$name: the register pair the read at $taken hands over", listOf(register, register + 1), after[at + 1].registers())
                        assertEquals("$name: the read at $taken takes the answer back", Opcode.MOVE_RESULT_WIDE, after[at + 2].opcode)
                        assertEquals("$name: the read at $taken's answer register", register, (after[at + 2] as OneRegisterInstruction).registerA)
                        assertEquals("$name: what followed the read at $taken", before[taken + 1].opcode, after[at + 3].opcode)
                    }
                }
                // And nowhere else: every hold speed call the patch added is one checked above.
                val speedHooks = classes.filterNot { it.type.startsWith(EXTENSION_CLASSES) }.sumOf { c ->
                    context.mutableClassDefBy(c.type).methods.sumOf { m ->
                        m.implementation?.instructions?.count { it.call?.toString() == HOLD_SPEED } ?: 0
                    }
                }
                assertEquals("$name: hold speed calls in Facebook's code",
                    inlinedSites.size + (holdSpeed?.code()?.count { it.opcode == Opcode.RETURN_WIDE } ?: 0), speedHooks)
                val setterAfter = patched(setter)
                val self = setter.localRegisterCount()
                assertEquals("$name: the speed setter's first call", SPEED_SET, setterAfter[0].call.toString())
                assertEquals("$name: the player and speed the setter hands over", listOf(self, self + 1), setterAfter[0].registers())
                assertEquals("$name: the setter takes the speed back", Opcode.MOVE_RESULT, setterAfter[1].opcode)
                assertEquals("$name: the register the setter's speed comes back to", self + 1,
                    (setterAfter[1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the setter lost its own first instruction", setter.code()[0].opcode, setterAfter[2].opcode)

                val stubMethod = context.mutableClassDefBy(REEL_HOLD).methods.single { it.name == PLAYER_SPEED_STUB }
                val stub = stubMethod.code()
                assertEquals("$name: the speed stub's cast", player.type, ((stub[0] as ReferenceInstruction).reference as TypeReference).type)
                assertEquals("$name: the speed stub's call", key(speedGetter), stub[1].call.toString())
                assertEquals("$name: the speed stub's register", listOf(stubMethod.localRegisterCount()), stub[1].registers())
                assertEquals("$name: the speed stub's answer", Opcode.RETURN, stub[3].opcode)

                // The feed video hold first, with the activity and the event, then the guard's, with the event.
                val dispatch = activity.methods.single { it.name == "dispatchTouchEvent" && it.implementation != null }
                val dispatchAfter = patched(dispatch)
                val dispatchSelf = dispatch.localRegisterCount()
                assertEquals("$name: the touch dispatch's first call", FEED_TOUCH, dispatchAfter[0].call.toString())
                assertEquals("$name: the activity and event the dispatch hands over", listOf(dispatchSelf, dispatchSelf + 1),
                    dispatchAfter[0].registers())
                assertEquals("$name: the touch dispatch's second call", TOUCH, dispatchAfter[1].call.toString())
                assertEquals("$name: the event the dispatch hands over", listOf(dispatchSelf + 1), dispatchAfter[1].registers())

                // The attach reads the container and the player into its first two locals and hands them over.
                val attachAfter = patched(attach)
                assertEquals("$name: the attach's first move", Opcode.MOVE_OBJECT_FROM16, attachAfter[0].opcode)
                assertEquals("$name: the container the attach reads", listOf(0, attach.parameterRegisterNumber(0)),
                    (attachAfter[0] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
                assertEquals("$name: the attach's second move", Opcode.MOVE_OBJECT_FROM16, attachAfter[1].opcode)
                assertEquals("$name: the player the attach reads", listOf(1, attach.parameterRegisterNumber(playerParameter)),
                    (attachAfter[1] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
                assertEquals("$name: the attach's call", FEED_ATTACHED, attachAfter[2].call.toString())
                assertEquals("$name: the registers the attach hands over", listOf(0, 1), attachAfter[2].registers())
                assertEquals("$name: the attach lost its own first instruction", attach.code()[0].opcode, attachAfter[3].opcode)
                assertEquals("$name: the attach's feed hooks", 1, attachAfter.count { it.call?.toString() == FEED_ATTACHED })

                val viewStub = context.mutableClassDefBy(FEED_VIDEO_HOLD).methods.single { it.name == PLAYER_VIEW_STUB }.code()
                assertEquals("$name: the view stub's cast", player.type, ((viewStub[0] as ReferenceInstruction).reference as TypeReference).type)
                assertEquals("$name: the view stub's read", Opcode.IGET_OBJECT, viewStub[1].opcode)
                assertEquals("$name: the field the view stub reads", container.toString(),
                    ((viewStub[1] as ReferenceInstruction).reference as FieldReference).toString())
                assertEquals("$name: the view stub's answer", Opcode.RETURN_OBJECT, viewStub[2].opcode)
                val originStub = context.mutableClassDefBy(FEED_VIDEO_HOLD).methods.single { it.name == PLAYER_ORIGIN_STUB }.code()
                assertEquals("$name: the origin stub's cast", player.type, ((originStub[0] as ReferenceInstruction).reference as TypeReference).type)
                assertEquals("$name: the origin stub's call", key(originGetter), originStub[1].call.toString())
                assertEquals("$name: the origin stub's result", Opcode.MOVE_RESULT_OBJECT, originStub[2].opcode)
                assertEquals("$name: the origin stub's answer", Opcode.RETURN_OBJECT, originStub[3].opcode)
                val speedStubMethod = context.mutableClassDefBy(FEED_VIDEO_HOLD).methods.single { it.name == SET_PLAYER_SPEED_STUB }
                val speedStub = speedStubMethod.code()
                assertEquals("$name: the speed setter stub's cast", player.type,
                    ((speedStub[0] as ReferenceInstruction).reference as TypeReference).type)
                assertEquals("$name: the speed setter stub's call", key(setter), speedStub[1].call.toString())
                assertEquals("$name: the speed setter stub's registers",
                    listOf(speedStubMethod.localRegisterCount(), speedStubMethod.localRegisterCount() + 1), speedStub[1].registers())
                assertEquals("$name: the speed setter stub's end", Opcode.RETURN_VOID, speedStub[2].opcode)

                val status = context.mutableClassDefBy(SETTINGS_STATUS).methods.single { it.name == "reelHold" }
                assertEquals("$name: SettingsStatus.reelHold() isn't switched on", 1,
                    (status.code()[0] as NarrowLiteralInstruction).narrowLiteral)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", declaredBundles().keys, checked)
    }

    /**
     * Hold a video story for 2x (#700) adds no hook of its own: a story's touches reach the feed video
     * touch hook in FbFragmentActivity's dispatch because StoryViewerActivity extends it and its own
     * dispatchTouchEvent hands every event on to that one, unless Facebook is taking no touches, on every declared build.
     */
    @Test
    fun `the story viewer hands each touch to the hooked dispatch on each declared build`() {
        val checked = mutableSetOf<String>()
        for ((version, bundles) in declaredBundles()) {
            for (bundle in bundles) {
                val name = bundle.name
                val viewer = FixtureDex.classes(bundle, setOf(STORY_VIEWER_ACTIVITY)).values.single()
                assertEquals("$name: the story viewer's parent", FRAGMENT_ACTIVITY, viewer.superclass)
                val dispatch = viewer.methods.single {
                    it.name == "dispatchTouchEvent" && it.parameterTypes.map { type -> type.toString() } == listOf(MOTION_EVENT)
                }
                val code = dispatch.code()
                val handedOn = code.filter { it.opcode == Opcode.INVOKE_SUPER || it.opcode == Opcode.INVOKE_SUPER_RANGE }
                    .mapNotNull { it.call }.filter { it.name == "dispatchTouchEvent" }
                assertEquals("$name: the story viewer's calls to its parent's dispatch",
                    listOf("$FRAGMENT_ACTIVITY->dispatchTouchEvent($MOTION_EVENT)Z"), handedOn.map { it.toString() })
                // The one way around it (589: a return of true once LX/0f9T;->A00 is set) is
                // Facebook's own while it takes no touch at all, so no story hold is lost to it.
                val handOn = code.indexOfFirst { it.call?.name == "dispatchTouchEvent" }
                val before = code.subList(0, handOn)
                assertEquals("$name: the story viewer's returns before its parent's dispatch", 1, before.count { it.opcode in RETURNS })
                assertEquals("$name: the flags the story viewer reads before its parent's dispatch", 1,
                    before.count { it.opcode == Opcode.IGET_BOOLEAN })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", declaredBundles().keys, checked)
    }

    private companion object {
        const val STORY_VIEWER_ACTIVITY = "Lcom/facebook/stories/viewer/activity/StoryViewerActivity;"
        val RETURNS = setOf(Opcode.RETURN, Opcode.RETURN_VOID, Opcode.RETURN_OBJECT, Opcode.RETURN_WIDE)
    }
}
