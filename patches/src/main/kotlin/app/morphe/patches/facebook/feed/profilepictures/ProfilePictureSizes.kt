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
import app.morphe.util.addInstructionsAtControlFlowLabel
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
 * - A post header's picture is a design system profile photo whose builder (LX/06Fa;, built as
 *   LX/02s5; by LX/02wA;->A0B, the one method holding the FDSPostHeaderActor caller name and the
 *   profile_photo_builder_setup trace) takes its size in dp from the header's actor size (the
 *   builder's setter copies that model's sizeDip into an int field) and its shape from the
 *   header's actor type (a field whose enum holds the fdsShapeType: ACTOR round, NON_ACTOR the
 *   rounded square of a Page). Both ways A0B builds it, straight or through a lambda, meet at its
 *   one return, so the hook sits there and rewrites both fields.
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
 */

private const val PATCH = "Hide profile pictures"

internal const val POST_PICTURE_DP = "$PROFILE_PICTURES->postPictureDp(I)I"
internal const val POST_PICTURE_OVERRIDE = "$PROFILE_PICTURES->postPictureOverride(Ljava/lang/Integer;)Ljava/lang/Integer;"
internal const val POST_PICTURE_SHAPE = "$PROFILE_PICTURES->postPictureShape(Ljava/lang/Object;)Ljava/lang/Object;"
internal const val COMMENT_PICTURE_DP = "$PROFILE_PICTURES->commentPictureDp(F)F"
internal const val REPLY_PICTURE_DP = "$PROFILE_PICTURES->replyPictureDp(F)F"
internal const val COMMENT_PICTURE_SIZE = "$PROFILE_PICTURES->commentPictureSize(Ljava/lang/Object;F)Ljava/lang/Object;"
internal const val COMMENT_PICTURE_SHAPE = "$PROFILE_PICTURES->commentPictureShape(Ljava/lang/Object;)Ljava/lang/Object;"

/** The caller name and trace the post header's photo builder holds. */
internal const val POST_PHOTO_CALLER = "FDSPostHeaderActor"
internal const val POST_PHOTO_TRACE = "profile_photo_builder_setup"

/** What the comment styling resolver logs when a reply's picture size can't be read. */
internal const val REPLY_SIZE_FAILURE = "Failed to get threaded profile picture size dimension"

/** The trace the comment's picture opens. */
internal const val COMMENT_PHOTO_TRACE = "CommentComponentHelper.createActorPic"

/** The actor size model's field in dp, the shape enum's field, the size enum's field and the square shape. */
private const val SIZE_DIP = "sizeDip"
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
            ) write.field() else null
        }
    }.distinctBy { it.toString() }
    val size = sizes.singleOrNull() ?: refuse("the post header's photo builder sets ${sizes.size} picture sizes from a sizeDip, not one")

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
    return PostPhotoSite(at, register, type, size, shape, ring, ringSize, ringInit, ringFields)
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
    val comments = commentStylingSite(styling)
    styling.requireThisIntact(PATCH, comments.returns)
    val photo = commentPhotoSite(commentPhoto)

    // Post headers: the builder's size, its shape and the ring's override, right before it's handed back.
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
            iget v$a, v$r, ${post.size.smali()}
            invoke-static { v$a }, $POST_PICTURE_DP
            move-result v$a
            iput v$a, v$r, ${post.size.smali()}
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
