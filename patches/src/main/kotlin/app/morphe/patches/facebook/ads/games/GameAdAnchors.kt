/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.ads.games

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

/*
 * Where an Instant Game asks Facebook for an ad, on the 577, 580 and 581 builds.
 *
 * A game runs in a WebView and reaches Facebook through one JavaScript bridge. Its
 * postMessage(String, String) keeps that name, since the WebView calls it by name, and it takes each
 * message the game's SDK sends as JSON, reads its "type" and hands it to a handler by comparing the
 * type with string constants, among them the five ad messages below. Each handler passes the
 * message on to Facebook's game service, which fetches and shows the ad and later answers the
 * game's promise.
 *
 * The same bridge has Facebook's own way to reject a promise: a method taking the promise id, a
 * message and a code, which hands them to the call that builds the "rejectPromise" answer for the
 * game ("Unexpected exception while constructing JSONObject to be dispatched to Javascript:
 * rejectPromise" is the one string that call holds). The hook goes first in postMessage: for an ad
 * message the extension answers the promise to reject, and the bridge rejects it there and returns,
 * so the message never reaches the service.
 *
 * It has a way to resolve one too, a method taking the promise id and the answer, which hands them
 * to the call holding "...dispatched toJavascript: resolvePromise" (Facebook's spelling, with no
 * space). With Answer rewarded game ads on, the extension gives an answer for a rewarded video and
 * its load and show, and the bridge resolves the promise with it instead of rejecting it.
 *
 * That bridge only serves games opened in their own screen. Most games now run inside Facebook's
 * main screen from code Facebook downloads after install, which brings its own bridge the patch
 * can't reach (#168). Both register their bridge on a WebView extending the same base class, the
 * one the bridge's constructor is handed (its one parameter, in the constructor holding the name
 * "QuicksilverAndroid" the bridge is registered under). That base extends WebView directly and
 * doesn't override addJavascriptInterface, so the patch gives it one that hands each bridge to
 * GameBridge.wrap first, which puts a game bridge behind one of Hushfacebook's own.
 */
internal const val PATCH = "Block Instant Games ads"

internal const val POST_MESSAGE = "postMessage"
internal const val STRING = "Ljava/lang/String;"

/** The ad messages postMessage hands on, as GameAds.AD_MESSAGES holds them. */
internal val AD_MESSAGES = listOf(
    "getinterstitialadasync",
    "getrewardedvideoasync",
    "loadadasync",
    "loadbanneradasync",
    "showadasync",
)

/** The one string of the call that builds a rejected promise's answer for the game. */
internal const val REJECT_LOG = "Unexpected exception while constructing JSONObject to be dispatched to Javascript: rejectPromise"

/** The one string of the call that builds a resolved promise's answer for the game. */
internal const val RESOLVE_LOG = "Unexpected exception while constructing JSONObject to be dispatched toJavascript: resolvePromise"

/** What the rejected game reads beside the code, as GameAds.NO_AD holds it. */
internal const val NO_AD = "No ad is available."

private const val GAME_ADS = "$EXTENSION_PACKAGE/ads/GameAds;"
internal const val HELD_PROMISE = "$GAME_ADS->heldPromise(Ljava/lang/String;)Ljava/lang/String;"
internal const val REJECTION = "$GAME_ADS->rejection(Ljava/lang/String;)Ljava/lang/String;"
internal const val ANSWER = "$GAME_ADS->answer(Ljava/lang/String;)Ljava/lang/Object;"
private const val OBJECT = "Ljava/lang/Object;"

/** The name a game's SDK finds the bridge under, as GameBridge.NAME holds it. */
internal const val BRIDGE_NAME = "QuicksilverAndroid"
internal const val WEB_VIEW = "Landroid/webkit/WebView;"
internal const val ADD_JAVASCRIPT_INTERFACE = "addJavascriptInterface"
internal const val WRAP = "$EXTENSION_PACKAGE/ads/GameBridge;->wrap($WEB_VIEW$OBJECT$STRING)$OBJECT"

private fun Method.parameters() = parameterTypes.map { it.toString() }

/**
 * The game WebView [bridge] is built for: the one parameter of its constructor holding
 * [BRIDGE_NAME], or null without exactly one such constructor.
 */
internal fun gameViewOf(bridge: ClassDef): String? = bridge.methods
    .filter { it.name == "<init>" && holdsString(it, BRIDGE_NAME) }
    .singleOrNull()?.parameters()?.singleOrNull()?.takeIf { it.startsWith("L") }

/**
 * [view] and its superclasses up to the one extending WebView directly, which comes last, or
 * null when [view] doesn't reach WebView within 20 classes. [classDef] looks a class up by type.
 */
internal fun webViewChain(view: String, classDef: (String) -> ClassDef?): List<ClassDef>? {
    val chain = mutableListOf<ClassDef>()
    var at: String? = view
    while (at != null && chain.size < 20) {
        val owner = classDef(at) ?: return null
        chain += owner
        if (owner.superclass == WEB_VIEW) return chain
        at = owner.superclass
    }
    return null
}

/** Whether [owner] declares its own addJavascriptInterface(Object, String). */
internal fun declaresAddJavascriptInterface(owner: ClassDef): Boolean = owner.methods.any {
    it.name == ADD_JAVASCRIPT_INTERFACE && it.parameters() == listOf(OBJECT, STRING)
}

/**
 * Gives the game WebView's base class an addJavascriptInterface that registers what
 * [WRAP] answers for the object and name in place of the object.
 */
internal fun MutableClass.wrapGameBridges() {
    ImmutableMethod(
        type,
        ADD_JAVASCRIPT_INTERFACE,
        listOf(ImmutableMethodParameter(OBJECT, null, null), ImmutableMethodParameter(STRING, null, null)),
        "V",
        AccessFlags.PUBLIC.value,
        null,
        null,
        MutableMethodImplementation(3),
    ).toMutable().apply {
        addInstructions(
            0,
            """
                invoke-static { p0, p1, p2 }, $WRAP
                move-result-object p1
                invoke-super { p0, p1, p2 }, $WEB_VIEW->$ADD_JAVASCRIPT_INTERFACE($OBJECT$STRING)V
                return-void
            """,
        )
        methods.add(this)
    }
}

/** Whether [method] is the bridge's postMessage: (String, String)V, holding every ad message. */
internal fun isPostMessage(method: Method): Boolean =
    method.name == POST_MESSAGE && method.returnType == "V" && method.parameters() == listOf(STRING, STRING) &&
        !AccessFlags.STATIC.isSet(method.accessFlags) && AD_MESSAGES.all { holdsString(method, it) }

/** Whether [method] builds the game's rejected-promise answer: (String, String, String)V holding [REJECT_LOG]. */
internal fun isRejectPromise(method: Method): Boolean =
    method.returnType == "V" && method.parameters() == listOf(STRING, STRING, STRING) && holdsString(method, REJECT_LOG)

/** Whether [method] builds the game's resolved-promise answer: (String, Object)V holding [RESOLVE_LOG]. */
internal fun isResolvePromise(method: Method): Boolean =
    method.returnType == "V" && method.parameters() == listOf(STRING, OBJECT) && holdsString(method, RESOLVE_LOG)

/**
 * The method of [bridge] that rejects a promise: an instance (String, String, String)V calling one of
 * [rejects], the methods that build the answer.
 */
internal fun rejectOn(bridge: ClassDef, rejects: List<Method>): List<Method> =
    callersOn(bridge, listOf(STRING, STRING, STRING), rejects)

/**
 * The method of [bridge] that resolves a promise: an instance (String, Object)V calling one of
 * [resolves], the methods that build the answer.
 */
internal fun resolveOn(bridge: ClassDef, resolves: List<Method>): List<Method> =
    callersOn(bridge, listOf(STRING, OBJECT), resolves)

private fun callersOn(bridge: ClassDef, parameters: List<String>, builders: List<Method>): List<Method> =
    bridge.methods.filter { method ->
        method.returnType == "V" && method.parameters() == parameters &&
            !AccessFlags.STATIC.isSet(method.accessFlags) &&
            method.implementation?.instructions?.any { instruction ->
                val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return@any false
                builders.any { it.definingClass == call.definingClass && it.name == call.name && it.parameters() == call.parameterTypes.map(CharSequence::toString) }
            } == true
    }

/**
 * Asks [HELD_PROMISE] first thing in postMessage and, on an answer, resolves that promise through
 * [resolve] when [ANSWER] gives something to resolve it with, or else rejects it through [reject]
 * with [REJECTION]'s code, and returns. Uses three locals, which nothing has written yet, and `this`
 * and the message, which are still in their registers.
 */
internal fun MutableMethod.answerAdsWithNoAd(reject: Method, resolve: Method) {
    val locals = localRegisterCount()
    // p1 goes in a four-bit register field, so it has to sit at v15 or below.
    if (locals < 3 || locals + 1 > 15) {
        throw PatchException("$PATCH: $definingClass->$name has $locals locals, the hook needs 3 to 14")
    }
    addInstructions(
        0,
        """
            invoke-static { p1 }, $HELD_PROMISE
            move-result-object v0
            if-eqz v0, :post
            invoke-static { p1 }, $ANSWER
            move-result-object v2
            if-eqz v2, :reject
            invoke-virtual { p0, v0, v2 }, ${resolve.definingClass}->${resolve.name}($STRING$OBJECT)V
            return-void
            :reject
            invoke-static { p1 }, $REJECTION
            move-result-object v2
            const-string v1, "$NO_AD"
            invoke-virtual { p0, v0, v1, v2 }, ${reject.definingClass}->${reject.name}($STRING$STRING$STRING)V
            return-void
        """,
        ExternalLabel("post", getInstruction(0)),
    )
}
