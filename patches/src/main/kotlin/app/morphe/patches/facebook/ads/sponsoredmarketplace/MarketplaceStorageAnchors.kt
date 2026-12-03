/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.ads.sponsoredmarketplace

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.media.buffer.jumpTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/*
 * Where React Native's storage reads the keys it's asked for, on 588 (#643, round 5).
 *
 * Facebook saves Marketplace's home in React Native's AsyncStorage (the RKStorage database's
 * catalystLocalStorage table) under keys named for the account, and on a fresh open Today's picks is
 * drawn from that copy within 3 s, before any answer comes in. The warmup reads it too, and sends
 * the client cache check (MarketplaceClientCacheInvalidationQuery) for the listings it holds. With
 * every answer emptied, the S22 still showed the six listings that check named.
 *
 * AsyncStorageModule, kept by its own name, hands each multiGet to a runnable (588 `LX/0AWa;`),
 * which the warmup's own reader (588 `LX/0Ba6;->EXn`) uses as well. Its run() reads each key it was
 * asked for with ReadableArray.getString into the arguments of a `key IN (...)` query, and answers
 * any key it found no row for as missing. Each of those keys passes through the extension first,
 * which answers a saved home's key with one nothing was saved under while Hide the Marketplace feed
 * is on.
 */
internal const val ASYNC_STORAGE = "Lcom/facebook/catalyst/modules/storage/AsyncStorageModule;"
internal const val CALLBACK = "Lcom/facebook/react/bridge/Callback;"
internal const val ARRAY_STRING = "$READABLE_ARRAY->getString(I)Ljava/lang/String;"
internal const val STORED_KEY =
    "$EXTENSION_PACKAGE/ads/MarketplaceAdFilter;->storedKey(Ljava/lang/String;)Ljava/lang/String;"

/** AsyncStorageModule's multiGet: its name, a ReadableArray and a Callback, nothing back, and a body. */
internal fun multiGet(module: ClassDef): Method? = module.methods.singleOrNull {
    it.name == "multiGet" && it.returnType == "V" && it.implementation != null &&
        it.parameterTypes.map(CharSequence::toString) == listOf(READABLE_ARRAY, CALLBACK)
}

/**
 * The runnable [multiGet] hands its keys to: the one type it makes whose constructor, called right
 * after, takes a Callback and a ReadableArray.
 */
internal fun storageReader(multiGet: Method): String? {
    val body = multiGet.implementation!!.instructions.toList()
    return body.indices.mapNotNull { at ->
        val made = body[at]
        if (made.opcode != Opcode.NEW_INSTANCE) return@mapNotNull null
        val type = ((made as ReferenceInstruction).reference as TypeReference).type
        val call = body.getOrNull(at + 1)
        val built = (call as? ReferenceInstruction)?.reference as? MethodReference
        val takes = built?.parameterTypes?.map(CharSequence::toString).orEmpty()
        type.takeIf {
            call?.opcode == Opcode.INVOKE_DIRECT && built?.definingClass == type && built.name == "<init>" &&
                CALLBACK in takes && READABLE_ARRAY in takes
        }
    }.distinct().singleOrNull()
}

/** The reader's run(): no parameters, nothing back, and a body. */
internal fun readerRun(reader: ClassDef): Method? = reader.methods.singleOrNull {
    it.name == "run" && it.returnType == "V" && it.parameterTypes.isEmpty() && it.implementation != null
}

/**
 * In [run], the one key read that goes into an array: a ReadableArray.getString, its
 * `move-result-object`, and an `aput-object` of that register, by the index of the `aput-object`.
 */
internal fun askedKey(run: Method): Int? {
    val body = run.implementation!!.instructions.toList()
    return body.indices.filter { at ->
        val read = body[at]
        val moved = body.getOrNull(at + 1)
        val stored = body.getOrNull(at + 2)
        read.opcode == Opcode.INVOKE_INTERFACE && (read as ReferenceInstruction).reference.toString() == ARRAY_STRING &&
            moved?.opcode == Opcode.MOVE_RESULT_OBJECT && stored?.opcode == Opcode.APUT_OBJECT &&
            (stored as OneRegisterInstruction).registerA == (moved as OneRegisterInstruction).registerA
    }.singleOrNull()?.let { it + 2 }
}

/** Why [run]'s key read can't take the hook, or null when it can. */
internal fun askedKeyRefusal(run: Method): String? {
    val stored = askedKey(run) ?: return "the storage reader's run() reads no one key into its query's arguments"
    // A branch onto the aput-object would pass over the hook in front of it.
    return if (stored in jumpTargets(run)) "the storage reader's run() branches onto its key's store" else null
}

/** Puts the key the extension answers in place of the one read, right before it's stored. */
internal fun MutableMethod.askAboutStoredKey() {
    val stored = askedKey(this)!!
    val key = (getInstruction(stored) as OneRegisterInstruction).registerA
    addInstructions(
        stored,
        """
            invoke-static/range { v$key .. v$key }, $STORED_KEY
            move-result-object v$key
        """,
    )
}

/*
 * The second store (read from 588, 2026-12-03, #643 round 5b). With one of Facebook's flags on, the
 * home's cache module (588 `LX/0AT7;`, behind the warmup) reads its keys from Marketplace's own
 * disk cache instead of AsyncStorage (588 `LX/0BPM;->EXn`, each key under "MarketplaceDiskCache:"),
 * and the home's JavaScript reads that store while it first draws, through PrimedStorageModule's
 * getItem, a name Facebook keeps. Both reach the store through its one getter (588 `LX/0BPW;->A01`,
 * an instance method taking the key), the one call getItem makes that takes a String and answers
 * one. First thing there, the key passes through the same extension method. On the S22 the six
 * listings Today's picks showed last time still came up with every AsyncStorage key held and every
 * answer emptied, so this is the copy that drew them.
 */
internal const val PRIMED_STORAGE = "Lcom/facebook/catalyst/modules/primedstorage/PrimedStorageModule;"

/** PrimedStorageModule's getItem: its name, a String in, a String back, and a body. */
internal fun primedGetItem(module: ClassDef): Method? = module.methods.singleOrNull {
    it.name == "getItem" && it.returnType == STRING && it.implementation != null &&
        it.parameterTypes.map(CharSequence::toString) == listOf(STRING)
}

/** The store [getItem] reads through: the one method outside the module it calls with a String for a String. */
internal fun primedStoreGetter(getItem: Method): MethodReference? =
    getItem.implementation!!.instructions
        .mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
        .filter {
            it.definingClass != PRIMED_STORAGE && it.returnType == STRING &&
                it.parameterTypes.map(CharSequence::toString) == listOf(STRING)
        }
        .distinctBy { it.toString() }
        .singleOrNull()

/** [getter]'s own method in [store], with a body. */
internal fun storeGetter(store: ClassDef, getter: MethodReference): Method? = store.methods.singleOrNull {
    it.name == getter.name && it.returnType == getter.returnType && it.implementation != null &&
        it.parameterTypes.map(CharSequence::toString) == getter.parameterTypes.map(CharSequence::toString)
}

/** Why the store's getter can't take the hook first thing, or null when it can. */
internal fun storeGetterRefusal(getter: Method): String? = when {
    AccessFlags.STATIC.isSet(getter.accessFlags) -> "the disk cache's getter is static, so its key isn't p1"
    // A branch back onto the start would pass the key through twice.
    0 in jumpTargets(getter) -> "the disk cache's getter branches back onto its start"
    else -> null
}

/** Puts the key the extension answers in place of the getter's own, first thing. */
internal fun MutableMethod.askAboutPrimedKey() {
    addInstructions(
        0,
        """
            invoke-static/range { p1 .. p1 }, $STORED_KEY
            move-result-object p1
        """,
    )
}

/**
 * Hooks both stores Facebook keeps the saved home in. Answers what couldn't be hooked, a line each,
 * for the patch to warn about: a build without them still empties every home answer that passes
 * the response hooks.
 */
internal fun BytecodePatchContext.forgetSavedHomes(): List<String> =
    listOfNotNull(holdAsyncStorageHomes(), holdPrimedHomes())

/** Hooks AsyncStorage's key read, or answers why it couldn't. */
internal fun BytecodePatchContext.holdAsyncStorageHomes(): String? {
    val module = classDefByOrNull(ASYNC_STORAGE) ?: return "this build has no $ASYNC_STORAGE"
    val get = multiGet(module) ?: return "found no one multiGet in $ASYNC_STORAGE"
    val type = storageReader(get) ?: return "$ASYNC_STORAGE's multiGet hands its keys to no one reader"
    val reader = classDefByOrNull(type) ?: return "this build has no $type"
    val run = readerRun(reader) ?: return "$type has no one run()"
    askedKeyRefusal(run)?.let { return it }
    mutableClassDefBy(type).findMutableMethodOf(run).askAboutStoredKey()
    return null
}

/** Hooks the disk cache's getter, or answers why it couldn't. */
internal fun BytecodePatchContext.holdPrimedHomes(): String? {
    val module = classDefByOrNull(PRIMED_STORAGE) ?: return "this build has no $PRIMED_STORAGE"
    val getItem = primedGetItem(module) ?: return "found no one getItem in $PRIMED_STORAGE"
    val getter = primedStoreGetter(getItem) ?: return "$PRIMED_STORAGE's getItem reads through no one store"
    val store = classDefByOrNull(getter.definingClass) ?: return "this build has no ${getter.definingClass}"
    val method = storeGetter(store, getter) ?: return "${getter.definingClass} has no $getter with a body"
    storeGetterRefusal(method)?.let { return it }
    mutableClassDefBy(store.type).findMutableMethodOf(method).askAboutPrimedKey()
    return null
}
