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
 * Profile picture size and shape on every declared build and ABI (#633). The post header's photo
 * builder goes through the size and shape hooks on its one way out, both ways of building it
 * landing on them; the comment styling resolver's two picture sizes go through theirs before each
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
                val context = PatchContexts.of(holders + referenced)
                val (postPhoto, styling, commentPhoto) = context.pictureSizeMethods()
                val post = context.postPhotoSite(postPhoto)
                val comments = commentStylingSite(styling)
                val photo = context.commentPhotoSite(commentPhoto)
                val postBefore = postPhoto.code()
                val stylingBefore = styling.code()
                val photoBefore = commentPhoto.code()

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

                // The post photo: the hook sits on the cast's own label, and the cast and return follow it.
                val postAfter = context.patched(postPhoto)
                assertEquals("$name: the hook doesn't start with the builder's cast", Opcode.CHECK_CAST, postAfter[post.at].opcode)
                assertEquals("$name: the hook's cast", post.type, postAfter[post.at].reference())
                val calls = postAfter.filter { it.opcode == Opcode.INVOKE_STATIC }.map { it.reference() }
                assertTrue("$name: the post size isn't hooked", POST_PICTURE_DP in calls)
                assertTrue("$name: the post shape isn't hooked", POST_PICTURE_SHAPE in calls)
                assertTrue("$name: the ring size isn't hooked", POST_PICTURE_OVERRIDE in calls)
                val postReturns = postAfter.indices.filter { postAfter[it].opcode == Opcode.RETURN_OBJECT }
                assertEquals("$name: the builder's ways out", 1, postReturns.size)
                val castAt = postReturns.single() - 1
                assertEquals("$name: the builder's cast no longer comes right before its return", Opcode.CHECK_CAST, postAfter[castAt].opcode)
                assertEquals("$name: the builder's own cast", post.type, postAfter[castAt].reference())
                assertTrue("$name: the hook isn't before the builder's cast", castAt > post.at)
                val landing = postAfter.indices.filter { postAfter[it].opcode in gotos }
                    .map { (postAfter[it] as BuilderOffsetInstruction).target.location.index }
                assertEquals("$name: a way of building the photo skips the hook", 0, landing.count { it == castAt })
                assertEquals("$name: a way of building the photo doesn't reach the hook", castArrivals, landing.count { it == post.at })
                assertTrue("$name: the photo builder has no second way to its return", castArrivals >= 1)
                val remake = postAfter.indexOfFirst { it.opcode == Opcode.INVOKE_DIRECT_RANGE && it.reference() == post.ringInit }
                assertTrue("$name: the ring isn't made again", remake > post.at)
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
}
