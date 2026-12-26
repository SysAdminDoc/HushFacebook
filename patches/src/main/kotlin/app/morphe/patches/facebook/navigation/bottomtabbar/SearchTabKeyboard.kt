/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/*
 * Search tab's keyboard and icon (#721), read from 589 and 591 arm64 on 2026-12-25. The obfuscated
 * names are for reviewers; the patch finds every site by a kept name or string.
 *
 * The Search tab shows the search screen, GraphSearchFragment (591 LX/0CO7, 589 LX/0CZ6, the class
 * holding "GraphSearchFragment.onViewCreated"). Its child SuggestionsFragment puts the cursor in the
 * search box with the keyboard up only from its own onCreateView and onHiddenChanged (the method
 * holding "SuggestionsFragment.maybeInitializeTitleBox"). Going back to the tab shows
 * GraphSearchFragment again, and Android tells only that fragment, so the keyboard came up the first
 * time the tab opened and never after. The tab host calls GraphSearchFragment's kept onTabEntered(X)V
 * each time the tab opens (empty on both builds) and onTabDidExit()V as it leaves.
 *
 * SearchTab's A09(FbUserSession, Intent)V, its one method taking those two, fills the intent the
 * tab's screen is made from, and puts "hide_keyboard" in it for accounts behind a flag (a literal on
 * 591, read from a Redex string table on 589); GraphSearchFragment's onAttachFragment reads it from
 * its arguments and keeps the child from raising the keyboard as it's made.
 *
 * The tab bar's tap handler, the static (bar, TabTag)V method holding "clickTab_%s" (591 LX/02Cm;->A06),
 * runs for every tap on a tab, the open tab's included. TabTag's icon getter (591 A04()LX/01fd;)
 * answers SearchTab's own field, which its constructor sets to GEN_AI_MAGNIFYING_GLASS; the top
 * bar's search button is MAGNIFYING_GLASS of the same enum, whose names stay.
 *
 * The patch finds all five sites before it changes any, so a moved one leaves the tab as Facebook
 * has it and costs only these two switches.
 */

internal const val SEARCH_TAB_HOOKS = "$EXTENSION_PACKAGE/navigation/SearchTab;"
internal const val SEARCH_TAB_ENTERED = "$SEARCH_TAB_HOOKS->entered(Ljava/lang/Object;)V"
internal const val SEARCH_TAB_EXITED = "$SEARCH_TAB_HOOKS->exited(Ljava/lang/Object;)V"
internal const val SEARCH_TAB_TAPPED = "$SEARCH_TAB_HOOKS->tapped(Ljava/lang/Object;)V"
internal const val SEARCH_TAB_INTENT = "$SEARCH_TAB_HOOKS->tabIntent(Landroid/content/Intent;)V"
internal const val SEARCH_TAB_ICON = "$SEARCH_TAB_HOOKS->icon(Ljava/lang/Object;)Ljava/lang/Object;"

/** A log string only the search screen's onViewCreated holds. */
internal const val SEARCH_SCREEN_ANCHOR = "GraphSearchFragment.onViewCreated"

/** What the tab bar's tap handler logs for each tap. */
internal const val TAB_CLICK_ANCHOR = "clickTab_%s"

private const val INTENT = "Landroid/content/Intent;"
private const val SESSION = "Lcom/facebook/auth/usersession/FbUserSession;"

private fun refuseKeyboard(detail: String): Nothing =
    throw PatchException("$PATCH: Search tab's keyboard and icon: $detail")

private fun body(method: Method): List<Instruction> = method.implementation?.instructions?.toList().orEmpty()

/**
 * The five places the switches hook: the search screen's [entered] and [exited], the tab bar's
 * [tapped], SearchTab's [intent] and its return-void at [intentReturn], and TabTag's [icon] getter
 * with the read of SearchTab's icon at [iconRead] into [iconRegister], of type [iconType].
 */
internal class SearchTabKeyboardSites(
    val entered: Method,
    val exited: Method,
    val tapped: Method,
    val intent: Method,
    val intentReturn: Int,
    val icon: Method,
    val iconRead: Int,
    val iconRegister: Int,
    val iconType: String,
)

/** The read in [method] of SearchTab's icon, the instance field of [method]'s return type, by index. */
internal fun searchTabIconRead(method: Method): Int? {
    if (method.parameterTypes.isNotEmpty() || AccessFlags.STATIC.isSet(method.accessFlags)) return null
    val reads = body(method).withIndex().filter { (_, instruction) ->
        if (instruction.opcode != Opcode.IGET_OBJECT) return@filter false
        val field = (instruction as ReferenceInstruction).reference as FieldReference
        field.definingClass == SEARCH_TAB_CLASS && field.type == method.returnType
    }
    return reads.singleOrNull()?.index
}

/** Finds every site, or refuses with the first that isn't where the patch expects it. */
internal fun searchTabKeyboardSites(): SearchTabKeyboardSites {
    val screens = classDefByStrings(SEARCH_SCREEN_ANCHOR, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.distinctBy { it.type }
    val screen = screens.singleOrNull()
        ?: refuseKeyboard("expected one class holding \"$SEARCH_SCREEN_ANCHOR\", found ${screens.size}")
    fun screenMethod(name: String, parameters: Int) = screen.methods.singleOrNull {
        it.name == name && it.parameterTypes.size == parameters && it.returnType == "V" &&
            it.implementation != null && !AccessFlags.STATIC.isSet(it.accessFlags)
    } ?: refuseKeyboard("${screen.type} has no $name with $parameters parameter(s)")
    val entered = screenMethod("onTabEntered", 1)
    val exited = screenMethod("onTabDidExit", 0)

    val taps = classDefByStrings(TAB_CLICK_ANCHOR, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { it.methods }
        .filter {
            holdsString(it, TAB_CLICK_ANCHOR) && AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" &&
                it.parameterTypes.size == 2 && it.parameterTypes[1].toString() == TAB_TAG
        }
    val tapped = taps.singleOrNull()
        ?: refuseKeyboard("expected one static tap handler holding \"$TAB_CLICK_ANCHOR\" and taking a TabTag, found ${taps.size}")

    val searchTab = classDefByOrNull(SEARCH_TAB_CLASS) ?: refuseKeyboard("this build has no $SEARCH_TAB_CLASS")
    val intents = searchTab.methods.filter { method ->
        method.returnType == "V" && method.parameterTypes.map(CharSequence::toString) == listOf(SESSION, INTENT) &&
            body(method).any { ((it as? ReferenceInstruction)?.reference as? MethodReference)?.let { called ->
                called.definingClass == INTENT && called.name == "putExtra"
            } == true }
    }
    val intent = intents.singleOrNull()
        ?: refuseKeyboard("expected one method of $SEARCH_TAB_CLASS filling the tab's intent, found ${intents.size}")
    val returns = body(intent).withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }
    val intentReturn = returns.singleOrNull()?.index
        ?: refuseKeyboard("${intent.definingClass}->${intent.name} has ${returns.size} return-voids, not one")

    val tabTag = classDefByOrNull(TAB_TAG) ?: refuseKeyboard("this build has no $TAB_TAG")
    val icons = tabTag.methods.mapNotNull { method -> searchTabIconRead(method)?.let { method to it } }
    val (icon, iconRead) = icons.singleOrNull()
        ?: refuseKeyboard("expected one method of $TAB_TAG reading $SEARCH_TAB_CLASS's icon, found ${icons.size}")
    val iconRegister = (body(icon)[iconRead] as OneRegisterInstruction).registerA
    return SearchTabKeyboardSites(entered, exited, tapped, intent, intentReturn, icon, iconRead, iconRegister, icon.returnType)
}

/**
 * Hands the search screen to the extension as it's entered and left, every tapped tab to it, the
 * tab's intent to it before SearchTab's method returns, and SearchTab's icon to it right after the
 * read, whose answer the getter returns. Every site is checked before any changes.
 */
internal fun hookSearchTabKeyboard(sites: SearchTabKeyboardSites) {
    if (classDefByOrNull(SEARCH_TAB_HOOKS) == null) refuseKeyboard("the extension has no $SEARCH_TAB_HOOKS")
    fun mutable(method: Method) = mutableClassDefBy(method.definingClass).findMutableMethodOf(method)
    val entered = mutable(sites.entered)
    val exited = mutable(sites.exited)
    val tapped = mutable(sites.tapped)
    val intent = mutable(sites.intent)
    val icon = mutable(sites.icon)

    // Read again from the methods as they stand now: another hook may have gone in before these.
    val returns = body(intent).withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }
    val intentReturn = returns.singleOrNull()?.index
        ?: refuseKeyboard("${intent.definingClass}->${intent.name} has ${returns.size} return-voids, not one")
    if (intent.implementation!!.instructions[intentReturn].location.labels.isNotEmpty()) {
        refuseKeyboard("${intent.definingClass}->${intent.name}'s return is a branch target, so a call before it could be skipped")
    }
    val intentParameter = (if (AccessFlags.STATIC.isSet(intent.accessFlags)) 0 else 1) + 1
    val iconRead = searchTabIconRead(icon)
        ?: refuseKeyboard("${icon.definingClass}->${icon.name} no longer reads $SEARCH_TAB_CLASS's icon once")
    val iconRegister = (body(icon)[iconRead] as OneRegisterInstruction).registerA

    entered.addInstructions(0, "invoke-static/range { p0 .. p0 }, $SEARCH_TAB_ENTERED")
    exited.addInstructions(0, "invoke-static/range { p0 .. p0 }, $SEARCH_TAB_EXITED")
    tapped.addInstructions(0, "invoke-static/range { p1 .. p1 }, $SEARCH_TAB_TAPPED")
    intent.addInstructions(intentReturn, "invoke-static/range { p$intentParameter .. p$intentParameter }, $SEARCH_TAB_INTENT")
    icon.addInstructions(
        iconRead + 1,
        """
            invoke-static/range { v$iconRegister .. v$iconRegister }, $SEARCH_TAB_ICON
            move-result-object v$iconRegister
            check-cast v$iconRegister, ${sites.iconType}
        """,
    )
}
