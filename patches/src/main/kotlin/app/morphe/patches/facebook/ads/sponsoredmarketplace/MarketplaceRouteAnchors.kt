/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.ads.sponsoredmarketplace

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.media.buffer.jumpTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.parameterRegister
import app.morphe.util.findMutableMethodOf
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * Where React Native asks Facebook to open a page by its address, on 591 (#805).
 *
 * Facebook's navigation module for React Native (kept, by its own name) has two React methods that
 * take an address. openURL is handed it as its String. navigate is handed a kind and a map, and
 * the kinds that open an address ("SearchURL", which Marketplace's search uses, and "URL") read it
 * from the map's "url" entry. Both builds of 591 have the same shape.
 *
 * The address goes to the extension, and its answer takes the address's register: a Marketplace
 * search with the filters Remember Marketplace filters puts back, or the same address. Nothing else
 * in either method changes.
 */
internal const val REACT_NAVIGATION = "Lcom/facebook/fbreact/fb4a/navigation/FbReactNavigationJavaModule;"

/** Kept names, as React Native calls them, and the entry of navigate's map that holds an address. */
internal const val OPEN_URL = "openURL"
internal const val NAVIGATE = "navigate"
internal const val ADDRESS_KEY = "url"

internal const val FILTER_MEMORY = "$EXTENSION_PACKAGE/ads/MarketplaceFilterMemory;"
internal const val ROUTE_OPENED = "$FILTER_MEMORY->routeOpened(Ljava/lang/String;)Ljava/lang/String;"

/** The extension's answer to whether every address comes through [ROUTE_OPENED]. */
internal const val ADDRESSES_IN_BUILD = "inBuild"

/** The method of [methods] named [name] that takes [parameters], answers nothing and has a body. */
private fun navigationMethod(methods: Iterable<Method>, name: String, parameters: List<String>): Method? = methods.singleOrNull {
    it.name == name && it.returnType == "V" && it.implementation != null &&
        it.parameterTypes.map(CharSequence::toString) == parameters
}

internal fun openUrl(methods: Iterable<Method>): Method? = navigationMethod(methods, OPEN_URL, listOf("D", STRING))

internal fun navigate(methods: Iterable<Method>): Method? =
    navigationMethod(methods, NAVIGATE, listOf("D", STRING, READABLE_MAP))

/** Whether [instruction] loads [text] into [register]. */
private fun loadsText(instruction: Instruction, text: String, register: Int) =
    (instruction.opcode == Opcode.CONST_STRING || instruction.opcode == Opcode.CONST_STRING_JUMBO) &&
        ((instruction as ReferenceInstruction).reference as StringReference).string == text &&
        (instruction as OneRegisterInstruction).registerA == register

/**
 * Where [method] has an address it read from its map: each move-result right after a
 * `getString("url")` whose key is loaded right before it, in order.
 */
internal fun addressReads(method: Method): List<Int> {
    val body = method.implementation?.instructions?.toList().orEmpty()
    return body.indices.filter { at ->
        val call = if (at < 2) null else getStringCall(body[at - 1])
        call != null && body[at].opcode == Opcode.MOVE_RESULT_OBJECT && loadsText(body[at - 2], ADDRESS_KEY, call.second)
    }
}

/** At [index], the address in [register] goes to the extension and its answer takes its place. */
private fun MutableMethod.askAboutTheAddress(index: Int, register: String) = addInstructions(
    index,
    """
        invoke-static/range { $register .. $register }, $ROUTE_OPENED
        move-result-object $register
    """,
)

/** Right after each of [reads], the extension is asked about the address. */
internal fun MutableMethod.askAboutOpenedAddresses(reads: List<Int>) {
    for (at in reads.sortedDescending()) {
        askAboutTheAddress(at + 1, "v${(getInstruction(at) as OneRegisterInstruction).registerA}")
    }
}

/**
 * Asks the extension about each address React Native opens, and tells it so once every one of them
 * goes through it. Answers what couldn't be hooked, one line each.
 */
internal fun askAboutSearchRoutes(): List<String> {
    val module = classDefByOrNull(REACT_NAVIGATION) ?: return listOf("this build has no $REACT_NAVIGATION")
    val refused = mutableListOf<String>()
    val mutable = mutableClassDefBy(REACT_NAVIGATION)

    val opens = openUrl(module.methods)
    if (opens == null) {
        refused += "found no one $OPEN_URL that takes an address"
    } else {
        mutable.findMutableMethodOf(opens).askAboutTheAddress(0, opens.parameterRegister(1))
    }

    val navigates = navigate(module.methods)
    val reads = navigates?.let(::addressReads).orEmpty()
    when {
        navigates == null -> refused += "found no one $NAVIGATE that takes a map"
        reads.isEmpty() -> refused += "$NAVIGATE reads no \"$ADDRESS_KEY\" from its map"
        // A branch onto the instruction after a read would bring another value in its register.
        reads.any { it + 1 in jumpTargets(navigates) } -> refused += "$NAVIGATE branches onto the use of its \"$ADDRESS_KEY\""
        else -> mutable.findMutableMethodOf(navigates).askAboutOpenedAddresses(reads)
    }
    if (refused.isEmpty()) mutableClassDefBy(FILTER_MEMORY).methods.single { it.name == ADDRESSES_IN_BUILD }.returnEarly(true)
    return refused
}
