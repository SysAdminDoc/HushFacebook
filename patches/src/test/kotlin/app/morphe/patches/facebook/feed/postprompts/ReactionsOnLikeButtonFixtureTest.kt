/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postprompts

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.BASE_MODEL_WITH_TREE
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.GRAPHQL_STORY
import app.morphe.patches.facebook.feed.loadedClass
import app.morphe.patches.facebook.feed.words.GRAPHQL_FEEDBACK
import app.morphe.patches.facebook.reels.watchhistory.callRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Show reactions on the Like button (#541) on every Facebook build the bundle declares: the Like
 * button's plugin has two look builders, every return of both goes through the helper the patch adds,
 * and the one renderer of a drawable icon sets a faces icon's width again right after its square size.
 * The thumb shown until a row has faces is drawn by the one glyph drawer, in a color read through the
 * one deprecated color of a token for a Context. Reads the fixture bundles from
 * HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ReactionsOnLikeButtonFixtureTest {
    private fun Instruction.methodRef() = (this as? ReferenceInstruction)?.reference as? MethodReference

    /** Builds whose look builders get the face through a plugin static: 589's A00(Context, FbUserSession, LX/02w2;), and 590's. */
    private val faceHelperBuilds = setOf("589.0.0.103.55", "591.1.0.61.56")

    /** Builds whose renderer hands the square size helper a double: 589's LX/03fG;->A0U(LX/01TX;D), and 590's. */
    private val doubleSizeBuilds = setOf("589.0.0.103.55", "591.1.0.61.56")

    private fun Method.smali() = "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"

    private fun ClassDef.same(method: Method) = methods.single { it.smali() == method.smali() }

    @Test
    fun `each declared build's Like button gets the faces`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val classOf = { type: String -> FixtureDex.classes(bundle, setOf(type))[type] }
                val plugin = classOf(LIKE_BUTTON_PLUGIN)
                assertNotNull("$name: no $LIKE_BUTTON_PLUGIN", plugin)
                val found = likeLook(plugin!!, classOf) { fail("$name: $it") }!!
                assertEquals("$name: the plugin's look builders", 2, found.builders.size)
                // Where the builders get the reaction's face: in place, or (589) through the plugin's
                // static taking the reaction (A00(Context, session, reaction)), which calls the getter.
                val faceAt = found.builders.flatMap { builder ->
                    builder.implementation!!.instructions.mapNotNull { it.methodRef() }.filter { it.returnType == DRAWABLE }
                }.map { call -> if ("$call" == "${found.face}") "builder" else call.definingClass }.distinct()
                assertEquals("$name: where the builders get the face",
                    listOf(if (version in faceHelperBuilds) LIKE_BUTTON_PLUGIN else "builder"), faceAt)
                // Negative control: the plugin has other static methods, which the builder check leaves out.
                assertTrue("$name: every static method passed for a builder, so the check proves nothing",
                    plugin.methods.count { AccessFlags.STATIC.isSet(it.accessFlags) } > found.builders.size)

                val field = "${found.drawableIconField.definingClass}->${found.drawableIconField.name}:${found.drawableIconField.type}"
                val renderers = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == found.drawableIcon } }) { method ->
                    method.implementation?.instructions?.any {
                        it.opcode == Opcode.IGET_OBJECT && ((it as ReferenceInstruction).reference as FieldReference).let { ref ->
                            "${ref.definingClass}->${ref.name}:${ref.type}" == field
                        }
                    } == true
                }.distinctBy { it.smali() }
                assertEquals("$name: methods reading the drawable icon's Drawable", 1, renderers.size)
                val renderer = renderers.single()
                val rendererClass = classOf(renderer.definingClass)!!
                // The class of the style helper that sizes the box, which the patch reads too.
                val sizers = mutableListOf<ClassDef>()
                val box = facesBox(rendererClass.same(renderer), { ref ->
                    classOf(ref.definingClass)?.also { sizers += it }?.methods?.firstOrNull { it.smali() == "$ref" }
                }) { fail("$name: $it") }!!

                // The litho footer's own look builder, the one other method that builds a look from a
                // reaction. The Meta AI, comment, share and repost buttons build looks too, with no
                // reaction, so they're the negative control.
                val builderNames = found.builders.map { it.smali() }.toSet()
                val sites = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == found.look.type } }) {
                    isLookSite(found, builderNames, it)
                }.distinctBy { it.smali() }
                assertEquals("$name: methods building the look from a reaction outside the plugin", 1, sites.size)
                val siteClass = classOf(sites.single().definingClass)!!
                val site = siteClass.same(sites.single())
                val built = looksBuilt(found, site) { fail("$name: $it") }!!
                assertTrue("$name: ${site.smali()} builds no look", built.isNotEmpty())

                // The feed's Like item builder, the one caller of the look builders that reads its post
                // out of a parameter. The lambdas that rebuild a look when the viewer reacts read none,
                // so they're the negative control.
                val callers = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == LIKE_BUTTON_PLUGIN } }) { method ->
                    method.definingClass != LIKE_BUTTON_PLUGIN &&
                        method.implementation?.instructions?.any { it.methodRef()?.toString() in builderNames } == true
                }.distinctBy { it.smali() }
                val sources = callers.mapNotNull { storySource(found, it) }
                assertEquals("$name: Like item builders reading their post", 1, sources.size)
                assertTrue("$name: every caller of the look builders reads its post, so the check proves nothing",
                    callers.size > sources.size)
                val source = sources.single()
                val sourceClass = classOf(source.builder.definingClass)!!
                val accessors = faceAccessors(classOf) { fail("$name: $it") }!!
                assertEquals("$name: the edges accessor's list", "Lcom/google/common/collect/ImmutableList;", accessors.edges.returnType)
                // A top reaction edge's reaction, which 591's top reactions loop reads each id from.
                val edgeType = accessors.edges.loadedClass()
                assertNotNull("$name: the edges accessor names no edge class", edgeType)
                val node = accessors.node
                assertNotNull("$name: a top reaction edge has no one node accessor of FeedbackReactionInfo", node)
                assertEquals("$name: the node accessor isn't the edge's own", edgeType, node!!.definingClass)
                val counted = listOf(GRAPHQL_STORY, GRAPHQL_FEEDBACK, accessors.topReactions.returnType, BASE_MODEL_WITH_TREE, edgeType!!)
                    .map { classOf(it)!! } + sourceClass + ExtensionDex.classDef(LIKE_BUTTON_FACES)

                // The thumb glyph the button shows until a row has faces, and what draws it. Facebook has
                // more than one color of a token for a Context, which only the deprecation tells apart,
                // so the others are the negative control.
                val parts = glyphParts(found, renderer, classOf) { fail("$name: $it") }!!
                val token = parts.tokenColor.type
                val default = defaultToken(rendererClass, renderer, token) { fail("$name: $it") }!!
                val tokenColors = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == token } }) { method ->
                    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "I" &&
                        method.parameterTypes.map { it.toString() } == listOf("Landroid/content/Context;", token)
                }.distinctBy { it.smali() }
                val resolvers = tokenColors.filter { isTokenColor(it, token) }
                assertEquals("$name: deprecated colors or theme resolvers of a token for a Context", 1, resolvers.size)
                assertTrue("$name: every color of a token for a Context passed, so the check proves nothing",
                    tokenColors.size > resolvers.size)
                val drawers = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == parts.others.first().type } }) {
                    isGlyphDrawer(it, parts)
                }.distinctBy { it.smali() }
                assertEquals("$name: methods drawing a glyph as a Drawable", 1, drawers.size)
                val drawer = drawers.single()
                val drawerClass = classOf(drawer.definingClass)!!
                assertTrue("$name: ${drawerClass.type} can't be made from nothing", hasPlainInit(drawerClass))
                val sizeClass = classOf(drawer.parameterTypes[2].toString())
                assertTrue("$name: the glyph sizes have no $GLYPH_SIZE", hasGlyphSize(sizeClass))
                val glyphPool = listOfNotNull(parts.glyph, classOf(parts.intColor.definingClass),
                    classOf(parts.tokenColor.definingClass), classOf(token), classOf(resolvers.single().definingClass),
                    drawerClass, sizeClass)

                // Facebook's static Like, whose face a button with no count draws (#541). The initializer
                // sets two other statics, no reaction and an unknown one, which are the negative control.
                val reactionClass = classOf(found.reaction)!!
                val like = likeReaction(reactionClass) { fail("$name: $it") }!!
                val statics = reactionClass.fields.filter { AccessFlags.STATIC.isSet(it.accessFlags) && it.type == found.reaction }
                assertTrue("$name: ${found.reaction} has only its Like, so the check proves nothing", statics.size > 1)

                val pool = (listOfNotNull(plugin, found.look, classOf(found.drawableIcon), rendererClass, siteClass, reactionClass) +
                    sizers + counted + glyphPool).distinctBy { it.type }
                val context = PatchContexts.of(pool)
                reactionsOnLikeButton()

                // The look helper: static, (look, reaction) -> look, asking whether to note the icon first.
                val patchedPlugin = context.mutableClassDefBy(LIKE_BUTTON_PLUGIN)
                val helper = patchedPlugin.methods.singleOrNull { it.name == FACES_HELPER }
                assertNotNull("$name: the plugin has no $FACES_HELPER", helper)
                assertTrue("$name: the look helper isn't static", AccessFlags.STATIC.isSet(helper!!.accessFlags))
                assertEquals("$name: the look helper's shape", facesHelperRef(found), helper.smali())
                val helperCalls = helper.implementation!!.instructions.mapNotNull { it.methodRef()?.toString() }
                assertEquals("$name: the look helper doesn't ask about the switch first", FACES_REMEMBERING, helperCalls.first())
                assertTrue("$name: the look helper never hands the icon over", FACES_REMEMBER in helperCalls)
                assertTrue("$name: the look helper never asks for the reaction's face", found.face.toString() in helperCalls)

                // The finished-look helper: static, (look) -> look, asking the extension for faces.
                val lookHelper = patchedPlugin.methods.singleOrNull { it.name == FACES_LOOK }
                assertNotNull("$name: the plugin has no $FACES_LOOK", lookHelper)
                assertTrue("$name: the finished-look helper isn't static", AccessFlags.STATIC.isSet(lookHelper!!.accessFlags))
                assertEquals("$name: the finished-look helper's shape", facesLookRef(found), lookHelper.smali())
                val lookCode = lookHelper.implementation!!.instructions.toList()
                val lookCalls = lookCode.mapNotNull { it.methodRef()?.toString() }
                assertEquals("$name: the finished-look helper doesn't ask about the Like button's text first (#483)",
                    LIKE_TEXT, lookCalls.first())
                assertEquals("$name: the finished-look helper doesn't ask for faces next", FACES_FOR, lookCalls[1])
                assertTrue("$name: the finished-look helper builds no drawable icon", found.drawableIconInit.toString() in lookCalls)
                val asked = lookCode.indexOfFirst { it.methodRef()?.toString() == LIKE_TEXT }
                val shown = (lookCode[asked + 1] as OneRegisterInstruction).registerA
                assertEquals("$name: the faces aren't asked for with the text the button shows", shown,
                    lookCode.first { it.methodRef()?.toString() == FACES_FOR }.callRegisters()[1])
                val rebuilt = lookCode.filter { it.methodRef()?.toString() == found.lookInit.toString() }
                assertEquals("$name: one look rebuilt for faces and one for a count left out", 2, rebuilt.size)
                for (call in rebuilt) {
                    assertEquals("$name: a rebuilt look doesn't show the extension's text", shown, call.callRegisters().last())
                }

                // Each of the renderer's constructors taking a look swaps it first thing.
                val inits = rendererInits(found, rendererClass)
                assertTrue("$name: ${rendererClass.type} has no constructor taking a look", inits.isNotEmpty())
                for ((init, register) in inits) {
                    val stockInit = init.implementation!!.instructions.toList()
                    val patchedInit = context.mutableClassDefBy(rendererClass.type).same(init).implementation!!.instructions.toList()
                    assertEquals("$name: ${init.smali()}: two instructions added", stockInit.size + 2, patchedInit.size)
                    assertEquals("$name: ${init.smali()}: the look isn't swapped first", lookHelper.smali(),
                        patchedInit[0].methodRef()?.toString())
                    assertEquals("$name: ${init.smali()}: the swap reads another register", register,
                        (patchedInit[0] as RegisterRangeInstruction).startRegister)
                    assertEquals("$name: ${init.smali()}: the swapped look isn't kept", register,
                        (patchedInit[1] as OneRegisterInstruction).registerA)
                    assertEquals("$name: ${init.smali()}: the rest is Facebook's", stockInit.map { it.opcode },
                        patchedInit.drop(2).map { it.opcode })
                }

                // Every return of both builders hands its look to the helper and returns the answer.
                for (builder in found.builders) {
                    val stock = builder.implementation!!.instructions.toList()
                    val patched = patchedPlugin.same(builder).implementation!!.instructions.toList()
                    val returns = stock.count { it.opcode == Opcode.RETURN_OBJECT }
                    assertTrue("$name: ${builder.smali()} returns nothing", returns > 0)
                    assertEquals("$name: ${builder.smali()}: two instructions per return", stock.size + 2 * returns, patched.size)
                    patched.withIndex().filter { it.value.opcode == Opcode.RETURN_OBJECT }.forEach { (index, ret) ->
                        val answer = (ret as OneRegisterInstruction).registerA
                        assertEquals("$name: ${builder.smali()}: a return doesn't go through the helper",
                            helper.smali(), patched[index - 2].methodRef()?.toString())
                        assertEquals("$name: ${builder.smali()}: the helper's answer isn't what's returned",
                            answer, (patched[index - 1] as OneRegisterInstruction).registerA)
                    }
                }

                // The litho footer hands each look it builds to the helper right after the constructor,
                // with the reaction moved into a free register when it arrives past v15.
                val stockSite = site.implementation!!.instructions.toList()
                val patchedSite = context.mutableClassDefBy(site.definingClass).same(site).implementation!!.instructions.toList()
                val calls = patchedSite.indices.filter { patchedSite[it].methodRef()?.toString() == helper.smali() }
                assertEquals("$name: ${site.smali()}: looks handed to the helper", built.size, calls.size)
                for (at in calls) {
                    val init = if (patchedSite[at - 1].opcode == Opcode.MOVE_OBJECT_FROM16) at - 2 else at - 1
                    assertEquals("$name: ${site.smali()}: the helper doesn't follow the look's constructor",
                        found.lookInit.toString(), patchedSite[init].methodRef()?.toString())
                    assertEquals("$name: ${site.smali()}: the helper's answer isn't kept", Opcode.MOVE_RESULT_OBJECT,
                        patchedSite[at + 1].opcode)
                }
                assertEquals("$name: ${site.smali()}: instructions added",
                    stockSite.size + built.sumOf { if (it.held == it.reaction) 2 else 3 }, patchedSite.size)

                // The renderer asks whether the icon is faces right after the square size, and for faces
                // sets the width again with the size helper's own setter.
                val stockRenderer = renderer.implementation!!.instructions.toList()
                val patchedRenderer = context.mutableClassDefBy(renderer.definingClass).same(renderer)
                    .implementation!!.instructions.toList()
                // 589's size helper takes a double, which the hook turns back into the float the extension takes.
                assertEquals("$name: the size helper takes a double", version in doubleSizeBuilds, box.doubleSize)
                val extra = if (box.doubleSize) 1 else 0
                assertEquals("$name: the renderer: instructions added", stockRenderer.size + 7 + extra, patchedRenderer.size)
                assertEquals("$name: the renderer: the size helper's result comes right before the question",
                    Opcode.MOVE_RESULT_OBJECT, patchedRenderer[box.at - 1].opcode)
                assertEquals("$name: the renderer asks whether the icon is faces", FACES_IS,
                    patchedRenderer[box.at].methodRef()?.toString())
                if (box.doubleSize) {
                    val convert = patchedRenderer[box.at + 3]
                    assertEquals("$name: the double size becomes a float", Opcode.DOUBLE_TO_FLOAT, convert.opcode)
                    assertEquals("$name: the float is the size the helper took", listOf(box.spare, box.size),
                        listOf((convert as TwoRegisterInstruction).registerA, convert.registerB))
                }
                val width = patchedRenderer[box.at + 3 + extra]
                assertEquals("$name: the renderer asks for the faces' width", FACES_WIDTH, width.methodRef()?.toString())
                assertEquals("$name: the width asks about the drawable and the float size",
                    listOf(box.drawable, if (box.doubleSize) box.spare else box.size), width.callRegisters())
                assertEquals("$name: the renderer sets the width with the size helper's setter", box.widthSetter.toString(),
                    patchedRenderer[box.at + 5 + extra].methodRef()?.toString())
                assertEquals("$name: the rest of the renderer is Facebook's", stockRenderer.map { it.opcode },
                    patchedRenderer.take(box.at).map { it.opcode } + patchedRenderer.drop(box.at + 7 + extra).map { it.opcode })

                // The Like item builder hands the extension its post first thing, read from the holder's
                // field into v0, and clears it before every return.
                // The nop that aligns the builder's switch payload comes and goes with the code before
                // it, so neither side counts it.
                val exits = setOf(Opcode.RETURN_VOID, Opcode.RETURN, Opcode.RETURN_WIDE, Opcode.RETURN_OBJECT)
                val stockBuilder = sourceClass.same(source.builder).implementation!!.instructions.filter { it.opcode != Opcode.NOP }
                val patchedBuilder = context.mutableClassDefBy(sourceClass.type).same(source.builder)
                    .implementation!!.instructions.filter { it.opcode != Opcode.NOP }
                val returns = stockBuilder.count { it.opcode in exits }
                assertEquals("$name: the Like item builder: four instructions and one per return added",
                    stockBuilder.size + 4 + returns, patchedBuilder.size)
                assertEquals("$name: the Like item builder doesn't read its holder first", source.holder,
                    (patchedBuilder[0] as TwoRegisterInstruction).registerB)
                assertEquals("$name: the Like item builder reads the post into another register", 0,
                    (patchedBuilder[0] as OneRegisterInstruction).registerA)
                assertEquals("$name: the Like item builder reads another field", "${source.story}",
                    "${(patchedBuilder[2] as ReferenceInstruction).reference}")
                assertEquals("$name: the Like item builder doesn't hand its post over", FACES_STORY,
                    patchedBuilder[3].methodRef()?.toString())
                patchedBuilder.withIndex().filter { it.value.opcode in exits }.forEach { (index, _) ->
                    assertEquals("$name: a return of the Like item builder keeps the post's count", FACES_CLEAR,
                        patchedBuilder[index - 1].methodRef()?.toString())
                }
                assertEquals("$name: the rest of the Like item builder is Facebook's", stockBuilder.map { it.opcode },
                    patchedBuilder.drop(4).filter { it.methodRef()?.toString() != FACES_CLEAR }.map { it.opcode })

                // The extension's five stubs call the accessors the post's faces are counted through.
                val faces = context.mutableClassDefBy(LIKE_BUTTON_FACES)
                for ((stub, accessor) in listOf(FACES_FEEDBACK_STUB to accessors.feedback,
                    FACES_TOP_STUB to accessors.topReactions, FACES_EDGES_STUB to accessors.edges,
                    FACES_REACTORS_STUB to accessors.reactors, FACES_NODE_STUB to node)) {
                    val code = faces.methods.single { it.name == stub }.implementation!!.instructions.toList()
                    assertEquals("$name: $stub doesn't call its accessor", accessor.smali(), code[1].methodRef()?.toString())
                }

                // The glyph helper draws a glyph with the drawer at the button's size, in a color it
                // reads through the deprecated color of a token, and the extension's stub calls it.
                val glyphHelper = patchedPlugin.methods.singleOrNull { it.name == GLYPH_HELPER }
                assertNotNull("$name: the plugin has no $GLYPH_HELPER", glyphHelper)
                assertTrue("$name: the glyph helper isn't static", AccessFlags.STATIC.isSet(glyphHelper!!.accessFlags))
                assertEquals("$name: the glyph helper's shape", glyphHelperRef(), glyphHelper.smali())
                val glyphCode = glyphHelper.implementation!!.instructions.toList()
                assertEquals("$name: the glyph helper's calls", listOf(resolvers.single().smali(),
                    "Ljava/lang/Enum;->valueOf(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/Enum;",
                    "${drawer.definingClass}-><init>()V", drawer.smali()), glyphCode.mapNotNull { it.methodRef()?.toString() })
                assertTrue("$name: the glyph helper has no color to fall back on", glyphCode.any {
                    it.opcode == Opcode.SGET_OBJECT && "${(it as ReferenceInstruction).reference}" == "$default"
                })
                val glyphStub = faces.methods.single { it.smali() == FACES_GLYPH }.implementation!!.instructions.toList()
                assertEquals("$name: the extension's glyph stub doesn't call the helper", glyphHelperRef(),
                    glyphStub[0].methodRef()?.toString())

                // The extension's Like face stub asks Facebook's static Like for its face (#541).
                val likeStub = faces.methods.single { it.smali() == FACES_LIKE }.implementation!!.instructions.toList()
                assertEquals("$name: the Like face stub doesn't read Facebook's Like", Opcode.SGET_OBJECT to "$like",
                    likeStub[0].opcode to "${(likeStub[0] as? ReferenceInstruction)?.reference}")
                assertEquals("$name: the Like face stub doesn't ask Like for its face", found.face.toString(),
                    likeStub[1].methodRef()?.toString())
                assertEquals("$name: the Like face stub doesn't return the face", listOf(Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT),
                    likeStub.subList(2, 4).map { it.opcode })

                checked += version
                abis += name.substringAfter("-$version-").substringBefore(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("an ABI went unchecked", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }

    @Test
    fun `the extension has the hooks`() {
        val type = LIKE_BUTTON_FACES
        val methods = ExtensionDex.classDef(type).methods
        for (wanted in listOf(FACES_REMEMBERING, FACES_REMEMBER, FACES_FOR, LIKE_TEXT, FACES_IS, FACES_WIDTH, FACES_STORY, FACES_CLEAR, FACES_GLYPH, FACES_LIKE)) {
            val hook = methods.singleOrNull { it.smali() == wanted }
            assertNotNull("the extension has no $wanted", hook)
            assertTrue("$wanted isn't public and static", AccessFlags.STATIC.isSet(hook!!.accessFlags) &&
                AccessFlags.PUBLIC.isSet(hook.accessFlags))
        }
    }
}
