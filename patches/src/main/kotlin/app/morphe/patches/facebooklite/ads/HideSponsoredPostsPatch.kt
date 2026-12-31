/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Giving an ad no height, so it leaves no gap and the list the server updates by index keeps its
 * length, follows the README of BlazeFTL's FaceBook-Lite-Morphe, which does it in Lite's props
 * decoder. The anchors and the hook on the feed unit's own getHeight() are Hushfacebook's.
 */
package app.morphe.patches.facebooklite.ads

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebooklite.liteExtensionPatch
import app.morphe.patches.facebooklite.markLitePatched
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.superclassChain
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.ReferenceType
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

internal const val LITE_EXTENSION_CLASS = "Lapp/morphe/extension/facebooklite/ads/HideSponsoredPosts;"

/** Answers true for a feed unit whose category is the sponsored one. */
internal const val LITE_HIDE_SPONSORED = "$LITE_EXTENSION_CLASS->hide(Ljava/lang/String;I)Z"

/** Lite logs this when a session's first feed unit arrives, from the method that takes each unit. */
internal const val LITE_FIRST_FEED_UNIT = "nre_first_feed_unit_received"

/** The name of the feed category enum's ad constant, and one it always sits beside. */
internal const val LITE_SPONSORED_CATEGORY = "SPONSORED"
internal const val LITE_ORGANIC_CATEGORY = "ORGANIC"

private const val PARSE_INT = "Ljava/lang/Integer;->parseInt(Ljava/lang/String;)I"

/**
 * What the hook reads, found in the APK being patched. Every name here is Redex's and moves between
 * builds (arm64 and armeabi-v7a differ too), so each is found from kept names and literals:
 *
 * - the feed unit is the one parameter of the method that logs [LITE_FIRST_FEED_UNIT], and its
 *   [getHeight] is the one the feed lays out by;
 * - the feed category enum is the one whose constants include [LITE_SPONSORED_CATEGORY] and
 *   [LITE_ORGANIC_CATEGORY], and its one int field holds each category's number;
 * - the row factory parses a unit's category text with Integer.parseInt and compares it to each
 *   enum constant's number, which gives the category's field and the class holding it;
 * - the feed unit (or a superclass of it) holds that class in one field.
 */
internal data class LiteSponsoredSites(
    val unitClass: String,
    val getHeight: Method,
    val metadataField: FieldReference,
    val categoryField: FieldReference,
    val sponsoredCode: Int,
)

@Suppress("unused")
val hideSponsoredPostsInLitePatch = patch(
    name = "Hide sponsored posts in Lite",
    description = "Removes sponsored posts from Facebook Lite's news feed, with no gap left behind. On by " +
        "default. Turn it off on Lite's Hushfacebook settings page: hold Lite's icon and tap Hushfacebook. " +
        "Unpack Lite with Hush Unpacker before you patch it.",
    default = true,
) {
    category("Ads")
    dependsOn(liteExtensionPatch)
    compatibleWith(*AppCompatibilities.facebookLite())

    execute {
        val sites = hideLiteSponsoredUnits()
        // Ads Lite's feed labels "Sponsored" or "Ad" (#791), found as the feed list lays out its rows.
        fillLiteFeedStubs(hookLiteFeedLayout(sites.unitClass))
        // Reels stay as they are. This only counts the ones Lite itself marks as ads.
        hookLiteReelAds()
        markLitePatched("hideSponsoredPatched")
    }
}

/** Finds [LiteSponsoredSites] and puts the hook at the top of the feed unit's getHeight(). */
internal fun hideLiteSponsoredUnits(): LiteSponsoredSites {
    val sites = findLiteSponsoredSites()
    val method = mutableClassDefBy(sites.unitClass).methods.single { it.isGetHeight() }
    method.addInstructions(
        0,
        """
            iget-object v0, p0, ${sites.metadataField.smali()}
            if-eqz v0, :stock
            iget-object v0, v0, ${sites.categoryField.smali()}
            const v1, ${sites.sponsoredCode}
            invoke-static { v0, v1 }, $LITE_HIDE_SPONSORED
            move-result v0
            if-eqz v0, :stock
            const/4 v0, 0x0
            return v0
        """,
        ExternalLabel("stock", method.getInstruction(0)),
    )
    return sites
}

internal fun findLiteSponsoredSites(): LiteSponsoredSites {
    val unitClass = findFeedUnitClass()
    val unit = classDefBy(unitClass)
    val getHeight = unit.methods.filter { it.isGetHeight() }.singleOrNull()
        ?: throw PatchException("The feed unit $unitClass declares no getHeight() of its own")
    // Two locals for the hook, below p0 so a 4-bit form reaches them.
    val registers = getHeight.implementation!!.registerCount
    if (registers - 1 < 2 || registers - 1 > 15) {
        throw PatchException("$unitClass->getHeight() has ${registers - 1} locals, and the hook needs v0 and v1 with p0 in reach")
    }
    // The skip lands on getHeight()'s first instruction, so nothing else may branch onto it.
    var address = 0
    for (instruction in getHeight.code()) {
        if (instruction is SwitchPayload ||
            (instruction is OffsetInstruction && address + instruction.codeOffset == 0)
        ) {
            throw PatchException("Something in $unitClass->getHeight() branches onto its first instruction")
        }
        address += instruction.codeUnits
    }

    val enum = findCategoryEnum()
    val codeField = enum.fields.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == "I" }.singleOrNull()
        ?: throw PatchException("The feed category enum ${enum.type} has no single number field")
    val sponsoredCode = sponsoredCode(enum, codeField)

    val categoryField = findCategoryField(enum.type, codeField)
    val metadataClass = categoryField.definingClass
    val holders = superclassChain(unitClass).mapNotNull { classDefByOrNull(it) }.toList().flatMap { classDef ->
        classDef.fields.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == metadataClass }
    }
    val metadataField = holders.singleOrNull()
        ?: throw PatchException("The feed unit $unitClass holds ${holders.size} fields of $metadataClass, not one")
    return LiteSponsoredSites(unitClass, getHeight, metadataField, categoryField, sponsoredCode)
}

private fun Method.isGetHeight() =
    name == "getHeight" && parameterTypes.isEmpty() && returnType == "I" && implementation != null &&
        !AccessFlags.STATIC.isSet(accessFlags)

private fun Method.code(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

private fun Method.loadsString(string: String) =
    code().any { (it as? ReferenceInstruction)?.reference.let { ref -> ref is StringReference && ref.string == string } }

/** The field as smali names it, `Lowner;->name:Ltype;`. */
internal fun FieldReference.smali() = "$definingClass->$name:$type"

/** The first register a call passes, in either invoke form. */
private fun Instruction.firstArgument(): Int = when (this) {
    is FiveRegisterInstruction -> registerC
    is RegisterRangeInstruction -> startRegister
    else -> throw PatchException("$opcode is not a call")
}

internal fun Instruction.methodCall(): MethodReference? =
    if (opcode.referenceType == ReferenceType.METHOD) {
        (this as ReferenceInstruction).reference as MethodReference
    } else {
        null
    }

internal fun MethodReference.descriptor() = "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"

private fun findFeedUnitClass(): String {
    val takers = mutableListOf<Method>()
    classDefForEachReferencing(strings = listOf(LITE_FIRST_FEED_UNIT)) { classDef ->
        takers += classDef.methods.filter { it.loadsString(LITE_FIRST_FEED_UNIT) }
    }
    val taker = takers.singleOrNull()
        ?: throw PatchException("${takers.size} methods log $LITE_FIRST_FEED_UNIT, not one")
    val parameter = taker.parameterTypes.map { it.toString() }.singleOrNull()
        ?: throw PatchException("The method that logs $LITE_FIRST_FEED_UNIT takes ${taker.parameterTypes.size} parameters, not the one feed unit")
    if (!parameter.startsWith("L")) throw PatchException("The method that logs $LITE_FIRST_FEED_UNIT takes $parameter, not a feed unit")
    return parameter
}

private fun findCategoryEnum(): ClassDef {
    val enums = mutableListOf<ClassDef>()
    classDefForEachReferencing(strings = listOf(LITE_SPONSORED_CATEGORY)) { classDef ->
        if (classDef.superclass != "Ljava/lang/Enum;") return@classDefForEachReferencing
        val clinit = classDef.methods.firstOrNull { it.name == "<clinit>" } ?: return@classDefForEachReferencing
        if (clinit.loadsString(LITE_SPONSORED_CATEGORY) && clinit.loadsString(LITE_ORGANIC_CATEGORY)) enums += classDef
    }
    return enums.singleOrNull()
        ?: throw PatchException("${enums.size} enums hold $LITE_SPONSORED_CATEGORY and $LITE_ORGANIC_CATEGORY, not the one feed category enum")
}

/**
 * The number the enum gives its [LITE_SPONSORED_CATEGORY] constant: the constant the class
 * initializer hands the constructor in the place the constructor stores into [codeField].
 */
private fun sponsoredCode(enum: ClassDef, codeField: FieldReference): Int {
    val constructors = enum.methods.filter { it.name == "<init>" && it.implementation != null }
    val constructor = constructors.singleOrNull()
        ?: throw PatchException("The feed category enum ${enum.type} has ${constructors.size} constructors, not one")
    val store = constructor.code().singleOrNull {
        it.opcode == Opcode.IPUT && ((it as ReferenceInstruction).reference as FieldReference).name == codeField.name
    } as? TwoRegisterInstruction
        ?: throw PatchException("The feed category enum's constructor doesn't store its number once")
    val parameterRegisters = 1 + constructor.parameterTypes.sumOf { type -> if (type == "J" || type == "D") 2 else 1 }
    val argument = store.registerA - (constructor.implementation!!.registerCount - parameterRegisters)
    if (argument < 1) throw PatchException("The feed category enum's number isn't a constructor argument")

    val clinit = enum.methods.single { it.name == "<clinit>" }.code()
    val named = clinit.indexOfFirst {
        ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == LITE_SPONSORED_CATEGORY
    }
    val call = (named + 1 until clinit.size).firstOrNull { index ->
        val target = clinit[index].methodCall()
        clinit[index].opcode.let { it == Opcode.INVOKE_DIRECT || it == Opcode.INVOKE_DIRECT_RANGE } &&
            target != null && target.definingClass == enum.type && target.name == "<init>"
    } ?: throw PatchException("The feed category enum never builds its $LITE_SPONSORED_CATEGORY constant")
    val register = when (val invoke = clinit[call]) {
        is FiveRegisterInstruction -> listOf(
            invoke.registerC, invoke.registerD, invoke.registerE, invoke.registerF, invoke.registerG,
        ).take(invoke.registerCount)[argument]
        is RegisterRangeInstruction -> invoke.startRegister + argument
        else -> throw PatchException("The feed category enum builds $LITE_SPONSORED_CATEGORY with an unknown call")
    }
    for (index in call - 1 downTo 0) {
        val instruction = clinit[index]
        if (!instruction.opcode.setsRegister() || (instruction as? OneRegisterInstruction)?.registerA != register) continue
        return (instruction as? NarrowLiteralInstruction)?.narrowLiteral
            ?: throw PatchException("The feed category enum's $LITE_SPONSORED_CATEGORY number isn't a constant")
    }
    throw PatchException("The feed category enum's $LITE_SPONSORED_CATEGORY number is never set")
}

/**
 * The field the row factory parses as a feed unit's category: the String read into the register
 * Integer.parseInt takes, in the method that then compares it with the enum's numbers.
 */
private fun findCategoryField(enumType: String, codeField: FieldReference): FieldReference {
    val found = mutableSetOf<String>()
    var field: FieldReference? = null
    classDefForEachReferencing(types = listOf(enumType)) { classDef ->
        for (method in classDef.methods) {
            val code = method.code()
            val readsNumbers = code.any {
                it.opcode == Opcode.IGET && ((it as ReferenceInstruction).reference as FieldReference).let { read ->
                    read.definingClass == enumType && read.name == codeField.name
                }
            }
            if (!readsNumbers) continue
            for ((index, instruction) in code.withIndex()) {
                val call = instruction.methodCall() ?: continue
                if (call.descriptor() != PARSE_INT) continue
                val register = instruction.firstArgument()
                val source = (index - 1 downTo 0).map { code[it] }.firstOrNull {
                    it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == register
                } ?: continue
                if (source.opcode != Opcode.IGET_OBJECT) continue
                val read = (source as ReferenceInstruction).reference as FieldReference
                if (read.type != "Ljava/lang/String;") continue
                found += "${read.definingClass}->${read.name}"
                field = read
            }
        }
    }
    if (found.size != 1) throw PatchException("The feed rows parse ${found.size} category fields, not one: $found")
    return field!!
}
