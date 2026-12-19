/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.downloads.reel

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.media.pip.sheetContext
import app.morphe.patches.facebook.misc.upsells.enumConstant
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #715: on each declared build, a reel's More sheet builder asks a helper for the Save photo
 * row first thing, with the sheet's context, the reel's video id and the row list in v0 to v2. The
 * helper asks the extension for a handler and draws the row with Facebook's own photo download
 * icon under its own id. Added after Copy caption's call, it runs before it, so the row lands
 * above Copy caption (and under Download, whose call goes in last).
 */
class ReelPhotoRowFixtureTest {
    private val list = "Ljava/util/List;"
    private val string = "Ljava/lang/String;"

    /** Every class [method] names or calls with, and its own parameter types. */
    private fun reachedBy(method: Method): Set<String> = method.implementation!!.instructions.flatMap { instruction ->
        when (val reference = (instruction as? ReferenceInstruction)?.reference) {
            is MethodReference -> listOf(reference.definingClass, reference.returnType) + reference.parameterTypes.map(CharSequence::toString)
            is FieldReference -> listOf(reference.definingClass, reference.type)
            is TypeReference -> listOf(reference.type)
            else -> emptyList()
        }
    }.plus(method.parameterTypes.map(CharSequence::toString)).filter { it.startsWith("L") }.toSet()

    private fun Method.calls() = implementation!!.instructions.mapNotNull {
        ((it as? ReferenceInstruction)?.reference as? MethodReference)?.toString()
    }

    private fun Method.fields() = implementation!!.instructions.mapNotNull {
        ((it as? ReferenceInstruction)?.reference as? FieldReference)?.toString()
    }

    @Test
    fun `a reel's More sheet asks for the Save photo row above Copy caption on each declared build`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val classes = mutableMapOf<String, ClassDef>()
                val sheetFixture = sheetFixture(bundle)
                val holder = sheetFixture.builderClass
                val builder = sheetFixture.builder
                // 585 builds the Clear mode row in a method of its own, which the builder calls.
                val reached = reachedBy(builder) + reachedBy(sheetFixture.row) + sheetFixture.row.definingClass
                FixtureDex.classes(bundle, reached).forEach { (type, classDef) -> classes.putIfAbsent(type, classDef) }
                val rowTypes = reached.mapNotNull(classes::get).flatMap { classDef ->
                    classDef.methods.filter { it.name == "<init>" }.flatMap { it.parameterTypes.map(CharSequence::toString) }
                }.toSet()
                FixtureDex.classes(bundle, rowTypes).forEach { (type, classDef) -> classes.putIfAbsent(type, classDef) }
                FixtureDex.classesHolding(bundle, OWN_DOWNLOAD_ROW).forEach { classes.putIfAbsent(it.type, it) }
                classes[holder.type] = holder
                classes[PHOTO_ROW_HANDLER] = ExtensionDex.classDef(PHOTO_ROW_HANDLER)
                classes[LENS_HANDLER] = ExtensionDex.classDef(LENS_HANDLER)
                classes[CAPTION_HANDLER] = ExtensionDex.classDef(CAPTION_HANDLER)

                val sheetOnly = PatchContexts.of(classes.values)
                val icons = sheetOnly.moreSheet("the fixture").iconWrap.parameterTypes.single().toString()
                val iconEnum = FixtureDex.classes(bundle, setOf(icons)).values.single()
                classes.putIfAbsent(iconEnum.type, iconEnum)
                // The build names the icon, so the row must not fall back to the download one.
                val photoIcon = enumConstant(iconEnum, PHOTO_ICON).toString()

                val context = PatchContexts.of(classes.values)
                val sheet = context.moreSheet("the fixture")
                val parameters = builder.parameterTypes.map(CharSequence::toString)
                assertEquals("$name: the builder takes one String, the video id", 1, parameters.count { it == string })

                // As the patch adds them: Copy caption first, then Save photo.
                context.addCaptionRow("the fixture", sheet)
                context.addReelPhotoRow("the fixture", sheet)

                val patchedClass = context.mutableClassDefBy(holder.type)
                val body = patchedClass.methods.single { it.name == builder.name && it.parameterTypes.size == builder.parameterTypes.size }
                    .implementation!!.instructions.toList()
                assertEquals("$name: four instructions added for each row", builder.implementation!!.instructions.count() + 8, body.size)
                val helperParameters = listOf(context.sheetContext(sheet).type, string, list)
                val photoCall = body[3] as RegisterRangeInstruction
                assertEquals("$name: the Save photo helper runs first, with the context, the video id and the list from v0 to v2",
                    "${builder.definingClass}->$PHOTO_ROW_HELPER(${helperParameters.joinToString("")})V 0 3",
                    "${(photoCall as ReferenceInstruction).reference} ${photoCall.startRegister} ${photoCall.registerCount}")
                val captionCall = body[7] as RegisterRangeInstruction
                assertEquals("$name: Copy caption's helper runs after it, so its row lands below",
                    "${builder.definingClass}->$CAPTION_ROW_HELPER(${helperParameters.joinToString("")})V",
                    (captionCall as ReferenceInstruction).reference.toString())

                val helper = patchedClass.methods.single { it.name == PHOTO_ROW_HELPER }
                val strings = helper.implementation!!.instructions.mapNotNull {
                    ((it as? ReferenceInstruction)?.reference as? StringReference)?.string
                }
                assertEquals("$name: the row's id", listOf(PHOTO_ROW_ID), strings)
                val icon = helper.fields().last()
                assertEquals("$name: the row draws Facebook's photo download icon", photoIcon, icon)
                assertNotEquals("$name: not the plain download icon", sheet.downloadIcon.toString(), icon)
                val calls = helper.calls()
                val asked = calls.indexOf("$PHOTO_ROW_HANDLER->forReel(Landroid/content/Context;$string)$PHOTO_ROW_HANDLER")
                val labelled = calls.indexOf("$PHOTO_ROW_HANDLER->label()$string")
                assertTrue("$name: the helper asks the handler, then the label: $calls", asked >= 0 && labelled > asked)
                assertTrue("$name: the helper builds Facebook's row: $calls", calls.any { it.startsWith("${sheet.row.definingClass}-><init>(") })
                assertTrue("$name: the helper adds it to the list: $calls", "$list->add(Ljava/lang/Object;)Z" in calls)

                val handler = context.mutableClassDefBy(PHOTO_ROW_HANDLER)
                assertEquals("$name: the handler takes the row's click", listOf(sheet.click), handler.interfaces.toList())
                assertTrue("$name: the handler answers the click's one method",
                    handler.methods.any { it.name == sheet.clickMethod && it.parameterTypes.isEmpty() && it.returnType == "V" })
                context.addLensRow("the fixture", sheet)
                val lens = patchedClass.methods.singleOrNull { it.name == "hushfacebookLensRow" }
                assertTrue("$name: no Copy text row", lens != null)
                assertTrue("$LENS_HANDLER->forReel(Landroid/content/Context;$string)$LENS_HANDLER" in lens!!.calls())
                assertTrue(sheet.click in context.mutableClassDefBy(LENS_HANDLER).interfaces)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
