/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.posttext

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.isStringTable
import app.morphe.patches.facebook.feed.tableIndexAt
import app.morphe.patches.facebook.feed.tableIndices
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.patches.facebook.reels.resolveCalled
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
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Whether [method] holds one of the strings beside the feed post's state, where the fold hooks go. */
internal fun foldMarked(method: Method) = loadsString(method, TOGGLE) || loadsString(method, COMPONENT_SPEC)

/**
 * The classes the fold's finder reads out of [found]: those holding the strings beside it, and the
 * state classes whose booleans the component's first method sets (they hold no string of their own).
 */
internal fun foldTypes(found: List<Method>): Set<String> {
    val marked = found.filter(::foldMarked)
    val states = marked.filter { loadsString(it, COMPONENT_SPEC) }.flatMap { method ->
        method.implementation!!.instructions.filter { it.opcode == Opcode.IPUT_BOOLEAN }
            .map { ((it as ReferenceInstruction).reference as FieldReference).definingClass }
    }
    return (marked.map { it.definingClass } + states).toSet()
}

/** Whether [method] sends the reel caption's "more" update, where the caption's component is named. */
internal fun captionMarked(method: Method) = loadsString(method, CAPTION_TOGGLE)

/** The components named right after [CAPTION_TOGGLE] in [found]. */
internal fun captionComponents(found: List<Method>): Set<String> = found.filter(::captionMarked).flatMap { method ->
    val code = method.implementation!!.instructions.toList()
    code.indices.filter { ((code[it] as? ReferenceInstruction)?.reference as? StringReference)?.string == CAPTION_TOGGLE }
        .map { ((code[it + 1] as ReferenceInstruction).reference as TypeReference).type }
}.toSet()

/**
 * The methods asking a string table among [found] for one of [literals]. Redex moved [TOGGLE] into a
 * table on 586 (`LX/01AE;->A00` arm64), and a method asking it for the toggle (`LX/040m;->A19`) holds
 * no string of its own, so the finder reads it only when its class is there.
 */
internal fun tableAskers(bundle: File, found: List<Method>, literals: Set<String>): List<Method> {
    val tables = found.filter { method -> isStringTable(method) && literals.any { loadsString(method, it) } }
    if (tables.isEmpty()) return emptyList()
    val indices = tables.associate { table -> "${table.definingClass}->${table.name}" to literals.flatMap { tableIndices(table, it) }.toSet() }
    val types = tables.map { it.definingClass }.toSet()
    return FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it in types } }) { method ->
        val code = method.implementation?.instructions?.toList() ?: return@methodsWhere false
        code.indices.any { at ->
            val index = tableIndexAt(code, at) ?: return@any false
            val call = (code[at] as ReferenceInstruction).reference as MethodReference
            indices["${call.definingClass}->${call.name}"]?.contains(index) == true
        }
    }
}

/**
 * The post text builders among [found], as the patch picks them: those shaped like the cut's caller
 * that read the line limit, or where none does, those cutting through a method that reads it
 * ([wrappedCut], 588's Android 9 build), each with that call. The cutting method's class comes from [bundle].
 */
internal fun postTextBuilders(bundle: File, found: List<Method>): List<Pair<Method, MethodReference?>> {
    val reading = found.filter(::cutShaped)
    if (reading.isNotEmpty()) return reading.map { it to null }
    val callers = found.filter(::callerShaped)
    val called = callers.flatMap { method ->
        method.implementation!!.instructions.mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
            .filter { it.returnType == SPANNABLE_STRING }.map { it.definingClass }
    }.toSet()
    val classes = FixtureDex.classes(bundle, called)
    return callers.mapNotNull { method ->
        wrappedCut(method) { call -> classes[call.definingClass]?.let { resolveCalled(it, call) } }?.let { method to it }
    }
}

/** The classes whose booleans [components] set: their state classes. */
internal fun captionStates(components: Collection<ClassDef>): Set<String> = components.flatMap { it.methods }.flatMap { method ->
    method.implementation?.instructions?.toList().orEmpty().filter { it.opcode == Opcode.IPUT_BOOLEAN }
        .map { ((it as ReferenceInstruction).reference as FieldReference).definingClass }
}.toSet() - components.map { it.type }.toSet()

/**
 * The classes 588's Android 9 build moves a caption component's work into: the spec class it keeps in
 * a static field (`LX/09TV;`), and the class of each outlined static `(holder)Z` it unboxes through
 * (`LX/07hp;`).
 */
internal fun captionHelpers(components: Collection<ClassDef>): Set<String> = components.flatMap { component ->
    component.staticFields.map { it.type }.filter { it.startsWith("LX/") && it != component.type } +
        component.methods.flatMap { method ->
            method.implementation?.instructions?.mapNotNull { instruction ->
                ((instruction as? ReferenceInstruction)?.reference as? MethodReference)?.takeIf { call ->
                    (instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE) &&
                        call.returnType == "Z" && call.parameterTypes.size == 1 && call.definingClass.startsWith("LX/")
                }?.definingClass
            }.orEmpty()
        }
}.toSet()

/**
 * The classes of the outlined static `(Z)Ljava/lang/Boolean;` calls [states] flip their flag through:
 * 589 boxes the flipped "expanded" in `LX/07cJ;->A0l`.
 */
internal fun captionFlippers(states: Collection<ClassDef>): Set<String> = states.flatMap { it.methods }.flatMap { method ->
    method.implementation?.instructions?.mapNotNull { instruction ->
        ((instruction as? ReferenceInstruction)?.reference as? MethodReference)?.takeIf { call ->
            (instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE) &&
                call.returnType == "Ljava/lang/Boolean;" && call.parameterTypes.map { it.toString() } == listOf("Z") &&
                call.definingClass.startsWith("LX/")
        }?.definingClass
    }.orEmpty()
}.toSet()

/**
 * The classes the caption's finder reads out of [bundle]: the update's senders, the component, its
 * state classes, its [captionHelpers] and the states' [captionFlippers].
 */
internal fun captionTypes(bundle: File, found: List<Method>): Set<String> {
    val components = captionComponents(found)
    val componentClasses = FixtureDex.classes(bundle, components).values
    val states = captionStates(componentClasses)
    return found.filter(::captionMarked).map { it.definingClass }.toSet() + components +
        states + captionHelpers(componentClasses) + captionFlippers(FixtureDex.classes(bundle, states).values)
}

/**
 * Show full post text's anchors on every Facebook build the bundle declares: the one method shaped
 * like the feed's text cut that reads the line limit, with the cut's answer and the story in the
 * registers each build keeps them in, and the feed post component and its state, where a post's
 * "allow truncation" starts and flips. Then the patch on them: the cut's answer goes through the
 * extension with the story right after it lands and before the null check reads it, the first value
 * goes through it before it's stored, and each flip is handed over with the post's story right after
 * it's stored. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ShowFullPostTextFixtureTest {
    private val floatOf = "Ljava/lang/Float;->valueOf(F)Ljava/lang/Float;"
    private val plainBackgroundSize = "Lapp/morphe/extension/facebook/feed/FullPostText;->plainBackgroundSize(Ljava/lang/Float;)Ljava/lang/Float;"

    /** The registers [instruction] passes to its call, in order. */
    private fun passed(instruction: Instruction): List<Int> = when (instruction) {
        is FiveRegisterInstruction -> listOf(instruction.registerC, instruction.registerD, instruction.registerE,
            instruction.registerF, instruction.registerG).take(instruction.registerCount)
        is RegisterRangeInstruction -> (instruction.startRegister until instruction.startRegister + instruction.registerCount).toList()
        else -> emptyList()
    }

    /** Where one build keeps the cut and the post's state. */
    private data class Place(val builder: String, val cut: Int, val story: Int, val component: String, val state: String)

    /** Each declared build's places, by ABI. */
    private val expected = mapOf(
        "585.0.0.47.54" to mapOf(
            "arm64-v8a" to Place("LX/03Bn;", 5, 2, "LX/02iG;", "LX/039x;"),
            "armeabi-v7a" to Place("LX/03Bn;", 5, 2, "LX/02iG;", "LX/039x;"),
            "arm64-v8a-minapi28-storeless" to Place("LX/03CW;", 5, 2, "LX/02iz;", "LX/03Ag;"),
        ),
        "586.0.0.52.53" to mapOf(
            "arm64-v8a" to Place("LX/041q;", 5, 2, "LX/02za;", "LX/040k;"),
            "armeabi-v7a" to Place("LX/041q;", 5, 2, "LX/02za;", "LX/040k;"),
            "arm64-v8a-minapi28-storeless" to Place("LX/042d;", 5, 0, "LX/030M;", "LX/041X;"),
        ),
        // 588, read 2026-11-18 from the dex: the same names on both ABIs, the cut's answer in v4 as on 587.
        // 589, read 2026-12-05: the same names on both ABIs, the story cast into v2 and the cut kept in
        // v4, and the Android 9 build the same registers under its own names.
        "589.0.0.103.55" to mapOf(
            "arm64-v8a" to Place("LX/03qJ;", 4, 2, "LX/02qW;", "LX/03nn;"),
            "armeabi-v7a" to Place("LX/03qJ;", 4, 2, "LX/02qW;", "LX/03nn;"),
            "arm64-v8a-minapi28-storeless" to Place("LX/03rt;", 4, 2, "LX/02rH;", "LX/03pN;"),
        ),
        // 591, read 2026-12-21: the cut in v4 and the story in v2 as on 589, the same names on both ABIs.
        "591.1.0.61.56" to mapOf(
            "arm64-v8a" to Place("LX/03o9;", 4, 2, "LX/036x;", "LX/03mo;"),
            "armeabi-v7a" to Place("LX/03o9;", 4, 2, "LX/036x;", "LX/03mo;"),
            "arm64-v8a-minapi28-storeless" to Place("LX/03q5;", 4, 2, "LX/037i;", "LX/03ok;"),
        ),
    )

    /** Each declared build's reel caption component, by ABI. */
    private val captionComponentOf = mapOf(
        "585.0.0.47.54" to mapOf("arm64-v8a" to "LX/09as;", "armeabi-v7a" to "LX/09ax;",
            "arm64-v8a-minapi28-storeless" to "LX/09bQ;"),
        "586.0.0.52.53" to mapOf("arm64-v8a" to "LX/09Dk;", "armeabi-v7a" to "LX/09Dk;",
            "arm64-v8a-minapi28-storeless" to "LX/09FO;"),
        "589.0.0.103.55" to mapOf(
            "arm64-v8a" to "LX/09DQ;",
            "armeabi-v7a" to "LX/09DQ;",
            "arm64-v8a-minapi28-storeless" to "LX/09Es;",
        ),
        "591.1.0.61.56" to mapOf("arm64-v8a" to "LX/09X5;", "armeabi-v7a" to "LX/09X5;", "arm64-v8a-minapi28-storeless" to "LX/09oh;"),
    )

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.names(call: String) = (this as? ReferenceInstruction)?.reference?.toString() == call

    /** GOTO_16 and GOTO_32 read as GOTO: an insert can push a branch past a plain goto's reach. */
    private fun kind(instruction: Instruction): Opcode = when (instruction.opcode) {
        Opcode.GOTO_16, Opcode.GOTO_32 -> Opcode.GOTO
        else -> instruction.opcode
    }

    /** How many branches and gotos in [code] land on [index]. */
    private fun jumpsInto(code: List<Instruction>, index: Int): Int {
        val addresses = code.runningFold(0) { address, instruction -> address + instruction.codeUnits }
        return code.indices.count { from ->
            val jump = code[from] as? OffsetInstruction ?: return@count false
            code[from].opcode !in setOf(Opcode.FILL_ARRAY_DATA, Opcode.PACKED_SWITCH, Opcode.SPARSE_SWITCH) &&
                addresses[from] + jump.codeOffset == addresses[index]
        }
    }

    private fun declaredBundles(): Map<String, List<File>> {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        return versions.associateWith { version -> Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") } }
    }

    @Test
    fun `each declared build cuts post text once, and the cut, the first state and each tap go through the extension`() {
        val checked = mutableSetOf<String>()
        for ((version, bundles) in declaredBundles()) {
            for (bundle in bundles) {
                val name = bundle.name
                val found = FixtureDex.methodsWhere(bundle, { true }) {
                    !it.definingClass.startsWith(EXTENSION_CLASSES) && (callerShaped(it) || foldMarked(it) || captionMarked(it))
                }
                val methods = postTextBuilders(bundle, found)
                assertEquals("$name: methods shaped like the text cut", 1, methods.size)
                val (builder, wrapper) = methods.single()
                val cut = textCut(builder, wrapper)
                val abi = name.substringAfter("-$version-").substringBefore(".apkm")
                val captionComponent = captionComponentOf[version]?.get(abi)
                val components = captionComponents(found)
                assertEquals("$name: the reel caption's component", setOf(captionComponent), components)
                val states = captionStates(FixtureDex.classes(bundle, components).values)
                // A table holding the toggle is asked for it, and the finder reads the asker beside the toggle's own loaders.
                val askers = tableAskers(bundle, found, setOf(TOGGLE, CAPTION_TOGGLE))
                if (found.any { isStringTable(it) && loadsString(it, TOGGLE) }) {
                    assertTrue("$name: a string table holds the toggle, but nothing asks it for it", askers.isNotEmpty())
                }
                // Plain post text's size (#639): one render sets a styled post's size, on both ABIs.
                val styled = FixtureDex.methodsWhere(bundle, { true }) {
                    !it.definingClass.startsWith(EXTENSION_CLASSES) && styledSize(it) != null
                }
                assertEquals("$name: places a styled post's size is set", 1, styled.size)
                // A short post on a colored background (discussion #639): pass 31 never saw the render
                // above run on 590. Facebook draws that post with its immersive component (589 `LX/0UZa;`,
                // 590 arm64 `LX/0XFs;`), whose one text field goes onto the text, and right after it the
                // background style's size as a Float (589 `LX/14hb;`, 590 arm64 `LX/17II;`).
                val immersive = FixtureDex.classesHolding(bundle, "FDSImmersivePostSATP").filter { owner ->
                    owner.fields.count { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == "Ljava/lang/CharSequence;" } == 1
                }
                assertEquals("$name: the colored background post's component", 1, immersive.size)
                val immersiveText = immersive.single().fields.single {
                    !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == "Ljava/lang/CharSequence;"
                }
                fun readsImmersiveText(instruction: Instruction) = instruction.opcode == Opcode.IGET_OBJECT &&
                    ((instruction as ReferenceInstruction).reference as FieldReference).let {
                        it.definingClass == immersiveText.definingClass && it.name == immersiveText.name
                    }
                // The Android 9 builds box the size inside a static right after the text instead (589 `LX/0XSf;->A1T`).
                val outlined = abi.endsWith("-minapi28-storeless")
                val backgroundSizers = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == immersiveText.definingClass } }) {
                    !it.definingClass.startsWith(EXTENSION_CLASSES) && it.implementation?.instructions?.any(::readsImmersiveText) == true &&
                        (outlined || it.implementation!!.instructions.any { instruction -> instruction.names(floatOf) })
                }
                assertEquals("$name: renders sizing the colored background post's text", 1, backgroundSizers.size)
                val backgroundSizer = backgroundSizers.single()
                val sizerOriginal = backgroundSizer.code()
                val textRead = sizerOriginal.indices.single { readsImmersiveText(sizerOriginal[it]) }
                val boxed = if (outlined) textRead else (textRead until sizerOriginal.size).first { sizerOriginal[it].names(floatOf) }
                if (!outlined) assertEquals(Opcode.MOVE_RESULT_OBJECT, sizerOriginal[boxed + 1].opcode)
                val sizeSet = (boxed + 2 until sizerOriginal.size).first { at ->
                    (sizerOriginal[at] as? ReferenceInstruction)?.reference.let { it is MethodReference && it.returnType == "V" }
                }
                val setter = (sizerOriginal[sizeSet] as ReferenceInstruction).reference as MethodReference
                // What the size's register holds before the hook: the boxed size, or the style a static sizes by.
                val boxedSize = passed(sizerOriginal[sizeSet])[1]
                if (outlined) {
                    assertEquals("$name: a static sizes the text right after it's set", textRead + 2 to Opcode.INVOKE_STATIC,
                        sizeSet to sizerOriginal[sizeSet].opcode)
                } else {
                    assertEquals("$name: the size goes onto the text right after it's boxed", listOf("Ljava/lang/Float;"),
                        setter.parameterTypes.map(CharSequence::toString))
                    assertEquals(boxedSize, (sizerOriginal[boxed + 1] as OneRegisterInstruction).registerA)
                }
                // A short text post in the immersive look (discussion #639, 2026-12-18): its component (589
                // `LX/0VF1;`, 590 arm64 `LX/0HZm;`) sizes a post under 164 characters by a headline style and
                // a longer one by BODY_3, each loaded right before the call that sizes by it. Read here off
                // the stock code, the style enum's names from its initializer.
                val textPosts = FixtureDex.classesHolding(bundle, IMMERSIVE_TEXT_POST)
                    .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.distinctBy { it.type }
                assertEquals("$name: the immersive text post's component", 1, textPosts.size)
                val textPost = textPosts.single()
                // The reference index also visits hash collisions, and an unindexed run visits
                // every class. Neither layout may claim the other one's text.
                val candidates = listOf(immersive.single(), textPost)
                assertEquals(listOf(textPost), candidates.filter { isPostComponent(it, IMMERSIVE_TEXT_POST) })
                assertEquals(immersive, candidates.filter { isPostComponent(it, "FDSImmersivePostSATP") })
                val styleCalls = if (!outlined) emptySet() else textPost.methods.flatMap { it.implementation?.instructions?.toList().orEmpty() }
                    .filter { it.opcode == Opcode.INVOKE_STATIC }
                    .map { (it as ReferenceInstruction).reference as MethodReference }.filter { it.returnType == "V" }.toSet()
                val styleStatics = FixtureDex.classes(bundle, styleCalls.map { it.definingClass }.toSet() + setter.definingClass)
                val sizingStatics = styleCalls.filter { call ->
                    styleStatics[call.definingClass]?.methods?.any { method ->
                        method.name == call.name && method.parameterTypes.map(CharSequence::toString) == call.parameterTypes.map(CharSequence::toString) &&
                            method.implementation?.instructions?.any { it.names(floatOf) } == true
                    } == true
                }.map { it.toString() }.toSet()
                val selfTypedLoads = textPost.methods.associateWith { method ->
                    val code = method.implementation?.instructions?.toList().orEmpty()
                    code.indices.filter { at ->
                        val call = code.getOrNull(at + 1) as? ReferenceInstruction
                        code[at].opcode == Opcode.SGET_OBJECT &&
                            ((code[at] as ReferenceInstruction).reference as FieldReference).let { it.type == it.definingClass } &&
                            ((call?.reference as? MethodReference)?.returnType == "F" || call?.reference?.toString() in sizingStatics) &&
                            (code[at] as OneRegisterInstruction).registerA in passed(code[at + 1])
                    }
                }.filterValues { it.isNotEmpty() }
                fun loadedType(method: Method, at: Int) = ((method.code()[at] as ReferenceInstruction).reference as FieldReference).type
                val loadedTypes = selfTypedLoads.flatMap { (method, loads) -> loads.map { loadedType(method, it) } }.toSet()
                // 590 loads its size tokens into their own sizer the same way; only the enum naming BODY_3 is the style set.
                val styleSets = FixtureDex.classes(bundle, loadedTypes).values.filter { set ->
                    AccessFlags.ENUM.isSet(set.accessFlags) && set.methods.any { it.name == "<clinit>" && loadsString(it, BODY_STYLE) }
                }
                assertEquals("$name: the text post's style sets among $loadedTypes", 1, styleSets.size)
                val styleEnum = styleSets.single()
                val styleLoads = selfTypedLoads.mapValues { (method, loads) -> loads.filter { loadedType(method, it) == styleEnum.type } }
                    .filterValues { it.isNotEmpty() }
                // Each constant's name, from the string its initializer loads before it stores the constant.
                val styleNames = mutableMapOf<String, String>()
                var lastName: String? = null
                for (instruction in styleEnum.methods.single { it.name == "<clinit>" }.code()) {
                    val reference = (instruction as? ReferenceInstruction)?.reference
                    if (reference is StringReference) lastName = reference.string
                    if (instruction.opcode == Opcode.SPUT_OBJECT && reference is FieldReference && reference.type == styleEnum.type) {
                        lastName?.let { styleNames[reference.name] = it }
                    }
                }
                val loadedStyles = styleLoads.flatMap { (method, loads) ->
                    loads.map { styleNames[((method.code()[it] as ReferenceInstruction).reference as FieldReference).name] }
                }
                assertTrue("$name: the short text post's headline style isn't loaded into a sizer: $loadedStyles",
                    loadedStyles.any { it?.startsWith("HEADLINE") == true })
                assertTrue("$name: the long text post's body style isn't loaded into a sizer: $loadedStyles", "BODY_3" in loadedStyles)
                val rich = FixtureDex.classesHolding(bundle, "rich_text_custom_background").flatMap { it.methods }
                    .single { loadsString(it, "com.facebook.feed.rows.sections.text.StoryRichTextComponentSpec") }
                val richCode = rich.code()
                val richStore = richCode.indices.single { at ->
                    val field = (richCode[at] as? ReferenceInstruction)?.reference as? FieldReference
                    richCode[at].opcode == Opcode.IPUT && field?.type == "I" &&
                        richCode[at - 1].opcode == Opcode.IPUT_BOOLEAN && richCode[at + 1].opcode == Opcode.IGET
                }
                val classes = FixtureDex.classes(bundle, setOf(rich.definingClass) +
                    foldTypes(found) + cut.method.definingClass + captionTypes(bundle, found) +
                    askers.map { it.definingClass } + listOfNotNull(wrapper?.definingClass) + styled.single().definingClass +
                    immersiveText.definingClass + backgroundSizer.definingClass + textPost.type + styleEnum.type + styleStatics.keys)

                // Negative control: without the state class that flips it, no caption state is taken.
                val stateless = PatchContexts.of(classes.filterKeys { it !in states }.values.toList())
                assertThrows("$name: a caption state was found with no state class flipping it", PatchException::class.java) {
                    findCaptionStart()
                }
                val owner = classes.getValue(cut.method.definingClass)
                val original = cut.method.code()

                val context = PatchContexts.of((classes.values + ExtensionDex.classDef(SETTINGS_STATUS)).toList())
                val fold = findFold(cut.storyField)
                assertEquals("$name: where the cut and the post's state are kept",
                    expected[version]?.get(abi),
                    Place(cut.method.definingClass, cut.register, cut.story, fold.first.definingClass, fold.tap.definingClass))
                assertEquals("$name: the story's field", "Ljava/lang/Object;", cut.storyField.type)
                val firstOriginal = fold.first.code()
                val tapOriginal = fold.tap.code()
                val caption = findCaptionStart()
                assertEquals("$name: the caption's first state is set by its component", captionComponent, caption.method.definingClass)
                val captionOriginal = caption.method.code()
                val prop = captionOriginal[caption.index]
                assertEquals("$name: the caption's prop is read", Opcode.IGET_BOOLEAN, prop.opcode)
                assertEquals(captionComponent, ((prop as ReferenceInstruction).reference as FieldReference).definingClass)
                val size = methodsWithString(STYLED_FONT).mapNotNull(::styledSize).single()
                val sizeOriginal = size.method.code()

                showFullPostTextPatch.execute(context)

                val richPatched = context.mutableClassDefBy(rich.definingClass).methods.single {
                    it.name == rich.name && it.parameterTypes == rich.parameterTypes
                }.code()
                assertTrue("$name: custom backgrounds still use the large text size", richPatched[richStore].names(PLAIN_SIZE))
                val pixels = (richCode[richStore] as TwoRegisterInstruction).registerA
                assertEquals(pixels to 1, (richPatched[richStore] as RegisterRangeInstruction).let {
                    it.startRegister to it.registerCount
                })
                assertEquals(Opcode.MOVE_RESULT, richPatched[richStore + 1].opcode)
                assertEquals(pixels, (richPatched[richStore + 1] as OneRegisterInstruction).registerA)
                assertEquals(richCode.map(::kind),
                    richPatched.filterIndexed { at, _ -> at !in richStore..richStore + 1 }.map(::kind))

                // A styled post's size goes through the extension right before it's stored, and every
                // jump that went to the store lands on the hook.
                val sizePatched = context.mutableClassDefBy(size.method.definingClass).methods.single {
                    it.name == size.method.name && it.parameterTypes == size.method.parameterTypes
                }.code()
                assertEquals("$name: two instructions for the styled size", sizeOriginal.size + 2, sizePatched.size)
                assertTrue("$name: the styled size isn't made plain", sizePatched[size.index].names(PLAIN_SIZE))
                assertEquals(size.register to 1,
                    (sizePatched[size.index] as RegisterRangeInstruction).let { it.startRegister to it.registerCount })
                assertEquals(Opcode.MOVE_RESULT, sizePatched[size.index + 1].opcode)
                assertEquals(size.register, (sizePatched[size.index + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the size is stored right after", Opcode.IPUT, sizePatched[size.index + 2].opcode)
                assertEquals(size.register, (sizePatched[size.index + 2] as TwoRegisterInstruction).registerA)
                assertEquals("$name: the rest of the styled post's render is Facebook's", sizeOriginal.map(::kind),
                    sizePatched.filterIndexed { at, _ -> at != size.index && at != size.index + 1 }.map(::kind))
                assertEquals("$name: jumps onto the styled size's hook", jumpsInto(sizeOriginal, size.index),
                    jumpsInto(sizePatched, size.index))
                assertEquals("$name: jumps past the styled size's hook", 0, jumpsInto(sizePatched, size.index + 2))

                // The colored background post's size goes through the extension right before it's set.
                val sizerPatched = context.mutableClassDefBy(backgroundSizer.definingClass).methods.single {
                    it.name == backgroundSizer.name && it.parameterTypes == backgroundSizer.parameterTypes
                }.code()
                // Written out in place of the static, the hook sits past the size's four steps.
                val hooked = if (outlined) sizeSet + 4 else sizeSet
                assertTrue("$name: the size of a post on a colored background isn't made plain, so it keeps its big text",
                    sizerPatched[hooked].names(plainBackgroundSize))
                assertEquals(listOf(boxedSize), passed(sizerPatched[hooked]))
                assertEquals(Opcode.MOVE_RESULT_OBJECT, sizerPatched[hooked + 1].opcode)
                assertEquals(boxedSize, (sizerPatched[hooked + 1] as OneRegisterInstruction).registerA)
                if (outlined) {
                    val static = styleStatics.getValue(setter.definingClass).methods.single {
                        it.name == setter.name && it.parameterTypes.map(CharSequence::toString) == setter.parameterTypes.map(CharSequence::toString)
                    }.code()
                    fun called(code: List<Instruction>, at: Int) = code[at].opcode to (code[at] as ReferenceInstruction).reference.toString()
                    val (sizes, style, builder) = passed(sizerOriginal[sizeSet])
                    assertEquals("$name: the style's size is asked for the way the static asks", called(static, 0), called(sizerPatched, sizeSet))
                    assertEquals(listOf(sizes, style), passed(sizerPatched[sizeSet]))
                    assertTrue("$name: the size isn't boxed", sizerPatched[sizeSet + 2].names(floatOf))
                    assertEquals("$name: the size is set the way the static sets it", called(static, 4), called(sizerPatched, sizeSet + 6))
                    assertEquals(listOf(builder, style), passed(sizerPatched[sizeSet + 6]))
                    assertEquals("$name: the rest of the colored background post's render is Facebook's",
                        sizerOriginal.filterIndexed { at, _ -> at != sizeSet }.map(::kind),
                        sizerPatched.filterIndexed { at, _ -> at !in sizeSet..sizeSet + 6 }.map(::kind))
                } else {
                    assertEquals("$name: the size is set right after", kind(sizerOriginal[sizeSet]), kind(sizerPatched[sizeSet + 2]))
                    assertEquals(setter.toString(), (sizerPatched[sizeSet + 2] as ReferenceInstruction).reference.toString())
                    assertEquals("$name: the rest of the colored background post's render is Facebook's", sizerOriginal.map(::kind),
                        sizerPatched.filterIndexed { at, _ -> at != sizeSet && at != sizeSet + 1 }.map(::kind))
                    assertEquals("$name: jumps past the colored background size's hook", 0, jumpsInto(sizerPatched, sizeSet + 2))
                }
                assertEquals("$name: jumps onto the colored background size's hook", jumpsInto(sizerOriginal, sizeSet),
                    jumpsInto(sizerPatched, sizeSet))

                // Each style the text post loads into a sizer goes through the extension before it's sized.
                for ((method, loads) in styleLoads) {
                    val stock = method.code()
                    val patched = context.mutableClassDefBy(textPost.type).methods.single {
                        it.name == method.name && it.parameterTypes == method.parameterTypes
                    }.code()
                    assertEquals("$name: ${method.name}: three instructions per style", stock.size + 3 * loads.size, patched.size)
                    loads.forEachIndexed { done, load ->
                        val at = load + 3 * done
                        val register = (stock[load] as OneRegisterInstruction).registerA
                        assertEquals("$name: ${method.name}: the style is loaded", stock[load].opcode, patched[at].opcode)
                        assertTrue("$name: ${method.name}: a short text post's style isn't made plain, so it keeps its big text",
                            patched[at + 1].names(PLAIN_TEXT_POST_STYLE))
                        assertEquals(listOf(register), passed(patched[at + 1]))
                        assertEquals(Opcode.MOVE_RESULT_OBJECT to register,
                            patched[at + 2].opcode to (patched[at + 2] as OneRegisterInstruction).registerA)
                        assertEquals(Opcode.CHECK_CAST to styleEnum.type,
                            patched[at + 3].opcode to (patched[at + 3] as ReferenceInstruction).reference.toString())
                        assertEquals("$name: ${method.name}: the style is sized right after", kind(stock[load + 1]), kind(patched[at + 4]))
                    }
                }

                // A reel caption's first "expanded" goes through the extension right after the prop is read.
                val captionPatched = context.mutableClassDefBy(caption.method.definingClass).methods.single {
                    it.name == caption.method.name && it.parameterTypes == caption.method.parameterTypes
                }.code()
                assertEquals("$name: two instructions for the caption", captionOriginal.size + 2, captionPatched.size)
                val captionCall = captionPatched[caption.index + 1]
                assertTrue("$name: the caption's prop goes through the extension", captionCall.names(CAPTION_FIRST_STATE))
                assertEquals(caption.register to 1, (captionCall as RegisterRangeInstruction).let { it.startRegister to it.registerCount })
                assertEquals(Opcode.MOVE_RESULT, captionPatched[caption.index + 2].opcode)
                assertEquals(caption.register, (captionPatched[caption.index + 2] as OneRegisterInstruction).registerA)
                assertEquals("$name: the rest of the caption's first state is Facebook's",
                    captionOriginal.map { it.opcode }, captionPatched.filterIndexed { at, _ -> at != caption.index + 1 && at != caption.index + 2 }.map { it.opcode })

                val patched = context.mutableClassDefBy(owner.type).methods.single {
                    it.name == cut.method.name && it.parameterTypes == cut.method.parameterTypes
                }.code()
                assertEquals("$name: two instructions for the hook and two for plain text", original.size + 4, patched.size)
                // Plain post text (#639): the post's text goes through the extension first thing.
                val textRegister = cut.method.implementation!!.registerCount - cut.method.parameterTypes.size
                assertTrue("$name: the text isn't made plain first", patched[0].names(PLAIN_TEXT))
                assertEquals(textRegister to 1, (patched[0] as RegisterRangeInstruction).let { it.startRegister to it.registerCount })
                assertEquals(Opcode.MOVE_RESULT_OBJECT, patched[1].opcode)
                assertEquals(textRegister, (patched[1] as OneRegisterInstruction).registerA)
                val calls = patched.withIndex().filter { it.value.names(CUT) }
                assertEquals("$name: calls of the extension", 1, calls.size)
                val (at, call) = calls.single()
                assertEquals("$name: the hook's place", cut.hookIndex + 2, at)
                assertEquals("$name: the call", Opcode.INVOKE_STATIC, call.opcode)
                val handed = call as FiveRegisterInstruction
                assertEquals("$name: the cut and the story handed over", listOf(cut.register, cut.story),
                    listOf(handed.registerC, handed.registerD).take(handed.registerCount))
                assertEquals("$name: right after the cut's own answer", Opcode.MOVE_RESULT_OBJECT, patched[at - 1].opcode)
                assertEquals(cut.register, (patched[at - 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the extension's answer", Opcode.MOVE_RESULT_OBJECT, patched[at + 1].opcode)
                assertEquals("$name: the extension's answer lands where the null check reads it", cut.register,
                    (patched[at + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the null check after the hook", Opcode.IF_EQZ, patched[at + 2].opcode)
                assertEquals(cut.register, (patched[at + 2] as OneRegisterInstruction).registerA)
                // 587's second cut jumps to the null check: each jump that went there lands on the hook now.
                assertEquals("$name: jumps onto the hook", jumpsInto(original, cut.hookIndex), jumpsInto(patched, at))
                assertEquals("$name: jumps past the hook to the null check", 0, jumpsInto(patched, at + 2))

                // A post's first "allow truncation" goes through the extension before it's stored.
                val first = context.mutableClassDefBy(fold.first.definingClass).methods.single {
                    it.name == fold.first.name && it.parameterTypes == fold.first.parameterTypes
                }.code()
                assertEquals("$name: two instructions for the first state", firstOriginal.size + 2, first.size)
                val start = first.indexOfFirst { it.names(FIRST_STATE) }
                assertEquals("$name: the first state's hook", fold.firstIndex, start)
                val startCall = first[start] as RegisterRangeInstruction
                assertEquals("$name: the first value handed over", fold.firstValue to 1, startCall.startRegister to startCall.registerCount)
                assertEquals(Opcode.MOVE_RESULT, first[start + 1].opcode)
                assertEquals(fold.firstValue, (first[start + 1] as OneRegisterInstruction).registerA)
                val stored = first[start + 2]
                assertEquals("$name: the first value is stored right after", Opcode.IPUT_BOOLEAN, stored.opcode)
                assertEquals(fold.firstValue, (stored as TwoRegisterInstruction).registerA)
                assertEquals(tapOriginal[fold.tapIndex].let { (it as ReferenceInstruction).reference.toString() },
                    (stored as ReferenceInstruction).reference.toString())

                // Each flip is handed over with the post's story right after it's stored.
                val tap = context.mutableClassDefBy(fold.tap.definingClass).methods.single {
                    it.name == fold.tap.name && it.parameterTypes == fold.tap.parameterTypes
                }.code()
                assertEquals("$name: two instructions for the tap", tapOriginal.size + 2, tap.size)
                val flip = tap.indexOfFirst { it.names(TAP) }
                assertEquals("$name: the tap's hook", fold.tapIndex + 2, flip)
                val flipped = tap[flip - 2]
                assertEquals("$name: the flip is stored right before", Opcode.IPUT_BOOLEAN, flipped.opcode)
                assertEquals(fold.tapValue, (flipped as TwoRegisterInstruction).registerA)
                val story = tap[flip - 1]
                assertEquals("$name: the story read from the post's props", Opcode.IGET_OBJECT, story.opcode)
                assertEquals(cut.storyField.toString(), (story as ReferenceInstruction).reference.toString())
                assertEquals(fold.props to fold.props, (story as TwoRegisterInstruction).registerA to story.registerB)
                val flipCall = tap[flip] as FiveRegisterInstruction
                assertEquals("$name: the story and the new state handed over", listOf(fold.props, fold.tapValue),
                    listOf(flipCall.registerC, flipCall.registerD).take(flipCall.registerCount))
                assertEquals("$name: the tap goes on as before", tapOriginal[fold.tapIndex + 1].opcode, tap[flip + 1].opcode)

                val status = context.mutableClassDefBy(SETTINGS_STATUS).methods.single { it.name == "fullPostText" }
                assertEquals("$name: SettingsStatus.fullPostText() isn't switched on", 1,
                    (status.code()[0] as NarrowLiteralInstruction).narrowLiteral)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", declaredBundles().keys, checked)
    }
}
