/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite.coexist

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.decode
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import app.morphe.patcher.patch.stringOption
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.coexist.CLONE_LABEL
import app.morphe.patches.facebook.coexist.CLONE_PACKAGE_OPTION
import app.morphe.patches.facebook.coexist.CONTENT
import app.morphe.patches.facebook.coexist.CloneOf
import app.morphe.patches.facebook.coexist.EXTENSION_ROOT
import app.morphe.patches.facebook.coexist.SHARED_LITERALS
import app.morphe.patches.facebook.coexist.isCloneLabel
import app.morphe.patches.facebook.coexist.isClonePackage
import app.morphe.patches.facebook.coexist.loadedString
import app.morphe.patches.facebook.coexist.ownAuthorities
import app.morphe.patches.facebook.coexist.ownAuthority
import app.morphe.patches.facebook.coexist.ownPackageCallLoads
import app.morphe.patches.facebook.coexist.ownPackageNameAnswers
import app.morphe.patches.facebook.coexist.preferencesNameLoads
import app.morphe.patches.facebook.coexist.putAppName
import app.morphe.patches.facebook.coexist.remoteViewsPackageLoads
import app.morphe.patches.facebook.coexist.renameForClone
import app.morphe.patches.facebook.coexist.renameSharedPermissions
import app.morphe.patches.facebook.coexist.renamed
import app.morphe.patches.facebook.layout.theme.branchTargets
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebooklite.liteExtensionPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.executeResources
import app.morphe.util.finalizeResources
import app.morphe.util.readOnly
import app.morphe.util.readsAfter
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction

/*
 * A second Facebook Lite under another package name (D#55), the way Clone install under another
 * package name makes a second Facebook (#417), for a phone where Lite came preinstalled or where
 * someone wants two accounts open. The manifest moves under the new name once every other patch
 * has run, with the same rename Facebook's clone uses, after Meta's two shared permissions move to
 * this project's names: the Lite Meta signed declares both too, and Android lets one key own a name.
 *
 * The code half is done here, at patch time, not by the extension at run time as Facebook's is:
 * the new name is known when this patch executes, and nothing else renames Lite. Each literal that
 * means Lite itself is rewritten to the clone's name:
 * - each of Lite's own provider authorities, bare or in a content:// address (the push dedup
 *   provider Lite clears at start, the identity and install referrer providers it registers);
 * - Lite's package name where it only names this app to Android (setPackage on the intents for its
 *   own receivers, its own application info, RemoteViews, Firebase's launch intent and resource
 *   lookups) or a getPackageName() override answers it, the places Facebook's clone found;
 * - Lite's package name where it only names a preferences file Lite opens (#798). Lite keeps its
 *   device ID in a file it opens by "com.facebook.lite", while chat login and Lite's settings store
 *   open the file named after the running app. In Lite that's one file, and in the copy it has to
 *   be one too, or chat login reads no device ID and Messages never loads. Right before the copy
 *   opens it, the extension moves over once what a copy patched before this kept under Lite's name;
 * - Meta's shared FB_APP_COMMUNICATION permission, renamed as the manifest's is.
 * Lite's name stays where it means the Lite app rather than the running one: Meta's tables of its
 * apps, its push service's map and the stores it checks itself against.
 */

internal const val LITE_CLONE_PATCH_NAME = "Clone install in Lite"
internal const val LITE_CLONE_DEFAULT_PACKAGE = "com.facebook.lite.hush"
internal const val LITE_CLONE_DEFAULT_LABEL = "Lite Clone"

private const val LITE = AppCompatibilities.FACEBOOK_LITE_PACKAGE
private const val LITE_STRINGS = "res/values/strings.xml"

internal val LITE_CLONE = CloneOf(LITE, "Facebook Lite", LITE_CLONE_PATCH_NAME)

private fun fail(detail: String): Nothing =
    throw PatchException("$LITE_CLONE_PATCH_NAME: $detail. Start with an unmodified supported APK.")

/** [authority], one of Lite's own, bare or in a content:// address, moved under [clone]. */
internal fun String.movedUnder(clone: String): String {
    val start = if (startsWith(CONTENT)) CONTENT.length else 0
    require(startsWith("$LITE.", start)) { "$this isn't under $LITE" }
    return substring(0, start) + clone + substring(start + LITE.length)
}

/** What the code half rewrote, for the tests and the patch log. */
internal data class LiteCloneCode(val authorities: Int, val packageNames: Int, val permissions: Int, val preferenceFiles: Int)

/** The extension's half of the device ID file's move (#798). */
internal const val LITE_CLONE_PREFERENCES = "Lapp/morphe/extension/facebooklite/coexist/LiteClonePreferences;"
private const val MOVE_ONCE = "$LITE_CLONE_PREFERENCES->moveOnce(Landroid/content/Context;)V"

/**
 * Each preferences file [this] opens by Lite's own name ([preferencesNameLoads]), as the index of
 * the name's load and of the getSharedPreferences call it goes to. A call something jumps to is
 * left out, since the jump would pass the move put in front of it.
 */
internal fun Method.litePreferencesFiles(): Map<Int, Int> {
    val loads = preferencesNameLoads(LITE)
    if (loads.isEmpty()) return emptyMap()
    val code = implementation!!.instructions.toList()
    val targets = branchTargets(code)
    return loads.mapNotNull { at ->
        val call = readsAfter(at, (code[at] as OneRegisterInstruction).registerA).singleOrNull() ?: return@mapNotNull null
        (at to call).takeIf { call !in targets }
    }.toMap()
}

/**
 * Where [this] loads a literal that means Lite itself, and the clone's name for it: each of Lite's
 * own [authorities], Lite's package name where only this app can be meant, and a shared permission.
 */
internal fun Method.liteCloneLoads(authorities: Set<String>, clone: String): Map<Int, String> {
    val code = implementation?.instructions?.toList() ?: return emptyMap()
    val loads = sortedMapOf<Int, String>()
    code.forEachIndexed { at, instruction ->
        val literal = instruction.loadedString() ?: return@forEachIndexed
        when {
            literal.ownAuthority(authorities) != null -> loads[at] = literal.movedUnder(clone)
            literal in SHARED_LITERALS -> loads[at] = renamed(literal)
        }
    }
    (remoteViewsPackageLoads(LITE) + ownPackageCallLoads(LITE) + ownPackageNameAnswers(LITE) + litePreferencesFiles().keys)
        .forEach { loads[it] = clone }
    return loads
}

/**
 * Rewrites each load in [loads] to load its new value into the same register, with the same opcode.
 * Answers what it rewrote, by what the old literal was, counting the loads in [preferenceFiles]
 * apart.
 */
private fun MutableMethod.reload(loads: Map<Int, String>, preferenceFiles: Set<Int>): LiteCloneCode {
    var counted = LiteCloneCode(0, 0, 0, 0)
    loads.forEach { (at, value) ->
        val load = implementation!!.instructions[at]
        val register = (load as OneRegisterInstruction).registerA
        if (register > 255) fail("$definingClass->$name loads one of Lite's names into v$register")
        val literal = load.loadedString()
        counted = when {
            literal == LITE && at in preferenceFiles -> counted.copy(preferenceFiles = counted.preferenceFiles + 1)
            literal == LITE -> counted.copy(packageNames = counted.packageNames + 1)
            literal in SHARED_LITERALS -> counted.copy(permissions = counted.permissions + 1)
            else -> counted.copy(authorities = counted.authorities + 1)
        }
        val opcode = if (load.opcode == Opcode.CONST_STRING_JUMBO) "const-string/jumbo" else "const-string"
        replaceInstruction(at, "$opcode v$register, \"$value\"")
    }
    return counted
}

/**
 * Puts the extension's move ([MOVE_ONCE]) right in front of the getSharedPreferences call at
 * [call], with the context the call opens the file from.
 */
private fun MutableMethod.moveBefore(call: Int) {
    val context = when (val opens = getInstruction(call)) {
        is FiveRegisterInstruction -> opens.registerC
        is RegisterRangeInstruction -> opens.startRegister
        else -> fail("$definingClass->$name opens a preferences file in a way this patch doesn't know")
    }
    addInstruction(call, "invoke-static/range { v$context .. v$context }, $MOVE_ONCE")
}

private operator fun LiteCloneCode.plus(other: LiteCloneCode) = LiteCloneCode(
    authorities + other.authorities, packageNames + other.packageNames, permissions + other.permissions,
    preferenceFiles + other.preferenceFiles,
)

/**
 * Rewrites every literal of Lite's code that means Lite itself ([liteCloneLoads]) to the clone's
 * name. The classes are found through the patcher's string index, and the extension is left alone.
 */
internal fun rewriteLiteNames(authorities: Set<String>, clone: String): LiteCloneCode {
    val owners = (
        listOf("$LITE.", "$CONTENT$LITE.").flatMap { classDefByStrings(it, StringComparisonType.STARTS_WITH) } +
            classDefByStrings(LITE, StringComparisonType.EQUALS) +
            SHARED_LITERALS.flatMap { classDefByStrings(it, StringComparisonType.EQUALS) }
        )
        .filterNot { it.type.startsWith(EXTENSION_ROOT) }
        .filter { owner -> owner.methods.any { it.liteCloneLoads(authorities, clone).isNotEmpty() } }
        .map { it.type }
        .distinct()
    var counted = LiteCloneCode(0, 0, 0, 0)
    for (type in owners) {
        for (method in mutableClassDefBy(type).methods.filter { it.readOnly().liteCloneLoads(authorities, clone).isNotEmpty() }) {
            // Found before the reload, which takes Lite's name out of the file's load.
            val preferenceFiles = method.litePreferencesFiles()
            counted += method.reload(method.liteCloneLoads(authorities, clone), preferenceFiles.keys)
            preferenceFiles.values.sortedDescending().forEach { method.moveBefore(it) }
        }
    }
    return counted
}

private class LiteCloneRequest(val packageName: String, val label: String)

private var liteCloneRequest: LiteCloneRequest? = null

/** Lite's own provider authorities, read before anything moves them. */
private var liteAuthorities: Set<String> = emptySet()

internal val liteCloneResources = patch {
    executeResources {
        liteCloneRequest = null
        liteAuthorities = document("AndroidManifest.xml").use { it.ownAuthorities(LITE) }
    }
    // After every other patch has run, so nothing adds a provider or permission under Lite's name later.
    finalizeResources {
        val request = liteCloneRequest ?: return@finalizeResources
        liteCloneRequest = null
        if (!resourceFile(LITE_STRINGS, false).exists()) decode(LITE_STRINGS)
        if (!resourceFile(LITE_STRINGS, false).exists()) fail("Lite has no $LITE_STRINGS to hold the app name")
        val renamed = document("AndroidManifest.xml").use { manifest ->
            try {
                manifest.renameSharedPermissions()
            } catch (refused: PatchException) {
                fail(refused.message.orEmpty().substringAfter(": "))
            }
            manifest.renameForClone(request.packageName, request.label, LITE_CLONE)
        }
        document(LITE_STRINGS).use { it.putAppName(request.label, CLONE_LABEL) }
        patchLog.info(
            "$LITE_CLONE_PATCH_NAME: installs as ${request.packageName}, called \"${request.label}\". Moved " +
                "${renamed.permissions.size} permissions, ${renamed.authorities.size} provider authorities, " +
                "${renamed.affinities} task affinities and ${renamed.pushCategories} push categories.",
        )
    }
}

@Suppress("unused")
val liteCloneInstallPatch = patch(
    name = "Clone install in Lite",
    description = "Installs a second copy of Facebook Lite beside the first under its own package name and app " +
        "name. Lite's Hushfacebook settings open in the copy the same way. It isn't selected by default because " +
        "push notifications may not reach the copy, and you only need it for a second Lite. Turn on Expert mode " +
        "in Manager to pick it. Works as soon as you patch it in, with no switch.",
    default = false,
) {
    category("Fixes")
    dependsOn(liteExtensionPatch, liteCloneResources)
    compatibleWith(*AppCompatibilities.facebookLite())

    // Morphe Manager marks an install as a clone only when a selected patch has an option keyed
    // exactly "packageName", as Facebook's clone explains (#474).
    val packageName by stringOption(
        key = CLONE_PACKAGE_OPTION,
        default = LITE_CLONE_DEFAULT_PACKAGE,
        title = "Package name",
        description = "The copy's unique app ID, like com.facebook.lite.hush. Use words joined by dots, each " +
            "starting with a letter. It can't match Facebook Lite or another Meta app.",
        required = true,
    ) { isClonePackage(it) }

    val appLabel by stringOption(
        key = "cloneAppName",
        default = LITE_CLONE_DEFAULT_LABEL,
        title = "App name",
        description = "The name shown under the copy's home screen icon. Up to 40 characters, starting with a letter or number.",
        required = true,
    ) { isCloneLabel(it) }

    execute {
        val target = packageName?.takeIf(::isClonePackage) ?: fail("$packageName can't be used as a package name")
        val label = appLabel?.takeIf(::isCloneLabel) ?: fail("\"$appLabel\" can't be used as an app name")
        val code = rewriteLiteNames(liteAuthorities, target)
        if (code.authorities == 0) {
            patchLog.warning(
                "$LITE_CLONE_PATCH_NAME: found none of Lite's own provider names in its code, so the copy may " +
                    "reach the Lite it was cloned from.",
            )
        }
        patchLog.info(
            "$LITE_CLONE_PATCH_NAME: ${code.authorities} provider names, ${code.packageNames} package names, " +
                "${code.preferenceFiles} preference file names and ${code.permissions} shared permission names in " +
                "Lite's code now name the copy.",
        )
        liteCloneRequest = LiteCloneRequest(target, label)
    }
}
