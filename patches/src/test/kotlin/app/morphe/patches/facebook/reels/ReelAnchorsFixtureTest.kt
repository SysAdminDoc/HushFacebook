/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.RepoFiles
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.isStringTableCall
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.shared.redexOriginalName
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every anchor Clean up Reels needs, found in every Facebook build the bundle declares the way the
 * patch finds it, each with the registers its hook borrows, and each picked out of lookalikes the
 * same literal or name also finds. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips
 * without it.
 */
class ReelAnchorsFixtureTest {
    private class Found {
        val builders = mutableListOf<Method>()
        var chipAnchorHolders = 0
        /** The static ImmutableList methods of the classes holding the chip anchor, before their strings are read. */
        val chipCandidates = mutableListOf<Method>()
        var immutableList: ClassDef? = null
        val dumpers = mutableListOf<Method>()
        val hotComments = mutableListOf<Method>()
        val captionRows = mutableListOf<ClassDef>()
        val captionComments = mutableListOf<Method>()
        val bubbles = mutableListOf<Method>()
        var footerHelperClasses = 0
    }

    /** Every chip the builder names, any of which leads to it: 590's asks a string table for [CHIP_ANCHOR]. */
    private val chips = (HIDDEN_CHIPS + SOUNDTRACK_CHIP).toSet()

    private val wanted = chips + setOf(WATCH_FEED_DUMP, VIDEO_ID)

    /**
     * How many hot comment runnables each version has, one by default: 586 added the MFC one a flag
     * picks over the plain query's, and 587's `$2` (arm64 LX/0CT7;) hands a lambda the plain or XAR
     * query beside the MFC `$1` (LX/0WKq;), with no query name of its own (#464).
     */
    private val hotCommentRunnables = mapOf("586.0.0.52.53" to 2, "589.0.0.103.55" to 2, "591.1.0.61.56" to 2)

    /** One pass over the bundle for everything but the Follow getter's readers. */
    private fun scan(bundle: File): Found {
        val found = Found()
        FixtureDex.forEach(bundle) { dex ->
            val present = dex.stringSection.filterTo(HashSet()) { it in wanted }
            for (classDef in dex.classes) {
                if (classDef.type == IMMUTABLE_LIST) found.immutableList = ImmutableClassDef.of(classDef)
                if (redexOriginalName(classDef)?.startsWith("FbShortsViewerFooter") == true) found.footerHelperClasses++
                if (CHIP_ANCHOR in present) found.chipAnchorHolders += classDef.methods.count { holdsString(it, CHIP_ANCHOR) }
                val chipsHere = chips.filter { it in present }
                if (chipsHere.isNotEmpty()) {
                    if (classDef.methods.any { method -> chipsHere.any { holdsString(method, it) } }) {
                        classDef.methods.filter { AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == IMMUTABLE_LIST }
                            .mapTo(found.chipCandidates) { ImmutableMethod.of(it) }
                    }
                }
                if (WATCH_FEED_DUMP in present) {
                    classDef.methods.filter { holdsString(it, WATCH_FEED_DUMP) }.mapTo(found.dumpers) { ImmutableMethod.of(it) }
                }
                namedRunnable(classDef, HOT_COMMENT_RUNNABLE)?.let { found.hotComments += ImmutableMethod.of(it) }
                if (namedRunnable(classDef, CAPTION_ROW_RUNNABLE) != null) found.captionRows += ImmutableClassDef.of(classDef)
                if (VIDEO_ID in present) {
                    footerRunnable(classDef, SOCIAL_BUBBLES_RUNNABLE, VIDEO_ID)?.let { found.bubbles += ImmutableMethod.of(it) }
                }
            }
        }
        // 588's caption runnable asks a string table for its query's name.
        val captionTables = FixtureDex.classes(bundle, found.captionRows.flatMap { it.methods }.flatMap { method ->
            method.implementation?.instructions?.toList().orEmpty().filter(::isStringTableCall)
                .mapNotNull { ((it as ReferenceInstruction).reference as? MethodReference)?.definingClass }
        }.toSet())
        found.captionRows.mapNotNullTo(found.captionComments) { row ->
            captionCommentRunnable(row) { call -> captionTables[call.definingClass]?.let { resolveStatic(it, call) } }
        }
        // The builder can ask a string table for a chip (582's armeabi-v7a one does), so the tables
        // the candidates call are read before the builder is picked, the way the patch reads them.
        val tableOwners = found.chipCandidates.flatMap { method ->
            method.implementation?.instructions?.toList().orEmpty().filter(::isStringTableCall)
                .mapNotNull { ((it as ReferenceInstruction).reference as? MethodReference)?.definingClass }
        }.toSet()
        val tables = FixtureDex.classes(bundle, tableOwners)
        found.chipCandidates.filterTo(found.builders) { candidate ->
            isChipListBuilder(candidate) { call -> tables[call.definingClass]?.let { resolveStatic(it, call) } }
        }
        return found
    }

    /** Looks up a class of [bundle] by type, each one read once, for the dump's 583 trace. */
    private fun classesOf(bundle: File): (String) -> ClassDef? {
        val cache = mutableMapOf<String, ClassDef?>()
        return { type -> cache.getOrPut(type) { FixtureDex.classes(bundle, setOf(type))[type] } }
    }

    /** Every method calling [getter], and the getter's own class. Only dex files referencing it are walked. */
    private fun readers(bundle: File, getter: MethodReference): Pair<List<Method>, ClassDef?> {
        val readers = mutableListOf<Method>()
        var owner: ClassDef? = null
        FixtureDex.forEach(bundle) { dex ->
            val defines = dex.classes.firstOrNull { it.type == getter.definingClass }
            if (defines != null) owner = ImmutableClassDef.of(defines)
            if (dex.methodSection.none { it == getter }) return@forEach
            for (classDef in dex.classes) {
                classDef.methods.filter { calls(it, getter) }.mapTo(readers) { ImmutableMethod.of(it) }
            }
        }
        return readers to owner
    }

    private fun locals(method: Method): Int {
        val self = if (AccessFlags.STATIC.isSet(method.accessFlags)) 0 else 1
        val parameters = method.parameterTypes.sumOf { if (it.toString() == "J" || it.toString() == "D") 2 else 1 }
        return method.implementation!!.registerCount - self - parameters
    }

    @Test
    fun `every declared build has each anchor once, with registers for its hook`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableMapOf<String, String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val found = scan(bundle)

                // The chip list builder, one of the many methods naming the Remix chip.
                assertEquals("$name: ${found.builders}", 1, found.builders.size)
                assertTrue("$name: only ${found.chipAnchorHolders} methods hold \"$CHIP_ANCHOR\"", found.chipAnchorHolders >= 10)
                val builder = found.builders.single()
                val returns = builder.implementation!!.instructions.count { it.opcode == Opcode.RETURN_OBJECT }
                assertTrue("$name: the builder returns nothing", returns >= 1)
                assertTrue("$name: the builder has ${locals(builder)} locals", locals(builder) >= 2)
                assertTrue("$name: ImmutableList has no copyOf(Object[])", hasCopyOfArray(requireNotNull(found.immutableList) { "$name has no ImmutableList" }))

                // The Follow getter, traced from each dumped "removeFollowingButton" value.
                assertEquals("$name: ${found.dumpers}", 1, found.dumpers.size)
                val dumper = found.dumpers.single()
                val follow = followButtonGetter(dumper, classesOf(bundle))
                assertNull("$name: ${follow.problem}", follow.problem)
                val getter = follow.getter
                if (getter == null) {
                    // 583 to 586: two flag reads in merged lambdas (one class each on 585), hooked in each lambda's
                    // invoke() by key, which needs two locals there and the field the switch reads the key from.
                    assertEquals("$name: ${follow.flags}", 2, follow.flags.size)
                    val lambdas = FixtureDex.classes(bundle, follow.flags.map { it.lambda }.toSet())
                    for (flag in follow.flags) {
                        val lambda = lambdas.getValue(flag.lambda)
                        val invoke = lambda.methods.single {
                            it.name == "invoke" && it.parameterTypes.isEmpty() && it.returnType == "Ljava/lang/Object;"
                        }
                        assertTrue("$name: ${flag.lambda}'s invoke() has ${locals(invoke)} locals", locals(invoke) >= 2)
                        assertEquals("$name: ${flag.lambda}'s key field", "\$t", lambdaKeyField(lambda)?.name)
                    }
                    // Redex names differ per ABI: the lambda classes and their keys, then the method each flag is read in.
                    val abi = name.substringAfter("-$version-").substringBefore(".apkm")
                    val pinned = mapOf(
                        "585.0.0.47.54 arm64-v8a" to "LX/0ACw;:155:A1Z LX/0ACj;:107:A0F",
                        "585.0.0.47.54 armeabi-v7a" to "LX/0AD1;:155:A1Z LX/0ACo;:105:A0F",
                        // Android 9: the dump makes the first lambda and the helper the second, each flag read in its first switch.
                        "585.0.0.47.54 arm64-v8a-minapi28-storeless" to "LX/0cLU;:10:invoke LX/0ADL;:157:invoke",
                        "586.0.0.52.53 arm64-v8a" to "LX/0A3w;:134:A18 LX/0A3h;:198:A0Q",
                        "586.0.0.52.53 armeabi-v7a" to "LX/0A3w;:134:A18 LX/0A3h;:198:A0Q",
                        "586.0.0.52.53 arm64-v8a-minapi28-storeless" to "LX/0A5H;:52:A0A LX/0A4q;:118:invoke",
                        // 589 keeps both flags in one lambda class, as 583, 584 and 588 did, its Android 9
                        // build in one lambda's invoke.
                        "589.0.0.103.55 arm64-v8a" to "LX/06su;:68:A0Y LX/06su;:69:A0X",
                        "589.0.0.103.55 armeabi-v7a" to "LX/06su;:68:A0Y LX/06su;:69:A0X",
                        "589.0.0.103.55 arm64-v8a-minapi28-storeless" to "LX/06ta;:58:invoke LX/06ta;:59:invoke",
                        // 591 too (read 2026-12-21, armv7 the same as arm64).
                        "591.1.0.61.56 arm64-v8a" to "LX/0AEO;:53:A0M LX/0AEO;:54:A0L",
                        "591.1.0.61.56 armeabi-v7a" to "LX/0AEO;:53:A0M LX/0AEO;:54:A0L",
                        "591.1.0.61.56 arm64-v8a-minapi28-storeless" to "LX/0AVx;:126:invoke LX/0AVx;:127:invoke",
                    )["$version $abi"]
                    assertEquals(name, pinned, follow.flags.joinToString(" ") { "${it.lambda}:${it.key}:${it.reader.name}" })
                } else {
                    val (readers, owner) = readers(bundle, getter)
                    assertNull("$name: readers", followReaderProblem(readers, dumper))
                    val method = requireNotNull(owner) { "$name has no ${getter.definingClass}" }.methods.single { it.name == getter.name && it.returnType == "Z" && it.parameterTypes.isEmpty() }
                    assertTrue("$name: ${getter.name} is static", !AccessFlags.STATIC.isSet(method.accessFlags))
                    assertTrue("$name: ${getter.name} has no local for the hook", locals(method) >= 1)
                }

                // The footer runnables, among the footer helpers' other kept-name classes, and the
                // caption row's comment runnable among that row's others (#464).
                assertEquals("$name: ${found.hotComments}", hotCommentRunnables[version] ?: 1, found.hotComments.size)
                assertEquals("$name: ${found.bubbles}", 1, found.bubbles.size)
                assertEquals("$name: ${found.captionComments}", 1, found.captionComments.size)
                assertTrue("$name: ${found.footerHelperClasses} footer helper classes", found.footerHelperClasses >= 3)
                for (run in found.hotComments + found.bubbles + found.captionComments) {
                    assertTrue("$name: $run has no local for the hook", locals(run) >= 1)
                }
                checked[version] = "${follow.literals} Follow literal(s), " +
                    (getter?.let { "getter ${it.definingClass}->${it.name}" } ?: "flags ${follow.flags.joinToString { "${it.lambda}:${it.key}" }}")
            }
        }
        assertEquals("a declared build went unchecked: $checked", versions.toSet(), checked.keys)
    }

    /**
     * The Follow check, found the way the patch finds it: from the dump to the Following getter, to
     * its readers, to the author row among them, to the one check that row asks beside the Follow
     * button it builds. The getter alone missed the Reels tab on 0.1.7, since the row reads it only
     * for an author you already follow.
     */
    @Test
    fun `every declared build's author row asks one Follow check, with a local for its hook`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableMapOf<String, String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val dumpers = FixtureDex.classesHolding(bundle, WATCH_FEED_DUMP).flatMap { methodsHolding(it, WATCH_FEED_DUMP) }
                assertEquals("$name: $dumpers", 1, dumpers.size)
                val dumper = dumpers.single()
                val follow = followButtonGetter(dumper, classesOf(bundle))
                val getter = follow.getter
                val author = if (getter == null) {
                    // 583 and 584 read the Following button's config through flags, so the row is found by its own literal.
                    assertTrue("$name: the dump names no Following getter or flags", follow.flags.isNotEmpty())
                    FixtureDex.classesHolding(bundle, AUTHOR_COMPONENT).flatMap { methodsHolding(it, AUTHOR_COMPONENT) }.single()
                } else {
                    val (readers, _) = readers(bundle, getter)
                    requireNotNull(authorRow(readers, dumper)) { "$name: no author row among $readers" }
                }

                val owners = FixtureDex.classes(bundle, staticOrVirtualCalls(author).map { it.definingClass }.toSet())
                val asked = followCheck(author) { call -> owners[call.definingClass]?.let { resolveCalled(it, call) } }
                assertNull("$name: ${asked.problem}", asked.problem)
                val check = asked.check!!
                assertTrue("$name: ${check.name} has no local for the hook", locals(check) >= 1)
                checked[version] = "${check.definingClass}->${check.name}"
            }
        }
        assertEquals("a declared build went unchecked: $checked", versions.toSet(), checked.keys)
    }

    /**
     * The Reels tab's audio line row (#200), found the way the patch finds it: the one `render` that
     * picks the soundtrack model before it can return and answers null first, out of the renders
     * holding the same name. The chip filter alone left the line there on 583.
     */
    @Test
    fun `every declared build has one Reels tab audio line row, with a local for its hook`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableMapOf<String, String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, SOUNDTRACK_CHIP)
                val renders = holders.flatMap { classDef -> classDef.methods.filter { it.name == RENDER && holdsString(it, SOUNDTRACK_CHIP) } }
                assertTrue("$name: only ${renders.size} renders hold \"$SOUNDTRACK_CHIP\"", renders.size >= 2)
                val rows = holders.flatMap { classDef -> classDef.methods.filter(::isAudioLineRender) }
                assertEquals("$name: $rows", 1, rows.size)
                assertTrue("$name: the row has no local for the hook", locals(rows.single()) >= 1)
                checked[version] = rows.single().definingClass
            }
        }
        assertEquals("a declared build went unchecked: $checked", versions.toSet(), checked.keys)
    }

    /**
     * "Made with Edits" under a caption (#314), found the way the patch finds it: the one `render`
     * reading the video's Edits flag and nothing else from the tree, or (587) asking the tree model's
     * Edits getter for it. The flag's other readers are static helpers.
     */
    @Test
    fun `every declared build has one Made with Edits line, with a local for its hook`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableMapOf<String, String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val getters = mutableSetOf<String>()
                FixtureDex.forEach(bundle) { dex -> dex.classes.forEach { getters += editsGetterCalls(it) } }
                val lines = mutableListOf<Method>()
                FixtureDex.forEach(bundle) { dex ->
                    for (classDef in dex.classes) {
                        classDef.methods.filter { isEditsLabelRender(it, getters) }.mapTo(lines) { ImmutableMethod.of(it) }
                    }
                }
                assertEquals("$name: $lines", 1, lines.size)
                assertTrue("$name: the line has no local for the hook", locals(lines.single()) >= 1)
                checked[version] = lines.single().definingClass
            }
        }
        assertEquals("a declared build went unchecked: $checked", versions.toSet(), checked.keys)
    }

    /**
     * A reel's attribution list (#574), found the way the patch finds it: the one method among the
     * classes naming the "AI info" label's type that adds it and the other two attributions itself,
     * with a local besides the list for the filter's answer at every return.
     */
    @Test
    fun `every declared build has one reel attribution list, with a local for its hook`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableMapOf<String, String>()
        val footersRead = mutableListOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, AI_LABEL_ATTRIBUTION)
                assertTrue("$name: only ${holders.size} classes name $AI_LABEL_ATTRIBUTION", holders.size >= 2)
                val lists = holders.distinctBy { it.type }.flatMap { classDef -> classDef.methods.filter(::isAttributionList) }
                assertEquals("$name: $lists", 1, lists.size)
                assertTrue("$name: the list has no local besides the one it returns", locals(lists.single()) >= 2)
                // #574: and the story's own list it starts from, which the footer's chip row reads straight.
                val found = storyAttributions(lists.single())
                assertTrue("$name: the attribution list starts from no list of the story's own", found != null)
                val story = found!!
                val owner = FixtureDex.classes(bundle, setOf(story.definingClass))[story.definingClass]
                val own = owner?.methods?.singleOrNull {
                    it.name == story.name && it.returnType == story.returnType &&
                        it.parameterTypes.map(CharSequence::toString) == story.parameterTypes.map(CharSequence::toString)
                }
                assertTrue("$name: ${story.definingClass}->${story.name} isn't in the APK", own != null)
                assertTrue("$name: the story's list has no local besides the one it returns", locals(own!!) >= 2)
                // #574: 588's footer words the line under the author from a sibling of that list, so every
                // list of the story's own a footer reads has to be one the patch filters, each with a local.
                val filtered = storyLists(owner!!.methods, story)
                for (list in filtered) assertTrue("$name: ${story.definingClass}->${list.name} has no local besides the one it returns", locals(list) >= 2)
                val footers = FixtureDex.classesHolding(bundle, SUBTITLE_LABEL).flatMap { methodsHolding(it, SUBTITLE_LABEL) }
                val read = footers.flatMap { footer -> storyListCalls(footer, story) }.toSet()
                val names = filtered.map { it.name }.toSet()
                assertTrue("$name: a reel footer reads ${read - names} of ${story.definingClass} unfiltered", names.containsAll(read))
                if (read.isNotEmpty()) footersRead += name
                checked[version] = lists.single().definingClass
            }
        }
        assertEquals("a declared build went unchecked: $checked", versions.toSet(), checked.keys)
        assertTrue("no reel footer read a list of the story's own on any bundle", footersRead.isNotEmpty())
    }

    /**
     * The words of a reel's AI label on the line under its author (#574), on every declared build: the
     * reel footer asks one static method for each label's words, and that method's branch for the GenAI
     * type returns what one call answers. The patch hands those words to the extension right before
     * that return, and nothing else in the method moves. On the S22 a Reels tab reel showed "AI
     * content" there with every attribution list filtered.
     */
    @Test
    fun `every declared build words a reel's AI label in one method, and its words go through the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val declutter = "$EXTENSION_PACKAGE/reels/ReelDeclutter;"
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val footers = FixtureDex.classesHolding(bundle, SUBTITLE_LABEL).flatMap { methodsHolding(it, SUBTITLE_LABEL) }
                assertTrue("$name: no reel footer names $SUBTITLE_LABEL", footers.isNotEmpty())
                val classes = footerClasses(bundle, footers)
                val resolve = { call: MethodReference ->
                    classes[call.definingClass]?.methods?.firstOrNull {
                        it.name == call.name && it.returnType == call.returnType &&
                            it.parameterTypes.map(CharSequence::toString) == call.parameterTypes.map(CharSequence::toString)
                    }
                }
                val wording = footers.flatMap { aiLabelWording(it, resolve) }.distinctBy { it.toString() }
                assertEquals("$name: methods wording the footer's labels with a GenAI branch: $wording", 1, wording.size)
                val stock = resolve(wording.single())!!
                val back = aiWordsReturn(stock)!!
                val original = stock.implementation!!.instructions.toList()
                val words = (original[back] as OneRegisterInstruction).registerA

                // Negative control: an extension without the hook stops this part.
                val extension = ExtensionDex.classDef(declutter)
                val bare = ImmutableClassDef(
                    extension.type, extension.accessFlags, extension.superclass, extension.interfaces, extension.sourceFile,
                    extension.annotations, extension.fields.toList(), extension.methods.filter { it.name != "aiLabelWords" },
                )
                assertThrows("$name: hooked with no aiLabelWords in the extension", PatchException::class.java) {
                    PatchContexts.of(classes.values.toList() + bare).run { hideAiLabelWords() }
                }

                val context = PatchContexts.of(classes.values.toList() + extension)
                hideAiLabelWords()
                val patched = context.mutableClassDefBy(stock.definingClass).methods.single {
                    it.name == stock.name && it.parameterTypes.map(CharSequence::toString) == stock.parameterTypes.map(CharSequence::toString)
                }.implementation!!.instructions.toList()
                val asks = patched.indices.filter { (patched[it] as? ReferenceInstruction)?.reference?.toString() == AI_LABEL_WORDS }
                assertEquals("$name: the words are handed to the extension once, right before the branch returns them", listOf(back), asks)
                assertEquals("$name: the words handed over", words to 1,
                    (patched[back] as RegisterRangeInstruction).let { it.startRegister to it.registerCount })
                assertEquals("$name: the answer kept", Opcode.MOVE_RESULT_OBJECT, patched[back + 1].opcode)
                assertEquals("$name: in the words' register", words, (patched[back + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: and returned", Opcode.RETURN_OBJECT, patched[back + 2].opcode)
                val kind = { opcode: Opcode -> if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode }
                assertEquals("$name: the rest is Facebook's",
                    original.filter { it.opcode != Opcode.NOP }.map { kind(it.opcode) },
                    patched.filterIndexed { at, it -> at != back && at != back + 1 && it.opcode != Opcode.NOP }.map { kind(it.opcode) })
                checked += version
            }
        }
        assertEquals("a declared build went unchecked", versions.toSet(), checked)
    }

    /**
     * The "AI content" button on the line under a reel's author (#574), on every declared build. On
     * the S22 the over-Home scroller's reel kept it with every attribution list filtered and the
     * words hook in, and neither logged: the reel footer asks one builder for the button, a component
     * worded like any GenAI label, built from the reel's own AI fields. After the patch's AI label
     * steps for the line under the author, every answer that builder gives goes through the extension
     * first, a branch that jumped to a return lands on the hook, and nothing else in it moves.
     */
    @Test
    fun `every declared build asks one builder for a reel's AI content button, and its answer goes through the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val hook = "$EXTENSION_PACKAGE/reels/ReelDeclutter;->hideAiLabelButton(Ljava/lang/Object;)Z"
        val extension = ExtensionDex.classDef("$EXTENSION_PACKAGE/reels/ReelDeclutter;")
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val footers = FixtureDex.classesHolding(bundle, SUBTITLE_LABEL).flatMap { methodsHolding(it, SUBTITLE_LABEL) }
                assertTrue("$name: no reel footer names $SUBTITLE_LABEL", footers.isNotEmpty())
                val classes = footerClasses(bundle, footers)
                val resolve = { call: MethodReference ->
                    classes[call.definingClass]?.methods?.firstOrNull {
                        it.name == call.name && it.returnType == call.returnType &&
                            it.parameterTypes.map(CharSequence::toString) == call.parameterTypes.map(CharSequence::toString)
                    }
                }
                // Facebook's words for a GenAI label: what the footer's label wording returns for that type.
                val wording = resolve(footers.flatMap { aiLabelWording(it, resolve) }.distinctBy { it.toString() }.single())!!
                val genAiWords = ((wording.implementation!!.instructions.toList()[aiWordsReturn(wording)!! - 2]) as ReferenceInstruction)
                    .reference.toString()
                val worded = footers.flatMap { it.implementation!!.instructions.toList() }
                    .mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
                    .distinctBy { it.toString() }
                    .filter { call ->
                        classes[call.returnType]?.methods?.any { method ->
                            method.implementation?.instructions?.any { (it as? ReferenceInstruction)?.reference?.toString() == genAiWords } == true
                        } == true
                    }
                // 590's button gets its words through a lambda (arm64 `LX/0BLe`), so only its builder's
                // reads of the reel's own creator label find it there.
                assertEquals("$name: what the footer asks for that's worded like a GenAI label: $worded",
                    if (version.startsWith("591.")) 0 else 1, worded.size)
                val genAiCall = (wording.implementation!!.instructions.toList()[aiWordsReturn(wording)!! - 2] as ReferenceInstruction)
                    .reference as MethodReference
                val builders = footers.flatMap { footer -> aiLabelButtonBuilders(footer, genAiCall) { classes[it] } }.distinctBy { it.toString() }
                assertEquals("$name: what the footer asks for the AI label button: $builders", 1, builders.size)
                assertTrue("$name: the button's builder reads the reel's own creator label", readsOwnAiLabel(resolve(builders.single())!!))
                val stock = resolve(builders.single())!!
                val original = stock.implementation!!.instructions.toList()
                val returns = original.indices.filter { original[it].opcode == Opcode.RETURN_OBJECT }
                assertTrue("$name: the builder returns nothing", returns.isNotEmpty())

                val context = PatchContexts.of(classes.values.toList() + extension)
                hideAiLabelWords()
                val patched = context.mutableClassDefBy(stock.definingClass).methods.single {
                    it.name == stock.name && it.parameterTypes.map(CharSequence::toString) == stock.parameterTypes.map(CharSequence::toString)
                }.implementation!!.instructions.toList()
                val asks = patched.indices.filter { (patched[it] as? ReferenceInstruction)?.reference?.toString() == hook }
                assertEquals("$name: every answer is handed to the extension", returns.size, asks.size)
                val hooked = mutableSetOf<Int>()
                for (ask in asks) {
                    val button = (patched[ask] as RegisterRangeInstruction).let {
                        assertEquals("$name: one register handed over", 1, it.registerCount)
                        it.startRegister
                    }
                    assertEquals("$name: the answer kept", Opcode.MOVE_RESULT, patched[ask + 1].opcode)
                    val answer = (patched[ask + 1] as OneRegisterInstruction).registerA
                    assertTrue("$name: the answer kept apart from the button", answer != button)
                    assertEquals("$name: checked", Opcode.IF_EQZ, patched[ask + 2].opcode)
                    assertEquals("$name: the answer checked", answer, (patched[ask + 2] as OneRegisterInstruction).registerA)
                    assertEquals("$name: a no keeps Facebook's button", ask + 4,
                        (patched[ask + 2] as BuilderOffsetInstruction).target.location.index)
                    assertEquals("$name: a yes leaves it out", Opcode.CONST_16, patched[ask + 3].opcode)
                    assertEquals("$name: from the button's register", button, (patched[ask + 3] as OneRegisterInstruction).registerA)
                    assertEquals("$name: as null", 0L, (patched[ask + 3] as NarrowLiteralInstruction).wideLiteral)
                    assertEquals(Opcode.NOP, patched[ask + 4].opcode)
                    assertEquals("$name: and the button returned", Opcode.RETURN_OBJECT, patched[ask + 5].opcode)
                    assertEquals("$name: from its register", button, (patched[ask + 5] as OneRegisterInstruction).registerA)
                    hooked += ask + 5
                }
                val landings = patched.filterIsInstance<BuilderOffsetInstruction>().map { it.target.location.index }
                assertTrue("$name: a branch still lands on a return past the hook", landings.none { it in hooked })
                val kind = { opcode: Opcode -> if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode }
                val added = asks.flatMap { it..it + 4 }.toSet()
                assertEquals("$name: the rest is Facebook's",
                    original.filter { it.opcode != Opcode.NOP }.map { kind(it.opcode) },
                    patched.filterIndexed { at, it -> at !in added && it.opcode != Opcode.NOP }.map { kind(it.opcode) })
                checked += version
            }
        }
        assertEquals("a declared build went unchecked", versions.toSet(), checked)
    }

    /** The classes [footers] live in, and every class they call into or get an answer of, from [bundle]. */
    private fun footerClasses(bundle: File, footers: List<Method>): Map<String, ClassDef> {
        val calls = footers.flatMap { it.implementation?.instructions?.toList() ?: emptyList() }
            .mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
        return FixtureDex.classes(
            bundle,
            footers.map { it.definingClass }.toSet() + calls.map { it.definingClass } + calls.map { it.returnType }.filter { it.startsWith("L") },
        )
    }

    /** The names of [story]'s siblings [footer] calls: statics of its class taking what it takes and answering an ImmutableList. */
    private fun storyListCalls(footer: Method, story: MethodReference): List<String> {
        val parameters = story.parameterTypes.map(CharSequence::toString)
        val code = footer.implementation?.instructions ?: return emptyList()
        return code
            .filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
            .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
            .filter {
                it.definingClass == story.definingClass && it.returnType == story.returnType &&
                    it.parameterTypes.map(CharSequence::toString) == parameters
            }
            .map { it.name }
    }

    /**
     * The "Made with Edits" pill over a feed video (#314), found the way the patch finds it: a static
     * boolean asking the Edits getter, with a local for its hook. 588 has exactly one on each build.
     */
    @Test
    fun `every declared build has one Made with Edits pill check, with a local for its hook`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableMapOf<String, String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val getters = mutableSetOf<String>()
                FixtureDex.forEach(bundle) { dex -> dex.classes.forEach { getters += editsGetterCalls(it) } }
                val checks = mutableListOf<Method>()
                FixtureDex.forEach(bundle) { dex ->
                    for (classDef in dex.classes) {
                        classDef.methods.filter { isEditsPillCheck(it, getters) }.mapTo(checks) { ImmutableMethod.of(it) }
                    }
                }
                assertEquals("$name: $checks", 1, checks.size)
                assertTrue("$name: the check has no local for the hook", locals(checks.single()) >= 1)
                checked[version] = checks.single().definingClass
            }
        }
        assertEquals("a declared build went unchecked: $checked", versions.toSet(), checked.keys)
    }

    /**
     * The chip row under a feed video (#314, "Made with Edits" there on 588), found the way the patch
     * finds it: among the classes naming the Remix chip, the one render naming every hidden chip and
     * the sound's that walks a list it casts out of its state. The reel rows naming the same types
     * read a field the chip builder fills. The hook puts the filter right before the cast, its answer
     * in a register Facebook writes before it reads.
     */
    @Test
    fun `every declared build has one feed video chip row, with a free register for its hook`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableMapOf<String, String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val renders = FixtureDex.classesHolding(bundle, CHIP_ANCHOR).flatMap { classDef ->
                    classDef.methods.filter { it.name == RENDER }.map { ImmutableMethod.of(it) }
                }
                val tableOwners = renders.flatMap { method ->
                    method.implementation?.instructions?.toList().orEmpty().filter(::isStringTableCall)
                        .mapNotNull { ((it as ReferenceInstruction).reference as? MethodReference)?.definingClass }
                }.toSet()
                val tables = FixtureDex.classes(bundle, tableOwners)
                val resolve = { call: MethodReference -> tables[call.definingClass]?.let { resolveStatic(it, call) } }
                val rows = renders.filter { isFeedChipRow(it, resolve) }
                assertEquals("$name: $rows", 1, rows.size)
                // The reel rows load the Remix chip and the sound's too, up to 589 and on 591's Android 9 build.
                // 591's phone builds' reel row loads neither, so the feed row is the one render left loading both.
                val lookalikes = renders.count { holdsString(it, CHIP_ANCHOR) && holdsString(it, SOUNDTRACK_CHIP) }
                if (version.startsWith("591.") && !name.contains("-minapi")) {
                    assertEquals("$name: renders loading the Remix chip and the sound's", rows.size, lookalikes)
                } else {
                    assertTrue("$name: only $lookalikes renders load the Remix chip and the sound's", lookalikes > rows.size)
                }

                val row = MutableMethod(rows.single())
                val cast = requireNotNull(feedChipListCast(row)) { "$name: no cast" }
                val list = (row.implementation!!.instructions.elementAt(cast) as OneRegisterInstruction).registerA
                row.filterFeedChipList()
                val code = row.implementation!!.instructions.toList()
                assertEquals("$name: the filter", FILTER_CHIPS, ((code[cast] as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: the filter reads the list", list, (code[cast] as RegisterRangeInstruction).startRegister)
                val answer = (code[cast + 1] as OneRegisterInstruction).registerA
                assertTrue("$name: the answer took the list's v$list", answer != list)
                assertEquals("$name: the cast", Opcode.CHECK_CAST, code[cast + 6].opcode)
                assertEquals("$name: the cast's register", list, (code[cast + 6] as OneRegisterInstruction).registerA)
                // Facebook's next use of the answer's register, past the cast, writes it.
                val next = code.drop(cast + 7).first { instruction ->
                    (instruction as? OneRegisterInstruction)?.registerA == answer ||
                        (instruction as? TwoRegisterInstruction)?.registerB == answer
                }
                assertTrue("$name: $next reads v$answer", (next as OneRegisterInstruction).registerA == answer && next.opcode.setsRegister())
                checked[version] = rows.single().definingClass
            }
        }
        assertEquals("a declared build went unchecked: $checked", versions.toSet(), checked.keys)
    }

    @Test
    fun `the patch requires the chips the extension hides`() {
        val declutter = File(RepoFiles.root,
            "extensions/facebook/src/main/java/app/morphe/extension/facebook/reels/ReelDeclutter.java")
        val array = Regex("""HIDDEN_CHIPS\s*=\s*\{([^}]*)\}""").find(declutter.readText())
            ?: throw AssertionError("ReelDeclutter.java has no HIDDEN_CHIPS array")
        val hidden = Regex(""""([A-Za-z]+)"""").findAll(array.groupValues[1]).map { it.groupValues[1] }.toList()
        assertEquals(HIDDEN_CHIPS, hidden)
        // #200: the audio line the extension hides under its own switch is the one the builder must name.
        val soundtrack = Regex("""SOUNDTRACK_CHIP\s*=\s*"([A-Za-z]+)"""").find(declutter.readText())
            ?: throw AssertionError("ReelDeclutter.java has no SOUNDTRACK_CHIP")
        assertEquals(SOUNDTRACK_CHIP, soundtrack.groupValues[1])
    }
}
