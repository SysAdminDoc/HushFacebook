/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.posttext

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.ads.sponsoredsearch.enumConstantFields
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.isStringTable
import app.morphe.patches.facebook.feed.methodsNaming
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.feed.tableStringAt
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.facebook.reels.arguments
import app.morphe.patches.facebook.reels.resolveCalled
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.containsLiteralInstruction
import app.morphe.util.findMutableMethodOf
import app.morphe.util.readOnly
import app.morphe.util.returnEarly
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Format
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

internal const val PATCH = "Show full post text"

/** The key Facebook reads a post's line limit under (message_truncation_line_limit, 584). */
internal const val LINE_LIMIT_KEY = 0x32d58eaeL

internal const val CHARACTER_STYLE = "Landroid/text/style/CharacterStyle;"
internal const val SPANNABLE = "Landroid/text/Spannable;"
internal const val SPANNABLE_STRING = "Landroid/text/SpannableString;"
internal const val GRAPHQL_STORY = "Lcom/facebook/graphql/model/GraphQLStory;"

/** The feed post component's spec name, in the method that sets a post's first state (585). */
internal const val COMPONENT_SPEC = "FeedStoryContentWithExtensionComponentSpec"

/** The state update a tap on a post's text sends, right before it names the component's class (585). */
internal const val TOGGLE = "updateState:FeedStoryContentWithExtensionComponent.toggleAllowTruncation"

/** The state update "more" on a reel caption sends, right before it names the caption's component (585). */
internal const val CAPTION_TOGGLE = "updateState:FbShortsViewerDescriptionComponent.doTextExpansion"

internal const val FULL_POST_TEXT = "Lapp/morphe/extension/facebook/feed/FullPostText;"
internal const val CUT = "$FULL_POST_TEXT->cut(${SPANNABLE_STRING}Ljava/lang/Object;)$SPANNABLE_STRING"
internal const val FIRST_STATE = "$FULL_POST_TEXT->allowTruncation(Z)Z"
internal const val TAP = "$FULL_POST_TEXT->truncation(Ljava/lang/Object;Z)V"
internal const val CAPTION_FIRST_STATE = "$FULL_POST_TEXT->reelCaptionExpanded(Z)Z"
internal const val PLAIN_TEXT = "$FULL_POST_TEXT->plain($SPANNABLE)$SPANNABLE"
internal const val PLAIN_SIZE = "$FULL_POST_TEXT->plainSize(I)I"

/** The font name a post's text style can pick, which the styled post's render loads beside its size (589). */
internal const val STYLED_FONT = "light"
private const val TYPEFACE = "Landroid/graphics/Typeface;"
private const val TYPEFACE_BY_NAME = "$TYPEFACE->create(Ljava/lang/String;I)$TYPEFACE"
private const val ALIGN_CENTER = "Landroid/text/Layout\$Alignment;->ALIGN_CENTER:Landroid/text/Layout\$Alignment;"

private const val BOOLEAN = "Ljava/lang/Boolean;"
private const val BOOLEAN_VALUE = "$BOOLEAN->booleanValue()Z"
private const val BOOLEAN_OF = "$BOOLEAN->valueOf(Z)$BOOLEAN"

private val RETURNS = setOf(Opcode.RETURN, Opcode.RETURN_VOID, Opcode.RETURN_OBJECT, Opcode.RETURN_WIDE)

private val GOTOS = setOf(Format.Format10t, Format.Format20t, Format.Format30t)

private val SWITCHES = setOf(Opcode.PACKED_SWITCH, Opcode.SPARSE_SWITCH)

/**
 * A post's text shows whole in the feed (issue #268), and a tap folds it back (#354). Facebook cuts
 * a long post's text to the line limit it reads under [LINE_LIMIT_KEY] and adds See more after it.
 * 585's `LX/03Bn;->A05` takes the post's text (a Spannable) and the See more style (a
 * CharacterStyle), asks a helper for the cut text, and gets null back when the text already fits,
 * in which case the whole text goes out as it is. Right after that answer, the extension swaps the
 * cut text for null while the switch is on, unless the reader folded that post.
 *
 * The feed's post component (`FeedStoryContentWithExtensionComponent`) keeps an "allow truncation"
 * state per post that starts true on the feed, and a tap on the text flips it. Its first value goes
 * through the extension, which starts it false while the switch is on, so the first tap folds the
 * post by Facebook's own path. Each flip goes through the extension with the post's story right
 * after it's stored, so it knows which posts were folded.
 *
 * A reel's caption (`FbShortsViewerDescriptionComponent`, 585 `LX/09as;`) keeps an "expanded" state
 * that "more" flips through [CAPTION_TOGGLE]. Its first value is the component's prop (585 `A0G`),
 * unless Facebook remembers that reel's caption from an earlier tap. The prop goes through the
 * extension as it's read, so with the switch on a caption starts whole and a fold is still kept (#268).
 *
 * An open reel caption can also sit on a dark box (#419): right before the caption's text is built,
 * [CAPTION_BACKDROP] gets the builder's line limit and hands back a background for the one built with
 * no limit. See [findCaptionBackdrop]. The names in the stories row, on an open story and on a reel can
 * get the same box (#490): see [findTrayNames], [findOpenStoryNames] and [findReelNames]. Where a header
 * puts its name and the line under it into one column, the box goes on the column ([findNameBlocks]).
 */
@Suppress("unused")
val showFullPostTextPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Show full post text",
    description = "Shows all of a post's text in the feed, and a reel's caption, so you don't have to tap See more. " +
        "A tap on the text folds it back. Starts off. Turn posts on in Hushfacebook settings > News feed, " +
        "and reel captions under Reels and Watch, where an open or folded caption can also sit on a dark box like subtitles. " +
        "The names on reels and stories can get the same box, and so can a name drawn over a video in the feed. " +
        "A long name at the top of a post, or at the bottom of a reel, can wrap onto a second line instead of getting cut off. " +
        "Posts can also show their text in the regular font and size, without bold or bigger headings.",
) {
    category("Feed")
    dependsOn(settingsPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        val builder = findPostTextBuilder(PATCH)
        val method = mutableClassDefBy(builder.definingClass).findMutableMethodOf(builder)
        // Translate posts adds to this method too, and may have run first, so the place is read from it as it is now.
        val cut = textCut(method, wrappedCutOf(builder))
        val fold = findFold(cut.storyField)
        // Found before anything changes, so a build without it is refused with the post's methods as they were.
        val caption = findCaptionStart()
        // At the null check's label: 587's second cut reaches it by a goto.
        method.addInstructionsAtControlFlowLabel(
            cut.hookIndex,
            """
                invoke-static { v${cut.register}, v${cut.story} }, $CUT
                move-result-object v${cut.register}
            """,
        )
        mutableClassDefBy(fold.first.definingClass).findMutableMethodOf(fold.first).addInstructions(
            fold.firstIndex,
            """
                invoke-static/range { v${fold.firstValue} .. v${fold.firstValue} }, $FIRST_STATE
                move-result v${fold.firstValue}
            """,
        )
        // After the flip is stored, so a branch to the store (585 has one) still passes the hook.
        mutableClassDefBy(fold.tap.definingClass).findMutableMethodOf(fold.tap).addInstructions(
            fold.tapIndex + 1,
            """
                iget-object v${fold.props}, v${fold.props}, ${cut.storyField}
                invoke-static { v${fold.props}, v${fold.tapValue} }, $TAP
            """,
        )
        mutableClassDefBy(caption.method.definingClass).findMutableMethodOf(caption.method).addInstructions(
            caption.index + 1,
            """
                invoke-static/range { v${caption.register} .. v${caption.register} }, $CAPTION_FIRST_STATE
                move-result v${caption.register}
            """,
        )
        // The dark box is its own switch's; a build missing one of its anchors keeps the rest.
        val captionBuilder = try {
            findCaptionBackdrop().also { addCaptionBackdrop(it) }.builder
        } catch (missing: PatchException) {
            patchLog.warning("${missing.message}, so the dark box behind open reel captions isn't in this build")
            null
        }
        // The name boxes are their own switches' too (#490): each place found before any is changed.
        try {
            val tray = findTrayNames()
            val openStory = try {
                findOpenStoryNames(tray.text)
            } catch (missing: PatchException) {
                patchLog.warning("${missing.message}, so an open story's name keeps Facebook's look")
                emptyList()
            }
            val reel = try {
                findReelNames(tray.text)
            } catch (missing: PatchException) {
                patchLog.warning("${missing.message}, so the dark box behind reel names isn't in this build")
                null
            }
            // The date under a full-screen video's caption gets the caption's box, laid out the way an open
            // story's title is (#490), found before the story names change.
            val viewerDates = if (captionBuilder == null || openStory.isEmpty()) null else try {
                val style = findBoxStyle(tray.text.definingClass)
                val wrap = findStyleWrap(openStory, style.background.substringAfterLast(')'))
                Triple(findViewerDates(captionBuilder, wrap), wrap, style)
            } catch (missing: PatchException) {
                patchLog.warning("${missing.message}, so the date under a full-screen video's caption keeps Facebook's look")
                null
            }
            try {
                addStoryNameBoxes(tray.text, tray.places, openStory)
            } catch (missing: PatchException) {
                patchLog.warning("${missing.message}, so the dark box behind story names isn't in this build")
            }
            viewerDates?.let { (dates, wrap, style) ->
                // The box fitting the date is a nicety, as it is for the caption (#706).
                val align = try {
                    findAlignSelf(wrap.style, dates.first().place.method.definingClass)
                } catch (missing: PatchException) {
                    patchLog.warning("${missing.message}, so the box behind the date under a full-screen video's caption spans the caption")
                    null
                }
                try {
                    addViewerDateBoxes(dates, wrap, style, align)
                } catch (missing: PatchException) {
                    patchLog.warning("${missing.message}, so the date under a full-screen video's caption keeps Facebook's look")
                }
            }
            if (reel != null) {
                // A long post name and a feed video's name ride on the reel name's hooks (#533).
                val lines = try {
                    findNameLines(reel)
                } catch (missing: PatchException) {
                    patchLog.warning("${missing.message}, so a post's name keeps Facebook's line limit")
                    emptyList()
                }
                // A reel's author line cuts a long name to a few letters before the header lays it out (#649).
                val cuts = try {
                    findReelNameCuts(reel)
                } catch (missing: PatchException) {
                    patchLog.warning("${missing.message}, so a reel's name keeps Facebook's cut")
                    emptyList()
                }
                val look = try {
                    findHeaderLook(reel)
                } catch (missing: PatchException) {
                    patchLog.warning("${missing.message}, so the dark box behind feed video names isn't in this build")
                    null
                }
                // Feed posts draw their names through a header of their own, built from the same props.
                val feed = try {
                    findFeedNames(tray.text, reel)
                } catch (missing: PatchException) {
                    patchLog.warning("${missing.message}, so a feed post's name keeps Facebook's look and line limit")
                    null
                }
                // A name and the line under it (the date, a song) share one box where Facebook puts them in a column (#490).
                val blocks = if (feed == null) emptyList() else try {
                    findNameBlocks(reel, feed, findBoxStyle(tray.text.definingClass).background.substringAfterLast(')'))
                } catch (missing: PatchException) {
                    patchLog.warning("${missing.message}, so a boxed name's date line keeps Facebook's look")
                    emptyList()
                }
                // A group reel's name and the line under it sit in a column of a component of their own (#490).
                val group = blocks.firstOrNull()?.let { block ->
                    try {
                        findGroupNameBlock(block.columnType, findBoxStyle(tray.text.definingClass).background.substringAfterLast(')'))
                    } catch (missing: PatchException) {
                        patchLog.warning("${missing.message}, so a group reel's name keeps Facebook's look")
                        null
                    }
                }
                // A boxed name that wraps is measured to its widest line, so its box ends there (#721).
                val fits = try {
                    findNameFits()
                } catch (missing: PatchException) {
                    patchLog.warning("${missing.message}, so the box behind a name that wraps runs to the edge of its room")
                    null
                }
                // Each header's column is boxed only where its name hooks went in: they say whose name it is.
                val named = mutableSetOf<String>()
                try {
                    addReelNameBoxes(tray.text, reel, lines, look, fits != null)
                    named += reel.names.map { it.method.definingClass }
                    if (group != null) {
                        try {
                            addGroupNameBox(tray.text, group)
                        } catch (missing: PatchException) {
                            patchLog.warning("${missing.message}, so a group reel's name keeps Facebook's look")
                        }
                    }
                } catch (missing: PatchException) {
                    patchLog.warning("${missing.message}, so the dark box behind reel names isn't in this build")
                }
                if (cuts.isNotEmpty()) {
                    try {
                        addReelNameCuts(cuts)
                    } catch (missing: PatchException) {
                        patchLog.warning("${missing.message}, so a reel's name keeps Facebook's cut")
                    }
                }
                if (feed != null) {
                    try {
                        addFeedNameBoxes(tray.text, feed, fits != null)
                        named += feed.build.definingClass
                    } catch (missing: PatchException) {
                        patchLog.warning("${missing.message}, so a feed post's name keeps Facebook's look and line limit")
                    }
                }
                val hooked = blocks.filter { it.column.method.definingClass in named }
                if (hooked.isNotEmpty()) {
                    try {
                        addNameBlockBoxes(tray.text, hooked)
                    } catch (missing: PatchException) {
                        patchLog.warning("${missing.message}, so a boxed name's date line keeps Facebook's look")
                    }
                }
                if (fits != null && named.isNotEmpty()) {
                    try {
                        addNameFits(fits)
                    } catch (missing: PatchException) {
                        patchLog.warning("${missing.message}, so the box behind a name that wraps runs to the edge of its room")
                    }
                }
            }
        } catch (missing: PatchException) {
            patchLog.warning("${missing.message}, so the dark boxes behind story and reel names aren't in this build")
        }
        // Last, so the indexes the cut was read at above still hold.
        addPlainText(builder)
        addPlainSize()
        addPlainBackgroundSize()
        addPlainTextPostStyle()
        enableStatus("fullPostText")
    }
}

internal fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

/**
 * Plain post text (#639): a post's text goes through the extension on its way into [builder], and
 * into each call of the step that builds a post opened to its whole text ([wholeTextStep]), so the
 * bold, sizes and code font a group post's rich text gets from Facebook's message builder can come
 * off before the text is cut or shown. Translate posts hooks the same two places with the same
 * register, and either patch may run first: here the text goes in after Translate's own hook at the
 * builder's top, and right before each step call, so a post is translated, then made plain.
 */
internal fun addPlainText(builder: Method) {
    val method = mutableClassDefBy(builder.definingClass).findMutableMethodOf(builder)
    val first = method.implementation!!.instructions.firstOrNull()
    val translated = (first as? ReferenceInstruction)?.reference?.toString() == TRANSLATION_TEXT
    method.addInstructions(
        if (translated) 2 else 0,
        """
            invoke-static/range { p1 .. p1 }, $PLAIN_TEXT
            move-result-object p1
        """,
    )
    val step = wholeTextStep(builder)
    val hooked = if (step == null) 0 else wholeTextCallers(builder, step).sumOf { caller ->
        val mutable = mutableClassDefBy(caller.definingClass).findMutableMethodOf(caller)
        val code = mutable.implementation!!.instructions.toList()
        var count = 0
        // From the last one up, so each index still holds when its turn comes.
        for ((index, call) in code.withIndex().filter { callsStep(it.value, step) }.reversed()) {
            if (code.getOrNull(index + 1)?.opcode != Opcode.MOVE_RESULT_OBJECT) continue
            val text = stepText(call) ?: continue
            mutable.addInstructionsAtControlFlowLabel(
                index,
                """
                    invoke-static/range { v$text .. v$text }, $PLAIN_TEXT
                    move-result-object v$text
                """,
            )
            count++
        }
        count
    }
    if (hooked == 0) {
        patchLog.warning("$PATCH: found no place a post's whole text is built, so Plain post text leaves an opened post as it is")
    }
}

/** Where a styled post's size is set: [method] stores it from [register] at [index]. */
internal class StyledSize(val method: Method, val index: Int, val register: Int)

/**
 * The size store in [method], when it's shaped like the render of a short post its writer gave a
 * text style (589 `LX/03pE;->render`, both ABIs): the style's size, alignment and font go onto the
 * post's text component, so it loads [STYLED_FONT], makes a Typeface from a name, reads
 * ALIGN_CENTER, and stores a Typeface and exactly one int into the same class. That int is the
 * text's size, which the component reads as its own size when it's 0. It's a component's render,
 * a name Litho keeps: the method that reads the style off the post (589 `LX/05RJ;->A01`) has the
 * same marks. Null for any other method.
 */
internal fun styledSize(method: Method): StyledSize? {
    if (method.name != "render") return null
    val code = method.implementation?.instructions?.toList() ?: return null
    if (!loadsString(method, STYLED_FONT)) return null
    fun refers(reference: String) = code.any { (it as? ReferenceInstruction)?.reference?.toString() == reference }
    if (!refers(TYPEFACE_BY_NAME) || !refers(ALIGN_CENTER)) return null
    val component = code.filter { it.opcode == Opcode.IPUT_OBJECT }
        .map { (it as ReferenceInstruction).reference as FieldReference }
        .filter { it.type == TYPEFACE }.map { it.definingClass }.distinct().singleOrNull() ?: return null
    val stores = code.withIndex().filter { (_, instruction) ->
        instruction.opcode == Opcode.IPUT &&
            ((instruction as ReferenceInstruction).reference as FieldReference).let { it.definingClass == component && it.type == "I" }
    }
    val (index, store) = stores.singleOrNull() ?: return null
    return StyledSize(method, index, (store as TwoRegisterInstruction).registerA)
}

/**
 * Plain post text's size (#639, 2026-12-13): a short post its writer gave a text style shows at the
 * size the style picks, up to 36 sp, and no span carries it, so [addPlainText] never saw it. The
 * size goes through the extension right before it's stored, and an answer of 0 leaves the post at
 * the size every other post's text has. Jumps onto the store land on the hook.
 */
internal fun addPlainSize() {
    applyPlainSize(methodsWithString(STYLED_FONT).mapNotNull(::styledSize), "styled")
    applyPlainSize(methodsWithString("rich_text_custom_background").mapNotNull(::richPostSize), "rich text")
}

// StoryRichTextComponent bypasses both render() and the boxed background size. A
// custom size comes from a Float override or the fallback int, then goes into the
// text component beside its alignment and Typeface. Zero selects the feed default.
private fun richPostSize(method: Method): StyledSize? {
    if (!loadsString(method, "com.facebook.feed.rows.sections.text.StoryRichTextComponentSpec")) return null
    val code = method.readOnly().implementation?.instructions?.toList() ?: return null
    val candidates = code.indices.filter { i ->
        if (code[i].opcode != Opcode.IPUT) return@filter false
        val field = (code[i] as ReferenceInstruction).reference as FieldReference
        if (field.type != "I") return@filter false
        val store = code[i] as TwoRegisterInstruction
        val writers = method.writersReaching(i, store.registerA)
        if (writers.size != 2 || writers.any { it < 0 } ||
            writers.map { code[it].opcode }.toSet() != setOf(Opcode.FLOAT_TO_INT, Opcode.IGET)) return@filter false
        val adjacent = code.subList(i + 1, minOf(i + 10, code.size)).filter { op ->
            op.opcode == Opcode.IPUT_OBJECT && (op as TwoRegisterInstruction).registerB == store.registerB
        }.map { (it as ReferenceInstruction).reference as FieldReference }
        adjacent.any { it.definingClass == field.definingClass && it.type == TYPEFACE } &&
            adjacent.any { it.definingClass == field.definingClass && it.type == "Landroid/text/Layout\$Alignment;" }
    }
    val at = candidates.singleOrNull() ?: return null
    return StyledSize(method, at, (code[at] as TwoRegisterInstruction).registerA)
}

private fun applyPlainSize(found: List<StyledSize>, layout: String) {
    val size = found.singleOrNull()
    if (size == null) {
        patchLog.warning("$PATCH: found ${found.size} places a $layout post's size is set, so Plain post text leaves its size as it is")
        return
    }
    val method = mutableClassDefBy(size.method.definingClass).findMutableMethodOf(size.method)
    method.addInstructionsAtControlFlowLabel(
        size.index,
        """
            invoke-static/range { v${size.register} .. v${size.register} }, $PLAIN_SIZE
            move-result v${size.register}
        """,
    )
}

/** The name Facebook's component for a short post on a colored background gives itself. */
internal const val IMMERSIVE_POST = "FDSImmersivePostSATP"
internal const val PLAIN_BACKGROUND_SIZE = "$FULL_POST_TEXT->plainBackgroundSize(Ljava/lang/Float;)Ljava/lang/Float;"
private const val FLOAT_OF = "Ljava/lang/Float;->valueOf(F)Ljava/lang/Float;"

/**
 * Where a colored background post's size goes onto its text: [method] hands it over from [register] at
 * [index]. With [outlined] set, [index] is the call of it and [register] holds the text style it sizes by.
 */
internal class BackgroundSize(val method: Method, val index: Int, val register: Int, val outlined: OutlinedSizer? = null)

/**
 * The static 589's and 591's Android 9 builds size a text by a style through (589 `LX/0XSf;->A1T`), where
 * the phone builds write the steps out: [size] answers the style's size, and [set] hands it to the text.
 */
internal class OutlinedSizer(val size: MethodReference, val set: MethodReference)

/**
 * [method] as an [OutlinedSizer]: it takes what knows the sizes, a text style and a text builder, asks
 * the first for the style's size, boxes it with Float.valueOf, hands it to the builder and does nothing
 * else. Null for any other method.
 */
internal fun outlinedSizer(method: Method): OutlinedSizer? {
    val body = method.implementation ?: return null
    val code = body.instructions.toList()
    if (!AccessFlags.STATIC.isSet(method.accessFlags) || method.returnType != "V" || method.parameterTypes.size != 3 ||
        code.map { it.opcode } != listOf(Opcode.INVOKE_VIRTUAL, Opcode.MOVE_RESULT, Opcode.INVOKE_STATIC,
            Opcode.MOVE_RESULT_OBJECT, Opcode.INVOKE_VIRTUAL, Opcode.RETURN_VOID)
    ) return null
    val (sizes, style, builder) = method.parameterTypes.map(CharSequence::toString)
    val first = body.registerCount - 3
    val size = (code[0] as ReferenceInstruction).reference as MethodReference
    val set = (code[4] as ReferenceInstruction).reference as MethodReference
    val plain = (code[1] as OneRegisterInstruction).registerA
    val boxed = (code[3] as OneRegisterInstruction).registerA
    return OutlinedSizer(size, set).takeIf {
        size.definingClass == sizes && size.returnType == "F" && size.parameterTypes.map(CharSequence::toString) == listOf(style) &&
            passedRegisters(code[0]) == listOf(first, first + 1) &&
            (code[2] as ReferenceInstruction).reference.toString() == FLOAT_OF && passedRegisters(code[2]) == listOf(plain) &&
            set.returnType == "V" && set.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Float;") &&
            builder == set.definingClass && passedRegisters(code[4]) == listOf(first + 2, boxed)
    }
}

/** The [OutlinedSizer] [call] names, or null. */
private fun outlinedSizer(call: MethodReference): OutlinedSizer? =
    classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) }?.let(::outlinedSizer)

/**
 * Where [method] sets the size of the text [text] holds, when [text] is the one text field of the
 * component a short post on a colored background is drawn with (589 `LX/0UZa;`, 590 arm64
 * `LX/0XFs;`). Its render (589 `LX/14hb;`, 590 arm64 `LX/17II;`, a lambda) reads the field and hands
 * it to a text builder's (CharSequence)V, then boxes the background style's size with Float.valueOf
 * and hands that to the same builder's (Float)V right away. An Android 9 build hands the style and the
 * builder to a static [outlined] knows, right after the text. Null for any other method.
 */
internal fun backgroundSize(
    method: Method,
    text: FieldReference,
    outlined: (MethodReference) -> OutlinedSizer? = ::outlinedSizer,
): BackgroundSize? {
    val code = method.implementation?.instructions?.toList() ?: return null
    val reads = code.indices.filter { at ->
        code[at].opcode == Opcode.IGET_OBJECT && ((code[at] as ReferenceInstruction).reference as FieldReference).let {
            it.definingClass == text.definingClass && it.name == text.name && it.type == text.type
        }
    }
    val read = reads.singleOrNull() ?: return null
    val textSet = code.getOrNull(read + 1) as? FiveRegisterInstruction ?: return null
    val textCall = (textSet as ReferenceInstruction).reference as? MethodReference ?: return null
    if (textSet.opcode != Opcode.INVOKE_VIRTUAL || textSet.registerCount != 2 || textCall.returnType != "V" ||
        textCall.parameterTypes.map(CharSequence::toString) != listOf(CHAR_SEQUENCE) ||
        textSet.registerD != (code[read] as TwoRegisterInstruction).registerA
    ) return null
    val next = code.getOrNull(read + 2) as? FiveRegisterInstruction
    if (next?.opcode == Opcode.INVOKE_STATIC) {
        outlined((next as ReferenceInstruction).reference as MethodReference)?.let { sizer ->
            if (sizer.set.definingClass == textCall.definingClass && next.registerE == textSet.registerC) {
                return BackgroundSize(method, read + 2, next.registerD, sizer)
            }
        }
    }
    val boxed = (read + 2 until code.size).firstOrNull {
        (code[it] as? ReferenceInstruction)?.reference?.toString() == FLOAT_OF
    } ?: return null
    val result = code.getOrNull(boxed + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } as? OneRegisterInstruction ?: return null
    val sizeSet = code.getOrNull(boxed + 2) as? FiveRegisterInstruction ?: return null
    val sizeCall = (sizeSet as ReferenceInstruction).reference as? MethodReference ?: return null
    if (sizeSet.opcode != Opcode.INVOKE_VIRTUAL || sizeSet.registerCount != 2 || sizeCall.returnType != "V" ||
        sizeCall.definingClass != textCall.definingClass || sizeCall.parameterTypes.map(CharSequence::toString) != listOf("Ljava/lang/Float;") ||
        sizeSet.registerC != textSet.registerC || sizeSet.registerD != result.registerA
    ) return null
    return BackgroundSize(method, boxed + 2, result.registerA)
}

/**
 * Plain post text's size for a short post on a colored background (discussion #639, 2026-12-14):
 * Facebook draws it with its immersive component (589 and 590), in big bold centered text at the
 * size the background style picks, and the styled render [addPlainSize] covers never ran for it on
 * a 590 phone. The boxed size goes through the extension right before it's handed to the text, and
 * an answer of null leaves the text at the size every other post's text has. Jumps onto the hand-over
 * land on the hook.
 */
internal fun addPlainBackgroundSize() {
    fun textFields(classDef: ClassDef) = classDef.fields.filter {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == CHAR_SEQUENCE
    }
    val components = mutableListOf<ClassDef>()
    classDefForEachReferencing(strings = listOf(IMMERSIVE_POST)) { classDef ->
        if (isPostComponent(classDef, IMMERSIVE_POST) && textFields(classDef).size == 1) components += classDef
    }
    val component = components.distinctBy { it.type }.singleOrNull()
    if (component == null) {
        patchLog.warning("$PATCH: found ${components.size} components naming \"$IMMERSIVE_POST\" with one text field, " +
            "so Plain post text leaves a post on a colored background at its size")
        return
    }
    val text = textFields(component).single()
    val found = mutableListOf<BackgroundSize>()
    classDefForEachReferencing(types = listOf(component.type)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.mapNotNullTo(found) { backgroundSize(it, text) }
    }
    val size = found.distinctBy { "${it.method.definingClass}->${it.method.name}${it.method.parameterTypes}@${it.index}" }.singleOrNull()
    if (size == null) {
        patchLog.warning("$PATCH: found ${found.size} places a colored background post's size is set, " +
            "so Plain post text leaves its size as it is")
        return
    }
    val method = mutableClassDefBy(size.method.definingClass).findMutableMethodOf(size.method)
    if (size.outlined != null) {
        method.writeOutPlainSize(size, size.outlined)
        return
    }
    method.addInstructionsAtControlFlowLabel(
        size.index,
        """
            invoke-static/range { v${size.register} .. v${size.register} }, $PLAIN_BACKGROUND_SIZE
            move-result-object v${size.register}
        """,
    )
}

/**
 * Writes [sizer]'s steps out in place of the call at [site], with the boxed size going through the
 * extension before it's handed over. Everything else sized by that static stays Facebook's. The style's
 * register carries the size, so it has to be done with after the call.
 */
private fun MutableMethod.writeOutPlainSize(site: BackgroundSize, sizer: OutlinedSizer) {
    val (sizes, style, builder) = passedRegisters(getInstruction(site.index))
    if (style in RegisterLiveness.of(this).liveInto(site.index + 1) || style == sizes || style == builder) {
        patchLog.warning("$PATCH: a colored background post's text style is read again after it's sized, " +
            "so Plain post text leaves its size as it is")
        return
    }
    replaceInstruction(site.index, "invoke-virtual { v$sizes, v$style }, ${sizer.size}")
    addInstructions(
        site.index + 1,
        """
            move-result v$style
            invoke-static { v$style }, $FLOAT_OF
            move-result-object v$style
            invoke-static { v$style }, $PLAIN_BACKGROUND_SIZE
            move-result-object v$style
            invoke-virtual { v$builder, v$style }, ${sizer.set}
        """,
    )
}

// The reference index narrows the scan with 16-bit keys. A hit alone can be a hash
// collision, and without the index every class reaches the visitor.
internal fun isPostComponent(owner: ClassDef, name: String) =
    !owner.type.startsWith(EXTENSION_CLASSES) && owner.methods.any { loadsString(it, name) }

/** The name Facebook's component for a text post in its immersive look gives itself. */
internal const val IMMERSIVE_TEXT_POST = "FDSImmersivePostTextPost"
internal const val PLAIN_TEXT_POST_STYLE = "$FULL_POST_TEXT->plainTextPostStyle(Ljava/lang/Object;)Ljava/lang/Object;"
/** Facebook's body text style, by the name its style set keeps. */
internal const val BODY_STYLE = "BODY_3"

/** Where a text post's style is loaded into the call that sizes the text by it: [index] loads it into [register], of [type]. */
internal class TextPostStyle(val index: Int, val register: Int, val type: String)

/** The registers [instruction] passes to its call, in order. */
internal fun passedRegisters(instruction: Instruction): List<Int> = when (instruction) {
    is FiveRegisterInstruction -> listOf(instruction.registerC, instruction.registerD, instruction.registerE,
        instruction.registerF, instruction.registerG).take(instruction.registerCount)
    is RegisterRangeInstruction -> (instruction.startRegister until instruction.startRegister + instruction.registerCount).toList()
    else -> emptyList()
}

/**
 * Where [method] loads a text style straight into the call that sizes a text by it: a static field
 * of a style set of its own type ([isEnum]) read with sget-object, and right after it a call returning a
 * float that takes that type and is handed the register. Facebook's immersive text post (589
 * `LX/0VF1;`, 590 arm64 `LX/0HZm;`) loads its headline style there for a post under 164 characters
 * and its body style for a longer one (590 hands both to its own static `A07`, 589 sizes the
 * headline inline with `LX/02Lk;->A05` and the body in its static `A07`). An Android 9 build hands each
 * to a static [outlined] knows, which sizes the text itself.
 */
internal fun textPostStyles(
    method: Method,
    isEnum: (String) -> Boolean,
    outlined: (MethodReference) -> OutlinedSizer? = ::outlinedSizer,
): List<TextPostStyle> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    return code.indices.mapNotNull { at ->
        if (code[at].opcode != Opcode.SGET_OBJECT) return@mapNotNull null
        val field = (code[at] as ReferenceInstruction).reference as FieldReference
        if (field.definingClass != field.type || !isEnum(field.type)) return@mapNotNull null
        val register = (code[at] as OneRegisterInstruction).registerA
        val call = code.getOrNull(at + 1) ?: return@mapNotNull null
        val sizer = (call as? ReferenceInstruction)?.reference as? MethodReference ?: return@mapNotNull null
        if (sizer.parameterTypes.none { it.toString() == field.type }) return@mapNotNull null
        if (register !in passedRegisters(call)) return@mapNotNull null
        if (sizer.returnType != "F" && (call.opcode != Opcode.INVOKE_STATIC || outlined(sizer) == null)) return@mapNotNull null
        TextPostStyle(at, register, field.type)
    }
}

/**
 * Plain post text's style for a short text post in Facebook's immersive look (discussion #639,
 * 2026-12-18): the immersive post draws its text part with the component naming itself
 * [IMMERSIVE_TEXT_POST], which sizes a post under 164 characters by a headline style, big and bold.
 * Each style it loads goes through the extension right before it's sized, and the extension answers
 * the body style for a headline one, the style the same component gives a longer post.
 */
internal fun addPlainTextPostStyle() {
    val components = mutableListOf<ClassDef>()
    classDefForEachReferencing(strings = listOf(IMMERSIVE_TEXT_POST)) { classDef ->
        if (isPostComponent(classDef, IMMERSIVE_TEXT_POST)) components += classDef
    }
    val component = components.distinctBy { it.type }.singleOrNull()
    if (component == null) {
        patchLog.warning("$PATCH: found ${components.size} components naming \"$IMMERSIVE_TEXT_POST\", " +
            "so Plain post text leaves a short text post in its big text")
        return
    }
    val found = component.methods.associateWith { textPostStyles(it, ::isTextStyleSet) }.filterValues { it.isNotEmpty() }
    if (found.isEmpty()) {
        patchLog.warning("$PATCH: ${component.type} loads no text style into a sizer, so Plain post text leaves a short " +
            "text post in its big text")
        return
    }
    plainTextPostStyles(component.type, found)
}

/** Whether [type] is Facebook's text style set, an enum naming BODY_3, and not the size tokens loaded the same way. */
private fun isTextStyleSet(type: String) = classDefByOrNull(type)?.let { styles ->
    AccessFlags.ENUM.isSet(styles.accessFlags) && styles.methods.any { it.name == "<clinit>" && loadsString(it, BODY_STYLE) }
} == true

/** Sends each style [found] in [component]'s methods through the extension right after it's loaded. */
private fun plainTextPostStyles(component: String, found: Map<Method, List<TextPostStyle>>) {
    val mutable = mutableClassDefBy(component)
    for ((method, styles) in found) {
        val patched = mutable.findMutableMethodOf(method)
        // From the last to the first, so each index still points at its own load.
        for (style in styles.sortedByDescending { it.index }) {
            patched.addInstructions(
                style.index + 1,
                """
                    invoke-static/range { v${style.register} .. v${style.register} }, $PLAIN_TEXT_POST_STYLE
                    move-result-object v${style.register}
                    check-cast v${style.register}, ${style.type}
                """,
            )
        }
    }
}

/**
 * The feed's text cut: its method, where the hook goes (right after the cut's answer lands), the
 * answer's register, and the story's register and the props field it's read from.
 */
internal class TextCut(val method: Method, val hookIndex: Int, val register: Int, val story: Int, val storyField: FieldReference)

private fun cutsText(reference: MethodReference) =
    reference.returnType == SPANNABLE_STRING && reference.parameterTypes.firstOrNull()?.toString() == CHARACTER_STYLE

/** A method shaped like the cut's caller: Spannable back, the text and the See more style in. */
internal fun cutShaped(method: Method) = callerShaped(method) && method.containsLiteralInstruction(LINE_LIMIT_KEY)

/** [cutShaped] but for the line limit: whether [method] has the shape of the cut's caller. */
internal fun callerShaped(method: Method) =
    method.returnType == SPANNABLE && method.parameterTypes.size >= 2 &&
        method.parameterTypes[0].toString() == SPANNABLE && method.parameterTypes[1].toString() == CHARACTER_STYLE &&
        method.implementation != null

private val WRAPPER_CALLS = setOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE)

/**
 * The call [method] hands its text to the cut through, when it's shaped like the cut's caller but
 * reads no line limit itself: 588's Android 9 build moves the cut out of the builder
 * (`LX/0474;->A07`) into a virtual method of another class (`LX/047J;->A06`), which reads the line
 * limit, makes the config and cuts once, and the builder keeps that one call. The call has to be
 * the method's only virtual call cutting text, to a method [resolve] finds, not static, that reads
 * [LINE_LIMIT_KEY]. Null for any other method.
 */
internal fun wrappedCut(method: Method, resolve: (MethodReference) -> Method?): MethodReference? {
    if (!callerShaped(method) || method.containsLiteralInstruction(LINE_LIMIT_KEY)) return null
    val calls = method.implementation!!.instructions.filter { it.opcode in WRAPPER_CALLS }
        .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
        .filter(::cutsText).distinctBy { it.toString() }
    val call = calls.singleOrNull() ?: return null
    val cutter = resolve(call) ?: return null
    if (AccessFlags.STATIC.isSet(cutter.accessFlags) || cutter.implementation == null) return null
    return call.takeIf { cutter.containsLiteralInstruction(LINE_LIMIT_KEY) }
}

/** [wrappedCut] in this build: the virtual call [builder] cuts its text through, or null where it cuts it itself. */
internal fun wrappedCutOf(builder: Method): MethodReference? =
    wrappedCut(builder) { call -> classDefByOrNull(call.definingClass)?.let { resolveCalled(it, call) } }

/** Whether [instruction] writes [register]. */
internal fun writes(instruction: Instruction, register: Int): Boolean {
    val target = (instruction as? OneRegisterInstruction)?.registerA ?: return false
    return (instruction.opcode.setsRegister() && target == register) ||
        (instruction.opcode.setsWideRegister() && target + 1 == register)
}

/** Where control can go in [code]: each instruction's next ones, by index. */
private class Flow(private val code: List<Instruction>, private val where: String) {
    private val addresses = code.runningFold(0) { address, instruction -> address + instruction.codeUnits }
    private val byAddress = addresses.withIndex().associate { it.value to it.index }

    private fun at(index: Int, offset: Int) = byAddress[addresses[index] + offset]
        ?: refuse("$where branches into the middle of an instruction")

    /** The instructions control can go to from [index]: the next one, and its branch's targets. */
    fun next(index: Int): List<Int> {
        val instruction = code[index]
        val opcode = instruction.opcode
        return when {
            opcode in RETURNS || opcode == Opcode.THROW -> emptyList()
            opcode in SWITCHES -> {
                val payload = code[at(index, (instruction as OffsetInstruction).codeOffset)] as SwitchPayload
                payload.switchElements.map { at(index, it.offset) } + (index + 1)
            }
            opcode.format in GOTOS -> listOf(at(index, (instruction as OffsetInstruction).codeOffset))
            instruction is OffsetInstruction && opcode != Opcode.FILL_ARRAY_DATA ->
                listOf(at(index, instruction.codeOffset), index + 1)
            else -> listOf(index + 1)
        }
    }

    /** The instructions some branch jumps to. */
    val targets: Set<Int> by lazy { code.indices.flatMap { index -> next(index) - (index + 1) }.toSet() }

    /** The instructions control can reach [index] from: [index] itself only when it's on a loop. */
    fun leadingTo(index: Int): Set<Int> {
        val successors = code.indices.map(::next)
        val leading = mutableSetOf<Int>()
        do {
            val grown = code.indices.filter { from ->
                from !in leading && successors[from].any { it == index || it in leading }
            }
            leading += grown
        } while (grown.isNotEmpty())
        return leading
    }
}

/**
 * Refuses unless no way on from [index] of [method] reads [register] before writing it, so a hook may
 * change it right before [index] (or right after it, where [index] doesn't read it). The handlers of a
 * try [index] sits in count as ways on: if it throws after the hook changed the register, the handler
 * sees the hook's value. RegisterLiveness follows those handlers, which a plain walk of the branches
 * doesn't.
 */
private fun requireDeadAfter(method: Method, index: Int, register: Int, where: String) {
    val flow = try {
        ControlFlow.of(method)
    } catch (broken: IllegalArgumentException) {
        refuse("$where can't be read: ${broken.message}")
    }
    val liveness = RegisterLiveness.of(method)
    if (flow.normal[index].isEmpty() && flow.instructions[index].opcode.canContinue()) {
        refuse("$where runs off its end after its state is set")
    }
    if ((flow.normal[index] + flow.exceptional[index]).any { register in liveness.liveInto(it) }) {
        refuse("$where uses v$register after its state is set")
    }
}

/**
 * Reads the cut out of [method]. Refuses unless every call of the helper (a static call answering a
 * SpannableString from a CharacterStyle first) keeps its answer right after it and goes on to one
 * branch on that answer being null, the split between text that fits and cut text: right after the
 * answer, or by a goto there. 585 and 586 cut once; 587 cuts in two places (`LX/03GO;->A06`, the
 * line-limit cut jumping back to the other's null check), so the hook goes at that branch, at its
 * label, and nothing else may reach it.
 * The story is the one register cast to [GRAPHQL_STORY] right after it's read from the post's props,
 * and every way to the cut gets its value from that cast, so it still holds the story there (586's
 * Android 9 build reuses the register after the cut, `LX/042d;->A06` v0).
 * With [wrapper] ([wrappedCut], 588's Android 9 build), the calls of it count as the cut too.
 */
internal fun textCut(method: Method, wrapper: MethodReference? = null): TextCut {
    val code = method.implementation!!.instructions.toList()
    val where = "${method.definingClass}->${method.name}"
    val calls = code.indices.filter { index ->
        val instruction = code[index]
        val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        ((instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE) &&
            reference?.let(::cutsText) == true) ||
            (wrapper != null && instruction.opcode in WRAPPER_CALLS && reference?.toString() == wrapper.toString())
    }
    if (calls.isEmpty()) refuse("expected a call cutting the text in $where, found 0")
    val flow = Flow(code, where)
    // Each cut's branch and answer register, and the instruction that goes on to that branch.
    val ways = calls.map { call ->
        val answer = code.getOrNull(call + 1)
        if (answer?.opcode != Opcode.MOVE_RESULT_OBJECT) refuse("the cut text in $where isn't kept right after its call at $call")
        val after = code.getOrNull(call + 2)
        val branch = if (after?.opcode?.format in GOTOS) flow.next(call + 2).single() else call + 2
        Triple(branch, (answer as OneRegisterInstruction).registerA, if (branch == call + 2) call + 1 else call + 2)
    }
    val (branch, register) = ways.map { it.first to it.second }.distinct().singleOrNull()
        ?: refuse("the ${calls.size} cuts in $where don't go on to one place: ${ways.map { it.first to it.second }}")
    val test = code.getOrNull(branch)
    if (test?.opcode != Opcode.IF_EQZ || (test as OneRegisterInstruction).registerA != register) {
        refuse("$where doesn't branch on the cut text in v$register right after it")
    }
    val leading = code.indices.filter { branch in flow.next(it) }.toSet()
    if (leading != ways.map { it.third }.toSet()) {
        refuse("$where reaches its null check on the cut text from $leading, not only from its cuts")
    }

    val casts = code.indices.filter { index ->
        code[index].opcode == Opcode.CHECK_CAST &&
            ((code[index] as ReferenceInstruction).reference as TypeReference).type == GRAPHQL_STORY
    }
    val cast = casts.singleOrNull() ?: refuse("expected one cast to the story in $where, found ${casts.size}")
    val story = (code[cast] as OneRegisterInstruction).registerA
    val read = code.getOrNull(cast - 1)
    if (read?.opcode != Opcode.IGET_OBJECT || (read as OneRegisterInstruction).registerA != story) {
        refuse("the story in $where isn't read from the post's props right before its cast")
    }
    val storyField = (read as ReferenceInstruction).reference as FieldReference
    val reaching = method.writersReaching(branch, story)
    if (reaching != listOf(cast)) refuse("$where's v$story reaches its cut written at $reaching, not only by the story's cast at $cast")
    if (story > 15 || register > 15) refuse("the cut's v$register or the story's v$story in $where is past v15")
    return TextCut(method, branch, register, story, storyField)
}

/**
 * The one method shaped like the cut's caller that reads the line limit: Facebook's builder of a post's text.
 * Where none reads it, the one that cuts through a method reading it ([wrappedCut], 588's Android 9 build).
 */
internal fun findPostTextBuilder(patch: String): Method {
    val methods = mutableListOf<Method>()
    val callers = mutableListOf<Method>()
    classDefForEachReferencing(types = listOf(CHARACTER_STYLE)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.filterTo(methods, ::cutShaped)
        classDef.methods.filterTo(callers, ::callerShaped)
    }
    if (methods.isEmpty()) methods += callers.filter { wrappedCutOf(it) != null }
    return methods.singleOrNull()
        ?: throw PatchException("$patch: expected one method building a post's text to its line limit, found ${methods.size}")
}

/** The method that cuts [builder]'s text: the builder itself, or the method it hands the text to ([wrappedCut]). */
internal fun postTextCutter(builder: Method, patch: String): Method {
    val call = wrappedCutOf(builder) ?: return builder
    return classDefByOrNull(call.definingClass)?.let { resolveCalled(it, call) }
        ?: throw PatchException("$patch: ${call.definingClass} isn't in this build")
}

/**
 * Where a feed post's "allow truncation" is set: [first] sets its first value at [firstIndex] from
 * [firstValue], and [tap] sets each flip at [tapIndex] from [tapValue], with the post's props in
 * [props].
 */
internal class Fold(
    val first: Method,
    val firstIndex: Int,
    val firstValue: Int,
    val tap: Method,
    val tapIndex: Int,
    val tapValue: Int,
    val props: Int,
)

/** The boolean field [instruction] sets, or null. */
private fun booleanSet(instruction: Instruction): FieldReference? {
    if (instruction.opcode != Opcode.IPUT_BOOLEAN) return null
    return ((instruction as ReferenceInstruction).reference as FieldReference).takeIf { it.type == "Z" }
}

/**
 * Where [method] flips [field] on a tap: each store of it that comes after a read of it and a cast to
 * the post's props ([propsType]), in that order.
 */
private fun flipsOf(method: Method, field: FieldReference, propsType: String): List<Int> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    val key = field.toString()
    val read = code.indexOfFirst {
        it.opcode == Opcode.IGET_BOOLEAN && (it as ReferenceInstruction).reference.toString() == key
    }
    if (read < 0) return emptyList()
    val cast = (read + 1 until code.size).firstOrNull { index ->
        code[index].opcode == Opcode.CHECK_CAST && ((code[index] as ReferenceInstruction).reference as TypeReference).type == propsType
    } ?: return emptyList()
    return (cast + 1 until code.size).filter { booleanSet(code[it])?.toString() == key }
}

/**
 * The components named right after each [toggle] in [method]: a const-class straight after the
 * string's load or, where it asks a string table for it as 586 also does (`LX/040m;->A19` arm64),
 * straight after the table's answer is moved into its register.
 */
internal fun toggled(method: Method, toggle: String = TOGGLE): List<String> {
    val code = method.implementation!!.instructions.toList()
    val resolve: (MethodReference) -> Method? = { call -> classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) } }
    return code.indices.mapNotNull { index ->
        when {
            ((code[index] as? ReferenceInstruction)?.reference as? StringReference)?.string == toggle -> index + 1
            tableStringAt(code, index, resolve) == toggle ->
                if (code.getOrNull(index + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT) index + 2 else index + 1
            else -> null
        }
    }.map { at ->
        val named = code.getOrNull(at)
        if (named?.opcode != Opcode.CONST_CLASS) refuse("${method.definingClass}->${method.name} names no component after \"$toggle\"")
        ((named as ReferenceInstruction).reference as TypeReference).type
    }
}

/**
 * The methods sending [toggle]: those loading it and, once Redex moves it into a string table as 586
 * does with [TOGGLE] (`LX/01AE;->A00` arm64), those asking the table for it, never the table itself.
 */
internal fun sendersOf(toggle: String) = methodsNaming(toggle) { !isStringTable(it) }

/**
 * Whether [method] loads [string]. Facebook 585 loads both of [TOGGLE]'s with const-string/jumbo,
 * which indexOfFirstStringInstruction doesn't match, so any string load counts.
 */
internal fun loadsString(method: Method, string: String) = method.readOnly().implementation?.instructions?.any {
    ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == string
} == true

/** Methods outside the extension that load [string]. */
internal fun methodsWithString(string: String): List<Method> {
    val methods = mutableListOf<Method>()
    classDefForEachReferencing(strings = listOf(string)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.filterTo(methods) { loadsString(it, string) }
    }
    return methods
}

/**
 * Finds the post state's "allow truncation". The component is the class named right after [TOGGLE]
 * wherever it's sent, and its method naming [COMPONENT_SPEC] sets its state's first values. Of those,
 * the one a method of the state's class flips on a tap (it reads it, casts the post's props, then
 * stores it) is the one. The props cast is the only write of its register but for the read right
 * before it, so it still holds the props at the store, and the hook goes after the store.
 */
internal fun findFold(storyField: FieldReference): Fold {
    val components = sendersOf(TOGGLE).flatMap { toggled(it) }.toSet()
    val component = components.singleOrNull()
        ?: refuse("expected one component named after \"$TOGGLE\", found ${components.size}")
    val firsts = methodsWithString(COMPONENT_SPEC).filter { it.definingClass == component }
    val first = firsts.singleOrNull()
        ?: refuse("expected one method of $component naming \"$COMPONENT_SPEC\", found ${firsts.size}")
    val firstCode = first.implementation!!.instructions.toList()
    val places = firstCode.indices.flatMap { index ->
        val field = booleanSet(firstCode[index])?.takeIf { it.definingClass != component } ?: return@flatMap emptyList()
        classDefByOrNull(field.definingClass)?.methods?.toList().orEmpty().flatMap { method ->
            flipsOf(method, field, storyField.definingClass).map { Triple(index, method, it) }
        }
    }
    val (firstIndex, tap, tapIndex) = places.singleOrNull()
        ?: refuse("expected one state $component starts that a tap on a post flips, found ${places.size}")

    val firstWhere = "${first.definingClass}->${first.name}"
    val firstValue = (firstCode[firstIndex] as TwoRegisterInstruction).registerA
    if (firstIndex in Flow(firstCode, firstWhere).targets) refuse("$firstWhere jumps straight to where its first state is set")
    requireDeadAfter(first, firstIndex, firstValue, firstWhere)

    val tapCode = tap.implementation!!.instructions.toList()
    val tapWhere = "${tap.definingClass}->${tap.name}"
    val set = tapCode[tapIndex] as TwoRegisterInstruction
    val cast = (tapIndex - 1 downTo 0).first { index ->
        tapCode[index].opcode == Opcode.CHECK_CAST &&
            ((tapCode[index] as ReferenceInstruction).reference as TypeReference).type == storyField.definingClass
    }
    val props = (tapCode[cast] as OneRegisterInstruction).registerA
    val written = tapCode.indices.filter { it != cast && it != cast - 1 && writes(tapCode[it], props) }
    if (written.isNotEmpty()) refuse("$tapWhere writes its post props' v$props again at $written")
    if (props == set.registerA || props == set.registerB) refuse("$tapWhere sets its state from its post props")
    if (tapIndex + 1 in Flow(tapCode, tapWhere).targets) refuse("$tapWhere jumps straight past where its state is set")
    requireDeadAfter(tap, tapIndex, props, tapWhere)
    if (props > 15 || set.registerA > 15) refuse("$tapWhere keeps its props v$props or state v${set.registerA} past v15")
    return Fold(first, firstIndex, firstValue, tap, tapIndex, set.registerA, props)
}

/** Where a reel caption's first "expanded" is read: instruction [index] of [method] reads the component's prop into [register]. */
internal class CaptionStart(val method: Method, val index: Int, val register: Int)

/** Whether [instruction] calls [reference]. */
private fun calls(instruction: Instruction, reference: String) =
    instruction.opcode in INVOKES && (instruction as ReferenceInstruction).reference.toString() == reference

private val INVOKES = setOf(
    Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_SUPER, Opcode.INVOKE_DIRECT, Opcode.INVOKE_STATIC, Opcode.INVOKE_INTERFACE,
    Opcode.INVOKE_VIRTUAL_RANGE, Opcode.INVOKE_SUPER_RANGE, Opcode.INVOKE_DIRECT_RANGE, Opcode.INVOKE_STATIC_RANGE,
    Opcode.INVOKE_INTERFACE_RANGE,
)

/** The first register [instruction] hands its call, or null. */
internal fun firstArgument(instruction: Instruction): Int? = when (instruction) {
    is RegisterRangeInstruction -> instruction.startRegister.takeIf { instruction.registerCount > 0 }
    is FiveRegisterInstruction -> instruction.registerC.takeIf { instruction.registerCount > 0 }
    else -> null
}

/**
 * Whether [register] holds the boolean [field] right before instruction [at]: read straight into it,
 * or passed through the `Boolean` it was boxed in.
 */
private fun holdsField(code: List<Instruction>, at: Int, register: Int, field: String): Boolean {
    val write = (at - 1 downTo 0).firstOrNull { writes(code[it], register) } ?: return false
    val source = code[write]
    if (source.opcode == Opcode.IGET_BOOLEAN) return (source as ReferenceInstruction).reference.toString() == field
    if ((source.opcode != Opcode.MOVE_RESULT && source.opcode != Opcode.MOVE_RESULT_OBJECT) || write == 0) return false
    val call = code[write - 1]
    if (!calls(call, BOOLEAN_VALUE) && !calls(call, BOOLEAN_OF)) return false
    return holdsField(code, write - 1, firstArgument(call) ?: return false, field)
}

/**
 * Whether [method] is a state update toggling [field]: it stores the field and flips the field's own
 * value with `xor 1`. 588's state class runs all its updates in one method (`LX/09Os;->A01`), which
 * reads and stores its other booleans too, so the `xor` has to start from this one. 589 flips it in
 * an outlined static ([flipsBoxed]) that [outlined] reads.
 */
private fun toggles(method: Method, field: String, outlined: (MethodReference) -> Method?): Boolean {
    val code = method.implementation?.instructions?.toList() ?: return false
    if (code.none { it.opcode == Opcode.IPUT_BOOLEAN && (it as ReferenceInstruction).reference.toString() == field }) return false
    return code.indices.any { at ->
        val flip = code[at]
        val flipped = when {
            flip.opcode == Opcode.XOR_INT_LIT8 && (flip as NarrowLiteralInstruction).narrowLiteral == 1 ->
                (flip as TwoRegisterInstruction).registerB
            flipsBoxed(flip, outlined) -> firstArgument(flip)
            else -> null
        }
        flipped != null && holdsField(code, at, flipped, field)
    }
}

/**
 * Whether [instruction] calls a static `(Z)Boolean` whose body ([outlined]) boxes its parameter
 * flipped: `xor 1` of it, `Boolean.valueOf` of that and its answer returned, the helper Redex
 * outlines a flip and its boxing into (589 `LX/07cJ;->A0l`).
 */
private fun flipsBoxed(instruction: Instruction, outlined: (MethodReference) -> Method?): Boolean {
    if (instruction.opcode != Opcode.INVOKE_STATIC) return false
    val call = (instruction as ReferenceInstruction).reference as? MethodReference ?: return false
    if (call.returnType != BOOLEAN || call.parameterTypes.map(CharSequence::toString) != listOf("Z")) return false
    val body = outlined(call)?.implementation ?: return false
    val code = body.instructions.toList()
    val parameter = body.registerCount - 1
    val flip = code.getOrNull(0) as? TwoRegisterInstruction ?: return false
    val boxed = code.getOrNull(2) as? OneRegisterInstruction ?: return false
    return code.size == 4 && code[0].opcode == Opcode.XOR_INT_LIT8 && (code[0] as NarrowLiteralInstruction).narrowLiteral == 1 &&
        flip.registerB == parameter && calls(code[1], BOOLEAN_OF) && firstArgument(code[1]) == flip.registerA &&
        code[2].opcode == Opcode.MOVE_RESULT_OBJECT && code[3].opcode == Opcode.RETURN_OBJECT &&
        (code[3] as OneRegisterInstruction).registerA == boxed.registerA
}

/**
 * Finds a reel caption's first "expanded". The component is the class named right after
 * [CAPTION_TOGGLE] wherever it's sent, and one of its methods sets its state's first values. The
 * caption's "expanded" is the one boolean stored there straight from a Boolean's `booleanValue()`,
 * into a field a method of the state's class reads, flips (`xor 1`) and stores. That Boolean is the
 * one `Boolean.valueOf` boxed last before it, and what it boxes starts as the one boolean prop of the
 * component read into it, right there or through the move after it (588 reads four of them here). The
 * hook goes right after that read, so Facebook's own memory of a caption tapped before, which may
 * replace it, still wins.
 *
 * 588's Android 9 build outlines both halves. The component unboxes through a static `(holder)Z`
 * (`LX/07hp;->A1T`) that reads the holder's one object, and the boxing happens in the spec method
 * the component hands its holders and props to (`LX/09TV;->A03`), which stores
 * `Boolean.valueOf` of one boolean parameter into that holder. The prop is the component field the
 * component reads into the argument it hands there, through the moves in between.
 */
internal fun findCaptionStart(): CaptionStart {
    val components = sendersOf(CAPTION_TOGGLE).flatMap { toggled(it, CAPTION_TOGGLE) }.toSet()
    val component = components.singleOrNull()
        ?: refuse("expected one component named after \"$CAPTION_TOGGLE\", found ${components.size}")
    val owner = classDefByOrNull(component) ?: refuse("$component isn't in this build")
    val unboxings = mutableMapOf<String, FieldReference?>()
    val unboxed = owner.methods.flatMap { method ->
        val code = method.implementation?.instructions?.toList() ?: return@flatMap emptyList()
        code.indices.filter { index ->
            booleanSet(code[index])?.takeIf { it.definingClass != component } != null &&
                index >= 2 && (calls(code[index - 2], BOOLEAN_VALUE) || outlinedUnboxing(code[index - 2], unboxings) != null) &&
                code[index - 1].opcode == Opcode.MOVE_RESULT &&
                (code[index - 1] as OneRegisterInstruction).registerA == (code[index] as TwoRegisterInstruction).registerA
        }.map { method to it }
    }
    val stores = unboxed.filter { (method, index) ->
        val field = booleanSet(method.implementation!!.instructions.elementAt(index))!!
        classDefByOrNull(field.definingClass)?.methods?.any { method ->
            toggles(method, field.toString()) { call ->
                classDefByOrNull(call.definingClass)?.methods?.singleOrNull {
                    it.name == call.name && it.returnType == call.returnType &&
                        it.parameterTypes.map(CharSequence::toString) == call.parameterTypes.map(CharSequence::toString)
                }
            }
        } == true
    }
    val (method, store) = stores.singleOrNull() ?: refuse(
        "expected one state $component starts from a Boolean that its state class flips, found ${stores.size} of " +
            unboxed.joinToString(prefix = "${unboxed.size} unboxed (", postfix = ")") { (method, index) ->
                booleanSet(method.implementation!!.instructions.elementAt(index)).toString()
            },
    )
    val code = method.implementation!!.instructions.toList()
    val where = "${method.definingClass}->${method.name}"
    val boxed = firstArgument(code[store - 2]) ?: refuse("$where unboxes no register before its caption state")
    val holderField = outlinedUnboxing(code[store - 2], unboxings)
    if (holderField != null) {
        val read = outlinedCaptionProp(method, code, store - 2, boxed, holderField, component, where)
        if (read + 1 in Flow(code, where).targets) refuse("$where jumps straight past where it reads its caption prop")
        return CaptionStart(method, read, (code[read] as TwoRegisterInstruction).registerA)
    }
    val boxing = (store - 3 downTo 1).firstOrNull { writes(code[it], boxed) }
    if (boxing == null || code[boxing].opcode != Opcode.MOVE_RESULT_OBJECT || !calls(code[boxing - 1], BOOLEAN_OF)) {
        refuse("$where doesn't box its caption state with Boolean.valueOf")
    }
    val value = firstArgument(code[boxing - 1])!!
    val props = code.indices.filter { index ->
        val instruction = code[index]
        if (instruction.opcode != Opcode.IGET_BOOLEAN ||
            ((instruction as ReferenceInstruction).reference as FieldReference).definingClass != component
        ) return@filter false
        val register = (instruction as TwoRegisterInstruction).registerA
        val next = code.getOrNull(index + 1)
        register == value || (next != null && next.opcode in MOVES &&
            (next as TwoRegisterInstruction).registerB == register && next.registerA == value)
    }
    val read = props.singleOrNull()
        ?: refuse("expected $where to read one boolean prop of $component into its first state's v$value, found ${props.size}")
    val register = (code[read] as TwoRegisterInstruction).registerA
    if (read + 1 in Flow(code, where).targets) refuse("$where jumps straight past where it reads its caption prop")
    return CaptionStart(method, read, register)
}

/**
 * The holder field [instruction] unboxes when it calls an outlined `booleanValue()` (588 Android 9's
 * `LX/07hp;->A1T`): a static `(holder)Z` that reads the holder's one object, casts it to Boolean and
 * answers its `booleanValue()`. Null for any other instruction. [seen] keeps each callee's answer.
 */
private fun outlinedUnboxing(instruction: Instruction, seen: MutableMap<String, FieldReference?>): FieldReference? {
    if (instruction.opcode != Opcode.INVOKE_STATIC && instruction.opcode != Opcode.INVOKE_STATIC_RANGE) return null
    val call = (instruction as ReferenceInstruction).reference as MethodReference
    if (call.returnType != "Z" || call.parameterTypes.size != 1) return null
    return seen.getOrPut(call.toString()) {
        val helper = classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) } ?: return@getOrPut null
        val code = helper.implementation?.instructions?.filter { it.opcode != Opcode.NOP } ?: return@getOrPut null
        if (code.map { it.opcode } != listOf(Opcode.IGET_OBJECT, Opcode.CHECK_CAST, Opcode.INVOKE_VIRTUAL, Opcode.MOVE_RESULT, Opcode.RETURN)) {
            return@getOrPut null
        }
        val read = code[0] as TwoRegisterInstruction
        val holder = helper.implementation!!.registerCount - 1
        if (read.registerB != holder || ((code[1] as ReferenceInstruction).reference as TypeReference).type != BOOLEAN ||
            (code[1] as OneRegisterInstruction).registerA != read.registerA || !calls(code[2], BOOLEAN_VALUE) ||
            firstArgument(code[2]) != read.registerA ||
            (code[3] as OneRegisterInstruction).registerA != (code[4] as OneRegisterInstruction).registerA
        ) return@getOrPut null
        (read as ReferenceInstruction).reference as FieldReference
    }
}

/**
 * The index in the outlined component's [method] where it reads the caption's prop: [code] unboxes
 * holder v[holder] at [unbox], an earlier call hands that holder to the spec method that stores
 * `Boolean.valueOf` of one of its boolean parameters into [holderField], and the argument the
 * component hands for that parameter comes, through moves only, from one boolean field of [component].
 */
private fun outlinedCaptionProp(
    method: Method,
    code: List<Instruction>,
    unbox: Int,
    holder: Int,
    holderField: FieldReference,
    component: String,
    where: String,
): Int {
    val handed = (0 until unbox).mapNotNull { index ->
        val call = code[index]
        if (call.opcode !in INVOKES) return@mapNotNull null
        val reference = (call as ReferenceInstruction).reference as MethodReference
        if (reference.name == "<init>") return@mapNotNull null
        val registers = arguments(call)
        val position = registers.indexOf(holder).takeIf { it >= 0 } ?: return@mapNotNull null
        val spec = classDefByOrNull(reference.definingClass)?.let { resolveCalled(it, reference) } ?: return@mapNotNull null
        boxedParameter(spec, registers.size, position, holderField)?.let { index to registers[it] }
    }
    val (call, value) = handed.singleOrNull()
        ?: refuse("expected $where to hand its caption holder v$holder to one method that boxes a parameter into it, found ${handed.size}")
    var at = call
    var register = value
    repeat(8) {
        val writer = method.writersReaching(at, register).singleOrNull()?.takeIf { it >= 0 }
            ?: refuse("$where hands its caption prop in v$register from more than one place")
        val instruction = code[writer]
        when {
            instruction.opcode == Opcode.IGET_BOOLEAN &&
                ((instruction as ReferenceInstruction).reference as FieldReference).definingClass == component -> return writer
            instruction.opcode in MOVES -> {
                at = writer
                register = (instruction as TwoRegisterInstruction).registerB
            }
            else -> refuse("$where hands its caption state a v$register that isn't a prop of $component")
        }
    }
    refuse("$where moves its caption prop around more than eight times")
}

/**
 * The argument position of the boolean parameter [spec] boxes into [holderField] of the holder it gets
 * at argument [position], counting `this` and each register of a wide parameter, or null. The store
 * has to be the one into that holder, its value a `Boolean.valueOf` and the boxed boolean the
 * parameter's own value on at least one way in.
 */
private fun boxedParameter(spec: Method, count: Int, position: Int, holderField: FieldReference): Int? {
    val code = spec.implementation?.instructions?.toList() ?: return null
    val first = spec.implementation!!.registerCount - count
    val holder = first + position
    val stores = code.indices.filter { at ->
        val store = code[at]
        store.opcode == Opcode.IPUT_OBJECT && (store as ReferenceInstruction).reference.toString() == holderField.toString() &&
            heldFrom(spec, code, at, (store as TwoRegisterInstruction).registerB, holder)
    }
    val store = stores.singleOrNull() ?: return null
    val boxing = spec.writersReaching(store, (code[store] as TwoRegisterInstruction).registerA).singleOrNull()
        ?.takeIf { it > 0 } ?: return null
    if (code[boxing].opcode != Opcode.MOVE_RESULT_OBJECT || !calls(code[boxing - 1], BOOLEAN_OF)) return null
    val boxed = firstArgument(code[boxing - 1]) ?: return null
    if (boxed < first || -1 !in spec.writersReaching(boxing - 1, boxed)) return null
    return (boxed - first).takeIf { it in 0 until count }
}

/** Whether [register] holds the parameter in [parameter] as [method] got it at [at], itself or through one move. */
private fun heldFrom(method: Method, code: List<Instruction>, at: Int, register: Int, parameter: Int): Boolean {
    if (register == parameter) return method.writersReaching(at, register) == listOf(-1)
    val move = method.writersReaching(at, register).singleOrNull()?.takeIf { it >= 0 } ?: return false
    val instruction = code[move]
    return instruction.opcode in OBJECT_MOVES && (instruction as TwoRegisterInstruction).registerB == parameter &&
        method.writersReaching(move, parameter) == listOf(-1)
}

private val MOVES = setOf(Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16)

private val OBJECT_MOVES = setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16)

internal const val CAPTION_BACKDROP = "Lapp/morphe/extension/facebook/feed/CaptionBackdrop;"

/** The helper the dark box adds to the class of the method that builds a reel caption's text. */
internal const val BACKDROP_HELPER = "hushfacebookCaptionBackdrop"

/** What the method building a reel caption's text loads: its component's name, its role and its description key (585). */
internal const val CAPTION_COMPONENT = "FbShortsViewerDescriptionComponent"
internal const val CAPTION_ROLE = "android.widget.Button"
internal const val CAPTION_DESCRIPTION = "description"

internal const val CALLER_CONTEXT = "Lcom/facebook/common/callercontext/CallerContext;"
internal const val DRAWABLE = "Landroid/graphics/drawable/Drawable;"
private const val RECT = "Landroid/graphics/Rect;"
private const val CHAR_SEQUENCE = "Ljava/lang/CharSequence;"
internal const val FOR_CAPTION = "$CAPTION_BACKDROP->forCaption(I$CHAR_SEQUENCE)$DRAWABLE"

private const val TEXT_PAINT = "Landroid/text/TextPaint;"
private const val LAYOUT = "Landroid/text/Layout;"

/** How the app sizes a text to fit: its widest paragraph, hidden ones included. */
internal const val DESIRED_WIDTH = "$LAYOUT->getDesiredWidth($CHAR_SEQUENCE$TEXT_PAINT)F"

/** The extension's stand-in for [DESIRED_WIDTH], which sizes a marked folded caption to what it shows (#490). */
internal const val FIT_WIDTH = "$CAPTION_BACKDROP->desiredWidth($CHAR_SEQUENCE$TEXT_PAINT)F"

/**
 * Marks a boxed folded caption with its line limit, its "more" and whether Facebook's cut for the
 * "more" keeps the last character of the line ([ELLIPSIS_OFFSET_FIX], -1 when not found) (#490).
 */
internal const val FOLDED_TEXT = "$CAPTION_BACKDROP->foldedText(${CHAR_SEQUENCE}I${CHAR_SEQUENCE}I)$CHAR_SEQUENCE"

/**
 * Facebook's switch for where its text component cuts a folded caption's last line to fit the "more":
 * off, the cut lands one character before the nearest place (588 `LX/01G6;`, read in
 * `LX/02vm;->truncateText`).
 */
internal const val ELLIPSIS_OFFSET_FIX = "enableFixForTextEllipsisOffset"

/** What Facebook's text layout builder logs under, which its build method loads (588 `LX/01ae;->A00`). */
internal const val TEXT_LAYOUT_BUILDER = "TextLayoutBuilder"

/**
 * Where a folded caption's box gets fitted to what it shows (#490): [more] is the caption builder's
 * field for the "more" Facebook ends a folded caption with, and [measurer] the app's text layout build,
 * whose [calls] size text from its widest paragraph. [keepsLast] is Facebook's [ELLIPSIS_OFFSET_FIX]
 * switch, null when this build has none the box's helper can read.
 */
internal class FoldFit(val more: String, val measurer: Method, val calls: List<Int>, val keepsLast: String?)

/**
 * Where an open reel caption gets its dark box (#419). [builder] makes the caption's Litho text
 * builder (a [builderType]) in v[register], puts the caption into its [text] field, sets its line limit
 * [maxLines], and builds it at [buildIndex] by handing it a [CALLER_CONTEXT]. Litho takes a background
 * as a style: [background] makes one from a drawable on top of [emptyStyle], and [setter] hands a style
 * to the builder. [alignSelf] adds Litho's alignSelf to a style, with [flexStart] the value that keeps
 * the caption as wide as its text, so the box ends where the text does (#490); null when the build has
 * no such style, which leaves the box as wide as the reel. [fold] fits a folded caption's box to what
 * it shows; null leaves it as wide as the caption's widest paragraph.
 */
internal class Backdrop(
    val builder: Method,
    val buildIndex: Int,
    val register: Int,
    val builderType: String,
    val text: String,
    val maxLines: String,
    val setter: String,
    val background: String,
    val emptyStyle: String,
    val alignSelf: String? = null,
    val flexStart: String? = null,
    val fold: FoldFit? = null,
)

/** Litho's alignSelf on a style type: [method] adds it to a style, [flexStart] is YogaAlign's FLEX_START. */
internal class AlignSelf(val method: String, val flexStart: String)

/** What YogaAlign's constants are called, which Redex leaves in its static initializer. */
private val YOGA_ALIGN_NAMES = setOf("FLEX_START", "STRETCH", "BASELINE")

/** Whether the caption's text box fits it: the extension's answer for the caption's text. */
internal const val HUGS_TEXT = "$CAPTION_BACKDROP->hugsText($CHAR_SEQUENCE)Z"

internal fun descriptor(method: Method) =
    "${method.definingClass}->${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}"

private fun isStaticCall(instruction: Instruction) =
    instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE

/** Whether [method] asks a static helper for a drawable's padding, as Litho's background style does. */
private fun readsPadding(method: Method) = method.implementation?.instructions?.any { instruction ->
    val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
    isStaticCall(instruction) && reference != null && reference.returnType == RECT &&
        reference.parameterTypes.map { it.toString() } == listOf(DRAWABLE)
} == true

/** Whether [type] is an app class: one a Litho style or builder could be. */
internal fun appClass(type: String) = type.startsWith("L") && !type.startsWith("Ljava/") && !type.startsWith("Landroid/")

/**
 * Where a reel caption's text is built: [builder] makes a [builderType] text builder in v[register]
 * and keeps it there up to the build at [buildIndex], puts the caption into its [text] field at
 * [textIndex], and sets its line limit [maxLines]. The dark box (#419) and the hashtags (#594) both
 * start from it.
 */
internal class CaptionBuild(
    val builder: Method,
    val buildIndex: Int,
    val register: Int,
    val builderType: String,
    val textIndex: Int,
    val text: FieldReference,
    val maxLines: FieldReference,
)

/**
 * Finds where a reel caption's text is built: the one static method loading [CAPTION_COMPONENT],
 * [CAPTION_ROLE] and [CAPTION_DESCRIPTION] (585 `LX/09Uk;->A01`). It sets one int field, the line
 * limit, on a text builder it makes there and keeps in that register up to the build, the one call
 * handing that builder a [CALLER_CONTEXT] (585 `LX/0IoR;->A1y`). The caption goes into the builder's
 * one text field in between.
 */
internal fun findCaptionBuild(): CaptionBuild {
    val builders = methodsWithString(CAPTION_COMPONENT).filter {
        AccessFlags.STATIC.isSet(it.accessFlags) && loadsString(it, CAPTION_ROLE) && loadsString(it, CAPTION_DESCRIPTION)
    }
    val builder = builders.singleOrNull() ?: refuse(
        "expected one static method building a reel caption's text (\"$CAPTION_COMPONENT\", \"$CAPTION_ROLE\", " +
            "\"$CAPTION_DESCRIPTION\"), found ${builders.size}",
    )
    val host = builder.definingClass
    val where = "$host->${builder.name}"
    val code = builder.implementation!!.instructions.toList()

    val limits = code.indices.filter { index ->
        code[index].opcode == Opcode.IPUT && ((code[index] as ReferenceInstruction).reference as FieldReference).type == "I"
    }
    val limit = limits.singleOrNull() ?: refuse("expected $where to set one int field, its line limit, found ${limits.size}")
    val maxLines = (code[limit] as ReferenceInstruction).reference as FieldReference
    val register = (code[limit] as TwoRegisterInstruction).registerB
    val builderType = maxLines.definingClass

    val builds = code.indices.filter { index ->
        val instruction = code[index]
        val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        (instruction.opcode == Opcode.INVOKE_VIRTUAL || instruction.opcode == Opcode.INVOKE_VIRTUAL_RANGE) &&
            reference != null && reference.returnType != "V" && firstArgument(instruction) == register &&
            reference.parameterTypes.map { it.toString() } == listOf(CALLER_CONTEXT)
    }
    val build = builds.singleOrNull()
        ?: refuse("expected $where to build its text in v$register once with a caller context, found ${builds.size}")
    val made = code.indices.filter { it < build && writes(code[it], register) }
    val creation = made.singleOrNull()
    if (creation == null || creation > limit || limit > build || code[creation].opcode != Opcode.NEW_INSTANCE ||
        ((code[creation] as ReferenceInstruction).reference as TypeReference).type != builderType
    ) {
        refuse("$where doesn't keep one new $builderType in v$register from its line limit to its build")
    }
    // The caption goes into the builder's text field between making it and setting its line limit (588
    // `LX/0458;->A0A`); a reel with no caption builds an empty one, which gets no box (#490).
    val texts = (creation + 1 until limit).filter { index ->
        code[index].opcode == Opcode.IPUT_OBJECT && (code[index] as TwoRegisterInstruction).registerB == register &&
            ((code[index] as ReferenceInstruction).reference as FieldReference).type == CHAR_SEQUENCE
    }
    val textIndex = texts.singleOrNull()
        ?: refuse("expected $where to put one text into v$register before its line limit, found ${texts.size}")
    val text = (code[textIndex] as ReferenceInstruction).reference as FieldReference
    val flow = Flow(code, where)
    if (build in flow.targets) refuse("$where jumps straight to where it builds its caption")
    // Dex can lay a block out after the build and jump back from it (the Android 9 build's 09VI does), so
    // go by the flow: the build runs once, and no way to it sets the builder's register again.
    val leadsToBuild = flow.leadingTo(build)
    if (build in leadsToBuild) refuse("$where loops back to its caption's build")
    if (leadsToBuild.any { it > build && writes(code[it], register) }) {
        refuse("$where sets v$register again on a way back to its caption's build")
    }
    return CaptionBuild(builder, build, register, builderType, textIndex, text, maxLines)
}

/**
 * Finds where an open reel caption gets its dark box: where its text is built ([findCaptionBuild]),
 * with the box going on through the builder's background style ([findBoxStyle]).
 */
internal fun findCaptionBackdrop(): Backdrop {
    val caption = findCaptionBuild()
    val builder = caption.builder
    val builderType = caption.builderType
    val host = builder.definingClass
    val style = findBoxStyle(builderType)
    requireReachable(style, host)
    val extension = classDefByOrNull(CAPTION_BACKDROP) ?: refuse("the extension has no $CAPTION_BACKDROP")
    if (extension.methods.none { it.name == "inBuild" && it.returnType == "Z" && it.parameterTypes.isEmpty() }) {
        refuse("the extension has no $CAPTION_BACKDROP->inBuild()")
    }
    if (classDefByOrNull(host)!!.methods.any { it.name == BACKDROP_HELPER }) refuse("$host already has $BACKDROP_HELPER")
    // The box fitting its text is a nicety: a build without alignSelf keeps a box as wide as the reel.
    val styleType = style.background.substringAfterLast(')')
    val align = try {
        findAlignSelf(styleType, host)
    } catch (missing: PatchException) {
        patchLog.warning("${missing.message}, so the box behind reel captions stays as wide as the reel")
        null
    }
    fun hasHook(hook: String) =
        extension.methods.any { "$CAPTION_BACKDROP->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == hook }
    if (align != null && !hasHook(HUGS_TEXT)) refuse("the extension has no $HUGS_TEXT")
    // A folded caption measures as wide as its widest paragraph, hidden ones too, so its box can still
    // run past a short first line; fitting that is a nicety on top of alignSelf (#490).
    val fold = if (align == null) null else try {
        findFoldFit(builderType, caption.text)
    } catch (missing: PatchException) {
        patchLog.warning("${missing.message}, so the box behind a folded reel caption spans its widest paragraph")
        null
    }
    if (fold != null && !(hasHook(FOLDED_TEXT) && hasHook(FIT_WIDTH))) refuse("the extension has no $FOLDED_TEXT or $FIT_WIDTH")
    return Backdrop(
        builder, caption.buildIndex, caption.register, builderType,
        "${caption.text.definingClass}->${caption.text.name}:$CHAR_SEQUENCE",
        "$builderType->${caption.maxLines.name}:I",
        style.setter,
        style.background,
        style.emptyStyle,
        align?.method,
        align?.flexStart,
        fold,
    )
}

/**
 * Finds what a folded caption's box needs to fit what it shows (#490). The caption builder keeps one
 * more text besides the caption, the "more" Facebook ends a folded caption with, read where the
 * builder sets its text to end at TruncateAt.END (588 `LX/0458;->A0B`). And the app sizes text to fit
 * in one place, its text layout build: the instance method giving a Layout, with no parameters, that
 * loads [TEXT_LAYOUT_BUILDER], checks BoringLayout.isBoring and takes the width from [DESIRED_WIDTH]
 * (588 `LX/01ae;->A00`, which Litho's text and the newer text component both build through).
 */
internal fun findFoldFit(builderType: String, text: FieldReference): FoldFit {
    val builderClass = classDefByOrNull(builderType) ?: refuse("$builderType isn't in this build")
    val truncateAtEnd = "Landroid/text/TextUtils\$TruncateAt;->END:Landroid/text/TextUtils\$TruncateAt;"
    fun reads(method: Method, field: String) = method.implementation?.instructions?.any {
        ((it as? ReferenceInstruction)?.reference as? FieldReference)?.let { read -> "$read" == field } == true
    } == true
    val mores = builderClass.instanceFields.filter { field ->
        field.type == CHAR_SEQUENCE && field.name != text.name && builderClass.methods.any { method ->
            reads(method, truncateAtEnd) && reads(method, "$builderType->${field.name}:$CHAR_SEQUENCE")
        }
    }
    val more = mores.singleOrNull()
        ?: refuse("expected $builderType to keep one text besides its caption that it ends at TruncateAt.END, found ${mores.size}")

    fun desiredWidthCalls(method: Method) = method.implementation?.instructions?.toList()?.let { code ->
        code.indices.filter { isStaticCall(code[it]) && (code[it] as ReferenceInstruction).reference.toString() == DESIRED_WIDTH }
    } ?: emptyList()
    fun checksBoring(method: Method) = method.implementation?.instructions?.any { instruction ->
        val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        isStaticCall(instruction) && reference?.definingClass == "Landroid/text/BoringLayout;" && reference.name == "isBoring"
    } == true
    val builds = methodsWithString(TEXT_LAYOUT_BUILDER).filter { method ->
        !AccessFlags.STATIC.isSet(method.accessFlags) && method.parameterTypes.isEmpty() && method.returnType == LAYOUT &&
            checksBoring(method) && desiredWidthCalls(method).isNotEmpty()
    }
    val measurer = builds.singleOrNull() ?: refuse(
        "expected one text layout build (\"$TEXT_LAYOUT_BUILDER\") sizing text from its widest paragraph, found ${builds.size}",
    )
    val keepsLast = findEllipsisOffsetFix()
    if (keepsLast == null) {
        patchLog.warning("no readable $ELLIPSIS_OFFSET_FIX, so the box behind a folded reel caption keeps a little room to spare")
    }
    return FoldFit("$builderType->${more.name}:$CHAR_SEQUENCE", measurer, desiredWidthCalls(measurer), keepsLast)
}

/**
 * Finds Facebook's [ELLIPSIS_OFFSET_FIX] switch: the one static boolean of that name the app reads,
 * in a public class as a public field so the box's helper can read it too (588 `LX/01G6;`). Null
 * otherwise, and the extension then leaves the folded caption room for either cut (#490).
 */
internal fun findEllipsisOffsetFix(): String? {
    val fields = mutableSetOf<String>()
    classDefForEachReferencing(names = listOf(ELLIPSIS_OFFSET_FIX)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        for (method in classDef.methods) {
            method.implementation?.instructions?.forEach { instruction ->
                if (instruction.opcode != Opcode.SGET_BOOLEAN) return@forEach
                val field = (instruction as ReferenceInstruction).reference as FieldReference
                if (field.name == ELLIPSIS_OFFSET_FIX && field.type == "Z") fields += "$field"
            }
        }
    }
    val field = fields.singleOrNull() ?: return null
    val holder = classDefByOrNull(field.substringBefore("->")) ?: return null
    val declared = holder.staticFields.singleOrNull { it.name == ELLIPSIS_OFFSET_FIX && it.type == "Z" } ?: return null
    return field.takeIf { AccessFlags.PUBLIC.isSet(holder.accessFlags) && AccessFlags.PUBLIC.isSet(declared.accessFlags) }
}

/**
 * Has the app's text layout build size text through [FIT_WIDTH] instead of [DESIRED_WIDTH]: each call
 * keeps its registers and only names the extension, which answers the same for every text but a
 * folded caption [FOLDED_TEXT] marked (#490).
 */
internal fun fitFoldedCaptions(fold: FoldFit) {
    val method = mutableClassDefBy(fold.measurer.definingClass).findMutableMethodOf(fold.measurer)
    for (index in fold.calls) {
        val registers = when (val call = method.getInstruction(index)) {
            is RegisterRangeInstruction -> "invoke-static/range { v${call.startRegister} .. v${call.startRegister + call.registerCount - 1} }"
            is FiveRegisterInstruction -> "invoke-static { v${call.registerC}, v${call.registerD} }"
            else -> refuse("${fold.measurer.definingClass}->${fold.measurer.name} sizes text with an unexpected call at $index")
        }
        method.replaceInstruction(index, "$registers, $FIT_WIDTH")
    }
}

/**
 * Finds Litho's alignSelf for [styleType] styles: the one static method taking a style and a YogaAlign
 * and giving a style back (588 `LX/02go;->A05`). YogaAlign is the enum naming FLEX_START, STRETCH and
 * BASELINE (588 `LX/02mn;`); YogaJustify and the other Yoga enums lack one of them. A method of
 * that shape calling another is a wrapper and doesn't count. Refuses when [host] can't call it or
 * read FLEX_START.
 */
internal fun findAlignSelf(styleType: String, host: String): AlignSelf {
    val shaped = mutableListOf<Method>()
    classDefForEachReferencing(types = listOf(styleType)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.filterTo(shaped) { method ->
            AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == styleType &&
                method.parameterTypes.size == 2 && method.parameterTypes[0].toString() == styleType &&
                appClass(method.parameterTypes[1].toString())
        }
    }
    val names = mutableMapOf<String, Map<String, String>>()
    fun constantsOf(type: String) = names.getOrPut(type) {
        classDefByOrNull(type)?.takeIf { it.superclass == "Ljava/lang/Enum;" }?.let(::enumConstantFields).orEmpty()
    }
    val shapedAligners = shaped.filter { constantsOf(it.parameterTypes[1].toString()).values.containsAll(YOGA_ALIGN_NAMES) }
    // 589's Android 9 build outlines alignSelf with a second style call into one of the same shape
    // (`LX/0XSV;->A0m` calls `LX/02gE;->A05`, then `A08`); a method calling another one is that wrapper.
    val wrapped = shapedAligners.map(::descriptor).toSet()
    val aligners = shapedAligners.filterNot { wrapper ->
        wrapper.implementation?.instructions?.any { instruction ->
            val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
            call != null && call.toString() != descriptor(wrapper) && call.toString() in wrapped
        } == true
    }
    val method = aligners.singleOrNull()
        ?: refuse("expected one static method adding a YogaAlign to a $styleType, found ${aligners.size}")
    val align = method.parameterTypes[1].toString()
    val flexStart = constantsOf(align).entries.single { it.value == "FLEX_START" }.key
    val owner = classDefByOrNull(method.definingClass)!!
    val alignClass = classDefByOrNull(align)!!
    val field = alignClass.staticFields.single { it.name == flexStart }
    fun near(type: String) = type.substringBeforeLast('/') == host.substringBeforeLast('/')
    fun open(classFlags: Int, flags: Int, type: String) =
        (AccessFlags.PUBLIC.isSet(classFlags) || near(type)) && (AccessFlags.PUBLIC.isSet(flags) || (near(type) && !AccessFlags.PRIVATE.isSet(flags)))
    if (!open(owner.accessFlags, method.accessFlags, owner.type) || !open(alignClass.accessFlags, field.accessFlags, align)) {
        refuse("$host can't call ${descriptor(method)} or read $align->$flexStart")
    }
    return AlignSelf(descriptor(method), "$align->$flexStart:$align")
}

/**
 * How Litho puts a background on a [builderType] text builder: [setter] hands the builder a style,
 * [background] makes a background style from a drawable on top of [emptyStyle].
 */
internal class BoxStyle(
    val setter: String,
    val background: String,
    val emptyStyle: String,
    /** The class and access flags of the setter, the background style and the empty style. */
    val owners: List<Pair<String, Int>>,
)

/** Refuses a [host] class that can't call [style]'s setter or background style, or read its empty style. */
internal fun requireReachable(style: BoxStyle, host: String) {
    fun reachable(owner: String, flags: Int): Boolean {
        val ownerClass = classDefByOrNull(owner) ?: return false
        val near = owner.substringBeforeLast('/') == host.substringBeforeLast('/')
        return (AccessFlags.PUBLIC.isSet(ownerClass.accessFlags) || near) &&
            (AccessFlags.PUBLIC.isSet(flags) || (near && !AccessFlags.PRIVATE.isSet(flags)))
    }
    if (!style.owners.all { (owner, flags) -> reachable(owner, flags) }) {
        refuse("$host can't reach the text builder's style setter, the background style or the empty style")
    }
}

/**
 * Finds how a [builderType] text builder takes a background. The builder's classes take styles
 * through one-argument setters, and Litho's background style is the one static method taking a
 * drawable and one of those style types, giving one back, that asks for the drawable's padding (585
 * `LX/02Hx;->A03`). The empty style is that style type's one static field of a subclass of it (585
 * `LX/01Tv;->A02`).
 */
internal fun findBoxStyle(builderType: String): BoxStyle {
    val chain = generateSequence(classDefByOrNull(builderType)) { it.superclass?.let(::classDefByOrNull) }.toList()
    if (chain.isEmpty()) refuse("$builderType isn't in this build")
    val setters = chain.flatMap { owner ->
        owner.methods.filter { method ->
            !AccessFlags.STATIC.isSet(method.accessFlags) && !AccessFlags.PRIVATE.isSet(method.accessFlags) &&
                method.returnType == "V" && method.parameterTypes.size == 1 && appClass(method.parameterTypes[0].toString())
        }
    }
    val styles = setters.map { it.parameterTypes[0].toString() }.toSet()
    val backgrounds = mutableListOf<Method>()
    classDefForEachReferencing(types = styles) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.filterTo(backgrounds) { method ->
            AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType in styles &&
                method.parameterTypes.map { it.toString() } == listOf(DRAWABLE, method.returnType) && readsPadding(method)
        }
    }
    val background = backgrounds.singleOrNull() ?: refuse(
        "expected one static method making a background style from a drawable for $builderType, found ${backgrounds.size}",
    )
    val style = background.returnType
    val styleSetters = setters.filter { it.parameterTypes[0].toString() == style }.distinctBy { it.name }
    val setter = styleSetters.singleOrNull()
        ?: refuse("expected $builderType to take a $style through one method, found ${styleSetters.size}")

    fun subclassOf(type: String, of: String) =
        generateSequence(classDefByOrNull(type)?.superclass) { classDefByOrNull(it)?.superclass }.any { it == of }
    val styleClass = classDefByOrNull(style) ?: refuse("$style isn't in this build")
    val empties = styleClass.staticFields.filter { subclassOf(it.type, style) }
    val empty = empties.singleOrNull() ?: refuse("expected $style to keep one empty style, found ${empties.size}")
    return BoxStyle(
        descriptor(setter),
        descriptor(background),
        "$style->${empty.name}:${empty.type}",
        listOf(setter.definingClass to setter.accessFlags, background.definingClass to background.accessFlags,
            style to empty.accessFlags),
    )
}

/**
 * Gives an open reel caption its dark box: right before [Backdrop.builder] builds the caption, a
 * helper on its class reads the builder's line limit and text and asks [CAPTION_BACKDROP] for a
 * drawable. An open caption is the one built with no line limit. A drawable comes back as a background
 * style on the builder, and null leaves Facebook's caption as it is.
 */
internal fun addCaptionBackdrop(backdrop: Backdrop) {
    val host = backdrop.builder.definingClass
    val helper = ImmutableMethod(
        host,
        BACKDROP_HELPER,
        listOf(ImmutableMethodParameter(backdrop.builderType, null, null)),
        "V",
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(6),
    ).toMutable().apply {
        // A fitted folded caption goes back marked with its line limit, its "more" and where Facebook
        // cuts its last line for the "more", which the text layout build reads to measure it to what it
        // shows rather than its widest paragraph (#490).
        val fold = backdrop.fold?.let { fold ->
            val keepsLast = fold.keepsLast?.let { "sget-boolean v4, $it" } ?: "const/4 v4, -0x1"
            """
                iget-object v1, p0, ${backdrop.text}
                iget v2, p0, ${backdrop.maxLines}
                iget-object v3, p0, ${fold.more}
                $keepsLast
                invoke-static { v1, v2, v3, v4 }, $FOLDED_TEXT
                move-result-object v1
                iput-object v1, p0, ${backdrop.text}
            """
        }.orEmpty()
        // With alignSelf at FLEX_START the caption is as wide as its text rather than the reel, so its
        // box is too (#490). The extension leaves it full width for text running the other way.
        val fit = if (backdrop.alignSelf == null || backdrop.flexStart == null) "" else """
                iget-object v1, p0, ${backdrop.text}
                invoke-static { v1 }, $HUGS_TEXT
                move-result v1
                if-eqz v1, :set
                sget-object v1, ${backdrop.flexStart}
                invoke-static { v0, v1 }, ${backdrop.alignSelf}
                move-result-object v0
                $fold
                :set
        """
        addInstructions(
            0,
            """
                iget v1, p0, ${backdrop.maxLines}
                iget-object v0, p0, ${backdrop.text}
                invoke-static { v1, v0 }, $FOR_CAPTION
                move-result-object v0
                if-eqz v0, :facebook
                sget-object v1, ${backdrop.emptyStyle}
                invoke-static { v0, v1 }, ${backdrop.background}
                move-result-object v0
                $fit
                invoke-virtual { p0, v0 }, ${backdrop.setter}
                :facebook
                return-void
            """,
        )
    }
    val owner = mutableClassDefBy(host)
    owner.methods.add(helper)
    owner.findMutableMethodOf(backdrop.builder).addInstructions(
        backdrop.buildIndex,
        "invoke-static/range { v${backdrop.register} .. v${backdrop.register} }, $host->$BACKDROP_HELPER(${backdrop.builderType})V",
    )
    mutableClassDefBy(CAPTION_BACKDROP).methods.single {
        it.name == "inBuild" && it.returnType == "Z" && it.parameterTypes.isEmpty()
    }.returnEarly(true)
    backdrop.fold?.let { fitFoldedCaptions(it) }
}
