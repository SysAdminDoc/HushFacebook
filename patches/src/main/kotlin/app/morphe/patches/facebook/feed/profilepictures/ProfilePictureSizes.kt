/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.profilepictures

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.liveAcrossInjection
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.misc.extension.requireParameterIntact
import app.morphe.patches.facebook.misc.extension.requireThisIntact
import app.morphe.patches.facebook.media.buffer.jumpTargets
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findFreeRegister
import app.morphe.util.findMutableMethodOf
import app.morphe.util.forScan
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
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
internal const val REEL_PICTURE_SHAPE = "$PROFILE_PICTURES->reelPictureShape(Ljava/lang/Object;)Ljava/lang/Object;"
internal const val REEL_PICTURE_CORNERS = "$PROFILE_PICTURES->reelPictureCorners(Ljava/lang/Object;)Ljava/lang/Object;"
internal const val REEL_STORY_RING = "$PROFILE_PICTURES->reelStoryRing(Landroid/graphics/Canvas;FFFLandroid/graphics/Paint;)V"
internal const val REEL_STORY_RING_ARC =
    "$PROFILE_PICTURES->reelStoryRingArc(Landroid/graphics/Canvas;Landroid/graphics/RectF;FFILandroid/graphics/Paint;)V"
internal const val REEL_LIVE_RING_NEXT = "$PROFILE_PICTURES->reelLiveRingNext()V"
internal const val REEL_LIVE_RING = "$PROFILE_PICTURES->reelLiveRing(Landroid/graphics/drawable/GradientDrawable;)V"
internal const val REEL_GROUP_PICTURE_CORNER = "$PROFILE_PICTURES->reelGroupPictureCorner()I"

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
private fun methodHoldingAll(what: String, vararg strings: String): Method {
    val found = classDefByStrings(strings.first(), StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .flatMap { classDef -> classDef.methods.filter { method -> strings.all { holdsString(method, it) } } }
    return found.singleOrNull() ?: refuse("expected one $what holding \"${strings.joinToString("\", \"")}\", found ${found.size}")
}

private fun classOf(type: String, what: String): ClassDef =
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

internal fun postPhotoSite(builder: Method): PostPhotoSite {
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
        val setter = classDefByOrNull(reference.definingClass)?.forScan()?.methods?.singleOrNull {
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
    val overrides = builderClass.forScan().methods.flatMap { method ->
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
    val constructors = ringClass.forScan().methods.filter { it.name == "<init>" && !AccessFlags.STATIC.isSet(it.accessFlags) }.mapNotNull { init ->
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
internal fun actorSizeReaders(sizeType: String): List<ActorSizeReader> {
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

internal fun commentPhotoSite(photo: Method): CommentPhotoSite {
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

internal fun pictureSizeMethods() = PictureSizeMethods(
    methodHoldingAll("post header photo builder", POST_PHOTO_CALLER, POST_PHOTO_TRACE),
    methodHoldingAll("comment styling resolver", REPLY_SIZE_FAILURE),
    methodHoldingAll("comment picture", COMMENT_PHOTO_TRACE),
)

/** Finds every place first, so a build without one refuses before any code changes. */
internal fun sizeProfilePictures() {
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
    // Nothing but the photo is wanted once the builder's about to hand it back, so where the locals
    // run out the ring's arguments go over parameters nothing reads again (591's builder has 7 of each).
    val registers = postPhoto.implementation!!.registerCount
    if (last >= registers || last > 15) {
        refuse("the post header's photo builder has $registers registers with the photo in v$r, too few to make the ring again")
    }
    val wanted = postPhoto.liveAcrossInjection(post.at).intersect((temps + (start..last)).toSet())
    if (wanted.isNotEmpty()) {
        refuse("the post header's photo builder still reads ${wanted.sorted().joinToString { "v$it" }} after the hook, so the ring can't be made again there")
    }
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

/*
 * The friends list (#670). Read from 588, 2026-12-03, arm64; the obfuscated names are for reviewers,
 * the code never writes one down.
 *
 * - Every row of the friends list (Menu > Friends > Your friends, and a profile's Friends tab) is one
 *   component (LX/0X9V;, made by the all friends section LX/0F9H; and by LX/0WS3; and LX/0Y3a;). Its
 *   name, FriendsItemTetraComponent, is held only by its constructor and its render (A1B). The render's
 *   caller name, FriendsItemTetraComponentSpec, is no anchor: a string table (LX/0Y3V;->A03) holds it
 *   too, and 589 keeps it only in a pooled one (LX/01B8;->A00), its row being LX/0gwI;->A18.
 * - The render makes the post header's design system profile photo builder (LX/02s5;, a LX/06Fa;)
 *   once and hands it to the row's cell (LX/0W9g;->A0v) on every way through. 588 never sets the
 *   builder's shape field (the one of an enum holding the fdsShapeType), so the photo takes its round
 *   default; 589 sets it itself before the handoff. Right before that handoff the extension, given the
 *   shape enum's class, answers the Page's square with the switch on, which goes into the field, or
 *   null, which leaves it as it was.
 */

/** The friends list row's component name, held by its constructor and its render alone. */
internal const val FRIEND_ROW = "FriendsItemTetraComponent"

internal const val FRIEND_PICTURE_SHAPE = "$PROFILE_PICTURES->friendPictureShape(Ljava/lang/Class;)Ljava/lang/Object;"

/** Where a friends list row hands its photo builder to the cell, the builder's register and its shape field. */
internal data class FriendPhotoSite(val at: Int, val photo: Int, val shape: FieldReference)

private fun Instruction.registers(): List<Int> = when (this) {
    is RegisterRangeInstruction -> (startRegister until startRegister + registerCount).toList()
    is FiveRegisterInstruction -> listOf(registerC, registerD, registerE, registerF, registerG).take(registerCount)
    else -> emptyList()
}

/**
 * Finds the one profile photo builder [row] makes (a class whose superclass holds one instance field of
 * a shape enum) and the first call after it taking the builder's type. Throws unless that call passes the
 * builder's register, nothing between them puts something else in it, and it's within the hook's reach.
 */
internal fun friendPhotoSite(row: Method): FriendPhotoSite {
    val code = row.code()
    val makes = code.indices.mapNotNull { index ->
        if (code[index].opcode != Opcode.NEW_INSTANCE) return@mapNotNull null
        val type = (code[index] as ReferenceInstruction).reference.toString()
        val builder = classDefByOrNull(type)?.superclass?.let { classDefByOrNull(it) } ?: return@mapNotNull null
        val shapes = builder.fields.filter { field ->
            !AccessFlags.STATIC.isSet(field.accessFlags) && classDefByOrNull(field.type)?.fields?.any { it.name == SHAPE_TYPE } == true
        }
        shapes.singleOrNull()?.let { Triple(index, type, it as FieldReference) }
    }
    val (made, type, shape) = makes.singleOrNull() ?: refuse("a friends list row makes ${makes.size} profile photos, not one")
    val photo = (code[made] as OneRegisterInstruction).registerA
    if (photo > 15) refuse("a friends list row holds its profile photo in v$photo, out of reach of the hook")
    val at = (made + 1 until code.size).firstOrNull { index ->
        val reference = (code[index] as? ReferenceInstruction)?.reference as? MethodReference
        reference != null && reference.parameterTypes.any { it.toString() == type }
    } ?: refuse("a friends list row never hands its profile photo on")
    if (photo !in code[at].registers()) refuse("a friends list row hands on a profile photo from another register")
    val overwritten = (made + 1 until at).filter { index ->
        code[index].opcode.setsRegister() && (code[index] as? OneRegisterInstruction)?.registerA == photo
    }
    if (overwritten.isNotEmpty()) refuse("a friends list row puts something else in its profile photo's register at $overwritten")
    return FriendPhotoSite(at, photo, shape)
}

/** The friends list row's render: the one method holding [FRIEND_ROW] that isn't the row's constructor. */
internal fun friendRow(): Method {
    val found = classDefByStrings(FRIEND_ROW, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .flatMap { classDef -> classDef.methods.filter { it.name != "<init>" && holdsString(it, FRIEND_ROW) } }
    return found.singleOrNull() ?: refuse("expected one friends list row render holding \"$FRIEND_ROW\", found ${found.size}")
}

/** Squares the friends list's pictures with the posts' switch. Finds the place first, so a build without one changes nothing. */
internal fun squareFriendPictures() {
    val row = friendRow()
    val site = friendPhotoSite(row)
    val free = try {
        row.findFreeRegister(site.at, site.photo)
    } catch (exception: IllegalArgumentException) {
        refuse("a friends list row has no free register where it hands on its profile photo")
    }
    if (free > 15) refuse("a friends list row has no free register under v16 where it hands on its profile photo")
    mutableClassDefBy(row.definingClass).findMutableMethodOf(row).addInstructionsAtControlFlowLabel(
        site.at,
        """
            const-class v$free, ${site.shape.type}
            invoke-static { v$free }, $FRIEND_PICTURE_SHAPE
            move-result-object v$free
            if-eqz v$free, :kept
            check-cast v$free, ${site.shape.type}
            iput-object v$free, v${site.photo}, ${site.shape.smali()}
            :kept
            nop
        """,
    )
}

/*
 * A profile page's Friends tiles (#670). Read from 588, 2026-12-04, arm64; the obfuscated names are for
 * reviewers, the code never writes one down.
 *
 * - The Friends section on a profile page draws each friend as a tile with a big picture (LX/0Aiw;, its
 *   render holding friends_protile_first_item, which the section's builder LX/0Ain;->A0A holds too).
 *   That render isn't the friends list row, so the hook there never reached the tiles.
 * - The render makes the picture one of two ways: through a builder (LX/0F3Q;, then LX/02s5;) or with
 *   FDSProfilePhoto's constructor. Each way loads the actor shape enum's ACTOR (LX/02rA;->A02, a
 *   person's round picture) into a register of its own and hands it to the builder or the constructor.
 *   Right after each load the extension gets the shape, and answers the Page's square with the switch on.
 */

/** A string the profile Friends tile's render holds (and the section builder that makes the tiles). */
internal const val FRIEND_TILE = "friends_protile_first_item"

internal const val FRIEND_TILE_SHAPE = "$PROFILE_PICTURES->friendTileShape(Ljava/lang/Object;)Ljava/lang/Object;"

/** Whether [enum] is the actor shape enum: an enum naming the Page's square, with no fdsShapeType field. */
internal fun isActorShape(enum: ClassDef?): Boolean = enum != null && enum.superclass == "Ljava/lang/Enum;" &&
    enum.methods.any { it.name == "<clinit>" && holdsString(it, SQUARE_SHAPE) } && enum.fields.none { it.name == SHAPE_TYPE }

/** Each load of the actor shape enum in [render]: its index, the register it lands in and the enum's type. */
internal fun friendTileShapeLoads(render: Method): List<Triple<Int, Int, String>> {
    val code = render.code()
    return code.indices.filter { index ->
        code[index].opcode == Opcode.SGET_OBJECT && isActorShape(classDefByOrNull(code[index].field().type))
    }.map { Triple(it, (code[it] as OneRegisterInstruction).registerA, code[it].field().type) }
}

/** The profile Friends tile's render: the one method holding [FRIEND_TILE] that loads the actor shape enum. */
internal fun friendTileRender(): Method {
    val found = classDefByStrings(FRIEND_TILE, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .flatMap { classDef -> classDef.methods.filter { holdsString(it, FRIEND_TILE) } }
        .filter { friendTileShapeLoads(it).isNotEmpty() }
    return found.singleOrNull()
        ?: refuse("expected one profile Friends tile render holding \"$FRIEND_TILE\" that loads a picture shape, found ${found.size}")
}

/** Squares a profile page's Friends tiles with the posts' switch. Checks every load first, so a build missing one changes nothing. */
internal fun squareFriendTiles() {
    val render = friendTileRender()
    val loads = friendTileShapeLoads(render)
    val landings = jumpTargets(render)
    for ((at, _, _) in loads) {
        if (at + 1 in landings) refuse("something in the profile Friends tile's render jumps to right after its picture shape at $at")
    }
    val method = mutableClassDefBy(render.definingClass).findMutableMethodOf(render)
    // The later load first, so the earlier one stays where it was read.
    for ((at, register, type) in loads.sortedByDescending { it.first }) {
        method.addInstructions(
            at + 1,
            """
                invoke-static/range { v$register .. v$register }, $FRIEND_TILE_SHAPE
                move-result-object v$register
                check-cast v$register, $type
            """,
        )
    }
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
internal fun sizeReelPictures() {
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

/*
 * Square reel pictures (#633). Read from 588, 2026-12-02, arm64; the obfuscated names are for
 * reviewers, the code never writes one down.
 *
 * - The reel author line (LX/08yM;->A1B above) makes its picture lazily, a Function0 (LX/09GZ;) whose
 *   invoke builds the design system profile photo of the post header (LX/06Fa;) and sets its shape
 *   enum to ACTOR, a person's round picture, then lays a thin border over it rounded by a corner
 *   token (LX/02sS;->A0q, PROFILE_PHOTO_ACTOR_CORNER_RADIUS, 255 dp in the default theme, so round).
 *   The shape goes through the extension right before it's set and the token right after it's read:
 *   NON_ACTOR picks the corner by the picture's size (SIZE_32, so MEDIUM, 8 dp), and the border takes
 *   that same MEDIUM token. Every picture builder the line picks draws this one picture.
 * - An author with a story gets it inside a ring component (LX/0aNd;, made only by A1B) that draws a
 *   Drawable of its own (LX/0wjS;, made only there): a grey circle and a colored arc over it, the arc's
 *   sweep the share already watched. Both calls go to the extension, which draws a rounded square and
 *   the same share of its outline with the switch on.
 * - A live author gets a ring from the LIVE ring builder (LX/0S0p;->A01, holding "live_ring"), a
 *   GradientDrawable it sets to OVAL first thing. That builder is shared with other surfaces, so A1B's
 *   own way in (LX/0S0p;->A00) marks the call, and the hook after the OVAL makes only a marked ring a
 *   rounded square, its corner standing off the picture's by the ring's padding.
 * - A group reel's author line (LX/0X81;, its static setup naming GROUP_REEL_AUTHOR) sets up two image
 *   options in its static setup: the group's picture, copied from the defaults with a corner of a
 *   third of 36 dp, and the member's (LX/0X81;->A0A), the defaults with a circle. Its render reads the
 *   member's once, right before handing it to the image; with the switch on the hook copies it and
 *   gives it the corner the extension answers, with the same three calls the group's setup uses.
 * - Left round: the two builders for in-feed reel units (LX/0ZiK;->A01 and A02) make a story-ringed
 *   photo of their own that other surfaces share.
 */

/** The corner tokens a picture's border is rounded with, by name: a person's, round, and a Page's at a reel's size. */
internal const val ROUND_CORNER_TOKEN = "PROFILE_PHOTO_ACTOR_CORNER_RADIUS"
internal const val SQUARE_CORNER_TOKEN = "PROFILE_PHOTO_NON_ACTOR_MEDIUM_CORNER_RADIUS"

/** The player origin the LIVE ring builder names the video a tap opens. */
internal const val LIVE_RING_ORIGIN = "live_ring"

/** What a group reel's author line names itself in its static setup. */
internal const val GROUP_REEL_AUTHOR = "FbShortsViewerVideoGroupAuthorKComponent"

private const val FUNCTION0 = "Lkotlin/jvm/functions/Function0;"
private const val DRAWABLE = "Landroid/graphics/drawable/Drawable;"
private const val CANVAS = "Landroid/graphics/Canvas;"
private const val PAINT = "Landroid/graphics/Paint;"
private const val GRADIENT_DRAWABLE = "Landroid/graphics/drawable/GradientDrawable;"

private val STATIC_CALLS = setOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE)
private val VIRTUAL_CALLS = setOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE)

private fun MethodReference.parameters() = parameterTypes.map(CharSequence::toString)

private fun MethodReference.smali() = "$definingClass->$name(${parameters().joinToString("")})$returnType"

/** The types [method] makes with new-instance, each once. */
private fun newInstances(method: Method) =
    method.code().filter { it.opcode == Opcode.NEW_INSTANCE }.map { (it as ReferenceInstruction).reference.toString() }.distinct()

/** Where a reel author's picture sets its shape and reads its border's corner token. */
internal data class ReelPictureSite(
    /** The picture lambda's invoke. */
    val lambda: Method,
    /** The iput that sets the shape, the register it puts and the shape's enum. */
    val shapeAt: Int,
    val shapeRegister: Int,
    val shapeType: String,
    /** The sget of the corner token, the register it reads into and the token enum. */
    val cornersAt: Int,
    val cornersRegister: Int,
    val cornersType: String,
)

/** Whether [type] is the design system's corner token enum, whose setup names a person's and a Page's picture corner. */
private fun isCornerTokens(type: String): Boolean {
    val setup = classDefByOrNull(type)?.methods?.firstOrNull { it.name == "<clinit>" } ?: return false
    return holdsString(setup, ROUND_CORNER_TOKEN) && holdsString(setup, SQUARE_CORNER_TOKEN)
}

/**
 * The picture [render] makes lazily: the one Function0 it makes whose invoke puts an enum holding the
 * fdsShapeType, the one put of it, and the one read of the corner token enum there. Throws otherwise.
 */
internal fun reelPictureSite(render: Method): ReelPictureSite {
    val found = newInstances(render).mapNotNull { type ->
        val classDef = classDefByOrNull(type) ?: return@mapNotNull null
        if (FUNCTION0 !in classDef.interfaces) return@mapNotNull null
        val invoke = classDef.methods.singleOrNull {
            it.name == "invoke" && it.parameterTypes.isEmpty() && it.returnType == "Ljava/lang/Object;"
        } ?: return@mapNotNull null
        val code = invoke.code()
        val shapes = code.indices.filter { index ->
            code[index].opcode == Opcode.IPUT_OBJECT &&
                classDefByOrNull(code[index].field().type)?.fields?.any { it.name == SHAPE_TYPE } == true
        }
        if (shapes.isEmpty()) null else Triple(invoke, code, shapes)
    }
    val (lambda, code, shapes) = found.singleOrNull()
        ?: refuse("expected one picture a reel's author line makes with a shape, found ${found.size}")
    val shapeAt = shapes.singleOrNull() ?: refuse("a reel author's picture sets its shape ${shapes.size} times, not once")
    val corners = code.indices.filter { code[it].opcode == Opcode.SGET_OBJECT && isCornerTokens(code[it].field().type) }
    val cornersAt = corners.singleOrNull() ?: refuse("a reel author's picture reads ${corners.size} corner tokens, not one")
    return ReelPictureSite(
        lambda, shapeAt, (code[shapeAt] as TwoRegisterInstruction).registerA, code[shapeAt].field().type,
        cornersAt, (code[cornersAt] as OneRegisterInstruction).registerA, code[cornersAt].field().type,
    )
}

/** Where the story ring around a reel author's picture draws its circle and its arc. */
internal data class StoryRingSite(val draw: Method, val circleAt: Int, val arcAt: Int)

private fun Instruction.callsCanvas(name: String) =
    opcode in VIRTUAL_CALLS && method().definingClass == CANVAS && method().name == name

/**
 * The story ring [render] wraps a picture in: of the drawables the components it makes make, the one
 * whose draw calls the canvas's drawCircle and drawArc, each once. Throws otherwise.
 */
internal fun reelStoryRingSite(render: Method): StoryRingSite {
    val drawables = newInstances(render).flatMap { type ->
        classDefByOrNull(type)?.methods?.flatMap { newInstances(it) } ?: emptyList()
    }.distinct().filter { classDefByOrNull(it)?.superclass == DRAWABLE }
    val rings = drawables.mapNotNull { type ->
        val draw = classDefByOrNull(type)?.methods?.singleOrNull {
            it.name == "draw" && it.parameterTypes.map(CharSequence::toString) == listOf(CANVAS)
        } ?: return@mapNotNull null
        val code = draw.code()
        val circles = code.indices.filter { code[it].callsCanvas("drawCircle") }
        val arcs = code.indices.filter { code[it].callsCanvas("drawArc") }
        if (circles.isEmpty() || arcs.isEmpty()) null else Triple(draw, circles, arcs)
    }
    val (draw, circles, arcs) = rings.singleOrNull()
        ?: refuse("expected one ring a reel's author line draws with a circle and an arc, found ${rings.size}")
    val code = draw.code()
    val circleAt = circles.singleOrNull()?.takeIf { code[it].method().parameters() == listOf("F", "F", "F", PAINT) }
        ?: refuse("a reel author's story ring draws ${circles.size} circles, not one by its center and radius")
    val arcAt = arcs.singleOrNull()?.takeIf {
        code[it].method().parameters() == listOf("Landroid/graphics/RectF;", "F", "F", "Z", PAINT)
    } ?: refuse("a reel author's story ring draws ${arcs.size} arcs, not one in a box")
    return StoryRingSite(draw, circleAt, arcAt)
}

/** [call], a canvas call, as a call of [hook] taking the canvas and the same arguments in the same registers. */
internal fun staticCallOver(call: Instruction, hook: String): String = when (call) {
    is FiveRegisterInstruction -> "invoke-static { " +
        listOf(call.registerC, call.registerD, call.registerE, call.registerF, call.registerG)
            .take(call.registerCount).joinToString { "v$it" } + " }, $hook"
    is RegisterRangeInstruction ->
        "invoke-static/range { v${call.startRegister} .. v${call.startRegister + call.registerCount - 1} }, $hook"
    else -> refuse("${call.opcode} isn't a call")
}

/** Where a reel author's LIVE ring is asked for and where its builder makes the ring round. */
internal data class LiveRingSite(
    /** The way in the reel's author line calls, which calls [ring]. */
    val entry: Method,
    val ring: Method,
    /** The setShape that makes the ring an oval, and the ring's register. */
    val shapeAt: Int,
    val drawable: Int,
)

/**
 * The LIVE ring builder [render] reaches: the static it calls of a class whose one method holding
 * [LIVE_RING_ORIGIN] builds the ring, and in that builder the one GradientDrawable setShape handed a
 * 1 (OVAL) loaded right before it. Throws otherwise.
 *
 * 589's line also looks a name up in a string table (LX/01B8;->A00(I), one static returning a name
 * per id), and "live_ring" is one of its names: a method holding the origin that is its own way in
 * counts only when nothing else does.
 */
internal fun reelLiveRingSite(render: Method): LiveRingSite {
    val calls = render.code().filter { it.opcode in STATIC_CALLS }.map { it.method() }.distinctBy { it.smali() }
    val entries = calls.mapNotNull { call ->
        val classDef = classDefByOrNull(call.definingClass) ?: return@mapNotNull null
        val ring = classDef.methods.filter { holdsString(it, LIVE_RING_ORIGIN) }.singleOrNull() ?: return@mapNotNull null
        val entry = classDef.methods.singleOrNull {
            it.name == call.name && it.parameterTypes.map(CharSequence::toString) == call.parameters() && it.returnType == call.returnType
        } ?: return@mapNotNull null
        entry to ring
    }.let { found -> found.filter { (entry, ring) -> entry != ring }.ifEmpty { found } }
    val (entry, ring) = entries.singleOrNull()
        ?: refuse("expected one way a reel's author line asks for its LIVE ring, found ${entries.size}")
    val ringCall = "${ring.definingClass}->${ring.name}(${ring.parameterTypes.joinToString("")})${ring.returnType}"
    val entryCall = "${entry.definingClass}->${entry.name}(${entry.parameterTypes.joinToString("")})${entry.returnType}"
    if (entryCall == ringCall) refuse("a reel's author line builds its LIVE ring with no way in of its own")
    if (entry.code().none { it.opcode in STATIC_CALLS && it.method().smali() == ringCall }) {
        refuse("the reel author's way to its LIVE ring doesn't call the ring builder")
    }
    val code = ring.code()
    val ovals = code.indices.filter { index ->
        val call = code[index]
        val load = code.getOrNull(index - 1)
        call.opcode == Opcode.INVOKE_VIRTUAL && call.method().let {
            it.definingClass == GRADIENT_DRAWABLE && it.name == "setShape" && it.parameters() == listOf("I")
        } && load != null && load.opcode in ZERO_LOADS &&
            (load as OneRegisterInstruction).registerA == (call as FiveRegisterInstruction).registerD &&
            (load as NarrowLiteralInstruction).narrowLiteral == 1
    }
    val shapeAt = ovals.singleOrNull() ?: refuse("the LIVE ring builder makes ${ovals.size} rings oval, not one")
    return LiveRingSite(entry, ring, shapeAt, (code[shapeAt] as FiveRegisterInstruction).registerC)
}

/** Where a group reel's author line reads its member picture's options, and the calls that give options a corner. */
internal data class GroupPictureSite(
    val render: Method,
    /** The sget of the member picture's options, and the register it reads into. */
    val at: Int,
    val register: Int,
    /** The options' type, and options to a builder of them, as smali names them. */
    val options: String,
    val copy: String,
    /**
     * The corner: a static taking a builder and a corner in pixels, or, where the setup does that
     * inline (589), a static turning the pixels into a corner and the builder field it goes in.
     */
    val corner: String,
    val cornerField: String?,
    /** A builder to options: a static, or the options' constructor taking the builder (589). */
    val build: String,
) {
    val buildsWithConstructor get() = "-><init>(" in build
}

private class ImageOptions(
    val field: FieldReference,
    val copy: MethodReference?,
    val corner: MethodReference?,
    val cornerField: FieldReference?,
    val build: MethodReference,
)

/**
 * A corner [slice] of a setup gives [builder] inline: a static turning a float into a corner, its
 * answer stored straight into one of the builder's fields. Null when there's none.
 */
private fun inlineCorner(slice: List<Instruction>, builder: String): Pair<MethodReference, FieldReference>? =
    slice.indices.firstNotNullOfOrNull { i ->
        val result = slice.getOrNull(i + 1)
        val put = slice.getOrNull(i + 2)
        if (slice[i].opcode !in STATIC_CALLS || result?.opcode != Opcode.MOVE_RESULT_OBJECT || put?.opcode != Opcode.IPUT_OBJECT) {
            return@firstNotNullOfOrNull null
        }
        val maker = slice[i].method()
        val field = put.field()
        val stored = (put as TwoRegisterInstruction).registerA == (result as OneRegisterInstruction).registerA
        if (stored && maker.parameters() == listOf("F") && field.definingClass == builder && field.type == maker.returnType) {
            maker to field
        } else {
            null
        }
    }

/**
 * A group reel's author line: in the static setup of the class naming [GROUP_REEL_AUTHOR], the options
 * it copies and gives a corner (the group's) and the options built the same way with no corner (the
 * member's), then the one read of the member's in that class. Throws otherwise.
 *
 * 589's setup inlines the corner and the build 588 calls statics for (LX/0QQL;->A1J and A0Q): the
 * corner as LX/02nb;->A00(F) stored into the builder's LX/02nW;->A0M, the build as LX/02nR;'s
 * constructor taking the builder. The hook then does the same inline.
 */
internal fun reelGroupPictureSite(): GroupPictureSite {
    val setups = classDefByStrings(GROUP_REEL_AUTHOR, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .mapNotNull { classDef -> classDef.methods.singleOrNull { it.name == "<clinit>" && holdsString(it, GROUP_REEL_AUTHOR) } }
    val setup = setups.singleOrNull() ?: refuse("expected one group reel author line naming itself in its setup, found ${setups.size}")
    val owner = classOf(setup.definingClass, "the group reel author line")
    val code = setup.code()
    val puts = code.indices.filter { code[it].opcode == Opcode.SPUT_OBJECT && code[it].field().definingClass == owner.type }

    val options = puts.mapIndexedNotNull { n, at ->
        val field = code[at].field()
        val from = if (n == 0) 0 else puts[n - 1] + 1
        val slice = (from until at).map { code[it] }
        val calls = slice.filter { it.opcode in STATIC_CALLS }.map { it.method() }
        val build = calls.lastOrNull { it.returnType == field.type && it.parameterTypes.size == 1 }
            ?: slice.lastOrNull { it.opcode == Opcode.INVOKE_DIRECT }?.method()
                ?.takeIf { it.definingClass == field.type && it.name == "<init>" && it.parameterTypes.size == 1 }
            ?: return@mapIndexedNotNull null
        val builder = build.parameterTypes.single().toString()
        val copy = calls.firstOrNull { it.returnType == builder && it.parameters() == listOf(field.type) }
        val corner = calls.firstOrNull { it.returnType == "V" && it.parameters() == listOf(builder, "F") }
        val inline = if (corner == null) inlineCorner(slice, builder) else null
        ImageOptions(field, copy, corner ?: inline?.first, inline?.second, build)
    }
    val cut = options.filter { it.copy != null && it.corner != null }
    val group = cut.singleOrNull() ?: refuse("the group reel author line sets up ${cut.size} pictures with a corner, not one")
    val round = options.filter { it.corner == null && it.build.smali() == group.build.smali() }
    val member = round.singleOrNull() ?: refuse("the group reel author line sets up ${round.size} round pictures, not one")

    val reads = owner.methods.flatMap { method ->
        val body = method.code()
        body.indices.filter { body[it].opcode == Opcode.SGET_OBJECT && body[it].field().same(member.field) }.map { method to it }
    }
    val (render, at) = reads.singleOrNull()
        ?: refuse("the group reel author line reads its member picture's options ${reads.size} times, not once")
    val register = (render.code()[at] as OneRegisterInstruction).registerA
    return GroupPictureSite(
        render, at, register, member.field.type, group.copy!!.smali(), group.corner!!.smali(),
        group.cornerField?.smali(), group.build.smali(),
    )
}

/**
 * A reel author's picture drawn as a Page's rounded square with the reels square switch on (#633):
 * the picture and its border, then each ring around it and a group reel's member picture where this
 * build has them. Throws when the picture isn't there; answers what else wasn't, each as a sentence.
 */
internal fun squareReelPictures(): List<String> {
    val render = methodHoldingAll("reel author line", REEL_BLANK_PICTURE)
    val picture = reelPictureSite(render)
    val missing = mutableListOf<String>()
    fun <T> optional(what: String, find: () -> T): T? = try {
        find()
    } catch (exception: PatchException) {
        missing += "${exception.message}, so $what stays round"
        null
    }
    val story = optional("the story ring around a reel's picture") { reelStoryRingSite(render) }
    val live = optional("the LIVE ring around a reel's picture") { reelLiveRingSite(render) }
    val group = optional("a group reel's member picture") {
        val site = reelGroupPictureSite()
        if (site.register > 15) refuse("a group reel's author line keeps its member picture's options in v${site.register}")
        if (site.at + 1 in jumpTargets(site.render)) {
            refuse("something in a group reel's author line jumps to right after its member picture's options")
        }
        // A register the hook can hold the corner in: written before it's read past the options.
        val free = try {
            site.render.findFreeRegister(site.at + 1, site.register)
        } catch (exception: IllegalArgumentException) {
            refuse("a group reel's author line has no free register after its member picture's options")
        }
        if (free > 15) refuse("a group reel's author line has no free register under v16 after its member picture's options")
        site to free
    }

    // The picture: its shape before it's set, its border's corner token right after it's read.
    val lambda = mutableClassDefBy(picture.lambda.definingClass).findMutableMethodOf(picture.lambda)
    val s = picture.shapeRegister
    val c = picture.cornersRegister
    val shapeHook = """
        invoke-static/range { v$s .. v$s }, $REEL_PICTURE_SHAPE
        move-result-object v$s
        check-cast v$s, ${picture.shapeType}
    """
    val cornersHook = """
        invoke-static/range { v$c .. v$c }, $REEL_PICTURE_CORNERS
        move-result-object v$c
        check-cast v$c, ${picture.cornersType}
    """
    // The later index first, so the earlier one stays where it was read.
    if (picture.cornersAt + 1 > picture.shapeAt) {
        lambda.addInstructions(picture.cornersAt + 1, cornersHook)
        lambda.addInstructionsAtControlFlowLabel(picture.shapeAt, shapeHook)
    } else {
        lambda.addInstructionsAtControlFlowLabel(picture.shapeAt, shapeHook)
        lambda.addInstructions(picture.cornersAt + 1, cornersHook)
    }

    // The story ring: its circle and its arc drawn by the extension, from the same registers.
    story?.let { site ->
        val draw = mutableClassDefBy(site.draw.definingClass).findMutableMethodOf(site.draw)
        draw.replaceInstruction(site.arcAt, staticCallOver(draw.getInstruction(site.arcAt), REEL_STORY_RING_ARC))
        draw.replaceInstruction(site.circleAt, staticCallOver(draw.getInstruction(site.circleAt), REEL_STORY_RING))
    }

    // The LIVE ring: marked on the reel's way in, squared right after the builder makes it oval.
    live?.let { site ->
        mutableClassDefBy(site.ring.definingClass).findMutableMethodOf(site.ring)
            .addInstructions(site.shapeAt + 1, "invoke-static/range { v${site.drawable} .. v${site.drawable} }, $REEL_LIVE_RING")
        mutableClassDefBy(site.entry.definingClass).findMutableMethodOf(site.entry)
            .addInstructions(0, "invoke-static { }, $REEL_LIVE_RING_NEXT")
    }

    // A group reel's member picture: its options copied with the extension's corner when there's one.
    group?.let { (site, t) ->
        val method = mutableClassDefBy(site.render.definingClass).findMutableMethodOf(site.render)
        val r = site.register
        // Where the setup gives the corner and builds inline (589), the hook does the same.
        val corner = site.cornerField?.let { field ->
            listOf("invoke-static { v$t }, ${site.corner}", "move-result-object v$t", "iput-object v$t, v$r, $field")
        } ?: listOf("invoke-static { v$r, v$t }, ${site.corner}")
        val build = if (site.buildsWithConstructor) {
            listOf("new-instance v$t, ${site.options}", "invoke-direct { v$t, v$r }, ${site.build}", "move-object v$r, v$t")
        } else {
            listOf("invoke-static { v$r }, ${site.build}", "move-result-object v$r")
        }
        method.addInstructionsAtControlFlowLabel(
            site.at + 1,
            (
                listOf(
                    "invoke-static { }, $REEL_GROUP_PICTURE_CORNER",
                    "move-result v$t",
                    "if-eqz v$t, :round",
                    "invoke-static { v$r }, ${site.copy}",
                    "move-result-object v$r",
                    "int-to-float v$t, v$t",
                ) + corner + build + listOf(":round", "nop")
            ).joinToString("\n"),
        )
    }
    return missing
}
