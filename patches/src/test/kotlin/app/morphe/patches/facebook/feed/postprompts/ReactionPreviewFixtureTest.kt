/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postprompts

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.layout.theme.INLINE_REACTIONS
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.reels.watchhistory.callRegisters
import app.morphe.util.ControlFlow
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.util.MethodUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hide post prompts' Hide the reaction preview on posts hook (#158) on every Facebook build the
 * bundle declares (arm64 and armv7): FDSInlineReactions has one static factory returning a Drawable
 * subclass with a draw(Canvas), PillsBlingBarView has one onDraw(Canvas), and the patch puts the
 * extension's question in front of both. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and
 * skips without it.
 */
class ReactionPreviewFixtureTest {
    private fun ClassDef.method(name: String) =
        methods.single { isDrawMethod(it, name) }

    @Test
    fun `each declared build's two reaction drawers answer through the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val components = FixtureDex.classesHolding(bundle, INLINE_REACTIONS)
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                assertEquals("$name: components named $INLINE_REACTIONS", 1, components.size)
                val component = components.single()

                // The factory's candidates are every type a static method returns; only one is a Drawable.
                val candidates = facepileTypes(component) { true }
                assertTrue("$name: the component has no static factory", candidates.isNotEmpty())
                val loaded = FixtureDex.classes(bundle, candidates.toSet())
                val faces = facepileTypes(component) { type ->
                    loaded[type]?.let { it.superclass == DRAWABLE && it.methods.any { m -> isDrawMethod(m, "draw") } } == true
                }
                assertEquals("$name: Drawables built by the component's static factory", 1, faces.size)
                val facepile = FixtureDex.classes(bundle, setOf(faces.single())).getValue(faces.single())
                // Negative control: a type the factory returns that isn't a Drawable is not taken.
                assertTrue("$name: nothing was rejected, so the Drawable check proves nothing",
                    candidates.size == 1 || candidates.any { it != facepile.type })

                val bar = FixtureDex.classes(bundle, setOf(PILLS_BLING_BAR))[PILLS_BLING_BAR]
                assertNotNull("$name: no $PILLS_BLING_BAR", bar)
                assertEquals("$name: onDraw(Canvas) methods on the bling bar", 1, bar!!.methods.count { isDrawMethod(it, "onDraw") })

                // The comment component, and the methods that call the factory (a negative control: not all pair it with a component).
                val commentClasses = FixtureDex.classesHolding(bundle, COMMENT_REACTION_KEY).filter(::isCommentComponent)
                assertEquals("$name: classes holding the comment component's strings", 1, commentClasses.size)
                val comment = commentClasses.single()
                val factory = component.methods.single {
                    AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == facepile.type
                }
                val factoryRef = ImmutableMethodReference(component.type, factory.name,
                    factory.parameterTypes.map(CharSequence::toString), factory.returnType)
                val usesFactory = { dex: DexBackedDexFile ->
                    dex.methodSection.any { it.definingClass == component.type && it.name == factory.name }
                }
                val everyCaller = FixtureDex.methodsWhere(bundle, usesFactory) { method ->
                    method.definingClass != component.type && method.implementation?.instructions?.any {
                        (it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE) &&
                            ((it as ReferenceInstruction).reference as? MethodReference)?.let { ref ->
                                ref.definingClass == component.type && ref.name == factory.name
                            } == true
                    } == true
                }
                val pairedCallers = everyCaller.filter { faceCaller(it, factoryRef, component.type) != null }
                assertEquals("$name: methods pairing the factory's Drawable with a component", 1, pairedCallers.size)
                assertTrue("$name: no other caller was rejected, so the pairing check proves nothing",
                    everyCaller.size > pairedCallers.size)
                val callerType = pairedCallers.single().definingClass
                val callerClass = FixtureDex.classes(bundle, setOf(callerType)).getValue(callerType)

                // The newer comment row's button: of every class building FDSInlineReactions (a negative
                // control: there are several), the one a method taking a GraphQLComment returns.
                val buildsComponent = { dex: DexBackedDexFile ->
                    dex.methodSection.any { it.definingClass == component.type && it.name == "<init>" }
                }
                val builderTypes = FixtureDex.methodsWhere(bundle, buildsComponent) {
                    it.definingClass != component.type && it.definingClass != comment.type &&
                        componentConstructions(it, component.type).isNotEmpty()
                }.map { it.definingClass }.toSet()
                val rowMakers = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == GRAPHQL_COMMENT } }) {
                    takesComment(it) && it.returnType in builderTypes
                }
                val rowTypes = rowMakers.map { it.returnType }.toSet()
                assertEquals("$name: FDSInlineReactions builders a method taking a GraphQLComment returns ($rowTypes)", 1, rowTypes.size)
                assertTrue("$name: no other builder was rejected, so the GraphQLComment check proves nothing", builderTypes.size > 1)
                val rowType = rowTypes.single()
                val rowClasses = FixtureDex.classes(bundle, setOf(rowType) + rowMakers.map { it.definingClass }).values

                val context = PatchContexts.of(listOf(component, facepile, bar, comment, callerClass) + rowClasses)
                hideReactionPreview()

                // The bling bar asks about each segment it paints, so only the reaction ones go and the
                // comment, share and view counts stay (#721); the facepile asks with its own flag.
                val segments = reactionSegments(bar)
                assertNotNull("$name: the bling bar's reaction segments weren't found", segments)
                assertEquals("$name: bling bar: reaction segments (${Integer.toBinaryString(segments!!.mask)})",
                    REACTION_SEGMENTS.size, Integer.bitCount(segments.mask))
                assertTrue("$name: bling bar: the count is one of the reaction segments (#721)",
                    Integer.bitCount(segments.count) == 1 && segments.mask and segments.count == segments.count)
                val barMethod = context.mutableClassDefBy(bar.type).methods.single { isDrawMethod(it, "onDraw") }
                val barPatched = barMethod.implementation!!.instructions.toList()
                val barBefore = bar.method("onDraw").implementation!!.instructions.toList()
                assertEquals("$name: bling bar: four instructions added", barBefore.size + 4, barPatched.size)
                val asks = barPatched.indices.filter {
                    ((barPatched[it] as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == BLING_BAR_SEGMENT
                }
                assertEquals("$name: bling bar: segment questions", 1, asks.size)
                val segmentAsk = asks.single()
                assertTrue("$name: bling bar: the whole draw still returns early", barPatched.none {
                    ((it as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == HIDE_REACTION_PREVIEW
                })
                assertEquals("$name: bling bar: shape of the segment question",
                    listOf(Opcode.CONST, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_NEZ, Opcode.INVOKE_VIRTUAL),
                    barPatched.subList(segmentAsk - 1, segmentAsk + 4).map { it.opcode })
                assertEquals("$name: bling bar: the mask handed over, the count's bit above it",
                    (segments.mask or (segments.count shl COUNT_SEGMENT_SHIFT)).toLong(),
                    (barPatched[segmentAsk - 1] as NarrowLiteralInstruction).wideLiteral)
                val draw = (barPatched[segmentAsk + 3] as ReferenceInstruction).reference as MethodReference
                assertEquals("$name: bling bar: the question sits before the segment's draw",
                    listOf(segments.type, CANVAS, "V"),
                    listOf(draw.definingClass, draw.parameterTypes.single().toString(), draw.returnType))
                val flow = ControlFlow.of(barMethod)
                assertEquals("$name: bling bar: a yes jumps past the segment's draw and nothing else",
                    setOf(segmentAsk + 3, segmentAsk + 4), flow.normal[segmentAsk + 2].toSet())
                val index = (barPatched[segmentAsk] as FiveRegisterInstruction).registerD
                val read = (barPatched.subList(0, segmentAsk).last { it.opcode == Opcode.AGET_OBJECT }) as ThreeRegisterInstruction
                assertEquals("$name: bling bar: the index handed over is the segment's", read.registerC, index)
                assertEquals("$name: bling bar: the rest is Facebook's", barBefore.map { it.opcode },
                    (barPatched.subList(0, segmentAsk - 1) + barPatched.subList(segmentAsk + 3, barPatched.size)).map { it.opcode })

                val faceBefore = facepile.method("draw").implementation!!.instructions.toList()
                val facePatched = context.mutableClassDefBy(facepile.type).methods.single { isDrawMethod(it, "draw") }
                    .implementation!!.instructions.toList()
                assertEquals("$name: facepile: five instructions added", faceBefore.size + 5, facePatched.size)
                assertEquals("$name: facepile: reads its own flag, asks the extension, returns early",
                    listOf(Opcode.IGET_BOOLEAN, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID),
                    facePatched.take(5).map { it.opcode })
                assertEquals("$name: facepile: the flag read", "${facepile.type}->$COMMENT_FLAG:Z",
                    ((facePatched[0] as ReferenceInstruction).reference as FieldReference).toString())
                assertEquals("$name: facepile: the extension is asked with the flag", HIDE_FACEPILE,
                    ((facePatched[1] as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: facepile: the rest is Facebook's", faceBefore.map { it.opcode },
                    facePatched.drop(5).map { it.opcode })

                // The flags and their helpers.
                for ((type, helper) in listOf(
                    component.type to COMMENT_MARK, component.type to COMMENT_STASH, facepile.type to COMMENT_COPY,
                )) {
                    val patchedClass = context.mutableClassDefBy(type)
                    assertTrue("$name: $type has no $COMMENT_FLAG (instance: ${patchedClass.instanceFields.map { "${it.name}:${it.type}" }}, " +
                        "all: ${patchedClass.fields.map { "${it.name}:${it.type}" }})",
                        patchedClass.instanceFields.any { it.name == COMMENT_FLAG && it.type == "Z" })
                    assertEquals("$name: $type's $helper", 1,
                        patchedClass.methods.count { it.name == helper && AccessFlags.STATIC.isSet(it.accessFlags) })
                }

                // The component's flag is set right after each FDSInlineReactions the comment component
                // and the comment row's button build.
                for (marked in listOf(comment.type, rowType)) {
                    var marks = 0
                    var constructions = 0
                    for (method in context.mutableClassDefBy(marked).methods) {
                        val code = method.implementation?.instructions?.toList() ?: continue
                        code.forEachIndexed { index, instruction ->
                            val ref = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return@forEachIndexed
                            if ((instruction.opcode == Opcode.INVOKE_DIRECT || instruction.opcode == Opcode.INVOKE_DIRECT_RANGE) &&
                                ref.name == "<init>" && ref.definingClass == component.type) {
                                constructions++
                                val nextRef = (code[index + 1] as? ReferenceInstruction)?.reference as? MethodReference
                                if (nextRef?.name == COMMENT_MARK) marks++
                            }
                        }
                    }
                    assertTrue("$name: $marked builds no FDSInlineReactions", constructions > 0)
                    assertEquals("$name: $marked's constructions followed by the mark", constructions, marks)
                }

                // The lambda leaves the flag right before it reads the component, from the register the
                // read takes the component from, and takes it back onto the Drawable right after getting
                // it. 585 reuses both registers in between, so a copy from the component's register there
                // hands the Drawable where the component belongs and the class fails the verifier.
                val paired = faceCaller(pairedCallers.single(), factoryRef, component.type)!!
                val stock = pairedCallers.single().implementation!!.instructions.toList()
                val lambda = context.mutableClassDefBy(callerClass.type).methods.single {
                    it.name == pairedCallers.single().name && it.parameterTypes == pairedCallers.single().parameterTypes
                }.implementation!!.instructions.toList()
                assertEquals("$name: two calls added to the lambda", stock.size + 2, lambda.size)
                val stash = lambda[paired.read]
                assertEquals("$name: the stash sits where the component read was",
                    "${component.type}->$COMMENT_STASH(${component.type})V",
                    ((stash as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: the stash is handed the read's object register",
                    (stock[paired.read] as TwoRegisterInstruction).registerB, (stash as RegisterRangeInstruction).startRegister)
                assertEquals("$name: the component read follows the stash", stock[paired.read].opcode, lambda[paired.read + 1].opcode)
                val copyAt = lambda.indexOfFirst {
                    ((it as? ReferenceInstruction)?.reference as? MethodReference)?.name == COMMENT_COPY
                }
                assertTrue("$name: the lambda never copies the flag", copyAt > paired.read)
                assertEquals("$name: the copy follows the Drawable's move-result-object", Opcode.MOVE_RESULT_OBJECT,
                    lambda[copyAt - 1].opcode)
                assertEquals("$name: the copy is handed the Drawable's register",
                    (lambda[copyAt - 1] as OneRegisterInstruction).registerA,
                    (lambda[copyAt] as RegisterRangeInstruction).startRegister)
                assertEquals("$name: the copy takes the Drawable alone",
                    "${facepile.type}->$COMMENT_COPY(${facepile.type})V",
                    ((lambda[copyAt] as ReferenceInstruction).reference as MethodReference).toString())

                // The count beside a comment's faces (#483): the render's one test of the count text's
                // length hands the length and the component to the added helper and keeps its answer.
                val checks = component.methods.mapNotNull { m -> commentCountCheck(m, component.type)?.let { m to it } }
                assertEquals("$name: methods testing the count text's length", 1, checks.size)
                val lengthCalls = component.methods.sumOf { m ->
                    m.implementation?.instructions?.count {
                        ((it as? ReferenceInstruction)?.reference as? MethodReference)?.let { r ->
                            r.definingClass == "Ljava/lang/String;" && r.name == "length"
                        } == true
                    } ?: 0
                }
                assertTrue("$name: no other String.length() was rejected, so the check proves nothing", lengthCalls > 1)
                val (render, check) = checks.single()
                val stockRender = render.implementation!!.instructions.toList()
                assertEquals("$name: the gate is Facebook's if-lez", Opcode.IF_LEZ, stockRender[check.gate].opcode)
                val patchedComponent = context.mutableClassDefBy(component.type)
                val patchedRender = patchedComponent.methods.single {
                    it.name == render.name && it.parameterTypes == render.parameterTypes
                }.implementation!!.instructions.toList()
                assertEquals("$name: render: two instructions added", stockRender.size + 2, patchedRender.size)
                val ask = patchedRender[check.gate]
                assertEquals("$name: render: the helper is asked", "${component.type}->$COMMENT_COUNT(I${component.type})I",
                    ((ask as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: render: with the length and the component", listOf(check.length, check.self),
                    ask.callRegisters())
                assertEquals("$name: render: its answer is kept", Opcode.MOVE_RESULT, patchedRender[check.gate + 1].opcode)
                assertEquals("$name: render: in the length's register", check.length,
                    (patchedRender[check.gate + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: render: the rest is Facebook's", stockRender.map { it.opcode },
                    patchedRender.filterIndexed { index, _ -> index != check.gate && index != check.gate + 1 }.map { it.opcode })
                val helper = patchedComponent.methods.singleOrNull { it.name == COMMENT_COUNT }
                assertNotNull("$name: the component has no $COMMENT_COUNT", helper)
                assertTrue("$name: $COMMENT_COUNT isn't static", AccessFlags.STATIC.isSet(helper!!.accessFlags))
                val helperCode = helper.implementation!!.instructions.toList()
                assertEquals("$name: the helper reads the comment flag", "${component.type}->$COMMENT_FLAG:Z",
                    ((helperCode[0] as ReferenceInstruction).reference as FieldReference).toString())
                assertEquals("$name: and asks the extension", COMMENT_REACTION_COUNT,
                    ((helperCode[1] as ReferenceInstruction).reference as MethodReference).toString())
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    @Test
    fun `each declared build's reaction count text goes through the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, FEEDBACK_HEADER)
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                val renders = holders.flatMap { methodsHolding(it, FEEDBACK_HEADER) }
                assertEquals("$name: methods naming $FEEDBACK_HEADER", 1, renders.size)
                val render = renders.single()
                val code = render.implementation!!.instructions.toList()

                val call = reactionCountCall(render)
                assertNotNull("$name: ${render.definingClass} builds no one component from two Strings", call)
                val init = (code[call!!] as ReferenceInstruction).reference as MethodReference
                // Negative control: the summary builds other components, and their constructors aren't taken.
                assertTrue("$name: no other constructor was rejected, so the two-String check proves nothing",
                    code.count { (it as? ReferenceInstruction)?.reference.let { r -> r is MethodReference && r.name == "<init>" } } > 1)
                assertEquals("$name: the component is made right before its constructor", Opcode.NEW_INSTANCE, code[call - 1].opcode)
                assertEquals("$name: of the constructor's type", init.definingClass,
                    (code[call - 1] as ReferenceInstruction).reference.toString())
                // Every path into the constructor comes through the new-instance, so the hook in between runs on each.
                val flow = ControlFlow.of(render)
                val into = code.indices.filter { call in flow.normal[it] || call in flow.exceptional[it] }
                assertEquals("$name: only the new-instance leads into the constructor", listOf(call - 1), into)
                val text = code[call].callRegisters()[1]

                val owner = FixtureDex.classes(bundle, setOf(render.definingClass)).getValue(render.definingClass)
                val context = PatchContexts.of(listOf(owner))
                hideReactionCount()
                val patched = context.mutableClassDefBy(owner.type).methods.single {
                    it.name == render.name && it.parameterTypes == render.parameterTypes
                }.implementation!!.instructions.toList()
                assertEquals("$name: two instructions added", code.size + 2, patched.size)
                val asks = patched[call]
                assertEquals("$name: the extension is asked", REACTION_COUNT,
                    ((asks as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$name: with the text and nothing else", listOf(text), asks.callRegisters())
                assertEquals("$name: its answer is kept", Opcode.MOVE_RESULT_OBJECT, patched[call + 1].opcode)
                assertEquals("$name: in the text's register", text, (patched[call + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the constructor follows with the same registers", code[call].callRegisters(),
                    patched[call + 2].callRegisters())
                assertEquals("$name: the rest is Facebook's", code.map { it.opcode },
                    patched.filterIndexed { index, _ -> index != call && index != call + 1 }.map { it.opcode })
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    @Test
    fun `each declared build's comment sheet header faces answer to the post switch`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, HEADER_FACES)
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                val renders = holders.flatMap { methodsHolding(it, HEADER_FACES) }
                assertEquals("$name: methods naming $HEADER_FACES", 1, renders.size)
                val render = renders.single()
                val code = render.implementation!!.instructions.toList()

                // Probed on 591 and 589 (2026-12-29): the render builds the token pile (591 LX/0D1v) once and
                // a Litho image around it, which isn't a Drawable.
                val built = code.filter { it.opcode == Opcode.NEW_INSTANCE }
                    .map { ((it as ReferenceInstruction).reference as TypeReference).type }.toSet()
                val loaded = FixtureDex.classes(bundle, built)
                val faces = headerFaces(render) { type ->
                    loaded[type]?.let { it.superclass == DRAWABLE && it.methods.any { m -> isDrawMethod(m, "draw") } } == true
                }
                assertNotNull("$name: ${render.definingClass} builds no one Drawable", faces)
                assertTrue("$name: nothing else was built, so the Drawable check proves nothing", built.size > 1)
                val pile = loaded.getValue(faces!!.pile)
                val bar = FixtureDex.classes(bundle, setOf(PILLS_BLING_BAR)).getValue(PILLS_BLING_BAR)
                assertTrue("$name: ${pile.type} isn't the token pile $PILLS_BLING_BAR builds too",
                    bar.methods.any { componentConstructions(it, pile.type).isNotEmpty() })

                val owner = FixtureDex.classes(bundle, setOf(render.definingClass)).getValue(render.definingClass)
                val context = PatchContexts.of(listOf(owner, pile))
                hideHeaderFaces()

                // Each pile the header builds is marked right after its constructor, from the register holding it.
                val patched = context.mutableClassDefBy(owner.type).methods.single {
                    it.name == render.name && it.parameterTypes == render.parameterTypes
                }.implementation!!.instructions.toList()
                assertEquals("$name: one mark per pile built", code.size + faces.constructions.size, patched.size)
                faces.constructions.forEachIndexed { n, (after, register) ->
                    val mark = patched[after + n]
                    assertEquals("$name: the mark after the constructor at ${after - 1}",
                        "${pile.type}->$HEADER_FACES_MARK(${pile.type})V",
                        ((mark as ReferenceInstruction).reference as MethodReference).toString())
                    assertEquals("$name: handed the new pile", listOf(register), mark.callRegisters())
                }
                val marks = faces.constructions.mapIndexed { n, (after, _) -> after + n }.toSet()
                assertEquals("$name: the rest of the render is Facebook's", code.map { it.opcode },
                    patched.filterIndexed { index, _ -> index !in marks }.map { it.opcode })

                val patchedPile = context.mutableClassDefBy(pile.type)
                assertTrue("$name: ${pile.type} has no $HEADER_FACES_FLAG",
                    patchedPile.instanceFields.any { it.name == HEADER_FACES_FLAG && it.type == "Z" })
                val markCode = patchedPile.methods.single { it.name == HEADER_FACES_MARK }.implementation!!.instructions.toList()
                assertEquals("$name: the mark sets the flag", listOf(Opcode.CONST_4, Opcode.IPUT_BOOLEAN, Opcode.RETURN_VOID),
                    markCode.map { it.opcode })
                assertEquals("$name: on the pile", "${pile.type}->$HEADER_FACES_FLAG:Z",
                    ((markCode[1] as ReferenceInstruction).reference as FieldReference).toString())

                // The pile's draw asks the post switch while the flag is set, and goes on to Facebook's draw otherwise.
                val drawBefore = pile.method("draw").implementation!!.instructions.toList()
                val draw = patchedPile.methods.single { isDrawMethod(it, "draw") }.implementation!!.instructions.toList()
                assertEquals("$name: draw: six instructions added", drawBefore.size + 6, draw.size)
                assertEquals("$name: draw: reads the flag, asks the extension, returns early",
                    listOf(Opcode.IGET_BOOLEAN, Opcode.IF_EQZ, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID),
                    draw.take(6).map { it.opcode })
                assertEquals("$name: draw: the flag read", "${pile.type}->$HEADER_FACES_FLAG:Z",
                    ((draw[0] as ReferenceInstruction).reference as FieldReference).toString())
                assertEquals("$name: draw: of the pile itself", pile.method("draw").implementation!!.registerCount - 2,
                    (draw[0] as TwoRegisterInstruction).registerB)
                assertEquals("$name: draw: the post switch is asked", HIDE_REACTION_PREVIEW,
                    ((draw[2] as ReferenceInstruction).reference as MethodReference).toString())
                for (gate in listOf(1, 4)) {
                    assertEquals("$name: draw: a no at $gate goes to Facebook's first instruction", 6,
                        (draw[gate] as BuilderOffsetInstruction).target.location.index)
                }
                assertEquals("$name: draw: the rest is Facebook's", drawBefore.map { it.opcode }, draw.drop(6).map { it.opcode })
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    @Test
    fun `each declared build's side column reaction count goes through the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, SIDE_COLUMN_LIKE)
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                val builders = holders.flatMap { methodsHolding(it, SIDE_COLUMN_LIKE) }
                val reads = builders.flatMap(::sideColumnCountReads)
                val loaded = FixtureDex.classes(bundle, reads.map { it.definingClass }.toSet())
                fun resolve(read: MethodReference) =
                    loaded[read.definingClass]?.methods?.firstOrNull { MethodUtil.methodSignaturesMatch(it, read) }
                val readers = reads.distinctBy { it.toString() }.filter { resolve(it)?.let(::isSideColumnCountReader) == true }
                assertEquals("$name: reaction count readers before $SIDE_COLUMN_LIKE (of ${reads.size} reads)", 1, readers.size)
                val reader = resolve(readers.single())!!
                val readerKey = readers.single().toString()

                // Probed on 591 and 589 (2026-12-29): the side column's builder (591 LX/0A8S;->A07) names its
                // component for Reels, and reads the Like count from the reader right before the literal.
                assertTrue("$name: the reader doesn't feed the side column's builder", builders.any { builder ->
                    holdsString(builder, "FbShortsSideBarComponent") && sideColumnCountReads(builder).any { it.toString() == readerKey }
                })
                // Negative control: the comment count the builders read from the reader's class reads another field.
                val others = builders.flatMap { builder ->
                    builder.implementation!!.instructions.mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
                }.filter { it.definingClass == reader.definingClass && it.returnType == "I" && !MethodUtil.methodSignaturesMatch(it, reader) }
                    .mapNotNull(::resolve)
                assertTrue("$name: no other count read from ${reader.definingClass} was refused, so the reader check proves nothing",
                    others.isNotEmpty() && others.none(::isSideColumnCountReader))

                val code = reader.implementation!!.instructions.toList()
                val returns = code.indices.filter { code[it].opcode == Opcode.RETURN }
                assertTrue("$name: ${reader.definingClass}->${reader.name} never returns an int", returns.isNotEmpty())
                // Read before the patch: the patched method's branch targets are live.
                val flow = ControlFlow.of(reader)
                val jumps = returns.associateWith { ret -> code.indices.filter { it != ret - 1 && ret in flow.normal[it] } }
                assertTrue("$name: nothing branches onto a return, so the landing check proves nothing", jumps.values.any { it.isNotEmpty() })

                val owner = loaded.getValue(reader.definingClass)
                val context = PatchContexts.of((holders + owner).distinctBy { it.type })
                hideSideColumnReactionCount()
                val patched = context.mutableClassDefBy(owner.type).methods.single {
                    MethodUtil.methodSignaturesMatch(it, reader)
                }.implementation!!.instructions.toList()
                assertEquals("$name: two instructions added for each return", code.size + 2 * returns.size, patched.size)
                fun moved(index: Int) = index + 2 * returns.count { it < index }
                val added = mutableSetOf<Int>()
                for (ret in returns) {
                    val at = moved(ret)
                    val count = (code[ret] as OneRegisterInstruction).registerA
                    assertEquals("$name: the extension is asked before the return at $ret", SIDE_COLUMN_REACTION_COUNT,
                        ((patched[at] as ReferenceInstruction).reference as MethodReference).toString())
                    assertEquals("$name: with the count and nothing else", listOf(count), patched[at].callRegisters())
                    assertEquals("$name: its answer is kept", Opcode.MOVE_RESULT, patched[at + 1].opcode)
                    assertEquals("$name: in the count's register", count, (patched[at + 1] as OneRegisterInstruction).registerA)
                    assertEquals("$name: and returned", count, (patched[at + 2] as OneRegisterInstruction).registerA)
                    for (jump in jumps.getValue(ret)) {
                        assertEquals("$name: the branch at $jump lands on the extension's question", at,
                            (patched[moved(jump)] as BuilderOffsetInstruction).target.location.index)
                    }
                    added += listOf(at, at + 1)
                }
                assertEquals("$name: the rest is Facebook's", code.map { it.opcode },
                    patched.filterIndexed { index, _ -> index !in added }.map { it.opcode })
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    @Test
    fun `the extension has the side column count hook`() {
        val type = SIDE_COLUMN_REACTION_COUNT.substringBefore("->")
        val hook = ExtensionDex.classDef(type).methods.singleOrNull {
            "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == SIDE_COLUMN_REACTION_COUNT
        }
        assertNotNull("the extension has no $SIDE_COLUMN_REACTION_COUNT", hook)
        assertTrue("$SIDE_COLUMN_REACTION_COUNT isn't static", AccessFlags.STATIC.isSet(hook!!.accessFlags))
    }

    @Test
    fun `each declared build's FDS bling bar count goes through the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, FDS_BLING_BAR)
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                val renders = holders.flatMap { methodsHolding(it, FDS_BLING_BAR) }
                assertEquals("$name: methods naming $FDS_BLING_BAR", 1, renders.size)
                val render = renders.single()
                val code = render.implementation!!.instructions.toList()

                // Probed on 589 (2026-12-06): LX/04tu;->invoke builds the count element LX/04u3; once per layout.
                val calls = blingBarCountCalls(render)
                assertEquals("$name: reaction count elements found", 2, calls.size)
                // Negative control: the comment, share and view counts are built by other ranged constructors.
                val others = code.indices.filter { index ->
                    index !in calls && code[index].opcode == Opcode.INVOKE_DIRECT_RANGE &&
                        ((code[index] as ReferenceInstruction).reference as MethodReference).name == "<init>"
                }
                assertTrue("$name: no other constructor was rejected, so the shape check proves nothing", others.isNotEmpty())
                val flow = ControlFlow.of(render)
                val texts = calls.map { call ->
                    val init = (code[call] as ReferenceInstruction).reference as MethodReference
                    assertEquals("$name: the count's text at $call", "Ljava/lang/String;", init.parameterTypes[2].toString())
                    val into = code.indices.filter { call in flow.normal[it] || call in flow.exceptional[it] }
                    assertEquals("$name: only the instruction before leads into the element at $call", listOf(call - 1), into)
                    code[call].callRegisters()[3]
                }

                val owner = FixtureDex.classes(bundle, setOf(render.definingClass)).getValue(render.definingClass)
                val context = PatchContexts.of(listOf(owner))
                hideBlingBarCount()
                val patched = context.mutableClassDefBy(owner.type).methods.single {
                    it.name == render.name && it.parameterTypes == render.parameterTypes
                }.implementation!!.instructions.toList()
                assertEquals("$name: two instructions added for each", code.size + 2 * calls.size, patched.size)
                val added = mutableSetOf<Int>()
                calls.forEachIndexed { n, call ->
                    val at = call + 2 * n
                    val asks = patched[at]
                    assertEquals("$name: the extension is asked at $call", BLING_BAR_COUNT,
                        ((asks as ReferenceInstruction).reference as MethodReference).toString())
                    assertEquals("$name: with the text and nothing else", listOf(texts[n]), asks.callRegisters())
                    assertEquals("$name: its answer is kept", Opcode.MOVE_RESULT_OBJECT, patched[at + 1].opcode)
                    assertEquals("$name: in the text's register", texts[n], (patched[at + 1] as OneRegisterInstruction).registerA)
                    assertEquals("$name: the element follows with the same registers", code[call].callRegisters(),
                        patched[at + 2].callRegisters())
                    added += listOf(at, at + 1)
                }
                // The patcher widens a goto the four added instructions push out of its reach (a goto/16 on
                // 589); it still lands where it did.
                val shape = { op: Opcode -> if (op == Opcode.GOTO_16 || op == Opcode.GOTO_32) Opcode.GOTO else op }
                assertEquals("$name: the rest is Facebook's", code.map { shape(it.opcode) },
                    patched.filterIndexed { index, _ -> index !in added }.map { shape(it.opcode) })
                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    @Test
    fun `the extension has the bling bar count hook`() {
        val type = BLING_BAR_COUNT.substringBefore("->")
        val hook = ExtensionDex.classDef(type).methods.singleOrNull {
            "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == BLING_BAR_COUNT
        }
        assertNotNull("the extension has no $BLING_BAR_COUNT", hook)
        assertTrue("$BLING_BAR_COUNT isn't static", AccessFlags.STATIC.isSet(hook!!.accessFlags))
    }

    @Test
    fun `the extension has the count hook`() {
        val type = REACTION_COUNT.substringBefore("->")
        val hook = ExtensionDex.classDef(type).methods.singleOrNull {
            "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == REACTION_COUNT
        }
        assertNotNull("the extension has no $REACTION_COUNT", hook)
        assertTrue("$REACTION_COUNT isn't static", AccessFlags.STATIC.isSet(hook!!.accessFlags))
    }

    @Test
    fun `the extension has the comment count hook`() {
        val type = COMMENT_REACTION_COUNT.substringBefore("->")
        val hook = ExtensionDex.classDef(type).methods.singleOrNull {
            "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == COMMENT_REACTION_COUNT
        }
        assertNotNull("the extension has no $COMMENT_REACTION_COUNT", hook)
        assertTrue("$COMMENT_REACTION_COUNT isn't static", AccessFlags.STATIC.isSet(hook!!.accessFlags))
    }

    @Test
    fun `the extension has the hook`() {
        val type = HIDE_REACTION_PREVIEW.substringBefore("->")
        val hooks = ExtensionDex.classDef(type).methods.filter { it.name == "hideReactionPreview" }
        for (wanted in listOf(HIDE_REACTION_PREVIEW, HIDE_FACEPILE, BLING_BAR_SEGMENT)) {
            val hook = (hooks + ExtensionDex.classDef(type).methods.filter { it.name == "blingBarSegment" }).singleOrNull {
                "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == wanted
            }
            assertNotNull("the extension has no $wanted (found ${hooks.map { it.parameterTypes }})", hook)
            assertTrue("$wanted isn't static", AccessFlags.STATIC.isSet(hook!!.accessFlags))
        }
    }
}
