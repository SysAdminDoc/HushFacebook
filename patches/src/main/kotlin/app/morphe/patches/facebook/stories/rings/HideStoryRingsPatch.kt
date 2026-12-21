/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.stories.rings

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.extension.filterBooleanReturns
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.facebook.profile.bloksNodeFactsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/*
 * The story and LIVE rings around profile pictures (#397). Read from 585, 2026-11-06, arm64; the
 * obfuscated names here are for reviewers, the code never writes one down.
 *
 * - A post header's picture is decorated by implementations of one interface (LX/0LUc;), each with
 *   a check of whether it applies (H7B, an instance boolean method taking the actor and two flags
 *   last) and the decoration itself. The story decorator (LX/077i;) builds the component that names
 *   itself FeedStoryRingComponent in its constructor, the LIVE one (LX/0Kwn;) the component naming
 *   itself FeedLiveRingComponent in its static initializer.
 * - Neither check decides alone. Each asks a static of the feed's ring helper (LX/02xQ;): A02 for
 *   LIVE, and A03, the only static in the app taking (actor, flag, flag) and answering a boolean,
 *   for a story. Every caller of the two is feed header code: the two checks, the header's ring
 *   kind for its own model (LX/02xP;->A01), a header render (LX/0Jnr;) and the single-actor photo
 *   (LX/0783;->BjN), which drops the photo's own click handler when A03 says yes so that a tap
 *   opens the story. Their answers go through the extension, so with the switch on there's no ring
 *   and a tap opens the profile.
 * - A comment's ring comes from the comment row builder's helper (LX/0A8d;->A0B), the static that
 *   answers a ring state (LX/09tD;, a story bucket and a ring kind). With no story it answers one
 *   built from two nulls, and with the switch on it answers that straight away. The class is the
 *   one holding the comment story ring plugin's name.
 * - A profile's picture is Facebook's design system profile photo, a class that keeps its name. Its
 *   one constructor takes the ring kind as its tenth argument, an enum (LX/09tC;) whose names are
 *   LIVE, STORY_SEEN, STORY_UNSEEN and STORY_UNSEEN_CLOSE_FRIEND, and stores it without a null check.
 *   The two renders that test for a profile ring (they hold both ring test tags) build it, the
 *   profile header (LX/0cXF;) once and the shared profile picture with ring (LX/0Duw;, also drawn
 *   by search and some lists) twice. Right before each build the kind goes through the extension,
 *   which answers null, Facebook's own no-ring value, with the switch on.
 * - #666, read from 589 and 590, 2026-12-13, arm64: the renders are LX/0D1E; and LX/0XPZ; on 589,
 *   LX/0DzV; and LX/0X85; on 590. Each keeps whose picture it draws, a profile or Page id, in a
 *   String field of its own (A01 on all four), which it puts in a one-element array as the key it
 *   remembers the ring state by and adds to the unseen ring's test tag. Redex reuses `this`'s
 *   register later in the render, so the render's first instructions read that field off `this`
 *   and hand it to the extension, which keeps it for the ring kind hook further down. A story
 *   watched to the end with views held back then draws the owner's ring as watched.
 * - #666, pass 32 on the S22 (590, 2026-12-15): a search result's id isn't always the owner a
 *   watch records, so its ring stayed blue. Its render reads the ring kind off a ring state of its
 *   own (LX/0aPA;->A00, 589 LX/0fAO;->A00), whose one String is the story bucket a tap opens (its
 *   launch hands it to the story viewer, LX/0X85;->A07). Right before that read the bucket goes to
 *   the extension through the register the read fills, and a watch records the bucket's id too.
 */

internal const val STORY_RINGS_PATCH = "Hide story rings"

internal const val STORY_RINGS = "$EXTENSION_PACKAGE/stories/StoryRings;"
internal const val FEED_RING = "$STORY_RINGS->feedRing(I)Z"
internal const val HIDE_COMMENT_RING = "$STORY_RINGS->hideCommentRing()Z"
internal const val PROFILE_RING = "$STORY_RINGS->profileRing(Ljava/lang/Object;)Ljava/lang/Object;"
internal const val RING_OWNER = "$STORY_RINGS->ringOwner(Ljava/lang/String;)V"
internal const val RING_STATE = "$STORY_RINGS->ringState(Ljava/lang/String;)V"

internal const val GRAPHQL_ACTOR = "Lcom/facebook/graphql/model/GraphQLActor;"

/** The names the feed's two ring components give themselves. */
internal const val STORY_RING_COMPONENT = "FeedStoryRingComponent"
internal const val LIVE_RING_COMPONENT = "FeedLiveRingComponent"

/** The comment story ring plugin's name, which the comment row builder holds. */
internal const val STORY_RING_PLUGIN =
    "com.facebook.feedback.comments.plugins.actorprofilepicture.ring.impl.storyring.StoryRingPlugin"

/** Facebook's design system profile photo, which keeps its name. */
internal const val PROFILE_PHOTO = "Lcom/facebook/fds/profilephoto/FDSProfilePhoto;"

/** The test tags a profile render gives its picture with and without a ring. */
internal val PROFILE_RING_TAGS = listOf("profile_photo_unseen_story_ring_", "profile_photo_no_story_ring")

/**
 * The ring kinds' names, which the ring enum's static initializer must all hold. Facebook's color
 * enum, which the photo also takes, has its own LIVE, STORY_SEEN and STORY_UNSEEN.
 */
internal val RING_NAMES = listOf("LIVE", "STORY_SEEN", "STORY_UNSEEN", "STORY_UNSEEN_CLOSE_FRIEND")

/** The most constants a ring kind enum has, room for a kind or two more than today's four. */
internal const val RING_KINDS_AT_MOST = 8

/**
 * Takes the story and LIVE rings off profile pictures in the feed, in comments and on profiles,
 * with a switch for each (#397).
 *
 * In the default selection with every switch off, so nothing changes until one is turned on.
 */
@Suppress("unused")
val hideStoryRingsPatch = patch(
    name = "Hide story rings",
    description = "Switches that take the story and LIVE rings off profile pictures at the top of posts, next to " +
        "comments and on profiles, one for each. All start off. Turn them on in Hushfacebook settings > Stories.",
) {
    category("Stories")
    dependsOn(settingsPatch, facebookExtensionPatch, bloksNodeFactsPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        requireStatusMethod("storyRings")
        hideStoryRings()
        enableStatus("storyRings")
    }
}

internal fun refuse(detail: String): Nothing = throw PatchException("$STORY_RINGS_PATCH: $detail")

private fun Method.code() = implementation?.instructions?.toList() ?: emptyList()

private fun Method.parameterNames() = parameterTypes.map { it.toString() }

private fun MethodReference.parameterNames() = parameterTypes.map { it.toString() }

/** Whether [method] is a feed header decorator's check of whether it applies. */
internal fun isRingCheck(method: Method): Boolean =
    method.returnType == "Z" && !AccessFlags.STATIC.isSet(method.accessFlags) && method.implementation != null &&
        method.parameterNames().takeLast(3) == listOf(GRAPHQL_ACTOR, "Z", "Z")

/** The types [method] creates. */
internal fun createdTypes(method: Method): Set<String> = method.code()
    .filter { it.opcode == Opcode.NEW_INSTANCE }
    .map { ((it as ReferenceInstruction).reference as TypeReference).type }
    .toSet()

/** The static boolean methods taking the actor that [method] calls, each once. */
internal fun actorChecksCalled(method: Method): List<MethodReference> = method.code()
    .filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
    .map { (it as ReferenceInstruction).reference as MethodReference }
    .filter { it.returnType == "Z" && GRAPHQL_ACTOR in it.parameterNames() }
    .distinctBy { it.toString() }

/** Whether [classDef] is a feed header decorator building one of [components]. */
internal fun isDecoratorOf(classDef: ClassDef, components: Set<String>): Boolean =
    classDef.methods.any(::isRingCheck) && classDef.methods.any { method -> createdTypes(method).any { it in components } }

/** Whether [classDef] is the ring kind enum. */
internal fun isRingEnum(classDef: ClassDef): Boolean =
    classDef.superclass == "Ljava/lang/Enum;" &&
        classDef.staticFields.count { it.type == classDef.type } in RING_NAMES.size..RING_KINDS_AT_MOST &&
        classDef.methods.any { method -> method.name == "<clinit>" && RING_NAMES.all { holdsString(method, it) } }

/** The types of the classes whose [where] (`<init>` or `<clinit>`) loads [name]. */
private fun componentTypes(name: String, where: String): Set<String> =
    classDefByStrings(name, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }
        .filter { classDef -> classDef.methods.any { it.name == where && holdsString(it, name) } }
        .map { it.type }
        .toSet()
        .ifEmpty { refuse("no class names itself $name") }

/** The check of the one feed header decorator building one of [components]. */
private fun decoratorCheck(components: Set<String>, what: String): Method {
    val found = mutableListOf<ClassDef>()
    classDefForEachReferencing(types = components) { classDef ->
        if (isDecoratorOf(classDef, components) && found.none { it.type == classDef.type }) found += classDef
    }
    val decorator = found.singleOrNull() ?: refuse("expected one feed header decorator building the $what, found ${found.size}")
    return decorator.methods.singleOrNull(::isRingCheck) ?: refuse("${decorator.type} has more than one ring check")
}

/** The two statics the feed asks about a header picture's ring: the story one, then the LIVE one. */
internal fun feedRingChecks(): List<MethodReference> {
    val storyCheck = decoratorCheck(componentTypes(STORY_RING_COMPONENT, "<init>"), "story ring")
    val liveCheck = decoratorCheck(componentTypes(LIVE_RING_COMPONENT, "<clinit>"), "LIVE ring")
    val story = actorChecksCalled(storyCheck).filter { it.parameterNames() == listOf(GRAPHQL_ACTOR, "Z", "Z") }
        .singleOrNull() ?: refuse("the story ring check asks no single (actor, flag, flag) static")
    val live = actorChecksCalled(liveCheck).singleOrNull()
        ?: refuse("the LIVE ring check asks ${actorChecksCalled(liveCheck).size} statics about the actor, not one")
    if (live.toString() == story.toString()) refuse("the story and LIVE ring checks ask the same static")
    return listOf(story, live)
}

/** The ring kind enum: the one argument of the profile photo's constructor that is it. */
internal fun ringEnum(): String {
    val photo = classDefByOrNull(PROFILE_PHOTO) ?: refuse("$PROFILE_PHOTO isn't in this build")
    val constructor = photo.methods.singleOrNull { it.name == "<init>" } ?: refuse("$PROFILE_PHOTO has more than one constructor")
    val found = constructor.parameterNames().filter { type -> classDefByOrNull(type)?.let(::isRingEnum) == true }
    return found.singleOrNull()
        ?: refuse("$PROFILE_PHOTO's constructor takes ${found.size} ring kinds, not one: ${found.distinct().joinToString()}")
}

/**
 * The one constructor of [type] taking something and then a ring kind, or null. 587 adds a third
 * argument after the ring kind (LX/0Cvl;-><init>(LX/02lb;LX/054y;Function0)), and Facebook itself
 * builds the no-ring state with every argument null, so any further arguments must be objects too.
 */
private fun ringStateConstructor(type: String, ring: String): Method? {
    val classDef = classDefByOrNull(type) ?: return null
    val constructor = classDef.methods.singleOrNull { it.name == "<init>" } ?: return null
    val parameters = constructor.parameterNames()
    return constructor.takeIf {
        parameters.size >= 2 && parameters[0].startsWith("L") && parameters[1] == ring &&
            parameters.drop(2).all { type -> type.startsWith("L") || type.startsWith("[") }
    }
}

/** Whether [method] news up its own return type, as the ring state helper does and a plugin's lookup of it doesn't. */
private fun buildsReturnType(method: Method): Boolean = method.code().any { instruction ->
    instruction.opcode == Opcode.NEW_INSTANCE && (instruction as ReferenceInstruction).reference.toString() == method.returnType
}

/**
 * The comment row builder's ring state helper, with the ring state's constructor. 586 also names the
 * plugin in a table of plugin names (LX/0AZU;->A00), which has no ring state helper, so the holder is
 * the one class holding the name that has one. 586 also moved the helper out of the builder (arm64
 * LX/01xJ;->A0L, a class of merged statics, answering LX/0Caa;): the builder's method naming the
 * plugin (LX/0AfM;->A0B) calls it, so a holder without a helper of its own counts the one it calls.
 * 586's Android 9 build copies the builder's plugin part into a prefetch lambda as well
 * (LX/0DXw;->invoke beside LX/0AkR;->A08), and both call the same helper (LX/01y6;->A0M), so several
 * holders are fine as long as they share one helper. 587's holder is the default profile picture
 * plugin's own static (DefaultProfilePicturePlugin;->A00, beside the string table LX/0Af0;->A00): it
 * answers a ring state too but only looks one up, calling the helper (LX/02MD;->A0M) or reading a
 * static, so a helper must build the state it answers.
 */
internal fun commentRingState(ring: String): Pair<Method, Method> {
    val holders = classDefByStrings(STORY_RING_PLUGIN, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
    fun isHelper(method: Method) = AccessFlags.STATIC.isSet(method.accessFlags) && method.implementation != null &&
        method.parameterTypes.size == 1 && method.returnType.startsWith("L") &&
        ringStateConstructor(method.returnType, ring) != null && buildsReturnType(method)
    fun calledHelpers(holder: ClassDef) = holder.methods.filter { holdsString(it, STORY_RING_PLUGIN) }
        .flatMap { it.code() }.filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
        .map { (it as ReferenceInstruction).reference as MethodReference }.distinctBy { it.toString() }
        .mapNotNull { call ->
            classDefByOrNull(call.definingClass)?.methods?.firstOrNull { method ->
                method.name == call.name && method.returnType == call.returnType &&
                    method.parameterTypes.map(CharSequence::toString) == call.parameterTypes.map(CharSequence::toString)
            }?.takeIf(::isHelper)
        }
    val withHelpers = holders.map { holder -> holder to holder.methods.filter(::isHelper).ifEmpty { calledHelpers(holder) } }
        .filter { (_, helpers) -> helpers.isNotEmpty() }
    if (withHelpers.isEmpty()) {
        refuse("expected a class holding the comment story ring plugin with a ring state helper, found none of ${holders.size}")
    }
    val helpers = withHelpers.flatMap { (_, helpers) -> helpers }.distinctBy { it.reference() }
    val helper = helpers.singleOrNull() ?: refuse(
        "the classes holding the comment story ring plugin (${withHelpers.joinToString { (holder, _) -> holder.type }}) " +
            "have ${helpers.size} ring state helpers, not one",
    )
    return helper to ringStateConstructor(helper.returnType, ring)!!
}

/** The renders that test for a profile ring, by the tags they give the picture. */
internal fun profileRingRenders(): List<Pair<ClassDef, Method>> =
    classDefByStrings(PROFILE_RING_TAGS.last(), StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .flatMap { classDef ->
            classDef.methods.filter { method -> PROFILE_RING_TAGS.all { holdsString(method, it) } }.map { classDef to it }
        }
        .ifEmpty { refuse("no render tests for a profile ring") }

private fun Method.reference() = "$definingClass->$name(${parameterNames().joinToString("")})$returnType"

/**
 * The String field of [classDef]'s own that its profile ring [render] keeps whose picture it draws
 * in (#666): the one read into the register a one-element array is made from, within the three
 * instructions before it.
 */
internal fun ringOwnerField(classDef: ClassDef, render: Method): FieldReference {
    val code = render.code()
    val keys = code.indices.filter { at ->
        code[at].opcode == Opcode.FILLED_NEW_ARRAY && (code[at] as FiveRegisterInstruction).registerCount == 1
    }.mapNotNull { at ->
        val register = (code[at] as FiveRegisterInstruction).registerC
        val writer = (at - 1 downTo maxOf(0, at - 3)).map { code[it] }
            .firstOrNull { it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == register }
        (writer?.takeIf { it.opcode == Opcode.IGET_OBJECT } as? ReferenceInstruction)?.reference as? FieldReference
    }.filter { it.definingClass == classDef.type && it.type == "Ljava/lang/String;" }.distinctBy { it.toString() }
    val key = keys.singleOrNull()
        ?: refuse("${classDef.type}->${render.name} keeps ${keys.size} String fields of its own in a one-element array, not one")
    if (classDef.instanceFields.none { it.name == key.name && it.type == key.type }) refuse("$key isn't an instance field of ${classDef.type}")
    return key
}

/** Where a profile ring render reads its ring kind off a ring state, and the state's id field (#666). */
internal class RingStateRead(
    /** The index of the read. */
    val at: Int,
    /** The register the ring kind is read into, free right before the read. */
    val into: Int,
    /** The register holding the ring state. */
    val state: Int,
    /** The ring state's one String, the id of the story bucket a tap on the picture opens. */
    val bucket: String,
)

/**
 * The read of the ring kind off the ring state a search result's render keeps, a class of its own
 * with one String field: the id of the story bucket a tap on the picture opens, which its launch
 * hands the story viewer (#666; 590 `LX/0X85;` reads `LX/0aPA;->A00`, 589 `LX/0XPZ;` reads
 * `LX/0fAO;->A00`). The profile header's render keeps its ring elsewhere and gets none, so null.
 * [classOf] loads a type, null when it isn't in the build.
 */
/** [type]'s class in the build being patched, or null when it isn't there. */
private fun loadedClass(type: String): ClassDef? = classDefByOrNull(type)

internal fun ringStateRead(render: Method, ring: String, classOf: (String) -> ClassDef?): RingStateRead? {
    val reads = render.code().withIndex().mapNotNull { (at, instruction) ->
        if (instruction.opcode != Opcode.IGET_OBJECT) return@mapNotNull null
        val field = (instruction as ReferenceInstruction).reference as FieldReference
        if (field.type != ring || field.definingClass == render.definingClass) return@mapNotNull null
        val ids = classOf(field.definingClass)?.instanceFields?.filter { it.type == "Ljava/lang/String;" }.orEmpty()
        val id = ids.singleOrNull() ?: return@mapNotNull null
        val registers = instruction as TwoRegisterInstruction
        if (registers.registerA == registers.registerB) return@mapNotNull null
        RingStateRead(at, registers.registerA, registers.registerB, "${field.definingClass}->${id.name}:${id.type}")
    }
    return reads.singleOrNull()
}

private const val ACCESSIBILITY = "on_accessibility_focus_change is never called on a text component; put the accessibility extension on a container around the text instead"
private const val DESCRIBE = "Landroid/view/View;->setContentDescription(Ljava/lang/CharSequence;)V"
private const val BIND_PICTURE = "$STORY_RINGS->bindPicture(Landroid/view/View;Ljava/lang/Object;)V"
private const val UNBIND_PICTURE = "$STORY_RINGS->unbindPicture(Landroid/view/View;)V"

/**
 * The Bloks accessibility binder hands the photo host and its component to the extension after
 * binding the description. Both parameter registers are reused before that call on 589 and 590.
 * The component's local copy survives it, in a different register on the Android 9 builds.
 * Unbinding the description gives the next item the original border.
 */
private fun bindBloksPictures() {
    val binder = classDefByStrings(ACCESSIBILITY, StringComparisonType.EQUALS).singleOrNull()
        ?: refuse("missing Bloks accessibility binder")
    val methods = binder.methods.filter {
        val args = it.parameterNames()
        it.returnType == "V" && args.size == 4 && args[1] == args[2] && args.last() == "Ljava/lang/Object;" &&
            it.code().count { ins -> (ins as? ReferenceInstruction)?.reference?.toString() == DESCRIBE } == 1
    }
    val bind = methods.singleOrNull { holdsString(it, ACCESSIBILITY) }
        ?: refuse("expected one Bloks description binder")
    val unbind = methods.singleOrNull { it != bind && it.parameterNames() == bind.parameterNames() }
        ?: refuse("expected one Bloks description unbinder")
    val owner = mutableClassDefBy(binder.type)
    for (method in listOf(bind, unbind)) {
        val code = method.code()
        val at = code.indexOfFirst { (it as? ReferenceInstruction)?.reference?.toString() == DESCRIBE }
        val view = (code[at] as FiveRegisterInstruction).registerC
        val mutable = owner.findMutableMethodOf(method)
        if (method == unbind) {
            mutable.addInstructionsAtControlFlowLabel(at, "invoke-static { v$view }, $UNBIND_PICTURE")
            continue
        }
        val parameter = method.parameterRegisterNumber(2)
        val copy = code.take(10).indexOfFirst {
            it.opcode == Opcode.MOVE_OBJECT_FROM16 && (it as TwoRegisterInstruction).registerB == parameter
        }
        if (copy !in 0 until at) refuse("missing Bloks component copy")
        val model = (code[copy] as TwoRegisterInstruction).registerA
        if (model > 15 || (copy + 1 until at).any {
                code[it].opcode.setsRegister() && (code[it] as? OneRegisterInstruction)?.registerA == model
            }) refuse("Bloks component local reused before the description")
        mutable.addInstructions(at + 1, "invoke-static { v$view, v$model }, $BIND_PICTURE")
    }
}

/** Finds everything first, so a build without one of the parts refuses before any code changes. */
internal fun hideStoryRings() {
    val feedChecks = feedRingChecks()
    val ring = ringEnum()
    val (helper, ringState) = commentRingState(ring)
    val renders = profileRingRenders()
    val photo = classDefByOrNull(PROFILE_PHOTO)!!.methods.single { it.name == "<init>" }
    val photoParameters = photo.parameterNames()
    if (photoParameters.count { it == ring } != 1) refuse("$PROFILE_PHOTO takes the ring kind more than once")
    val ringIndex = photoParameters.indexOf(ring)
    // this, then a register per argument before the ring and a second for each long or double.
    val ringOffset = 1 + photoParameters.take(ringIndex).sumOf { if (it == "J" || it == "D") 2 else 1 }
    val photoReference = photo.reference()
    val sites = renders.map { (classDef, render) ->
        val at = render.code().withIndex().filter { (_, instruction) ->
            instruction.opcode == Opcode.INVOKE_DIRECT_RANGE &&
                (instruction as ReferenceInstruction).reference.toString() == photoReference
        }.map { it.index }
        if (at.isEmpty()) refuse("${classDef.type}->${render.name} tests for a ring but builds no profile photo")
        Triple(classDef, render, at)
    }
    val owners = renders.map { (classDef, render) -> ringOwnerField(classDef, render) }
    val stateReads = renders.map { (_, render) -> ringStateRead(render, ring, ::loadedClass) }
    if (stateReads.all { it == null }) {
        patchLog.warning("$STORY_RINGS_PATCH: no profile ring render reads its ring kind off a ring state, so a search " +
            "result's ring grays only by the id it keeps of its own")
    }

    bindBloksPictures()

    for (check in feedChecks) {
        val method = mutableClassDefBy(check.definingClass).methods.singleOrNull {
            it.name == check.name && AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "Z" &&
                it.parameterNames() == check.parameterNames()
        } ?: refuse("$check isn't a static of its class")
        method.filterBooleanReturns(STORY_RINGS_PATCH, FEED_RING)
    }

    val mutableHelper = mutableClassDefBy(helper.definingClass).findMutableMethodOf(helper)
    mutableHelper.requireLocals(STORY_RINGS_PATCH, 2)
    // The state with no ring: null for every argument, as Facebook builds it (one per argument, 3 on 587).
    val nulls = List(ringState.parameterTypes.size) { "v0" }.joinToString(", ")
    mutableHelper.addInstructions(
        0,
        """
            invoke-static { }, $HIDE_COMMENT_RING
            move-result v0
            if-eqz v0, :facebooks_ring
            new-instance v1, ${helper.returnType}
            const/4 v0, 0x0
            invoke-direct { v1, $nulls }, ${ringState.reference()}
            return-object v1
        """,
        ExternalLabel("facebooks_ring", mutableHelper.getInstruction(0)),
    )

    for ((which, site) in sites.withIndex()) {
        val (classDef, render, at) = site
        val owner = owners[which]
        val read = stateReads[which]
        val method = mutableClassDefBy(classDef.type).findMutableMethodOf(render)
        val hooks = at.map { index ->
            index to {
                val register = method.getInstruction<RegisterRangeInstruction>(index).startRegister + ringOffset
                method.addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static/range { v$register .. v$register }, $PROFILE_RING
                        move-result-object v$register
                        check-cast v$register, $ring
                    """,
                )
            }
        } + listOfNotNull(read?.let { state ->
            // The bucket goes to the extension through the register the ring kind's read is about
            // to fill, so nothing live is touched (#666).
            state.at to {
                method.addInstructionsAtControlFlowLabel(
                    state.at,
                    """
                        iget-object v${state.into}, v${state.state}, ${state.bucket}
                        invoke-static/range { v${state.into} .. v${state.into} }, $RING_STATE
                    """,
                )
            }
        })
        // From the last to the first, so each index still points at its own instruction.
        for ((_, hook) in hooks.sortedByDescending { it.first }) hook()
        // Whose picture it draws, read off `this` before Redex reuses its register (#666). Nothing
        // holds v0 at the entry, and the code put first stays outside every try block.
        method.requireLocals(STORY_RINGS_PATCH, 1)
        method.addInstructions(
            0,
            """
                move-object/from16 v0, p0
                iget-object v0, v0, $owner
                invoke-static { v0 }, $RING_OWNER
            """,
        )
    }
}
