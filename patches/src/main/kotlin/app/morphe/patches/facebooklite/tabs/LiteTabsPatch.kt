/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite.tabs

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.facebooklite.ads.methodCall
import app.morphe.patches.facebooklite.liteExtensionPatch
import app.morphe.patches.facebooklite.markLitePatched
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference

internal const val LITE_TABS = "Lapp/morphe/extension/facebooklite/tabs/LiteTabs;"

/** Answers the tab list Lite goes on to draw. */
internal const val LITE_TABS_SHOWN = "$LITE_TABS->shown([Ljava/lang/String;)[Ljava/lang/String;"

/** Answers the counts Lite goes on to draw on its tabs. */
internal const val LITE_TABS_BADGES = "$LITE_TABS->badges(Ljava/util/Map;)Ljava/util/Map;"

/** What Lite says when it has no tab list yet, from the method that builds the tab bar's data. */
internal const val LITE_NO_TAB_LIST = "null data in PersistentPropertyCodes.LITE_CBLOKS_HARRISON_TABS_DATA"

/** The keys that method answers the server's tab bar under. */
internal const val LITE_HAS_TABS = "hasTabsClientData"
internal const val LITE_BADGE_DATA = "badgeData"

/** The class that opens Lite's Reels tab by its link, a name Lite keeps. */
internal const val LITE_WINDOW_MANAGER = "Lcom/moblica/common/xmob/ui/WindowManager;"

/** Lite's own link to its Reels tab, which holds the tab's surface id. */
private val REELS_TAB_LINK = Regex("""litelink://harrisonTabSurfaceId/(\d+)\?entrypoint=harrison_reels_tab""")

private const val MAP = "Ljava/util/Map;"
private const val STRINGS = "[Ljava/lang/String;"
private const val WHAT = "Hide the Reels tab and tab badges in Lite"

@Suppress("unused")
val liteTabsPatch = patch(
    name = "Hide the Reels tab and tab badges in Lite",
    description = "Two switches for Facebook Lite's tab bar. Hide the Reels tab takes Reels out of it, and Hide " +
        "tab badges takes the red counts off the tabs. Both start off, and you turn them on from Lite's " +
        "Hushfacebook settings page: hold Lite's icon and tap Hushfacebook. If Facebook sends your account a " +
        "finished tab bar, neither can change it, and the page says so.",
    default = true,
) {
    category("Reels")
    dependsOn(liteExtensionPatch)
    compatibleWith(*AppCompatibilities.facebookLite())
    execute {
        hookLiteTabs()
        markLitePatched("tabsPatched")
    }
}

/**
 * Where Lite puts its tab bar's data together: [builder] takes the counts by tab and answers the map
 * the server's tab bar draws from, [listRead] is the index of its one read of the tab list, and
 * [reelsTab] is the surface id of the Reels tab.
 */
internal data class LiteTabSites(val builder: Method, val listRead: Int, val reelsTab: String)

/**
 * Hands the counts to [LITE_TABS_BADGES] first thing in the method that builds the tab bar's data,
 * and the tab list to [LITE_TABS_SHOWN] right after Lite reads it, each answer going back into the
 * register it came from. Lite's own code then parses and draws what's left.
 */
internal fun hookLiteTabs(): LiteTabSites {
    val sites = findLiteTabSites()
    val method = mutableClassDefBy(sites.builder.definingClass).findMutableMethodOf(sites.builder)
    val list = (sites.builder.code()[sites.listRead + 1] as OneRegisterInstruction).registerA
    // The later one first, so its index still holds.
    method.addInstructions(
        sites.listRead + 2,
        """
            invoke-static/range { v$list .. v$list }, $LITE_TABS_SHOWN
            move-result-object v$list
        """,
    )
    method.addInstructions(
        0,
        """
            invoke-static/range { p0 .. p0 }, $LITE_TABS_BADGES
            move-result-object p0
        """,
    )
    val stub = mutableClassDefBy(LITE_TABS).methods.singleOrNull {
        it.name == "reelsTab" && it.parameterTypes.isEmpty() && it.returnType == "Ljava/lang/String;"
    } ?: throw PatchException("$WHAT: $LITE_TABS has no String reelsTab()")
    stub.returnEarly(sites.reelsTab)
    return sites
}

internal fun findLiteTabSites(): LiteTabSites {
    val builders = mutableListOf<Method>()
    classDefForEachReferencing(strings = listOf(LITE_NO_TAB_LIST)) { classDef ->
        builders += classDef.methods.filter { method ->
            AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == MAP &&
                method.parameterTypes.map { it.toString() } == listOf(MAP) &&
                method.strings().containsAll(listOf(LITE_NO_TAB_LIST, LITE_HAS_TABS, LITE_BADGE_DATA))
        }
    }
    val builder = builders.singleOrNull()
        ?: throw PatchException("$WHAT: ${builders.size} methods build Lite's tab bar data, not one")
    val code = builder.code()
    val reads = code.indices.filter { code[it].methodCall()?.returnType == STRINGS }
    val listRead = reads.singleOrNull()
        ?: throw PatchException("$WHAT: Lite reads ${reads.size} text lists for its tab bar, not one")
    if (code.getOrNull(listRead + 1)?.opcode != Opcode.MOVE_RESULT_OBJECT) {
        throw PatchException("$WHAT: Lite doesn't keep the tab list it reads")
    }

    val manager = classDefByOrNull(LITE_WINDOW_MANAGER)
        ?: throw PatchException("$WHAT: this Lite has no $LITE_WINDOW_MANAGER")
    val ids = manager.methods.flatMap { it.strings() }.mapNotNull { REELS_TAB_LINK.matchEntire(it)?.groupValues?.get(1) }.toSet()
    val reelsTab = ids.singleOrNull()
        ?: throw PatchException("$WHAT: Lite's window manager links to ${ids.size} Reels tabs, not one")
    return LiteTabSites(builder, listRead, reelsTab)
}

private fun Method.code() = implementation?.instructions?.toList().orEmpty()

private fun Method.strings(): List<String> =
    code().mapNotNull { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string }
