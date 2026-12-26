/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.layout.theme

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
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
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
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
    }
}
