/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.options

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.downloads.video.GRAPHQL_STORY
import app.morphe.patches.facebook.downloads.video.GRAPHQL_STORY_ATTACHMENT
import app.morphe.patches.facebook.downloads.video.MENU
import app.morphe.patches.facebook.downloads.video.PLAYER_ORIGIN
import app.morphe.patches.facebook.downloads.video.VIEW
import app.morphe.patches.facebook.downloads.video.VideoFeedStoryMenuFingerprint
import app.morphe.patches.facebook.downloads.video.fillsPostMenu
import app.morphe.patches.facebook.downloads.video.opensPostMenu
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.isStringTableCall
import app.morphe.patches.facebook.misc.resignedtrust.FB_USER_SESSION
import app.morphe.patches.facebook.misc.resignedtrust.sessionLookupEnd
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.util.MethodUtil
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Block in a post's menu (#714) on every declared build: the post menu calls a helper of its own
 * right after Facebook fills it, the helper hands the extension the menu, the view, what the menu
 * is for and Facebook's profile Block helper, profile and source classes, every one of which the
 * menu builder's class may name, and the extension's session stub asks Facebook's own lookup.
 * Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class PostBlockFixtureTest {
    private val versions = Fixtures.versions()

    @Before
    @After
    fun forgetTheLastMatch() {
        VideoFeedStoryMenuFingerprint.clearMatch()
    }

    private fun Instruction.methodRef() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun holds(method: Method, string: String) = method.implementation?.instructions?.any {
        ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == string
    } == true

    private fun isVideoMenu(method: Method): Boolean {
        val parameters = method.parameterTypes.map(CharSequence::toString)
        return method.returnType == "V" && parameters.size >= 3 && parameters[0] == MENU && parameters[1] == VIEW &&
            parameters.last() == PLAYER_ORIGIN && holds(method, "VideoFeedStoryMenuHelper")
    }

    /** The classes holding a public static (Context) lookup of the FbUserSession, as the patch finds them. */
    private fun sessionLookups(bundle: File): List<ClassDef> {
        val shaped = FixtureDex.methodsWhere(bundle, dexFilter = { true }) { method ->
            method.returnType == FB_USER_SESSION && AccessFlags.STATIC.isSet(method.accessFlags) &&
                method.parameterTypes.map(CharSequence::toString) == listOf("Landroid/content/Context;")
        }
        val owners = FixtureDex.classes(bundle, shaped.map { it.definingClass }.toSet())
        return shaped.filter { sessionLookupEnd(owners.getValue(it.definingClass), it) != null }
            .map { owners.getValue(it.definingClass) }.distinctBy { it.type }
    }

    @Test
    fun `each declared build opens Facebook's block helper from a row the post menu adds`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                forgetTheLastMatch()
                val name = bundle.name

                // ---- the post menu, found as See who shared's test finds it ----------------------
                val menus = FixtureDex.methodsWhere(bundle, { dex -> dex.stringSection.any { it == "VideoFeedStoryMenuHelper" } }, ::isVideoMenu)
                assertEquals("$name: the video feed's menu", 1, menus.size)
                val videoMenu = menus.single()
                val signature = videoMenu.parameterTypes.map(CharSequence::toString)
                val base = FixtureDex.classes(bundle, setOf(videoMenu.definingClass)).getValue(videoMenu.definingClass).superclass!!
                val baseClass = FixtureDex.classes(bundle, setOf(base)).getValue(base)
                val owners = setOf(base) + baseClass.interfaces
                fun fills(instruction: Instruction) = fillsPostMenu(instruction, baseClass, videoMenu.name, signature)
                val sites = FixtureDex.methodsWhere(bundle, { dex ->
                    dex.methodSection.any { it.definingClass in owners && it.name == videoMenu.name }
                }) { method ->
                    opensPostMenu(method, signature) && method.implementation?.instructions?.any(::fills) == true
                }
                assertEquals("$name: one place fills a post menu", 1, sites.size)
                val site = sites.single()
                val callIndex = site.code().indexOfFirst(::fills)
                val call = site.code()[callIndex] as RegisterRangeInstruction
                val props = signature[2]
                val tables = videoMenu.implementation!!.instructions.filter(::isStringTableCall)
                    .mapNotNull { it.methodRef()?.definingClass }.toSet()
                val types = setOf(videoMenu.definingClass, base, site.definingClass, props, GRAPHQL_STORY,
                    GRAPHQL_STORY_ATTACHMENT) + tables
                val classes = FixtureDex.classes(bundle, types)
                assertEquals("$name: classes read", types, classes.keys)
                val called = videoMenu.implementation!!.instructions.mapNotNull { it.methodRef()?.definingClass } +
                    videoMenu.implementation!!.instructions.filter { it.opcode == Opcode.NEW_INSTANCE }
                        .map { ((it as ReferenceInstruction).reference as TypeReference).type }
                val helpers = FixtureDex.classes(bundle, called.toSet() - types)

                // ---- Facebook's profile Block helper, as Block button on comments finds it -----------
                val blockOwners = FixtureDex.classesHolding(bundle, BLOCK_SHEET_QUERY).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val classOf = { type: String -> FixtureDex.classes(bundle, setOf(type)).values.singleOrNull() }
                val block = blockHelper(
                    blockOwners.flatMap { owner -> owner.methods.filter { holdsString(it, BLOCK_SHEET_QUERY) } },
                    classOf,
                ) { detail -> throw AssertionError("$name: $detail") }
                val blockClasses = FixtureDex.classes(bundle, setOf(block.helper, block.profile, block.source))
                blockClasses.values.forEach { classDef ->
                    assertTrue("$name: the menu builder's class can name ${classDef.type}",
                        classReachableFrom(classDef.accessFlags, classDef.type, site.definingClass))
                }

                // ---- Facebook's Context-to-session lookups ----------------------------------------
                val lookups = sessionLookups(bundle)
                assertTrue("$name: a session lookup", lookups.isNotEmpty())

                val context = PatchContexts.of(
                    (classes.values + helpers.values + blockOwners + blockClasses.values + lookups)
                        .distinctBy { it.type } + listOf(ExtensionDex.classDef(POST_BLOCK)),
                )
                postBlockPatch.execute(context)

                // ---- the stub: Facebook's lookup, its answer returned ----------------------------
                val stub = context.mutableClassDefBy(POST_BLOCK).methods.single { it.name == POST_BLOCK_SESSION }.code()
                assertEquals("$name: the stub asks a lookup", Opcode.INVOKE_STATIC_RANGE, stub[0].opcode)
                val asked = stub[0].methodRef()!!
                assertTrue("$name: one of Facebook's lookups", lookups.any { it.type == asked.definingClass })
                assertEquals("$name: the lookup's answer", FB_USER_SESSION, asked.returnType)
                assertEquals(Opcode.MOVE_RESULT_OBJECT, stub[1].opcode)
                assertEquals(Opcode.RETURN_OBJECT, stub[2].opcode)

                // ---- the menu: the helper right after Facebook fills it -------------------------
                val creator = context.mutableClassDefBy(site.definingClass)
                val helper = creator.methods.single { it.name == POST_BLOCK_MENU_HELPER }
                assertTrue("$name: the helper is static", AccessFlags.STATIC.isSet(helper.accessFlags))
                assertEquals("$name: the helper takes the menu, the view and the props", listOf(MENU, VIEW, props),
                    helper.parameterTypes.map(CharSequence::toString))
                val patched = creator.methods.single { MethodUtil.methodSignaturesMatch(it, site) }.code()
                assertTrue("$name: Facebook's fill stays where it was", fills(patched[callIndex]))
                val hook = patched[callIndex + 1] as RegisterRangeInstruction
                assertEquals("$name: the hook calls the helper", POST_BLOCK_MENU_HELPER, patched[callIndex + 1].methodRef()!!.name)
                assertEquals("$name: the hook hands over the menu, the view and the props",
                    listOf(call.startRegister + 1, 3), listOf(hook.startRegister, hook.registerCount))
                val code = helper.code()
                assertEquals("$name: the helper names Facebook's block helper, profile and source",
                    listOf(block.helper, block.profile, block.source),
                    code.filter { it.opcode == Opcode.CONST_CLASS }.map { ((it as ReferenceInstruction).reference as TypeReference).type })
                val add = code.single { it.opcode == Opcode.INVOKE_STATIC_RANGE }
                assertEquals("$name: the extension's add", ADD_POST_BLOCK_ITEM, add.methodRef().toString())
                assertEquals("$name: the menu, the view, the item and the three classes", 6,
                    (add as RegisterRangeInstruction).registerCount)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
