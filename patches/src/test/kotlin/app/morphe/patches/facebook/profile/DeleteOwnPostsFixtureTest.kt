/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.profile

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.ads.sponsoredprofile.SPONSORED_TEST_KEY
import app.morphe.patches.facebook.ads.sponsoredprofile.mutableRender
import app.morphe.patches.facebook.ads.sponsoredprofile.timelineStory
import app.morphe.patches.facebook.comments.options.GLIMPSE_BUBBLE
import app.morphe.patches.facebook.comments.options.OPTION_REPORT_TO_ADMIN
import app.morphe.patches.facebook.comments.options.glimpseHandler
import app.morphe.patches.facebook.comments.options.optionHelper
import app.morphe.patches.facebook.comments.options.optionKinds
import app.morphe.patches.facebook.comments.options.sheetRender
import app.morphe.patches.facebook.comments.options.sheetRowBuilder
import app.morphe.patches.facebook.downloads.photo.COMMENT_SHEET_SOCKET
import app.morphe.patches.facebook.downloads.story.LIST_BUILDER
import app.morphe.patches.facebook.downloads.story.STORY_VIEWER_MORE_MENU
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.GRAPHQL_STORY
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.patches.facebook.misc.resignedtrust.FB_USER_SESSION
import app.morphe.patches.facebook.misc.resignedtrust.sessionLookupEnd
import app.morphe.patches.facebook.notifications.madeFromNothing
import com.android.tools.smali.dexlib2.AccessFlags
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
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #635: on each declared build and ABI, one class made from nothing holds Facebook's story
 * delete, A00(DeleteStoryMethod$Params, FbUserSession) naming itself "DeleteStoryHelper" and
 * answering a Guava future, and DeleteStoryMethod$Params reads a Parcel as the legacy API post id,
 * the story id and the delete mode, the order OwnPosts writes them. After the patch, OwnPosts'
 * stubs make that helper and run its delete, its session stub asks a session lookup, and the
 * timeline story component's render method hands its unit to OwnPosts.saw first, going on to its
 * own code when that answers false. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and
 * skips without it.
 */
class DeleteOwnPostsFixtureTest {
    private val versions = Fixtures.versions()

    private val Instruction.call: MethodReference?
        get() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private val Instruction.field: FieldReference?
        get() = (this as? ReferenceInstruction)?.reference as? FieldReference

    private val Instruction.string: String?
        get() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

    private fun Method.parameters() = parameterTypes.map { it.toString() }

    private fun Method.body(): List<Instruction> = implementation?.instructions?.toList() ?: emptyList()

    @Test
    fun `each declared build has the post menu's delete, and the timeline hands each post to the list first`() {
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name

                // The helper the post menu's Delete runs.
                val helpers = FixtureDex.classesHolding(bundle, DELETE_STORY_HELPER)
                    .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                    .filter { classDef -> madeFromNothing(classDef) && classDef.methods.count(::isDeleteStory) == 1 }
                assertEquals("$name: story delete helpers", 1, helpers.size)
                val helper = helpers.single()
                val delete = helper.methods.single(::isDeleteStory)
                val future = FixtureDex.classes(bundle, setOf(delete.returnType)).getValue(delete.returnType)
                assertEquals("$name: the delete answers a Guava future", "Lcom/google/common/util/concurrent/AbstractFuture;",
                    future.superclass)

                // What the extension writes into the Parcel is what the Parcel constructor reads.
                val params = FixtureDex.classes(bundle, setOf(DELETE_STORY_PARAMS)).getValue(DELETE_STORY_PARAMS)
                assertParcelOrder(name, params)

                val lookups = sessionLookups(bundle)
                assertTrue("$name: no session lookup", lookups.isNotEmpty())
                val component = FixtureDex.classesHolding(bundle, SPONSORED_TEST_KEY).single()
                val story = FixtureDex.classes(bundle, setOf(GRAPHQL_STORY)).getValue(GRAPHQL_STORY)

                assertThrows("$name: a build without the helper must refuse the patch", PatchException::class.java) {
                    PatchContexts.of(lookups).run { findDeleteStoryAnchors() }
                }

                val enums = FixtureDex.classesHolding(bundle, OPTION_REPORT_TO_ADMIN)
                val kinds = optionKinds(enums)
                val holders = FixtureDex.classesHolding(bundle, GLIMPSE_BUBBLE)
                val add = optionHelper(glimpseHandler(holders, kinds)!!, kinds)!!
                val options = FixtureDex.classes(bundle, setOf(add.definingClass)).getValue(add.definingClass)
                val original = options.methods.single {
                    it.name == add.name && it.parameters() == add.parameterTypes.map(CharSequence::toString)
                }
                assertTrue("$name: the third argument is the option kind", original.parameters()[2] in kinds)
                assertEquals("$name: the last argument is the action", "Lkotlin/jvm/functions/Function0;", original.parameters().last())
                val menuClass = FixtureDex.classes(bundle, setOf(STORY_VIEWER_MORE_MENU)).getValue(STORY_VIEWER_MORE_MENU)
                val archiveMenu = menuClass.methods.single {
                    it.parameters().lastOrNull() == LIST_BUILDER && it.body().any { ins -> ins.string == "Delete_Menu_Test_Key" }
                }
                val make = archiveMenu.body().mapNotNull { it.call }.single {
                    it.name == "<init>" && it.parameterTypes.getOrNull(3)?.toString() == FB_USER_SESSION
                }
                val audience = "Lcom/facebook/stories/model/AudienceControlData;"
                val regular = "Lcom/facebook/audience/snacks/model/RegularStoryCard;"
                val support = FixtureDex.classes(bundle, setOf(make.definingClass, make.parameterTypes.first().toString(), audience, regular))
                val viewerType = make.parameterTypes.last().toString()
                val viewer = FixtureDex.classesHolding(bundle, "StoryViewerContextImpl").single { viewerType in it.interfaces }
                val viewerSession = archiveMenu.body().mapNotNull { it.call }.single {
                    it.returnType == FB_USER_SESSION && it.parameterTypes.map(CharSequence::toString) == listOf(viewerType)
                }
                val listener = support.getValue(make.definingClass)
                val click = listener.methods.single { it.name != "<init>" }
                val constructors = click.body().mapNotNull { it.call }.filter { it.name == "<init>" }.map { it.definingClass }
                val dialogs = FixtureDex.classes(bundle, constructors.toSet()).values
                val archive = OWN_POSTS.replace("OwnPosts;", "OwnArchivedStories;")
                val sheets = FixtureDex.classesHolding(bundle, COMMENT_SHEET_SOCKET)
                val render = sheetRender(sheets)!!
                val row = sheetRowBuilder(render)!!
                val code = render.body()
                // The native Delete row has both its title and its accessibility label.
                val position = code.indices.single {
                    code[it].call == row && code[it - 1].opcode == Opcode.MOVE_RESULT_OBJECT
                }
                val lambda = code[position - 6].call!!
                assertEquals(listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "I"), lambda.parameterTypes.map { it.toString() })
                val payload = FixtureDex.classes(bundle, setOf(lambda.definingClass)).getValue(lambda.definingClass)
                val show = payload.methods.flatMap { it.body() }.mapNotNull { it.call }.single {
                    it.parameterTypes.getOrNull(1)?.toString() == "Lcom/facebook/api/ufiservices/common/FeedbackLoggingParams;" &&
                        it.parameterTypes.getOrNull(2)?.toString() == FB_USER_SESSION
                }
                val dialogType = FixtureDex.classes(bundle, setOf(show.definingClass)).getValue(show.definingClass)
                val commentsType = OWN_POSTS.replace("OwnPosts;", "OwnComments;")
                val oldMenu = sheets + payload + dialogType + ExtensionDex.classDef(commentsType)
                val audienceScreen = FixtureDex.classes(bundle, setOf(AUDIENCE_SCREEN)).getValue(AUDIENCE_SCREEN)
                val context = PatchContexts.of(
                    (listOf(helper, future, component, story, options, audienceScreen) + holders + enums + lookups +
                        support.values + dialogs + menuClass + viewer + ExtensionDex.classDef(archive) + oldMenu +
                        listOf(ExtensionDex.classDef(SETTINGS_STATUS), ExtensionDex.classDef(OWN_POSTS))).distinctBy { it.type },
                )
                val found = with(context) { timelineStory() }
                val own = with(context) { mutableRender(found) }.implementation!!.instructions.toList()
                deleteOwnPostsPatch.execute(context)
                assertOwnPostsFilled(name, context, helper, delete)
                val patched = context.mutableClassDefBy(render.definingClass).methods.single {
                    it.name == render.name && it.parameters() == render.parameters()
                }.body()
                val sheetAt = patched.indexOfFirst { it.call?.name == "offeredSheet" }
                assertTrue("$name: remember Delete on the older comment sheet", sheetAt > 3)
                assertEquals(row, patched[sheetAt - 4].call)
                assertEquals(Opcode.IF_EQZ, patched[sheetAt - 2].opcode)
                assertEquals("add", patched[sheetAt - 1].call?.name)
                assertEquals((code[position - 6] as FiveRegisterInstruction).registerD,
                    (patched[sheetAt] as FiveRegisterInstruction).registerC)
                val ownComments = context.mutableClassDefBy(commentsType).methods
                assertEquals("only the review action opens the native confirmation", listOf("openSheet"),
                    ownComments.filter { method -> method.body().any { it.call == show } }.map { it.name })
                assertEquals(1, ownComments.single { it.name == "inspectSheet" }.body().count { it.call?.name == "rememberSheet" })

                val patchedMenu = context.mutableClassDefBy(menuClass.type).methods.single {
                    it.name == archiveMenu.name && it.parameters() == archiveMenu.parameters()
                }.body()
                val calls = patchedMenu.mapNotNull { it.call }
                val addAt = calls.indexOfFirst { it.definingClass == LIST_BUILDER && it.name == "add" }
                assertTrue("$name: keep the native delete action", addAt >= 0)
                assertEquals("$name: only after Facebook adds Delete", archive, calls[addAt + 1].definingClass)
                assertEquals("offered", calls[addAt + 1].name)
                assertEquals(2, calls.count { it.definingClass == LIST_BUILDER && it.name == "add" })
                assertEquals("$name: the original listener still chooses the dialog",
                    click.body().map { it.opcode }, context.mutableClassDefBy(listener.type).methods
                        .single { it.name == click.name }.body().map { it.opcode })
                val reader = context.mutableClassDefBy(archive).methods.single { it.name == "inspect" }.body()
                assertEquals("$name: check the viewer session, window and bucket owner before taking a snapshot",
                    listOf(FB_USER_SESSION, "Landroid/app/Activity;", audience, "Ljava/lang/Object;"),
                    reader.mapNotNull { it.call?.returnType })
                val lookup = reader.indexOfFirst { it.call?.returnType == FB_USER_SESSION }
                assertEquals(viewerSession.toString(), reader[lookup].call.toString())
                assertEquals(Opcode.IF_NE, reader[lookup + 2].opcode)
                val snapshot = reader.single { it.call?.name == "snapshot" } as RegisterRangeInstruction
                assertEquals(8, snapshot.registerCount)
                // 591's viewer has a second one of the shape, which marks it attached.
                val release = context.mutableClassDefBy(viewer.type).methods.single { method ->
                    method.name != "<init>" && !AccessFlags.STATIC.isSet(method.accessFlags) &&
                        method.returnType == "V" && method.parameterTypes.isEmpty() &&
                        method.body().any { it.call?.definingClass == "Ljava/util/Map;" && it.call?.name == "get" }
                }
                assertEquals("$archive->viewerClosed(Ljava/lang/Object;)V", release.body().first().call.toString())
                val menu = context.mutableClassDefBy(options.type).methods.single {
                    it.name == original.name && it.parameters() == original.parameters()
                }.body()
                val hook = menu.first()
                assertEquals("$name: the option hook", Opcode.INVOKE_STATIC_RANGE, hook.opcode)
                val comments = OWN_POSTS.replace("OwnPosts;", "OwnComments;")
                assertEquals("$name: only observe what Facebook offers",
                    "$comments->offered(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)V",
                    hook.call.toString())
                assertEquals(original.implementation!!.registerCount - 4, (hook as RegisterRangeInstruction).startRegister)
                assertEquals(4, hook.registerCount)
                assertEquals("$name: original menu intact", original.body().map { it.opcode }, menu.drop(1).map { it.opcode })

                val body = with(context) { mutableRender(found) }.implementation!!.instructions.toList()
                val loaded = body.size - own.size - 5
                assertTrue("$name: the check loads the unit first", loaded in 1..2)
                assertEquals("$name: the unit goes into v0", Opcode.MOVE_OBJECT_FROM16, body[0].opcode)
                assertEquals("$name: the render method asks OwnPosts first", OWN_POSTS_HOOK, body[loaded].call.toString())
                assertEquals("$name: with the unit", 0, (body[loaded] as FiveRegisterInstruction).registerC)
                assertEquals("$name: its answer", Opcode.MOVE_RESULT, body[loaded + 1].opcode)
                assertEquals("$name: false draws the row", Opcode.IF_EQZ, body[loaded + 2].opcode)
                assertEquals("$name: true would draw nothing", Opcode.RETURN_OBJECT, body[loaded + 4].opcode)
                assertSame(
                    "$name: a false answer goes on to the render method's own code",
                    body[loaded + 5],
                    (body[loaded + 2] as BuilderOffsetInstruction).target.location.instruction,
                )
                assertEquals("$name: the render method's own code follows, whole", own.map { it.opcode },
                    body.drop(loaded + 5).map { it.opcode })
                // Last: its build without the screen becomes the patcher's current one.
                assertAudienceSave(name, context, audienceScreen)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /**
     * DeleteStoryMethod$Params' Parcel constructor reads two strings into the fields its toString
     * names legacyApiPostId and storyId, in that order, then the delete mode by its name.
     */
    private fun assertParcelOrder(name: String, params: ClassDef) {
        val parcel = params.methods.singleOrNull {
            it.name == "<init>" && it.parameters() == listOf("Landroid/os/Parcel;") && AccessFlags.PUBLIC.isSet(it.accessFlags)
        }
        assertTrue("$name: DeleteStoryMethod\$Params has a public (Parcel) constructor", parcel != null)
        val read = parcel!!.body()
        val stored = read.indices.filter { read[it].call?.name == "readString" }.mapNotNull { at ->
            read.drop(at + 1).firstOrNull { it.opcode == Opcode.IPUT_OBJECT }?.field?.name
        }.distinct()
        val modes = read.mapNotNull { it.string }.toSet()
        assertTrue("$name: the third string read is the delete mode's name, $modes", "LOCAL_ONLY" in modes)

        val described = params.methods.single { it.name == "toString" && it.parameters().isEmpty() }.body()
        val labels = described.indices.mapNotNull { at ->
            val label = described[at].string ?: return@mapNotNull null
            val next = described.getOrNull(at + 1)?.takeIf { it.opcode == Opcode.IGET_OBJECT }?.field ?: return@mapNotNull null
            next.name to label
        }.toMap()
        assertEquals("$name: the Parcel constructor's first two strings", listOf("legacyApiPostId", "storyId"),
            stored.take(2).map { labels[it] })
    }

    /**
     * Who can see a post: the screen Facebook changes it on makes one request from constants, and
     * OwnPosts gets the same one. Every call and field it borrows is public where it's declared, its
     * arguments fill the request's constructor, and a build whose screen saves another way keeps the
     * stubs, so the list shows no button for it.
     */
    private fun assertAudienceSave(name: String, context: BytecodePatchContext, screen: ClassDef) {
        val stubs = context.mutableClassDefBy(OWN_POSTS).methods
        fun code(stub: String) = stubs.single { it.name == stub }.body()

        assertEquals("$name: audiencePatched() answers true", 1, (code("audiencePatched")[0] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals("$name: the stub asks the helper", "$OWN_POSTS->$AUDIENCE_HELPER(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/Object;",
            code("sendAudience")[0].call.toString())
        val sent = code(AUDIENCE_HELPER)
        val texts = sent.mapNotNull { it.string }
        assertEquals("$name: the fields Facebook's screen sends, and its request", listOf("allow", "deny", "base_state",
            "tag_expansion_state", "UNSPECIFIED", "node_id", "privacy", "input", AUDIENCE_MUTATION, "input", "fbandroid"), texts)

        // Facebook's own screen makes every one of these calls.
        val theirs = screen.methods.single { method -> method.body().any { it.string == AUDIENCE_MUTATION } }.body()
        val known = theirs.mapNotNull { (it as? ReferenceInstruction)?.reference }
            .filter { it is MethodReference || it is FieldReference }.map { it.toString() }.toSet()
        val borrowed = sent.mapNotNull { (it as? ReferenceInstruction)?.reference }
            .filter { it is MethodReference || it is FieldReference }.map { it.toString() }
            .filterNot { it.startsWith("Ljava/util/Collections;") || it.endsWith("GraphQlQueryParamSet;-><init>()V") }
        assertEquals("$name: calls Facebook's screen doesn't make", emptyList<String>(), borrowed.filterNot { it in known })
        assertEquals("$name: the request goes out in one run of registers", 1, sent.count { it.opcode == Opcode.INVOKE_DIRECT_RANGE })
        val request = sent.single { it.opcode == Opcode.INVOKE_DIRECT_RANGE }
        val words = 1 + request.call!!.parameterTypes.sumOf { if (it.toString() == "J" || it.toString() == "D") 2 else 1 }.toInt()
        assertEquals("$name: the request's registers", words, (request as RegisterRangeInstruction).registerCount)

        val other = PatchContexts.of(listOf(ExtensionDex.classDef(OWN_POSTS)))
        other.run {
            assertEquals("$name: a build without the screen", null, findAudienceSave())
            fillAudience(null)
        }
        assertEquals("$name: and no button there", 0,
            (other.mutableClassDefBy(OWN_POSTS).methods.single { it.name == "audiencePatched" }.body()[0] as NarrowLiteralInstruction).narrowLiteral)
    }

    /** The classes holding a public static (Context) lookup of the FbUserSession, as the patch finds them. */
    private fun sessionLookups(bundle: java.io.File): List<ClassDef> {
        val shaped = FixtureDex.methodsWhere(bundle, dexFilter = { true }) { method ->
            method.returnType == FB_USER_SESSION && AccessFlags.STATIC.isSet(method.accessFlags) &&
                method.parameters() == listOf("Landroid/content/Context;")
        }
        val owners = FixtureDex.classes(bundle, shaped.map { it.definingClass }.toSet())
        return shaped.filter { sessionLookupEnd(owners.getValue(it.definingClass), it) != null }
            .map { owners.getValue(it.definingClass) }.distinctBy { it.type }
    }

    /**
     * OwnPosts' stubs after the patch: patched() answers true, userSession asks a lookup and returns
     * its answer, and deleteStory casts its two arguments, makes [helper] from nothing in the spare
     * one and returns what [delete] answers.
     */
    private fun assertOwnPostsFilled(name: String, context: BytecodePatchContext, helper: ClassDef, delete: Method) {
        val stubs = context.mutableClassDefBy(OWN_POSTS).methods
        fun code(stub: String) = stubs.single { it.name == stub }.implementation!!.instructions.toList()

        val patched = code("patched")
        assertEquals("$name: patched() answers true", 1, (patched[0] as NarrowLiteralInstruction).narrowLiteral)

        val session = code("userSession")
        assertEquals("$name: userSession's call", Opcode.INVOKE_STATIC_RANGE, session[0].opcode)
        assertEquals("$name: userSession asks a session lookup", FB_USER_SESSION, session[0].call!!.returnType)
        assertEquals(Opcode.RETURN_OBJECT, session[2].opcode)

        val run = code("deleteStory")
        fun type(at: Int) = ((run[at] as ReferenceInstruction).reference as TypeReference).type
        assertEquals("$name: the parameters' cast", DELETE_STORY_PARAMS, type(0))
        assertEquals("$name: the session's cast", FB_USER_SESSION, type(1))
        assertEquals("$name: a new helper", helper.type, type(2))
        assertEquals("$name: its constructor", "${helper.type}-><init>()V", run[3].call.toString())
        assertEquals("$name: the delete", "${helper.type}->${delete.name}($DELETE_STORY_PARAMS$FB_USER_SESSION)${delete.returnType}",
            run[4].call.toString())
        assertEquals(Opcode.INVOKE_VIRTUAL, run[4].opcode)
        assertEquals(Opcode.MOVE_RESULT_OBJECT, run[5].opcode)
        assertEquals("$name: answers the future", (run[5] as OneRegisterInstruction).registerA, (run[6] as OneRegisterInstruction).registerA)
        assertEquals(Opcode.RETURN_OBJECT, run[6].opcode)
    }
}
