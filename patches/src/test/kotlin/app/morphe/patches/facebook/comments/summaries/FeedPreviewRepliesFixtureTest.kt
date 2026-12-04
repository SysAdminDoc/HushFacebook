/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.summaries

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.shared.compat.AppCompatibilities
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.util.MethodUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hide Meta AI comment summaries' reply under a feed comment preview (#460) on every declared build: one component names
 * itself [FEED_PREVIEW_COMMENT] as it's built, its render asks once whether the comment's relevant
 * replies list is empty, an empty answer takes the same branch as a comment with no relevant
 * replies at all, and after the patch the extension is handed that answer right where it lands.
 * Read from 588 (2026-12-02): the component is `LX/05GX;`, the render `A1B`, the answer v0 at 30.
 * 588's Android 9 storeless build reads the replies in a helper only its component calls
 * (`LX/05MK;->A01` under `LX/05MI;->A1A`). None of those is used here.
 */
class FeedPreviewRepliesFixtureTest {
    private val versions = AppCompatibilities.facebook().single().targets.mapNotNull { it.version }.toSet()

    private fun MethodReference.smali() = "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"

    private fun calls(instruction: Instruction): MethodReference? =
        (instruction as? ReferenceInstruction)?.reference as? MethodReference

    private fun registersOf(instruction: Instruction): List<Int> = when (instruction) {
        is FiveRegisterInstruction -> listOf(
            instruction.registerC, instruction.registerD, instruction.registerE, instruction.registerF, instruction.registerG,
        ).take(instruction.registerCount)
        is RegisterRangeInstruction -> (instruction.startRegister until instruction.startRegister + instruction.registerCount).toList()
        else -> emptyList()
    }

    /** Plain and wide gotos read as one, since an insert may widen one. */
    private fun kind(opcode: Opcode) = when (opcode) {
        Opcode.GOTO_16, Opcode.GOTO_32 -> Opcode.GOTO
        else -> opcode
    }

    private fun Method.sameAs(other: Method) = name == other.name && returnType == other.returnType &&
        parameterTypes.map { it.toString() } == other.parameterTypes.map { it.toString() }

    /** [holder] with [render]'s move-result at [at] swapped for a nop, so isEmpty's answer goes nowhere. */
    private fun withoutTheAnswer(holder: ClassDef, render: Method, at: Int): ClassDef {
        val methods = holder.methods.map { method ->
            if (!method.sameAs(render)) return@map method
            val code = method.implementation!!.instructions.toMutableList()
            code[at] = ImmutableInstruction10x(Opcode.NOP)
            ImmutableMethod(
                method.definingClass, method.name, method.parameters, method.returnType, method.accessFlags,
                method.annotations, method.hiddenApiRestrictions,
                ImmutableMethodImplementation(method.implementation!!.registerCount, code,
                    method.implementation!!.tryBlocks, method.implementation!!.debugItems),
            )
        }
        return ImmutableClassDef(
            holder.type, holder.accessFlags, holder.superclass, holder.interfaces, holder.sourceFile,
            holder.annotations, holder.fields, methods,
        )
    }

    /** Every app class [preview]'s own code calls into, by type. */
    private fun calledTypes(preview: ClassDef): Set<String> = preview.methods.asSequence()
        .flatMap { it.implementation?.instructions?.asSequence() ?: emptySequence() }
        .mapNotNull(::calls).map { it.definingClass }.filter { it != preview.type }.toSet()

    @Test
    fun `each declared build's feed preview comment asks the extension about its reply`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val previews = FixtureDex.classesHolding(bundle, FEED_PREVIEW_COMMENT)
                    .filterNot { it.type.startsWith("Lapp/morphe/") }.distinctBy { it.type }.filter(::isFeedPreviewComment)
                assertEquals("$name: components naming themselves $FEED_PREVIEW_COMMENT as they're built", 1, previews.size)
                val preview = previews.single()
                val near = FixtureDex.classes(bundle, calledTypes(preview))
                val sites = previewReplySites(preview) { near[it] }
                assertEquals("$name: checks of a comment's relevant replies in or under ${preview.type}", 1, sites.size)
                val (render, at) = sites.single()
                val holder = if (render.definingClass == preview.type) preview else near.getValue(render.definingClass)
                if (holder !== preview) {
                    // A helper only the preview comment calls, or the hook would reach whatever else calls it.
                    val callers = FixtureDex.methodsWhere(bundle, { dex ->
                        dex.methodSection.any { it.definingClass == render.definingClass && it.name == render.name }
                    }) { method ->
                        method.implementation?.instructions?.any { instruction ->
                            calls(instruction)?.let { it.definingClass == render.definingClass && MethodUtil.methodSignaturesMatch(it, render) } == true
                        } == true
                    }
                    assertEquals("$name: ${render.definingClass}->${render.name} has callers besides ${preview.type}",
                        setOf(preview.type), callers.map { it.definingClass }.toSet())
                }
                val world = (listOf(preview) + near.values).distinctBy { it.type }
                val stock = render.implementation!!.instructions.toList()

                // The shape read on 588: isEmpty() on the nodes list, its answer, then a branch on it.
                val asked = calls(stock[at - 1])!!
                assertEquals("$name: the answer comes from something else", "isEmpty", asked.name)
                assertEquals("$name: the answer isn't a boolean", "Z", asked.returnType)
                val answer = (stock[at] as OneRegisterInstruction).registerA
                assertEquals("$name: the answer isn't branched on next", Opcode.IF_NEZ, stock[at + 1].opcode)
                assertEquals("$name: the branch reads another register", answer, (stock[at + 1] as OneRegisterInstruction).registerA)
                // The model is null-checked right after it's read; that check skips to the no-reply branch.
                val model = stock.withIndex().single { (index, instruction) ->
                    calls(instruction)?.name == "getCachedModel" && index < at
                }.index
                assertEquals("$name: the model isn't kept", Opcode.MOVE_RESULT_OBJECT, stock[model + 1].opcode)
                assertEquals("$name: the model isn't null-checked", Opcode.IF_EQZ, stock[model + 2].opcode)
                val list = stock.withIndex().single { (index, instruction) ->
                    calls(instruction)?.name == "getCachedModelList" && index in model until at
                }.index
                assertEquals("$name: the list isn't read from the model", (stock[model + 1] as OneRegisterInstruction).registerA,
                    registersOf(stock[list]).first())

                // Negative control: with the answer moved nowhere the check isn't found, and the patch leaves the render alone.
                val bare = withoutTheAnswer(holder, render, at)
                val bareWorld = world.map { if (it.type == holder.type) bare else it }
                val bareByType = bareWorld.associateBy { it.type }
                assertTrue("$name: a check found with no answer",
                    previewReplySites(bareByType.getValue(preview.type)) { bareByType[it] }.isEmpty())
                val untouched = PatchContexts.of(bareWorld)
                untouched.hideFeedPreviewReplies("test")
                assertEquals("$name: the patch changed a render it couldn't read",
                    bare.methods.single { it.sameAs(render) }.implementation!!.instructions.map { it.opcode },
                    untouched.mutableClassDefBy(holder.type).methods.single { it.sameAs(render) }
                        .implementation!!.instructions.map { it.opcode })

                val context = PatchContexts.of(world)
                context.hideFeedPreviewReplies("test")
                val patched = context.mutableClassDefBy(holder.type).methods.single { it.sameAs(render) }
                    .implementation!!.instructions.toList()
                assertEquals("$name: the hook's two instructions", stock.size + 2, patched.size)
                assertEquals("$name: the answer moved", Opcode.MOVE_RESULT, patched[at].opcode)
                val call = patched[at + 1]
                assertTrue("$name: the hook isn't a static call", call.opcode == Opcode.INVOKE_STATIC || call.opcode == Opcode.INVOKE_STATIC_RANGE)
                assertEquals("$name: the hook calls something else", HIDES_PREVIEW_REPLY, calls(call)!!.smali())
                assertEquals("$name: the hook hands over something besides the answer", listOf(answer), registersOf(call))
                assertEquals("$name: the extension's answer isn't taken", Opcode.MOVE_RESULT, patched[at + 2].opcode)
                assertEquals("$name: the extension's answer lands elsewhere", answer, (patched[at + 2] as OneRegisterInstruction).registerA)
                assertEquals("$name: the branch moved", Opcode.IF_NEZ, patched[at + 3].opcode)
                assertEquals("$name: the branch reads another register", answer, (patched[at + 3] as OneRegisterInstruction).registerA)
                // A yes takes Facebook's own no-reply branch: where a comment with no relevant replies model goes.
                val noReply = (patched[model + 2] as BuilderOffsetInstruction).target.location.index
                assertEquals("$name: the branch goes somewhere besides the no-reply branch", noReply,
                    (patched[at + 3] as BuilderOffsetInstruction).target.location.index)
                val past = patched.withIndex().filter { (_, instruction) ->
                    (instruction as? BuilderOffsetInstruction)?.target?.location?.index in (at + 1)..(at + 3)
                }
                assertTrue("$name: a branch goes past the hook: ${past.map { it.index }}", past.isEmpty())
                assertEquals("$name: the rest of the render is Facebook's", stock.map { kind(it.opcode) },
                    patched.filterIndexed { index, _ -> index != at + 1 && index != at + 2 }.map { kind(it.opcode) })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        val hook = ExtensionDex.classDef(META_AI_SUMMARIES).methods.singleOrNull {
            "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == HIDES_PREVIEW_REPLY
        }
        assertTrue("the extension has no static $HIDES_PREVIEW_REPLY", hook != null && AccessFlags.STATIC.isSet(hook.accessFlags))
    }
}
