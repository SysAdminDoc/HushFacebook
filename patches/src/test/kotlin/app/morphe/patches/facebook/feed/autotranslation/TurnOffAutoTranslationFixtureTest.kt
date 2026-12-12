/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.autotranslation

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.patches.facebook.search.branchTarget
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Turn off auto-translation's anchors on every Facebook build the bundle declares: one
 * GraphQLTranslatabilityType enum, one model getter of it reading translation_type, and in the reels
 * footer that records its caption translation request, two reads of the caption's flag, one of them
 * in that method, and in the comment body two reads of the comment's translation type. Then the patch
 * on those classes: the getter's answer goes through the extension and is cast back to the enum before
 * it returns, each flag read's answer goes through the extension before anything reads it, and each
 * comment type read's answer goes through it and is cast back, each as a range call over the one
 * register. The comment body's See translation handler, built once in its render with the click id
 * its event method checks, goes to the body's added link helper right after it lands, and the body
 * gains that helper and the tap helper that reads the comment's state and dispatches the click.
 * And the two Reels queries naming skip_ucs_caption_translation reach GraphQlQueryParamSet's setter
 * of a named Boolean, straight or through a setter that hands it on, and that setter's name and
 * value go to the extension first (#579). Reads the fixture bundles from
 * HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class TurnOffAutoTranslationFixtureTest {
    /** Whether a build's comment body takes one more step out of the state getter's answer before its lazy updates. */
    private val unwrapsState = mapOf("589.0.0.103.55" to true, "590.1.0.55.111" to true)

    /**
     * Whether a build's link builder keeps the click id itself in a class no anchor holds, handing it on
     * from a static of its own class. 590's builder keeps it too, but as a static of the comment body.
     */
    private val keepsClickId = mapOf("589.0.0.103.55" to true, "590.1.0.55.111" to false)

    private companion object {
        /** The Reels queries' variable that keeps the server from translating a reel's caption (#579), as 588 names it. */
        const val SKIP_CAPTION_TRANSLATION = "skip_ucs_caption_translation"
        const val QUERY_HOOK =
            "Lapp/morphe/extension/facebook/feed/AutoTranslation;->queryFlag(Ljava/lang/String;Ljava/lang/Boolean;)Ljava/lang/Boolean;"
    }

    private class Anchors(
        val enumClass: ClassDef,
        val models: List<ClassDef>,
        val footer: ClassDef,
        /** The classes of the static methods the footer's methods hand their work to (585 Android 9: its render's). */
        val outlined: Collection<ClassDef>,
        val commentEnum: ClassDef,
        val commentBodies: List<ClassDef>,
        /**
         * #579: the Reels query classes that name the caption translation variable, the query variables'
         * setter of a named Boolean they reach, and the classes of every such setter they call.
         */
        val queryHolders: List<ClassDef>,
        val querySetter: MethodReference,
        val setterClasses: Collection<ClassDef>,
    )

    /** The instance calls in [methods] that take a name and a Boolean and return nothing. */
    private fun namedBooleanCalls(methods: List<Method>): List<MethodReference> = methods
        .flatMap { it.implementation?.instructions?.toList().orEmpty() }
        .filter { it.opcode == Opcode.INVOKE_VIRTUAL || it.opcode == Opcode.INVOKE_VIRTUAL_RANGE }
        .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
        .filter { it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;", "Ljava/lang/Boolean;") }
        .distinctBy { it.toString() }

    private fun anchors(bundle: java.io.File): Anchors {
        val name = bundle.name
        val enums = FixtureDex.classesHolding(bundle, AUTO_TRANSLATION)
            .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.filter(::isTranslatabilityEnum)
        assertEquals("$name: GraphQLTranslatabilityType enums", 1, enums.size)
        val enumType = enums.single().type
        val models = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            for (classDef in dex.classes) {
                if (classDef.superclass == BASE_MODEL && classDef.methods.any { isTranslationTypeGetter(it, enumType) }) {
                    models += ImmutableClassDef.of(classDef)
                }
            }
        }
        val footers = FixtureDex.classesHolding(bundle, CAPTION_TRIGGER).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        assertEquals("$name: classes loading \"$CAPTION_TRIGGER\"", 1, footers.size)
        val commentEnums = FixtureDex.classesHolding(bundle, MACHINE_TRANSLATION)
            .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.filter(::isCommentTranslationEnum)
        assertEquals("$name: comment translation type enums", 1, commentEnums.size)
        val bodies = FixtureDex.classesHolding(bundle, COMMENT_TOGGLE).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        assertTrue("$name: no class loads \"$COMMENT_TOGGLE\"", bodies.isNotEmpty())
        val outlined = FixtureDex.classes(bundle, footers.single().methods.flatMap(::handedTo).toSet()).values
        val queryHolders = FixtureDex.classesHolding(bundle, SKIP_CAPTION_TRANSLATION).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        // 588: the Reels tab's query (VideoHomeQuery$ReelsTabQueryString) and the one for reels opened elsewhere.
        assertEquals("$name: classes naming $SKIP_CAPTION_TRANSLATION", 2, queryHolders.size)
        val calls = namedBooleanCalls(queryHolders.flatMap { it.methods }.filter { holdsString(it, SKIP_CAPTION_TRANSLATION) })
        // 588: the param set's own setter, called straight by one query, and the other query builder's, which hands it on.
        // 590: both queries call the builder's (LX/0UNm;->A09), so the param set's comes one step down.
        val paramSet = "Lcom/facebook/graphql/query/GraphQlQueryParamSet;"
        val handedOn = FixtureDex.classes(bundle, calls.map { it.definingClass }.toSet() - paramSet).values
        val onParamSet = (calls.filter { it.definingClass == paramSet } + namedBooleanCalls(handedOn.flatMap { it.methods }.filter { method ->
            calls.any { it.definingClass == method.definingClass && it.name == method.name }
        }).filter { it.definingClass == paramSet }).distinctBy { it.toString() }
        assertEquals("$name: GraphQlQueryParamSet setters of a named Boolean the Reels queries reach", 1, onParamSet.size)
        val setter = onParamSet.single()
        val setterTypes = calls.map { it.definingClass }.toSet() + setter.definingClass
        val setterClasses = FixtureDex.classes(bundle, setterTypes).values
        assertEquals("$name: classes of the setters", setterTypes.size, setterClasses.size)
        for (other in calls.filter { it != setter }) {
            val method = setterClasses.single { it.type == other.definingClass }.methods.single {
                it.name == other.name && it.parameterTypes.map(CharSequence::toString) == other.parameterTypes.map(CharSequence::toString)
            }
            assertTrue("$name: $other hands its variable to $setter",
                namedBooleanCalls(listOf(method)).any { it.toString() == setter.toString() })
        }
        return Anchors(enums.single(), models, footers.single(), outlined, commentEnums.single(), bodies, queryHolders, setter, setterClasses)
    }

    /** The classes of the static methods [caller] calls that return what it returns and take its first parameter first. */
    private fun handedTo(caller: Method): List<String> {
        val first = caller.parameterTypes.firstOrNull()?.toString() ?: return emptyList()
        if (caller.returnType == "V") return emptyList()
        return caller.implementation?.instructions?.toList().orEmpty()
            .filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
            .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
            .filter { it.returnType == caller.returnType && it.parameterTypes.firstOrNull()?.toString() == first }
            .map { it.definingClass }
            .filter { it != caller.definingClass }
    }

    private fun rangeCall(instruction: Instruction, target: String, register: Int, where: String) {
        assertEquals("$where: the hook call", Opcode.INVOKE_STATIC_RANGE, instruction.opcode)
        assertEquals("$where: the hook", target, ((instruction as ReferenceInstruction).reference).toString())
        assertEquals("$where: registers handed over", 1, (instruction as RegisterRangeInstruction).registerCount)
        assertEquals("$where: the register handed over", register, instruction.startRegister)
    }

    private fun patched(context: BytecodePatchContext, method: Method): Method =
        context.mutableClassDefBy(method.definingClass).methods.single {
            it.name == method.name && it.returnType == method.returnType &&
                it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
        }

    private fun same(a: Method, b: Method) = a.definingClass == b.definingClass && a.name == b.name &&
        a.returnType == b.returnType && a.parameterTypes.map(CharSequence::toString) == b.parameterTypes.map(CharSequence::toString)

    private fun references(method: Method): List<String> =
        method.implementation!!.instructions.mapNotNull { (it as? ReferenceInstruction)?.reference?.toString() }

    /** The comment body's added helpers: each public, static, one Object in, with the references it must hold. */
    private fun helper(context: BytecodePatchContext, link: CommentTranslationLink, name: String, returns: String, where: String): Method {
        val helpers = context.mutableClassDefBy(link.body).methods.filter { it.name == name }
        assertEquals("$where: $name helpers", 1, helpers.size)
        val helper = helpers.single()
        assertEquals("$where: $name takes one Object", listOf("Ljava/lang/Object;"), helper.parameterTypes.map(CharSequence::toString))
        assertEquals("$where: $name returns", returns, helper.returnType)
        assertTrue("$where: $name is static", AccessFlags.STATIC.isSet(helper.accessFlags))
        assertTrue("$where: $name is public", AccessFlags.PUBLIC.isSet(helper.accessFlags))
        return helper
    }

    @Test
    fun `each declared build has the translation type getter, the reel footer's caption reads, the comment body's type reads and its See translation link`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val anchors = anchors(bundle)
                assertEquals("$name: models with a translation_type getter", 1, anchors.models.size)
                val anchored = anchors.models + anchors.enumClass + anchors.footer + anchors.outlined + anchors.commentEnum +
                    anchors.commentBodies + anchors.queryHolders + anchors.setterClasses + ExtensionDex.classDef(SETTINGS_STATUS)
                // 589's link builder hands the click id on from a static of its own class (LX/07cJ;->A0Q), which
                // no anchor holds: a first look finds that class, and the patch runs with it.
                val idKeeper = PatchContexts.of(anchored).let { look ->
                    val link = look.findCommentTranslationLink(look.findCommentTypeReads().first().method.definingClass) { type ->
                        look.classDefByOrNull(type) ?: FixtureDex.classes(bundle, setOf(type))[type]
                    }
                    val keepsId = link.builder.parameterTypes.lastOrNull()?.toString() != "I"
                    if (keepsId && anchored.none { it.type == link.builder.definingClass }) {
                        FixtureDex.classes(bundle, setOf(link.builder.definingClass)).values.toList()
                    } else {
                        emptyList()
                    }
                }
                assertEquals("$name: a builder that keeps the click id itself", keepsClickId.getValue(version), idKeeper.isNotEmpty())
                val context = PatchContexts.of(anchored + idKeeper)
                val setterMethod = anchors.setterClasses.single { it.type == anchors.querySetter.definingClass }.methods.single {
                    it.name == anchors.querySetter.name && it.returnType == "V" &&
                        it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;", "Ljava/lang/Boolean;")
                }
                val setterBefore = setterMethod.implementation!!.instructions.toList()
                val getter = context.findTranslationTypeGetter()
                val reads = context.findCaptionReads()
                assertEquals("$name: caption reads", 2, reads.size)
                // A read outside the footer sits in a static body one of its methods hands its work to.
                for (read in reads.filter { it.method.definingClass != anchors.footer.type }) {
                    assertTrue("$name: ${read.method} is static", AccessFlags.STATIC.isSet(read.method.accessFlags))
                    assertTrue("$name: ${read.method} is handed the footer's work",
                        anchors.footer.methods.any { read.method.definingClass in handedTo(it) })
                }
                val comments = context.findCommentTypeReads()
                assertEquals("$name: comment translation type reads", 2, comments.size)
                assertEquals("$name: the enum the comment body reads", anchors.commentEnum.type, comments.first().enumType)
                val link = context.findCommentTranslationLink(comments.first().method.definingClass)
                val linkWhere = "$name ${link.body}"
                assertEquals("$linkWhere: the render builds the handler", link.body, link.render.definingClass)
                assertEquals("$linkWhere: the builder returns the handler", link.handler, link.builder.returnType)
                assertEquals("$linkWhere: the handler's scope", link.handler, link.handlerScope.definingClass)
                assertEquals("$linkWhere: the scope's component context", link.handlerScope.type, link.componentContext.definingClass)
                assertEquals("$linkWhere: the state is read from that context",
                    listOf(link.componentContext.type), link.stateOf.parameterTypes.map(CharSequence::toString))
                assertEquals("$linkWhere: lazy updates applied on that context", link.componentContext.type, link.withUpdates.definingClass)
                assertEquals("$linkWhere: a step out of the getter's answer", unwrapsState.getValue(version), link.unwrap != null)
                link.unwrap?.let { unwrap ->
                    assertEquals("$linkWhere: on the getter's answer", link.stateOf.returnType, unwrap.definingClass)
                    assertEquals("$linkWhere: whose answer the lazy updates take", listOf(unwrap.returnType),
                        link.withUpdates.parameterTypes.map(CharSequence::toString))
                }
                assertEquals("$linkWhere: the state's two flags", 2, link.flags.map { it.toString() }.distinct().size)
                assertTrue("$linkWhere: flags on the state", link.flags.all { it.definingClass == link.state && it.type == "Z" })
                assertEquals("$linkWhere: the handler's dispatch", link.handler, link.dispatch.definingClass)
                assertEquals("$linkWhere: the dispatch takes the event", listOf("Ljava/lang/Object;"),
                    link.dispatch.parameterTypes.map(CharSequence::toString))
                val renderBefore = link.render.implementation!!.instructions.toList()
                assertEquals("$linkWhere: the handler lands", Opcode.MOVE_RESULT_OBJECT, renderBefore[link.moveResult].opcode)
                assertEquals("$linkWhere: in its register", link.register, (renderBefore[link.moveResult] as OneRegisterInstruction).registerA)
                assertEquals("$linkWhere: right after the builder", link.builder.toString(),
                    (renderBefore[link.moveResult - 1] as ReferenceInstruction).reference.toString())
                // #638: the See translation wording is picked before the handler is built, and the way past the link
                // comes after it.
                assertTrue("$linkWhere: the wording is picked before the handler", link.pick < link.moveResult - 1)
                assertTrue("$linkWhere: the way past the link comes after the handler", link.none > link.moveResult)
                val ontoPick = renderBefore.indices.filter { branchTarget(renderBefore, it) == link.pick }
                assertTrue("$linkWhere: an if-eqz lands on the wording", ontoPick.any { renderBefore[it].opcode == Opcode.IF_EQZ })
                val getterBefore = getter.method.implementation!!.instructions.toList()
                val readsBefore = reads.associate { it.method to it.method.implementation!!.instructions.toList() }
                val commentsBefore = comments.associate { it.method to it.method.implementation!!.instructions.toList() }

                turnOffAutoTranslationPatch.execute(context)

                val getterCode = patched(context, getter.method).implementation!!.instructions.toList()
                val at = getter.returnIndex
                val where = "$name ${getter.method.definingClass}->${getter.method.name}"
                assertEquals("$where: three instructions in", getterBefore.size + 3, getterCode.size)
                rangeCall(getterCode[at], TRANSLATION_TYPE_HOOK, getter.register, where)
                assertEquals("$where: the answer", Opcode.MOVE_RESULT_OBJECT, getterCode[at + 1].opcode)
                assertEquals("$where: the answer's register", getter.register, (getterCode[at + 1] as OneRegisterInstruction).registerA)
                assertEquals("$where: cast back", Opcode.CHECK_CAST, getterCode[at + 2].opcode)
                assertEquals("$where: cast to the enum", getter.enumType, (getterCode[at + 2] as ReferenceInstruction).reference.toString())
                assertEquals("$where: still returns it", Opcode.RETURN_OBJECT, getterCode[at + 3].opcode)
                assertEquals("$where: returns the answer", getter.register, (getterCode[at + 3] as OneRegisterInstruction).registerA)

                // Two reads in two methods: each method gets one call, right after its read's answer.
                assertEquals("$name: caption reads in different methods", 2, reads.map { it.method }.distinct().size)
                for (read in reads) {
                    val code = patched(context, read.method).implementation!!.instructions.toList()
                    val readWhere = "$name ${read.method.definingClass}->${read.method.name}"
                    assertEquals("$readWhere: two instructions in", readsBefore.getValue(read.method).size + 2, code.size)
                    assertEquals("$readWhere: the flag's answer", Opcode.MOVE_RESULT, code[read.resultIndex].opcode)
                    rangeCall(code[read.resultIndex + 1], CAPTION_HOOK, read.register, readWhere)
                    assertEquals("$readWhere: the hook's answer", Opcode.MOVE_RESULT, code[read.resultIndex + 2].opcode)
                    assertEquals("$readWhere: lands where the flag did", read.register,
                        (code[read.resultIndex + 2] as OneRegisterInstruction).registerA)
                }

                // The comment body's two reads: each answer goes through the extension and is cast back.
                // The render also gets the link call, one instruction, after the read when it comes later, and the
                // hide call (#638), three, at the wording's pick.
                for (read in comments) {
                    val code = patched(context, read.method).implementation!!.instructions.toList()
                    val readWhere = "$name ${read.method.definingClass}->${read.method.name}"
                    val inRender = same(read.method, link.render)
                    val at = read.resultIndex + (if (inRender && read.resultIndex > link.moveResult) 1 else 0) +
                        if (inRender && read.resultIndex >= link.pick) 3 else 0
                    // Counted without nops: an insert can move a switch payload off its alignment, which adds one.
                    assertEquals("$readWhere: instructions in", commentsBefore.getValue(read.method).count { it.opcode != Opcode.NOP } + 3 +
                        if (inRender) 4 else 0, code.count { it.opcode != Opcode.NOP })
                    assertEquals("$readWhere: the type's answer", Opcode.MOVE_RESULT_OBJECT, code[at].opcode)
                    rangeCall(code[at + 1], COMMENT_HOOK, read.register, readWhere)
                    assertEquals("$readWhere: the hook's answer", Opcode.MOVE_RESULT_OBJECT, code[at + 2].opcode)
                    assertEquals("$readWhere: lands where the type did", read.register,
                        (code[at + 2] as OneRegisterInstruction).registerA)
                    assertEquals("$readWhere: cast back", Opcode.CHECK_CAST, code[at + 3].opcode)
                    assertEquals("$readWhere: cast to the enum", read.enumType,
                        (code[at + 3] as ReferenceInstruction).reference.toString())
                }

                // The See translation handler goes to the body's link helper the moment it lands.
                val renderCode = patched(context, link.render).implementation!!.instructions.toList()
                if (comments.none { same(it.method, link.render) }) {
                    assertEquals("$linkWhere: four instructions in the render", renderBefore.count { it.opcode != Opcode.NOP } + 4,
                        renderCode.count { it.opcode != Opcode.NOP })
                }
                val builds = renderCode.indices.filter {
                    (renderCode[it] as? ReferenceInstruction)?.reference?.toString() == link.builder.toString()
                }
                assertEquals("$linkWhere: the handler is built once", 1, builds.size)
                val built = builds.single()
                assertEquals("$linkWhere: the handler still lands", Opcode.MOVE_RESULT_OBJECT, renderCode[built + 1].opcode)
                assertEquals("$linkWhere: in its register", link.register, (renderCode[built + 1] as OneRegisterInstruction).registerA)
                rangeCall(renderCode[built + 2], "${link.body}->$LINK_HELPER(Ljava/lang/Object;)V", link.register, linkWhere)
                assertEquals("$linkWhere: the render goes on as before",
                    renderBefore[link.moveResult + 1].opcode, renderCode[built + 3].opcode)

                // #638: the hide call sits where the See translation wording is picked, and every branch that landed
                // on the pick lands on it. A yes goes on past the link, a no picks the wording as before.
                val gates = renderCode.indices.filter { (renderCode[it] as? ReferenceInstruction)?.reference?.toString() == HIDE_LINK_HOOK }
                assertEquals("$linkWhere: the hide call goes in once", 1, gates.size)
                val gate = gates.single()
                assertTrue("$linkWhere: before the handler is built", gate < built)
                assertEquals("$linkWhere: a static call", Opcode.INVOKE_STATIC, renderCode[gate].opcode)
                assertEquals("$linkWhere: its answer", Opcode.MOVE_RESULT, renderCode[gate + 1].opcode)
                val answer = (renderCode[gate + 1] as OneRegisterInstruction).registerA
                assertEquals("$linkWhere: a yes", Opcode.IF_NEZ, renderCode[gate + 2].opcode)
                assertEquals("$linkWhere: on the answer", answer, (renderCode[gate + 2] as OneRegisterInstruction).registerA)
                fun landing(at: Int) = (renderCode[at] as? BuilderOffsetInstruction)?.target?.location?.index
                fun reference(instruction: Instruction) = (instruction as? ReferenceInstruction)?.reference?.toString()
                val past = landing(gate + 2)!!
                assertTrue("$linkWhere: a yes lands past the handler", past > built)
                assertEquals("$linkWhere: where the render goes on past the link", renderBefore[link.none].opcode, renderCode[past].opcode)
                assertEquals("$linkWhere: the same instruction", reference(renderBefore[link.none]), reference(renderCode[past]))
                assertEquals("$linkWhere: a no picks the wording", renderBefore[link.pick].opcode, renderCode[gate + 3].opcode)
                assertEquals("$linkWhere: the same pick", reference(renderBefore[link.pick]), reference(renderCode[gate + 3]))
                assertEquals("$linkWhere: the branches onto the pick land on the hide call", ontoPick.size,
                    renderCode.indices.count { landing(it) == gate })
                assertEquals("$linkWhere: none skip it", 0, renderCode.indices.count { landing(it) == gate + 3 })

                // The link helper hands the handler and the body's class to the extension.
                val linkHelper = helper(context, link, LINK_HELPER, "V", linkWhere)
                assertEquals("$linkWhere: the link helper's calls", listOf(link.body, LINK_HOOK), references(linkHelper))
                // The tap helper reads the comment's state through the handler, and dispatches the click only when
                // neither flag is set.
                val tapHelper = helper(context, link, TAP_HELPER, "Z", linkWhere)
                val tapRefs = references(tapHelper)
                val wanted = listOf(
                    link.handler, link.handlerScope.toString(), link.componentContext.toString(), link.stateOf.toString(),
                    link.withUpdates.toString(), link.state, link.dispatch.toString(),
                ) + link.flags.map { it.toString() } + listOfNotNull(link.unwrap?.toString())
                for (reference in wanted) assertTrue("$linkWhere: the tap helper holds $reference", reference in tapRefs)
                val tapCode = tapHelper.implementation!!.instructions.toList()
                assertEquals("$linkWhere: both flags read", 2, tapCode.count { it.opcode == Opcode.IGET_BOOLEAN })
                assertEquals("$linkWhere: one click dispatched", 1, tapCode.count {
                    (it as? ReferenceInstruction)?.reference?.toString() == link.dispatch.toString()
                })

                // #579: the setter of the Reels queries' variables hands the name and value to the extension
                // first, and sets the answer.
                val setterWhere = "$name ${anchors.querySetter}"
                val setterCode = patched(context, setterMethod).implementation!!.instructions.toList()
                assertEquals("$setterWhere: two instructions in", setterBefore.size + 2, setterCode.size)
                val thisRegister = setterMethod.implementation!!.registerCount - 3
                assertEquals("$setterWhere: the hook call", Opcode.INVOKE_STATIC_RANGE, setterCode[0].opcode)
                assertEquals("$setterWhere: the hook", QUERY_HOOK, (setterCode[0] as ReferenceInstruction).reference.toString())
                assertEquals("$setterWhere: the name and value handed over", 2, (setterCode[0] as RegisterRangeInstruction).registerCount)
                assertEquals("$setterWhere: from the name's register", thisRegister + 1, (setterCode[0] as RegisterRangeInstruction).startRegister)
                assertEquals("$setterWhere: the answer", Opcode.MOVE_RESULT_OBJECT, setterCode[1].opcode)
                assertEquals("$setterWhere: lands in the value's register", thisRegister + 2, (setterCode[1] as OneRegisterInstruction).registerA)
                assertEquals("$setterWhere: then the setter as before", setterBefore[0].opcode, setterCode[2].opcode)

                val status = context.mutableClassDefBy(SETTINGS_STATUS).methods.single { it.name == "autoTranslation" }
                assertEquals("$name: SettingsStatus.autoTranslation() isn't switched on", 1,
                    (status.implementation!!.instructions.first() as NarrowLiteralInstruction).narrowLiteral)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
