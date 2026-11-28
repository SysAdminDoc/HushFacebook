/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.search.profile

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.RegisterLiveness
import app.morphe.util.executeBytecode
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val PATCH = "Search inside profiles"

/** The profile screen, which a Page in the new Pages experience opens too. */
internal const val PROFILE_SCREEN_TYPE = "Lcom/facebook/timeline/fragment/ProfileFragment;"

internal const val QUERY_TYPE = "Lcom/facebook/search/api/GraphSearchQuery;"
internal const val PROFILE_MODIFIER_TYPE = "Lcom/facebook/search/api/GraphSearchQueryProfileModifier;"
internal const val TAB_MODIFIER_TYPE = "Lcom/facebook/search/api/GraphSearchQueryTabModifier;"
internal const val RELATIONSHIP_TYPE = "Lcom/facebook/timeline/api/RelationshipType;"
internal const val IMMUTABLE_MAP_TYPE = "Lcom/google/common/collect/ImmutableMap;"
internal const val STRING = "Ljava/lang/String;"
private const val OBJECT = "Ljava/lang/Object;"

internal const val PROFILE_SEARCH_CLASS = "$EXTENSION_PACKAGE/search/ProfileSearch;"
internal const val QUERY = "$PROFILE_SEARCH_CLASS->query($OBJECT)$OBJECT"

/** The extension's readers the patch fills in: the screen's profile details, and the profile's name. */
internal const val DETAILS_READER = "profileDetails"
internal const val NAME_READER = "profileName"

/** The argument the profile screen reads the profile's name from when it's opened. */
internal const val USER_NAME_KEY = "model_bundle_user_name"

/** The kept field of the profile details that holds the profile's id. */
internal const val PROFILE_ID = "profileId"

/**
 * Search inside profiles (#622).
 *
 * The search button in a profile's title bar (and a Page's, which opens the same screen) asks the
 * screen which search to open: `ProfileFragment` is a GraphSearchQueryProvider, and its
 * `getGraphSearchQuery()` answers GraphSearchQuery's static empty query, so Facebook opens search
 * across everything. Nothing else decides it; there's no flag on that path. Facebook's own
 * profile-scoped search exists behind a profile Search button the server sends to some profiles,
 * and that button builds a USER-scoped GraphSearchQuery with the profile's id and name, a PROFILE
 * modifier (GraphSearchQueryProfileModifier) and a SCOPED_TAB modifier, which is what picks the
 * profile's own search screen and its "Search <name>'s posts" box.
 *
 * The patch has `getGraphSearchQuery()` ask the extension first. With the switch on, it answers
 * that same scoped query for the profile on screen, built by reflection on the kept class names,
 * and with it off, or for nothing to answer, it answers null and Facebook's own code runs. The
 * extension reads the screen's profile details (the field whose value the screen reads `profileId`
 * from) and the profile's name (the String field the screen stores the `model_bundle_user_name`
 * argument in) through two readers this patch fills. The shapes the extension's reflection takes are
 * checked here, so a Facebook update that moves them fails at patch time.
 */
@Suppress("unused")
val profileSearchPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Search inside profiles",
    description = "Makes the search button at the top of a profile or Page search only that profile or Page, so " +
        "you can find its older posts without scrolling. Starts off. Turn it on in Hushfacebook settings > Search.",
) {
    category("Navigation")
    dependsOn(settingsPatch, facebookExtensionPatch)
    compatibleWith(*AppCompatibilities.facebook())

    executeBytecode {
        requireStatusMethod("searchInsideProfiles")
        requireScopedSearchShapes()
        val screen = classDefByOrNull(PROFILE_SCREEN_TYPE)
            ?: throw PatchException("$PATCH: this build has no $PROFILE_SCREEN_TYPE")
        if (screen.methods.none(::isQueryProvider)) {
            throw PatchException("$PATCH: $PROFILE_SCREEN_TYPE no longer answers getGraphSearchQuery()")
        }
        val name = nameFields(screen).singleOrNull() ?: throw PatchException(
            "$PATCH: expected one field of $PROFILE_SCREEN_TYPE to keep '$USER_NAME_KEY', found ${nameFields(screen)}",
        )
        val details = detailsFields(screen).singleOrNull() ?: throw PatchException(
            "$PATCH: expected one field of $PROFILE_SCREEN_TYPE to hold the $PROFILE_ID, found ${detailsFields(screen)}",
        )
        mutableClassDefBy(PROFILE_SCREEN_TYPE).methods.single(::isQueryProvider).askExtensionFirst()
        val extension = mutableClassDefBy(PROFILE_SEARCH_CLASS)
        extension.reader(DETAILS_READER).fillRead(details)
        extension.reader(NAME_READER).fillRead(name)
        enableStatus("searchInsideProfiles")
    }
}

/**
 * The screen asks the extension first and returns the query it answers, cast to a query; null goes
 * on to Facebook's own answer. The answer lands in a register nothing reads before writing at the
 * start, `this` itself in 588's one-register method, which reads nothing before it writes.
 */
internal fun MutableMethod.askExtensionFirst() {
    val registers = implementation!!.registerCount
    val self = registers - 1
    val live = RegisterLiveness.of(this).liveInto(0)
    val answer = (0 until minOf(registers, 256)).firstOrNull { it !in live }
        ?: throw PatchException("$PATCH: $definingClass->$name has no register free at its start")
    addInstructionsWithLabels(
        0,
        """
            invoke-static/range { v$self .. v$self }, $QUERY
            move-result-object v$answer
            if-eqz v$answer, :facebook
            check-cast v$answer, $QUERY_TYPE
            return-object v$answer
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/** The extension's static `(Object)` reader named [name], which the patch fills in. */
internal fun MutableClass.reader(name: String): MutableMethod =
    methods.singleOrNull { isReader(it, name) } ?: throw PatchException("$PATCH: $type has no static $name(Object)")

/** The reader answers its parameter's [field], the parameter cast to the profile screen. */
internal fun MutableMethod.fillRead(field: FieldReference) {
    addInstructions(
        0,
        """
            check-cast p0, $PROFILE_SCREEN_TYPE
            iget-object p0, p0, $field
            return-object p0
        """,
    )
}

/** The screen's `getGraphSearchQuery()`, the instance method with a body that answers a GraphSearchQuery. */
internal fun isQueryProvider(method: Method): Boolean =
    method.name == "getGraphSearchQuery" && method.parameterTypes.isEmpty() && method.returnType == QUERY_TYPE &&
        !AccessFlags.STATIC.isSet(method.accessFlags) && method.implementation != null

/** GraphSearchQuery's `(?, scope, ImmutableMap modifiers, String query, String id, String name, boolean)` constructor. */
internal fun isScopedQueryConstructor(method: Method): Boolean {
    val types = method.parameterTypes.map { it.toString() }
    return method.name == "<init>" && types.size == 7 && types[2] == IMMUTABLE_MAP_TYPE &&
        types.subList(3, 6).all { it == STRING } && types[6] == "Z" && types[1].startsWith("L")
}

/** The search scope enum, an Enum that names a USER constant. */
internal fun isScopeEnum(classDef: ClassDef): Boolean =
    classDef.superclass == "Ljava/lang/Enum;" && classDef.methods.any { it.name == "<clinit>" && holdsString(it, "USER") }

/** The profile modifier's `(RelationshipType, eight Strings, four booleans)` constructor. */
internal fun isProfileModifierConstructor(method: Method): Boolean =
    method.name == "<init>" &&
        method.parameterTypes.map { it.toString() } == listOf(RELATIONSHIP_TYPE) + List(8) { STRING } + List(4) { "Z" }

/** The tab modifier's `(boolean, boolean)` constructor. */
internal fun isTabModifierConstructor(method: Method): Boolean =
    method.name == "<init>" && method.parameterTypes.map { it.toString() } == listOf("Z", "Z")

/** ImmutableMap's static `of(k1, v1, k2, v2)`. */
internal fun isTwoEntryMapFactory(method: Method): Boolean =
    method.name == "of" && AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == IMMUTABLE_MAP_TYPE &&
        method.parameterTypes.map { it.toString() } == List(4) { OBJECT }

/**
 * Refuses a build whose search classes no longer have the shapes the extension builds a scoped
 * query with: the query's constructor and the scope enum it takes, the PROFILE and SCOPED_TAB keys
 * the query keeps its modifiers under, both modifiers' constructors, the relationship constants and
 * ImmutableMap's two-entry factory.
 */
internal fun BytecodePatchContext.requireScopedSearchShapes() {
    fun kept(type: String) = classDefByOrNull(type) ?: throw PatchException("$PATCH: this build has no $type")
    val query = kept(QUERY_TYPE)
    val constructor = query.methods.singleOrNull(::isScopedQueryConstructor) ?: throw PatchException(
        "$PATCH: $QUERY_TYPE has no single (?, scope, ImmutableMap, String, String, String, boolean) constructor",
    )
    for (key in listOf("PROFILE", "SCOPED_TAB")) {
        if (query.methods.none { holdsString(it, key) }) {
            throw PatchException("$PATCH: $QUERY_TYPE no longer keeps a modifier under $key")
        }
    }
    if (!isScopeEnum(kept(constructor.parameterTypes[1].toString()))) {
        throw PatchException("$PATCH: the scope ${constructor.parameterTypes[1]} of $QUERY_TYPE has no USER constant")
    }
    if (kept(PROFILE_MODIFIER_TYPE).methods.none(::isProfileModifierConstructor)) {
        throw PatchException("$PATCH: $PROFILE_MODIFIER_TYPE has no (RelationshipType, 8 Strings, 4 booleans) constructor")
    }
    if (kept(TAB_MODIFIER_TYPE).methods.none(::isTabModifierConstructor)) {
        throw PatchException("$PATCH: $TAB_MODIFIER_TYPE has no (boolean, boolean) constructor")
    }
    val relationship = kept(RELATIONSHIP_TYPE)
    for (constant in listOf("SELF", "UNKNOWN_RELATIONSHIP")) {
        if (relationship.methods.none { it.name == "<clinit>" && holdsString(it, constant) }) {
            throw PatchException("$PATCH: $RELATIONSHIP_TYPE has no $constant")
        }
    }
    if (kept(IMMUTABLE_MAP_TYPE).methods.none(::isTwoEntryMapFactory)) {
        throw PatchException("$PATCH: $IMMUTABLE_MAP_TYPE has no static of(k1, v1, k2, v2)")
    }
}

/**
 * The String fields of [screen] it stores its `model_bundle_user_name` argument in: the string
 * loaded, `Bundle.getString` called within a few instructions, its result moved out and put in a
 * field of the screen's own.
 */
internal fun nameFields(screen: ClassDef): List<FieldReference> {
    val found = linkedMapOf<String, FieldReference>()
    for (method in screen.methods) {
        val code = method.implementation?.instructions?.toList() ?: continue
        for (at in code.indices) {
            if ((code[at] as? ReferenceInstruction)?.reference.let { it as? StringReference }?.string != USER_NAME_KEY) continue
            val call = (at + 1..minOf(at + 6, code.size - 1)).firstOrNull { isGetString(code[it]) } ?: continue
            val result = code.getOrNull(call + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } ?: continue
            val register = (result as OneRegisterInstruction).registerA
            val put = (call + 2..minOf(call + 4, code.size - 1)).map { code[it] }.firstOrNull {
                it.opcode == Opcode.IPUT_OBJECT && (it as TwoRegisterInstruction).registerA == register
            } ?: continue
            val field = (put as ReferenceInstruction).reference as FieldReference
            if (field.definingClass == screen.type && field.type == STRING) found[field.toString()] = field
        }
    }
    return found.values.toList()
}

private fun isGetString(instruction: Instruction): Boolean {
    if (instruction.opcode != Opcode.INVOKE_VIRTUAL && instruction.opcode != Opcode.INVOKE_VIRTUAL_RANGE) return false
    val method = (instruction as ReferenceInstruction).reference as? MethodReference ?: return false
    return method.name == "getString" && method.returnType == STRING &&
        method.parameterTypes.map { it.toString() } == listOf(STRING)
}

/**
 * The fields of [screen] holding its profile details: read from the screen, then, within a few
 * instructions, the value read has its kept `profileId` String read.
 */
internal fun detailsFields(screen: ClassDef): List<FieldReference> {
    val found = linkedMapOf<String, FieldReference>()
    for (method in screen.methods) {
        val code = method.implementation?.instructions?.toList() ?: continue
        for (at in code.indices) {
            val read = code[at]
            if (read.opcode != Opcode.IGET_OBJECT) continue
            val field = (read as ReferenceInstruction).reference as FieldReference
            if (field.definingClass != screen.type) continue
            val holder = (read as TwoRegisterInstruction).registerA
            val readsId = (at + 1..minOf(at + 3, code.size - 1)).map { code[it] }.any {
                it.opcode == Opcode.IGET_OBJECT && (it as TwoRegisterInstruction).registerB == holder &&
                    ((it as ReferenceInstruction).reference as FieldReference).let { id -> id.name == PROFILE_ID && id.type == STRING }
            }
            if (readsId) found[field.toString()] = field
        }
    }
    return found.values.toList()
}

/** The extension's static `(Object)` reader named [name]. */
internal fun isReader(method: Method, name: String): Boolean =
    method.name == name && AccessFlags.STATIC.isSet(method.accessFlags) &&
        method.parameterTypes.map { it.toString() } == listOf(OBJECT)
