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
import app.morphe.util.writersReaching
import app.morphe.util.bodyIsBuilt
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
    private val versions = Fixtures.versions()
    private val gotos = setOf(Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32)

    // ProfilePictures.COMMENT_SIZES and REPLY_SIZES: what the comment hook looks up by name.
    private val commentSizes = listOf(20, 24, 28, 32, 40, 52, 60)

    // Whether a build's group reel setup gives the group's picture its corner and builds it inline
    // rather than through statics. 589's early 707827143 build did (LX/02nb;->A00(F) into
    // LX/02nW;->A0M, then LX/02nR;'s constructor); the declared 589 builds use the statics, as 588 does,
    // and so does 590.
    private val groupSetupInline = mapOf("589.0.0.103.55" to false, "591.1.0.61.56" to false)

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
                val (postPhoto, styling, commentPhoto) = pictureSizeMethods()
                val post = postPhotoSite(postPhoto)
                val photoOwner = context.mutableClassDefBy(post.size.definingClass)
                val ringOwner = context.mutableClassDefBy(post.ring.type)
                assertEquals("$name: a mutable photo builder gives the same size and shape", post, postPhotoSite(postPhoto))
                assertTrue("$name: reading the ring size kept an editable copy",
                    (photoOwner.methods + ringOwner.methods).all { bodyIsBuilt(it) == false })
                val readers = actorSizeReaders(post.sizeType)
                val comments = commentStylingSite(styling)
                val photo = commentPhotoSite(commentPhoto)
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

                sizeProfilePictures()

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
                // 591's builder makes its own ring with a range call as well, before the hook.
                val remakes = postAfter.indices.filter {
                    it > hookAt && it < castAt && postAfter[it].opcode == Opcode.INVOKE_DIRECT_RANGE && postAfter[it].reference() == post.ringInit
                }
                assertEquals("$name: the ring isn't made again once, between the hook and the builder's cast", 1, remakes.size)
                val remake = remakes.single()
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
    fun `each declared build's friends list row gets its photo's shape from the extension before handing it on`() {
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = holding(bundle, FRIEND_ROW)
                val row = holders.flatMap { it.methods }.single { it.name != "<init>" && holdsString(it, FRIEND_ROW) }
                val made = row.code().filter { it.opcode == Opcode.NEW_INSTANCE }.map { it.reference() }.toSet()
                val photos = FixtureDex.classes(bundle, made - holders.map { it.type }.toSet()).values
                val builders = FixtureDex.classes(bundle, photos.mapNotNull { it.superclass }.toSet()).values
                val fieldTypes = builders.flatMap { it.fields }.map { it.type }.filter { it.startsWith("L") }.toSet()
                val enums = FixtureDex.classes(bundle, fieldTypes).values
                val context = PatchContexts.of((holders + photos + builders + enums).distinctBy { it.type })
                val before = row.code()
                val site = friendPhotoSite(row)

                // Positive controls (#670): the photo is the post header's builder kind, one whose shape
                // enum has the Page's square; whatever shape the row gives it (none on 588, so it stays
                // round), it gives before the handoff, so the extension's answer is the last word; and the
                // handoff takes the photo from its register.
                assertTrue("$name: the shape enum has no square", "NON_ACTOR" in context.classDefBy(site.shape.type).clinitStrings())
                assertTrue("$name: the row sets its photo's shape after handing it on", before.indices.none { index ->
                    index > site.at && before[index].opcode == Opcode.IPUT_OBJECT && before[index].reference() == site.shape.toString()
                })
                val handoff = before[site.at]
                assertEquals("$name: the handoff", Opcode.INVOKE_STATIC, handoff.opcode)
                val passed = (handoff as FiveRegisterInstruction).let {
                    listOf(it.registerC, it.registerD, it.registerE, it.registerF, it.registerG).take(it.registerCount)
                }
                assertTrue("$name: the handoff takes the photo", site.photo in passed)
                val arrivals = landingsAt(before, site.at).size

                squareFriendPictures()

                val after = context.patched(row)
                val free = (after[site.at] as OneRegisterInstruction).registerA
                assertTrue("$name: the hook's register v$free", free <= 15 && free != site.photo)
                assertEquals("$name: the hook names the shape enum", Opcode.CONST_CLASS, after[site.at].opcode)
                assertEquals("$name: the shape enum's class", site.shape.type, after[site.at].reference())
                assertEquals("$name: the shape hook", FRIEND_PICTURE_SHAPE, after[site.at + 1].reference())
                assertEquals("$name: the hook reads the class", free, (after[site.at + 1] as FiveRegisterInstruction).registerC)
                assertEquals("$name: the answer", free, (after[site.at + 2] as OneRegisterInstruction).registerA)
                assertEquals("$name: a null answer skips the write", Opcode.IF_EQZ, after[site.at + 3].opcode)
                assertEquals("$name: the skip lands past the write", site.at + 6,
                    (after[site.at + 3] as BuilderOffsetInstruction).target.location.index)
                assertEquals("$name: the square goes back cast", site.shape.type, after[site.at + 4].reference())
                assertEquals("$name: the square goes into the shape field", Opcode.IPUT_OBJECT, after[site.at + 5].opcode)
                assertEquals("$name: the shape field", site.shape.toString(), after[site.at + 5].reference())
                assertEquals("$name: of the photo", site.photo, (after[site.at + 5] as TwoRegisterInstruction).registerB)
                assertEquals("$name: the handoff follows the hook", handoff.reference(), after[site.at + 7].reference())
                assertEquals("$name: a way to the handoff misses the hook", arrivals, landingsAt(after, site.at).size)
                assertEquals("$name: something still jumps past the hook", 0, landingsAt(after, site.at + 7).size)
                assertEquals("$name: the row grew by more than the hook", before.size + 7, after.size)
                checked += name
            }
        }
        assertTrue("no fixture bundle for ${versions.joinToString()}", checked.isNotEmpty())
    }

    /** The branches of [code] landing on [index]: from a patched method's own targets, or unpatched [code]'s offsets. */
    private fun landingsAt(code: List<Instruction>, index: Int): List<Int> = code.indices.filter { from ->
        val instruction = code[from]
        when {
            instruction is BuilderOffsetInstruction -> instruction.target.location.index == index
            instruction.opcode in jumps -> landsOn(code, from) == index
            else -> false
        }
    }

    @Test
    fun `each declared build's profile Friends tile hands every picture shape it loads to the extension`() {
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = holding(bundle, FRIEND_TILE)
                val enums = FixtureDex.classes(bundle, named(holders) - holders.map { it.type }.toSet()).values
                    .filter { it.superclass == "Ljava/lang/Enum;" }
                val context = PatchContexts.of((holders + enums).distinctBy { it.type })
                val render = friendTileRender()
                val before = render.code()
                val loads = friendTileShapeLoads(render)

                // Positive controls (#670): every load is the actor shape enum's round ACTOR, one enum
                // with the Page's square beside it, and each goes into a call taking that enum (the
                // photo builder or FDSProfilePhoto's constructor) before anything else writes its register.
                assertTrue("$name: the tile loads no picture shape", loads.isNotEmpty())
                val type = loads.map { it.third }.toSet().single()
                val actor = context.classDefBy(type)
                assertEquals("$name: the shape enum's constants", setOf("NON_ACTOR", "ACTOR"), actor.clinitStrings())
                val round = actor.methods.single { it.name == "<clinit>" }.code().let { clinit ->
                    val actorAt = clinit.indexOfFirst { (it as? ReferenceInstruction)?.reference.let { r -> r is StringReference && r.string == "ACTOR" } }
                    clinit.drop(actorAt).first { it.opcode == Opcode.SPUT_OBJECT }.reference()
                }
                for ((at, register, _) in loads) {
                    assertEquals("$name: the load at $at isn't ACTOR", round, before[at].reference())
                    val use = (at + 1 until before.size).first { index ->
                        val instruction = before[index]
                        val reads = when (instruction) {
                            is RegisterRangeInstruction -> register in instruction.startRegister until instruction.startRegister + instruction.registerCount
                            is FiveRegisterInstruction -> register in listOf(instruction.registerC, instruction.registerD,
                                instruction.registerE, instruction.registerF, instruction.registerG).take(instruction.registerCount)
                            else -> false
                        }
                        reads || (instruction.opcode.setsRegister() && (instruction as? OneRegisterInstruction)?.registerA == register)
                    }
                    val call = (before[use] as? ReferenceInstruction)?.reference as? MethodReference
                    assertTrue("$name: the shape loaded at $at goes to ${before[use].opcode} at $use, not a call taking it",
                        call != null && call.parameterTypes.any { it.toString() == type })
                }
                // Negative control: the section builder holds the same string and loads no shape, so it stays as it was.
                val others = holders.flatMap { it.methods }.filter { method ->
                    holdsString(method, FRIEND_TILE) && !(method.definingClass == render.definingClass && method.name == render.name &&
                        method.parameterTypes.map(CharSequence::toString) == render.parameterTypes.map(CharSequence::toString))
                }
                assertTrue("$name: another holder loads a picture shape", others.all { friendTileShapeLoads(it).isEmpty() })

                squareFriendTiles()

                val after = context.patched(render)
                assertEquals("$name: the render grew by more than the hooks", before.size + 3 * loads.size, after.size)
                for ((nth, load) in loads.sortedBy { it.first }.withIndex()) {
                    val (at, register, _) = load
                    val shifted = at + 3 * nth
                    assertEquals("$name: the load at $at moved", round, after[shifted].reference())
                    val hook = after[shifted + 1]
                    assertEquals("$name: the shape hook after $at", FRIEND_TILE_SHAPE, hook.reference())
                    assertEquals("$name: the hook reads the shape", register, (hook as RegisterRangeInstruction).startRegister)
                    assertEquals("$name: the answer", register, (after[shifted + 2] as OneRegisterInstruction).registerA)
                    assertEquals("$name: the answer is kept", Opcode.MOVE_RESULT_OBJECT, after[shifted + 2].opcode)
                    assertEquals("$name: the answer goes back cast", Opcode.CHECK_CAST, after[shifted + 3].opcode)
                    assertEquals("$name: to the shape enum", type, after[shifted + 3].reference())
                    assertEquals("$name: Facebook's code follows the hook", before[at + 1].opcode, after[shifted + 4].opcode)
                }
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
                // The flag is a yes or no, every write reaching its branch a 0 or 1, so it can go through a
                // boolean hook. 590 reuses the register for an object elsewhere in the method.
                val writes = render.writersReaching(site.hide, site.flag)
                assertTrue("$name: nothing sets the flag", writes.isNotEmpty())
                writes.forEach { at ->
                    val write = before.getOrNull(at)
                    assertTrue("$name: the flag is set by ${write?.opcode ?: "the method's start"}",
                        write is NarrowLiteralInstruction && write.narrowLiteral in 0..1)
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
                sizeReelPictures()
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

    private val jumps = gotos + setOf(
        Opcode.IF_EQ, Opcode.IF_NE, Opcode.IF_LT, Opcode.IF_GE, Opcode.IF_GT, Opcode.IF_LE,
        Opcode.IF_EQZ, Opcode.IF_NEZ, Opcode.IF_LTZ, Opcode.IF_GEZ, Opcode.IF_GTZ, Opcode.IF_LEZ,
    )
    private val virtuals = setOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE)
    private val invokes = virtuals + setOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE, Opcode.INVOKE_DIRECT, Opcode.INVOKE_DIRECT_RANGE)

    private fun Instruction.called() = (this as ReferenceInstruction).reference as MethodReference
    private fun MethodReference.parameters() = parameterTypes.map(CharSequence::toString)

    /** The registers [call] hands its method, in order. */
    private fun arguments(call: Instruction): List<Int> = when (call) {
        is FiveRegisterInstruction ->
            listOf(call.registerC, call.registerD, call.registerE, call.registerF, call.registerG).take(call.registerCount)
        is RegisterRangeInstruction -> (call.startRegister until call.startRegister + call.registerCount).toList()
        else -> emptyList()
    }

    /** The literal the last write of [register] before [at] in unpatched [code] loads, if it loads one. */
    private fun loaded(code: List<Instruction>, at: Int, register: Int): Int? = (at - 1 downTo 0).map { code[it] }
        .firstOrNull { it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == register }
        .let { (it as? NarrowLiteralInstruction)?.narrowLiteral }

    /** The names an enum's static setup loads for the constant it stores in [field]: the strings since the store before it. */
    private fun constantNames(enum: ClassDef, field: FieldReference): Set<String> {
        val code = enum.methods.singleOrNull { it.name == "<clinit>" }?.code() ?: return emptySet()
        val at = code.indices.singleOrNull { code[it].opcode == Opcode.SPUT_OBJECT && code[it].reference() == field.toString() }
            ?: return emptySet()
        val from = (at - 1 downTo 0).firstOrNull { code[it].opcode == Opcode.SPUT_OBJECT }?.plus(1) ?: 0
        return (from until at).mapNotNull { ((code[it] as? ReferenceInstruction)?.reference as? StringReference)?.string }.toSet()
    }

    /** Whether some jump in unpatched [code] lands on [index]. */
    private fun jumpedTo(code: List<Instruction>, index: Int) = code.indices.count { code[it].opcode in jumps && landsOn(code, it) == index }

    @Test
    fun `each declared build's reel author picture, rings and group picture hand their shape to the extension`() {
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = listOf(REEL_BLANK_PICTURE, GROUP_REEL_AUTHOR).flatMap { holding(bundle, it) }.distinctBy { it.type }
                val render = holders.flatMap { it.methods }.single { holdsString(it, REEL_BLANK_PICTURE) }
                val near = FixtureDex.classes(bundle, named(holders) - holders.map { it.type }.toSet()).values
                // What the line makes: its picture lambda and its story ring, and what those name.
                val made = render.code().filter { it.opcode == Opcode.NEW_INSTANCE }.map { it.reference() }.toSet()
                val far = FixtureDex.classes(bundle, named(near.filter { it.type in made }) - (holders + near).map { it.type }.toSet()).values
                val context = PatchContexts.of((holders + near + far).distinctBy { it.type })

                val picture = reelPictureSite(render)
                val story = reelStoryRingSite(render)
                val live = reelLiveRingSite(render)
                val group = reelGroupPictureSite()
                val lambdaBefore = picture.lambda.code()
                val drawBefore = story.draw.code()
                val ringBefore = live.ring.code()
                val entryBefore = live.entry.code()
                val groupBefore = group.render.code()

                // Positive controls (#633): the reel picture is a person's (ACTOR) at a size a Page's MEDIUM
                // corner covers (21 to 96), the token the extension swaps in, and its border reads a person's corner.
                val shapeLoad = (picture.shapeAt - 1 downTo 0).map { lambdaBefore[it] }
                    .first { it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == picture.shapeRegister }
                assertEquals("$name: the shape isn't a constant", Opcode.SGET_OBJECT, shapeLoad.opcode)
                val shapeField = (shapeLoad as ReferenceInstruction).reference as FieldReference
                val shapeEnum = context.classDefBy(picture.shapeType)
                val shapeNames = constantNames(shapeEnum, shapeField)
                assertTrue("$name: the reel picture's shape $shapeNames isn't a person's", "ACTOR" in shapeNames && "NON_ACTOR" !in shapeNames)
                assertTrue("$name: the shape enum has no square", "NON_ACTOR" in shapeEnum.clinitStrings())
                val cornersField = (lambdaBefore[picture.cornersAt] as ReferenceInstruction).reference as FieldReference
                assertTrue("$name: the border isn't rounded as a person's",
                    ROUND_CORNER_TOKEN in constantNames(context.classDefBy(picture.cornersType), cornersField))
                val sizes = lambdaBefore.filter { it.opcode == Opcode.SGET_OBJECT }.mapNotNull { read ->
                    val field = (read as ReferenceInstruction).reference as FieldReference
                    val enum = context.classDefByOrNull(field.definingClass) ?: return@mapNotNull null
                    constantNames(enum, field).singleOrNull { it.startsWith("SIZE_") }
                }
                val size = sizes.singleOrNull()?.removePrefix("SIZE_")?.toIntOrNull()
                assertTrue("$name: the reel picture's size $sizes isn't one a Page's MEDIUM corner covers", size != null && size in 21..96)

                // The story ring: an arc from the top with its center left empty, standing 4 dp off the
                // picture (the gap the extension adds to the corner).
                val arc = arguments(drawBefore[story.arcAt])
                assertEquals("$name: the arc's arguments", 6, arc.size)
                assertEquals("$name: the arc doesn't start at the top", (-90f).toRawBits(), loaded(drawBefore, story.arcAt, arc[2]))
                assertEquals("$name: the arc fills its center", 0, loaded(drawBefore, story.arcAt, arc[4]))
                assertEquals("$name: the circle's arguments", 5, arguments(drawBefore[story.circleAt]).size)
                val ringMakers = made.mapNotNull { context.classDefByOrNull(it) }.filter { classDef ->
                    classDef.methods.any { method -> method.code().any { it.opcode == Opcode.NEW_INSTANCE && it.reference() == story.draw.definingClass } }
                }
                val gaps = ringMakers.single().methods.flatMap { method ->
                    val code = method.code()
                    code.indices.filter { at ->
                        code[at].opcode in virtuals && code[at].called().let { it.returnType == "V" && it.parameters().size == 2 && it.parameters()[1] == "F" } &&
                            loaded(code, at, arguments(code[at])[2]) == 4f.toRawBits()
                    }
                }
                assertTrue("$name: the story ring doesn't stand 4 dp off the picture", gaps.isNotEmpty())

                // The LIVE ring: 6 px of stroke and 10 px of padding, the numbers the extension's corner uses.
                val strokes = ringBefore.indices.filter { at ->
                    ringBefore[at].opcode in virtuals && ringBefore[at].called().let { it.name == "setStroke" && it.parameters() == listOf("I", "I") } &&
                        loaded(ringBefore, at, arguments(ringBefore[at])[1]) == 6
                }
                assertEquals("$name: the LIVE ring's 6 px stroke", 1, strokes.size)
                val paddings = ringBefore.indices.filter { at ->
                    ringBefore[at].opcode in virtuals && ringBefore[at].called().let { it.returnType == "V" && it.parameters().size == 2 && it.parameters()[1] == "I" } &&
                        loaded(ringBefore, at, arguments(ringBefore[at])[2]) == 10
                }
                assertTrue("$name: the LIVE ring has no 10 px padding", paddings.isNotEmpty())
                assertEquals("$name: something jumps to right after the LIVE ring turns oval", 0, jumpedTo(ringBefore, live.shapeAt + 1))

                // The group reel: the member picture's options go straight to the image, and the group's own
                // picture is made with the copy, corner and build the hook calls.
                val options = group.options
                val builder = group.copy.substringAfterLast(')')
                val handed = groupBefore[group.at + 1]
                assertTrue("$name: the member picture's options don't go straight to the image",
                    handed.opcode in invokes && handed.called().parameters() == listOf(options) && group.register in arguments(handed))
                assertEquals("$name: the copy doesn't take options", "($options)", group.copy.substring(group.copy.indexOf('('), group.copy.indexOf(')') + 1))
                val inline = group.cornerField != null
                assertEquals("$name: the group setup's corner and build inline", groupSetupInline.getValue(version), inline)
                if (inline) {
                    assertTrue("$name: the corner isn't made from a float", "(F)" in group.corner)
                    assertEquals("$name: the corner doesn't go on the builder", builder, group.cornerField!!.substringBefore("->"))
                    assertEquals("$name: the build isn't the options' constructor", "$options-><init>($builder)V", group.build)
                } else {
                    assertEquals("$name: the corner isn't a float on the builder", "($builder" + "F)V", group.corner.substring(group.corner.indexOf('(')))
                    assertEquals("$name: the build doesn't make options", "($builder)$options", group.build.substring(group.build.indexOf('(')))
                }

                assertEquals("$name: a reel path wasn't found", emptyList<String>(), squareReelPictures())

                // The picture: shape through the extension right before it's set, corner token right after it's read.
                val lambdaAfter = context.patched(picture.lambda)
                val shapeFirst = picture.cornersAt + 1 > picture.shapeAt
                val shapeHookAt = picture.shapeAt + if (shapeFirst) 0 else 3
                val cornersHookAt = picture.cornersAt + 1 + if (shapeFirst) 3 else 0
                for ((what, at, hook, register, type) in listOf(
                    Hooked("shape", shapeHookAt, REEL_PICTURE_SHAPE, picture.shapeRegister, picture.shapeType),
                    Hooked("corner token", cornersHookAt, REEL_PICTURE_CORNERS, picture.cornersRegister, picture.cornersType),
                )) {
                    assertEquals("$name: the $what hook", hook, lambdaAfter[at].reference())
                    assertEquals("$name: the $what hook reads its register", register, (lambdaAfter[at] as RegisterRangeInstruction).startRegister)
                    assertEquals("$name: the $what doesn't come back", Opcode.MOVE_RESULT_OBJECT, lambdaAfter[at + 1].opcode)
                    assertEquals("$name: the $what comes back elsewhere", register, (lambdaAfter[at + 1] as OneRegisterInstruction).registerA)
                    assertEquals("$name: the $what comes back uncast", type, lambdaAfter[at + 2].reference())
                }
                assertEquals("$name: the shape isn't set right after its hook", lambdaBefore[picture.shapeAt].reference(), lambdaAfter[shapeHookAt + 3].reference())
                assertEquals("$name: the token isn't read right before its hook", lambdaBefore[picture.cornersAt].reference(), lambdaAfter[cornersHookAt - 1].reference())
                val lambdaLandings = lambdaAfter.filterIsInstance<BuilderOffsetInstruction>().map { it.target.location.index }
                assertEquals("$name: a way to the shape skips its hook", 0, lambdaLandings.count { it == shapeHookAt + 3 })
                assertEquals("$name: a way to the shape misses its hook", jumpedTo(lambdaBefore, picture.shapeAt), lambdaLandings.count { it == shapeHookAt })
                assertEquals("$name: the picture grew by more than its hooks", lambdaBefore.count { it.opcode != Opcode.NOP } + 6,
                    lambdaAfter.count { it.opcode != Opcode.NOP })

                // The story ring: its circle and arc drawn by the extension from the same registers.
                val drawAfter = context.patched(story.draw)
                for ((at, hook) in listOf(story.circleAt to REEL_STORY_RING, story.arcAt to REEL_STORY_RING_ARC)) {
                    assertTrue("$name: the ring's call at $at isn't static", drawAfter[at].opcode in setOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE))
                    assertEquals("$name: the ring's call at $at", hook, drawAfter[at].reference())
                    assertEquals("$name: the ring's call at $at reads other registers", arguments(drawBefore[at]), arguments(drawAfter[at]))
                }
                assertEquals("$name: the ring's draw changed size", drawBefore.size, drawAfter.size)

                // The LIVE ring: marked first thing on the reel's way in, squared right after it turns oval.
                val entryAfter = context.patched(live.entry)
                assertEquals("$name: the LIVE ring isn't marked first", REEL_LIVE_RING_NEXT, entryAfter[0].reference())
                assertEquals("$name: the way in grew by more than the mark", entryBefore.size + 1, entryAfter.size)
                val ringAfter = context.patched(live.ring)
                assertEquals("$name: the ring's oval moved", ringBefore[live.shapeAt].reference(), ringAfter[live.shapeAt].reference())
                assertEquals("$name: the LIVE ring hook", REEL_LIVE_RING, ringAfter[live.shapeAt + 1].reference())
                assertEquals("$name: the LIVE ring hook reads another register", live.drawable,
                    (ringAfter[live.shapeAt + 1] as RegisterRangeInstruction).startRegister)
                assertEquals("$name: the ring's drawable", (ringBefore[live.shapeAt] as FiveRegisterInstruction).registerC, live.drawable)
                assertEquals("$name: the ring builder grew by more than the hook", ringBefore.size + 1, ringAfter.size)

                // The group reel: the member's options copied with the extension's corner, or left alone on a 0.
                val groupAfter = context.patched(group.render)
                val at = group.at
                val r = group.register
                assertEquals("$name: the member's options moved", groupBefore[at].reference(), groupAfter[at].reference())
                assertEquals("$name: the group corner hook", REEL_GROUP_PICTURE_CORNER, groupAfter[at + 1].reference())
                val t = (groupAfter[at + 2] as OneRegisterInstruction).registerA
                assertTrue("$name: the corner's register v$t", t != r && t <= 15)
                assertEquals("$name: the corner's test", Opcode.IF_EQZ, groupAfter[at + 3].opcode)
                // The nop a 0 skips to: after the corner and the build, three more each when done inline.
                val round = at + if (inline) 13 else 10
                assertEquals("$name: a 0 doesn't skip to the image", round, (groupAfter[at + 3] as BuilderOffsetInstruction).target.location.index)
                assertEquals("$name: the skip lands on", Opcode.NOP, groupAfter[round].opcode)
                assertEquals("$name: the copy", group.copy, groupAfter[at + 4].reference())
                assertEquals("$name: the copy's options", listOf(r), arguments(groupAfter[at + 4]))
                assertEquals("$name: the copy comes back elsewhere", r, (groupAfter[at + 5] as OneRegisterInstruction).registerA)
                assertEquals("$name: the corner isn't a float", Opcode.INT_TO_FLOAT, groupAfter[at + 6].opcode)
                assertEquals("$name: the corner", group.corner, groupAfter[at + 7].reference())
                if (inline) {
                    assertEquals("$name: the corner's arguments", listOf(t), arguments(groupAfter[at + 7]))
                    assertEquals("$name: the corner comes back elsewhere", t, (groupAfter[at + 8] as OneRegisterInstruction).registerA)
                    val put = groupAfter[at + 9] as TwoRegisterInstruction
                    assertEquals("$name: the corner isn't stored", Opcode.IPUT_OBJECT, put.opcode)
                    assertEquals("$name: the corner's field", group.cornerField, put.reference())
                    assertEquals("$name: the corner goes elsewhere", listOf(t, r), listOf(put.registerA, put.registerB))
                    assertEquals("$name: the options made", options, groupAfter[at + 10].reference())
                    assertEquals("$name: the build", group.build, groupAfter[at + 11].reference())
                    assertEquals("$name: the build's arguments", listOf(t, r), arguments(groupAfter[at + 11]))
                    val moved = groupAfter[at + 12] as TwoRegisterInstruction
                    assertEquals("$name: the built options don't come back", Opcode.MOVE_OBJECT, moved.opcode)
                    assertEquals("$name: the built options come back elsewhere", listOf(r, t), listOf(moved.registerA, moved.registerB))
                } else {
                    assertEquals("$name: the corner's arguments", listOf(r, t), arguments(groupAfter[at + 7]))
                    assertEquals("$name: the build", group.build, groupAfter[at + 8].reference())
                    assertEquals("$name: the built options come back elsewhere", r, (groupAfter[at + 9] as OneRegisterInstruction).registerA)
                }
                assertEquals("$name: the image no longer gets the options", handed.reference(), groupAfter[round + 1].reference())
                assertEquals("$name: the image's arguments", arguments(handed), arguments(groupAfter[round + 1]))
                val groupLandings = groupAfter.filterIsInstance<BuilderOffsetInstruction>().map { it.target.location.index }
                assertEquals("$name: a jump lands inside the group hook", listOf(round),
                    groupLandings.filter { it in at + 1..round + 1 })
                assertEquals("$name: the line grew by more than the group hook", groupBefore.count { it.opcode != Opcode.NOP } + round - at - 1,
                    groupAfter.count { it.opcode != Opcode.NOP })
                checked += name
            }
        }
        assertTrue("no fixture bundle for ${versions.joinToString()}", checked.isNotEmpty())
    }

    private data class Hooked(val what: String, val at: Int, val hook: String, val register: Int, val type: String)
}
