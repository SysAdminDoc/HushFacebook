/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.seen

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.downloads.video.VideoFeedStoryMenuFingerprint
import app.morphe.patches.facebook.downloads.video.postMenuSlice
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.hook.feedFilterHookPatch
import app.morphe.patches.facebook.misc.extension.PatchLogCapture
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.patches.facebook.navigation.bottomtabbar.REELS_SHELF_TRACE
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Hide seen posts' anchor on every Facebook build the bundle declares: the viewport logger's one
 * persistSeenState, which loads its trace string and reads the unit's id through getCacheId, and
 * the one dwell runnable that calls it. Then the patch on that runnable: a range call to the
 * extension on the unit's register sits right after the dwell check's if-ltz, ahead of the News
 * Feed surface check, persistSeenState itself is untouched, and SettingsStatus says the patch is
 * in. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class HideSeenPostsFixtureTest {
    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    /** Mark as read finds the post menu through a fingerprint that keeps its match between contexts. */
    @Before
    @After
    fun forgetTheLastMatch() {
        VideoFeedStoryMenuFingerprint.clearMatch()
    }

    /**
     * The feed guard is what keeps a remembered post out, so the patch brings it. Picked on its own
     * without another feed patch, it used to remember posts and never hide one.
     */
    @Test
    fun `the patch brings the feed guard that hides what it remembers`() {
        assertTrue("Hide seen posts doesn't bring the feed guard", feedFilterHookPatch in hideSeenPostsPatch.dependencies)
    }

    private fun declaredBundles(): Map<String, List<File>> {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        return versions.associateWith { version -> Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") } }
    }

    @Test
    fun `each declared build hands the unit to the extension right after the dwell check, ahead of the News Feed skip`() {
        val checked = mutableSetOf<String>()
        for ((version, bundles) in declaredBundles()) {
            for (bundle in bundles) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, SEEN_TRACE).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val methods = holders.flatMap { holder -> holder.methods.filter(::isSeenMethod).map { holder to it } }
                assertEquals("$name: persistSeenState methods", 1, methods.size)
                val (holder, seen) = methods.single()
                val runnerHolders = FixtureDex.classesHolding(bundle, DWELL_TRACE).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val runners = runnerHolders.flatMap { runnerHolder ->
                    runnerHolder.methods.filter { isDwellRunner(it, seen) }.map { runnerHolder to it }
                }
                assertEquals("$name: dwell runnables calling persistSeenState", 1, runners.size)
                val (runnerHolder, runner) = runners.single()
                val gate = dwellGateIn(runner, seen)
                assertNotNull("$name: no dwell check before persistSeenState", gate)
                val original = runner.code()
                val seenSize = seen.code().size

                val shelf = FixtureDex.classesHolding(bundle, REELS_SHELF_TRACE).single()
                val click = FixtureDex.classesHolding(bundle, "reelsIfuClickEvent").single()
                val postMenu = postMenuSlice(bundle)
                val context = PatchContexts.of(
                    (listOf(holder, runnerHolder, shelf, click, ExtensionDex.classDef(SETTINGS_STATUS),
                        ExtensionDex.classDef(SEEN_POSTS)) + postMenu.classes).distinctBy { it.type },
                )
                forgetTheLastMatch()
                val warnings = PatchLogCapture.warnings { hideSeenPostsPatch.execute(context) }
                assertEquals("$name: a part of the patch stood down", emptyList<String>(), warnings)

                // #790: Mark as read, through a helper right after Facebook fills a post menu.
                val creator = context.mutableClassDefBy(postMenu.site.definingClass)
                val menuHelper = creator.methods.single { it.name == MARK_AS_READ_MENU_HELPER }
                val addRow = menuHelper.code().single { it.opcode == Opcode.INVOKE_STATIC_RANGE }
                assertEquals("$name: the extension's row", ADD_MARK_AS_READ, (addRow as ReferenceInstruction).reference.toString())
                assertTrue("$name: the extension has no $ADD_MARK_AS_READ", ExtensionDex.classDef(SEEN_POSTS).methods.any {
                    "$SEEN_POSTS->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == ADD_MARK_AS_READ
                })

                // #754: filter only the render copy, after the native minimum count. The card's
                // video comes from the same field and readers that open it when it's tapped.
                val render = context.mutableClassDefBy(shelf.type).methods.single { it.name == "render" }.code()
                val cards = render.indexOfFirst {
                    ((it as? ReferenceInstruction)?.reference as? MethodReference)?.toString() ==
                        "$SEEN_POSTS->reelCards(Ljava/util/ArrayList;)Ljava/util/ArrayList;"
                }
                assertTrue("$name: missing shelf filter", cards >= 2)
                val copy = (render[cards - 2] as ReferenceInstruction).reference as MethodReference
                assertEquals("Ljava/util/ArrayList;", copy.returnType)
                assertEquals("Ljava/util/Collection;", copy.parameterTypes.single().toString())
                val register = (render[cards - 1] as OneRegisterInstruction).registerA
                assertEquals(register, (render[cards] as RegisterRangeInstruction).startRegister)
                assertEquals(Opcode.MOVE_RESULT_OBJECT, render[cards + 1].opcode)
                assertEquals(register, (render[cards + 1] as OneRegisterInstruction).registerA)
                val reader = context.mutableClassDefBy(SEEN_POSTS).methods.single { it.name == "reelVideoId" }.code()
                val references = reader.filterIsInstance<ReferenceInstruction>().map { it.reference }
                    .filter { it is MethodReference || it is FieldReference }
                val tap = click.methods.single { holdsString(it, "reelsIfuClickEvent") }
                val calls = tap.code().filterIsInstance<ReferenceInstruction>().map { it.reference }
                    .filter { it is MethodReference || it is FieldReference }
                val id = calls.indexOfFirst { it is MethodReference && it.name == "getId" }
                assertTrue("$name: no video on tap", id >= 3)
                assertEquals("$name: tapped video", calls.subList(id - 3, id + 1), references)

                val patched = context.mutableClassDefBy(runner.definingClass).methods
                    .single { isDwellRunner(it, seen) }.code()
                assertEquals("$name: one instruction added", original.size + 1, patched.size)
                val call = patched[gate!!.index]
                assertEquals("$name: the dwell check comes first", Opcode.IF_LTZ, patched[gate.index - 1].opcode)
                assertEquals("$name: the added instruction", Opcode.INVOKE_STATIC_RANGE, call.opcode)
                assertEquals("$name: the call", SEEN,
                    ((call as ReferenceInstruction).reference as MethodReference).toString())
                val persist = original.first {
                    ((it as? ReferenceInstruction)?.reference as? MethodReference)?.name == SEEN_METHOD
                } as FiveRegisterInstruction
                assertEquals("$name: the feed unit's register", persist.registerE, (call as RegisterRangeInstruction).startRegister)
                assertEquals("$name: one register handed over", 1, call.registerCount)
                assertEquals("$name: the News Feed surface check follows", original[gate.index].opcode, patched[gate.index + 1].opcode)
                assertEquals("$name: persistSeenState itself is untouched", seenSize,
                    context.mutableClassDefBy(seen.definingClass).methods.single { isSeenMethod(it) }.code().size)

                val status = context.mutableClassDefBy(SETTINGS_STATUS).methods.single { it.name == "seenPosts" }
                assertEquals("$name: SettingsStatus.seenPosts() isn't switched on", 1,
                    (status.code()[0] as NarrowLiteralInstruction).narrowLiteral)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", declaredBundles().keys, checked)
    }

    /**
     * A build whose Home Reels row has another shape still remembers and hides posts. The row's half
     * refused the whole patch before (589's and 591's Android 9 builds, 2026-12-22). Played by a
     * build with no tap handler to read a reel's video from, and no post menu for Mark as read.
     */
    @Test
    fun `a Home Reels row the patch can't read keeps its reels and leaves the rest of the patch in`() {
        for (bundle in declaredBundles().values.flatten()) {
            val name = bundle.name
            val holder = FixtureDex.classesHolding(bundle, SEEN_TRACE).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                .single { it.methods.any(::isSeenMethod) }
            val seen = holder.methods.single(::isSeenMethod)
            val runnerHolder = FixtureDex.classesHolding(bundle, DWELL_TRACE).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                .single { owner -> owner.methods.any { isDwellRunner(it, seen) } }
            val shelf = FixtureDex.classesHolding(bundle, REELS_SHELF_TRACE).single()
            val click = FixtureDex.classesHolding(bundle, "reelsIfuClickEvent").single()
            val classes = listOf(holder, runnerHolder, shelf, ExtensionDex.classDef(SETTINGS_STATUS), ExtensionDex.classDef(SEEN_POSTS))
            assertTrue("$name: the tap handler is in a class the patch needs anyway", classes.none { it.type == click.type })
            val context = PatchContexts.of(classes.distinctBy { it.type })
            forgetTheLastMatch()
            val warnings = PatchLogCapture.warnings { hideSeenPostsPatch.execute(context) }
            assertEquals("$name: $warnings", 2, warnings.size)
            assertTrue("$name: the log doesn't say what stays: $warnings", warnings.any { "Home's Reels row" in it })
            assertTrue("$name: no post menu stood down the whole patch: $warnings", warnings.any { "Mark as read" in it })
            assertEquals("$name: the row changed", shelf.methods.single { it.name == "render" }.code().map { it.opcode },
                context.mutableClassDefBy(shelf.type).methods.single { it.name == "render" }.code().map { it.opcode })
            val runner = context.mutableClassDefBy(runnerHolder.type).methods.single { isDwellRunner(it, seen) }.code()
            assertEquals("$name: the unit isn't handed to the extension", 1,
                runner.count { (it as? ReferenceInstruction)?.reference?.toString() == SEEN })
            val status = context.mutableClassDefBy(SETTINGS_STATUS).methods.single { it.name == "seenPosts" }
            assertEquals("$name: SettingsStatus.seenPosts() isn't switched on", 1,
                (status.code()[0] as NarrowLiteralInstruction).narrowLiteral)
        }
    }
}
