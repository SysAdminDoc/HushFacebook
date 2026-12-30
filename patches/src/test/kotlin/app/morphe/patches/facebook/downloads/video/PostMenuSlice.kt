/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.downloads.video

import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.isStringTableCall
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import java.io.File

/**
 * The post menu's classes in one fixture build, sliced as See who shared's test slices them, and
 * where Facebook fills a post menu: what a patch that adds a row through [postMenu] needs in its
 * patch context. A test that uses it clears [VideoFeedStoryMenuFingerprint]'s match between builds.
 */
internal class PostMenuSlice(val classes: List<ClassDef>, val site: Method, val callIndex: Int, val props: String)

private const val VIDEO_MENU_HELPER = "VideoFeedStoryMenuHelper"

private fun Method.body(): List<Instruction> = implementation!!.instructions.toList()

private fun Method.parameters() = parameterTypes.map { it.toString() }

internal fun postMenuSlice(bundle: File): PostMenuSlice {
    val name = bundle.name
    val menus = FixtureDex.methodsWhere(bundle, { dex -> dex.stringSection.any { it == VIDEO_MENU_HELPER } }) { method ->
        val parameters = method.parameters()
        method.returnType == "V" && parameters.size >= 3 && parameters[0] == MENU && parameters[1] == VIEW &&
            parameters.last() == PLAYER_ORIGIN && holdsString(method, VIDEO_MENU_HELPER)
    }
    assertEquals("$name: the video feed's menu", 1, menus.size)
    val videoMenu = menus.single()
    val signature = videoMenu.parameters()
    val base = FixtureDex.classes(bundle, setOf(videoMenu.definingClass)).getValue(videoMenu.definingClass).superclass!!
    val baseClass = FixtureDex.classes(bundle, setOf(base)).getValue(base)
    val owners = setOf(base) + baseClass.interfaces
    fun fills(instruction: Instruction) = fillsPostMenu(instruction, baseClass, videoMenu.name, signature)
    val sites = FixtureDex.methodsWhere(bundle, { dex ->
        dex.methodSection.any { it.definingClass in owners && it.name == videoMenu.name }
    }) { method -> opensPostMenu(method, signature) && method.implementation?.instructions?.any(::fills) == true }
    assertEquals("$name: one place fills a post menu", 1, sites.size)
    val site = sites.single()
    val tables = videoMenu.body().filter(::isStringTableCall)
        .mapNotNull { ((it as? ReferenceInstruction)?.reference as? MethodReference)?.definingClass }.toSet()
    val types = setOf(videoMenu.definingClass, base, site.definingClass, signature[2], GRAPHQL_STORY,
        GRAPHQL_STORY_ATTACHMENT) + tables
    val classes = FixtureDex.classes(bundle, types)
    assertEquals("$name: post menu classes read", types, classes.keys)
    val called = videoMenu.body().mapNotNull { ((it as? ReferenceInstruction)?.reference as? MethodReference)?.definingClass } +
        videoMenu.body().filter { it.opcode == Opcode.NEW_INSTANCE }
            .map { ((it as ReferenceInstruction).reference as TypeReference).type }
    val helpers = FixtureDex.classes(bundle, called.toSet() - types)
    return PostMenuSlice(classes.values + helpers.values, site, site.body().indexOfFirst(::fills), signature[2])
}
