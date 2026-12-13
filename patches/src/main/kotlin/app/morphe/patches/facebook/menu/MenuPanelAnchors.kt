/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.menu

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.methodsNaming
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.search.branchTarget
import app.morphe.patches.facebook.shared.readsMobileConfig
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.util.MethodUtil

/*
 * Which Menu the side panel shows (#184). Read from 583, 2026-10-20; the obfuscated names are for
 * reviewers, the code never writes one down.
 *
 * Some accounts open the Menu as a panel sliding in from the side. The panel is set up by
 * MainViewControllers.maybeSetUpSlidingPanelController (arm64 and armv7 `LX/23C;->A03`), which asks
 * MobileConfig 0x10101a200581627 once through MobileConfigUnsafeContext (arm64 `B68(J)Z`, armv7
 * `B5r(J)Z`). A yes reads the Bloks Menu's singleton (arm64 `LX/4f7;`, armv7 `LX/4fW;`) into the panel,
 * a server-drawn page (BloksBookmarksMenuPanelFragment, arm64 `6IV`, armv7 `6Ix`) none of the Menu
 * hooks reach. A no jumps to `new LX/23f;(FbUserSession, LX/23R;)`, the native Menu the Menu tab shows
 * (fragment type 20), the one Hide Menu promotions edits. The Bloks Menu is shown nowhere else: its
 * prefetch job (BloksBookmarksMenuPrefetchAppJob) asks the same flag. A later static read of the flag
 * in the same method only names a perf marker.
 *
 * 584 (2026-10-22) asks flag 0x10101a20058164c instead, in arm64 `LX/1ym;->A02`, through a static
 * helper on MobileConfigUnsafeContext that takes the context as an Object and casts it itself
 * (`A0b(Object, J)Z`, the one the factory below now uses too). The rest is 583's: a yes reads
 * `LX/4Ms;`'s singleton, a no builds `LX/1yv;` from the session.
 *
 * The method is found by its trace name and the panel key it loads, and the answer by its shape: the
 * one `move-result` of a MobileConfigUnsafeContext call asking a boolean by a long (an interface
 * call taking the long, or 584's static helper taking the context and the long), tested at once by
 * an `if-eqz`, whose fall-through soon reads a singleton (a static field typed as its own class) and
 * whose branch soon builds something from the user session.
 *
 * The native Menu `LX/23f;` puts in the panel is fragment type 20, and its kept factory,
 * BookmarksFragmentFactory.createFragment, asks the same flag again through a static helper (arm64
 * `LX/3gt;->A1b(Object, J)Z`): a yes builds the kept BloksBookmarksMenuTabFragment, a no the native
 * Menu (arm64 `LX/Bdh;`). So an account the server gives the Bloks Menu got it back inside the swapped
 * panel, and in its Menu tab too (#184's 0.16.0 report). That answer is found by its shape: a boolean
 * `move-result` tested at once by an `if-eqz` whose fall-through builds BloksBookmarksMenuTabFragment.
 */
internal const val PANEL_SETUP = "MainViewControllers.maybeSetUpSlidingPanelController"
internal const val PANEL_KEY = "bookmarks_panel"
internal const val BLOKS_PANEL = "$EXTENSION_PACKAGE/menu/MenuPanel;->bloksPanel(Z)Z"
internal const val MENU_FACTORY = "Lcom/facebook/bookmark/fragment/BookmarksFragmentFactory;"
internal const val BLOKS_MENU_PAGE = "Lcom/facebook/bookmark/fragment/BloksBookmarksMenuTabFragment;"
internal const val BLOKS_MENU = "$EXTENSION_PACKAGE/menu/MenuPanel;->bloksMenu(Z)Z"
internal const val CREATE_FRAGMENT = "createFragment"

/** How far past the test, and past the branch's landing, the singleton read and the session build are looked for. */
private const val NEAR = 6

/**
 * The methods outside the extension naming [PANEL_KEY], straight or by asking a string table for it
 * ([methodsNaming]), that load [PANEL_SETUP] or that a method loading it calls directly in its own
 * class. 586's Android 9 build does both: its setup (`LX/02Kv;->A03`) only wraps the trace around a
 * private worker (`A02`), which asks a table for the key and the flag (0x101019f005816c8).
 */
internal fun BytecodePatchContext.menuPanelSetups(): List<Method> {
    val setups = classDefByStrings(PANEL_SETUP, StringComparisonType.EQUALS).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { owner -> owner.methods.filter { holdsString(it, PANEL_SETUP) } }
    val workers = setups.flatMap { setup ->
        setup.implementation?.instructions?.toList().orEmpty().mapNotNull { instruction ->
            if (instruction.opcode != Opcode.INVOKE_DIRECT && instruction.opcode != Opcode.INVOKE_DIRECT_RANGE) return@mapNotNull null
            ((instruction as ReferenceInstruction).reference as? MethodReference)?.takeIf { it.definingClass == setup.definingClass }
        }
    }
    val owners = setups.map { it.definingClass }.toSet()
    return methodsNaming(PANEL_KEY) { method ->
        method.definingClass in owners &&
            (holdsString(method, PANEL_SETUP) || workers.any { it.definingClass == method.definingClass && MethodUtil.methodSignaturesMatch(it, method) })
    }
}

/**
 * The index of the `move-result` holding the panel's Bloks answer in [method], or null unless there's
 * exactly one. [classOf] looks a class up by type: 588 asks through a static helper of another class.
 */
internal fun bloksPanelAnswer(method: Method, classOf: (String) -> ClassDef?): Int? {
    val code = method.implementation?.instructions?.toList() ?: return null
    return code.indices.filter { isBloksPanelAnswer(code, it, classOf) }.singleOrNull()
}

/** The `move-result`s in [code] of a MobileConfig boolean asked by a long. */
internal fun mobileConfigAnswers(code: List<Instruction>, classOf: (String) -> ClassDef?): List<Int> =
    code.indices.filter { isMobileConfigAnswer(code, it, classOf) }

private fun isMobileConfigAnswer(code: List<Instruction>, index: Int, classOf: (String) -> ClassDef?): Boolean =
    index >= 1 && code[index].opcode == Opcode.MOVE_RESULT && readsMobileConfig(code[index - 1], "Z", classOf)

private fun isBloksPanelAnswer(code: List<Instruction>, index: Int, classOf: (String) -> ClassDef?): Boolean {
    if (!isMobileConfigAnswer(code, index, classOf)) return false
    val register = (code[index] as OneRegisterInstruction).registerA
    val test = code.getOrNull(index + 1) ?: return false
    if (test.opcode != Opcode.IF_EQZ || (test as OneRegisterInstruction).registerA != register) return false
    val native = branchTarget(code, index + 1) ?: return false
    return code.near(index + 2).any(::readsSingleton) && code.near(native).any(::buildsFromSession)
}

private fun List<Instruction>.near(from: Int) = subList(from, minOf(from + NEAR, size))

/** An `sget-object` of a field typed as the class holding it. */
private fun readsSingleton(instruction: Instruction): Boolean {
    if (instruction.opcode != Opcode.SGET_OBJECT) return false
    val field = (instruction as ReferenceInstruction).reference as? FieldReference ?: return false
    return field.type == field.definingClass
}

/** A constructor call whose first parameter is the user session. */
private fun buildsFromSession(instruction: Instruction): Boolean {
    if (instruction.opcode != Opcode.INVOKE_DIRECT && instruction.opcode != Opcode.INVOKE_DIRECT_RANGE) return false
    val call = (instruction as ReferenceInstruction).reference as? MethodReference ?: return false
    return call.name == "<init>" && call.parameterTypes.firstOrNull()?.toString() == USER_SESSION
}

/**
 * Hands the panel's Bloks answer to the extension as it comes back, in its own register, so a no
 * puts the native Menu in the panel. Refuses unless one method sets the panel up, its answer has the
 * shape above, and nothing jumps to the test past the hook.
 */
internal fun BytecodePatchContext.askAboutBloksPanel() {
    val setups = menuPanelSetups()
    val method = setups.singleOrNull()
        ?: throw PatchException("$PATCH: expected one method loading \"$PANEL_SETUP\" and \"$PANEL_KEY\", found ${setups.size}")
    val answer = bloksPanelAnswer(method) { type -> classDefByOrNull(type) }
        ?: throw PatchException("$PATCH: ${method.definingClass}->${method.name} doesn't ask once whether its panel is the Bloks Menu")
    askAt(method, answer, BLOKS_PANEL, "the panel's")
}

/** The Menu page factory's `createFragment`, or null when the build has no such factory. */
internal fun BytecodePatchContext.menuPageFactory(): Method? =
    classDefByOrNull(MENU_FACTORY)?.methods?.singleOrNull { it.name == CREATE_FRAGMENT }

/** The index of the `move-result` deciding whether [method] builds the Bloks Menu page, or null unless there's exactly one. */
internal fun bloksMenuPageAnswer(method: Method): Int? {
    val code = method.implementation?.instructions?.toList() ?: return null
    return code.indices.filter { isBloksMenuPageAnswer(code, it) }.singleOrNull()
}

private fun isBloksMenuPageAnswer(code: List<Instruction>, index: Int): Boolean {
    if (index < 1 || code[index].opcode != Opcode.MOVE_RESULT) return false
    val asked = (code[index - 1] as? ReferenceInstruction)?.reference as? MethodReference ?: return false
    if (asked.returnType != "Z") return false
    val register = (code[index] as OneRegisterInstruction).registerA
    val test = code.getOrNull(index + 1) ?: return false
    if (test.opcode != Opcode.IF_EQZ || (test as OneRegisterInstruction).registerA != register) return false
    // A yes goes on to build the Bloks page. 589 asks a second question on the way there, whose
    // answer sends a no to the same place as this one's.
    val no = branchTarget(code, index + 1) ?: return false
    for (at in index + 2 until minOf(code.size, index + 2 + BLOKS_PAGE_REACH)) {
        val next = code[at]
        if (next.opcode == Opcode.NEW_INSTANCE) {
            return ((next as ReferenceInstruction).reference as? TypeReference)?.type == BLOKS_MENU_PAGE
        }
        if (next is OffsetInstruction && (next.opcode !in ONE_REGISTER_TESTS || branchTarget(code, at) != no)) return false
        if (!next.opcode.canContinue()) return false
    }
    return false
}

/** How far past a yes the Bloks page may be built. */
private const val BLOKS_PAGE_REACH = 6

private val ONE_REGISTER_TESTS = setOf(Opcode.IF_EQZ, Opcode.IF_NEZ, Opcode.IF_LTZ, Opcode.IF_GEZ, Opcode.IF_GTZ, Opcode.IF_LEZ)

/**
 * Hands the Menu page factory's Bloks answer to the extension the same way, so a no builds the native
 * Menu page in the Menu tab and in a swapped panel. Refuses unless the factory has one such answer and
 * nothing jumps to its test past the hook.
 */
internal fun BytecodePatchContext.askAboutBloksMenuPage() {
    val method = menuPageFactory()
        ?: throw PatchException("$PATCH: expected $MENU_FACTORY with one $CREATE_FRAGMENT")
    val answer = bloksMenuPageAnswer(method)
        ?: throw PatchException("$PATCH: ${method.definingClass}->${method.name} doesn't ask once whether to build $BLOKS_MENU_PAGE")
    askAt(method, answer, BLOKS_MENU, "the Menu page's")
}

/*
 * #727 (589 and 590, 2026-12-13): Facebook's own Menu page asks the flag a third time. Its fragment
 * (BookmarkComponentsFragment by its logging name, 589 `LX/0CuX;`, 590 `LX/0Dtg;`) asks MobileConfig
 * as it's created (589 0x1010196005816e1 through a helper taking the session, 590 0x1010195005816e6
 * straight), and a yes builds a native shell (589 `LX/0htW;`, 590 `LX/13u9;`, built from the fragment
 * and two flags) that fills the page with the Bloks Menu, the server's bookmarks_menu screen query.
 * So an account the server gives the Bloks Menu got it back inside the swapped panel and page, and
 * none of the native Menu's hooks ran (#727's report: both swaps counted, every tile still there).
 *
 * The page's create method is found by the logging name it loads and its kept name, and the answer
 * by its shape: a boolean `move-result` that an `if-eqz` soon tests with only constants between,
 * whose yes soon builds a class from the fragment, a class calling a method that loads the
 * bookmarks_menu screen query.
 */
internal const val MENU_PAGE_NAME = "BookmarkComponentsFragment"
internal const val MENU_PAGE_CREATE = "onFragmentCreate"
internal const val BOOKMARKS_MENU_QUERY = "com.bloks.www.screen_query.fb.bookmarks_menu"
internal const val BLOKS_SHELL = "$EXTENSION_PACKAGE/menu/MenuPanel;->bloksShell(Z)Z"
private const val SHELL_FRAGMENT = "Landroidx/fragment/app/Fragment;"

/** How far past the answer its test may sit, and past the test the shell may be built. */
private const val SHELL_TEST_REACH = 3
private const val SHELL_REACH = 6

/** The Menu page's create methods: [MENU_PAGE_CREATE] loading [MENU_PAGE_NAME], outside the extension, with a shell answer. */
internal fun BytecodePatchContext.menuPageCreates(): List<Method> {
    val shells = bloksMenuShells()
    return classDefByStrings(MENU_PAGE_NAME, StringComparisonType.EQUALS).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { owner -> owner.methods.filter { it.name == MENU_PAGE_CREATE && holdsString(it, MENU_PAGE_NAME) } }
        .filter { bloksShellAnswer(it, shells::contains) != null }
        .distinctBy { "${it.definingClass}->${it.name}" }
}

/**
 * The classes that can hold the Bloks Menu in a native shell: those calling a method that loads
 * [BOOKMARKS_MENU_QUERY], outside the extension.
 */
internal fun BytecodePatchContext.bloksMenuShells(): Set<String> {
    val loaders = classDefByStrings(BOOKMARKS_MENU_QUERY, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { owner -> owner.methods.filter { holdsString(it, BOOKMARKS_MENU_QUERY) } }
        .map { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" }.toSet()
    if (loaders.isEmpty()) return emptySet()
    val shells = mutableSetOf<String>()
    // Every call names the loader's class, so only the classes naming one can call one.
    classDefForEachReferencing(types = loaders.map { it.substringBefore("->") }.toSet()) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        val calls = classDef.methods.any { method ->
            method.implementation?.instructions?.any { instruction ->
                ((instruction as? ReferenceInstruction)?.reference as? MethodReference)?.toString() in loaders
            } == true
        }
        if (calls) shells += classDef.type
    }
    return shells
}

/** The index of the `move-result` deciding whether [method] builds a Bloks Menu shell, or null unless there's exactly one. */
internal fun bloksShellAnswer(method: Method, isShell: (String) -> Boolean): Int? {
    val code = method.implementation?.instructions?.toList() ?: return null
    return code.indices.filter { isBloksShellAnswer(code, it, isShell) }.singleOrNull()
}

private fun isBloksShellAnswer(code: List<Instruction>, index: Int, isShell: (String) -> Boolean): Boolean {
    if (index < 1 || code[index].opcode != Opcode.MOVE_RESULT) return false
    val asked = (code[index - 1] as? ReferenceInstruction)?.reference as? MethodReference ?: return false
    if (asked.returnType != "Z") return false
    val register = (code[index] as OneRegisterInstruction).registerA
    var test = index + 1
    while (test < code.size && test <= index + SHELL_TEST_REACH && code[test].opcode in SHELL_CONSTANTS) {
        if ((code[test] as OneRegisterInstruction).registerA == register) return false
        test++
    }
    val check = code.getOrNull(test) ?: return false
    if (check.opcode != Opcode.IF_EQZ || (check as OneRegisterInstruction).registerA != register) return false
    for (at in test + 1 until minOf(code.size - 1, test + 1 + SHELL_REACH)) {
        if (code[at].opcode != Opcode.NEW_INSTANCE) continue
        val type = ((code[at] as ReferenceInstruction).reference as TypeReference).type
        val init = code[at + 1]
        if (init.opcode != Opcode.INVOKE_DIRECT && init.opcode != Opcode.INVOKE_DIRECT_RANGE) return false
        val call = (init as ReferenceInstruction).reference as MethodReference
        return call.definingClass == type && call.name == "<init>" &&
            call.parameterTypes.firstOrNull()?.toString() == SHELL_FRAGMENT && isShell(type)
    }
    return false
}

private val SHELL_CONSTANTS = setOf(Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST, Opcode.CONST_HIGH16)

/**
 * Hands the Menu page's answer to whether it holds the Bloks Menu to the extension, so a no fills
 * the page with Facebook's own Menu, which the Menu hooks reach. Refuses unless one create method
 * has one such answer and nothing jumps past the hook.
 */
internal fun BytecodePatchContext.askAboutBloksMenuShell() {
    val creates = menuPageCreates()
    val method = creates.singleOrNull()
        ?: throw PatchException("$PATCH: expected one $MENU_PAGE_NAME $MENU_PAGE_CREATE asking whether to hold the Bloks Menu, found ${creates.size}")
    val answer = bloksShellAnswer(method, bloksMenuShells()::contains)!!
    askAt(method, answer, BLOKS_SHELL, "the Menu page's")
}

private fun BytecodePatchContext.askAt(method: Method, answer: Int, hook: String, whose: String) {
    val register = (method.implementation!!.instructions.elementAt(answer) as OneRegisterInstruction).registerA
    val mutable = mutableClassDefBy(method.definingClass).findMutableMethodOf(method)
    val test = mutable.implementation!!.instructions[answer + 1] as BuilderInstruction
    if (test.location.labels.isNotEmpty()) {
        throw PatchException("$PATCH: ${method.definingClass}->${method.name} jumps to $whose test past its answer")
    }
    mutable.addInstructions(
        answer + 1,
        """
            invoke-static/range { v$register .. v$register }, $hook
            move-result v$register
        """,
    )
}
