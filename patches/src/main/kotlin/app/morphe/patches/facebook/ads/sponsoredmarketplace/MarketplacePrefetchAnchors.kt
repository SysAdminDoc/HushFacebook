/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.ads.sponsoredmarketplace

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.media.buffer.jumpTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.parameterRegister
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * Where React Native takes a query Facebook fetched ahead of time, on 588 (#643).
 *
 * Marketplace's home answer (MarketplacePlainHomeAppQuery) is fetched natively before its React
 * Native screen asks for it: MarketplaceHomeDataFetch starts it from the app's
 * MarketplacePlainHomeAppQueryConfigs.json, and React Native's RelayPrefetcher module (kept, by its
 * own name) hands the answer to Relay under a key that names the query
 * ("_SKIP_QUERY_PARAMS_MarketplacePlainHomeAppQuery" on the S22). That answer never passes the
 * Networking module's callbacks the response hooks sit in, so with Hide the Marketplace feed on its
 * listings still filled Today's picks.
 *
 * The module has three ways in, each a React method kept by its name: provideResponseIfAvailableSync
 * answers a map, empty when nothing waits under the key; provideResponseIfAvailable rejects its
 * promise with E_INVALID_ID when nothing was fetched under it; getPrefetchedQueryIDs lists the keys
 * of what was. Each asks the extension about a key first. A held key gets the empty map or the
 * rejection, and goes in the list under a name Relay doesn't know, so Relay finds nothing waiting
 * ("No prefetch request made", as it says for the feed's own query) and fetches the home itself,
 * through the hooks. The answer fetched ahead stays in the module, unread.
 */
internal const val RELAY_PREFETCHER = "Lcom/facebook/catalyst/modules/prefetch/RelayPrefetcherModule;"
internal const val WRITABLE_NATIVE_MAP = "Lcom/facebook/react/bridge/WritableNativeMap;"
internal const val PROMISE = "Lcom/facebook/react/bridge/Promise;"
internal const val REJECT = "$PROMISE->reject(Ljava/lang/String;Ljava/lang/String;)V"

/** The code the module rejects a key with when nothing was fetched under it. */
internal const val NOT_PREFETCHED = "E_INVALID_ID"

internal const val HOLDS_PREFETCH = "$EXTENSION_PACKAGE/ads/MarketplaceAdFilter;->holdsPrefetch(Ljava/lang/String;)Z"
internal const val PREFETCHED_ID =
    "$EXTENSION_PACKAGE/ads/MarketplaceAdFilter;->prefetchedId(Ljava/lang/String;)Ljava/lang/String;"

/** What a list of keys is added to, one String at a time. */
internal const val PUSH_STRING = "pushString"

/** The module's three ways in: the method's name, its parameters, its return type and the extension call it gets. */
internal enum class PrefetchWay(val method: String, val parameters: List<String>, val returns: String, val hook: String) {
    SYNC("provideResponseIfAvailableSync", listOf("Ljava/lang/String;"), "Lcom/facebook/react/bridge/WritableMap;", HOLDS_PREFETCH),
    ASYNC("provideResponseIfAvailable", listOf("Ljava/lang/String;", PROMISE), "V", HOLDS_PREFETCH),
    IDS("getPrefetchedQueryIDs", emptyList(), "Lcom/facebook/react/bridge/WritableArray;", PREFETCHED_ID),
}

/** [way] among [methods]: the one with its name, parameters and return type, and a body. */
internal fun prefetchWay(methods: Iterable<Method>, way: PrefetchWay): Method? = methods.singleOrNull {
    it.name == way.method && it.returnType == way.returns && it.implementation != null &&
        it.parameterTypes.map(CharSequence::toString) == way.parameters
}

/** The one call in [method] that adds a String to the list it returns, by index. */
internal fun pushOf(method: Method): Int? = method.implementation?.instructions?.toList().orEmpty()
    .withIndex().filter { (_, instruction) ->
        val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        instruction is FiveRegisterInstruction && reference != null && reference.name == PUSH_STRING &&
            reference.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;")
    }.singleOrNull()?.index

/** Whether [instruction] makes a WritableNativeMap: a `new-instance` of it, or a static call with no arguments answering one. */
private fun buildsNativeMap(instruction: Instruction): Boolean {
    val reference = (instruction as? ReferenceInstruction)?.reference ?: return false
    return when (instruction.opcode) {
        Opcode.NEW_INSTANCE -> reference.toString() == WRITABLE_NATIVE_MAP
        Opcode.INVOKE_STATIC -> (reference as? MethodReference)?.let { it.parameterTypes.isEmpty() && it.returnType == WRITABLE_NATIVE_MAP } == true
        else -> false
    }
}

/** Why [method] can't take [way]'s hook, or null when it can. */
internal fun prefetchRefusal(method: Method, way: PrefetchWay): String? {
    val body = method.implementation!!.instructions.toList()
    // A method Redex merged with a sibling's dispatches on a switch or a type; one return at the top would end both.
    if (body.any { it.opcode == Opcode.PACKED_SWITCH || it.opcode == Opcode.SPARSE_SWITCH || it.opcode == Opcode.INSTANCE_OF }) {
        return "$way dispatches on a switch or a type"
    }
    return when (way) {
        PrefetchWay.SYNC -> when {
            method.localRegisterCount() < 1 -> "$way has no local"
            method.parameterRegisterNumber(0) > 15 -> "$way keeps its key past v15"
            // 589's Android 9 build has a static maker build it (LX/07eH;->A0m), which still calls its constructor.
            body.none { buildsNativeMap(it) } -> "$way builds no $WRITABLE_NATIVE_MAP"
            else -> null
        }
        PrefetchWay.ASYNC -> when {
            method.localRegisterCount() < 2 -> "$way has fewer than two locals"
            method.parameterRegisterNumber(1) > 15 -> "$way keeps its promise past v15"
            body.none { (it as? ReferenceInstruction)?.reference?.toString() == REJECT } -> "$way never calls $REJECT"
            body.none { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == NOT_PREFETCHED } ->
                "$way never rejects with $NOT_PREFETCHED"
            else -> null
        }
        PrefetchWay.IDS -> {
            val push = pushOf(method)
            when {
                push == null -> "$way adds its keys with no one $PUSH_STRING(String)"
                // A branch onto the call would pass over the hook in front of it.
                push in jumpTargets(method) -> "$way branches onto its $PUSH_STRING"
                else -> null
            }
        }
    }
}

/**
 * Puts [way]'s hook into this method. The two that hand an answer over ask about the key first
 * thing and answer as the module does for a key with nothing fetched under it: an empty
 * WritableNativeMap, or a rejection with [NOT_PREFETCHED]. The list passes each key through the
 * extension right before adding it.
 */
internal fun MutableMethod.holdBack(way: PrefetchWay) {
    when (way) {
        PrefetchWay.SYNC -> addInstructionsWithLabels(
            0,
            """
                invoke-static { ${parameterRegister(0)} }, $HOLDS_PREFETCH
                move-result v0
                if-eqz v0, :provide
                new-instance v0, $WRITABLE_NATIVE_MAP
                invoke-direct { v0 }, $WRITABLE_NATIVE_MAP-><init>()V
                return-object v0
            """,
            ExternalLabel("provide", getInstruction(0)),
        )
        PrefetchWay.ASYNC -> addInstructionsWithLabels(
            0,
            """
                invoke-static { ${parameterRegister(0)} }, $HOLDS_PREFETCH
                move-result v0
                if-eqz v0, :provide
                const-string v0, "$NOT_PREFETCHED"
                const-string v1, "Hide the Marketplace feed held this query back"
                invoke-interface { ${parameterRegister(1)}, v0, v1 }, $REJECT
                return-void
            """,
            ExternalLabel("provide", getInstruction(0)),
        )
        PrefetchWay.IDS -> {
            val push = pushOf(this)!!
            val key = (getInstruction(push) as FiveRegisterInstruction).registerD
            addInstructions(
                push,
                """
                    invoke-static { v$key }, $PREFETCHED_ID
                    move-result-object v$key
                """,
            )
        }
    }
}

/**
 * Hooks the RelayPrefetcher module's three ways in. Answers what couldn't be hooked, one line
 * each, for the patch to warn about: a build without one still filters the answers that pass the
 * response hooks.
 */
internal fun BytecodePatchContext.holdBackPrefetchedHomes(): List<String> {
    val module = classDefByOrNull(RELAY_PREFETCHER)
        ?: return listOf("this build has no $RELAY_PREFETCHER")
    val refused = mutableListOf<String>()
    val mutable = mutableClassDefBy(RELAY_PREFETCHER)
    for (way in PrefetchWay.entries) {
        val method = prefetchWay(module.methods, way)
        val refusal = if (method == null) "found no one $way method" else prefetchRefusal(method, way)
        if (refusal != null) {
            refused += refusal
            continue
        }
        mutable.findMutableMethodOf(method!!).holdBack(way)
    }
    return refused
}
