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

/**
 * Hooks the storage reader's key read. Answers what couldn't be hooked, one line, for the patch to
 * warn about: a build without it still empties every home answer that passes the response hooks.
 */
internal fun BytecodePatchContext.forgetSavedHomes(): List<String> {
    val module = classDefByOrNull(ASYNC_STORAGE) ?: return listOf("this build has no $ASYNC_STORAGE")
    val get = multiGet(module) ?: return listOf("found no one multiGet in $ASYNC_STORAGE")
    val type = storageReader(get) ?: return listOf("$ASYNC_STORAGE's multiGet hands its keys to no one reader")
    val reader = classDefByOrNull(type) ?: return listOf("this build has no $type")
    val run = readerRun(reader) ?: return listOf("$type has no one run()")
    askedKeyRefusal(run)?.let { return listOf(it) }
    mutableClassDefBy(type).findMutableMethodOf(run).askAboutStoredKey()
    return emptyList()
}
