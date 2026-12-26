/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.layout.theme

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.feed.actionrow.actionRow
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.postprompts.FDS_BLING_BAR
import app.morphe.patches.facebook.feed.postprompts.PILLS_BLING_BAR
import app.morphe.patches.facebook.feed.posttext.Place
import app.morphe.patches.facebook.feed.posttext.callsStep
import app.morphe.patches.facebook.feed.posttext.findFeedNamePuts
import app.morphe.patches.facebook.feed.posttext.findPostTextBuilder
import app.morphe.patches.facebook.feed.posttext.findTrayNames
import app.morphe.patches.facebook.feed.posttext.stepText
import app.morphe.patches.facebook.feed.posttext.wholeTextCallers
import app.morphe.patches.facebook.feed.posttext.wholeTextStep
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.extension.registerHoldingThis
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.RegisterLiveness
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import app.morphe.util.namedRegisters
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

private const val PATCH = "Text and splash colors"

internal const val TEXT_COLORS = "Lapp/morphe/extension/facebook/theme/TextColors;"
private const val ANY_EXTENSION = "Lapp/morphe/extension/"
private const val SPANNABLE_TEXT = "Landroid/text/Spannable;"
private const val CHARS = "Ljava/lang/CharSequence;"
private const val LOGO_DRAWABLE = "Landroid/graphics/drawable/Drawable;"
private const val TEXT_PAINT = "Landroid/text/TextPaint;"

internal const val POST_TEXT_COLOR = "$TEXT_COLORS->postText($SPANNABLE_TEXT)$SPANNABLE_TEXT"
internal const val NAME_COLOR = "$TEXT_COLORS->name($CHARS)$CHARS"
internal const val STORY_NAME_COLOR = "$TEXT_COLORS->storyName($CHARS)$CHARS"
internal const val BUTTON_TEXT_COLOR = "$TEXT_COLORS->buttonText(ZLjava/lang/Object;$CHARS)$CHARS"
internal const val COUNT_PAINT = "$TEXT_COLORS->countPaint($TEXT_PAINT)$TEXT_PAINT"
internal const val SPLASH_LOGO = "$TEXT_COLORS->splashLogo($LOGO_DRAWABLE)$LOGO_DRAWABLE"

/** The helpers added to the text builder class, putting a name it holds through the extension. */
internal const val NAME_COLOR_HELPER = "hushfacebookNameColor"
internal const val STORY_NAME_COLOR_HELPER = "hushfacebookStoryNameColor"

/** What the FDS button class gets: a mark for a button under a post, and the helper setting it. */
internal const val UNDER_POST = "hushfacebookUnderPost"
internal const val MARK_UNDER_POST = "hushfacebookMarkUnderPost"

/** The text FDS draws words with (a kept name), and the view drawing the logo Facebook shows as it starts. */
internal const val FDS_TEXT = "Lcom/facebook/fds/text/FDSText;"
internal const val ANIMATED_LOGO_VIEW = "Lcom/facebook/base/init/AnimatedLogoView;"
private const val GET_DRAWABLE = "Landroid/content/Context;->getDrawable(I)$LOGO_DRAWABLE"

private fun refuse(detail: String): Nothing = throw PatchException(detail)

private fun Instruction.methodReference(): MethodReference? = (this as? ReferenceInstruction)?.reference as? MethodReference

private fun Instruction.fieldReference(): FieldReference? = (this as? ReferenceInstruction)?.reference as? FieldReference

private fun Method.body(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

private val objectMoves = setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16)

// ---- post text -------------------------------------------------------------------------------

/**
 * Where the post text color goes into Facebook's post text builder: past each extension hook at its
 * top that takes p1 and gives it back (Translate posts' and Plain post text's), so the text is
 * translated and made plain first and colored last.
 */
internal fun postTextColorAt(builder: Method): Int {
    val code = builder.body()
    var at = 0
    while (at + 1 < code.size) {
        val call = code[at]
        val result = code[at + 1]
        val owner = call.methodReference()?.definingClass ?: break
        if (call.opcode != Opcode.INVOKE_STATIC_RANGE || (call as RegisterRangeInstruction).registerCount != 1 ||
            !owner.startsWith(ANY_EXTENSION) || result.opcode != Opcode.MOVE_RESULT_OBJECT ||
            (result as OneRegisterInstruction).registerA != call.startRegister
        ) break
        at += 2
    }
    return at
}

/**
 * Descriptions (#721): a post's text goes through [POST_TEXT_COLOR] at the top of Facebook's post
 * text builder, and right before each call of the step that builds a post opened to its whole text
 * outside it, the same two places Translate posts and Plain post text take. Runs after them, so it
 * goes after their hooks. Answers how many whole-text calls it hooked.
 */
internal fun hookPostTextColor(): Int {
    val builder = findPostTextBuilder(PATCH)
    val method = mutableClassDefBy(builder.definingClass).findMutableMethodOf(builder)
    method.addInstructions(
        postTextColorAt(method),
        """
            invoke-static/range { p1 .. p1 }, $POST_TEXT_COLOR
            move-result-object p1
        """,
    )
    val step = wholeTextStep(builder) ?: return 0
    return wholeTextCallers(builder, step).sumOf { caller ->
        val mutable = mutableClassDefBy(caller.definingClass).findMutableMethodOf(caller)
        val code = mutable.body()
        var count = 0
        // From the last one up, so each index still holds when its turn comes.
        for ((index, call) in code.withIndex().filter { callsStep(it.value, step) }.reversed()) {
            if (code.getOrNull(index + 1)?.opcode != Opcode.MOVE_RESULT_OBJECT) continue
            val text = stepText(call) ?: continue
            mutable.addInstructionsAtControlFlowLabel(
                index,
                """
                    invoke-static/range { v$text .. v$text }, $POST_TEXT_COLOR
                    move-result-object v$text
                """,
            )
            count++
        }
        count
    }
}

// ---- names -----------------------------------------------------------------------------------

/**
 * Right after each of [places] hands a text builder its text, a helper on the builder's class
 * ([text]'s) puts the text it now holds through [hook] and back. The builder is in the place's register.
 */
internal fun addNameColors(text: FieldReference, places: List<Place>, helper: String, hook: String) {
    if (places.isEmpty()) refuse("no place hands a text builder its name")
    val builderType = text.definingClass
    val owner = mutableClassDefBy(builderType)
    if (owner.methods.none { it.name == helper }) {
        // One local (v0), then the builder.
        owner.methods.add(
            ImmutableMethod(
                builderType, helper, listOf(ImmutableMethodParameter(builderType, null, null)), "V",
                AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null, MutableMethodImplementation(2),
            ).toMutable().apply {
                addInstructions(
                    0,
                    """
                        iget-object v0, p0, $text
                        invoke-static { v0 }, $hook
                        move-result-object v0
                        iput-object v0, p0, $text
                        return-void
                    """,
                )
            },
        )
    }
    places.groupBy { it.method }.forEach { (method, at) ->
        val mutable = mutableClassDefBy(method.definingClass).findMutableMethodOf(method)
        at.sortedByDescending { it.index }.forEach { place ->
            mutable.addInstructions(
                place.index + 1,
                "invoke-static/range { v${place.register} .. v${place.register} }, $builderType->$helper($builderType)V",
            )
        }
    }
}

// ---- buttons and counts under a post ----------------------------------------------------------

/**
 * The FDS button the row under a post draws each item with (591 `LX/03tF;`, 589 `LX/03vW;`): [type],
 * its [textMethod] making the FDS text its words are drawn in (591 `A09`, 589 `A07`), the [calls]
 * there making that text in a color token, and the [renders] making the button from a row item,
 * each with the index of the constructor call.
 */
internal class UfiButtons(val type: String, val textMethod: Method, val calls: List<Int>, val renders: List<Pair<Method, Int>>)

/** Whether [method] makes an FDS text: a private method of its class returning one. */
private fun makesFdsText(method: Method) =
    method.returnType == FDS_TEXT && AccessFlags.PRIVATE.isSet(method.accessFlags) && method.implementation != null

/**
 * The instructions whose writes [register] holds at [index], followed back through object moves:
 * -1 for the method's start.
 */
private fun Method.sources(index: Int, register: Int, depth: Int = 0): List<Int> {
    val code = body()
    return writersReaching(index, register).flatMap { writer ->
        val write = code.getOrNull(writer)
        if (write != null && write.opcode in objectMoves && depth < 8) {
            sources(writer, (write as TwoRegisterInstruction).registerB, depth + 1)
        } else {
            listOf(writer)
        }
    }
}

/**
 * The FDS text constructor calls in [method] whose color comes from a token read from an object's
 * field, one [field] picks every way the token can come. On the button under a post that's the token
 * the button holds (591 `LX/03tG;->A00`), where a pressed reaction's text takes a token constant and
 * a color of its own (`sget-object PRIMARY_TEXT`) and stays as it is.
 */
internal fun tokenTextCalls(method: Method, field: (FieldReference) -> Boolean = { true }): List<Int> {
    val code = method.body()
    return code.indices.filter { index ->
        val call = code[index]
        val reference = call.methodReference()
        if (call.opcode != Opcode.INVOKE_DIRECT_RANGE || reference?.definingClass != FDS_TEXT || reference.name != "<init>") {
            return@filter false
        }
        val types = reference.parameterTypes.map(CharSequence::toString)
        if (types.size < 2 || types.last() != CHARS) return@filter false
        val token = (call as RegisterRangeInstruction).startRegister + 1
        val sources = method.sources(index, token)
        sources.isNotEmpty() && sources.all { at ->
            at >= 0 && code[at].opcode == Opcode.IGET_OBJECT && code[at].fieldReference()?.let(field) == true
        }
    }
}

/**
 * Finds the button under a post. The row under a post ([actionRow]) makes each item from a label and
 * two texts (591 `LX/03sH;`, its texts `LX/03rr;`). The button class is the one holding such a text
 * and making its words' FDS text in one private method, and its renders are the methods outside it
 * that read a row item's field and make the button.
 */
internal fun findUfiButtons(): UfiButtons {
    val row = actionRow()
    val item = row.itemInit.definingClass
    val text = row.textInit.definingClass
    val buttons = mutableListOf<ClassDef>()
    classDefForEachReferencing(types = listOf(FDS_TEXT, text)) { classDef ->
        if (classDef.type.startsWith(ANY_EXTENSION)) return@classDefForEachReferencing
        if (classDef.instanceFields.any { it.type == text } && classDef.methods.count(::makesFdsText) == 1) buttons += classDef
    }
    val button = buttons.singleOrNull() ?: refuse("expected one FDS button holding a $text, found ${buttons.size}")
    val textMethod = button.methods.single(::makesFdsText)
    val calls = tokenTextCalls(textMethod)
    if (calls.isEmpty()) refuse("${button.type}->${textMethod.name} makes no FDS text in a token it holds")

    val renders = mutableListOf<Pair<Method, Int>>()
    classDefForEachReferencing(types = listOf(button.type, item)) { classDef ->
        if (classDef.type == button.type || classDef.type.startsWith(ANY_EXTENSION)) return@classDefForEachReferencing
        for (method in classDef.methods) {
            val code = method.body()
            val readsItem = code.any {
                it.opcode == Opcode.IGET_OBJECT && ((it as ReferenceInstruction).reference as FieldReference).definingClass == item
            }
            if (!readsItem) continue
            code.indices.filter { at ->
                code[at].methodReference()?.let { it.definingClass == button.type && it.name == "<init>" } == true
            }.forEach { renders += method to it }
        }
    }
    if (renders.isEmpty()) refuse("nothing makes a ${button.type} from a row item ($item)")
    return UfiButtons(button.type, textMethod, calls, renders)
}

/**
 * Buttons and counts (#721): the button class gets a mark ([UNDER_POST]) that its renders under a
 * post set right after making it, and right before each [UfiButtons.calls] its words go through
 * [BUTTON_TEXT_COLOR] with the mark and the token they're drawn in. Other buttons keep the mark off,
 * so the extension leaves them as they are.
 */
internal fun hookButtonColors(found: UfiButtons) {
    addMark(found.type, UNDER_POST, MARK_UNDER_POST)
    val textMethod = mutableClassDefBy(found.type).findMutableMethodOf(found.textMethod)
    textMethod.insert(
        textMethod.wordAsks(found.calls, BUTTON_TEXT_COLOR) { mark, held, at ->
            val self = textMethod.registerHoldingThis(at) ?: refuse("${found.type}->${textMethod.name} has no this at $at")
            """
                move-object/from16 v$held, v$self
                iget-boolean v$mark, v$held, ${found.type}->$UNDER_POST:Z
            """
        },
    )
    found.renders.groupBy { it.first }.forEach { (method, at) ->
        val mutable = mutableClassDefBy(method.definingClass).findMutableMethodOf(method)
        mutable.insert(marksAfter(mutable, at.map { it.second }, found.type, MARK_UNDER_POST))
    }
}

/** Code to add before the instruction at [index]: at its label when [atLabel], so a jump to it runs the code too. */
private class Insertion(val index: Int, val atLabel: Boolean, val code: String)

/** Adds [insertions], each made against this method's code as it was, from the last one up so every index still holds. */
private fun MutableMethod.insert(insertions: List<Insertion>) {
    for (insertion in insertions.sortedByDescending { it.index }) {
        if (insertion.atLabel) addInstructionsAtControlFlowLabel(insertion.index, insertion.code)
        else addInstructions(insertion.index, insertion.code)
    }
}

/** Gives [type] a boolean mark, [field], off until the static [helper] sets it on the instance it's handed. */
private fun addMark(type: String, field: String, helper: String) {
    val owner = mutableClassDefBy(type)
    if (owner.fields.any { it.name == field }) refuse("$type already has $field")
    owner.instanceFields.add(ImmutableField(type, field, "Z", AccessFlags.PUBLIC.value, null, null, null).toMutable())
    owner.methods.add(
        ImmutableMethod(
            type, helper, listOf(ImmutableMethodParameter(type, null, null)), "V",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null, MutableMethodImplementation(2),
        ).toMutable().apply {
            addInstructions(
                0,
                """
                    const/4 v0, 0x1
                    iput-boolean v0, p0, $type->$field:Z
                    return-void
                """,
            )
        },
    )
}

/** Right after each constructor call at [made] in [method], the instance it made goes to [type]'s [helper]. */
private fun marksAfter(method: Method, made: List<Int>, type: String, helper: String): List<Insertion> {
    val code = method.body()
    return made.map { index ->
        val instance = code[index].namedRegisters().first()
        Insertion(index + 1, false, "invoke-static/range { v$instance .. v$instance }, $type->$helper($type)V")
    }
}

/**
 * An ask right before each FDS text constructor call at [calls] in this method: the call's words go
 * through [hook] with a mark, the color token they're drawn in and the words, and the answer goes
 * back where the words were. [mark] gives the lines putting the mark in its register, handed that
 * register, a second one free to use on the way and the call's index. Each ask goes at the call's
 * label, so a jump to the call runs it too.
 */
private fun MutableMethod.wordAsks(calls: List<Int>, hook: String, mark: (mark: Int, held: Int, at: Int) -> String): List<Insertion> {
    val liveness = RegisterLiveness.of(this)
    val code = body()
    return calls.map { at ->
        val call = code[at] as RegisterRangeInstruction
        val token = call.startRegister + 1
        val words = call.startRegister + call.registerCount - 1
        val taken = liveness.liveInto(at) + call.namedRegisters()
        val free = (0 until minOf(16, implementation!!.registerCount)).filter { it !in taken }
        if (free.size < 3) refuse("$definingClass->$name has no three free registers under v16 at $at")
        val (flag, held, text) = free
        Insertion(
            at, true,
            mark(flag, held, at) + """
                move-object/from16 v$held, v$token
                move-object/from16 v$text, v$words
                invoke-static { v$flag, v$held, v$text }, $hook
                move-result-object v$text
                move-object/from16 v$words, v$text
            """,
        )
    }
}

/**
 * Where the reactions bar over a post (PillsBlingBarView, a kept name) reads the paint a count is
 * drawn with: each read of one of its TextPaint fields in the one method making a count segment from
 * two ints (591 `A00(II)LX/0DBx;`, 589 `A00(II)LX/0m1Z;`), the reactions, comments and shares.
 */
internal fun countPaintReads(bar: ClassDef): Pair<Method, List<Int>> {
    fun reads(method: Method) = method.body().withIndex().filter { (_, it) ->
        it.opcode == Opcode.IGET_OBJECT && ((it as ReferenceInstruction).reference as FieldReference).let { field ->
            field.definingClass == bar.type && field.type == TEXT_PAINT
        }
    }.map { it.index }
    val makers = bar.methods.filter { method ->
        method.parameterTypes.map(CharSequence::toString) == listOf("I", "I") && method.returnType.startsWith("L") &&
            !method.returnType.startsWith("Ljava/") && !method.returnType.startsWith("Landroid/") && reads(method).isNotEmpty()
    }
    val maker = makers.singleOrNull() ?: refuse("expected one $PILLS_BLING_BAR method making a count from two ints, found ${makers.size}")
    return maker to reads(maker)
}

/** Each count paint [countPaintReads] finds goes through [COUNT_PAINT] right after it's read. */
internal fun hookCountPaint() {
    val bar = classDefByOrNull(PILLS_BLING_BAR) ?: refuse("$PILLS_BLING_BAR isn't in this build")
    val (maker, reads) = countPaintReads(bar)
    val method = mutableClassDefBy(PILLS_BLING_BAR).findMutableMethodOf(maker)
    val code = method.body()
    for (at in reads.sortedDescending()) {
        val paint = (code[at] as TwoRegisterInstruction).registerA
        method.addInstructions(
            at + 1,
            """
                invoke-static/range { v$paint .. v$paint }, $COUNT_PAINT
                move-result-object v$paint
            """,
        )
    }
}

// ---- the FDS reactions bar -------------------------------------------------------------------

/** The text tokens of the FDS reactions bar's style (591 `LX/0584;`, 589 `LX/04vH;`), kept names no other class has. */
internal const val PRIMARY_TEXT_COLOR = "primaryTextColor"
internal const val SECONDARY_TEXT_COLOR = "secondaryTextColor"
private val BAR_TOKENS = setOf(PRIMARY_TEXT_COLOR, SECONDARY_TEXT_COLOR)

/** The text token of the reaction count's style (591 `LX/03sb;`, 589 `LX/03uo;`), beside its [CLIP_COLOR]. */
internal const val TEXT_COLOR = "textColor"

internal const val BAR_COUNT = "$TEXT_COLORS->barCount(ZLjava/lang/Object;$CHARS)$CHARS"

/** What the reaction count component gets: a mark for one the FDS reactions bar makes, and the helper setting it. */
internal const val IN_BAR = "hushfacebookInBar"
internal const val MARK_IN_BAR = "hushfacebookMarkInBar"

/**
 * The other reactions bar over a post, the one Facebook draws with FDS ([FDS_BLING_BAR]): [content],
 * the method building its row (591 `LX/06YU;->invoke`, 589 `LX/06rO;->invoke`, the lambda its
 * component hands Litho), with [itemTexts], the FDS texts there drawing the comment, share and view
 * counts in a text token of the bar's style; and [count], the reaction count component (591
 * `LX/03to;`, 589 `LX/03w0;`) the row makes at [countMade], whose [countRender] draws the count at
 * [countTexts] in its own style's [TEXT_COLOR].
 */
internal class FdsBlingBar(
    val content: Method,
    val itemTexts: List<Int>,
    val count: String,
    val countMade: List<Int>,
    val countRender: Method,
    val countTexts: List<Int>,
)

/** Whether [type] is a class of the build with instance fields named all of [names]. */
private fun holdsFields(type: String, vararg names: String): Boolean {
    val fields = classDefByOrNull(type)?.instanceFields?.map { it.name } ?: return false
    return names.all { it in fields }
}

/** The indices of [method]'s calls to a constructor of [type]. */
private fun constructions(method: Method, type: String): List<Int> {
    val code = method.body()
    return code.indices.filter { at -> code[at].methodReference()?.let { it.definingClass == type && it.name == "<init>" } == true }
}

/**
 * Finds the FDS reactions bar. BlingBarComponent's render ([FDS_BLING_BAR]) makes the bar's component
 * (591 `LX/057x;`, 589 `LX/04vA;`) with its style, the one enum holding [PRIMARY_TEXT_COLOR] and
 * [SECONDARY_TEXT_COLOR]. The row is the one method outside the component that reads those tokens
 * and names the component, and the reaction count component is the one class the row makes that holds
 * a style with [TEXT_COLOR] and [CLIP_COLOR] and has one method drawing an FDS text in that textColor.
 */
internal fun findFdsBlingBar(): FdsBlingBar {
    val renders = classDefByStrings(FDS_BLING_BAR, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(ANY_EXTENSION) }.distinctBy { it.type }
        .flatMap { methodsHolding(it, FDS_BLING_BAR) }
    val render = renders.singleOrNull() ?: refuse("expected one method naming $FDS_BLING_BAR, found ${renders.size}")
    val components = render.body().mapNotNull { it.methodReference() }.filter { it.name == "<init>" }.mapNotNull { init ->
        init.parameterTypes.map(CharSequence::toString).firstOrNull { holdsFields(it, PRIMARY_TEXT_COLOR, SECONDARY_TEXT_COLOR) }
            ?.let { init.definingClass to it }
    }.distinct()
    val (component, style) = components.singleOrNull()
        ?: refuse("${render.definingClass}->${render.name} makes ${components.size} components in the bar's style")

    fun readsToken(field: FieldReference) = field.definingClass == style && field.name in BAR_TOKENS
    fun namesComponent(instruction: Instruction) = when (val reference = (instruction as? ReferenceInstruction)?.reference) {
        is TypeReference -> reference.type == component
        is FieldReference -> reference.definingClass == component
        else -> false
    }
    val contents = mutableListOf<Method>()
    classDefForEachReferencing(names = BAR_TOKENS) { classDef ->
        if (classDef.type == component || classDef.type.startsWith(ANY_EXTENSION)) return@classDefForEachReferencing
        classDef.methods.filterTo(contents) { method ->
            val code = method.body()
            code.any { it.opcode == Opcode.IGET_OBJECT && it.fieldReference()?.let(::readsToken) == true } && code.any(::namesComponent)
        }
    }
    val content = contents.singleOrNull() ?: refuse("expected one method reading $style's text tokens for $component, found ${contents.size}")
    val itemTexts = tokenTextCalls(content, ::readsToken)
    if (itemTexts.isEmpty()) refuse("${content.definingClass}->${content.name} draws no FDS text in $style's text tokens")

    val made = content.body().mapNotNull { it.methodReference() }.filter { it.name == "<init>" }.map { it.definingClass }.distinct()
    val counts = made.mapNotNull { type ->
        val classDef = classDefByOrNull(type) ?: return@mapNotNull null
        val styles = classDef.instanceFields.map { it.type }.filter { holdsFields(it, TEXT_COLOR, CLIP_COLOR) }.toSet()
        if (styles.isEmpty()) return@mapNotNull null
        val draws = classDef.methods.map { method ->
            method to tokenTextCalls(method) { it.name == TEXT_COLOR && it.definingClass in styles }
        }.filter { it.second.isNotEmpty() }
        draws.singleOrNull()?.let { (method, calls) -> Triple(type, method, calls) }
    }
    val (count, countRender, countTexts) = counts.singleOrNull()
        ?: refuse("${content.definingClass}->${content.name} makes ${counts.size} reaction count components drawing in a $TEXT_COLOR")
    return FdsBlingBar(content, itemTexts, count, constructions(content, count), countRender, countTexts)
}

/**
 * The FDS reactions bar's counts (#721): the row's count texts go through [BAR_COUNT] with the mark
 * on, the reaction count component gets a mark ([IN_BAR]) the row sets right after making one, and
 * the component's count texts go through [BAR_COUNT] with that mark. The component's other makers
 * (seventeen on 591) leave it off, so the extension leaves their counts as they are.
 */
internal fun hookFdsBlingBar(found: FdsBlingBar) {
    addMark(found.count, IN_BAR, MARK_IN_BAR)
    val render = mutableClassDefBy(found.count).findMutableMethodOf(found.countRender)
    val drawn = render.wordAsks(found.countTexts, BAR_COUNT) { mark, held, at ->
        val self = render.registerHoldingThis(at) ?: refuse("${found.count}->${render.name} has no this at $at")
        """
            move-object/from16 v$held, v$self
            iget-boolean v$mark, v$held, ${found.count}->$IN_BAR:Z
        """
    }
    render.insert(drawn)

    val content = mutableClassDefBy(found.content.definingClass).findMutableMethodOf(found.content)
    val asks = content.wordAsks(found.itemTexts, BAR_COUNT) { mark, _, _ -> "const/4 v$mark, 0x1" }
    content.insert(asks + marksAfter(content, found.countMade, found.count, MARK_IN_BAR))
}

// ---- splash ----------------------------------------------------------------------------------

/**
 * The method making the logo Facebook shows as it starts (591 `LX/00HV;->A00`, 589 `LX/00Na;->A00`,
 * FbMainActivitySplashHelper's): the one making an [ANIMATED_LOGO_VIEW], outside the view.
 */
internal fun isSplashMaker(method: Method) = method.definingClass != ANIMATED_LOGO_VIEW && method.body().any {
    it.opcode == Opcode.NEW_INSTANCE && ((it as ReferenceInstruction).reference as TypeReference).type == ANIMATED_LOGO_VIEW
}

/** Each move-result of a [GET_DRAWABLE] in [method]: the logo's drawables (591 `fb_logo_blue_primarydex`). */
internal fun logoLoads(method: Method): List<Int> {
    val code = method.body()
    return code.indices.filter { at ->
        code[at].opcode == Opcode.MOVE_RESULT_OBJECT && code.getOrNull(at - 1)?.methodReference()?.toString() == GET_DRAWABLE
    }
}

/** The splash logo (#721): each drawable [logoLoads] finds goes through [SPLASH_LOGO] as it's loaded. */
internal fun hookSplashLogo() {
    val makers = mutableListOf<Method>()
    classDefForEachReferencing(types = listOf(ANIMATED_LOGO_VIEW)) { classDef ->
        if (classDef.type.startsWith(ANY_EXTENSION)) return@classDefForEachReferencing
        classDef.methods.filterTo(makers, ::isSplashMaker)
    }
    val maker = makers.singleOrNull() ?: refuse("expected one method making the starting logo, found ${makers.size}")
    val loads = logoLoads(maker)
    if (loads.isEmpty()) refuse("${maker.definingClass}->${maker.name} loads no drawable for its logo")
    val method = mutableClassDefBy(maker.definingClass).findMutableMethodOf(maker)
    val code = method.body()
    for (at in loads.sortedDescending()) {
        val logo = (code[at] as OneRegisterInstruction).registerA
        method.addInstructions(
            at + 1,
            """
                invoke-static/range { v$logo .. v$logo }, $SPLASH_LOGO
                move-result-object v$logo
            """,
        )
    }
}

/** Runs [hook]; a moved anchor costs only what [lost] names, as a warning. */
private fun attempt(lost: String, hook: () -> Unit) {
    try {
        hook()
    } catch (moved: PatchException) {
        patchLog.warning("$PATCH: ${moved.message}, so $lost")
    }
}

/**
 * Six colors of your own (#721): a post's text, the name at the top of a post, the names under the
 * stories row, the labels and counts on the buttons under a post, the counts over them, and the logo
 * Facebook shows as it starts. Each part is hooked on its own, so a build that moved one keeps the
 * rest, and the extension answers Facebook's own for a part whose row is blank, and while paused.
 *
 * The phone's own splash on Android 12 and later is drawn from Facebook's theme before any of its
 * code runs, so it stays blue: this colors the logo Facebook draws itself right after.
 *
 * In Morphe Manager's default selection: with every row blank, nothing changes.
 */
@Suppress("unused")
val textColorsPatch = patch(
    // The README table check reads this literal.
    name = "Text and splash colors",
    description = "Paints the text of posts, the names on posts and under stories, the Like, Comment and Share " +
        "labels, the counts on posts and the logo Facebook shows as it opens in colors you pick. Nothing changes " +
        "until you pick a color. Set them in Hushfacebook settings > Appearance.",
) {
    category("Theme")
    dependsOn(settingsPatch)
    compatibleWith(*AppCompatibilities.facebook())

    dependsOn(facebookExtensionPatch)

    execute {
        requireStatusMethod("textColors")
        enableStatus("textColors")
    }

    // After every patch's execute, so the post text color goes after Translate posts' and Plain post
    // text's hooks, and each name's after the name boxes'.
    finalize {
        attempt("Post text color leaves posts in Facebook's color") {
            val wholeText = hookPostTextColor()
            attempt("Post text color leaves a post opened to its whole text in Facebook's color") {
                if (wholeText == 0) refuse("found no place a post's whole text is built")
            }
        }
        attempt("Name color and Story name color leave names in Facebook's color") {
            val tray = findTrayNames()
            attempt("Story name color leaves the names under the stories in Facebook's color") {
                addNameColors(tray.text, tray.places, STORY_NAME_COLOR_HELPER, STORY_NAME_COLOR)
            }
            attempt("Name color leaves the names on posts in Facebook's color") {
                addNameColors(tray.text, findFeedNamePuts(tray.text).names, NAME_COLOR_HELPER, NAME_COLOR)
            }
        }
        attempt("Button color and Count color leave the buttons under posts in Facebook's color") {
            hookButtonColors(findUfiButtons())
        }
        attempt("Count color leaves the counts over the buttons in Facebook's color") { hookCountPaint() }
        attempt("Count color leaves the counts in the other reactions bar over the buttons in Facebook's color") {
            hookFdsBlingBar(findFdsBlingBar())
        }
        attempt("Splash screen logo color leaves the logo Facebook opens with blue") { hookSplashLogo() }
    }
}
