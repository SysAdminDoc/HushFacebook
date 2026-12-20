/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.refresh

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.isStringTable
import app.morphe.patches.facebook.feed.methodsNaming
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/** What Facebook posts once your own profile picture changed or synced, right after telling every listener. */
internal const val PICTURE_CHANGED = "profileEditProfilePictureDidChange"

/** Facebook's profile and Page screen, a kept name. */
internal const val PROFILE_FRAGMENT = "Lcom/facebook/timeline/fragment/ProfileFragment;"

/** How the viewer relates to a profile, a kept enum: SELF, FRIEND and the rest. */
internal const val RELATIONSHIP_TYPE = "Lcom/facebook/timeline/api/RelationshipType;"

private const val WEAK_REFERENCE = "Ljava/lang/ref/WeakReference;"
private const val REFERENCE_GET = "Ljava/lang/ref/Reference;->get()Ljava/lang/Object;"
private const val JAVA_STRING = "Ljava/lang/String;"
internal const val KEEP_PROFILE =
    "$EXTENSION_PACKAGE/feed/ReturnRefresh;->keepProfileOnPictureSync(Ljava/lang/Object;Ljava/lang/String;)Z"
private const val WHAT = "Block background-return feed refresh, Pages and profiles"

/** What a method Redex merged from several classes' picks its case with. */
private val MERGED_DISPATCH = setOf(Opcode.PACKED_SWITCH, Opcode.SPARSE_SWITCH, Opcode.INSTANCE_OF)

/**
 * The (String, String) void interface calls in [method]: how a picture change reaches its listeners,
 * each told the new picture and its id.
 */
internal fun pictureChangeCalls(method: Method): List<MethodReference> =
    method.implementation?.instructions?.toList().orEmpty()
        .filter { it.opcode == Opcode.INVOKE_INTERFACE || it.opcode == Opcode.INVOKE_INTERFACE_RANGE }
        .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
        .filter { it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf(JAVA_STRING, JAVA_STRING) }

/**
 * The (String, String) interface methods the methods loading [PICTURE_CHANGED] call, one of them
 * the listener each tells before it posts it. 588 has two such methods, the background picture sync
 * and the picture editor, both telling one interface. 589's Redex merged the editor's callback with
 * others into one switch, so an analytics event's (key, value) call shows up too, and the
 * implementer reading a profile screen picks the listener. Throws when nothing loads it or no
 * method calls one.
 */
internal fun pictureChangeListeners(broadcasters: List<Method>): List<MethodReference> {
    if (broadcasters.isEmpty()) throw PatchException("$WHAT: nothing loads \"$PICTURE_CHANGED\"")
    val calls = broadcasters.flatMap(::pictureChangeCalls).distinctBy { it.definingClass + "->" + it.name }
    if (calls.isEmpty()) throw PatchException(
        "$WHAT: the methods loading \"$PICTURE_CHANGED\" call no (String, String) interface method",
    )
    return calls
}

/** Whether [method], of a class implementing one of [candidates]' interfaces, implements that (String, String) method. */
internal fun implementsPictureChange(method: Method, interfaces: Collection<String>, candidates: List<MethodReference>): Boolean =
    method.returnType == "V" && method.parameterTypes.map(CharSequence::toString) == listOf(JAVA_STRING, JAVA_STRING) &&
        candidates.any { it.name == method.name && it.definingClass in interfaces }

/** ProfileFragment's static relationship getter, which reads the profile's context and answers SELF for your own. */
internal fun isRelationshipGetter(method: Method): Boolean =
    AccessFlags.STATIC.isSet(method.accessFlags) && method.definingClass == PROFILE_FRAGMENT &&
        method.returnType == RELATIONSHIP_TYPE &&
        method.parameterTypes.map(CharSequence::toString) == listOf(PROFILE_FRAGMENT)

/** Where a picture-change listener keeps the screen it reloads: its own [holder] field, and that object's [weak] reference. */
internal class ScreenReference(val holder: FieldReference, val weak: FieldReference)

/**
 * Where [method], a picture-change listener, reads the screen it reloads: a `Reference.get()` on a
 * WeakReference field of an object its own field holds, the result cast to one of [screenTypes],
 * the interfaces ProfileFragment implements. 588's ProfileFragment listener reads it twice, before
 * it asks the screen to update and before it reloads it, from the same fields. Null when [method]
 * reads no screen that way, or reads it from more than one place, and for a method Redex merged
 * from several classes' (a switch or an instance-of picks what runs), since a return at its start
 * would stop the others too.
 */
internal fun screenReference(method: Method, screenTypes: Set<String>): ScreenReference? {
    if (AccessFlags.STATIC.isSet(method.accessFlags)) return null
    val instructions = method.implementation?.instructions?.toList() ?: return null
    if (instructions.any { it.opcode in MERGED_DISPATCH }) return null
    val self = method.localRegisterCount()

    fun writerBefore(index: Int, register: Int): Int? {
        for (at in index - 1 downTo 0) {
            val instruction = instructions[at]
            if (instruction.opcode.setsRegister() && instruction is OneRegisterInstruction &&
                (instruction.registerA == register ||
                    (instruction.opcode.setsWideRegister() && instruction.registerA + 1 == register))
            ) return at
        }
        return null
    }

    fun fieldRead(index: Int?): FieldReference? {
        val read = instructions.getOrNull(index ?: return null) ?: return null
        if (read.opcode != Opcode.IGET_OBJECT) return null
        return (read as ReferenceInstruction).reference as FieldReference
    }

    val found = mutableSetOf<Pair<String, String>>()
    var reference: ScreenReference? = null
    for ((index, instruction) in instructions.withIndex()) {
        if (instruction.opcode != Opcode.INVOKE_VIRTUAL) continue
        if ((instruction as ReferenceInstruction).reference.toString() != REFERENCE_GET) continue
        val result = instructions.getOrNull(index + 1) as? OneRegisterInstruction ?: continue
        if (instructions[index + 1].opcode != Opcode.MOVE_RESULT_OBJECT) continue
        val cast = instructions.getOrNull(index + 2) ?: continue
        if (cast.opcode != Opcode.CHECK_CAST || (cast as OneRegisterInstruction).registerA != result.registerA) continue
        if (((cast as ReferenceInstruction).reference as TypeReference).type !in screenTypes) continue

        val weakAt = writerBefore(index, (instruction as FiveRegisterInstruction).registerC)
        val weak = fieldRead(weakAt) ?: return null
        if (weak.type != WEAK_REFERENCE) return null
        val holderAt = writerBefore(weakAt!!, (instructions[weakAt] as TwoRegisterInstruction).registerB)
        val holder = fieldRead(holderAt) ?: return null
        if ((instructions[holderAt!!] as TwoRegisterInstruction).registerB != self) return null
        if (holder.definingClass != method.definingClass || holder.type != weak.definingClass) return null
        found += holder.toString() to weak.toString()
        reference = ScreenReference(holder, weak)
    }
    return if (found.size == 1) reference else null
}

/**
 * Pages and profiles (#637): Facebook's background picture sync, which often runs a few seconds
 * after you leave for another app, tells every open profile screen that your picture changed, and
 * each reloads from its newest post. Asks the extension first thing in ProfileFragment's listener,
 * handing it the screen and the name of its relationship getter, and a yes returns with the screen
 * as it was. Every anchor is found before anything changes. Throws naming what differs.
 */
internal fun keepProfilesOnPictureSync() {
    val profile = classDefByOrNull(PROFILE_FRAGMENT) ?: throw PatchException("$WHAT: this build has no $PROFILE_FRAGMENT")
    val getters = profile.methods.filter(::isRelationshipGetter)
    val getter = getters.singleOrNull() ?: throw PatchException(
        "$WHAT: expected one static ProfileFragment(ProfileFragment) answering $RELATIONSHIP_TYPE, found ${getters.size}",
    )
    // 589 (arm64 707827137) outlines the name into a string table (`LX/0RYr;->A00`), which the
    // background sync (`LX/0ZqL;->run`) asks for it.
    val broadcasters = methodsNaming(PICTURE_CHANGED) { !isStringTable(it) }
    val candidates = pictureChangeListeners(broadcasters)
    val candidateTypes = candidates.map { it.definingClass }.toSet()
    val screenTypes = profile.interfaces.toSet()
    val listeners = mutableListOf<Pair<Method, ScreenReference>>()
    classDefForEach { classDef ->
        if (classDef.interfaces.none { it in candidateTypes }) return@classDefForEach
        for (method in classDef.methods) {
            if (!implementsPictureChange(method, classDef.interfaces, candidates)) continue
            screenReference(method, screenTypes)?.let { listeners += method to it }
        }
    }
    val (method, screen) = listeners.singleOrNull() ?: throw PatchException(
        "$WHAT: expected one implementer of ${candidates.map { it.definingClass + "->" + it.name }} to read a profile screen " +
            "from a weak reference, found ${listeners.map { it.first.definingClass }}",
    )
    mutableClassDefBy(method.definingClass).findMutableMethodOf(method).keepProfileFirst(screen, getter.name)
}

/**
 * Asks the extension first thing in the listener, with the screen it would reload and the name of
 * ProfileFragment's relationship getter, and a yes returns before anything changes. A missing
 * holder or reference goes on to Facebook's own code, as does a no. Uses v0 to v2, each for one
 * kind of value: at index 0 no local holds anything yet, and Facebook's code writes each before
 * it reads it.
 */
internal fun MutableMethod.keepProfileFirst(screen: ScreenReference, getter: String) {
    requireLocals(WHAT, 3)
    addInstructions(
        0,
        """
            iget-object v0, p0, ${screen.holder}
            if-eqz v0, :facebook
            iget-object v1, v0, ${screen.weak}
            if-eqz v1, :facebook
            invoke-virtual { v1 }, $REFERENCE_GET
            move-result-object v1
            const-string v0, "$getter"
            invoke-static { v1, v0 }, $KEEP_PROFILE
            move-result v2
            if-eqz v2, :facebook
            return-void
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}
