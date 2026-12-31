/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.analytics

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.chats.MEDIA_TRANSCODER
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Remove photo metadata's anchors in Hold back analytics uploads (#807), on both builds of every
 * declared Facebook version: each place is there once in the whole app, then the hooks go in on the real
 * classes, which also assembles their smali.
 */
class PhotoMetadataFixtureTest {
    @Test
    fun `each declared build has every place once and each hook goes first`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                check(bundle)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private fun check(bundle: File) {
        val name = bundle.name
        val classes = linkedMapOf<String, ClassDef>()
        fun keep(found: Iterable<ClassDef>) = found.forEach { classes.putIfAbsent(it.type, it) }

        // Every class of the app that could match goes in, so a second one shows as "found 2".
        for (string in listOf(STREAM_NAME, CAMERA_MODEL, PHOTO_PLACE, RESIZED_DETAILS)) keep(FixtureDex.classesHolding(bundle, string))
        keep(FixtureDex.classes(bundle, setOf(MEDIA_TRANSCODER, MEDIA_DATA)).values)
        FixtureDex.forEach(bundle) { dex -> keep(dex.classes.filter(::isFileBody).map { ImmutableClassDef.of(it) }) }
        var parent = classes.values.firstOrNull(::isFileBody)?.superclass
        assertNotNull("$name: no HTTP body of a file", parent)
        while (parent != null && parent != "Ljava/lang/Object;") {
            keep(FixtureDex.classesNaming(bundle, parent).filter { it.superclass == parent })
            val type = parent
            keep(FixtureDex.classes(bundle, setOf(type)).values)
            parent = classes[type]?.superclass
        }
        val content = classes.values.single(::isUploadContent)
        val users = FixtureDex.classesNaming(bundle, content.type)
        keep(users.filter { owner -> owner.methods.any { buildsContentFromAddress(it, content.type) } })

        val context = PatchContexts.of(classes.values)
        val missing = mutableListOf<String>()
        val anchors = findPhotoMetadataAnchors(missing)
        assertEquals("$name: missing", emptyList<String>(), missing)
        anchors!!
        assertEquals("$name: React Native's form data and a chat's attachments", 2, anchors.addressBodies.size)

        // Nobody else tells a content object how long it is, but for a file it asks itself.
        val length = content.instanceFields.single { it.type == "J" }.name
        for (method in users.filter { it.type != content.type }.flatMap { it.methods }) {
            val sets = method.code().any { step ->
                step.opcode == Opcode.IPUT_WIDE && step.field()?.let { it.definingClass == content.type && it.name == length } == true
            }
            if (sets) assertTrue("$name: ${method.definingClass}->${method.name} sets a length of its own",
                buildsContentFromAddress(method, content.type) || method.code().any { it.reference() == "Ljava/io/File;->length()J" })
        }

        val stock = (listOf(anchors.contentFromAddress, anchors.chatPhoto, anchors.chatPhotoAsync, anchors.camera, anchors.place))
            .associateWith { it.code().size }
        cleanPhotoUploads(anchors)
        fun patched(method: Method) = context.mutableClassDefBy(method.definingClass).findMutableMethodOf(method).code()
        fun starts(method: Method, hook: String) =
            assertEquals("$name: ${method.definingClass}->${method.name}", hook, patched(method)[0].reference())

        val constructors = anchors.content.methods.filter { it.name == "<init>" }
        assertEquals("$name: content constructors", 4, constructors.size)
        for (constructor in constructors) {
            val takesStream = constructor.parameterTypes.last().toString() == "Ljava/io/InputStream;"
            starts(constructor, if (takesStream) CLEAN_STREAM else CLEAN_FILE)
            assertEquals("$name: a length it's told", constructor.parameterTypes.last().toString() == "J",
                patched(constructor)[2].reference() == CLEAN_LENGTH)
        }
        starts(anchors.fileBody.methods.single { it.name == "<init>" }, CLEAN_FILE)
        starts(anchors.streamBody.methods.single { it.name == "<init>" }, CLEAN_STREAM)
        starts(anchors.contentFromAddress, CLEAN_ADDRESS)
        starts(anchors.chatPhoto, CLEAN_CHAT_PHOTO)
        starts(anchors.chatPhotoAsync, CLEAN_CHAT_PHOTO)
        starts(anchors.camera, LEAVE_DETAILS_OUT)
        starts(anchors.place, LEAVE_DETAILS_OUT)
        val added = mapOf(anchors.contentFromAddress to 2, anchors.chatPhoto to 2, anchors.chatPhotoAsync to 2, anchors.camera to 4,
            anchors.place to 5)
        for ((method, size) in stock) assertEquals("$name: ${method.name} keeps its code", size + added.getValue(method), patched(method).size)

        // Every address a body reads, in its writing and its length, comes back clean before it's used.
        for (reader in anchors.addressBodies.flatMap(::addressReaders)) {
            val code = patched(reader)
            val reads = code.indices.filter { code[it].opcode == Opcode.IGET_OBJECT && code[it].field()?.type == "Landroid/net/Uri;" }
            assertTrue("$name: ${reader.definingClass}->${reader.name} reads no address", reads.isNotEmpty())
            for (read in reads) {
                assertEquals("$name: ${reader.definingClass}->${reader.name} at $read", CLEAN_ADDRESS, code[read + 1].reference())
                assertEquals((code[read] as OneRegisterInstruction).registerA, (code[read + 2] as OneRegisterInstruction).registerA)
            }
        }
        val (note, write) = anchors.makerNote
        assertEquals("$name: the maker note", CLEAN_DETAILS, patched(note)[write].reference())
        assertEquals(MAKER_NOTE, patched(note)[write + 2].field()?.name)
        val (resized, read) = anchors.resized
        assertEquals("$name: the resized photo's details", CLEAN_DETAILS, patched(resized)[read + 1].reference())
        assertEquals("$name: Facebook still asks whether there are any", Opcode.IF_EQZ, patched(resized)[read + 3].opcode)
    }

    private fun Method.code(): List<Instruction> = implementation?.instructions?.toList().orEmpty()
    private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference?.toString()
    private fun Instruction.field() = (this as? ReferenceInstruction)?.reference as? FieldReference
}
