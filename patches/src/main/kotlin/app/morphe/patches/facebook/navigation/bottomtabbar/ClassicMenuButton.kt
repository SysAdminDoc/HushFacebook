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
import app.morphe.patches.facebook.misc.settings.WORDMARK_NAVIGATION_BAR
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

/** The trace name of the main screen controller's set-up of the sliding Menu panel. */
internal const val SLIDING_PANEL_SET_UP = "MainViewControllers.maybeSetUpSlidingPanelController"

/** The trace name of the controller's hand-out of the panel's opener to the Menu buttons. */
internal const val MENU_BUTTONS_HANDED = "MainViewControllers.configureSlidingPanelEntrypointClickHandler"

internal const val CLASSIC_TABS = "Lapp/morphe/extension/facebook/navigation/ClassicTabs;"
internal const val CLASSIC_CONTROLLERS = "$CLASSIC_TABS->controllers(Ljava/lang/Object;)V"
internal const val CLASSIC_MENU_BUTTON = "$CLASSIC_TABS->menuButton(Ljava/lang/Runnable;)Ljava/lang/Runnable;"

/** The extension's stub the patch fills with the controller's switch to a tab by its id. */
internal const val CLASSIC_SHOW_TAB = "showTab"

private const val BUTTON_RUNNABLE = "Ljava/lang/Runnable;"

/**
 * Where the Menu buttons get what they run: the set-up of the sliding Menu panel and the register
 * offset of its controller parameter, the controller's switch to a tab by its id, and the field the
 * Menu buttons run, with each method that reads it.
 */
internal class ClassicMenuSites(
    val setUp: Method,
    val controllerParameter: Int,
    val showTab: Method,
    val button: FieldReference,
    val readers: List<Method>,
)

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: Classic Home and Menu tabs' Menu button: $detail")

private fun Instruction.field(): FieldReference? = (this as? ReferenceInstruction)?.reference as? FieldReference

private fun FieldReference.same(other: FieldReference) =
    definingClass == other.definingClass && name == other.name && type == other.type

/**
 * The field the Menu buttons run, from the controller's hand-out [handOut] (591
 * `MainViewControllers.configureSlidingPanelEntrypointClickHandler`): the Runnable fields it stores
 * the panel's opener in, but for the top bar's own (WordmarkNavigationBar and NavigationBar, whose
 * buttons only show with the panel set up), are one field of the class the Menu buttons in the tabs'
 * headers read, the Reels header's among them. Refuses unless exactly one.
 */
internal fun menuButtonField(handOut: Method): FieldReference {
    val fields = handOut.implementation?.instructions?.toList().orEmpty()
        .filter { it.opcode == Opcode.IPUT_OBJECT }
        .mapNotNull { it.field() }
        .filter { it.type == BUTTON_RUNNABLE && it.definingClass != WORDMARK_NAVIGATION_BAR && it.definingClass != NAVIGATION_BAR }
        .distinctBy { "${it.definingClass}->${it.name}" }
    return fields.singleOrNull()
        ?: refuse("expected one Runnable the hand-out stores for the Menu buttons, found ${fields.size}")
}

/**
 * Finds the sites (#724). Facebook sets the sliding Menu panel up, and hands the Menu buttons its
 * opener, only while no Menu tab is on the bar, so with Classic Home and Menu tabs' Menu tab the
 * field the buttons run stays null. The set-up is the one static method holding
 * [SLIDING_PANEL_SET_UP], with one parameter of its own class, the main screen controller; the
 * hand-out is that class's one ()V holding [MENU_BUTTONS_HANDED]; the tab switch its one (JZ)Z.
 * Refuses when any of them isn't there exactly once, or nothing reads the field.
 */
internal fun classicMenuSites(): ClassicMenuSites {
    val setUps = classDefByStrings(SLIDING_PANEL_SET_UP, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { holder -> holder.methods.filter { holdsString(it, SLIDING_PANEL_SET_UP) } }
    val setUp = setUps.singleOrNull() ?: refuse("expected one sliding Menu panel set-up, found ${setUps.size}")
    val controller = setUp.definingClass
    val parameters = setUp.parameterTypes.map(CharSequence::toString)
    if (!AccessFlags.STATIC.isSet(setUp.accessFlags) || parameters.count { it == controller } != 1) {
        refuse("$controller->${setUp.name} isn't static with one parameter of its own class")
    }
    val offset = parameters.takeWhile { it != controller }.sumOf { if (it == "J" || it == "D") 2L else 1L }.toInt()
    val holder = classDefByOrNull(controller) ?: refuse("no class $controller")
    fun instance(method: Method) = !AccessFlags.STATIC.isSet(method.accessFlags)
    val handOuts = holder.methods.filter {
        instance(it) && it.returnType == "V" && it.parameterTypes.isEmpty() && holdsString(it, MENU_BUTTONS_HANDED)
    }
    val handOut = handOuts.singleOrNull() ?: refuse("expected one hand-out of the panel's opener, found ${handOuts.size}")
    val button = menuButtonField(handOut)
    val switches = holder.methods.filter {
        instance(it) && it.returnType == "Z" && it.parameterTypes.map(CharSequence::toString) == listOf("J", "Z")
    }
    val showTab = switches.singleOrNull() ?: refuse("expected one switch to a tab by its id on $controller, found ${switches.size}")
    val readers = mutableListOf<Method>()
    classDefForEachReferencing(types = listOf(button.definingClass)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.filterTo(readers) { method ->
            method.implementation?.instructions?.any { it.opcode == Opcode.IGET_OBJECT && it.field()?.same(button) == true } == true
        }
    }
    if (readers.isEmpty()) refuse("nothing reads $button")
    return ClassicMenuSites(setUp, offset, showTab, button, readers)
}

/**
 * Hands each read of the Menu buttons' runnable to the extension, which answers Facebook's own
 * opener whenever there is one and, with Classic Home and Menu tabs putting Menu on the bar, an
 * opener of the Menu tab where there's none; records the main screen controller first thing in
 * the panel's set-up, which runs whether or not it sets the panel up; and fills the extension's
 * tab switch stub with the controller's own. A read whose next instruction something jumps to is
 * refused, since code arriving there would carry a value the hook never saw.
 */
internal fun hookClassicMenuButton(sites: ClassicMenuSites = classicMenuSites()) {
    for (reader in sites.readers) {
        val method = mutableClassDefBy(reader.definingClass).findMutableMethodOf(reader)
        val code = method.implementation!!.instructions
        val reads = code.indices.filter { code[it].opcode == Opcode.IGET_OBJECT && code[it].field()?.same(sites.button) == true }
        for (at in reads.sortedDescending()) {
            val register = (code[at] as TwoRegisterInstruction).registerA
            val next = code.getOrNull(at + 1) as? BuilderInstruction
                ?: refuse("${reader.definingClass}->${reader.name} ends at its read of the Menu buttons' runnable")
            if (next.location.labels.isNotEmpty()) {
                refuse("${reader.definingClass}->${reader.name} has a jump to the instruction after its read of ${sites.button} at $at")
            }
            method.addInstructions(
                at + 1,
                """
                    invoke-static/range { v$register .. v$register }, $CLASSIC_MENU_BUTTON
                    move-result-object v$register
                """,
            )
        }
    }
    val parameter = "p${sites.controllerParameter}"
    mutableClassDefBy(sites.setUp.definingClass).findMutableMethodOf(sites.setUp)
        .addInstructions(0, "invoke-static/range { $parameter .. $parameter }, $CLASSIC_CONTROLLERS")
    val switch = sites.showTab
    // showTab(Object controller, long id, boolean again): the four parameter registers are the
    // switch's receiver, id and flag in order, and its answer goes back in the flag's register.
    mutableClassDefBy(CLASSIC_TABS).methods.single { it.name == CLASSIC_SHOW_TAB }.addInstructions(
        0,
        """
            check-cast p0, ${switch.definingClass}
            invoke-virtual/range { p0 .. p3 }, ${switch.definingClass}->${switch.name}(JZ)Z
            move-result p3
            return p3
        """,
    )
}
