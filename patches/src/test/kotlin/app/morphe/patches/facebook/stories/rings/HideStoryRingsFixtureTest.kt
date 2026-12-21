/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.stories.rings

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.patches.facebook.misc.extension.enableStatus
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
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
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hide story rings on every declared build and ABI (#397). The feed's two ring statics each hand
 * every answer to the extension, the comment ring helper answers a ring state built from two nulls
 * when the extension says so, as Facebook's own answer for someone with no story is, and each
 * profile photo the two ring-testing renders build gets its ring kind through the extension right
 * before. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class HideStoryRingsFixtureTest {
    private val versions = Fixtures.versions()

    /**
     * Builds with more than the comment row builder holding the plugin's name: 586 adds a table of
     * plugin names, and its Android 9 build has a prefetch lambda in the table's place. 587's two are
     * the default profile picture plugin's lookup static and the table; 589 arm64 keeps the lookup static and
     * moves the table's entry into a lambda (LX/0dAZ;->invoke).
     */
    private val pluginHolders = mapOf("589.0.0.103.55" to 2, "590.1.0.55.111" to 2)

    private fun Method.code() = implementation!!.instructions.toList()
    private fun Instruction.reference() = (this as ReferenceInstruction).reference.toString()
    private fun Method.signature() = "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"

    private fun holding(bundle: File, string: String): List<ClassDef> =
        FixtureDex.classesHolding(bundle, string).filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }

    /**
     * The field a profile ring render keeps whose picture it draws in, read off the stock render
     * without the patch's finder: the render's own String field loaded into the register its
     * one-element array is made from, the key Facebook remembers the ring state by and adds to the
     * unseen ring's test tag (#666). 589 makes the array right after the read (arm64 LX/0D1E;) or a
     * constant later (LX/0XPZ;), and 590 the same (LX/0DzV;, LX/0X85;).
     */
    private fun ownerKey(name: String, classDef: ClassDef, code: List<Instruction>): FieldReference {
        val keys = code.indices.filter {
            code[it].opcode == Opcode.FILLED_NEW_ARRAY && (code[it] as FiveRegisterInstruction).registerCount == 1
        }.mapNotNull { at ->
            val register = (code[at] as FiveRegisterInstruction).registerC
            val writer = (at - 1 downTo maxOf(0, at - 3)).map { code[it] }
                .firstOrNull { it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == register }
            (writer?.takeIf { it.opcode == Opcode.IGET_OBJECT } as? ReferenceInstruction)?.reference as? FieldReference
        }.filter { it.definingClass == classDef.type && it.type == "Ljava/lang/String;" }.distinctBy { it.toString() }
        assertEquals("$name: ${classDef.type}'s own String fields kept in a one-element array", 1, keys.size)
        assertTrue("$name: ${keys.single()} isn't an instance field of ${classDef.type}",
            classDef.instanceFields.any { it.name == keys.single().name && it.type == keys.single().type })
        return keys.single()
    }

    /**
     * #666: the render's first instructions copy `this` into a local, read the owner's field off it
     * and hand it to the extension, which keeps it for the ring kind hook further down. No try block
     * covers them, since Facebook's catch-all handlers in these renders read the composer's register.
     */
    private fun assertHandsOwnerFirst(name: String, classDef: ClassDef, render: Method, before: List<Instruction>, patched: Method) {
        val code = patched.code()
        val key = ownerKey(name, classDef, before)
        assertEquals("$name: ${classDef.type} doesn't hand the extension whose picture it draws first",
            OWNER_HOOK, code.take(OWNER_HOOK.size).map { it.opcode })
        val self = render.implementation!!.registerCount - 1 - render.parameterTypes.sumOf { if (it.toString() == "J" || it.toString() == "D") 2 else 1 }
        val copy = code[0] as TwoRegisterInstruction
        val read = code[1] as TwoRegisterInstruction
        val call = code[2] as FiveRegisterInstruction
        assertEquals("$name: ${classDef.type}'s owner hook copies this", self, copy.registerB)
        assertEquals("$name: ${classDef.type}'s owner hook reads the field off the copy", copy.registerA, read.registerB)
        assertEquals("$name: ${classDef.type}'s owner hook reads whose picture it draws", key.toString(), code[1].reference())
        assertEquals("$name: ${classDef.type}'s owner hook", RING_OWNER, code[2].reference())
        assertEquals("$name: ${classDef.type}'s owner hook hands over the field", listOf(1, read.registerA), listOf(call.registerCount, call.registerC))
        assertTrue("$name: ${classDef.type}'s owner hook borrows a parameter register", copy.registerA < self && read.registerA < self)
        val hookUnits = code.take(OWNER_HOOK.size).sumOf { it.codeUnits }
        for (block in patched.implementation!!.tryBlocks) {
            assertTrue("$name: a try block of ${classDef.type} covers the owner hook", block.startCodeAddress >= hookUnits)
        }
    }

    private companion object {
        /** What #666 puts first in each profile ring render, by opcode. */
        val OWNER_HOOK = listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC)

        /** What #666 puts before a search result's read of its ring kind off its ring state, by opcode. */
        val STATE_HOOK = listOf(Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC_RANGE)
    }

    @Test
    fun `each declared build's feed, comment and profile rings ask the extension`() {
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                // The decorators, the components they build, and the statics their checks ask.
                val checks = FixtureDex.methodsWhere(bundle, { true }, ::isRingCheck)
                val decorators = FixtureDex.classes(bundle, checks.map { it.definingClass }.toSet()).values.toList()
                val components = holding(bundle, STORY_RING_COMPONENT) + holding(bundle, LIVE_RING_COMPONENT)
                val statics = decorators.flatMap { it.methods.filter(::isRingCheck) }.flatMap(::actorChecksCalled)
                    .map { it.definingClass }.toSet()
                val commentHolder = holding(bundle, STORY_RING_PLUGIN)
                assertEquals("$name: classes holding the comment story ring plugin", pluginHolders[version] ?: 1, commentHolder.size)
                // 586 moved the ring state helper into a class of merged statics that the builder's
                // method naming the plugin calls, so those calls' classes and answers are loaded too.
                val pluginCalls = commentHolder.flatMap { it.methods }.filter { holdsString(it, STORY_RING_PLUGIN) }
                    .flatMap { it.code() }.filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
                    .map { (it as ReferenceInstruction).reference as MethodReference }.filter { it.parameterTypes.size == 1 }
                val ringStates = commentHolder.flatMap { it.methods }
                    .filter { AccessFlags.STATIC.isSet(it.accessFlags) && it.parameterTypes.size == 1 }
                    .map { it.returnType }.plus(pluginCalls.map { it.returnType }).filter { it.startsWith("L") }.toSet()
                val photo = FixtureDex.classes(bundle, setOf(PROFILE_PHOTO)).values.single()
                val photoArguments = photo.methods.single { it.name == "<init>" }.parameterTypes.map { it.toString() }
                    .filter { it.startsWith("L") }.toSet()
                val renders = holding(bundle, PROFILE_RING_TAGS.last())
                // The classes a render reads a photo argument off, a search result's ring state among them (#666).
                val readOff = renders.flatMap { it.methods }.filter { method -> PROFILE_RING_TAGS.all { holdsString(method, it) } }
                    .flatMap { it.code() }.filter { it.opcode == Opcode.IGET_OBJECT }
                    .map { (it as ReferenceInstruction).reference as FieldReference }
                    .filter { it.type in photoArguments }.map { it.definingClass }.toSet()
                val loaded = FixtureDex.classes(bundle, statics + ringStates + photoArguments + readOff + pluginCalls.map { it.definingClass }).values
                val access = "on_accessibility_focus_change is never called on a text component; put the accessibility extension on a container around the text instead"
                val binder = holding(bundle, access).single()
                val all = (decorators + components + commentHolder + loaded + photo + renders + binder).distinctBy { it.type }

                val context = PatchContexts.of(all + ExtensionDex.classDef(SETTINGS_STATUS))
                val feedChecks = feedRingChecks()
                val ring = ringEnum()
                val (helper, ringState) = commentRingState(ring)
                val profileRenders = profileRingRenders()

                // Positive controls: the story decorator asks the LIVE static too, so the two are the
                // feed's ring statics rather than two unrelated checks; the comment helper builds a
                // ring state from one value twice somewhere, its no-story answer; and each profile
                // render builds the photo through a range call, the only kind that fits its arguments.
                val storyDecorator = decorators.single { decorator -> decorator.methods.filter(::isRingCheck)
                    .any { check -> actorChecksCalled(check).any { it.toString() == feedChecks[0].toString() } } }
                assertTrue("$name: the story ring check doesn't ask the LIVE static",
                    storyDecorator.methods.filter(::isRingCheck).flatMap(::actorChecksCalled)
                        .any { it.toString() == feedChecks[1].toString() })
                val noStory = helper.code().filter { it.opcode == Opcode.INVOKE_DIRECT && it.reference() == ringState.signature() }
                // One value for every argument: twice through 586, three times on 587.
                assertTrue("$name: the comment ring helper never builds a ring state from one value for each argument", noStory.any {
                    val call = it as FiveRegisterInstruction
                    val arguments = listOf(call.registerD, call.registerE, call.registerF, call.registerG).take(call.registerCount - 1)
                    call.registerCount == ringState.parameterTypes.size + 1 && arguments.size >= 2 && arguments.distinct().size == 1
                })
                assertEquals("$name: renders testing for a profile ring", 2, profileRenders.size)

                val photoSignature = photo.methods.single { it.name == "<init>" }.signature()
                val parameters = photo.methods.single { it.name == "<init>" }.parameterTypes.map { it.toString() }
                val offset = 1 + parameters.indexOf(ring)
                assertTrue("$name: an argument before the ring kind is wide", parameters.take(parameters.indexOf(ring)).none { it == "J" || it == "D" })
                val originals = profileRenders.associate { (classDef, render) -> classDef.type to render.code() }
                val helperBefore = helper.code()
                // #666: the ring kind one render reads off a ring state of another class, whose one String
                // is the story bucket a tap opens: the search result's render. The profile header's doesn't.
                val stateReads = profileRenders.associate { (classDef, render) ->
                    classDef.type to render.code().withIndex().filter { (_, it) ->
                        it.opcode == Opcode.IGET_OBJECT && ((it as ReferenceInstruction).reference as FieldReference).let { field ->
                            field.type == ring && field.definingClass != classDef.type
                        }
                    }
                }
                assertEquals("$name: renders reading the ring kind off a ring state", 1, stateReads.values.count { it.isNotEmpty() })
                val stateRead = stateReads.values.single { it.isNotEmpty() }.single()
                val stateClass = all.single { it.type == (stateRead.value.reference().substringBefore("->")) }
                val bucketField = stateClass.instanceFields.single { it.type == "Ljava/lang/String;" }
                val searchRender = stateReads.entries.single { it.value.isNotEmpty() }.key

                hideStoryRings()
                enableStatus("storyRings")
                val methods = context.mutableClassDefBy(binder.type).methods
                val set = "Landroid/view/View;->setContentDescription(Ljava/lang/CharSequence;)V"
                val handlers = methods.filter { method ->
                    method.implementation != null && method.code().any { (it as? ReferenceInstruction)?.reference?.toString() == set }
                }
                assertEquals("$name: one Bloks binder and one unbinder", 2, handlers.size)
                for (method in handlers) {
                    val code = method.code()
                    val at = code.indexOfFirst { (it as? ReferenceInstruction)?.reference?.toString() == set }
                    val setter = code[at] as FiveRegisterInstruction
                    if (holdsString(method, access)) {
                        val callback = code[at + 1]
                        assertEquals("$name: Search picture and model", Opcode.INVOKE_STATIC, callback.opcode)
                        assertEquals("$STORY_RINGS->bindPicture(Landroid/view/View;Ljava/lang/Object;)V", callback.reference())
                        val call = callback as FiveRegisterInstruction
                        assertEquals(listOf(2, setter.registerC), listOf(call.registerCount, call.registerC))
                        val source = code.take(at).last { it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == call.registerD }
                        assertEquals(Opcode.MOVE_OBJECT_FROM16, source.opcode)
                        assertEquals(method.implementation!!.registerCount - 2, (source as TwoRegisterInstruction).registerB)
                    } else {
                        val callback = code[at - 1]
                        assertEquals("$name: Search picture reused", Opcode.INVOKE_STATIC, callback.opcode)
                        assertEquals("$STORY_RINGS->unbindPicture(Landroid/view/View;)V", callback.reference())
                        val call = callback as FiveRegisterInstruction
                        assertEquals(listOf(1, setter.registerC), listOf(call.registerCount, call.registerC))
                    }
                }

                for (check in feedChecks) {
                    val code = context.mutableClassDefBy(check.definingClass).methods.single {
                        it.name == check.name && it.parameterTypes.map(CharSequence::toString) == check.parameterTypes.map(CharSequence::toString)
                    }.code()
                    val returns = code.indices.filter { code[it].opcode == Opcode.RETURN }
                    assertTrue("$name: $check never returns", returns.isNotEmpty())
                    for (at in returns) {
                        val answer = (code[at] as OneRegisterInstruction).registerA
                        val call = code[at - 2]
                        assertEquals("$name: $check doesn't hand its answer to the extension", FEED_RING, call.reference())
                        assertEquals("$name: from the returned register", answer, (call as RegisterRangeInstruction).startRegister)
                        assertEquals("$name: and back", Opcode.MOVE_RESULT, code[at - 1].opcode)
                        assertEquals("$name: into it", answer, (code[at - 1] as OneRegisterInstruction).registerA)
                    }
                }

                val patchedHelper = context.mutableClassDefBy(helper.definingClass).methods.single {
                    it.name == helper.name && it.parameterTypes.map(CharSequence::toString) == helper.parameterTypes.map(CharSequence::toString)
                }.code()
                assertEquals("$name: the comment ring helper answers first",
                    listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.NEW_INSTANCE, Opcode.CONST_4,
                        Opcode.INVOKE_DIRECT, Opcode.RETURN_OBJECT),
                    patchedHelper.take(7).map { it.opcode })
                assertEquals("$name: asking the comments switch", HIDE_COMMENT_RING, patchedHelper[0].reference())
                assertEquals("$name: with a ring state", ringState.signature(), patchedHelper[5].reference())
                assertEquals("$name: the rest of the comment ring helper is Facebook's",
                    helperBefore.map { it.opcode }, patchedHelper.drop(7).map { it.opcode })

                for ((classDef, render) in profileRenders) {
                    val before = originals.getValue(classDef.type)
                    val patched = context.mutableClassDefBy(classDef.type).methods.single {
                        it.name == render.name && it.parameterTypes.map(CharSequence::toString) == render.parameterTypes.map(CharSequence::toString)
                    }
                    val code = patched.code()
                    val sites = code.indices.filter { code[it].opcode == Opcode.INVOKE_DIRECT_RANGE && code[it].reference() == photoSignature }
                    assertEquals("$name: ${classDef.type} lost or gained a profile photo",
                        before.count { it.opcode == Opcode.INVOKE_DIRECT_RANGE && it.reference() == photoSignature }, sites.size)
                    val stateHook = if (classDef.type == searchRender) STATE_HOOK.size else 0
                    assertEquals("$name: ${classDef.type} grew by more than the hooks",
                        before.count { it.opcode != Opcode.NOP } + 3 * sites.size + OWNER_HOOK.size + stateHook,
                        code.count { it.opcode != Opcode.NOP })
                    assertHandsOwnerFirst(name, classDef, render, before, patched)
                    if (classDef.type == searchRender) {
                        // Right before the ring kind's read, the ring state's bucket goes to the extension
                        // through the register the read is about to fill.
                        val read = stateRead.value as TwoRegisterInstruction
                        val at = code.indices.single { code[it].opcode == Opcode.IGET_OBJECT && code[it].reference() == stateRead.value.reference() }
                        assertEquals("$name: ${classDef.type} doesn't hand its ring state's bucket over before reading its ring",
                            STATE_HOOK, code.subList(at - 2, at).map { it.opcode })
                        val bucket = code[at - 2] as TwoRegisterInstruction
                        assertEquals("$name: the bucket read", "${stateClass.type}->${bucketField.name}:${bucketField.type}", code[at - 2].reference())
                        assertEquals("$name: the bucket is read off the ring state into the ring kind's register",
                            listOf(read.registerB, read.registerA), listOf(bucket.registerB, bucket.registerA))
                        assertEquals("$name: the state hook", RING_STATE, code[at - 1].reference())
                        assertEquals("$name: the state hook hands over the bucket", read.registerA,
                            (code[at - 1] as RegisterRangeInstruction).startRegister)
                    }
                    for (at in sites) {
                        val ringRegister = (code[at] as RegisterRangeInstruction).startRegister + offset
                        assertEquals("$name: ${classDef.type} builds a photo without asking about its ring",
                            listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT_OBJECT, Opcode.CHECK_CAST),
                            code.subList(at - 3, at).map { it.opcode })
                        assertEquals("$name: the profiles hook", PROFILE_RING, code[at - 3].reference())
                        assertEquals("$name: reads the ring kind", ringRegister, (code[at - 3] as RegisterRangeInstruction).startRegister)
                        assertEquals("$name: and puts it back", ringRegister, (code[at - 2] as OneRegisterInstruction).registerA)
                        assertEquals("$name: as a ring kind", ring, code[at - 1].reference())
                    }
                }
                val status = context.mutableClassDefBy(SETTINGS_STATUS).methods.single { it.name == "storyRings" }.code()
                assertEquals("$name: the settings screen doesn't show the switches",
                    listOf(Opcode.CONST_4, Opcode.RETURN), status.take(2).map { it.opcode })
                assertEquals("$name: the settings screen doesn't show the switches",
                    1, (status[0] as NarrowLiteralInstruction).narrowLiteral)
                checked += name
            }
        }
        assertTrue("no fixture bundle for ${versions.joinToString()}", checked.isNotEmpty())
    }
}
