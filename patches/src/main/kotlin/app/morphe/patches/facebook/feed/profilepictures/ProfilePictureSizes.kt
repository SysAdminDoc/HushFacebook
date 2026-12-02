/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.profilepictures

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.misc.extension.requireParameterIntact
import app.morphe.patches.facebook.misc.extension.requireThisIntact
import app.morphe.patches.facebook.media.buffer.jumpTargets
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findFreeRegister
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * Profile picture size and shape on posts and comments (#633). Read from 588, 2026-11-29, arm64;
 * the obfuscated names here are for reviewers, the code never writes one down.
 *
 * - A post header's picture size is Facebook's picture size enum (LX/02po;, SIZE_16 up to
 *   SIZE_172, each holding its sizeDip), held in a field named actorSize by the header's kind
 *   (LX/02pn;: DEFAULT 40, SMALL 32, INNER 28, RESPONSIVE_POST 20) and by two header models
 *   (LX/0E6b;, LX/04PI;). The header (LX/09BS;->render) sizes the picture's slot from that sizeDip,
 *   its subtitle premeasure reads it too, and the photo builder below hands it to the photo. Sizing
 *   only the photo drew a 72 over the name and time, still placed beside a 40 slot, so every read
 *   of an actorSize field of that enum goes through the hook, which all of them read the same.
 * - A post header's picture is a design system profile photo whose builder (LX/06Fa;, built as
 *   LX/02s5; by LX/02wA;->A0B, the one method holding the FDSPostHeaderActor caller name and the
 *   profile_photo_builder_setup trace) takes its size from the actor size above (the builder's
 *   setter copies its sizeDip into an int field) and its shape from the header's actor type (a
 *   field whose enum holds the fdsShapeType: ACTOR round, NON_ACTOR the rounded square of a Page).
 *   Both ways A0B builds it, straight or through a lambda, meet at its one return, so the shape
 *   hook sits there.
 * - The builder's render (LX/06Fa;->A14) lets a ring model's Integer (LX/02sA;->A04, from the header
 *   model's own size) override that size. When it's set, the hook makes the ring model again with
 *   that Integer sized the same way, every other value carried over from the constructor's own
 *   parameter to field map.
 * - A comment's picture sizes come from the comment styling resolver (LX/0DeK;, the class holding
 *   "CommentStylingResolver"): a float field for a comment's picture, 40 when the theme has none,
 *   and one for a reply's, read in the block the "Failed to get threaded profile picture size
 *   dimension" log guards. The resolver is made as comments render, so a hook before each of its
 *   constructor's returns sizes both.
 * - The comment's picture (LX/0DpE;->A00, holding "CommentComponentHelper.createActorPic") turns that
 *   float into Facebook's picture size enum (one with a dp field), mapping only 24 and 32 and
 *   drawing everything else at 40, and takes its shape from the actor shape enum (NON_ACTOR and
 *   ACTOR). Right before it makes the photo, both go through the extension, which looks a picked
 *   size up by name.
 * - A reel's author line (LX/08yM;->A1B, the one method holding the blank picture trace) reads its
 *   picture's width and height in dp from two int fields of its own, read one after the other at its
 *   top (LX/08yM;->A02 and A01, which its builder sets to 32, 36 or 40 by where the reel plays), and
 *   hands them to whichever of its five picture builders it picks. Facebook leaves the picture out
 *   with a flag of its viewer config (VDDViewerUIConfig's A07): an if-nez on it jumps to code that
 *   nulls the picture, and a second if-nez on it skips the 6dp gap after the picture. Both size reads
 *   and the first if-nez go through the extension, so the reels switch takes Facebook's own layout.
 */

private const val PATCH = "Hide profile pictures"

internal const val POST_ACTOR_SIZE = "$PROFILE_PICTURES->postActorSize(Ljava/lang/Object;)Ljava/lang/Object;"
internal const val POST_PICTURE_OVERRIDE = "$PROFILE_PICTURES->postPictureOverride(Ljava/lang/Integer;)Ljava/lang/Integer;"
internal const val POST_PICTURE_SHAPE = "$PROFILE_PICTURES->postPictureShape(Ljava/lang/Object;)Ljava/lang/Object;"
internal const val COMMENT_PICTURE_DP = "$PROFILE_PICTURES->commentPictureDp(F)F"
internal const val REPLY_PICTURE_DP = "$PROFILE_PICTURES->replyPictureDp(F)F"
internal const val COMMENT_PICTURE_SIZE = "$PROFILE_PICTURES->commentPictureSize(Ljava/lang/Object;F)Ljava/lang/Object;"
internal const val COMMENT_PICTURE_SHAPE = "$PROFILE_PICTURES->commentPictureShape(Ljava/lang/Object;)Ljava/lang/Object;"
internal const val REEL_PICTURE_DP = "$PROFILE_PICTURES->reelPictureDp(I)I"
internal const val REEL_PICTURE_HIDDEN = "$PROFILE_PICTURES->reelPictureHidden(Z)Z"

/** The trace a reel's author line names the stand-in it draws for a missing picture. */
internal const val REEL_BLANK_PICTURE = "FbShortsViewerVideoAuthorComponentSpec:placeholder_only_for_blank_pfp"

/** The caller name and trace the post header's photo builder holds. */
internal const val POST_PHOTO_CALLER = "FDSPostHeaderActor"
internal const val POST_PHOTO_TRACE = "profile_photo_builder_setup"

/** What the comment styling resolver logs when a reply's picture size can't be read. */
internal const val REPLY_SIZE_FAILURE = "Failed to get threaded profile picture size dimension"

/** The trace the comment's picture opens. */
internal const val COMMENT_PHOTO_TRACE = "CommentComponentHelper.createActorPic"

/** The field a post header's kind and models hold its picture size in. */
internal const val ACTOR_SIZE = "actorSize"

/** The actor size model's field in dp, the shape enum's field, the size enum's field and the square shape. */
internal const val SIZE_DIP = "sizeDip"
private const val SHAPE_TYPE = "fdsShapeType"
private const val SIZE_DP = "dp"
private const val SQUARE_SHAPE = "NON_ACTOR"

/** 40f, what the resolver gives a comment's picture when the theme names no size. */
private const val COMMENT_DEFAULT_BITS = 0x42200000

private val GOTOS = setOf(Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32)

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

private fun Method.code() = implementation?.instructions?.toList() ?: emptyList()

private fun Instruction.field() = (this as ReferenceInstruction).reference as FieldReference

private fun Instruction.method() = (this as ReferenceInstruction).reference as MethodReference

private fun Instruction.string() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

private fun FieldReference.same(other: FieldReference) =
    definingClass == other.definingClass && name == other.name && type == other.type

/** [this] as smali names it. */
private fun FieldReference.smali() = "$definingClass->$name:$type"

/** The one method of the app holding every one of [strings]. */
private fun BytecodePatchContext.methodHoldingAll(what: String, vararg strings: String): Method {
    val found = classDefByStrings(strings.first(), StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .flatMap { classDef -> classDef.methods.filter { method -> strings.all { holdsString(method, it) } } }
    return found.singleOrNull() ?: refuse("expected one $what holding \"${strings.joinToString("\", \"")}\", found ${found.size}")
}

private fun BytecodePatchContext.classOf(type: String, what: String): ClassDef =
    classDefByOrNull(type) ?: refuse("$type, $what, isn't in this APK")

/**
 * Where a post header's photo builder is handed back: the check-cast right before the method's one
 * return, which both ways of building it meet at, and the builder's register.
 */
internal data class PostPhotoSite(
    val at: Int,
    val register: Int,
    /** The type the method casts the photo builder to before it hands it back. */
    val type: String,
    val size: FieldReference,
    /** Facebook's picture size enum, the type whose sizeDip the builder's size comes from. */
    val sizeType: String,
    val shape: FieldReference,
    val ring: FieldReference,
    val ringSize: FieldReference,
    /** The ring constructor, as smali names it. */
    val ringInit: String,
    /** The field each of the ring constructor's parameters goes into, in order. */
    val ringFields: List<FieldReference>,
)

internal fun BytecodePatchContext.postPhotoSite(builder: Method): PostPhotoSite {
    val code = builder.code()
    val returns = code.indices.filter { code[it].opcode == Opcode.RETURN_OBJECT }
    val returnAt = returns.singleOrNull() ?: refuse("the post header's photo builder returns ${returns.size} times, not once")
    val register = (code[returnAt] as OneRegisterInstruction).registerA
    val at = returnAt - 1
    if (code.getOrNull(at)?.opcode != Opcode.CHECK_CAST || (code[at] as OneRegisterInstruction).registerA != register) {
        refuse("the post header's photo builder doesn't cast the photo right before it returns it")
    }

    // The size: what the builder's actor size setter copies from the model's sizeDip.
    val sizes = code.filter { it.opcode == Opcode.INVOKE_VIRTUAL && it.method().parameterTypes.size == 1 }.mapNotNull { call ->
        val reference = call.method()
        val setter = classDefByOrNull(reference.definingClass)?.methods?.singleOrNull {
            it.name == reference.name && it.parameterTypes.map(CharSequence::toString) == reference.parameterTypes.map(CharSequence::toString)
        } ?: return@mapNotNull null
        val body = setter.code()
        body.indices.firstNotNullOfOrNull { index ->
            val read = body[index]
            val write = body.getOrNull(index + 1)
            if (read.opcode == Opcode.IGET && read.field().name == SIZE_DIP && write?.opcode == Opcode.IPUT &&
                (write as TwoRegisterInstruction).registerA == (read as TwoRegisterInstruction).registerA
            ) write.field() to read.field().definingClass else null
        }
    }.distinctBy { (field, enum) -> "$field $enum" }
    val (size, sizeType) = sizes.singleOrNull()
        ?: refuse("the post header's photo builder sets ${sizes.size} picture sizes from a sizeDip, not one")

    // The shape: the field the builder gets an enum holding the fdsShapeType in.
    val shapes = code.filter { it.opcode == Opcode.IPUT_OBJECT && it.field().definingClass == size.definingClass }
        .map { it.field() }.distinctBy { it.toString() }
        .filter { field -> classDefByOrNull(field.type)?.fields?.any { it.name == SHAPE_TYPE } == true }
    val shape = shapes.singleOrNull() ?: refuse("the post header's photo builder sets ${shapes.size} picture shapes, not one")

    // The ring's size override: read in the builder's own class and copied over the size.
    val builderClass = classOf(size.definingClass, "the profile photo builder")
    val overrides = builderClass.methods.flatMap { method ->
        val body = method.code()
        body.indices.mapNotNull { index ->
            if (index < 6 || body[index].opcode != Opcode.IPUT || !body[index].field().same(size)) return@mapNotNull null
            val value = body[index - 4]
            val holder = body[index - 6]
            val ok = body[index - 1].opcode == Opcode.MOVE_RESULT && body[index - 2].opcode == Opcode.INVOKE_VIRTUAL &&
                body[index - 2].method().name == "intValue" && body[index - 3].opcode == Opcode.IF_EQZ &&
                value.opcode == Opcode.IGET_OBJECT && value.field().type == "Ljava/lang/Integer;" &&
                body[index - 5].opcode == Opcode.IF_EQZ && holder.opcode == Opcode.IGET_OBJECT &&
                holder.field().definingClass == size.definingClass && holder.field().type == value.field().definingClass
            if (ok) holder.field() to value.field() else null
        }
    }.distinctBy { (holder, value) -> "$holder $value" }
    val (ring, ringSize) = overrides.singleOrNull()
        ?: refuse("the profile photo builder lets ${overrides.size} models override its size, not one")

    // The ring's constructor, each parameter put straight into a field of its own.
    val ringClass = classOf(ring.type, "the photo's ring model")
    val constructors = ringClass.methods.filter { it.name == "<init>" && !AccessFlags.STATIC.isSet(it.accessFlags) }.mapNotNull { init ->
        val body = init.code()
        val fields = init.parameterTypes.indices.map { index ->
            if (init.parameterTypes[index].toString().let { !it.startsWith("L") && !it.startsWith("[") }) return@mapNotNull null
            val parameter = init.parameterRegisterNumber(index)
            val puts = body.filter {
                it.opcode == Opcode.IPUT_OBJECT && (it as TwoRegisterInstruction).registerA == parameter &&
                    it.registerB == init.localRegisterCount() && it.field().definingClass == ring.type
            }
            puts.singleOrNull()?.field() ?: return@mapNotNull null
        }
        if (fields.none { it.same(ringSize) } || fields.map { it.name }.toSet().size != fields.size) return@mapNotNull null
        init to fields
    }
    val (init, ringFields) = constructors.singleOrNull()
        ?: refuse("the photo's ring model has ${constructors.size} constructors storing every argument, not one")
    val ringInit = "${init.definingClass}->${init.name}(${init.parameterTypes.joinToString("")})${init.returnType}"
    val type = (code[at] as ReferenceInstruction).reference.toString()
    return PostPhotoSite(at, register, type, size, sizeType, shape, ring, ringSize, ringInit, ringFields)
}

/** A method that reads a post header's picture size, and each read's index and register. */
internal data class ActorSizeReader(val classType: String, val method: Method, val reads: List<Pair<Int, Int>>)

private fun Method.sameAs(other: Method) = definingClass == other.definingClass && name == other.name &&
    parameterTypes.map(CharSequence::toString) == other.parameterTypes.map(CharSequence::toString)

/**
 * Every method reading a post header's picture size: a field named actorSize holding [sizeType],
 * which the header's kind and its models each have. The header reads it for the picture's slot and
 * for measuring the name beside it, the builder for the photo, so all of them go through the hook.
 */
internal fun BytecodePatchContext.actorSizeReaders(sizeType: String): List<ActorSizeReader> {
    val found = mutableListOf<ActorSizeReader>()
    classDefForEachReferencing(names = listOf(ACTOR_SIZE)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_PACKAGE)) return@classDefForEachReferencing
        for (method in classDef.methods) {
            val code = method.code()
            val reads = code.indices.filter { index ->
                code[index].opcode == Opcode.IGET_OBJECT && code[index].field().let { it.name == ACTOR_SIZE && it.type == sizeType }
            }.map { it to (code[it] as TwoRegisterInstruction).registerA }
            if (reads.isNotEmpty()) found += ActorSizeReader(classDef.type, method, reads)
        }
    }
    return found
}

/** The comment styling resolver's two picture sizes and its constructor's returns. */
internal data class CommentStylingSite(val comment: FieldReference, val reply: FieldReference, val returns: List<Int>)

internal fun commentStylingSite(resolver: Method): CommentStylingSite {
    if (resolver.name != "<init>") refuse("the comment styling resolver's sizes aren't read in its constructor")
    val code = resolver.code()
    val failures = code.indices.filter { code[it].string() == REPLY_SIZE_FAILURE }
    val failure = failures.singleOrNull()
        ?: refuse("the comment styling resolver logs its reply size failure ${failures.size} times, not once")
    val reply = (failure + 1 until code.size).firstOrNull { code[it].opcode == Opcode.IPUT }?.let { code[it].field() }
        ?: refuse("the comment styling resolver sets no reply size after its failure")
    if (reply.type != "F") refuse("the comment styling resolver's reply size isn't a float")

    // A comment's 40 when the theme names no size jumps to the put that keeps it.
    val addresses = code.runningFold(0) { address, it -> address + it.codeUnits }
    val indexOfAddress = addresses.withIndex().associate { (index, address) -> address to index }
    val comments = code.indices.mapNotNull { index ->
        val load = code[index]
        val jump = code.getOrNull(index + 1)
        if (load.opcode != Opcode.CONST_HIGH16 || (load as NarrowLiteralInstruction).narrowLiteral != COMMENT_DEFAULT_BITS ||
            jump?.opcode !in GOTOS
        ) return@mapNotNull null
        val target = indexOfAddress[addresses[index + 1] + (jump as OffsetInstruction).codeOffset] ?: return@mapNotNull null
        val put = code[target]
        if (put.opcode == Opcode.IPUT && (put as TwoRegisterInstruction).registerA == (load as OneRegisterInstruction).registerA) {
            put.field()
        } else {
            null
        }
    }.distinctBy { it.toString() }
    val comment = comments.singleOrNull() ?: refuse("the comment styling resolver keeps a 40 for ${comments.size} sizes, not one")
    if (comment.same(reply)) refuse("the comment styling resolver's comment and reply sizes are one field")
    val returns = code.indices.filter { code[it].opcode == Opcode.RETURN_VOID }
    if (returns.isEmpty()) refuse("the comment styling resolver's constructor never returns")
    return CommentStylingSite(comment, reply, returns)
}

/** Where the comment's picture is made, the registers holding its size and shape, and their enums. */
internal data class CommentPhotoSite(
    val at: Int,
    val size: Int,
    val sizeType: String,
    val shape: Int,
    val shapeType: String,
    val dp: Int,
    val dpIndex: Int,
)

internal fun BytecodePatchContext.commentPhotoSite(photo: Method): CommentPhotoSite {
    val code = photo.code()
    val makes = code.indices.filter { code[it].opcode == Opcode.NEW_INSTANCE && (code[it] as ReferenceInstruction).reference.toString() == photo.returnType }
    val at = makes.singleOrNull() ?: refuse("the comment's picture is made ${makes.size} times, not once")
    fun enumLoads(what: String, test: (ClassDef) -> Boolean): Pair<Int, String> {
        val loads = code.subList(0, at).filter { it.opcode == Opcode.SGET_OBJECT }.filter { load ->
            classDefByOrNull(load.field().type)?.let { it.superclass == "Ljava/lang/Enum;" && test(it) } == true
        }
        val registers = loads.map { (it as OneRegisterInstruction).registerA }.toSet()
        val types = loads.map { it.field().type }.toSet()
        val register = registers.singleOrNull() ?: refuse("the comment's picture loads its $what into ${registers.size} registers, not one")
        if (register > 15) refuse("the comment's picture holds its $what in v$register, out of reach of the hook")
        return register to (types.singleOrNull() ?: refuse("the comment's picture loads ${types.size} kinds of $what"))
    }
    val (size, sizeType) = enumLoads("size") { enum -> enum.fields.any { it.name == SIZE_DP && it.type == "J" } }
    val (shape, shapeType) = enumLoads("shape") { enum ->
        enum.methods.any { it.name == "<clinit>" && holdsString(it, SQUARE_SHAPE) } && enum.fields.none { it.name == SHAPE_TYPE }
    }
    val floats = photo.parameterTypes.indices.filter { photo.parameterTypes[it].toString() == "F" }
    val dpIndex = floats.singleOrNull() ?: refuse("the comment's picture takes ${floats.size} floats, not one size")
    photo.requireParameterIntact(PATCH, dpIndex, listOf(at))
    return CommentPhotoSite(at, size, sizeType, shape, shapeType, photo.parameterRegisterNumber(dpIndex), dpIndex)
}

/** The methods the size and shape hooks change: the post header's photo builder, the comment styling resolver and the comment's picture. */
internal data class PictureSizeMethods(val postPhoto: Method, val commentStyling: Method, val commentPhoto: Method)

internal fun BytecodePatchContext.pictureSizeMethods() = PictureSizeMethods(
    methodHoldingAll("post header photo builder", POST_PHOTO_CALLER, POST_PHOTO_TRACE),
    methodHoldingAll("comment styling resolver", REPLY_SIZE_FAILURE),
    methodHoldingAll("comment picture", COMMENT_PHOTO_TRACE),
)

/** Finds every place first, so a build without one refuses before any code changes. */
internal fun BytecodePatchContext.sizeProfilePictures() {
    val (postPhoto, styling, commentPhoto) = pictureSizeMethods()
    val post = postPhotoSite(postPhoto)
    val readers = actorSizeReaders(post.sizeType)
    val builderReads = readers.filter { it.method.sameAs(postPhoto) }.flatMap { it.reads }
    if (builderReads.isEmpty()) refuse("the post header's photo builder reads no actor size")
    if (builderReads.any { (at, _) -> at >= post.at }) refuse("the post header's photo builder reads an actor size after its shape hook")
    if (readers.none { !it.method.sameAs(postPhoto) }) refuse("nothing but the photo builder reads a post header's actor size")
    val comments = commentStylingSite(styling)
    styling.requireThisIntact(PATCH, comments.returns)
    val photo = commentPhotoSite(commentPhoto)

    // Post headers: the builder's shape and the ring's override, right before it's handed back.
    val r = post.register
    val locals = postPhoto.localRegisterCount()
    val temps = (0 until locals).filter { it != r }.take(3)
    if (temps.size < 3 || r > 15) refuse("the post header's photo builder has $locals locals with the photo in v$r, too few for the hook")
    val (a, b, c) = temps
    val start = maxOf(c, r) + 1
    val last = start + post.ringFields.size
    if (last >= locals || last > 15) refuse("the post header's photo builder has $locals locals, too few to make the ring again")
    val arguments = post.ringFields.mapIndexed { index, field ->
        val into = start + 1 + index
        if (field.same(post.ringSize)) "move-object v$into, v$c" else "iget-object v$into, v$a, ${field.smali()}"
    }.joinToString("\n")
    mutableClassDefBy(postPhoto.definingClass).findMutableMethodOf(postPhoto).addInstructionsAtControlFlowLabel(
        post.at,
        """
            check-cast v$r, ${post.type}
            iget-object v$a, v$r, ${post.shape.smali()}
            invoke-static { v$a }, $POST_PICTURE_SHAPE
            move-result-object v$a
            check-cast v$a, ${post.shape.type}
            iput-object v$a, v$r, ${post.shape.smali()}
            iget-object v$a, v$r, ${post.ring.smali()}
            if-eqz v$a, :sized
            iget-object v$b, v$a, ${post.ringSize.smali()}
            if-eqz v$b, :sized
            invoke-static { v$b }, $POST_PICTURE_OVERRIDE
            move-result-object v$c
            if-eq v$b, v$c, :sized
            new-instance v$start, ${post.ring.type}
            $arguments
            invoke-direct/range { v$start .. v$last }, ${post.ringInit}
            iput-object v$start, v$r, ${post.ring.smali()}
            :sized
            nop
        """,
    )

    // Post headers: every read of the picture size, the builder's included (each before the hook
    // above), so the slot, the text's measuring and the photo all take the same one.
    for (reader in readers) {
        val method = mutableClassDefBy(reader.classType).findMutableMethodOf(reader.method)
        for ((at, register) in reader.reads.sortedByDescending { it.first }) {
            method.addInstructions(
                at + 1,
                """
                    invoke-static { v$register }, $POST_ACTOR_SIZE
                    move-result-object v$register
                    check-cast v$register, ${post.sizeType}
                """,
            )
        }
    }

    // Comments: the resolver's two sizes, before each of its constructor's returns.
    val self = styling.localRegisterCount()
    if (self > 15) refuse("the comment styling resolver keeps this in v$self, out of reach of the hook")
    val stylingMethod = mutableClassDefBy(styling.definingClass).findMutableMethodOf(styling)
    for (at in comments.returns.sortedDescending()) {
        val t = (0 until self).firstOrNull() ?: refuse("the comment styling resolver has no locals")
        stylingMethod.addInstructionsAtControlFlowLabel(
            at,
            """
                iget v$t, v$self, ${comments.comment.smali()}
                invoke-static { v$t }, $COMMENT_PICTURE_DP
                move-result v$t
                iput v$t, v$self, ${comments.comment.smali()}
                iget v$t, v$self, ${comments.reply.smali()}
                invoke-static { v$t }, $REPLY_PICTURE_DP
                move-result v$t
                iput v$t, v$self, ${comments.reply.smali()}
            """,
        )
    }

    // The comment's picture: its size looked up by the float it was given, and its shape.
    val free = commentPhoto.findFreeRegister(photo.at, photo.size, photo.shape, photo.dp)
    if (free > 15) refuse("the comment's picture has no free register under v16 for the hook")
    val dp = if (photo.dp > 15) "move/from16 v$free, v${photo.dp}" else "move v$free, v${photo.dp}"
    mutableClassDefBy(commentPhoto.definingClass).findMutableMethodOf(commentPhoto).addInstructions(
        photo.at,
        """
            $dp
            invoke-static { v${photo.size}, v$free }, $COMMENT_PICTURE_SIZE
            move-result-object v${photo.size}
            check-cast v${photo.size}, ${photo.sizeType}
            invoke-static { v${photo.shape} }, $COMMENT_PICTURE_SHAPE
            move-result-object v${photo.shape}
            check-cast v${photo.shape}, ${photo.shapeType}
        """,
    )
}

/** Where a reel's author line reads its picture size and where it decides to leave the picture out. */
internal data class ReelAuthorSite(
    /** The two size reads, each as its index and the register it reads into, in order. */
    val sizes: List<Pair<Int, Int>>,
    /** The if-nez that leaves the picture out when [flag] is set. */
    val hide: Int,
    val flag: Int,
    /** Where that if-nez jumps: the picture nulled, then a goto back. */
    val nulled: Int,
)

private val ZERO_LOADS = setOf(Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST)

/**
 * [render]'s two picture size reads and its no-picture branch: the one pair of int fields of its own
 * class read one right after the other from the same object, and the nearest if-nez before the blank
 * picture trace whose jump lands on a zero load followed by a goto. Throws when either isn't there.
 */
internal fun reelAuthorSite(render: Method): ReelAuthorSite {
    val code = render.code()
    val reads = code.withIndex().filter { (_, it) ->
        it.opcode == Opcode.IGET && it.field().definingClass == render.definingClass && it.field().type == "I"
    }
    val pairs = reads.zipWithNext().filter { (first, second) ->
        second.index == first.index + 1 &&
            (first.value as TwoRegisterInstruction).registerB == (second.value as TwoRegisterInstruction).registerB
    }
    val pair = pairs.singleOrNull() ?: refuse("expected one pair of picture size reads in a reel's author line, found ${pairs.size}")
    val sizes = pair.toList().map { it.index to (it.value as OneRegisterInstruction).registerA }
    if (sizes[0].second == sizes[1].second) refuse("a reel's author line reads both picture sizes into v${sizes[0].second}")
    val blank = code.indexOfFirst { it.string() == REEL_BLANK_PICTURE }
    if (blank < 0) refuse("a reel's author line holds no blank picture trace")
    val addresses = code.runningFold(0) { address, it -> address + it.codeUnits }
    val indexOfAddress = addresses.withIndex().associate { (index, address) -> address to index }
    for (at in blank - 1 downTo sizes[1].first + 1) {
        val branch = code[at]
        if (branch.opcode != Opcode.IF_NEZ) continue
        val landing = indexOfAddress[addresses[at] + (branch as OffsetInstruction).codeOffset] ?: continue
        val load = code.getOrNull(landing) ?: continue
        if (load.opcode !in ZERO_LOADS || (load as NarrowLiteralInstruction).narrowLiteral != 0) continue
        if (code.getOrNull(landing + 1)?.opcode !in GOTOS) continue
        return ReelAuthorSite(sizes, at, (branch as OneRegisterInstruction).registerA, landing)
    }
    refuse("a reel's author line has no branch before its blank picture trace that leaves the picture out")
}

/**
 * A reel's author line takes the typed picture size and, with the reels switch on, Facebook's own
 * layout for no picture, which also drops the gap the picture kept from the name (#633).
 */
internal fun BytecodePatchContext.sizeReelPictures() {
    val render = methodHoldingAll("reel author line", REEL_BLANK_PICTURE)
    val site = reelAuthorSite(render)
    val landings = jumpTargets(render)
    val after = site.sizes[1].first + 1
    if (after in landings) refuse("something in a reel's author line jumps to right after its picture size reads")
    val method = mutableClassDefBy(render.definingClass).findMutableMethodOf(render)
    // The later index first, so the earlier one stays where it was read.
    method.addInstructionsAtControlFlowLabel(
        site.hide,
        """
            invoke-static/range { v${site.flag} .. v${site.flag} }, $REEL_PICTURE_HIDDEN
            move-result v${site.flag}
        """,
    )
    method.addInstructions(
        after,
        site.sizes.joinToString("\n") { (_, register) ->
            """
                invoke-static/range { v$register .. v$register }, $REEL_PICTURE_DP
                move-result v$register
            """.trimIndent()
        },
    )
}
