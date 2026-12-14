/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.chats

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.isStringTable
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.feed.tableStringAt
import app.morphe.patches.facebook.media.taptoplay.FRAGMENT_ACTIVITY
import app.morphe.patches.facebook.media.taptoplay.touchDispatches
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.patches.facebook.misc.extension.liveAcrossInjection
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.notifications.TRAY_MANAGER
import app.morphe.patches.facebook.notifications.isPostMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The anchors of Open Messenger from the top bar on every declared Facebook build: one tap of the
 * top bar's Messenger icon, with the click listener handing it 0 and the long-click listener 1 in
 * the parameter the hook reads as the long press; one Messenger button handler it calls, which
 * gets that same flag in its own long-press parameter and logs "long_press" only when it's set
 * (from 583 through a helper of its class it hands the flag to); and two locals to borrow in
 * each. Nothing else holds both entry points, and no other static method of a handler's shape
 * logs "long_press", which is what the mutation contracts pick the two by. Reads the fixture
 * bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class MessengerIconFixtureTest {
    private val openCall = "Lapp/morphe/extension/facebook/chats/MessengerIcon;->open(Landroid/content/Context;Z)Z"
    private val touchCall = "Lapp/morphe/extension/facebook/chats/MessengerIcon;->touch(Landroid/view/MotionEvent;)V"
    private val USER_SESSION = "Lcom/facebook/auth/usersession/FbUserSession;"
    private val feedIntentBuilder = "Lcom/facebook/intent/feed/IFeedIntentBuilder;"
    private val profileTrigger = "fb_profile:message_button"
    private val openProfileChat = "$HANDOFF->openProfileChat(Landroid/content/Context;Ljava/lang/Object;)Z"

    /** Classes running the plain Messenger launch's body themselves, by build: 590 inlines it into two callers. */
    private val inlinedLaunchClasses = mapOf("590.1.0.55.111" to 2)

    private val Instruction.call: MethodReference?
        get() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun key(method: MethodReference) =
        method.definingClass + "->" + method.name + method.parameterTypes.joinToString("", "(", ")") + method.returnType

    private fun calls(method: Method, target: Method): Boolean =
        method.implementation?.instructions?.any { it.call?.let(::key) == key(target) } == true

    private fun locals(method: Method): Int {
        val self = if (AccessFlags.STATIC.isSet(method.accessFlags)) 0 else 1
        return method.implementation!!.registerCount - self - method.parameterTypes.sumOf {
            if (it.toString() == "J" || it.toString() == "D") 2 else 1
        }
    }

    /** The register holding argument [index] of the call [call], all of whose arguments are narrow. */
    private fun argument(call: Instruction, index: Int): Int = when (call) {
        is RegisterRangeInstruction -> call.startRegister + index
        is FiveRegisterInstruction -> listOf(call.registerC, call.registerD, call.registerE, call.registerF, call.registerG)[index]
        else -> throw AssertionError("not a call: $call")
    }

    /** The last instruction before [at] in [code] that writes [register], or null. */
    private fun lastWrite(code: List<Instruction>, at: Int, register: Int): Instruction? =
        code.subList(0, at).lastOrNull {
            it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == register
        }

    /**
     * Where [register], as read at [at] in [code], came from: back through plain moves to the move
     * whose source nothing before it wrote. Redex reuses parameter registers as locals (582's tap
     * moves v23 into v15 first), so a move's source is followed to wherever it was last written.
     */
    private fun handedFrom(code: List<Instruction>, at: Int, register: Int): Instruction? {
        var before = at
        var handed = lastWrite(code, before, register)
        while (handed is TwoRegisterInstruction && handed.opcode.name.startsWith("move")) {
            val move: Instruction = handed
            val source = handed.registerB
            before = code.subList(0, before).indexOfLast { it === move }
            handed = lastWrite(code, before, source) ?: break
        }
        return handed
    }

    /** The callers of [target] anywhere in [bundle]. */
    private fun callers(bundle: java.io.File, target: Method): List<Method> =
        FixtureDex.methodsWhere(bundle, dexFilter = { dex ->
            dex.methodSection.any { it.definingClass == target.definingClass && it.name == target.name }
        }) { calls(it, target) }

    /** Finds a static call's method in [bundle], reading each class once: how a string table is asked for its literal. */
    private fun tableResolver(bundle: java.io.File): (MethodReference) -> Method? {
        val read = HashMap<String, ClassDef?>()
        return { call ->
            read.getOrPut(call.definingClass) { FixtureDex.classes(bundle, setOf(call.definingClass))[call.definingClass] }
                ?.let { resolveStatic(it, call) }
        }
    }

    /** The registers a call passes, in order. */
    private fun Instruction.registers(): List<Int> = when (this) {
        is RegisterRangeInstruction -> (startRegister until startRegister + registerCount).toList()
        is FiveRegisterInstruction -> listOf(registerC, registerD, registerE, registerF, registerG).take(registerCount)
        else -> emptyList()
    }

    /**
     * The patch itself, run on each build's own tap, handler and screen classes and the classes
     * Leave calls and chats to Messenger hooks. The tap and the handler ask the extension first,
     * every touch on a Facebook screen goes to the extension before Facebook sees it, the MQTT
     * connection gives the extension its call capability, and the call pushes, the ring parse and
     * the chat dispatcher ask before Facebook rings or notifies. Where the icon's long-click listener is off (MobileConfig builds it
     * behind a flag, the same flag that gives the top bar's touch listener its long-press detector),
     * a press held on the icon reaches the tap as a plain click when the finger lifts, with 0 for
     * the long press, and only the touch tells the extension it was held.
     */
    @Test
    fun `on each declared build the patch asks first in the tap and the handler and sees every touch`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                // 586 asks a string table for the Reels tab's entry point, so the tap is among the prefix's holders.
                val resolve = tableResolver(bundle)
                val tapClass = FixtureDex.classesHolding(bundle, NAVBAR_ENTRY).single { owner -> owner.methods.any { isIconTap(it, resolve) } }
                val tap = tapClass.methods.single { isIconTap(it, resolve) }
                val reelsEntryHolders = FixtureDex.classesHolding(bundle, REELS_TAB_ENTRY)
                // The handler logs its long press through a string table: 588's is the Reels entry's, 589's another.
                val longPressTables = FixtureDex.classesHolding(bundle, LONG_PRESS).filter { owner -> owner.methods.any(::isStringTable) }
                val handlerType = buttonHandlerCalls(tap).map { it.definingClass }.distinct().single()
                val classes = FixtureDex.classes(bundle, setOf(handlerType, FRAGMENT_ACTIVITY, INBOX_ROUTER))
                val handoffClasses = HandoffFixture.classes(bundle)
                // Open chats in Messenger: the router's onCreate asks one gate, a static of its own class.
                val router = classes.getValue(INBOX_ROUTER)
                val gateCall = chatsGateCalls(routerOnCreate(router.methods)!!).single()
                val gateClass = FixtureDex.classes(bundle, setOf(gateCall.definingClass)).getValue(gateCall.definingClass)
                // The account's own "chats live in Facebook" question (#614): asked by the gate, of the
                // one class declaring the kept low-end check.
                val sessionQuestions = gateClass.methods.single { it.name == gateCall.name && it.returnType == "Z" }
                    .implementation!!.instructions.mapNotNull { it.call }
                    .filter { it.returnType == "Z" && it.parameterTypes.map(Any::toString) == listOf(USER_SESSION) }
                    .map { it.definingClass }.toSet()
                val chatsHomeClass = FixtureDex.classes(bundle, sessionQuestions).values
                    .single { owner -> owner.methods.any { it.name == LOW_END_DEVICE } }
                // The call question (#568): the one (Context)Z method loading all three call permissions.
                val callCheckClass = FixtureDex.classesHolding(bundle, CALL_PERMISSIONS.last())
                    .single { owner -> owner.methods.any(::isCallPermissionCheck) }
                // A copy of Messenger (#614): the one class holding both of Facebook's Messenger launches.
                val launcherClass = FixtureDex.classesHolding(bundle, LAUNCH_MESSENGER)
                    .single { owner -> owner.methods.any(::isLinkLaunch) }
                // 590 has no plain launch: its two callers run its body, the launch's log right before
                // the start (arm64 `LX/0X45;->A0B` and `LX/0Ygt;->A0B`, read 2026-12-13).
                val launchLogCall = launchLog(launcherClass.methods.single(::isLinkLaunch))
                val inlinedClasses = if (launcherClass.methods.any(::isPlainLaunch)) emptyList() else {
                    assertTrue("$name: the link launch makes no log of its own class", launchLogCall != null)
                    val owners = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == launcherClass.type } }) { method ->
                        method.definingClass != launcherClass.type && inlinedLaunches(method, launchLogCall!!).isNotEmpty()
                    }.map { it.definingClass }.toSet()
                    FixtureDex.classes(bundle, owners).values.toList()
                }
                assertEquals("$name: classes running the plain launch's body", inlinedLaunchClasses[version] ?: 0, inlinedClasses.size)
                // The Get Messenger screen (#614), read before the patch: where it lays itself out,
                // the routes Facebook sends there, and the one of them that follows its own start.
                val diodeClass = FixtureDex.classes(bundle, setOf(DIODE_SCREEN)).getValue(DIODE_SCREEN)
                val stockDiode = diodeClass.methods.single { it.name == "onActivityCreate" }.implementation!!.instructions.toList()
                val diodeAddress = IntArray(stockDiode.size + 1)
                stockDiode.forEachIndexed { at, instruction -> diodeAddress[at + 1] = diodeAddress[at] + instruction.codeUnits }
                val layout = stockDiode.indexOfFirst { it.call?.name == "setContentView" }
                assertTrue("$name: the Get Messenger screen lays out a resource id",
                    layout > 0 && stockDiode[layout - 1].opcode in setOf(Opcode.CONST, Opcode.CONST_HIGH16))
                val toLayout = stockDiode.indices.filter { at ->
                    (stockDiode[at] as? OffsetInstruction)?.let { diodeAddress[at] + it.codeOffset } == diodeAddress[layout - 1]
                }
                val afterStart = toLayout.filter { stockDiode[it].opcode == Opcode.IF_EQZ && stockDiode[it - 1].opcode == Opcode.MOVE_RESULT }
                assertEquals("$name: routes to Get Messenger right after Facebook's start", 1, afterStart.size)
                assertTrue("$name: Get Messenger has a route that starts nothing", toLayout.size > 1)
                val started = (stockDiode[afterStart.single()] as OneRegisterInstruction).registerA
                val screen = (stockDiode[layout] as FiveRegisterInstruction).registerC
                // Facebook's own start of Messenger (the sign-in handoff on 588) and the context and
                // intent it passes, which the patch hands the extension right before it (#614).
                val startCall = afterStart.single() - 2
                val startArguments = stockDiode[startCall].registers().takeLast(2)
                assertEquals("$name: Facebook's start passes a context and an intent", 2, startArguments.size)
                assertTrue("$name: Facebook's start reads its own answer's register", started !in stockDiode[startCall].registers())
                // The profile Message button (#614): the one method naming its trigger that opens a chat
                // link through Facebook's intent builder (589 `LX/0ZE8;->A03`, 590 arm64 `LX/0MOr;->A03`).
                fun opensLink(method: Method) = method.implementation?.instructions?.any {
                    it.call?.let { call -> call.definingClass == feedIntentBuilder && call.name == "getIntentForUri" } == true
                } == true
                val profileClass = FixtureDex.classesHolding(bundle, profileTrigger)
                    .single { owner -> owner.methods.any(::opensLink) }
                val stockProfile = profileClass.methods.single(::opensLink)
                val profileCode = stockProfile.implementation!!.instructions.toList()
                val linkOpen = profileCode.indexOfFirst { it.call?.name == "getIntentForUri" }
                val profileContext = profileCode[linkOpen].registers()[2]
                val linkFormat = (linkOpen downTo 0).first { profileCode[it].call?.name == "formatStrLocaleSafe" }
                val profileTarget = profileCode[linkFormat].registers()[1]
                val targetLong = profileCode.indices.single { at ->
                    profileCode[at].call?.toString() == "Ljava/lang/Number;->longValue()J" && profileCode[at].registers() == listOf(profileTarget)
                }
                // From there the button picks a route, the first Facebook's own chats question.
                val firstRoute = profileCode.indexOfFirst { it.call?.definingClass == chatsHomeClass.type }
                assertTrue("$name: the button asks the chats question after it has the chat's id", firstRoute > targetLong)
                val context = PatchContexts.of(
                    (listOf(tapClass, classes.getValue(handlerType), classes.getValue(FRAGMENT_ACTIVITY), router, gateClass,
                        chatsHomeClass, callCheckClass, launcherClass, diodeClass, profileClass,
                        ExtensionDex.classDef(SETTINGS_STATUS), ExtensionDex.classDef(HANDOFF)) +
                        handoffClasses + reelsEntryHolders + longPressTables + inlinedClasses)
                        .distinctBy { it.type },
                )
                openMessengerFromTopBarPatch.execute(context)

                for (hooked in listOf(tapClass.type, handlerType)) {
                    val asks = context.mutableClassDefBy(hooked).methods.filter { method ->
                        method.implementation?.instructions?.take(3)?.any { it.call?.toString() == openCall } == true
                    }
                    assertEquals("$name: methods of $hooked asking the extension first", 1, asks.size)
                }
                val dispatch = touchDispatches(context.mutableClassDefBy(FRAGMENT_ACTIVITY)).single()
                val code = dispatch.implementation!!.instructions.toList()
                val first = code.indexOfFirst { it.call?.toString() == touchCall }
                assertEquals("$name: dispatchTouchEvent doesn't hand the touch to the extension first", 0, first)
                assertEquals("$name: the touch the extension gets", listOf(dispatch.localRegisterCount() + 1),
                    code[first].registers())
                assertTrue("$name: dispatchTouchEvent no longer hands the event on",
                    code.drop(1).any { it.call?.name == "dispatchTouchEvent" })

                // Leave calls and chats to Messenger: both VOIP handlers ask the extension before
                // they take a call push, the ring parse before it takes its lock, and the chat
                // dispatcher, once the notification is in its local, before the notifiers see it,
                // and the push tray for the chats Facebook posts itself.
                fun firstCall(method: Method, wanted: String) =
                    method.implementation!!.instructions.indexOfFirst { it.call?.toString() == wanted }
                val mqttTarget = mqttCapabilitiesTarget(
                    handoffClasses.single { it.type == MQTT_XPLAT_SERVICE_DELEGATE },
                )!!
                val mqtt = context.mutableClassDefBy(MQTT_XPLAT_SERVICE_DELEGATE).methods.single {
                    it.name == mqttTarget.method.name && it.returnType == mqttTarget.method.returnType
                }
                assertEquals("$name: MQTT capabilities aren't changed at their construction",
                    mqttTarget.constructionIndex, firstCall(mqtt, CLIENT_CAPABILITIES))
                val voip = voipConstant(handoffClasses.single { it.type == NOTIFICATION_TYPE })!!
                val handles = handoffClasses.filter { claimsVoip(it, voip) }.map { handler ->
                    context.mutableClassDefBy(handler.type).methods.single(::isPushHandle)
                }
                assertEquals("$name: VOIP handlers", 2, handles.size)
                for (handle in handles) {
                    assertEquals("$name: ${handle.definingClass} doesn't ask before taking a call push", 0,
                        firstCall(handle, DROP_CALL_PUSH))
                }
                val parse = context.mutableClassDefBy(handoffClasses.single(::isRingParser).type).methods.single(::isRingParse)
                assertEquals("$name: the ring parse doesn't ask first", 0, firstCall(parse, DROP_RING))
                assertEquals("$name: the ring parse's lock moved", Opcode.MONITOR_ENTER,
                    parse.implementation!!.instructions.toList()[6].opcode)
                val chatDispatch = context.mutableClassDefBy(MESSAGES_NOTIFICATION_MANAGER).methods.single(::isChatDispatch)
                assertEquals("$name: the chat dispatcher doesn't ask first", 1, firstCall(chatDispatch, DROP_CHAT))
                // The push tray, once the push's type is read out of the builder, before Facebook posts.
                val trayPost = context.mutableClassDefBy(TRAY_MANAGER).methods.single(::isPostMethod)
                assertEquals("$name: the push tray doesn't ask first", 5, firstCall(trayPost, DROP_CHAT_PUSH))
                // Every handoff anchor was found, so the settings page offers the switch (#39).
                val inBuild = context.mutableClassDefBy(HANDOFF).methods.single { it.name == "inBuild" }
                assertEquals("$name: MessengerHandoff.inBuild still answers false", 1,
                    (inBuild.implementation!!.instructions.first() as NarrowLiteralInstruction).narrowLiteral)
                // The chats gate asks the extension before anything else and answers false on its
                // word (#392), and the settings page offers the switch.
                val gate = context.mutableClassDefBy(gateCall.definingClass).methods.single {
                    it.name == gateCall.name && it.returnType == "Z" &&
                        it.parameterTypes.map(Any::toString) == gateCall.parameterTypes.map(Any::toString)
                }
                val gateCode = gate.implementation!!.instructions.toList()
                assertEquals("$name: the chats gate doesn't ask first", 0, firstCall(gate, CHATS_IN_MESSENGER))
                assertEquals("$name: the chats gate's early answer", listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ,
                    Opcode.CONST_4, Opcode.RETURN), gateCode.subList(1, 5).map { it.opcode })
                assertEquals("$name: the chats gate's early answer isn't false", 0,
                    (gateCode[3] as NarrowLiteralInstruction).narrowLiteral)
                // So does Facebook's own question of whether the chats live in Facebook, which the
                // profile Message button asks without the gate (#614).
                val chatsHome = context.mutableClassDefBy(chatsHomeClass.type).methods.single {
                    !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "Z" &&
                        it.parameterTypes.map(Any::toString) == listOf(USER_SESSION)
                }
                val chatsHomeCode = chatsHome.implementation!!.instructions.toList()
                assertEquals("$name: the chats-in-Facebook question doesn't ask first", 0, firstCall(chatsHome, CHATS_IN_MESSENGER))
                assertEquals("$name: the chats-in-Facebook question's early answer", listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ,
                    Opcode.CONST_4, Opcode.RETURN), chatsHomeCode.subList(1, 5).map { it.opcode })
                assertEquals("$name: the chats-in-Facebook question's early answer isn't false", 0,
                    (chatsHomeCode[3] as NarrowLiteralInstruction).narrowLiteral)
                // A no goes on to the second ask, and a yes there answers true: chats stay in Facebook
                // beside a Messenger patched with this build's key (#668). A no runs Facebook's own code.
                assertSame("$name: a no from the first ask goes on to the second", chatsHomeCode[5],
                    (chatsHomeCode[2] as BuilderOffsetInstruction).target.location.instruction)
                assertEquals("$name: the chats-in-Facebook question's second ask", CHATS_STAY_IN_FACEBOOK,
                    (chatsHomeCode[5] as ReferenceInstruction).reference.toString())
                assertEquals("$name: the second ask's answer", listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ,
                    Opcode.CONST_4, Opcode.RETURN), chatsHomeCode.subList(5, 10).map { it.opcode })
                assertEquals("$name: the second ask's early answer isn't true", 1,
                    (chatsHomeCode[8] as NarrowLiteralInstruction).narrowLiteral)
                val stockChatsHome = chatsHomeClass.methods.single {
                    !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "Z" &&
                        it.parameterTypes.map(Any::toString) == listOf(USER_SESSION)
                }.implementation!!.instructions.toList()
                assertSame("$name: a no from the second ask runs the question's own first instruction", chatsHomeCode[10],
                    (chatsHomeCode[7] as BuilderOffsetInstruction).target.location.instruction)
                assertEquals(stockChatsHome.first().opcode, chatsHomeCode[10].opcode)
                assertEquals("$name: the question keeps its own code", stockChatsHome.count { it.opcode != Opcode.NOP } + 10,
                    chatsHomeCode.count { it.opcode != Opcode.NOP })
                assertEquals("$name: the gate asks only the first", 0, gateCode.count {
                    (it as? ReferenceInstruction)?.reference?.toString() == CHATS_STAY_IN_FACEBOOK
                })
                val chatsInBuild = context.mutableClassDefBy(HANDOFF).methods.single { it.name == "chatsInBuild" }
                assertEquals("$name: MessengerHandoff.chatsInBuild still answers false", 1,
                    (chatsInBuild.implementation!!.instructions.first() as NarrowLiteralInstruction).narrowLiteral)
                // The profile Message button hands the extension its context and the chat's id right
                // after it has the id, before its chats question or any route of its own, and opens
                // nothing on its word (#614, still Facebook's chats on 0.28.0). With the question answering
                // no, 589 and 590 open Facebook's own chat screen from there, never a Messenger launch.
                val profile = context.mutableClassDefBy(profileClass.type).methods.single {
                    it.name == stockProfile.name && it.parameterTypes == stockProfile.parameterTypes
                }
                val profilePatched = profile.implementation!!.instructions.toList()
                val asks = profilePatched.indices.filter { profilePatched[it].call?.toString() == openProfileChat }
                assertEquals("$name: the profile Message button never asks the extension before Facebook's own routes, " +
                    "so with Open chats in Messenger on it still opens Facebook's chat screen", listOf(targetLong + 2), asks)
                val ask = asks.single()
                assertEquals("$name: what the button hands the extension", listOf(profileContext, profileTarget),
                    profilePatched[ask].registers())
                assertEquals("$name: the button's early return", listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID),
                    profilePatched.subList(ask + 1, ask + 4).map { it.opcode })
                val answer = (profilePatched[ask + 1] as OneRegisterInstruction).registerA
                assertEquals("$name: the early return reads the extension's answer", answer,
                    (profilePatched[ask + 2] as OneRegisterInstruction).registerA)
                assertSame("$name: a no runs the button's own code from where the hook went in", profilePatched[ask + 4],
                    (profilePatched[ask + 2] as BuilderOffsetInstruction).target.location.instruction)
                assertEquals(profileCode[targetLong + 2].opcode, profilePatched[ask + 4].opcode)
                assertTrue("$name: the hook's answer register holds something the button reads later",
                    answer !in stockProfile.liveAcrossInjection(targetLong + 2))
                assertEquals("$name: the rest of the button is Facebook's", profileCode.count { it.opcode != Opcode.NOP } + 4,
                    profilePatched.count { it.opcode != Opcode.NOP })
                // Both Messenger launches hand the extension their context, their intent and the
                // chat's link (null where there's none) before anything else, and return without
                // starting anything on its word, so a chat can open in a copy of Messenger (#614).
                val launches = context.mutableClassDefBy(launcherClass.type).methods
                val linkLaunch = launches.single(::isLinkLaunch)
                val plainLaunch = launches.singleOrNull(::isPlainLaunch)
                assertEquals("$name: a plain launch of its own", inlinedClasses.isEmpty(), plainLaunch != null)
                for ((launch, passed) in listOfNotNull(
                    linkLaunch to listOf(0, 1, 4).map { linkLaunch.localRegisterCount() + it },
                    plainLaunch?.let { plain -> plain to listOf(1, 2).map { plain.localRegisterCount() + it } + 0 },
                )) {
                    val code = launch.implementation!!.instructions.toList()
                    val ask = firstCall(launch, OPEN_IN_COPY)
                    // A parameter past v15 is moved down into v1, v2 and on first, in order: 590's link
                    // launch (arm64 `LX/0QgP;->A02`, read 2026-12-13) keeps its parameters from v15 up.
                    val high = passed.filter { it > 15 }
                    assertTrue("$name: ${launch.name} doesn't ask before starting Messenger", ask in high.size..high.size + 1)
                    for ((moved, register) in high.withIndex()) {
                        assertEquals("$name: ${launch.name} moves v$register down", Opcode.MOVE_OBJECT_FROM16, code[moved].opcode)
                        assertEquals("$name: ${launch.name} moves v$register down", listOf(moved + 1, register),
                            (code[moved] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
                    }
                    assertEquals("$name: what ${launch.name} hands the extension",
                        passed.map { if (it > 15) high.indexOf(it) + 1 else it }, code[ask].registers())
                    assertEquals("$name: ${launch.name}'s early return", listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ,
                        Opcode.RETURN_VOID), code.subList(ask + 1, ask + 4).map { it.opcode })
                }
                // Each place running the plain launch's body asks right before the launch's log with the
                // start's context and intent and no link, and a yes lands past the start.
                for (owner in inlinedClasses) {
                    for (stock in owner.methods) {
                        val sites = inlinedLaunches(stock, launchLogCall!!)
                        if (sites.isEmpty()) continue
                        val patched = context.mutableClassDefBy(owner.type).methods.single {
                            it.name == stock.name && it.parameterTypes.map(CharSequence::toString) == stock.parameterTypes.map(CharSequence::toString)
                        }
                        val code = patched.implementation!!.instructions.toList()
                        assertEquals("$name: ${stock.name} gains four instructions a place",
                            stock.implementation!!.instructions.count { it.opcode != Opcode.NOP } + 4 * sites.size,
                            code.count { it.opcode != Opcode.NOP })
                        for ((placed, site) in sites.sortedBy { it.log }.withIndex()) {
                            val at = site.log + 4 * placed
                            val scratch = (code[at] as OneRegisterInstruction).registerA
                            assertEquals("$name: ${stock.name}'s ask", listOf(Opcode.CONST_4, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_NEZ),
                                code.subList(at, at + 4).map { it.opcode })
                            assertEquals("$name: ${stock.name} asks the extension", OPEN_IN_COPY, code[at + 1].call?.toString())
                            assertEquals("$name: what ${stock.name} hands the extension", listOf(site.context, site.intent, scratch),
                                code[at + 1].registers())
                            assertTrue("$name: ${stock.name} borrows the context or the intent", scratch != site.context && scratch != site.intent)
                            assertEquals("$name: ${stock.name}'s log follows", launchLogCall.toString(), code[at + 4].call?.toString())
                            assertEquals("$name: a yes lands past ${stock.name}'s start", at + 6,
                                (code[at + 3] as BuilderOffsetInstruction).target.location.index)
                            assertTrue("$name: a jump in ${stock.name} skips the ask", patched.implementation!!.instructions
                                .filterIsInstance<BuilderOffsetInstruction>().none { it.target.location.index == at + 4 })
                        }
                    }
                }
                val copyRouteInBuild = context.mutableClassDefBy(HANDOFF).methods.single { it.name == "copyRouteInBuild" }
                assertEquals("$name: MessengerHandoff.copyRouteInBuild still answers false", 1,
                    (copyRouteInBuild.implementation!!.instructions.first() as NarrowLiteralInstruction).narrowLiteral)
                // The call question hands the extension its context first and answers false on its
                // word, so the call starts in Facebook's call screen instead of the Play Store (#568).
                val callCheck = context.mutableClassDefBy(callCheckClass.type).methods.single(::isCallPermissionCheck)
                val callCode = callCheck.implementation!!.instructions.toList()
                assertEquals("$name: the call question doesn't ask first", 1, firstCall(callCheck, KEEP_CALL_IN_FACEBOOK))
                assertEquals("$name: the call question's early answer", listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.INVOKE_STATIC,
                    Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN), callCode.subList(0, 6).map { it.opcode })
                assertEquals("$name: the call question's early answer isn't false", 0,
                    (callCode[4] as NarrowLiteralInstruction).narrowLiteral)
                // Get Messenger, between its resource id and its layout, asks the extension only when
                // Facebook's start left 0 in its answer, hands it the screen, and returns on a yes; a
                // no, and every start that went through, goes on to the layout (#614).
                val diode = context.mutableClassDefBy(DIODE_SCREEN).methods.single { it.name == "onActivityCreate" }
                val diodeCode = diode.implementation!!.instructions.toList()
                // Right before Facebook's own start, Get Messenger hands the extension the start's
                // context and intent, and returns on a yes; a no goes on to Facebook's start, which
                // writes its own answer over the extension's (#614, the sign-in handoff).
                assertEquals("$name: Get Messenger's start guard", listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT,
                    Opcode.IF_EQZ, Opcode.RETURN_VOID), diodeCode.subList(startCall, startCall + 4).map { it.opcode })
                assertEquals("$name: what Get Messenger asks before its start", LEAVE_DIODE_BEFORE_SIGN_IN,
                    diodeCode[startCall].call.toString())
                assertEquals("$name: what Get Messenger hands the extension before its start", startArguments,
                    diodeCode[startCall].registers())
                for (at in listOf(startCall + 1, startCall + 2)) {
                    assertEquals("$name: the start guard keeps its answer in the start's", started,
                        (diodeCode[at] as OneRegisterInstruction).registerA)
                }
                assertSame("$name: the start guard goes on to Facebook's start", diodeCode[startCall + 4],
                    (diodeCode[startCall + 2] as BuilderOffsetInstruction).target.location.instruction)
                assertEquals("$name: Facebook still starts Messenger", stockDiode[startCall].call.toString(),
                    diodeCode[startCall + 4].call.toString())
                val guard = 4
                fun patched(at: Int) = if (at >= startCall) at + guard else at
                val layoutAt = patched(layout)
                assertEquals("$name: Get Messenger's guard", listOf(Opcode.IF_NEZ, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT,
                    Opcode.IF_EQZ, Opcode.RETURN_VOID), diodeCode.subList(layoutAt, layoutAt + 5).map { it.opcode })
                assertEquals("$name: what Get Messenger asks", LEAVE_DIODE, diodeCode[layoutAt + 1].call.toString())
                assertEquals("$name: what Get Messenger hands the extension", listOf(screen), diodeCode[layoutAt + 1].registers())
                for (at in listOf(layoutAt, layoutAt + 2, layoutAt + 3)) {
                    assertEquals("$name: Get Messenger's guard reads Facebook's start", started,
                        (diodeCode[at] as OneRegisterInstruction).registerA)
                }
                assertEquals("$name: Get Messenger still lays out", "setContentView", diodeCode[layoutAt + 5].call?.name)
                for (at in listOf(layoutAt, layoutAt + 3)) {
                    assertSame("$name: Get Messenger's guard goes on to the layout", diodeCode[layoutAt + 5],
                        (diodeCode[at] as BuilderOffsetInstruction).target.location.instruction)
                }
                for (at in toLayout) {
                    assertSame("$name: Facebook's route at $at no longer reaches the guard", diodeCode[patched(layout - 1)],
                        (diodeCode[patched(at)] as BuilderOffsetInstruction).target.location.instruction)
                }
                fun kind(instruction: Instruction) =
                    if (instruction.opcode == Opcode.GOTO_16 || instruction.opcode == Opcode.GOTO_32) Opcode.GOTO else instruction.opcode
                assertEquals("$name: the rest of Get Messenger is Facebook's",
                    stockDiode.filter { it.opcode != Opcode.NOP }.map(::kind),
                    (diodeCode.take(startCall) + diodeCode.subList(startCall + guard, layoutAt) + diodeCode.drop(layoutAt + 5))
                        .filter { it.opcode != Opcode.NOP }.map(::kind))
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `each declared build has one Messenger icon tap and one button handler, both handed the long press`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                // Both entry points, held or (586) asked of a string table, name one method among the prefix's holders.
                val resolve = tableResolver(bundle)
                val prefixHolders = FixtureDex.classesHolding(bundle, NAVBAR_ENTRY).flatMap { it.methods }
                // 589's string table holds both literals too, and is no tap.
                val holders = prefixHolders.filter {
                    !isStringTable(it) && namesString(it, REELS_TAB_ENTRY, resolve) && namesString(it, NAVBAR_ENTRY, resolve)
                }
                assertEquals("$name: methods naming both entry points", 1, holders.size)
                val taps = prefixHolders.filter { isIconTap(it, resolve) }
                assertEquals("$name: Messenger icon taps", 1, taps.size)
                val tap = taps.single()
                assertTrue("$name: the tap has fewer than two locals", locals(tap) >= 2)

                // The icon's click listener hands the tap 0 in the long-press parameter, and its
                // long-click listener 1: parameter 8 up to 585, and 9 on 586, whose long-click
                // listener hands the old place a field and its 1 through a move (`LX/0hm3;->onLongClick`
                // moves v1 into v14 on arm64). 586's long-click listener can also wrap the
                // tap in a merged lambda (`LX/0Lfr;->invoke` on arm64) that hands it 0 there. 590's
                // long-click listener loads its 1 into v19 with const/16 (`LX/0YVb;->onLongClick` on arm64).
                val onClick = "onClick(Landroid/view/View;)V"
                val onLongClick = "onLongClick(Landroid/view/View;)Z"
                fun flagsAt(parameter: Int): Map<String, Int?> = callers(bundle, tap).associate { caller ->
                    val code = caller.implementation!!.instructions.toList()
                    val at = code.indexOfFirst { it.call?.let(::key) == key(tap) }
                    val write = handedFrom(code, at, argument(code[at], parameter))
                    caller.name + caller.parameterTypes.joinToString("", "(", ")") + caller.returnType to
                        (write as? NarrowLiteralInstruction)?.takeIf { write.opcode == Opcode.CONST_4 || write.opcode == Opcode.CONST_16 }?.narrowLiteral
                }
                val longPresses = (7..9).filter { parameter ->
                    flagsAt(parameter).let { it[onClick] == 0 && it[onLongClick] == 1 }
                }
                assertEquals("$name: tap flags the click listener hands 0 and the long-click listener 1", 1, longPresses.size)
                val longPress = longPresses.single()
                val flags = flagsAt(longPress)
                assertEquals("$name: callers handing the tap a long press they didn't set: $flags", emptyMap<String, Int?>(),
                    flags.filterValues { it == null })
                assertEquals("$name: callers other than the two listeners handing the tap a long press",
                    emptyMap<String, Int?>(), flags.filterKeys { it != onClick && it != onLongClick }.filterValues { it != 0 })

                // The long-click listener is built in one place, only when a flag the builder is
                // handed says so: its new-instance sits right behind an if-eqz on a parameter. With
                // the flag off the icon has no long-click listener, and a held press reaches the
                // tap through the click listener with 0, which is why the patch reads the touches.
                val longClick = callers(bundle, tap).single { it.name == "onLongClick" }.definingClass
                fun buildsLongClick(instruction: Instruction) = instruction.opcode == Opcode.NEW_INSTANCE &&
                    (instruction as ReferenceInstruction).reference.toString() == longClick
                val builders = FixtureDex.methodsWhere(bundle, dexFilter = { dex -> dex.typeSection.any { it == longClick } }) {
                    it.implementation?.instructions?.any(::buildsLongClick) == true
                }
                assertEquals("$name: methods building the long-click listener $longClick", 1, builders.size)
                val builderCode = builders.single().implementation!!.instructions.toList()
                val built = builderCode.indexOfFirst(::buildsLongClick)
                // 586 builds it when the handed flag or a second one of its own is set (`LX/02GY;->A00`
                // on arm64: if-nez on the parameter jumps to it, then if-eqz on a local skips it).
                val guards = (built - 1 downTo 0).takeWhile { builderCode[it].opcode == Opcode.IF_EQZ || builderCode[it].opcode == Opcode.IF_NEZ }
                val guard = builderCode[built - 1]
                assertTrue("$name: the long-click listener is built without a flag ahead of it ($guard)",
                    guard.opcode == Opcode.IF_EQZ && guards.any { (builderCode[it] as OneRegisterInstruction).registerA >= locals(builders.single()) })

                // The tap calls one button handler (582 and 583 through a wrapper on the handler's
                // singleton), and hands it its own long-press parameter.
                val handlerCalls = buttonHandlerCalls(tap).distinctBy(::key)
                assertEquals("$name: button handlers the tap calls", 1, handlerCalls.size)
                val owner = FixtureDex.classes(bundle, setOf(handlerCalls.single().definingClass)).values.single()
                val handler = buttonHandler(owner, handlerCalls.single(), resolve)
                    ?: throw AssertionError("$name: ${key(handlerCalls.single())} doesn't reach a button handler in its class")
                assertTrue("$name: ${key(handler)} isn't the button handler", isButtonHandler(handler, owner, resolve))
                assertTrue("$name: the button handler has fewer than two locals", locals(handler) >= 2)
                val tapCode = tap.implementation!!.instructions.toList()
                val at = tapCode.indexOfFirst { it.call?.let(::key) == key(handlerCalls.single()) }
                val receiver = if (tapCode[at].opcode.name.startsWith("invoke-static")) 0 else 1
                val handed = handedFrom(tapCode, at, argument(tapCode[at], buttonLongPress(handlerCalls.single()) + receiver))
                val tapFlag = locals(tap) + longPress
                assertTrue("$name: the tap hands the handler $handed, not its long press v$tapFlag",
                    handed is TwoRegisterInstruction && handed.opcode in setOf(Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16) &&
                        handed.registerB == tapFlag)
                // The patch reads the tap's long press the same way, per build.
                assertEquals("$name: the tap's long press the patch reads", longPress, tapLongPress(tap, handlerCalls.single()))

                // "long_press" is logged only behind a branch on the long press: in the handler up
                // to 582, and from 583 in a helper the handler hands its long press to, which
                // from 588 asks a string table for it.
                val log = longPressLog(handler, owner, resolve)
                    ?: throw AssertionError("$name: ${key(handler)} logs no long press")
                val logFlag = if (log === handler) buttonLongPress(handler) else {
                    val flags = log.parameterTypes.indices.filter { log.parameterTypes[it].toString() == "Z" }
                    assertEquals("$name: ${key(log)}'s flags", 1, flags.size)
                    val handlerCode = handler.implementation!!.instructions.toList()
                    val logCall = handlerCode.indexOfFirst { it.call?.let(::key) == key(log) }
                    val handlerFlag = handler.parameterRegisterNumber(buttonLongPress(handler))
                    val passed = handedFrom(handlerCode, logCall, argument(handlerCode[logCall], flags.single()))
                    assertTrue("$name: the handler hands ${key(log)} $passed, not its long press v$handlerFlag",
                        passed is TwoRegisterInstruction && passed.opcode.name.startsWith("move") && passed.registerB == handlerFlag)
                    flags.single()
                }
                val logCode = log.implementation!!.instructions.toList()
                val logged = logCode.indices.first { index ->
                    ((logCode[index] as? ReferenceInstruction)?.reference as? StringReference)?.string == LONG_PRESS ||
                        tableStringAt(logCode, index, resolve) == LONG_PRESS
                }
                val flagRegister = log.parameterRegisterNumber(logFlag)
                assertTrue("$name: ${key(log)} logs a long press without asking v$flagRegister",
                    logCode.subList(0, logged).any {
                        it.opcode == Opcode.IF_EQZ && (it as OneRegisterInstruction).registerA == flagRegister
                    })

                // What the contracts pick the handler by: no other static method of a handler's
                // shape logs "long_press" through its class. A table's caller holds no literal, so
                // this reads every class with a method of that shape.
                val shapedOwners = FixtureDex.methodsWhere(bundle, dexFilter = { dex ->
                    dex.typeSection.any { it == "Lcom/facebook/auth/usersession/FbUserSession;" }
                }) { isButtonHandlerShaped(it) }.map { it.definingClass }.toSet()
                val shaped = FixtureDex.classes(bundle, shapedOwners).values.flatMap { classDef ->
                    classDef.methods.filter { isButtonHandler(it, classDef, resolve) }
                }
                assertEquals("$name: static Messenger button handlers logging \"$LONG_PRESS\"",
                    listOf(key(handler)), shaped.map(::key))
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
