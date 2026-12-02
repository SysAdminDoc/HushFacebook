/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.profilepictures

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.shared.compat.AppCompatibilities
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Profile picture size and shape on every declared build and ABI (#633). Every read of a post
 * header's actor size goes through the size hook, the picture's slot and the photo builder's
 * included; the builder goes through the shape and ring hooks on its one way out, both ways of
 * building it landing on them; the comment styling resolver's two picture sizes go through theirs before each
 * of its constructor's returns; and the comment's picture hands its size and shape to the extension
 * right before it's made. The enums hold every size the extension can pick, by name, and the square
 * shape. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ProfilePictureSizesFixtureTest {
    private val versions = AppCompatibilities.facebook().single().targets.mapNotNull { it.version }.toSet()
    private val gotos = setOf(Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32)

    // ProfilePictures.COMMENT_SIZES and REPLY_SIZES: what the comment hook looks up by name.
    private val commentSizes = listOf(20, 24, 28, 32, 40, 52, 60)

    private fun Method.code() = implementation!!.instructions.toList()
    private fun Instruction.reference() = (this as ReferenceInstruction).reference.toString()

    private fun holding(bundle: File, string: String): List<ClassDef> =
        FixtureDex.classesHolding(bundle, string).filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }

    /** Every class [classes]' code names, a field's own type included. */
    private fun named(classes: Collection<ClassDef>): Set<String> = classes.flatMap { it.methods }.flatMap { method ->
        method.implementation?.instructions?.mapNotNull { (it as? ReferenceInstruction)?.reference }.orEmpty().flatMap { reference ->
            when (reference) {
                is FieldReference -> listOf(reference.definingClass, reference.type)
                is MethodReference -> listOf(reference.definingClass)
                else -> emptyList()
            }
        }
    }.filter { it.startsWith("L") }.toSet()

    /** The index the goto at [from] in unpatched [code] lands on. */
    private fun landsOn(code: List<Instruction>, from: Int): Int {
        val addresses = code.runningFold(0) { address, it -> address + it.codeUnits }
        val target = addresses[from] + (code[from] as com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction).codeOffset
        return addresses.indexOf(target)
    }

    private fun BytecodePatchContext.patched(method: Method) = mutableClassDefBy(method.definingClass).methods.single {
        it.name == method.name && it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
    }.code()

    private fun ClassDef.clinitStrings() = methods.single { it.name == "<clinit>" }.code()
        .mapNotNull { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string }.toSet()

    private fun Instruction.readsActorSize() = opcode == Opcode.IGET_OBJECT &&
        ((this as ReferenceInstruction).reference as FieldReference).name == ACTOR_SIZE

    /** Every class with a method reading a field named actorSize. Only the dex files naming it are walked. */
    private fun actorSizeReaderClasses(bundle: File): List<ClassDef> {
        val types = FixtureDex.methodsWhere(bundle, { dex -> dex.stringSection.any { it == ACTOR_SIZE } }) { method ->
            method.implementation?.instructions?.any { it.readsActorSize() } == true
        }.map { it.definingClass }.filterNot { it.startsWith(EXTENSION_PACKAGE) }.toSet()
        return FixtureDex.classes(bundle, types).values.toList()
    }

    @Test
    fun `each declared build's post and comment pictures hand their size and shape to the extension`() {
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = listOf(POST_PHOTO_CALLER, REPLY_SIZE_FAILURE, COMMENT_PHOTO_TRACE)
                    .flatMap { holding(bundle, it) }.distinctBy { it.type }
                val referenced = FixtureDex.classes(bundle, named(holders) - holders.map { it.type }.toSet()).values
                val context = PatchContexts.of((holders + referenced + actorSizeReaderClasses(bundle)).distinctBy { it.type })
                val (postPhoto, styling, commentPhoto) = context.pictureSizeMethods()
                val post = context.postPhotoSite(postPhoto)
                val readers = context.actorSizeReaders(post.sizeType)
                val comments = commentStylingSite(styling)
                val photo = context.commentPhotoSite(commentPhoto)
                val postBefore = postPhoto.code()
                val stylingBefore = styling.code()
                val photoBefore = commentPhoto.code()
                val readersBefore = readers.associate { "${it.classType}->${it.method.name}${it.method.parameterTypes}" to it.method.code() }

                // Positive controls for the header (#633): the builder reads the actor size it hands the
                // photo, and something else reads one and goes straight to its dp, the picture's slot,
                // which kept a 40's place beside a bigger photo. The enum has every size a post can take.
                val builderReads = readers.filter { it.classType == postPhoto.definingClass && it.method.name == postPhoto.name }
                    .flatMap { it.reads }
                assertTrue("$name: the photo builder reads no actor size", builderReads.isNotEmpty())
                val slots = readers.flatMap { reader ->
                    val code = reader.method.code()
                    reader.reads.filter { (at, register) ->
                        val next = code.getOrNull(at + 1)
                        next?.opcode == Opcode.IGET && (next as TwoRegisterInstruction).registerB == register &&
                            ((next as ReferenceInstruction).reference as FieldReference).let { it.name == SIZE_DIP && it.definingClass == post.sizeType }
                    }
                }
                assertTrue("$name: no header reads an actor size's dp for the picture's slot", slots.isNotEmpty())
                val actorSizeNames = context.classDefBy(post.sizeType).clinitStrings()
                for (size in listOf(32, 40, 52, 60, 72, 96)) assertTrue("$name: Facebook has no post SIZE_$size", "SIZE_$size" in actorSizeNames)
                val builderShift = 3 * builderReads.size

                // Positive controls: the photo builder's render really lets the ring's Integer
                // override the size; the ring constructor stores all its arguments; and the enums hold
                // the square shape and every size the comment hook can pick.
                val builderClass = context.classDefBy(post.size.definingClass)
                assertTrue("$name: the builder's render reads no ring size", builderClass.methods.any { method ->
                    method.code().any { it.opcode == Opcode.IGET_OBJECT && it.reference() == post.ringSize.toString() }
                })
                assertEquals("$name: the ring constructor's fields", post.ringFields.size, post.ringFields.map { it.name }.toSet().size)
                assertTrue("$name: the post shape enum has no square", "NON_ACTOR" in context.classDefBy(post.shape.type).clinitStrings())
                assertTrue("$name: the comment shape enum has no square", "NON_ACTOR" in context.classDefBy(photo.shapeType).clinitStrings())
                val sizeNames = context.classDefBy(photo.sizeType).clinitStrings()
                for (size in commentSizes) assertTrue("$name: Facebook has no SIZE_$size", "SIZE_$size" in sizeNames)
                assertEquals("$name: the comment styling sizes are floats", listOf("F", "F"), listOf(comments.comment.type, comments.reply.type))
                assertTrue("$name: the resolver isn't the comment styling one", holdsString(styling, "CommentStylingResolver"))
                val castArrivals = postBefore.indices.count { from ->
                    postBefore[from].opcode in gotos && landsOn(postBefore, from) == post.at
                }

                context.sizeProfilePictures()

                // Every read of a post header's actor size goes through the extension, cast back to the enum.
                for (reader in readers) {
                    val key = "${reader.classType}->${reader.method.name}${reader.method.parameterTypes}"
                    val after = context.patched(reader.method)
                    val reads = after.indices.filter { after[it].readsActorSize() && after[it].reference().endsWith(":${post.sizeType}") }
                    assertEquals("$name: $key lost or gained a read", reader.reads.size, reads.size)
                    for (at in reads) {
                        val register = (after[at] as TwoRegisterInstruction).registerA
                        assertEquals("$name: $key's read at $at isn't hooked", POST_ACTOR_SIZE, after[at + 1].reference())
                        assertEquals("$name: $key's hook reads another register", register, (after[at + 1] as FiveRegisterInstruction).registerC)
                        assertEquals("$name: $key's size doesn't go back", register, (after[at + 2] as OneRegisterInstruction).registerA)
                        assertEquals("$name: $key's size goes back uncast", post.sizeType, after[at + 3].reference())
                    }
                    val builder = reader.classType == postPhoto.definingClass && reader.method.name == postPhoto.name
                    if (!builder) assertEquals("$name: $key grew by more than its hooks", readersBefore.getValue(key).size + 3 * reads.size, after.size)
                }

                // The post photo: the hook sits on the cast's own label, and the cast and return follow it.
                val postAfter = context.patched(postPhoto)
                val hookAt = post.at + builderShift
                assertEquals("$name: the hook doesn't start with the builder's cast", Opcode.CHECK_CAST, postAfter[hookAt].opcode)
                assertEquals("$name: the hook's cast", post.type, postAfter[hookAt].reference())
                val calls = postAfter.filter { it.opcode == Opcode.INVOKE_STATIC }.map { it.reference() }
                assertEquals("$name: the builder's actor sizes aren't all hooked", builderReads.size, calls.count { it == POST_ACTOR_SIZE })
                assertEquals("$name: the hook still writes the builder's size", postBefore.count { it.opcode == Opcode.IPUT && it.reference() == post.size.toString() },
                    postAfter.count { it.opcode == Opcode.IPUT && it.reference() == post.size.toString() })
                assertTrue("$name: the post shape isn't hooked", POST_PICTURE_SHAPE in calls)
                assertTrue("$name: the ring size isn't hooked", POST_PICTURE_OVERRIDE in calls)
                val postReturns = postAfter.indices.filter { postAfter[it].opcode == Opcode.RETURN_OBJECT }
                assertEquals("$name: the builder's ways out", 1, postReturns.size)
                val castAt = postReturns.single() - 1
                assertEquals("$name: the builder's cast no longer comes right before its return", Opcode.CHECK_CAST, postAfter[castAt].opcode)
                assertEquals("$name: the builder's own cast", post.type, postAfter[castAt].reference())
                assertTrue("$name: the hook isn't before the builder's cast", castAt > hookAt)
                val landing = postAfter.indices.filter { postAfter[it].opcode in gotos }
                    .map { (postAfter[it] as BuilderOffsetInstruction).target.location.index }
                assertEquals("$name: a way of building the photo skips the hook", 0, landing.count { it == castAt })
                assertEquals("$name: a way of building the photo doesn't reach the hook", castArrivals, landing.count { it == hookAt })
                assertTrue("$name: the photo builder has no second way to its return", castArrivals >= 1)
                val remake = postAfter.indexOfFirst { it.opcode == Opcode.INVOKE_DIRECT_RANGE && it.reference() == post.ringInit }
                assertTrue("$name: the ring isn't made again", remake > hookAt)
                val range = postAfter[remake] as RegisterRangeInstruction
                assertEquals("$name: the ring's arguments", post.ringFields.size + 1, range.registerCount)
                assertTrue("$name: the ring's registers reach the photo", (range.startRegister until range.startRegister + range.registerCount).none { it == post.register })

                // The comment styling: both sizes through the extension before every return.
                val stylingAfter = context.patched(styling)
                val returns = stylingAfter.indices.filter { stylingAfter[it].opcode == Opcode.RETURN_VOID }
                assertEquals("$name: a return went missing", comments.returns.size, returns.size)
                for (at in returns) {
                    val hook = stylingAfter.subList(at - 8, at)
                    assertEquals("$name: no comment size hook before the return at $at", COMMENT_PICTURE_DP, hook[1].reference())
                    assertEquals("$name: no reply size hook before the return at $at", REPLY_PICTURE_DP, hook[5].reference())
                    assertEquals("$name: the comment size goes back", comments.comment.toString(), hook[3].reference())
                    assertEquals("$name: the reply size goes back", comments.reply.toString(), hook[7].reference())
                }
                assertEquals("$name: the resolver grew by more than the hooks", stylingBefore.size + 8 * comments.returns.size, stylingAfter.size)

                // The comment's picture: size and shape through the extension right before it's made.
                val photoAfter = context.patched(commentPhoto)
                val made = photoAfter.indexOfFirst { it.opcode == Opcode.NEW_INSTANCE && it.reference() == commentPhoto.returnType }
                assertEquals("$name: the photo's hook moved", photo.at + 7, made)
                val sizeCall = photoAfter[photo.at + 1] as FiveRegisterInstruction
                assertEquals("$name: the size hook", COMMENT_PICTURE_SIZE, photoAfter[photo.at + 1].reference())
                assertEquals("$name: the size hook reads the size", photo.size, sizeCall.registerC)
                assertEquals("$name: and the float the picture was given", (photoAfter[photo.at] as TwoRegisterInstruction).registerA, sizeCall.registerD)
                assertEquals("$name: the float is the picture's own", photo.dp, (photoAfter[photo.at] as TwoRegisterInstruction).registerB)
                assertEquals("$name: the size goes back cast", photo.sizeType, photoAfter[photo.at + 3].reference())
                assertEquals("$name: the shape hook", COMMENT_PICTURE_SHAPE, photoAfter[photo.at + 4].reference())
                assertEquals("$name: the shape goes back", photo.shape, (photoAfter[photo.at + 5] as OneRegisterInstruction).registerA)
                assertEquals("$name: the shape goes back cast", photo.shapeType, photoAfter[photo.at + 6].reference())
                assertEquals("$name: the photo grew by more than the hook", photoBefore.size + 7, photoAfter.size)
                checked += name
            }
        }
        assertTrue("no fixture bundle for ${versions.joinToString()}", checked.isNotEmpty())
    }

    @Test
    fun `each declared build's reel author line hands its picture size and no-picture flag to the extension`() {
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = holding(bundle, REEL_BLANK_PICTURE)
                val render = holders.flatMap { it.methods }.single { holdsString(it, REEL_BLANK_PICTURE) }
                val before = render.code()
                val site = reelAuthorSite(render)

                // Positive controls (#633): both reads are int fields of the line's own class, side by side,
                // and the first is the size the plain picture turns into a float.
                site.sizes.forEach { (at, _) ->
                    val field = (before[at] as ReferenceInstruction).reference as FieldReference
                    assertEquals("$name: a size read from another class", render.definingClass, field.definingClass)
                    assertEquals("$name: a size that isn't an int", "I", field.type)
                }
                assertEquals("$name: the size reads aren't side by side", site.sizes[0].first + 1, site.sizes[1].first)
                assertTrue("$name: the first size never becomes the plain picture's float", before.any {
                    it.opcode == Opcode.INT_TO_FLOAT && (it as TwoRegisterInstruction).registerB == site.sizes[0].second
                })
                // The flag is a yes or no, every write of it a 0 or 1, so it can go through a boolean hook.
                val writes = before.filter { it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == site.flag }
                assertTrue("$name: nothing sets the flag", writes.isNotEmpty())
                writes.forEach {
                    assertTrue("$name: the flag is set by ${it.opcode}", it is NarrowLiteralInstruction && it.narrowLiteral in 0..1)
                }
                assertEquals("$name: the flag's branch", Opcode.IF_NEZ, before[site.hide].opcode)
                assertEquals("$name: the no-picture branch's landing", landsOn(before, site.hide), site.nulled)
                // The same flag later skips the gap after the picture, one float load.
                val gaps = before.indices.filter { at ->
                    at > site.hide && before[at].opcode == Opcode.IF_NEZ && (before[at] as OneRegisterInstruction).registerA == site.flag
                }
                assertEquals("$name: the flag skips no gap", 1, gaps.size)
                assertEquals("$name: the gap the flag skips", Opcode.CONST_HIGH16, before[gaps.single() + 1].opcode)
                assertEquals("$name: the gap branch skips one load", gaps.single() + 2, landsOn(before, gaps.single()))

                val context = PatchContexts.of(holders)
                context.sizeReelPictures()
                val after = context.patched(render)
                val sizedAt = site.sizes[1].first + 1
                site.sizes.forEachIndexed { index, (_, register) ->
                    val call = after[sizedAt + 2 * index]
                    assertEquals("$name: size hook ${index + 1}", REEL_PICTURE_DP, call.reference())
                    assertEquals("$name: size hook ${index + 1} reads its size", register, (call as RegisterRangeInstruction).startRegister)
                    assertEquals("$name: size hook ${index + 1} writes its size back", register,
                        (after[sizedAt + 2 * index + 1] as OneRegisterInstruction).registerA)
                }
                val hookAt = site.hide + 4
                assertEquals("$name: the flag hook", REEL_PICTURE_HIDDEN, after[hookAt].reference())
                assertEquals("$name: the flag hook reads the flag", site.flag, (after[hookAt] as RegisterRangeInstruction).startRegister)
                assertEquals("$name: the flag goes back", site.flag, (after[hookAt + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the branch after the flag hook", Opcode.IF_NEZ, after[hookAt + 2].opcode)
                val landings = after.filterIsInstance<BuilderOffsetInstruction>().map { it.target.location.index }
                assertEquals("$name: a jump skips the flag hook", 0, landings.count { it == hookAt + 2 })
                assertEquals("$name: the line grew by more than the hooks", before.count { it.opcode != Opcode.NOP } + 6,
                    after.count { it.opcode != Opcode.NOP })
                checked += name
            }
        }
        assertTrue("no fixture bundle for ${versions.joinToString()}", checked.isNotEmpty())
    }
}
