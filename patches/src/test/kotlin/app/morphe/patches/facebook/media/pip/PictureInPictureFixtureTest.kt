/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.pip

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.media.resume.safeSeeks
import app.morphe.patches.facebook.media.taptoplay.GROOT_PLAY
import app.morphe.patches.facebook.media.taptoplay.grootPauses
import app.morphe.patches.facebook.media.taptoplay.grootPlays
import app.morphe.patches.facebook.media.taptoplay.innerPause
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.reels.VIDEO_COMPLETE_ANCHOR
import app.morphe.patches.facebook.reels.playerRead
import app.morphe.patches.facebook.reels.videoCompletes
import app.morphe.util.writersReaching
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
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Picture-in-picture's anchors on every Facebook build the bundle declares: ReelsPipUtil, the one
 * class loading the Reels viewer's picture-in-picture surface, with its one (Activity) -> boolean
 * check asking for the phone's feature; and the Reels viewer's arming step, which calls that check,
 * with the surface gate it asks first. Then the patch on both: the extension first, its yes
 * returning true and anything else jumping to Facebook's own first instruction. Reads the fixture
 * bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it. Also the hold's hooks: ReelsPipUtil's arming and
 * disarms, and FbGrootPlayer's pause and play; the helpers that hand the arming over and arm again,
 * the second in the shape the next reel's own aspect gives and not at all for a shape the window
 * doesn't take, and the stub answering what the second did; the runnable whose change is set aside; and the viewer's new view
 * id going through the extension. And the Watch viewer's flag: the one fragment holding the engagement-state
 * text, its onResume, and the MobileConfig read in front of its call of the check, answered through the
 * extension in the read's own register. And the Video tab's arming: the one method loading its
 * deep-dive surface's name that calls the check, its inlined copy of the gate (the gate's own
 * settings fetch and lambda cases) before the check, and the flag after the name whose no falls
 * into a disarm, both answered through the extension in their own registers. And the viewer
 * opening's hide of each view of the screen, heard by the extension first, and the one method that
 * shows them again, through the extension (#126). And the video view stub making the window
 * handler's own call for the armed player's view (#495). And the window viewer's close by its tag and
 * its opening again, through helpers in Facebook's own classes the extension's stubs call (#578).
 */
class PictureInPictureFixtureTest {
    @Test
    fun `the story viewer alone needs to opt in to the Android window`() {
        val body = """<manifest xmlns:android="http://schemas.android.com/apk/res/android">
            <application>
                <activity android:name="com.facebook.stories.viewer.activity.StoryViewerActivity"
                    android:enabled="false" android:configChanges="orientation|screenSize" />
                <activity android:name="com.facebook.katana.LoginActivity" android:supportsPictureInPicture="true"/>
                <activity android:name="com.example.StoryViewerActivity"/>
            </application>
        </manifest>"""
        val xml = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(body.byteInputStream())
        repeat(2) { xml.enableStoryWindow() }
        val activities = xml.getElementsByTagName("activity")
        fun attr(index: Int, name: String) = (activities.item(index) as org.w3c.dom.Element).getAttribute("android:$name")
        assertEquals("true", attr(0, "supportsPictureInPicture"))
        assertEquals("false", attr(0, "enabled"))
        assertEquals("orientation|screenSize", attr(0, "configChanges"))
        assertEquals("true", attr(1, "supportsPictureInPicture"))
        assertEquals("", attr(2, "supportsPictureInPicture"))
    }

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Method.shape() = parameterTypes.map(CharSequence::toString)

    private val Instruction.call: MethodReference?
        get() = (this as? ReferenceInstruction)?.reference as? MethodReference

    /** Builds whose Reels surface gate reads its answer straight off the settings, with no lambda cases. */
    private val caselessGate = setOf("586.0.0.52.53", "589.0.0.103.55", "591.1.0.61.56")

    /** Builds whose Watch topic feed asks its flag through a static outside Facebook's reader: 591 arm64 `LX/01Br;->A1a`. */
    private val outlinedFlagBuilds = setOf("591.1.0.61.56")

    /** Builds whose window handler puts back the visibilities it kept, then shows every view when it kept none (590 arm64 `LX/0YSI;->A05`). */
    private val keptShowBuilds = setOf("591.1.0.61.56")

    private fun declaredBundles(): Map<String, List<File>> {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        return versions.associateWith { version -> Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") } }
    }

    /** The index a branch at [index] lands on. */
    private fun List<Instruction>.target(index: Int): Int {
        var address = 0
        val addresses = map { instruction -> address.also { address += instruction.codeUnits } }
        return addresses.indexOf(addresses[index] + (this[index] as OffsetInstruction).codeOffset)
    }

    private val constantLoads = setOf(Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST)

    /**
     * The branch testing the flag answered at [flagAt] (its move-result) in [code], and the call a no
     * reaches, both past constant loads: the fall-through of an if-nez, or (587) the jump of an if-eqz.
     * (-1, -1) when no such branch tests it.
     */
    private fun noFromFlag(code: List<Instruction>, flagAt: Int): Pair<Int, Int> {
        val flag = (code[flagAt] as OneRegisterInstruction).registerA
        val branchAt = (flagAt + 1 until code.size).firstOrNull { code[it].opcode !in constantLoads } ?: return -1 to -1
        val branch = code[branchAt]
        if ((branch as? OneRegisterInstruction)?.registerA != flag) return -1 to -1
        val no = when (branch.opcode) {
            Opcode.IF_NEZ -> branchAt + 1
            Opcode.IF_EQZ -> code.target(branchAt)
            else -> return -1 to -1
        }
        return branchAt to ((no until code.size).firstOrNull { code[it].opcode !in constantLoads } ?: -1)
    }

    @Test
    fun `each declared build has the check and the gate once, and the extension goes first in both`() {
        val checked = mutableSetOf<String>()
        for ((version, bundles) in declaredBundles()) {
            for (bundle in bundles) {
                val name = bundle.name
                val utils = FixtureDex.classesHolding(bundle, PIP_SURFACE).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                assertEquals("$name: classes loading \"$PIP_SURFACE\"", 1, utils.size)
                val util = utils.single()
                val checks = util.methods.filter(::isPipCheck)
                assertEquals("$name: ${util.type}'s (Activity) -> boolean checks asking for the feature", 1, checks.size)
                val check = checks.single()

                val holders = FixtureDex.classesHolding(bundle, AI_STYLES_DRAFTS).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val steps = holders.flatMap { holder -> holder.methods.filter { isArmingStep(it, check) } }
                assertEquals("$name: arming steps calling the check", 1, steps.size)
                val arming = steps.single()
                val call = surfaceGateCall(arming)
                assertNotNull("$name: ${arming.definingClass}->${arming.name} asks no gate first", call)
                val holder = holders.single { it.type == arming.definingClass }
                val gate = holder.methods.single {
                    it.name == call!!.name && it.shape() == call.parameterTypes.map(CharSequence::toString) && it.returnType == "Z"
                }
                assertTrue("$name: the gate isn't static", AccessFlags.STATIC.isSet(gate.accessFlags))
                val armingCode = arming.code()
                val gateAt = armingCode.indexOfFirst { it.call?.name == gate.name && it.call?.definingClass == gate.definingClass }
                val checkAt = armingCode.indexOfFirst { it.call?.name == check.name && it.call?.definingClass == check.definingClass }
                assertTrue("$name: the arming step asks the gate after the check", gateAt in 0 until checkAt)

                val owners = FixtureDex.classesHolding(bundle, GROOT_PLAY).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val plays = owners.flatMap(::grootPlays)
                assertEquals("$name: player plays", 1, plays.size)
                val play = plays.single()
                val owner = owners.single { it.type == play.definingClass }
                val pause = innerPause(grootPauses(owner, play.parameterTypes.single().toString()))
                assertNotNull("$name: the player's inner pause", pause)
                val armings = util.methods.filter { isArming(it, play.definingClass) }
                assertEquals("$name: ${util.type}'s armings for ${play.definingClass}", 1, armings.size)
                val disarms = util.methods.filter(::isDisarm)
                assertTrue("$name: ${util.type} has no disarm", disarms.isNotEmpty())
                val arm = armings.single()
                assertTrue("$name: ${arm.name} isn't static", AccessFlags.STATIC.isSet(arm.accessFlags))
                val videoParams = videoParamsCall(arming, arm, play.definingClass)
                assertNotNull("$name: ${arming.name} asks the player for none of ${arm.name}'s arguments", videoParams)
                val paramsClass = FixtureDex.classes(bundle, setOf(videoParams!!.call.returnType)).values.single()
                val aspect = aspectField(paramsClass)
                assertNotNull("$name: ${paramsClass.type} holds no one aspect double", aspect)
                val runnables = stateRunnables(util)
                assertEquals("$name: ${util.type}'s (Activity, boolean) runnables", 1, runnables.size)
                val runnable = FixtureDex.classes(bundle, runnables).values.single()
                val run = runnable.methods.single { isStateChange(it, util.type) }
                val viewers = FixtureDex.classesHolding(bundle, VIEWER_CONTAINER).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val openings = viewers.flatMap { viewer -> viewer.methods.filter(::isViewerOpening) }
                assertEquals("$name: viewer openings", 1, openings.size)
                val opening = openings.single()
                val topics = FixtureDex.classesHolding(bundle, TOPIC_FEED).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                assertEquals("$name: classes holding \"$TOPIC_FEED\"", 1, topics.size)
                val topic = topics.single()
                val resume = topic.methods.single { it.name == "onResume" && it.parameterTypes.isEmpty() && it.returnType == "V" }
                val flagHelpers = mutableMapOf<String, ClassDef?>()
                val helper: (MethodReference) -> Method? = { called ->
                    flagHelpers.getOrPut(called.definingClass) { FixtureDex.classes(bundle, setOf(called.definingClass))[called.definingClass] }
                        ?.let { resolveStatic(it, called) }
                }
                val resumeAt = topicFlagAt(resume, check, helper)
                assertTrue("$name: ${topic.type}->onResume has no flag in front of the check", resumeAt > 0)
                val originalResume = resume.code()
                val flagRegister = (originalResume[resumeAt] as OneRegisterInstruction).registerA
                assertTrue("$name: the flag's register v$flagRegister isn't a local of ${resume.localRegisterCount()}",
                    flagRegister < resume.localRegisterCount())
                assertTrue("$name: the flag read isn't a MobileConfig boolean read", isFlagRead(originalResume[resumeAt - 1], helper))
                assertEquals("$name: the flag read goes through a shared static", version in outlinedFlagBuilds,
                    !isFlagRead(originalResume[resumeAt - 1]))
                val resumeCheckAt = originalResume.indexOfFirst {
                    it.call?.name == check.name && it.call?.definingClass == check.definingClass
                }
                assertTrue("$name: the flag read isn't the last one before the check",
                    (resumeAt until resumeCheckAt).none { isFlagRead(originalResume[it], helper) })

                val homeHolders = FixtureDex.classesHolding(bundle, VIDEO_TAB_SURFACE).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val homes = homeHolders.flatMap { homeHolder ->
                    val surfaceChecks = surfaceFlagChecks(homeHolder)
                    homeHolder.methods.filter { isHome(it, check, surfaceChecks) }
                }
                assertEquals("$name: methods naming \"$VIDEO_TAB_SURFACE\" that call the check", 1, homes.size)
                val home = homes.single()
                val homeClass = homeHolders.single { it.type == home.definingClass }
                val surfaceChecks = surfaceFlagChecks(homeClass)
                val originalHome = home.code()
                val copyAt = homeGateAt(home, gate, check)
                val homeFlag = homeFlagAt(home, disarms, surfaceChecks)
                val homeCheckAt = originalHome.indexOfFirst { it.call?.name == check.name && it.call?.definingClass == check.definingClass }
                assertTrue("$name: ${home.definingClass}->${home.name} has no copy of ${gate.name} before the check",
                    copyAt in 1 until homeCheckAt)
                assertTrue("$name: ${home.definingClass}->${home.name} has no flag after the check whose no disarms",
                    homeFlag > homeCheckAt)
                val gateFetch = settingsFetchAt(gate)
                assertTrue("$name: the gate fetches no settings", gateFetch > 0)
                val settings = gate.code()[gateFetch].call.toString()
                val (gateAnswer, gateCases) = gateRead(gate.code(), gateFetch)
                // 591's Android 9 gate loads two, where its phone builds load none.
                val caseless = version in caselessGate && !(version.startsWith("591.") && name.contains("-minapi28-"))
                if (caseless) {
                    assertTrue("$name: the gate loads lambda cases $gateCases", gateCases.isEmpty())
                } else {
                    assertTrue("$name: the gate loads no lambda cases", gateCases.size >= 2)
                }
                val copyFetch = (copyAt downTo 0).first { originalHome[it].call?.toString() == settings }
                assertEquals("$name: the copy loads the gate's lambda cases", copyAt - 1 to gateCases, gateRead(originalHome, copyFetch))
                if (caseless) {
                    assertEquals("$name: the copy asks what the gate asks",
                        gate.code()[gateAnswer].call.toString(), originalHome[copyAt - 1].call.toString())
                }
                // 588 reads the flag in a method of the arming's class, which the arming asks.
                val homeRead = originalHome[homeFlag - 1]
                assertTrue("$name: the flag read isn't a MobileConfig boolean read or a surface check", isFlagRead(homeRead) ||
                    surfaceChecks.any { homeRead.call?.definingClass == it.definingClass && homeRead.call?.name == it.name })
                val homeGateRegister = (originalHome[copyAt] as OneRegisterInstruction).registerA
                val homeFlagRegister = (originalHome[homeFlag] as OneRegisterInstruction).registerA
                assertTrue("$name: the copy's answer v$homeGateRegister isn't a local of ${home.localRegisterCount()}",
                    homeGateRegister < home.localRegisterCount())
                assertTrue("$name: the flag's answer v$homeFlagRegister isn't a local of ${home.localRegisterCount()}",
                    homeFlagRegister < home.localRegisterCount())
                val (homeBranch, noAt) = noFromFlag(originalHome, homeFlag)
                assertTrue("$name: the flag's answer isn't tested by an if-nez or if-eqz", noAt > homeFlag)
                val fallsInto = originalHome[noAt].call
                assertTrue("$name: a no from the flag doesn't fall into a disarm",
                    disarms.any { it.definingClass == fallsInto?.definingClass && it.name == fallsInto.name })

                val originalCheck = check.code()
                val originalGate = gate.code()
                val originalPlay = play.code()
                val originalRun = run.code()
                val originalOpening = opening.code()

                // #126: the viewer hides each view of the screen as it opens, and one method shows them again.
                val hidden = hideAt(originalOpening)
                val newViewId = originalOpening.indexOfFirst { it.call?.name == "generateViewId" }
                assertTrue("$name: the viewer opening makes no new view id", newViewId >= 0)
                // 586 moved the new view id's block behind a goto at the end, so the hide comes first in the code.
                assertTrue("$name: the viewer opening hides no view of the screen", hidden >= 0)
                val branchesTo = originalOpening.indices.filter { originalOpening[it] is OffsetInstruction }.map { originalOpening.target(it) }
                assertTrue("$name: a branch lands on the viewer's hide, past the extension", hidden !in branchesTo)
                val showers = viewers.flatMap { viewer -> viewer.methods.filter { !isViewerOpening(it) && showsAt(it.code()).isNotEmpty() } }
                assertEquals("$name: methods showing the screen again", 1, showers.size)
                val shower = showers.single()
                val originalShower = shower.code()
                val shownAts = showsAt(originalShower)
                // 590 puts back the visibilities it kept, and shows every view in a second loop when it kept none.
                assertEquals("$name: the views shown again", if (version in keptShowBuilds) 2 else 1, shownAts.size)
                val shownAt = shownAts.first()
                shownAts.forEach { at ->
                    val view = originalShower[at] as FiveRegisterInstruction
                    assertTrue("$name: the show at $at takes its view or visibility from past v15", view.registerC <= 15 && view.registerD <= 15)
                }

                val endHolders = FixtureDex.classesHolding(bundle, VIDEO_COMPLETE_ANCHOR).filterNot { it.type.startsWith(EXTENSION_CLASSES) }.distinctBy { it.type }
                val end = videoCompletes(endHolders).single()
                val listener = endHolders.single { it.type == end.definingClass }
                val endRead = playerRead(listener, end)
                assertNotNull("$name: ${listener.type} keeps no single player that its end-of-video step reads", endRead)

                val managers = FixtureDex.classesHolding(bundle, STORY_INTERRUPTS)
                    .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                // #750: the class sizing a reel's video, and the ones the player's own sizing steps through to reach it.
                val sizers = FixtureDex.classesHolding(bundle, VIDEO_SIZER).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val resizers = owner.methods.filter { it.returnType == "V" && it.shape() == List(2) { "Ljava/lang/Integer;" } }
                    .flatMap { sizing -> sizing.code().mapNotNull { it.call }.filter { it.parameterTypes.size == 4 }.map { it.definingClass } }.toSet()
                val context = PatchContexts.of((listOf(util, holder, owner, runnable, topic, homeClass, paramsClass, listener) + viewers + managers +
                    sizers + FixtureDex.classes(bundle, resizers).values +
                    flagHelpers.values.filterNotNull() + listOf(
                    ExtensionDex.classDef(PICTURE_IN_PICTURE), ExtensionDex.classDef(SETTINGS_STATUS),
                    ExtensionDex.classDef(WINDOW_NEXT_REEL))).distinctBy { it.type })
                // #578: the window's viewer is closed by its tag, as Facebook closes it with the window.
                val viewerClose = findWindowViewerClose(shower)
                assertEquals("$name: the close asks the screen for its fragment manager", FRAGMENT_ACTIVITY, viewerClose.manager.definingClass)
                assertEquals("$name: the close finds a fragment", FRAGMENT, viewerClose.find.returnType)
                assertEquals("$name: the close finds it in the screen's manager", viewerClose.manager.returnType, viewerClose.find.definingClass)
                assertEquals("$name: the removal takes the fragment and the manager", listOf(FRAGMENT, viewerClose.manager.returnType),
                    viewerClose.remove.parameterTypes.map(CharSequence::toString))
                pictureInPicturePatch.execute(context)

                val patched = context.mutableClassDefBy(check.definingClass).methods.single {
                    it.name == check.name && isPipCheck(it)
                }.code()
                val first = patched[0]
                assertEquals("$name: the check's first instruction", Opcode.INVOKE_STATIC_RANGE, first.opcode)
                assertEquals("$name: the check's first call", ALLOWED, first.call.toString())
                val activity = check.localRegisterCount() + if (AccessFlags.STATIC.isSet(check.accessFlags)) 0 else 1
                assertEquals("$name: the register handed over is the activity", activity, (first as RegisterRangeInstruction).startRegister)
                assertEquals("$name: one register handed over", 1, first.registerCount)
                assertEquals("$name: the yes branch", Opcode.IF_EQZ, patched[2].opcode)
                assertEquals("$name: the yes answers true", 1, (patched[3] as NarrowLiteralInstruction).narrowLiteral)
                assertEquals("$name: the yes returns", Opcode.RETURN, patched[4].opcode)
                // #252, #256: with the switch off, the check says no to Facebook's own window too.
                assertEquals("$name: a no asks whether the switch refuses", 5, patched.target(2))
                assertEquals("$name: the refusal's call", REFUSED, patched[5].call.toString())
                assertEquals("$name: the refusal's branch", Opcode.IF_EQZ, patched[7].opcode)
                assertEquals("$name: a refusal answers false", 0, (patched[8] as NarrowLiteralInstruction).narrowLiteral)
                assertEquals("$name: a refusal returns", Opcode.RETURN, patched[9].opcode)
                assertEquals("$name: neither runs Facebook's first instruction", 10, patched.target(7))
                assertEquals("$name: Facebook's first instruction moved", originalCheck[0].opcode, patched[10].opcode)
                assertEquals("$name: the rest of Facebook's check", originalCheck.size + 10, patched.size)

                val gated = context.mutableClassDefBy(gate.definingClass).methods.single {
                    it.name == gate.name && it.shape() == gate.shape() && it.returnType == "Z"
                }.code()
                assertEquals("$name: the gate's first call", SURFACE_ALLOWED, gated[0].call.toString())
                assertEquals("$name: the gate's yes branch", Opcode.IF_EQZ, gated[2].opcode)
                assertEquals("$name: a no runs Facebook's gate", 4, gated.target(2))
                assertEquals("$name: the gate's yes returns", Opcode.RETURN, gated[3].opcode)
                assertEquals("$name: Facebook's first instruction of the gate moved", originalGate[0].opcode, gated[4].opcode)
                assertEquals("$name: the rest of Facebook's gate", originalGate.size + 4, gated.size)

                // #418: the extension goes first in the shape check the arming step asks, handed the reel's thousandths.
                val shapeChecks = util.methods.filter(::isShapeCheck)
                assertEquals("$name: ${util.type}'s static (int) -> boolean checks dividing by a thousand", 1, shapeChecks.size)
                val shapeCheck = shapeChecks.single()
                assertTrue("$name: the arming step doesn't ask ${shapeCheck.name}",
                    armingCode.any { it.call?.definingClass == util.type && it.call?.name == shapeCheck.name })
                val originalShapeCheck = shapeCheck.code()
                val shaped = context.mutableClassDefBy(util.type).methods.single {
                    it.name == shapeCheck.name && it.shape() == listOf("I") && it.returnType == "Z"
                }.code()
                assertEquals("$name: the shape check's first call", WIDE_FITS, shaped[0].call.toString())
                assertEquals("$name: the thousandths handed over", shapeCheck.localRegisterCount(),
                    (shaped[0] as RegisterRangeInstruction).startRegister)
                assertEquals("$name: the shape check's yes branch", Opcode.IF_EQZ, shaped[2].opcode)
                assertEquals("$name: the shape check's yes answers true", 1, (shaped[3] as NarrowLiteralInstruction).narrowLiteral)
                assertEquals("$name: the shape check's yes returns", Opcode.RETURN, shaped[4].opcode)
                assertEquals("$name: a no runs Facebook's shape check", 5, shaped.target(2))
                assertEquals("$name: Facebook's first instruction of the shape check moved", originalShapeCheck[0].opcode, shaped[5].opcode)
                assertEquals("$name: the rest of Facebook's shape check", originalShapeCheck.size + 5, shaped.size)

                // #418: the params builder gets its shape from the extension first, so a wide reel's window is square.
                val builders = util.methods.filter(::isParamsBuilder)
                assertEquals("$name: ${util.type}'s static params builders", 1, builders.size)
                val builder = builders.single()
                val originalBuilder = builder.code()
                val built = context.mutableClassDefBy(util.type).methods.single {
                    it.name == builder.name && it.shape() == builder.shape() && it.returnType == builder.returnType
                }.code()
                val shapeHandOver = built[0] as RegisterRangeInstruction
                assertEquals("$name: the builder's first call", WINDOW_SHAPE, built[0].call.toString())
                assertEquals("$name: the shape handed over", listOf(builder.localRegisterCount() + 1, 1),
                    listOf(shapeHandOver.startRegister, shapeHandOver.registerCount))
                assertEquals("$name: the shape handed back", Opcode.MOVE_RESULT_OBJECT, built[1].opcode)
                assertEquals("$name: into the shape's own register", builder.localRegisterCount() + 1,
                    (built[1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the rest of Facebook's builder", originalBuilder.size + 2, built.size)

                fun patchedOf(method: Method) = context.mutableClassDefBy(method.definingClass).methods.single {
                    it.name == method.name && it.shape() == method.shape() && it.returnType == method.returnType
                }
                val armed = patchedOf(arm).code()
                val parameters = arm.shape().joinToString("")
                val handOver = armed[0] as RegisterRangeInstruction
                assertEquals("$name: the arming's first call", "${util.type}->$ARMING_HELPER($parameters)V", armed[0].call.toString())
                assertEquals("$name: the arming hands over all its arguments", listOf(arm.localRegisterCount(), arm.shape().size),
                    listOf(handOver.startRegister, handOver.registerCount))
                assertEquals("$name: the arming's own code follows", arm.code().size + 1, armed.size)
                val helpers = context.mutableClassDefBy(util.type).methods
                val capture = helpers.single { it.name == ARMING_HELPER }
                assertEquals("$name: $ARMING_HELPER takes the arming's arguments", arm.shape(), capture.shape())
                assertTrue("$name: $ARMING_HELPER isn't static", AccessFlags.STATIC.isSet(capture.accessFlags))
                assertTrue("$name: $ARMING_HELPER doesn't hand them to the extension", capture.code().any { it.call.toString() == ARMED })
                val replay = helpers.single { it.name == REARM_HELPER }
                assertEquals("$name: $REARM_HELPER answers whether it armed", "Z", replay.returnType)
                val replayCode = replay.code()
                val replayCalls = replayCode.mapNotNull { it.call?.toString() }
                assertEquals("$name: $REARM_HELPER's last calls: the video, its shape, the arming",
                    listOf(videoParams.call.toString(), SHAPE, "${util.type}->${arm.name}($parameters)V"), replayCalls.takeLast(3))
                // #126: the shape comes from the next reel's own aspect, and a shape the window doesn't take arms nothing.
                val aspectRead = replayCode.indexOfFirst { it.opcode == Opcode.IGET_WIDE }
                assertEquals("$name: the aspect read", aspect.toString(), (replayCode[aspectRead] as ReferenceInstruction).reference.toString())
                val shapeAt = replayCode.indexOfFirst { it.call?.toString() == SHAPE }
                val rationalAt = arm.shape().indexOf(RATIONAL)
                assertEquals("$name: the shape lands in the arming's shape argument", rationalAt,
                    (replayCode[shapeAt + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: a null shape skips the arming", Opcode.IF_EQZ, replayCode[shapeAt + 2].opcode)
                val armingAt = replayCode.indexOfLast { it.call?.toString() == "${util.type}->${arm.name}($parameters)V" }
                val skipTo = replayCode.target(shapeAt + 2)
                assertTrue("$name: the skip lands past the arming", skipTo > armingAt)
                assertEquals("$name: the skip answers false", 0, (replayCode[skipTo] as NarrowLiteralInstruction).narrowLiteral)
                assertEquals("$name: the arming answers true", 1, (replayCode[armingAt + 1] as NarrowLiteralInstruction).narrowLiteral)
                assertTrue("$name: the captured shape is never read back",
                    replayCode.none { it.opcode == Opcode.CHECK_CAST && (it as ReferenceInstruction).reference.toString() == RATIONAL })
                val sessionType = "Lcom/facebook/auth/usersession/FbUserSession;"
                assertEquals("$name: the arguments to the native Watch window",
                    listOf("Landroid/app/Activity;", "Landroid/graphics/Rect;", "Landroid/util/Rational;", sessionType,
                        play.definingClass, paramsClass.type, "Ljava/lang/Integer;", "Ljava/lang/Long;",
                        "Ljava/lang/String;", "Ljava/util/List;", "I"), arm.shape())
                val session = paramsClass.fields.single {
                    it.type == sessionType && !AccessFlags.STATIC.isSet(it.accessFlags)
                }
                assertTrue(AccessFlags.PUBLIC.isSet(session.accessFlags))
                val inline = context.mutableClassDefBy(PICTURE_IN_PICTURE).methods.single { it.name == "inlineSession" }.code()
                assertTrue("$name: no session from the playing feed or story video",
                    inline.any { it.call?.toString() == videoParams.call.toString() })
                val sessionRead = inline.indexOfFirst { it.opcode == Opcode.IGET_OBJECT }
                assertTrue(sessionRead > 0)
                assertEquals(Opcode.IF_EQZ, inline[sessionRead - 1].opcode)
                assertEquals(session.toString(), (inline[sessionRead] as ReferenceInstruction).reference.toString())
                assertEquals(Opcode.RETURN_OBJECT, inline[sessionRead + 1].opcode)

                val stub = context.mutableClassDefBy(PICTURE_IN_PICTURE).methods.single { it.name == REARM_STUB }.code()
                assertEquals("$name: the stub's first call", "${util.type}->$REARM_HELPER([Ljava/lang/Object;Ljava/lang/Object;)Z",
                    stub[0].call.toString())
                assertEquals("$name: the stub takes the helper's answer", Opcode.MOVE_RESULT, stub[1].opcode)
                assertEquals("$name: the stub returns it", Opcode.RETURN, stub[2].opcode)
                assertEquals("$name: the stub returns what it took", (stub[1] as OneRegisterInstruction).registerA,
                    (stub[2] as OneRegisterInstruction).registerA)
                // #126: the view stub reads the one public ViewGroup the player's attach writes.
                val seek = safeSeeks(owner, play.parameterTypes.single().toString()).single()
                val viewField = playerViewField(Player(play, pause!!, seek))
                assertEquals("$name: the view field's owner", play.definingClass, viewField.definingClass)
                val viewStub = context.mutableClassDefBy(PICTURE_IN_PICTURE).methods.single { it.name == PLAYER_VIEW_STUB }.code()
                assertEquals("$name: the view stub's shape", listOf(Opcode.CHECK_CAST, Opcode.IGET_OBJECT, Opcode.RETURN_OBJECT),
                    viewStub.take(3).map { it.opcode })
                assertEquals("$name: the view stub casts to the player", play.definingClass,
                    (viewStub[0] as ReferenceInstruction).reference.toString())
                assertEquals("$name: the view stub reads the attached view", viewField.toString(),
                    (viewStub[1] as ReferenceInstruction).reference.toString())
                // #495: the video view stub makes the one call by which the window's handler asks the armed player
                // for its view.
                val videoViews = videoViewCalls(viewers, play.definingClass)
                assertEquals("$name: the views the window's classes ask the player for", 1, videoViews.size)
                val videoStub = context.mutableClassDefBy(PICTURE_IN_PICTURE).methods.single { it.name == VIDEO_VIEW_STUB }.code()
                assertEquals("$name: the video view stub's shape",
                    listOf(Opcode.CHECK_CAST, Opcode.INVOKE_VIRTUAL, Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT),
                    videoStub.take(4).map { it.opcode })
                assertEquals("$name: the video view stub casts to the player", play.definingClass,
                    (videoStub[0] as ReferenceInstruction).reference.toString())
                assertEquals("$name: the video view stub asks what the handler asks", videoViews.single().toString(),
                    videoStub[1].call.toString())
                for (disarm in disarms) {
                    assertEquals("$name: ${disarm.name}'s first call", DISARMED, patchedOf(disarm).code()[0].call.toString())
                }
                // #715: the step hands over the video id it was asked for, and its read of the id from the reel's
                // data, whose null disarms, goes through the extension before Facebook's null test.
                val idRead = videoIdRead(arming, disarms)
                assertNotNull("$name: ${arming.definingClass}->${arming.name} reads no video id on its way to a disarm", idRead)
                val stepped = patchedOf(arming).code()
                assertEquals("$name: the step's first call", ARMING_FOR, stepped[0].call.toString())
                assertEquals("$name: the step hands over its video id", listOf(arming.parameterRegisterNumber(idRead!!.parameter), 1),
                    listOf((stepped[0] as RegisterRangeInstruction).startRegister, (stepped[0] as RegisterRangeInstruction).registerCount))
                assertEquals("$name: Facebook's read, one down", armingCode[idRead.at].call.toString(), stepped[idRead.at + 1].call.toString())
                assertEquals("$name: the read goes through the extension", ARMING_VIDEO, stepped[idRead.at + 3].call.toString())
                assertEquals("$name: into the read's own register", idRead.register, (stepped[idRead.at + 4] as OneRegisterInstruction).registerA)
                assertEquals("$name: Facebook's null test after it", Opcode.IF_EQZ, stepped[idRead.at + 5].opcode)
                assertEquals("$name: the rest of the step", armingCode.size + 3, stepped.size)
                val paused = patchedOf(pause!!).code()[0]
                assertEquals("$name: the pause's first call", PLAYER_PAUSED, paused.call.toString())
                assertEquals("$name: the pause hands over this", pause.localRegisterCount(), (paused as RegisterRangeInstruction).startRegister)
                val interruptions = managers.flatMap(::storyInterrupts)
                assertEquals("$name: one Story interrupt registration", 1, interruptions.size)
                val request = interruptions.single()
                val calls = patchedOf(request).code()
                assertEquals("$name: check the Story interrupt first", STORY_PAUSE, calls[0].call?.toString())
                assertEquals("$name: read the reason", request.localRegisterCount() + 1,
                    (calls[0] as RegisterRangeInstruction).startRegister)
                assertEquals("$name: pass just the reason", 1, (calls[0] as RegisterRangeInstruction).registerCount)
                assertEquals("$name: read the decision", Opcode.MOVE_RESULT, calls[1].opcode)
                assertEquals("$name: leave other interruptions alone", Opcode.IF_EQZ, calls[2].opcode)
                assertEquals("$name: let the window play", Opcode.RETURN_VOID, calls[3].opcode)
                assertEquals("$name: original start", 4, calls.target(2))
                assertEquals("$name: original body", request.code().size + 4, calls.size)
                val played = patchedOf(play).code()
                val trace = originalPlay.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == GROOT_PLAY }
                assertEquals("$name: the play's call after its trace", PLAYER_PLAYING, played[trace + 1].call.toString())
                assertEquals("$name: the play hands over this", play.localRegisterCount(),
                    (played[trace + 1] as RegisterRangeInstruction).startRegister)
                assertEquals("$name: the play's own code around it", originalPlay.size + 1, played.size)
                val seeked = patchedOf(seek).code()
                assertEquals("$name: the seek's first call", KEEP_PLACE, seeked[0].call.toString())
                assertEquals("$name: the seek hands over its trigger, player and place", seek.localRegisterCount(),
                    (seeked[0] as RegisterRangeInstruction).startRegister)
                assertEquals("$name: the seek's yes branch", Opcode.IF_EQZ, seeked[2].opcode)
                assertEquals("$name: a no runs Facebook's seek", 4, seeked.target(2))
                assertEquals("$name: a yes drops the seek", Opcode.RETURN_VOID, seeked[3].opcode)
                // #44: a reel's loop is the same seek, and the end-of-video step says it's coming.
                assertEquals("$name: the end step reads the player", play.definingClass, endRead!!.field.type)
                val ending = patchedOf(end).code()
                assertEquals("$name: the end step's call after its read", PLAYER_ENDED, ending[endRead.at + 1].call.toString())
                assertEquals("$name: the end step hands over its player", endRead.register,
                    (ending[endRead.at + 1] as RegisterRangeInstruction).startRegister)
                assertEquals("$name: the end step's own code around it", end.code().size + 1, ending.size)

                val ran = patchedOf(run).code()
                assertEquals("$name: the runnable's first call", SET_ASIDE, ran[0].call.toString())
                assertEquals("$name: the runnable's yes branch", Opcode.IF_EQZ, ran[2].opcode)
                assertEquals("$name: a no runs Facebook's runnable", 4, ran.target(2))
                assertEquals("$name: a yes sets nothing", Opcode.RETURN_VOID, ran[3].opcode)
                assertEquals("$name: the rest of Facebook's runnable", originalRun.size + 4, ran.size)

                val opened = patchedOf(opening).code()
                // The view id's two instructions go in first, then the hide's one at the hide as the code is then.
                val hideFirst = hidden < newViewId
                val newId = newViewId + if (hideFirst) 1 else 0
                val hide = hidden + if (hideFirst) 0 else 2
                val idRegister = (originalOpening[newViewId + 1] as OneRegisterInstruction).registerA
                val swap = opened[newId + 2] as FiveRegisterInstruction
                assertEquals("$name: the call after the new view id", VIEWER_ID, opened[newId + 2].call.toString())
                assertEquals("$name: the activity and the id handed over", listOf(opening.localRegisterCount(), idRegister),
                    listOf(swap.registerC, swap.registerD))
                assertEquals("$name: the answer is the id", idRegister, (opened[newId + 3] as OneRegisterInstruction).registerA)
                val heard = opened[hide] as RegisterRangeInstruction
                assertEquals("$name: the call before the hide", HIDING, opened[hide].call.toString())
                assertEquals("$name: the view handed over is the one hidden",
                    listOf((originalOpening[hidden] as FiveRegisterInstruction).registerC, 1), listOf(heard.startRegister, heard.registerCount))
                assertEquals("$name: Facebook's hide follows", originalOpening[hidden].call.toString(), opened[hide + 1].call.toString())
                assertEquals("$name: the rest of Facebook's opening", originalOpening.size + 3, opened.size)

                val shown = patchedOf(shower).code()
                shownAts.forEach { at ->
                    val view = originalShower[at] as FiveRegisterInstruction
                    val showing = shown[at] as FiveRegisterInstruction
                    assertEquals("$name: the show at $at goes to the extension", SHOWN_AGAIN, shown[at].call.toString())
                    assertEquals("$name: as a static call", Opcode.INVOKE_STATIC, shown[at].opcode)
                    assertEquals("$name: the view and visibility handed over at $at", listOf(view.registerC, view.registerD),
                        listOf(showing.registerC, showing.registerD))
                }
                assertEquals("$name: Facebook's handler around the shows", originalShower.indices.filter { it !in shownAts }.map { originalShower[it].opcode },
                    shown.indices.filter { it !in shownAts }.map { shown[it].opcode })
                assertEquals("$name: the rest of Facebook's handler", originalShower.size, shown.size)

                // #578: the extension's stubs close the window's viewer and open it again through helpers in Facebook's classes.
                val closeHelper = context.mutableClassDefBy(shower.definingClass).methods.single { it.name == CLOSE_VIEWER_HELPER }.code()
                assertEquals("$name: the close helper's calls", listOf(viewerClose.manager, viewerClose.find, viewerClose.remove).map { it.toString() },
                    closeHelper.mapNotNull { it.call }.map { it.toString() })
                val openHelper = context.mutableClassDefBy(opening.definingClass).methods.single { it.name == OPEN_VIEWER_HELPER }.code()
                assertEquals("$name: the open helper opens as Facebook does", listOf("${opening.definingClass}->${opening.name}"),
                    openHelper.mapNotNull { it.call }.map { "${it.definingClass}->${it.name}" })
                val stubs = context.mutableClassDefBy(WINDOW_NEXT_REEL).methods
                for ((stub, helper) in listOf(
                    CLOSE_VIEWER_STUB to "${shower.definingClass}->$CLOSE_VIEWER_HELPER",
                    OPEN_VIEWER_STUB to "${opening.definingClass}->$OPEN_VIEWER_HELPER",
                )) {
                    val call = stubs.single { it.name == stub }.code()[0].call
                    assertEquals("$name: $stub's first call", helper, call?.let { "${it.definingClass}->${it.name}" })
                }
                // #626: the viewer moves in the video of ReelsPipUtil's armed player, which the stub sets for the next reel.
                val armedPlayer = armedPlayerField(arm, play.definingClass, viewers)
                assertNotNull("$name: ${arm.name} keeps its player in no one static the window's viewer reads", armedPlayer)
                assertEquals("$name: the armed player's owner", util.type, armedPlayer!!.definingClass)
                // An attempted arm can return without applying the Android params. Only a successful
                // arm publishes a fresh activity reference followed by the player the viewer reads.
                val ownerRead = context.mutableClassDefBy(PICTURE_IN_PICTURE).methods.singleOrNull { it.name == "inlineOwner" }
                assertNotNull("$name: no native inline owner check", ownerRead)
                val ownerCall = ownerRead!!.code().first().call
                assertEquals("$name: the owner reader runs in the window utility", util.type, ownerCall?.definingClass)
                val ownerHelper = helpers.single { it.name == ownerCall!!.name }.code()
                assertEquals("$name: only the native player gets the activity reference",
                    listOf(Opcode.SGET_OBJECT, Opcode.IF_NE, Opcode.SGET_OBJECT, Opcode.RETURN_OBJECT,
                        Opcode.CONST_4, Opcode.RETURN_OBJECT), ownerHelper.map { it.opcode })
                assertEquals(4, ownerHelper.target(1))
                assertEquals(armedPlayer.toString(), (ownerHelper[0] as ReferenceInstruction).reference.toString())
                val publication = (ownerHelper[2] as ReferenceInstruction).reference.toString()
                assertTrue("$name: success must replace the reference even for the same player",
                    publication.endsWith(":Ljava/lang/ref/WeakReference;"))
                val originalArm = arm.code()
                fun writes(field: String) = originalArm.indices.single { at ->
                    originalArm[at].opcode == Opcode.SPUT_OBJECT &&
                        (originalArm[at] as ReferenceInstruction).reference.toString() == field
                }
                val publishedAt = writes(publication)
                val playerAt = writes(armedPlayer.toString())
                val applyAt = originalArm.indices.single { at ->
                    originalArm[at].call?.let { it.definingClass == util.type &&
                        it.parameterTypes.map(CharSequence::toString) == listOf(ACTIVITY, PIP_PARAMS) && it.returnType == "Z" } == true
                }
                assertEquals(Opcode.IF_EQZ, originalArm[applyAt + 2].opcode)
                assertTrue("$name: failure skips both owner writes",
                    applyAt + 2 < publishedAt && publishedAt < playerAt && playerAt < originalArm.target(applyAt + 2))
                // 589 has a static make the reference, 591 makes it in place.
                val wrapped = if (originalArm[publishedAt - 1].opcode == Opcode.INVOKE_DIRECT) {
                    (originalArm[publishedAt - 1] as FiveRegisterInstruction).registerD
                } else {
                    (originalArm[publishedAt - 2] as FiveRegisterInstruction).registerC
                }
                assertEquals("$name: the weak reference wraps the activity receiving the params",
                    (originalArm[applyAt] as FiveRegisterInstruction).registerC, wrapped)
                val handHelper = context.mutableClassDefBy(util.type).methods.single { it.name == VIEWER_PLAYER_HELPER }.code()
                assertEquals("$name: the hand helper's shape",
                    listOf(Opcode.CHECK_CAST, Opcode.SPUT_OBJECT, Opcode.CONST_4, Opcode.RETURN), handHelper.map { it.opcode })
                assertEquals("$name: the hand helper casts to the player", play.definingClass,
                    (handHelper[0] as ReferenceInstruction).reference.toString())
                assertEquals("$name: the hand helper writes the armed player", armedPlayer.toString(),
                    (handHelper[1] as ReferenceInstruction).reference.toString())
                assertEquals("$name: the hand helper answers true", 1, (handHelper[2] as NarrowLiteralInstruction).narrowLiteral)
                val handStub = stubs.single { it.name == VIEWER_PLAYER_STUB }.code()
                assertEquals("$name: $VIEWER_PLAYER_STUB's first call", "${util.type}->$VIEWER_PLAYER_HELPER",
                    handStub[0].call?.let { "${it.definingClass}->${it.name}" })
                assertEquals("$name: $VIEWER_PLAYER_STUB answers the helper's answer",
                    listOf(Opcode.MOVE_RESULT, Opcode.RETURN), handStub.drop(1).take(2).map { it.opcode })

                // #750: the player sizes its video again once the window closed, height first as the stub hands them.
                val sizeStub = stubs.single { it.name == RESIZE_VIDEO_STUB }.code()
                assertEquals("$name: $RESIZE_VIDEO_STUB's shape",
                    listOf(Opcode.CHECK_CAST, Opcode.INVOKE_VIRTUAL, Opcode.CONST_4, Opcode.RETURN), sizeStub.take(4).map { it.opcode })
                assertEquals("$name: $RESIZE_VIDEO_STUB casts to the player", play.definingClass,
                    (sizeStub[0] as ReferenceInstruction).reference.toString())
                assertEquals("$name: $RESIZE_VIDEO_STUB answers true", 1, (sizeStub[2] as NarrowLiteralInstruction).narrowLiteral)
                fun MethodReference.found() = context.mutableClassDefBy(definingClass).methods.single {
                    it.name == this.name && it.shape() == parameterTypes.map(CharSequence::toString) && it.returnType == returnType
                }
                val resize = sizeStub[1].call!!.found()
                val resizing = resize.code()
                val stepAt = resizing.indices.single { resizing[it].call?.parameterTypes?.size == 4 }
                val step = resizing[stepAt].call!!.found()
                // The parameter whose intValue() the step gets in [register].
                fun unboxed(register: Int) = (resizing[resize.writersReaching(stepAt, register).single() - 1] as FiveRegisterInstruction).registerC
                val handed = resizing[stepAt] as FiveRegisterInstruction
                assertEquals("$name: the step gets the first Integer, then the second",
                    listOf(resize.localRegisterCount() + 1, resize.localRegisterCount() + 2), listOf(unboxed(handed.registerE), unboxed(handed.registerF)))
                // The step holds its third argument against the screen's height and its fourth against the width.
                val stepping = step.code()
                fun heldAgainst(pixels: String): Int {
                    val read = stepping.indices.single {
                        (stepping[it] as? ReferenceInstruction)?.reference.toString() == "Landroid/util/DisplayMetrics;->$pixels:I"
                    }
                    val screen = (stepping[read] as TwoRegisterInstruction).registerA
                    val test = (read + 1 until stepping.size).first { stepping[it].opcode == Opcode.IF_LE && (stepping[it] as TwoRegisterInstruction).registerB == screen }
                    val argument = (stepping[test] as TwoRegisterInstruction).registerA
                    val from = step.writersReaching(test, argument).single()
                    return if (from == -1) argument else (stepping[from] as TwoRegisterInstruction).registerB
                }
                val registers = step.implementation!!.registerCount
                assertEquals("$name: height, then width", listOf(registers - 2, registers - 1), listOf(heldAgainst("heightPixels"), heldAgainst("widthPixels")))
                assertTrue("$name: the step doesn't reach \"$VIDEO_SIZER\"", stepping.mapNotNull { it.call }.filter { it.parameterTypes.size == 9 }
                    .any { sizer -> sizer.found().code().any { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == VIDEO_SIZER } })

                val resumed = patchedOf(resume).code()
                val swapped = resumed[resumeAt + 1] as RegisterRangeInstruction
                assertEquals("$name: the call after the flag", IMMERSIVE_ALLOWED, resumed[resumeAt + 1].call.toString())
                assertEquals("$name: the flag's answer is handed over by range", Opcode.INVOKE_STATIC_RANGE, resumed[resumeAt + 1].opcode)
                assertEquals("$name: the register handed over is the flag's", listOf(flagRegister, 1),
                    listOf(swapped.startRegister, swapped.registerCount))
                assertEquals("$name: the answer goes back in the flag's register", Opcode.MOVE_RESULT, resumed[resumeAt + 2].opcode)
                assertEquals("$name: the answer is the flag's register", flagRegister, (resumed[resumeAt + 2] as OneRegisterInstruction).registerA)
                assertEquals("$name: the branch follows the answer", Opcode.IF_EQZ, resumed[resumeAt + 3].opcode)
                assertEquals("$name: the rest of Facebook's onResume", originalResume.size + 2, resumed.size)

                // The copy of the gate first, then the flag two instructions further down than before.
                val homed = patchedOf(home).code()
                for ((at, hook, register) in listOf(
                    Triple(copyAt, HOME_GATE_ALLOWED, homeGateRegister),
                    Triple(homeFlag + 2, HOME_FLAG_ALLOWED, homeFlagRegister),
                )) {
                    val handOver = homed[at + 1] as RegisterRangeInstruction
                    assertEquals("$name: the call after the answer at $at", hook, homed[at + 1].call.toString())
                    assertEquals("$name: the answer at $at is handed over by range", Opcode.INVOKE_STATIC_RANGE, homed[at + 1].opcode)
                    assertEquals("$name: the register handed over is the answer's", listOf(register, 1),
                        listOf(handOver.startRegister, handOver.registerCount))
                    assertEquals("$name: the extension's answer goes back", Opcode.MOVE_RESULT, homed[at + 2].opcode)
                    assertEquals("$name: in the answer's own register", register, (homed[at + 2] as OneRegisterInstruction).registerA)
                }
                assertEquals("$name: Facebook's branch on the copy follows", originalHome[copyAt + 1].opcode, homed[copyAt + 3].opcode)
                assertEquals("$name: Facebook's branch on the flag follows", originalHome[homeBranch].opcode, homed[homeBranch + 4].opcode)
                assertEquals("$name: then its disarm", fallsInto.toString(), homed[noAt + 4].call.toString())
                assertEquals("$name: the rest of the Video tab's arming", originalHome.size + 4, homed.size)

                val status = context.mutableClassDefBy(SETTINGS_STATUS).methods.single { it.name == "pictureInPicture" }
                assertEquals("$name: SettingsStatus.pictureInPicture() isn't switched on", 1,
                    (status.code()[0] as NarrowLiteralInstruction).narrowLiteral)
                println("$name: check ${check.definingClass}->${check.name}, gate ${gate.definingClass}->${gate.name} " +
                    "asked by ${arming.name}, armed in ${arm.name}, disarmed in ${disarms.joinToString { it.name }}, " +
                    "player ${play.definingClass}->${play.name}/${pause.name}, video ${videoParams.call.name}, " +
                    "set aside in ${runnable.type}, viewer ${opening.definingClass}->${opening.name}, " +
                    "watch viewer ${topic.type}->onResume flag at $resumeAt in v$flagRegister of ${resume.localRegisterCount()} locals, " +
                    "video tab ${home.definingClass}->${home.name} gate copy (cases $gateCases) at $copyAt in v$homeGateRegister " +
                    "and flag at $homeFlag in v$homeFlagRegister of ${home.localRegisterCount()} locals, " +
                    "screen hidden at $hidden, shown again in ${shower.definingClass}->${shower.name} at $shownAt")
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", declaredBundles().keys, checked)
    }
}
