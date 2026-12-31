/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.analytics

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.chats.MEDIA_TRANSCODER
import app.morphe.patches.facebook.chats.isPhotoTranscode
import app.morphe.patches.facebook.chats.isPhotoTranscodeAsync
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.layout.theme.branchTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import app.morphe.util.superclassChain
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * Where a photo goes into an upload, and where Facebook sends what it read from one beside it, on
 * 591 (#807). Both ABIs have the same shapes.
 *
 * Facebook's image resizer copies about 19 EXIF tags from the original into the smaller file it
 * makes (the GPS ones, Make, Model, DateTime), and a photo it leaves alone goes up as it is. So the
 * file is cleaned at the last step they share, the body an upload reads it through:
 *
 * - The resumable upload's content object, which every photo and video post, story, comment photo
 *   and Marketplace photo goes through. It's built from a File or an InputStream, and its stream
 *   constructor names the upload `stream-` and the stream's hash. One static helper builds it
 *   from an address and sets the length it was told over the stream's, so that one gets a clean
 *   address first.
 * - The older photo, profile picture and cover photo methods' HTTP body, `(File, String, String)`,
 *   which asks the file its length first.
 * - Two more bodies on the same base that open an address with the ContentResolver as they write:
 *   React Native's form data and a chat's attachments. And one that's handed a JPEG's stream, for
 *   the photos of an identity check.
 * - DefaultMediaTranscoder's two photo methods, for a chat's photo. One of the transcoders behind
 *   them hands the original's bytes to native code.
 *
 * Beside the file, the composer packs the camera model, maker note, user comment, serial number and
 * image id into the post (`exif_tag_model`), and every MediaData carries the photo's maker note, which
 * the post's own parameters take over. It asks for nearby places with the photo's own position (a
 * Location named `photo-exif`), and a camera roll photo carries its tags as `exif_map_data`.
 */
private const val PHOTO_METADATA = "$EXTENSION_PACKAGE/misc/PhotoMetadata;"
internal const val CLEAN_FILE = "$PHOTO_METADATA->file(Ljava/io/File;)Ljava/io/File;"
internal const val CLEAN_LENGTH = "$PHOTO_METADATA->length(Ljava/io/File;Ljava/lang/String;J)J"
internal const val CLEAN_STREAM = "$PHOTO_METADATA->stream(Ljava/io/InputStream;)Ljava/io/InputStream;"
internal const val CLEAN_ADDRESS = "$PHOTO_METADATA->uri(Landroid/net/Uri;)Landroid/net/Uri;"
internal const val CLEAN_CHAT_PHOTO = "$PHOTO_METADATA->chatPhoto(Ljava/lang/String;)Ljava/lang/String;"
internal const val LEAVE_DETAILS_OUT = "$PHOTO_METADATA->leavesDetailsOut()Z"
internal const val CLEAN_DETAILS = "$PHOTO_METADATA->details(Ljava/lang/String;)Ljava/lang/String;"

/** The start of the name an upload read from a stream gets. */
internal const val STREAM_NAME = "stream-"
internal const val CAMERA_MODEL = "exif_tag_model"
internal const val PHOTO_PLACE = "photo-exif"
internal const val RESIZED_DETAILS = "exif_map_data"
internal const val RESIZER_RESULT = "Lcom/facebook/camerarollprocessor/uploadercore/ResizerResult;"
internal const val MEDIA_DATA = "Lcom/facebook/ipc/media/data/MediaData;"
internal const val MAKER_NOTE = "photoMakerNote"

private const val FILE = "Ljava/io/File;"
private const val STRING = "Ljava/lang/String;"
private const val STREAM = "Ljava/io/InputStream;"
private const val OUTPUT = "Ljava/io/OutputStream;"
private const val ADDRESS = "Landroid/net/Uri;"
private const val RESOLVER = "Landroid/content/ContentResolver;"
private const val MEDIA_ITEM = "Lcom/facebook/ipc/media/MediaItem;"
private const val SESSION = "Lcom/facebook/auth/usersession/FbUserSession;"

/** What each hook goes into, all found before anything changes. */
internal class PhotoMetadataAnchors(
    /** The resumable upload's content object. */
    val content: ClassDef,
    /** The static method that builds one from an address and a length. */
    val contentFromAddress: Method,
    /** The HTTP body that sends a file. */
    val fileBody: ClassDef,
    /** The HTTP bodies that send an address. */
    val addressBodies: List<ClassDef>,
    /** The HTTP body that sends a JPEG's stream. */
    val streamBody: ClassDef,
    val chatPhoto: Method,
    val chatPhotoAsync: Method,
    /** Where the composer packs the camera's details. */
    val camera: Method,
    /** Where a MediaData takes its maker note from its builder, and the index of the write of it. */
    val makerNote: Pair<Method, Int>,
    /** Where the composer reads a photo's position. */
    val place: Method,
    /** Where a camera roll photo's tags go into its upload, and the index of the read of them. */
    val resized: Pair<Method, Int>,
)

private fun Method.takes() = parameterTypes.map(Any::toString)
private fun Method.code() = implementation?.instructions?.toList().orEmpty()
private fun Method.isStatic() = AccessFlags.STATIC.isSet(accessFlags)
private fun ClassDef.constructors() = methods.filter { it.name == "<init>" && it.implementation != null }
private fun Instruction.call() = (this as? ReferenceInstruction)?.reference as? MethodReference
private fun Instruction.field() = (this as? ReferenceInstruction)?.reference as? FieldReference
private fun Instruction.string() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

/** The parameters of the content object's constructors, which each get a hook of their own. */
private val CONTENT_FROM = setOf(
    listOf(FILE, STRING), listOf(FILE, STRING, "J"), listOf(FILE, STRING, STRING), listOf(STRING, STRING, STREAM),
)

/** Whether [owner] is the resumable upload's content object, built only in the ways the hooks know. */
internal fun isUploadContent(owner: ClassDef): Boolean {
    val constructors = owner.constructors()
    return constructors.map { it.takes() }.toSet() == CONTENT_FROM &&
        constructors.single { it.takes().last() == STREAM }.let { holdsString(it, STREAM_NAME) } &&
        owner.instanceFields.map { it.type }.containsAll(listOf("J", FILE, STREAM))
}

/** Whether [method] builds a [content] object from an address and the length it's told. */
internal fun buildsContentFromAddress(method: Method, content: String): Boolean =
    method.isStatic() && method.implementation != null && method.returnType == content &&
        method.takes() == listOf("Landroid/content/Context;", ADDRESS, STRING, "J")

private fun ClassDef.writers() = methods.filter {
    !it.isStatic() && it.implementation != null && it.returnType == "V" && it.takes() == listOf(OUTPUT)
}

/** Whether [owner] is the HTTP body that sends a file: its one constructor asks the file its length. */
internal fun isFileBody(owner: ClassDef): Boolean {
    if (owner.superclass == "Ljava/lang/Object;") return false
    val constructor = owner.constructors().singleOrNull() ?: return false
    return owner.writers().size == 1 && constructor.takes() == listOf(FILE, STRING, STRING) &&
        constructor.code().any { it.call().toString() == "$FILE->length()J" }
}

/** Whether [owner] sends an address, which it opens with the ContentResolver as it writes. */
internal fun isAddressBody(owner: ClassDef): Boolean = owner.writers().singleOrNull()?.let { writer ->
    addressReads(writer).isNotEmpty() &&
        writer.code().any { it.call().toString() == "$RESOLVER->openInputStream($ADDRESS)$STREAM" }
} == true

/** Whether [owner] sends a JPEG it's handed as a stream. */
internal fun isPhotoStreamBody(owner: ClassDef): Boolean {
    val constructor = owner.constructors().singleOrNull() ?: return false
    return constructor.takes() == listOf(STREAM, STRING) && holdsString(constructor, "image/jpeg")
}

/** The indexes in [method] of the reads of a field that holds an address. */
internal fun addressReads(method: Method): List<Int> = method.code().withIndex()
    .filter { (_, step) -> step.opcode == Opcode.IGET_OBJECT && step.field()?.type == ADDRESS }.map { it.index }

/** The methods of an address body that read its address: its length and its writing. */
internal fun addressReaders(body: ClassDef): List<Method> = body.methods.filter {
    !it.isStatic() && it.name != "<init>" && (it.returnType == "J" && it.takes().isEmpty() || it.takes() == listOf(OUTPUT)) &&
        addressReads(it).isNotEmpty()
}

/** Whether [method] is where the composer packs a photo's camera details into its MediaItem. */
internal fun packsCamera(method: Method): Boolean = !method.isStatic() && method.returnType == MEDIA_ITEM &&
    method.takes() == listOf(SESSION, MEDIA_ITEM) && holdsString(method, CAMERA_MODEL)

/**
 * The index in [method] of the write of [MAKER_NOTE], when [method] is the MediaData constructor that
 * copies it out of a builder in the step before. Null otherwise.
 */
internal fun makerNoteCopy(method: Method): Int? {
    val builder = method.takes().singleOrNull().takeIf { method.name == "<init>" } ?: return null
    val code = method.code()
    val write = code.indices.singleOrNull {
        code[it].opcode == Opcode.IPUT_OBJECT && code[it].field()?.definingClass == MEDIA_DATA && code[it].field()?.name == MAKER_NOTE
    } ?: return null
    val read = code.getOrNull(write - 1) as? TwoRegisterInstruction ?: return null
    val field = code[write - 1].field()
    return write.takeIf {
        code[write - 1].opcode == Opcode.IGET_OBJECT && field?.definingClass == builder && field.type == STRING &&
            read.registerA == (code[write] as TwoRegisterInstruction).registerA && write !in branchTargets(code)
    }
}

/** Whether [method] is where the composer reads a chosen photo's position. */
internal fun readsPlace(method: Method): Boolean =
    method.returnType == "Landroid/location/Location;" && holdsString(method, PHOTO_PLACE)

/**
 * The index of the read of a resized photo's tags in [method]: the last String read from the
 * resizer's result into the register that's put under [RESIZED_DETAILS]. Null when that isn't there
 * once, or something jumps between the read and the put.
 */
internal fun resizedDetails(method: Method): Int? {
    val code = method.code()
    val name = code.indices.singleOrNull { code[it].string() == RESIZED_DETAILS } ?: return null
    val key = (code[name] as OneRegisterInstruction).registerA
    val put = code.getOrNull(name + 1) as? FiveRegisterInstruction ?: return null
    if (code[name + 1].call()?.name != "put" || put.registerCount != 3 || put.registerD != key) return null
    val read = (name - 1 downTo 0).firstOrNull {
        code[it].opcode.setsRegister() && (code[it] as? OneRegisterInstruction)?.registerA == put.registerE
    } ?: return null
    val field = code[read].field()
    val targets = branchTargets(code)
    return read.takeIf {
        code[read].opcode == Opcode.IGET_OBJECT && field?.definingClass == RESIZER_RESULT && field.type == STRING &&
            (read + 1..name + 1).none { step -> step in targets }
    }
}

/** Finds every place, or adds what's not there once to [missing] and answers null. */
internal fun findPhotoMetadataAnchors(missing: MutableList<String>): PhotoMetadataAnchors? {
    fun <T> one(what: String, matches: List<T>): T? {
        if (matches.size == 1) return matches.single()
        missing += "$what (found ${matches.size})"
        return null
    }
    fun named(string: String) = classDefByStrings(string, StringComparisonType.EQUALS).toList()

    val content = one("the upload's content object", named(STREAM_NAME).filter(::isUploadContent))
    val contentFromAddress = one("the upload content built from an address", content?.let {
        val builders = mutableListOf<Method>()
        classDefForEachReferencing(types = listOf(it.type)) { owner ->
            owner.methods.filterTo(builders) { method -> buildsContentFromAddress(method, it.type) }
        }
        builders
    }.orEmpty())
    val files = mutableListOf<ClassDef>()
    classDefForEachReferencing(types = listOf(OUTPUT)) { if (isFileBody(it)) files += it }
    val fileBody = one("the HTTP body of a file", files)
    val bodies = fileBody?.let { superclassChain(it.type).filter { type -> type != "Ljava/lang/Object;" }.last() }
    val others = mutableListOf<ClassDef>()
    if (bodies != null) classDefForEachReferencing(types = listOf(bodies)) { if (it.superclass == bodies) others += it }
    val addressBodies = others.filter(::isAddressBody)
    if (addressBodies.isEmpty()) missing += "the HTTP bodies of an address"
    val streamBody = one("the HTTP body of a photo's stream", others.filter(::isPhotoStreamBody))
    val transcoder = classDefByOrNull(MEDIA_TRANSCODER)
    val chatPhoto = one("a chat's photo transcode", transcoder?.methods?.filter(::isPhotoTranscode).orEmpty())
    val chatPhotoAsync = one("a chat's async photo transcode", transcoder?.methods?.filter(::isPhotoTranscodeAsync).orEmpty())
    val camera = one("the composer's camera details", named(CAMERA_MODEL).flatMap { it.methods.filter(::packsCamera) })
    val makerNote = one("the maker note of a MediaData", classDefByOrNull(MEDIA_DATA)?.methods?.mapNotNull { method ->
        makerNoteCopy(method)?.let { method to it }
    }.orEmpty())
    val place = one("the composer's photo position", named(PHOTO_PLACE).flatMap { it.methods.filter(::readsPlace) })
    val resized = one("the resized photo's details", named(RESIZED_DETAILS).flatMap { owner ->
        owner.methods.mapNotNull { method -> resizedDetails(method)?.let { method to it } }
    })
    return PhotoMetadataAnchors(
        content ?: return null, contentFromAddress ?: return null, fileBody ?: return null,
        addressBodies.ifEmpty { return null }, streamBody ?: return null, chatPhoto ?: return null,
        chatPhotoAsync ?: return null, camera ?: return null, makerNote ?: return null, place ?: return null,
        resized ?: return null,
    )
}

/** Hands parameter [register] to [hook] before anything reads it, and puts the answer in its place. */
internal fun MutableMethod.cleanParameter(register: Int, hook: String) = addInstructions(
    0,
    """
        invoke-static/range { p$register .. p$register }, $hook
        move-result-object p$register
    """,
)

/** Gives a content constructor its clean file or stream, and the clean file's length where it's told one. */
internal fun MutableMethod.cleanContent() {
    val parameters = takes()
    when {
        parameters.last() == STREAM -> cleanParameter(3, CLEAN_STREAM)
        parameters.last() == "J" -> addInstructions(
            0,
            """
                invoke-static/range { p1 .. p1 }, $CLEAN_FILE
                move-result-object p1
                invoke-static/range { p1 .. p4 }, $CLEAN_LENGTH
                move-result-wide p3
            """,
        )
        else -> cleanParameter(1, CLEAN_FILE)
    }
}

/** Passes each address this method reads through [CLEAN_ADDRESS]. */
internal fun MutableMethod.cleanAddresses() {
    val targets = branchTargets(implementation!!.instructions.toList())
    addressReads(this).asReversed().forEach { index ->
        if (index + 1 in targets) throw PatchException("$PATCH: something jumps past an address read in $definingClass->$name")
        val address = getInstruction<TwoRegisterInstruction>(index).registerA
        addInstructions(
            index + 1,
            """
                invoke-static/range { v$address .. v$address }, $CLEAN_ADDRESS
                move-result-object v$address
            """,
        )
    }
}

/** Answers the MediaItem as it came while the switch is on, without the camera's details. */
internal fun MutableMethod.leaveCameraOut() {
    requireLocals(PATCH, 1)
    addInstructions(
        0,
        """
            invoke-static { }, $LEAVE_DETAILS_OUT
            move-result v0
            if-eqz v0, :stock
            return-object p2
        """,
        ExternalLabel("stock", getInstruction(0)),
    )
}

/** Answers no position while the switch is on, as for photos that have none. */
internal fun MutableMethod.leavePlaceOut() {
    requireLocals(PATCH, 1)
    addInstructions(
        0,
        """
            invoke-static { }, $LEAVE_DETAILS_OUT
            move-result v0
            if-eqz v0, :stock
            const/4 v0, 0x0
            return-object v0
        """,
        ExternalLabel("stock", getInstruction(0)),
    )
}

/** Passes the text that the instruction at [index] reads or writes through [CLEAN_DETAILS], [at] a place where it's held. */
internal fun MutableMethod.leaveTextOut(index: Int, at: Int) {
    val details = getInstruction<TwoRegisterInstruction>(index).registerA
    addInstructions(
        at,
        """
            invoke-static/range { v$details .. v$details }, $CLEAN_DETAILS
            move-result-object v$details
        """,
    )
}

/** Puts every hook in. */
internal fun cleanPhotoUploads(anchors: PhotoMetadataAnchors) {
    fun mutable(method: Method) = mutableClassDefBy(method.definingClass).findMutableMethodOf(method)
    anchors.content.constructors().forEach { mutable(it).cleanContent() }
    mutable(anchors.contentFromAddress).cleanParameter(1, CLEAN_ADDRESS)
    mutable(anchors.fileBody.constructors().single()).cleanParameter(1, CLEAN_FILE)
    anchors.addressBodies.flatMap(::addressReaders).forEach { mutable(it).cleanAddresses() }
    mutable(anchors.streamBody.constructors().single()).cleanParameter(1, CLEAN_STREAM)
    mutable(anchors.chatPhoto).cleanParameter(1, CLEAN_CHAT_PHOTO)
    mutable(anchors.chatPhotoAsync).cleanParameter(1, CLEAN_CHAT_PHOTO)
    mutable(anchors.camera).leaveCameraOut()
    mutable(anchors.place).leavePlaceOut()
    // The text is in hand before the write, and after the read. Facebook skips the put for null.
    anchors.makerNote.let { (method, write) -> mutable(method).leaveTextOut(write, at = write) }
    anchors.resized.let { (method, read) -> mutable(method).leaveTextOut(read, at = read + 1) }
}
