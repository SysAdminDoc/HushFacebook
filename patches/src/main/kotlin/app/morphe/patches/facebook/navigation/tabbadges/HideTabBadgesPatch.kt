/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.tabbadges

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.facebook.navigation.reelstabdot.FB_USER_SESSION
import app.morphe.patches.facebook.navigation.reelstabdot.jewelCountHookPatch
import app.morphe.patches.facebook.search.branchTarget
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

internal const val PATCH = "Hide tab badges"

internal const val TAB_BADGES = "Lapp/morphe/extension/facebook/navigation/TabBadges;"
internal const val ICON_COUNT = "$TAB_BADGES->iconCount(I)I"
internal const val SWITCHER_COUNT = "$TAB_BADGES->switcherCount(I)I"

/** The name the arrow by your name at the top of Menu, with its count, gives itself. */
internal const val PROFILE_SWITCHER = "ProfileSwitcherComponent"

/** What that arrow's count shows past nine. */
internal const val SWITCHER_CAP = "9+"

internal const val TRI_STATE = "Lcom/facebook/common/util/TriState;"

/** The name the launcher badge writer for every other launcher gives itself. */
internal const val GENERIC_BADGER = "GenericLauncherBadgesInterface"

/** What each launcher badge writer's getAnalyticsName() answers ends with. */
internal const val BADGER_SUFFIX = "LauncherBadgesInterface"

/**
 * The dot and count on the tabs you pick, and Facebook's count on its app icon, go.
 *
 * A tab's count comes from the tab bar's jewel controller, and the count hook Hide the Reels tab dot
 * shares ([jewelCountHookPatch]) answers 0 for every tab whose switch is on. The extension knows each
 * tab by the TabTag class Facebook keeps the name of.
 *
 * Facebook puts its own count on the launcher icon through one writer per launcher family: Generic
 * (the `BADGE_COUNT_UPDATE` broadcast), Samsung, Honor, HTC, Huawei, Motorola, Oppo, Sony,
 * Transsion, Vivo, Xiaomi and ZTE, each answering getAnalyticsName() with its own kept literal.
 * They share one interface, (FbUserSession, int) -> TriState plus that name (581 `LX/NY0;`), and
 * the badge updater hands each the count in turn. The extension goes first in every writer and
 * swaps the count for 0 when the icon switch is on, so the launcher gets a cleared badge.
 *
 * The arrow by your name at the top of Menu counts what's new on your other profiles and linked
 * accounts (#605, read from 588 on 2026-11-28). It's one Litho component naming itself
 * [PROFILE_SWITCHER] (`LX/0WAM;` in smali15), built with that count as its one int, which its render
 * caps at [SWITCHER_CAP]. The extension goes first in that constructor and hands back the count to
 * keep, 0 while the Menu tab's switch is on.
 * Notifications themselves, and the in-app Notifications list, aren't touched.
 */
@Suppress("unused")
val hideTabBadgesPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Hide tab badges",
    description = "Takes the dot and count off the tabs you pick, and Facebook's count off its app icon, so the " +
        "app nags you less. Notifications still arrive and still show in the Notifications tab. Starts off. Turn " +
        "on the ones you want in Hushfacebook settings > Tabs and navigation.",
) {
    category("Navigation")
    dependsOn(settingsPatch)
    dependsOn(jewelCountHookPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        requireStatusMethod("tabBadges")
        hookTabSparkles()
        findBadgeWriters().forEach { applyIconCount(it) }
        try {
            hookProfileSwitcherCount()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so the arrow by your name in Menu keeps its count.")
        }
        enableStatus("tabBadges")
    }
}

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

/**
 * The blue sparkles are an ImageView over a tab, separate from its badge. Before building the
 * controller Facebook tests the tab id and returns if the animation isn't eligible. Follow that
 * branch while hidden so the image, timer and animation impression never start.
 */
private fun hookTabSparkles() {
    val marker = "cdn_sparkle_controller_build_failed"
    // 591's Android 9 build asks a string table for "tab_bar"; the other two stay the worker's own.
    val resolve: (MethodReference) -> Method? = { call -> classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) } }
    val worker = classDefByStrings(marker, StringComparisonType.EQUALS).flatMap { owner ->
        owner.methods.filter {
            it.name == "run" && it.returnType == "V" && it.parameterTypes.isEmpty() &&
                holdsString(it, marker) && holdsString(it, "Failed to stagger animation") && namesString(it, "tab_bar", resolve)
        }
    }.singleOrNull() ?: refuse("expected one tab sparkle worker")
    val code = worker.implementation!!.instructions.toList()
    val test = code.indexOfFirst { it.opcode == Opcode.IF_EQZ }
    val check = code.getOrNull(test - 2)
    val call = (check as? ReferenceInstruction)?.reference as? MethodReference
    if (test < 3 || code[test - 3].opcode != Opcode.IGET_WIDE ||
        check?.opcode != Opcode.INVOKE_VIRTUAL || call?.returnType != "Z" ||
        call.parameterTypes.map(CharSequence::toString) != listOf("J") ||
        code[test - 1].opcode != Opcode.MOVE_RESULT ||
        branchTarget(code, test)?.let { code[it].opcode } != Opcode.RETURN_VOID
    ) refuse("unexpected tab sparkle eligibility check")
    val bit = (code[test - 1] as OneRegisterInstruction).registerA
    if ((code[test] as OneRegisterInstruction).registerA != bit) refuse("tab sparkle result changed")
    mutableClassDefBy(worker.definingClass).findMutableMethodOf(worker).addInstructions(
        test,
        """
            invoke-static/range { v$bit .. v$bit }, $TAB_BADGES->allowSparkle(Z)Z
            move-result v$bit
        """,
    )
}

/** Whether [method] is a launcher badge write: (FbUserSession, int) -> TriState. */
internal fun isBadgeWrite(method: Method): Boolean =
    method.returnType == TRI_STATE &&
        method.parameterTypes.map(CharSequence::toString) == listOf(FB_USER_SESSION, "I")

/** The literal [writer]'s getAnalyticsName() answers, or null when it has no such method or literal. */
internal fun badgerName(writer: ClassDef): String? =
    writer.methods.singleOrNull { it.name == "getAnalyticsName" && it.parameterTypes.isEmpty() }
        ?.let { method -> method.implementation?.instructions?.firstNotNullOfOrNull { stringOf(it) } }
        ?.takeIf { it.endsWith(BADGER_SUFFIX) }

private fun stringOf(instruction: Instruction): String? =
    ((instruction as? ReferenceInstruction)?.reference as? StringReference)?.string

/**
 * The badge writers' interface: the one interface of the class naming itself [GENERIC_BADGER], held
 * to one abstract badge write and getAnalyticsName.
 */
internal fun badgeWriterInterface(): ClassDef {
    val generic = classDefByStrings(GENERIC_BADGER, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .filter { holder -> holder.methods.any { it.name == "getAnalyticsName" && holdsString(it, GENERIC_BADGER) } }
    val writer = generic.singleOrNull()
        ?: refuse("expected one class naming itself \"$GENERIC_BADGER\", found ${generic.size}")
    val contract = writer.interfaces.singleOrNull()
        ?: refuse("${writer.type} implements ${writer.interfaces.size} interfaces, expected one")
    val writerInterface = classDefByOrNull(contract) ?: refuse("$contract isn't in this APK")
    if (!AccessFlags.INTERFACE.isSet(writerInterface.accessFlags)) refuse("$contract isn't an interface")
    val writes = writerInterface.methods.filter(::isBadgeWrite)
    if (writes.size != 1 || writerInterface.methods.none { it.name == "getAnalyticsName" }) {
        refuse("$contract has ${writes.size} badge writes and no getAnalyticsName, expected one of each")
    }
    return writerInterface
}

/**
 * Each launcher badge writer's write, every class implementing [badgeWriterInterface] that names
 * itself `*LauncherBadgesInterface`. The generic writer must be among them. Changes nothing.
 */
internal fun findBadgeWriters(): List<Method> {
    val contract = badgeWriterInterface().type
    val writers = mutableListOf<ClassDef>()
    classDefForEach { classDef ->
        if (!classDef.type.startsWith(EXTENSION_CLASSES) && contract in classDef.interfaces) writers += classDef
    }
    val unnamed = writers.filter { badgerName(it) == null }
    if (unnamed.isNotEmpty()) refuse("badge writers naming no launcher: ${unnamed.joinToString { it.type }}")
    if (writers.none { badgerName(it) == GENERIC_BADGER }) refuse("the $GENERIC_BADGER class doesn't implement $contract")
    return writers.map { writer ->
        writer.methods.singleOrNull { isBadgeWrite(it) && it.implementation != null }
            ?: refuse("${badgerName(writer)} has no single badge write")
    }
}

/**
 * The extension goes first in [write] and hands back the count to write, which replaces the int
 * parameter. The parameter register is overwritten in place, so no local is borrowed. The call is
 * a range: some writers have more than 16 registers (Htc's on 581 has 18), where the count's
 * register is past what a plain invoke can name.
 */
internal fun applyIconCount(write: Method) {
    val method = mutableClassDefBy(write.definingClass).findMutableMethodOf(write)
    method.addInstructions(
        0,
        """
            invoke-static/range { p2 .. p2 }, $ICON_COUNT
            move-result p2
        """,
    )
}

/**
 * The arrow's constructor: on the one class whose render names it [PROFILE_SWITCHER] and draws
 * [SWITCHER_CAP], the one constructor taking exactly one int, which is the count.
 */
internal fun profileSwitcherConstructor(): Method {
    val switchers = classDefByStrings(PROFILE_SWITCHER, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .filter { holder ->
            holder.methods.any { it.name == "render" && holdsString(it, PROFILE_SWITCHER) && holdsString(it, SWITCHER_CAP) }
        }
        .distinctBy { it.type }
    val switcher = switchers.singleOrNull()
        ?: refuse("expected one $PROFILE_SWITCHER drawing \"$SWITCHER_CAP\", found ${switchers.size}")
    val constructors = switcher.methods.filter { method ->
        method.name == "<init>" && method.implementation != null &&
            method.parameterTypes.count { it.toString() == "I" } == 1
    }
    return constructors.singleOrNull()
        ?: refuse("${switcher.type} has ${constructors.size} constructors taking one count, expected one")
}

/** The p-register [constructor]'s one int arrives in. */
internal fun switcherCountParameter(constructor: Method): Int {
    var register = 1
    for (type in constructor.parameterTypes.map(CharSequence::toString)) {
        if (type == "I") return register
        register += if (type == "J" || type == "D") 2 else 1
    }
    refuse("${constructor.definingClass}'s constructor takes no count")
}

/**
 * The extension goes first in the arrow's constructor and hands back the count to keep, which
 * replaces the parameter before anything reads it. A range call, so it holds wherever the
 * parameter's register sits.
 */
internal fun hookProfileSwitcherCount() {
    val constructor = profileSwitcherConstructor()
    val count = switcherCountParameter(constructor)
    mutableClassDefBy(constructor.definingClass).findMutableMethodOf(constructor).addInstructions(
        0,
        """
            invoke-static/range { p$count .. p$count }, $SWITCHER_COUNT
            move-result p$count
        """,
    )
}
