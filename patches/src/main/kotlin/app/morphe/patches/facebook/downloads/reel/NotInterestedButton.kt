/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.downloads.reel

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.mutableClassDefByOrNull
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.postmenu.LONG_PRESS_BUTTONS
import app.morphe.patches.facebook.feed.refresh.enumConstant
import app.morphe.patches.facebook.misc.upsells.isEnumNaming
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

/*
 * Facebook's own Not interested, for a button beside the reel (D#763), read from 589 and 591 on
 * 2026-12-21 and from 590 on 2026-12-22. The obfuscated names here are for reviewers; the code finds each by a kept name or by
 * shape.
 *
 * Interested and Not interested, two of the buttons under a held reel, both call one static method
 * (591 LX/15mh;->A00, 590 LX/13HO;->A00, 589 LX/13WQ;->A00), the only one loading the names its logger gives the two
 * taps. It takes the session, where the player is, the reel's props (twice on 590 and 591), the button's
 * constant, the reel's GraphQLStory, the scoped context and that logger. The sidebar has the
 * session, the scoped context and the props. The rest is made the way the method that opens the
 * long-press menu makes it (591 LX/0VaV;->A01, 589 LX/0W4z;->A01, the one loading the name of its
 * impression): a static call turns the player's name into the kept enum, another turns the props
 * into a GraphQLStory. The logger keeps nothing: every method it has is static, and its constructor
 * only runs Object's. Facebook asks the injector for one, in a shape that differs from build to
 * build, so the helper makes its own.
 */

internal const val NOT_INTERESTED = "Lapp/morphe/extension/facebook/reels/ReelNotInterested;"

/** What Facebook's logger calls a tap on Interested and on Not interested. One method loads both. */
internal const val LONG_PRESS_POSITIVE = "long_press_tap_positive"
internal const val LONG_PRESS_NEGATIVE = "long_press_tap_negative"

/** What it calls the menu showing, loaded by the method that opens it. */
internal const val LONG_PRESS_SHOWN = "long_press_imp"

/** The constant of [LONG_PRESS_BUTTONS]' enum that is Not interested. */
internal const val SHOW_LESS = "SHOW_LESS"

internal const val UPSTREAM_PLAYER = "Lcom/facebook/fbshorts/analytics/AnalyticsConstants\$UpstreamPlayerSource;"
internal const val GRAPHQL_STORY = "Lcom/facebook/graphql/model/GraphQLStory;"
private const val USER_SESSION = "Lcom/facebook/auth/usersession/FbUserSession;"
private const val ANY = "Ljava/lang/Object;"

/** The player's name in the Reels viewer, as its PlayerOrigin gives it. */
private const val REELS_PLAYER = "fb_shorts_viewer"

/** The helper this adds to the sidebar's class, and the extension's two stubs that lead to it. */
internal const val NOT_INTERESTED_HELPER = "hushfacebookNotInterested"
private const val MARK_STUB = "mark"
private const val FILLED_STUB = "filled"

/**
 * Facebook's Not interested and what its call needs. [reel] is the type of the reel's props and
 * [scoped] the sidebar's scoped context, [constant] the enum's field for the button, [source] the
 * lookup of the player's name and [story] the call from the props to a GraphQLStory. The one value
 * left is Facebook's logger ([keepsNothing]).
 */
internal class NotInterestedAction(
    val action: Method,
    val reel: String,
    val scoped: String,
    val enum: String,
    val constant: String,
    val source: MethodReference,
    val story: MethodReference,
)

private fun refuseNotInterested(detail: String): Nothing = throw PatchException("Not interested button: $detail")

private fun Method.code(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

private fun Instruction.call() = (this as? ReferenceInstruction)?.reference as? MethodReference

private fun MethodReference.takes() = parameterTypes.map(CharSequence::toString)

/** The one method of Facebook's holding every one of [strings]. */
private fun onlyMethodHolding(vararg strings: String): Method {
    val found = classDefByStrings(strings.first(), StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.distinctBy { it.type }
        .flatMap { it.methods }.filter { method -> strings.all { holdsString(method, it) } }
    return found.singleOrNull() ?: refuseNotInterested("expected 1 method holding ${strings.joinToString()}, found ${found.size}")
}

/** The static calls [method] makes, in order. */
private fun staticCalls(method: Method) = method.code()
    .filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }.mapNotNull { it.call() }

/**
 * Whether a new [logger] is as good as the one Facebook's injector answers: a public class right on
 * Object with no field of its own, whose public constructor takes nothing and only runs Object's.
 */
internal fun keepsNothing(logger: ClassDef): Boolean {
    val make = logger.methods.singleOrNull { it.name == "<init>" } ?: return false
    val code = make.code().filterNot { it.opcode == Opcode.NOP }
    return AccessFlags.PUBLIC.isSet(logger.accessFlags) && !AccessFlags.ABSTRACT.isSet(logger.accessFlags) &&
        logger.superclass == ANY && logger.fields.none { !AccessFlags.STATIC.isSet(it.accessFlags) } &&
        AccessFlags.PUBLIC.isSet(make.accessFlags) && make.parameterTypes.isEmpty() && code.size == 2 &&
        code[0].call()?.let { it.definingClass == ANY && it.name == "<init>" } == true && code[1].opcode == Opcode.RETURN_VOID
}

/**
 * Facebook's Not interested for a sidebar whose reel props are a [reel] and whose scoped context is
 * a [scoped]. Refused unless every value the method takes is one this knows how to make.
 */
internal fun findNotInterested(reel: String, scoped: String): NotInterestedAction {
    val action = onlyMethodHolding(LONG_PRESS_NEGATIVE, LONG_PRESS_POSITIVE)
    if (!AccessFlags.STATIC.isSet(action.accessFlags) || !AccessFlags.PUBLIC.isSet(action.accessFlags) || action.returnType != "V") {
        refuseNotInterested("${action.definingClass}->${action.name} isn't a public static that answers nothing")
    }
    val takes = action.takes()
    val enum = takes.distinct().mapNotNull(::classDefByOrNull).singleOrNull { isEnumNaming(it, LONG_PRESS_BUTTONS) }
        ?: refuseNotInterested("${action.definingClass}->${action.name} takes no long-press button")
    val constant = enumConstant(enum, SHOW_LESS) ?: refuseNotInterested("${enum.type} names no $SHOW_LESS")
    val known = listOf(USER_SESSION, UPSTREAM_PLAYER, enum.type, GRAPHQL_STORY, reel, scoped)
    val logger = takes.filterNot { it in known }.distinct().singleOrNull()
    if (logger == null || !logger.startsWith("L") || known.any { type -> takes.none { it == type } } || known.distinct().size != known.size) {
        refuseNotInterested("${action.definingClass}->${action.name} takes $takes, expected $known and its logger")
    }
    if (classDefByOrNull(logger)?.let(::keepsNothing) != true) refuseNotInterested("the logger $logger can't be made without the injector")

    val opener = onlyMethodHolding(LONG_PRESS_SHOWN)
    val calls = staticCalls(opener)
    val source = calls.filter { it.takes() == listOf("Ljava/lang/String;") && it.returnType == UPSTREAM_PLAYER }
        .distinctBy(MethodReference::toString).singleOrNull()
        ?: refuseNotInterested("${opener.definingClass}->${opener.name} looks up no $UPSTREAM_PLAYER")
    // The props are an interface of Facebook's GraphQL trees, and 589 and 591 both hand them to this
    // call as one of that interface's own. 589's answers the tree's base type, which the opener
    // casts, so the helper casts every answer.
    val props = classDefByOrNull(reel)?.interfaces.orEmpty() + reel
    val code = opener.code()
    val story = code.indices.firstNotNullOfOrNull { at ->
        val call = code[at].takeIf { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }?.call()
            ?.takeIf { it.takes().singleOrNull() in props } ?: return@firstNotNullOfOrNull null
        val cast = code.getOrNull(at + 2)?.takeIf { it.opcode == Opcode.CHECK_CAST }
            ?.let { ((it as ReferenceInstruction).reference as TypeReference).type }
        call.takeIf { it.returnType == GRAPHQL_STORY || cast == GRAPHQL_STORY }
    } ?: refuseNotInterested("${opener.definingClass}->${opener.name} makes no GraphQLStory from $reel")

    return NotInterestedAction(action, reel, scoped, enum.type, constant, source, story)
}

/**
 * The helper: Facebook's Not interested for the session, the scoped context and the reel's props it's
 * handed. Its arguments are built in place, in the consecutive registers from v0 the call takes, so
 * the three parameters come right after them.
 */
internal fun notInterestedHelper(owner: String, found: NotInterestedAction): MutableMethod {
    val takes = found.action.takes()
    val arguments = takes.withIndex().joinToString("\n") { (at, type) ->
        when (type) {
            USER_SESSION -> "move-object/from16 v$at, p0\ncheck-cast v$at, $type"
            found.scoped -> "move-object/from16 v$at, p1\ncheck-cast v$at, $type"
            found.reel -> "move-object/from16 v$at, p2\ncheck-cast v$at, $type"
            UPSTREAM_PLAYER ->
                "const-string v$at, \"$REELS_PLAYER\"\ninvoke-static/range { v$at .. v$at }, ${found.source}\nmove-result-object v$at"
            GRAPHQL_STORY ->
                "move-object/from16 v$at, p2\ncheck-cast v$at, ${found.story.takes().single()}\n" +
                    "invoke-static/range { v$at .. v$at }, ${found.story}\nmove-result-object v$at\ncheck-cast v$at, $type"
            found.enum -> "sget-object v$at, ${found.constant}"
            // The logger.
            else -> "new-instance v$at, $type\ninvoke-direct/range { v$at .. v$at }, $type-><init>()V"
        }
    }
    return ImmutableMethod(
        owner,
        NOT_INTERESTED_HELPER,
        listOf(ANY, ANY, ANY).map { ImmutableMethodParameter(it, null, null) },
        "V",
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(takes.size + 3),
    ).toMutable().apply {
        addInstructions(
            0,
            "$arguments\ninvoke-static/range { v0 .. v${takes.size - 1} }, " +
                "${found.action.definingClass}->${found.action.name}${takes.joinToString("", "(", ")")}V\nreturn-void",
        )
    }
}

/**
 * Gives the extension Facebook's Not interested through a helper on [owner], the sidebar's class. A
 * build where any part isn't found is refused before anything changes, so its reels get no button.
 */
internal fun addNotInterested(owner: String, reel: String, scoped: String) {
    val found = findNotInterested(reel, scoped)
    val button = mutableClassDefByOrNull(NOT_INTERESTED) ?: refuseNotInterested("the extension has no $NOT_INTERESTED")
    fun stub(name: String, takes: List<String>, returns: String) = button.methods.singleOrNull {
        it.name == name && AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == returns &&
            it.parameterTypes.map(CharSequence::toString) == takes
    } ?: refuseNotInterested("$NOT_INTERESTED has no static $name")

    val mark = stub(MARK_STUB, listOf(ANY, ANY, ANY), "V")
    val filled = stub(FILLED_STUB, emptyList(), "Z")
    val sidebar = mutableClassDefBy(owner)
    if (!AccessFlags.PUBLIC.isSet(sidebar.accessFlags)) refuseNotInterested("$owner isn't public, so the extension can't call into it")
    sidebar.methods.add(notInterestedHelper(owner, found))
    mark.addInstructions(
        0,
        """
            invoke-static { p0, p1, p2 }, $owner->$NOT_INTERESTED_HELPER($ANY$ANY$ANY)V
            return-void
        """,
    )
    filled.returnEarly(true)
}
