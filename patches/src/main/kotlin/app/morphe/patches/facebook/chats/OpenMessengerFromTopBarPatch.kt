/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.chats

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.methodsNaming
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.media.taptoplay.FRAGMENT_ACTIVITY
import app.morphe.patches.facebook.media.taptoplay.MOTION_EVENT
import app.morphe.patches.facebook.media.taptoplay.touchDispatches
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.patches.facebook.misc.extension.parameterRegister
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.facebook.notifications.TRAY_MANAGER
import app.morphe.patches.facebook.notifications.TrayPost
import app.morphe.patches.facebook.notifications.postNothingWhenBlocked
import app.morphe.patches.facebook.notifications.trayPost
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.executeBytecode
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val OPEN = "$EXTENSION_PACKAGE/chats/MessengerIcon;->open(Landroid/content/Context;Z)Z"
private const val TOUCH = "$EXTENSION_PACKAGE/chats/MessengerIcon;->touch($MOTION_EVENT)V"
internal const val HANDOFF = "$EXTENSION_PACKAGE/chats/MessengerHandoff;"
internal const val DROP_CALL_PUSH = "$HANDOFF->dropCallPush()Z"
internal const val DROP_RING = "$HANDOFF->dropRing()Z"
internal const val DROP_CHAT = "$HANDOFF->dropChat(Ljava/lang/Object;)Z"
internal const val DROP_CHAT_PUSH = "$HANDOFF->dropChatPush(Ljava/lang/String;)Z"
internal const val CLIENT_CAPABILITIES = "$HANDOFF->clientCapabilities(J)J"
internal const val CHATS_IN_MESSENGER = "$HANDOFF->chatsInMessenger()Z"
internal const val CHATS_STAY_IN_FACEBOOK = "$HANDOFF->chatsStayInFacebook()Z"

/**
 * Has a tap on the Messenger icon in Facebook's top bar open the Messenger app, while the switch
 * is on and Messenger is installed, instead of Facebook's own Chats. See MessengerIconAnchors.kt
 * for the tap and the button handler it shares, which the hook goes first in; a tap that takes
 * the handler's route asks again there, and gets the same answer.
 *
 * Only a plain tap goes to Messenger. A long press keeps what Facebook does with it, a preview
 * sheet of chats or Chats itself, so Facebook's own chats stay one gesture away with the switch
 * on. Where Facebook builds the icon without its long-click listener, a held press comes to the tap
 * as a plain tap, so the patch hands every touch to the extension as well, which is how it tells.
 * In the default selection, with the switch off, so nothing changes until it's turned on.
 *
 * The same patch carries the Chats page's second switch, Leave calls and chats to Messenger
 * (issues #39, #100 and #157): Facebook and Messenger both ring for a call and both notify for a message,
 * and with the switch on and Messenger installed only Messenger does. The patch asks the extension
 * first where Facebook supplies its MQTT client capabilities, in Facebook's VOIP push handlers, in
 * the parser every incoming ring goes through, in the dispatcher that hands chat notifications
 * to Facebook's notifiers (MessengerHandoffAnchors.kt), and in the method that posts Facebook's
 * own push notifications (NotificationAnchors.kt), where a message in Facebook's Chats arrives as
 * a push typed MESSAGING_IN_BLUE_DIRECT_MESSAGE and never reaches the dispatcher (#193). Without
 * Messenger, or with it disabled when Facebook starts, the extension leaves the VOIP capability
 * and Facebook rings as before. Every anchor is found before anything changes. A build missing
 * one of the icon's stops the patch; a build missing one of the handoff's keeps the icon, leaves
 * every handoff hook out and says so in the patch log, and the extension's MessengerHandoff.inBuild
 * stays false so the settings page doesn't offer the second switch.
 *
 * The third switch, Open chats in Messenger (#392), goes first in Facebook's chats gate
 * (ChatsGateAnchors.kt) and answers false while it's on and Meta's Messenger is installed, so the
 * Message button on a profile and the rest of Facebook's chat routes open Messenger, as they
 * already do on accounts Meta hasn't moved into Facebook's Chats. The same answer goes first in
 * Facebook's own question of whether the account's chats live in Facebook, which the profile
 * Message button asks without the gate and which answers yes whenever Facebook can't match
 * Messenger's key to its own (#614). On 589 and 590 that button opens Facebook's own chat screen on
 * a no, so it also asks the extension itself as soon as it has the chat's id, and the extension
 * opens that chat in Messenger. A build without the gate keeps the rest, says so in the patch log,
 * and MessengerHandoff.chatsInBuild stays false.
 *
 * With no switch, the patch also goes first in the question Facebook asks before it starts its own
 * call screen (CallRouteAnchors.kt, #568). Facebook sends the call to Messenger when the microphone
 * or phone permission was turned down, and a re-signed Facebook can't see Messenger, so that ended
 * on the Play Store page; the extension keeps the call in Facebook. A build without the question
 * keeps the rest and says so in the patch log.
 */
@Suppress("unused")
val openMessengerFromTopBarPatch = patch(
    // The README table check reads this literal; ICON_PATCH carries the same text for the messages.
    name = "Open Messenger from the top bar",
    description = "Makes the Messenger icon at the top of Facebook open the Messenger app instead of Facebook's " +
        "own Chats, if you'd rather chat in Messenger. Without Messenger installed, Chats opens as before. " +
        "Starts off. Turn it on in Hushfacebook settings > Chats and Messenger. Also carries Leave calls and chats to " +
        "Messenger, a separate switch that starts off and leaves calls and chat notifications to Messenger " +
        "while it's installed and enabled. Restart Facebook after changing the switch or whether Messenger is " +
        "installed or enabled, so call routing updates. Open chats in Messenger, another switch that starts off, " +
        "opens chats in Messenger instead of inside Facebook, the Message button on a profile included. A copy of " +
        "Messenger under another name, like HushMessenger installed beside Meta's apps, works for it too. Calls you " +
        "start in Facebook's chats open Facebook's own call screen, even where Facebook would send you to the Play " +
        "Store page for Messenger.",
    default = true,
) {
    category("Chats")
    dependsOn(settingsPatch)
    compatibleWith(*AppCompatibilities.facebook())

    executeBytecode {
        // 586 asks a string table for the Reels tab's entry point, so the tap is found by naming it.
        val resolve: (MethodReference) -> Method? = { call -> classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) } }
        val taps = methodsNaming(REELS_TAB_ENTRY) { isIconTapShaped(it) }.filter { isIconTap(it, resolve) }
        val tap = taps.singleOrNull() ?: throw PatchException(
            "$ICON_PATCH: expected one static tap method loading \"$NAVBAR_ENTRY\" and \"$REELS_TAB_ENTRY\", " +
                "found ${taps.size}",
        )
        val calls = buttonHandlerCalls(tap).distinctBy { it.toString() }
        val call = calls.singleOrNull() ?: throw PatchException(
            "$ICON_PATCH: expected the tap to call one Messenger button handler " +
                "(Context, FbUserSession, String, [String,] Z, Z)V, found ${calls.size}",
        )
        val handler = classDefByOrNull(call.definingClass)?.let { buttonHandler(it, call, resolve) }
            ?: throw PatchException(
                "$ICON_PATCH: the tap's call to $call doesn't reach a static Messenger button handler loading \"$LONG_PRESS\"",
            )
        val tapLongPress = tapLongPress(tap, call) ?: throw PatchException(
            "$ICON_PATCH: the tap doesn't hand $call one of its own flags as the long press",
        )
        val activity = classDefByOrNull(FRAGMENT_ACTIVITY) ?: throw PatchException("$ICON_PATCH: this build has no $FRAGMENT_ACTIVITY")
        val dispatches = touchDispatches(activity)
        val dispatch = dispatches.singleOrNull() ?: throw PatchException(
            "$ICON_PATCH: expected $FRAGMENT_ACTIVITY to declare one dispatchTouchEvent($MOTION_EVENT)Z, found ${dispatches.size}",
        )
        val handoffInBuild = mutableClassDefBy(HANDOFF).methods.singleOrNull {
            it.name == "inBuild" && it.returnType == "Z" && it.parameterTypes.isEmpty()
        } ?: throw PatchException("$ICON_PATCH: the extension has no $HANDOFF->inBuild()")
        val chatsInBuild = mutableClassDefBy(HANDOFF).methods.singleOrNull {
            it.name == "chatsInBuild" && it.returnType == "Z" && it.parameterTypes.isEmpty()
        } ?: throw PatchException("$ICON_PATCH: the extension has no $HANDOFF->chatsInBuild()")
        val copyRouteInBuild = mutableClassDefBy(HANDOFF).methods.singleOrNull {
            it.name == "copyRouteInBuild" && it.returnType == "Z" && it.parameterTypes.isEmpty()
        } ?: throw PatchException("$ICON_PATCH: the extension has no $HANDOFF->copyRouteInBuild()")
        // The handoff is the second switch's; a build missing one of its anchors keeps the icon.
        val handoff = try {
            handoffTargets()
        } catch (missing: PatchException) {
            patchLog.warning("${missing.message}, so Leave calls and chats to Messenger isn't in this build")
            null
        }
        // The chats gate is the third switch's, and the same goes for it.
        val gate = try {
            chatsGate()
        } catch (missing: PatchException) {
            patchLog.warning("${missing.message}, so $CHATS_SWITCH isn't in this build")
            null
        }
        // Facebook's own "chats live in Facebook" question, which the profile Message button asks
        // without the gate (#614); without it the gate's hook still covers the routes that ask it.
        val chatsHome = if (gate == null) null else try {
            chatsInFacebookQuestion(gate)
        } catch (missing: PatchException) {
            patchLog.warning("${missing.message}, so $CHATS_SWITCH leaves the profile Message button to Facebook")
            null
        }
        // The profile Message button itself, whose routes keep a no from that question in Facebook's own
        // chat screen (#614, 589 and 590); without it the button keeps Facebook's routes.
        val profileButton = if (gate == null) null else try {
            profileMessageButton()
        } catch (missing: PatchException) {
            patchLog.warning("${missing.message}, so $CHATS_SWITCH leaves the profile Message button to Facebook")
            null
        }
        // Its launch hook opens a copy of Messenger (#614); without it the switch needs Meta's.
        val launchers = if (gate == null) null else try {
            messengerLaunchers()
        } catch (missing: PatchException) {
            patchLog.warning("${missing.message}, so $CHATS_SWITCH needs Meta's Messenger in this build")
            null
        }
        // Its Get Messenger screen, which links and notifications open straight, gives way too (#614).
        val diode = if (gate == null) null else try {
            diodeScreen()
        } catch (missing: PatchException) {
            patchLog.warning("${missing.message}, so a chat link Facebook opens itself can still end on Get Messenger")
            null
        }
        // Calls stay in Facebook's call screen (#568), with no switch; a build without the question keeps the rest.
        val callCheck = try {
            callPermissionCheck()
        } catch (missing: PatchException) {
            patchLog.warning("${missing.message}, so a call Facebook hands to Messenger still opens the Play Store")
            null
        }
        mutableClassDefBy(tap.definingClass).methods.single { it.isSameAs(tap) }.openMessengerFirst(tapLongPress)
        mutableClassDefBy(handler.definingClass).methods.single { it.isSameAs(handler) }.openMessengerFirst(buttonLongPress(handler))
        mutableClassDefBy(FRAGMENT_ACTIVITY).methods.single { it.isSameAs(dispatch) }.handTouchesToIcon()
        if (handoff != null) {
            mutableClassDefBy(handoff.mqtt.method.definingClass).methods.single { it.isSameAs(handoff.mqtt.method) }
                .leaveCallRegistrationToMessenger(handoff.mqtt.constructionIndex, handoff.mqtt.capabilitiesRegister)
            for (push in handoff.callPushes) {
                mutableClassDefBy(push.definingClass).methods.single { it.isSameAs(push) }.dropCallPushFirst()
            }
            mutableClassDefBy(handoff.ringParse.definingClass).methods.single { it.isSameAs(handoff.ringParse) }.parseNoRingFirst()
            mutableClassDefBy(MESSAGES_NOTIFICATION_MANAGER).methods.single { it.isSameAs(handoff.chatDispatch) }.dropChatFirst()
            mutableClassDefBy(TRAY_MANAGER).methods.single { it.isSameAs(handoff.trayPost.method) }
                .postNothingWhenBlocked(handoff.trayPost.notification, DROP_CHAT_PUSH, ICON_PATCH)
            handoffInBuild.returnEarly(true)
        }
        if (gate != null) {
            mutableClassDefBy(gate.definingClass).methods.single { it.isSameAs(gate) }.leaveChatsToMessengerFirst()
            if (chatsHome != null) {
                mutableClassDefBy(chatsHome.definingClass).methods.single { it.isSameAs(chatsHome) }.keepChatsInFacebookFirst()
            }
            if (profileButton != null) {
                mutableClassDefBy(profileButton.method.definingClass).methods.single { it.isSameAs(profileButton.method) }
                    .openProfileChatFirst(profileButton)
            }
            chatsInBuild.returnEarly(true)
            if (launchers != null) {
                mutableClassDefBy(launchers.withLink.definingClass).methods.single { it.isSameAs(launchers.withLink) }
                    .openInCopyFirst(link = 4)
                launchers.plain?.let { plain ->
                    mutableClassDefBy(plain.definingClass).methods.single { it.isSameAs(plain) }.openInCopyFirst(link = null)
                }
                // 590 runs the plain launch in its callers; each asks before its log, the later places first.
                for (site in launchers.inlined.sortedByDescending { it.log }) {
                    mutableClassDefBy(site.method.definingClass).methods.single { it.isSameAs(site.method) }.openInCopyBefore(site)
                }
                copyRouteInBuild.returnEarly(true)
            }
            if (diode != null) {
                val screen = mutableClassDefBy(DIODE_SCREEN).methods.single { it.isSameAs(diode.method) }
                // The layout comes after the start, so its guard goes in first and the start's index holds.
                screen.leaveDiodeFirst(diode)
                val signIn = diode.signIn
                if (signIn != null) {
                    screen.leaveDiodeBeforeSignIn(signIn, diode.started)
                } else {
                    patchLog.warning("$ICON_PATCH: $DIODE_SCREEN's start of Messenger takes no guard in this build, " +
                        "so a sign-in handoff Messenger drops can still end on Get Messenger")
                }
            }
        }
        if (callCheck != null) {
            mutableClassDefBy(callCheck.definingClass).methods.single { it.isSameAs(callCheck) }.keepCallInFacebookFirst()
        }
        enableStatus("messengerIcon")
    }
}

/** The methods Leave calls and chats to Messenger goes first in, all found before anything changes. */
internal class HandoffTargets(
    val mqtt: MqttCapabilitiesTarget,
    val callPushes: List<Method>,
    val ringParse: Method,
    val chatDispatch: Method,
    val trayPost: TrayPost,
)

/**
 * Finds the VOIP push handlers' handle methods, the ring parser's parse, the chat dispatcher (see
 * MessengerHandoffAnchors.kt) and the push tray's post method, or stops the patch naming what
 * this build lacks. One pass over the classes finds both the handlers and the parser.
 */
internal fun BytecodePatchContext.handoffTargets(): HandoffTargets {
    val mqttDelegate = classDefByOrNull(MQTT_XPLAT_SERVICE_DELEGATE)
        ?: throw PatchException("$ICON_PATCH: $MQTT_XPLAT_SERVICE_DELEGATE isn't in this build")
    val mqtt = mqttCapabilitiesTarget(mqttDelegate) ?: throw PatchException(
        "$ICON_PATCH: expected one (Z)$MQTT_CONNECTION_CONFIG provider in $MQTT_XPLAT_SERVICE_DELEGATE " +
            "constructing $MQTT_CONNECTION_CONFIG with client capabilities as its first long",
    )
    val notificationType = classDefByOrNull(NOTIFICATION_TYPE)
        ?: throw PatchException("$ICON_PATCH: $NOTIFICATION_TYPE isn't in this build")
    val voip = voipConstant(notificationType)
        ?: throw PatchException("$ICON_PATCH: $NOTIFICATION_TYPE doesn't store a constant named $VOIP")
    val handlers = mutableListOf<ClassDef>()
    val parsers = mutableListOf<ClassDef>()
    // The parser by its kept method names, which reads no code, then the handlers, which read the constant.
    classDefForEach { classDef ->
        if (!classDef.type.startsWith(EXTENSION_PACKAGE) && isRingParser(classDef)) parsers += classDef
    }
    classDefForEachReferencing(types = listOf(voip.definingClass)) { classDef ->
        if (!classDef.type.startsWith(EXTENSION_PACKAGE) && claimsVoip(classDef, voip)) handlers += classDef
    }
    if (handlers.isEmpty()) {
        throw PatchException("$ICON_PATCH: no push handler claims $VOIP pushes alone by reading $voip")
    }
    val callPushes = handlers.map { handler ->
        val handles = handler.methods.filter(::isPushHandle)
        handles.singleOrNull() ?: throw PatchException(
            "$ICON_PATCH: ${handler.type} claims $VOIP pushes but has ${handles.size} handle methods over (Context, " +
                "FbUserSession, PushProperty, the push, a helper, PushInfraMetaData)",
        )
    }
    val parser = parsers.singleOrNull() ?: throw PatchException(
        "$ICON_PATCH: expected one class declaring $RING_TYPE... and $RING_PAYLOAD..., found ${parsers.size}",
    )
    val parses = parser.methods.filter(::isRingParse)
    val ringParse = parses.singleOrNull() ?: throw PatchException(
        "$ICON_PATCH: expected ${parser.type} to have one parse over (FbUserSession, the type, the message, Long, " +
            "byte[]), found ${parses.size}",
    )
    val manager = classDefByOrNull(MESSAGES_NOTIFICATION_MANAGER)
        ?: throw PatchException("$ICON_PATCH: $MESSAGES_NOTIFICATION_MANAGER isn't in this build")
    val dispatches = manager.methods.filter(::isChatDispatch)
    val chatDispatch = dispatches.singleOrNull() ?: throw PatchException(
        "$ICON_PATCH: expected one static dispatcher of $MESSAGES_NOTIFICATION_MANAGER handing a notification to " +
            "the notifiers, found ${dispatches.size}",
    )
    return HandoffTargets(mqtt, callPushes, ringParse, chatDispatch, trayPost(ICON_PATCH))
}

/**
 * Immediately before Facebook constructs its MQTT connection, let the extension remove VOIP from
 * the client capabilities in the constructor's own wide argument register. No local is borrowed.
 */
internal fun MutableMethod.leaveCallRegistrationToMessenger(constructionIndex: Int, capabilitiesRegister: Int) {
    val construction = getInstruction(constructionIndex)
    val call = (construction as? ReferenceInstruction)?.reference as? MethodReference
    if (construction.opcode != Opcode.INVOKE_DIRECT_RANGE ||
        call?.definingClass != MQTT_CONNECTION_CONFIG || call.name != "<init>"
    ) {
        throw PatchException("$ICON_PATCH: the MQTT connection construction moved before injection")
    }
    addInstructionsWithLabels(
        constructionIndex,
        """
            invoke-static/range { v$capabilitiesRegister .. v${capabilitiesRegister + 1} }, $CLIENT_CAPABILITIES
            move-result-wide v$capabilitiesRegister
        """,
    )
}

/**
 * First thing in a VOIP push handler's handle method: ask the extension, and return while it says
 * Messenger takes calls, so the push goes nowhere. v0 is free at index 0.
 */
internal fun MutableMethod.dropCallPushFirst() {
    if (returnType != "V") throw PatchException("$ICON_PATCH: $definingClass->$name isn't a void push handler")
    requireLocals(ICON_PATCH, 1)
    addInstructionsWithLabels(
        0,
        """
            invoke-static {}, $DROP_CALL_PUSH
            move-result v0
            if-eqz v0, :facebook
            return-void
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/**
 * First thing in the ring parser's parse, ahead of the lock it takes: ask the extension, and
 * answer null while it says Messenger takes calls, which every caller reads as nothing to ring.
 * v0 is free at index 0.
 */
internal fun MutableMethod.parseNoRingFirst() {
    if (!returnType.startsWith("L")) throw PatchException("$ICON_PATCH: $definingClass->$name doesn't answer an object")
    requireLocals(ICON_PATCH, 1)
    addInstructionsWithLabels(
        0,
        """
            invoke-static {}, $DROP_RING
            move-result v0
            if-eqz v0, :facebook
            const/4 v0, 0x0
            return-object v0
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/**
 * First thing in Facebook's chats gate: ask the extension, and answer false while it says chats
 * open in Messenger, the answer Facebook gives an account whose chats it hands to Messenger.
 * Otherwise the gate runs from its own first instruction. v0 is free at index 0.
 */
internal fun MutableMethod.leaveChatsToMessengerFirst() {
    if (returnType != "Z") throw PatchException("$ICON_PATCH: $definingClass->$name doesn't answer a boolean")
    requireLocals(ICON_PATCH, 1)
    addInstructionsWithLabels(
        0,
        """
            invoke-static {}, $CHATS_IN_MESSENGER
            move-result v0
            if-eqz v0, :facebook
            const/4 v0, 0x0
            return v0
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/**
 * First thing in Facebook's own question of whether the account's chats live in Facebook: the
 * gate's ask, answering false while chats open in Messenger, then a second ask answering true while
 * the extension says chats stay in Facebook beside a Messenger patched with this build's key (#668).
 * Otherwise the question runs from its own first instruction. v0 is free at index 0.
 */
internal fun MutableMethod.keepChatsInFacebookFirst() {
    if (returnType != "Z") throw PatchException("$ICON_PATCH: $definingClass->$name doesn't answer a boolean")
    requireLocals(ICON_PATCH, 1)
    addInstructionsWithLabels(
        0,
        """
            invoke-static {}, $CHATS_IN_MESSENGER
            move-result v0
            if-eqz v0, :stay
            const/4 v0, 0x0
            return v0
            :stay
            invoke-static {}, $CHATS_STAY_IN_FACEBOOK
            move-result v0
            if-eqz v0, :facebook
            const/4 v0, 0x1
            return v0
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/**
 * Has one of Facebook's Messenger launches ask the extension first, handing it the launch's
 * context, its intent and, for the launch with one, declared parameter [link], the chat's link
 * (null otherwise), and return before starting anything when the extension opened a copy of
 * Messenger (#614). A parameter in v0 to v15 goes in the call as it is; one further up is moved
 * into a borrowed local first. v0 takes the answer.
 */
internal fun MutableMethod.openInCopyFirst(link: Int?) {
    val moves = mutableListOf<String>()
    val arguments = mutableListOf<String>()
    var borrowed = 1
    fun pass(index: Int) {
        if (parameterRegisterNumber(index) <= 15) {
            arguments += parameterRegister(index)
        } else {
            moves += "move-object/from16 v$borrowed, ${parameterRegister(index)}"
            arguments += "v$borrowed"
            borrowed++
        }
    }
    pass(0)
    pass(1)
    if (link != null) {
        if (parameterTypes[link].toString() != "Ljava/lang/String;") {
            throw PatchException("$ICON_PATCH: $definingClass->$name has no link at parameter $link")
        }
        pass(link)
    } else {
        moves += "const/4 v0, 0x0"
        arguments += "v0"
    }
    requireLocals(ICON_PATCH, borrowed)
    addInstructionsWithLabels(0, """
            ${moves.joinToString("\n            ")}
            invoke-static { ${arguments.joinToString()} }, $OPEN_IN_COPY
            move-result v0
            if-eqz v0, :facebook
            return-void
        """, ExternalLabel("facebook", getInstruction(0)))
}

/**
 * Has a place running the plain launch's body itself ([InlinedLaunch], 590) ask the extension right
 * before the launch's log, handing it the context, the intent and no link, and skip the log and the
 * start when the extension opened a copy of Messenger (#614). A jump onto the log runs the ask too.
 * The answer goes in a local nothing reads from the log on or past the start.
 */
internal fun MutableMethod.openInCopyBefore(site: InlinedLaunch) {
    val after = site.log + 2
    val scratch = freeLocalsAt(ICON_PATCH, site.log, 1, targets = listOf(after)).single()
    addInstructionsAtControlFlowLabel(
        site.log,
        """
            const/4 v$scratch, 0x0
            invoke-static { v${site.context}, v${site.intent}, v$scratch }, $OPEN_IN_COPY
            move-result v$scratch
            if-nez v$scratch, :opened
        """,
        ExternalLabel("opened", getInstruction(after)),
    )
}

/**
 * Right where the profile Message button has the chat's id ([ProfileMessageRoute]), before it picks
 * a route (#614): hand the extension the button's context and the id, and return without opening
 * anything when it opened the chat in Messenger. A no runs the button's own code from there. The
 * answer goes in a local nothing reads from there on. Nothing jumps to that spot (the route checks),
 * so the ask goes in plainly in front of it, and the no's jump lands on Facebook's own instruction.
 */
internal fun MutableMethod.openProfileChatFirst(route: ProfileMessageRoute) {
    if (returnType != "V") throw PatchException("$ICON_PATCH: $definingClass->$name doesn't return void")
    // Only a move-result and an if-eqz name the answer, which reach v255.
    val answer = freeLocalsAt(ICON_PATCH, route.at, 1, highest = 255).single()
    addInstructionsWithLabels(
        route.at,
        """
            invoke-static { v${route.context}, v${route.target} }, $OPEN_PROFILE_CHAT
            move-result v$answer
            if-eqz v$answer, :facebook
            return-void
        """,
        ExternalLabel("facebook", getInstruction(route.at)),
    )
}

/**
 * Just before Facebook's Get Messenger screen lays itself out (#614), when Facebook's own start of
 * Messenger there started nothing: hand the extension the screen, and return before the layout on
 * its word. The start's answer is 0 whenever the extension is asked, so its answer goes in the same
 * register and a no leaves it 0, as Facebook had it.
 */
internal fun MutableMethod.leaveDiodeFirst(at: DiodeLayout) {
    addInstructionsWithLabels(
        at.layout,
        """
            if-nez v${at.started}, :layout
            invoke-static { v${at.screen} }, $LEAVE_DIODE
            move-result v${at.started}
            if-eqz v${at.started}, :layout
            return-void
        """,
        ExternalLabel("layout", getInstruction(at.layout)),
    )
}

/**
 * Just before Facebook's Get Messenger screen starts Messenger itself (#614): hand the extension the
 * start's context and intent, and return before the start on its word. The extension's answer goes
 * in the start's own answer register, which the start writes over when it runs.
 */
internal fun MutableMethod.leaveDiodeBeforeSignIn(at: DiodeStart, started: Int) {
    addInstructionsWithLabels(
        at.call,
        """
            invoke-static { v${at.context}, v${at.intent} }, $LEAVE_DIODE_BEFORE_SIGN_IN
            move-result v$started
            if-eqz v$started, :start
            return-void
        """,
        ExternalLabel("start", getInstruction(at.call)),
    )
}

/**
 * First thing in Facebook's call question (CallRouteAnchors.kt): hand the extension the context,
 * copied down into v0, and answer false while it says the call stays in Facebook, so the router
 * starts Facebook's own call screen. Otherwise the question runs from its own first instruction.
 * v0 is free at index 0.
 */
internal fun MutableMethod.keepCallInFacebookFirst() {
    if (returnType != "Z" || parameterTypes.map(Any::toString) != listOf("Landroid/content/Context;")) {
        throw PatchException("$ICON_PATCH: $definingClass->$name isn't a (Context)Z question")
    }
    requireLocals(ICON_PATCH, 1)
    addInstructionsWithLabels(
        0,
        """
            move-object/from16 v0, ${parameterRegister(0)}
            invoke-static { v0 }, $KEEP_CALL_IN_FACEBOOK
            move-result v0
            if-eqz v0, :facebook
            const/4 v0, 0x0
            return v0
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/**
 * First thing in the chat dispatcher: hand the extension the notification, copied down into v0
 * with the 16-bit move, and return while it says Messenger posts that kind, so no notifier sees it.
 */
internal fun MutableMethod.dropChatFirst() {
    if (returnType != "V" || parameterTypes.getOrNull(CHAT_NOTIFICATION_PARAMETER)?.toString() != MESSAGING_NOTIFICATION) {
        throw PatchException("$ICON_PATCH: $definingClass->$name isn't a void method taking the notification as parameter " +
            "$CHAT_NOTIFICATION_PARAMETER")
    }
    requireLocals(ICON_PATCH, 1)
    addInstructionsWithLabels(
        0,
        """
            move-object/from16 v0, ${parameterRegister(CHAT_NOTIFICATION_PARAMETER)}
            invoke-static { v0 }, $DROP_CHAT
            move-result v0
            if-eqz v0, :facebook
            return-void
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/**
 * First thing in FbFragmentActivity.dispatchTouchEvent, every touch on a Facebook screen goes to
 * MessengerIcon.touch before Facebook sees it. Where Facebook builds the icon without its
 * long-click listener, a press held on the icon reaches the tap as a plain tap when the finger
 * lifts, and the touch is what tells the extension it was held. Other hooks share the dispatch:
 * Tap to play reads it for its own clock, and the feed's long press and Pinch to zoom turn the rest
 * of a gesture they take into a cancel. This one only reads the event, and the range form passes it
 * without borrowing a register.
 */
internal fun MutableMethod.handTouchesToIcon() {
    val event = parameterRegister(0)
    addInstruction(0, "invoke-static/range { $event .. $event }, $TOUCH")
}

private fun Method.isSameAs(other: Method): Boolean =
    name == other.name && returnType == other.returnType &&
        parameterTypes.map(Any::toString) == other.parameterTypes.map(Any::toString)

/**
 * First thing in the tap or the handler: hand the extension the context and the long-press flag,
 * parameter [longPress], and return when it opened Messenger. Otherwise the method runs from its
 * own first instruction. v0 and v1 are free at index 0, and both parameters are copied down into
 * them because `invoke-static` names its registers in four bits.
 */
internal fun MutableMethod.openMessengerFirst(longPress: Int) {
    val parameters = parameterTypes.map(Any::toString)
    if (returnType != "V" || parameters.firstOrNull() != "Landroid/content/Context;" || parameters.getOrNull(longPress) != "Z") {
        throw PatchException(
            "$ICON_PATCH: $definingClass->$name isn't a void method taking the context first and the long press as " +
                "parameter $longPress",
        )
    }
    requireLocals(ICON_PATCH, 2)
    addInstructionsWithLabels(
        0,
        """
            move-object/from16 v0, ${parameterRegister(0)}
            move/from16 v1, ${parameterRegister(longPress)}
            invoke-static { v0, v1 }, $OPEN
            move-result v0
            if-eqz v0, :facebook
            return-void
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}
