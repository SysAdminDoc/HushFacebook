/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.font

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.readOnly

/**
 * Sends every [OBTAIN_LAYOUT] Facebook makes, the start of each text layout of more than one line,
 * to the extension's stand-in in [LAYOUT_CALLS]. The stand-in lays the text out in the paint the
 * extension picks: your own name at the top of the Menu in one small enough that no word of it breaks
 * (#605), anything else in Facebook's, and keeps that paint for the font padding (#96). Nameless, so
 * the patches that need it carry it: Use the system font and Hide Menu promotions.
 *
 * It sits in a file of its own so it's built before either of them asks for it. Declared below
 * useSystemFontPatch in that patch's file, it was still null when that patch listed its
 * dependencies, and the bundle wouldn't load.
 */
internal val textLayoutObtainPatch = patch {
    dependsOn(settingsPatch)

    execute {
        hookLayoutObtains()
    }
}

/** Sends each [OBTAIN_LAYOUT] outside the extension to its stand-in. Answers how many it sent. */
internal fun hookLayoutObtains(): Int {
    val owners = mutableListOf<String>()
    classDefForEachReferencing(types = listOf(LAYOUT_BUILDER)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        val obtains = classDef.methods.any { method ->
            method.implementation?.instructions?.any { layoutCall(it) == OBTAIN_LAYOUT } == true
        }
        if (obtains) owners += classDef.type
    }
    val sent = owners.sumOf { type -> mutableClassDefBy(type).methods.sumOf { it.sendLayoutObtains() } }
    if (sent == 0) throw PatchException("Text layouts: found no call of $OBTAIN_LAYOUT outside the extension")
    return sent
}

/** Sends each [OBTAIN_LAYOUT] this method makes to its stand-in, one instruction for one. Answers how many. */
internal fun MutableMethod.sendLayoutObtains(): Int {
    if (readOnly().implementation?.instructions?.any { layoutCall(it) == OBTAIN_LAYOUT } != true) return 0
    val sites = (implementation ?: return 0).instructions.withIndex()
        .filter { (_, instruction) -> layoutCall(instruction) == OBTAIN_LAYOUT }
    sites.forEach { (index, instruction) ->
        replaceInstruction(index, "${staticArguments(instruction, OBTAIN_LAYOUT)}, ${LAYOUT_CALLS.getValue(OBTAIN_LAYOUT)}")
    }
    return sites.size
}
