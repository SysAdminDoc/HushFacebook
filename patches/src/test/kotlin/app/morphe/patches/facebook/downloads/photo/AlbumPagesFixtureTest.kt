/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.downloads.photo

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.downloads.video.GRAPHQL_STORY_ATTACHMENT
import app.morphe.patches.facebook.downloads.video.IMMUTABLE_LIST
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rest of a big album on every declared build (#702). The patch finds Facebook's own run of a
 * GraphQL request in the connection controller's kept `startFetchRequest` and the factory making a
 * request from the paginated media query's answer, and adds a public helper making that run, which
 * the extension's stub calls. The extension reads the photo viewer's kept classes by reflection:
 * the rule helper picking SetTokenMediaQuery for an attachment's media set token, the param's one
 * changeable String (`find_and_after`), the query's constructor, builder and reader, PageResult's
 * two fields, the page info's `end_cursor` and `has_next_page`, and the screen's session. Reads the
 * fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 *
 * Read 2026-12-14: `startFetchRequest` is 589 `LX/0888;` and 590 `LX/08lf;`, the factory 589
 * `LX/02Cm;->A00` and 590 `LX/01z9;->A00`. Only kept names, strings and the calls' shapes are used.
 */
class AlbumPagesFixtureTest {
    private val versions = Fixtures.versions()

    private fun bundles(version: String) = Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Method.types() = parameterTypes.map { it.toString() }

    private fun Instruction.called() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun Instruction.field() = (this as? ReferenceInstruction)?.reference as? FieldReference

    private fun Instruction.string() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

    private fun Instruction.type() = ((this as? ReferenceInstruction)?.reference as? TypeReference)?.type

    private fun Instruction.literal() = (this as? NarrowLiteralInstruction)?.narrowLiteral

    private fun isPublic(flags: Int) = AccessFlags.PUBLIC.isSet(flags)

    private fun isStatic(flags: Int) = AccessFlags.STATIC.isSet(flags)

    private fun isFinal(flags: Int) = AccessFlags.FINAL.isSet(flags)

    /** The bundle's classes holding the patch's fetch and request factory, by its own finders. */
    private fun runClasses(bundle: File): Pair<List<ClassDef>, List<ClassDef>> {
        val fetches = mutableListOf<ClassDef>()
        val factories = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            for (classDef in dex.classes) {
                if (classDef.type.startsWith(EXTENSION_CLASSES)) continue
                if (classDef.methods.any(::isStartFetchRequest)) fetches += ImmutableClassDef.of(classDef)
                if (classDef.methods.any(::isQueryRequest)) factories += ImmutableClassDef.of(classDef)
            }
        }
        return fetches to factories
    }

    /** [start] and every class and interface above it that the bundle carries. */
    private fun hierarchy(bundle: File, start: ClassDef): List<ClassDef> {
        val all = mutableMapOf(start.type to start)
        var wanted = (listOfNotNull(start.superclass) + start.interfaces).toSet()
        while (wanted.isNotEmpty()) {
            val got = FixtureDex.classes(bundle, wanted)
            all.putAll(got)
            wanted = got.values.flatMap { listOfNotNull(it.superclass) + it.interfaces }.toSet() - all.keys
        }
        return all.values.toList()
    }

    @Test
    fun `each declared build runs an album page through Facebook's own client from the stub`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in bundles(version)) {
                val name = bundle.name
                val (fetches, factories) = runClasses(bundle)
                assertEquals("$name: one class runs $START_FETCH_REQUEST", 1, fetches.size)
                val owner = fetches.single()
                assertTrue("$name: ${owner.type} isn't public, so the extension can't call its helper", isPublic(owner.accessFlags))
                val fetch = owner.methods.single(::isStartFetchRequest)
                val requestType = fetch.types()[3]
                val factoryOwner = factories.singleOrNull { it.type == requestType }
                assertNotNull("$name: no request factory on $requestType among ${factories.map { it.type }}", factoryOwner)
                val factory = factoryOwner!!.methods.single(::isQueryRequest)

                val paginated = FixtureDex.classes(bundle, setOf(PAGINATED_MEDIA_QUERY))[PAGINATED_MEDIA_QUERY]
                assertNotNull("$name: no $PAGINATED_MEDIA_QUERY", paginated)
                val query = pagedQueryType(paginated)
                assertEquals("$name: the factory takes what the paged query's builder answers", query, factory.types()[0])

                val run = albumPageRun(fetch, factory, query!!)
                assertNotNull("$name: no run of a request in ${owner.type}->$START_FETCH_REQUEST", run)
                run!!
                assertEquals("$name: the helper goes on the fetch's class", owner.type, run.owner)
                assertEquals("$name: the run answers a SettableFuture", "Lcom/google/common/util/concurrent/SettableFuture;",
                    run.run.returnType)
                assertEquals("$name: the run's Executor is read exactly when it takes three", run.run.parameterTypes.size == 3,
                    run.callbacks != null)

                val context = PatchContexts.of(listOf(owner, factoryOwner, paginated!!, ExtensionDex.classDef(ALBUM_PAGES)))
                context.fillAlbumPages()

                val helper = context.mutableClassDefBy(owner.type).methods.single { it.name == ALBUM_PAGE_HELPER }
                assertTrue("$name: the helper is public and static", isPublic(helper.accessFlags) && isStatic(helper.accessFlags))
                val made = helper.code()
                val callbacks = run.callbacks
                val expected = listOf(Opcode.CHECK_CAST, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.CHECK_CAST,
                    Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT) +
                    (if (callbacks != null) listOf(Opcode.SGET_OBJECT) else emptyList()) +
                    listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT)
                assertEquals("$name: the helper's instructions", expected, made.map { it.opcode })
                // p0 and p1, the query and the session, after three locals.
                assertEquals("$name: the query is cast to what the factory takes", factory.types()[0], made[0].type())
                assertEquals("$name: the factory", run.request.toString(), made[1].called().toString())
                assertEquals("$name: the factory gets the query", listOf(3), listOf((made[1] as FiveRegisterInstruction).registerC))
                assertEquals("$name: the session is cast to what the executor takes", run.executor.parameterTypes[0].toString(),
                    made[3].type())
                assertEquals("$name: the executor", run.executor.toString(), made[4].called().toString())
                assertEquals("$name: the executor gets the session", listOf(4), listOf((made[4] as FiveRegisterInstruction).registerC))
                val call = made[made.size - 3] as FiveRegisterInstruction
                assertEquals("$name: the run", run.run.toString(), made[made.size - 3].called().toString())
                if (callbacks != null) {
                    assertEquals("$name: the run's Executor", callbacks, made[6].field())
                    assertEquals("$name: the executor, the request and the Executor", listOf(1, 0, 2),
                        listOf(call.registerC, call.registerD, call.registerE))
                } else {
                    assertEquals("$name: the executor and the request", listOf(1, 0), listOf(call.registerC, call.registerD))
                    assertEquals("$name: two arguments", 2, call.registerCount)
                }

                val pages = context.mutableClassDefBy(ALBUM_PAGES)
                val stub = pages.methods.single { it.name == ALBUM_PAGE_STUB }.code()
                assertEquals("$name: the stub calls the helper",
                    "${owner.type}->$ALBUM_PAGE_HELPER(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;",
                    stub[0].called().toString())
                assertEquals("$name: and hands back its answer", listOf(Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT),
                    stub.subList(1, 3).map { it.opcode })
                val filled = pages.methods.single { it.name == ALBUM_PAGES_FILLED }.code()
                assertEquals("$name: filled() answers true", listOf(Opcode.CONST_4, Opcode.RETURN), filled.take(2).map { it.opcode })
                assertEquals("$name: filled() answers true", 1, filled[0].literal())
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `each declared build keeps the album query AlbumPages reads`() {
        val checked = mutableSetOf<String>()
        val wanted = setOf(RULE_HELPER, RULE, MEDIA_TYPE_PARAM, QUERY_PARAM, SET_TOKEN_QUERY, PAGINATED_MEDIA_QUERY, PAGE_RESULT,
            GRAPHQL_RESULT, CALLER_CONTEXT, FB_FRAGMENT_ACTIVITY, GRAPHQL_STORY_ATTACHMENT)
        for (version in versions) {
            for (bundle in bundles(version)) {
                val name = bundle.name
                val kept = FixtureDex.classes(bundle, wanted)
                assertEquals("$name: kept classes missing", emptySet<String>(), wanted - kept.keys)

                // The viewer's rule for an attachment: SetTokenMediaQuery when it has a media set token.
                val rules = kept.getValue(RULE_HELPER).methods.filter {
                    isStatic(it.accessFlags) && it.types().size == 2 && it.types()[1] == "Z" && it.returnType != "V"
                }
                assertEquals("$name: one static (attachment, boolean) rule", 1, rules.size)
                val rule = rules.single()
                assertEquals("$name: the rule takes the attachment", GRAPHQL_STORY_ATTACHMENT, rule.types()[0])
                assertEquals("$name: the rule answers a construction rule", RULE, rule.returnType)
                val ruled = rule.code()
                assertTrue("$name: the rule reads media_reference_token",
                    ruled.any { it.literal() == "media_reference_token".hashCode() })
                assertTrue("$name: the rule names SetTokenMediaQuery", ruled.any { it.type() == SET_TOKEN_QUERY })
                assertTrue("$name: the rule asks for photos", ruled.any { it.string() == "PHOTO" })
                val ruleFields = kept.getValue(RULE).instanceFields.map { it.type }.sorted()
                assertEquals("$name: the construction rule holds a param and a class", listOf("Ljava/lang/Class;", QUERY_PARAM).sorted(),
                    ruleFields)

                // The param's find_and_after: its one String that isn't final.
                val param = kept.getValue(MEDIA_TYPE_PARAM)
                assertEquals("$name: the param is a QueryParam", QUERY_PARAM, param.superclass)
                val open = param.instanceFields.filter { it.type == "Ljava/lang/String;" && !isFinal(it.accessFlags) }
                assertEquals("$name: one String the param lets change", 1, open.size)

                val setToken = kept.getValue(SET_TOKEN_QUERY)
                val chain = hierarchy(bundle, setToken)
                val builders = chain.flatMap { it.methods }.filter {
                    isPublic(it.accessFlags) && !isStatic(it.accessFlags) && it.types() == listOf("Ljava/lang/String;", "I") &&
                        (it.returnType.startsWith("L") || it.returnType.startsWith("["))
                }.map { it.name + it.returnType }.toSet()
                assertEquals("$name: one public (String, int) builder", 1, builders.size)
                val readers = chain.flatMap { it.methods }.filter {
                    isPublic(it.accessFlags) && !isStatic(it.accessFlags) && it.types() == listOf(GRAPHQL_RESULT) &&
                        it.returnType == PAGE_RESULT
                }.map { it.name + it.returnType }.toSet()
                assertEquals("$name: one public (GraphQLResult) reader of a page", 1, readers.size)

                val build = setToken.methods.single {
                    !isStatic(it.accessFlags) && it.types() == listOf("Ljava/lang/String;", "I") && it.implementation != null
                }.code()
                val findAndAfter = build.indexOfFirst { it.string() == "find_and_after" }
                assertTrue("$name: the builder names find_and_after", findAndAfter > 0)
                val read = build[findAndAfter - 1].field()
                assertEquals("$name: find_and_after is the param's open String", "$MEDIA_TYPE_PARAM->${open.single().name}",
                    read?.let { "${it.definingClass}->${it.name}" })

                val made = setToken.methods.filter { it.name == "<init>" && isPublic(it.accessFlags) && it.types().size == 3 }
                assertEquals("$name: one public (session, caller context, param) constructor",
                    listOf(listOf(FB_USER_SESSION, CALLER_CONTEXT, MEDIA_TYPE_PARAM)), made.map { it.types() })
                assertTrue("$name: the query reads a caller context, which the extension leaves null",
                    setToken.methods.filter { it.name != "<init>" && it.implementation != null }
                        .flatMap { it.code() }.none { it.field()?.type == CALLER_CONTEXT })

                // A page's photos and its page info.
                val page = kept.getValue(PAGE_RESULT)
                val pageFields = page.instanceFields.map { it.type }
                assertEquals("$name: a page holds a list and its page info", 2, pageFields.size)
                assertEquals("$name: one list", 1, pageFields.count { it == IMMUTABLE_LIST })
                val info = page.instanceFields.single { it.type != IMMUTABLE_LIST }
                assertTrue("$name: the page info is an object", info.type.startsWith("L"))
                val bridge = kept.getValue(PAGINATED_MEDIA_QUERY).methods.filter { it.implementation != null }.map { it.code() }
                    .singleOrNull { code -> code.any { it.field()?.let { f -> f.definingClass == PAGE_RESULT && f.name == info.name } == true } }
                assertNotNull("$name: one paged query method reads the page info", bridge)
                val cursor = bridge!!.indexOfFirst { it.literal() == "end_cursor".hashCode() }
                assertTrue("$name: the page info's end_cursor", cursor >= 0)
                assertEquals("$name: end_cursor is read as a string", "Ljava/lang/String;", bridge[cursor + 1].called()?.returnType)
                val more = bridge.indexOfFirst { it.literal() == "has_next_page".hashCode() }
                assertTrue("$name: the page info's has_next_page", more >= 0)
                assertEquals("$name: has_next_page is read as a boolean", "getBooleanValue", bridge[more + 1].called()?.name)

                // The screen's session.
                val session = kept.getValue(FB_FRAGMENT_ACTIVITY).methods.filter {
                    it.name == SESSION && it.parameterTypes.isEmpty()
                }
                assertEquals("$name: one $SESSION()", 1, session.size)
                assertTrue("$name: getFbUserSession() is public", isPublic(session.single().accessFlags))
                assertEquals("$name: getFbUserSession() answers a session", FB_USER_SESSION, session.single().returnType)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private companion object {
        /** A class AlbumPages names by its Java name in [field], as a descriptor. */
        fun named(field: String) = "L" + ExtensionDex.stringConstant(ALBUM_PAGES, field).replace('.', '/') + ";"

        // The kept names the extension reads by reflection, as the bundle's extension holds them.
        val RULE_HELPER by lazy { named("RULE_HELPER") }
        val MEDIA_TYPE_PARAM by lazy { named("MEDIA_TYPE_PARAM") }
        val QUERY_PARAM by lazy { named("QUERY_PARAM") }
        val SET_TOKEN_QUERY by lazy { named("SET_TOKEN_QUERY") }
        val PAGE_RESULT by lazy { named("PAGE_RESULT") }
        val GRAPHQL_RESULT by lazy { named("GRAPHQL_RESULT") }
        val CALLER_CONTEXT by lazy { named("CALLER_CONTEXT") }
        val SESSION by lazy { ExtensionDex.stringConstant(ALBUM_PAGES, "SESSION") }

        // What it reaches without naming: the rule's class, and the screen's session.
        const val RULE = "Lcom/facebook/photos/mediafetcher/interfaces/MediaFetcherConstructionRule;"
        const val FB_FRAGMENT_ACTIVITY = "Lcom/facebook/base/activity/FbFragmentActivity;"
        const val FB_USER_SESSION = "Lcom/facebook/auth/usersession/FbUserSession;"
    }
}
