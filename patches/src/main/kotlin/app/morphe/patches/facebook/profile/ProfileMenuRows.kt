/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.profile

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.feed.confirm.methodsHolding
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

/*
 * The three-dot menu on your own profile (#564). Read from 588, 2026-11-28, arm64 and armv7; the
 * obfuscated names here are for reviewers, the code never writes one down.
 *
 * - The menu is a native list section, the class holding the ProfileDynamicActionBarOverflowSectionSpec
 *   name (LX/0HZI;). Its one method holding "profile_actions" (A0m) hands the rows to the section's
 *   data builder (LX/05kR;->A0A(List)) twice: the flat list right after naming it "profile_actions",
 *   and each category's list after naming it "category_actions_" plus its index.
 * - Each row is a profile action (LX/0IOv;), and Facebook reads its GraphQL type with one static
 *   (LX/0IRP;->A00), the call right before it looks for COPY_PROFILE_LINK. A category's list holds
 *   items that wrap a row, unwrapped with getters answering the row (LX/0IOx;->B2y and two more).
 *
 * The patch adds a helper to the section's class that hands the list to ProfileMenu.rows and the
 * answer to the builder, and points each of those calls at it with the same registers, so nothing
 * else in the method moves. It fills ProfileMenu.typeOf with the reader and the getters.
 */

/** The name only the menu section's class holds. */
internal const val PROFILE_MENU_SPEC = "ProfileDynamicActionBarOverflowSectionSpec"

/** The flat list's name, held by the one method that builds the menu. */
internal const val PROFILE_MENU_SECTION = "profile_actions"

internal const val PROFILE_MENU = "$EXTENSION_PACKAGE/profile/ProfileMenu;"
internal const val PROFILE_MENU_ROWS = "$PROFILE_MENU->rows(Ljava/util/List;)Ljava/util/List;"

/** ProfileMenu's stub that reads a row's type, filled by [fillProfileMenuStub]. */
internal const val PROFILE_MENU_TYPE_OF = "typeOf"

/** The helper the patch adds to the menu section's class. */
internal const val PROFILE_MENU_HELPER = "hushfacebookProfileMenuRows"

private const val COPY_PROFILE_LINK = "COPY_PROFILE_LINK"
private const val STRING = "Ljava/lang/String;"

/** How far before COPY_PROFILE_LINK Facebook reads the row's type. */
private const val READ_WINDOW = 5

private fun refuseMenu(detail: String): Nothing = throw PatchException("$PROFILE_NOTES_PATCH: $detail")

private fun Instruction.loads(string: String) =
    (opcode == Opcode.CONST_STRING || opcode == Opcode.CONST_STRING_JUMBO) &&
        ((this as ReferenceInstruction).reference as StringReference).string == string

private fun Instruction.method() = (this as? ReferenceInstruction)?.reference as? MethodReference

/**
 * The menu's build: [method], whose [calls] hand a list to the section's data [setter], and how a
 * row's type is read: [reader] for a row, after one of [unwrappers] for a category's item.
 */
internal data class ProfileMenuRoute(
    val method: Method,
    val setter: MethodReference,
    val calls: List<Int>,
    val reader: MethodReference,
    val unwrappers: List<MethodReference>,
)

/** The static that reads a row's type within [READ_WINDOW] instructions before [copy], or null. */
private fun readerBefore(code: List<Instruction>, copy: Int): MethodReference? =
    (maxOf(0, copy - READ_WINDOW) until copy).reversed().firstNotNullOfOrNull { index ->
        code[index].method()?.takeIf {
            code[index].opcode == Opcode.INVOKE_STATIC && it.returnType == STRING && it.parameterTypes.size == 1 &&
                it.parameterTypes[0].startsWith("L")
        }
    }

/** The menu's build and how it reads a row's type, found and checked before anything changes. */
internal fun profileMenuRoute(): ProfileMenuRoute {
    val sections = methodsHolding(PROFILE_MENU_SPEC).map { it.definingClass }.toSet()
    val found = methodsHolding(PROFILE_MENU_SECTION).filter { it.definingClass in sections }
    val method = found.singleOrNull()
        ?: refuseMenu("expected one method holding \"$PROFILE_MENU_SECTION\" in the class holding \"$PROFILE_MENU_SPEC\", found ${found.size}")
    val code = method.implementation!!.instructions.toList()
    val name = "${method.definingClass}->${method.name}"

    // The flat list: named on the data builder, then handed to it.
    val flat = code.indexOfFirst { it.loads(PROFILE_MENU_SECTION) }
    val naming = (flat until code.size).firstOrNull {
        code[it].opcode == Opcode.INVOKE_VIRTUAL && code[it].method()?.let { m ->
            m.returnType == "V" && m.parameterTypes.map(Any::toString) == listOf(STRING)
        } == true
    } ?: refuseMenu("$name never names the \"$PROFILE_MENU_SECTION\" list")
    val builder = code[naming].method()!!.definingClass
    val setter = (naming + 1 until code.size).firstNotNullOfOrNull { index ->
        code[index].method()?.takeIf {
            code[index].opcode == Opcode.INVOKE_VIRTUAL && it.definingClass == builder && it.returnType == "V" &&
                it.parameterTypes.map(Any::toString) == listOf(LIST)
        }
    } ?: refuseMenu("$name never hands the \"$PROFILE_MENU_SECTION\" list to $builder")
    val calls = code.indices.filter { code[it].method()?.toString() == setter.toString() }
    calls.forEach { index ->
        val call = code[index]
        if (call.opcode != Opcode.INVOKE_VIRTUAL || (call as FiveRegisterInstruction).registerCount != 2) {
            refuseMenu("$name hands a list to $setter in a form the helper can't take, at $index")
        }
    }
    if (calls.none { it < flat }) refuseMenu("$name hands no category's list to $setter")

    // The row type reader, the static Facebook asks right before it looks for Copy link. 591 runs
    // the menu's taps in this method too and they name Copy link for their own log, with no row
    // read before it, so every place that names it is asked and the ones that read a row agree.
    val copies = code.indices.filter { code[it].loads(COPY_PROFILE_LINK) }
    if (copies.isEmpty()) refuseMenu("$name never looks for $COPY_PROFILE_LINK")
    val readers = copies.mapNotNull { copy -> readerBefore(code, copy) }.distinctBy { it.toString() }
    val reader = readers.singleOrNull()
        ?: refuseMenu("$name reads a row's type with ${readers.size} statics before $COPY_PROFILE_LINK, not one")
    val row = reader.parameterTypes[0].toString()
    val unwrappers = code.mapNotNull { instruction ->
        instruction.method()?.takeIf {
            (instruction.opcode == Opcode.INVOKE_INTERFACE || instruction.opcode == Opcode.INVOKE_VIRTUAL) &&
                it.parameterTypes.isEmpty() && it.returnType == row
        }
    }.distinctBy { it.toString() }
    if (unwrappers.isEmpty()) refuseMenu("$name never unwraps a category's row")

    // The stub calls these from the extension's package, so all of them have to be public.
    fun requirePublic(reference: MethodReference, static: Boolean) {
        val owner = classDefByOrNull(reference.definingClass) ?: refuseMenu("${reference.definingClass} isn't in the app")
        val declared = owner.methods.singleOrNull {
            it.name == reference.name && it.returnType == reference.returnType &&
                it.parameterTypes.map(Any::toString) == reference.parameterTypes.map(Any::toString)
        }
        if (!AccessFlags.PUBLIC.isSet(owner.accessFlags) || declared == null || !AccessFlags.PUBLIC.isSet(declared.accessFlags) ||
            AccessFlags.STATIC.isSet(declared.accessFlags) != static
        ) {
            refuseMenu("$reference isn't a public ${if (static) "static " else ""}method of a public class")
        }
    }
    requirePublic(reader, static = true)
    unwrappers.forEach { requirePublic(it, static = false) }
    val rowClass = classDefByOrNull(row) ?: refuseMenu("$row isn't in the app")
    if (!AccessFlags.PUBLIC.isSet(rowClass.accessFlags)) refuseMenu("$row isn't public")
    if (classDefBy(method.definingClass).methods.any { it.name == PROFILE_MENU_HELPER }) {
        refuseMenu("${method.definingClass} already has a $PROFILE_MENU_HELPER")
    }
    return ProfileMenuRoute(method, setter, calls, reader, unwrappers)
}

/**
 * Fills ProfileMenu's type stub with [route]: a row answers its type through the reader, a
 * category's item through its getter first, and anything else, or a null on the way, answers null.
 */
internal fun fillProfileMenuStub(route: ProfileMenuRoute) {
    val extension = mutableClassDefBy(PROFILE_MENU)
    val stubbed = extension.methods.singleOrNull { it.name == PROFILE_MENU_TYPE_OF && AccessFlags.STATIC.isSet(it.accessFlags) }
        ?: refuseMenu("$PROFILE_MENU has no static $PROFILE_MENU_TYPE_OF")
    // D8 builds the stub in the registers its own body needs, so it's rebuilt with one to work in.
    val method = ImmutableMethod(
        PROFILE_MENU, stubbed.name, stubbed.parameters, stubbed.returnType, stubbed.accessFlags, null, null,
        MutableMethodImplementation(2),
    ).toMutable()
    val row = route.reader.parameterTypes[0].toString()
    val unwrap = buildString {
        route.unwrappers.forEachIndexed { index, getter ->
            val interfaced = classDefByOrNull(getter.definingClass)?.let { AccessFlags.INTERFACE.isSet(it.accessFlags) } == true
            appendLine("instance-of v0, p0, ${getter.definingClass}")
            appendLine("if-eqz v0, :other$index")
            appendLine("check-cast p0, ${getter.definingClass}")
            appendLine("${if (interfaced) "invoke-interface" else "invoke-virtual"} { p0 }, $getter")
            appendLine("move-result-object p0")
            appendLine("if-eqz p0, :none")
            appendLine("goto :row")
            appendLine(":other$index")
        }
    }
    if (!extension.methods.remove(stubbed)) refuseMenu("$PROFILE_MENU->$PROFILE_MENU_TYPE_OF couldn't be replaced")
    extension.methods.add(method)
    method.addInstructions(
        0,
        """
            instance-of v0, p0, $row
            if-nez v0, :row
            $unwrap
            :none
            const/4 v0, 0x0
            return-object v0
            :row
            check-cast p0, $row
            invoke-static { p0 }, ${route.reader}
            move-result-object v0
            return-object v0
        """,
    )
}

/**
 * Sends every list the menu section hands its data builder through ProfileMenu first, by way of a
 * helper on the section's class, and fills the type stub. Everything is found first, so a build
 * missing any of it refuses before any code changes.
 */
internal fun hideProfileMenuRows() {
    val route = profileMenuRoute()
    val owner = mutableClassDefBy(route.method.definingClass)
    val builder = route.setter.definingClass
    val helper = ImmutableMethod(
        owner.type,
        PROFILE_MENU_HELPER,
        listOf(ImmutableMethodParameter(builder, null, null), ImmutableMethodParameter(LIST, null, null)),
        "V",
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(3),
    ).toMutable().apply {
        addInstructions(
            0,
            """
                invoke-static { p1 }, $PROFILE_MENU_ROWS
                move-result-object v0
                invoke-virtual { p0, v0 }, ${route.setter}
                return-void
            """,
        )
    }
    owner.methods.add(helper)
    val build = owner.findMutableMethodOf(route.method)
    for (index in route.calls) {
        val call = route.method.implementation!!.instructions.elementAt(index) as FiveRegisterInstruction
        build.replaceInstruction(
            index,
            "invoke-static { v${call.registerC}, v${call.registerD} }, ${owner.type}->$PROFILE_MENU_HELPER(${builder}$LIST)V",
        )
    }
    fillProfileMenuStub(route)
}
