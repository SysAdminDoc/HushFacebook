/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.suggested

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.BASE_MODEL_WITH_TREE
import app.morphe.patches.facebook.feed.GRAPHQL_STORY
import app.morphe.patches.facebook.feed.TREE_JNI
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.aidetected.GRAPHQL_STORY_ATTACHMENT
import app.morphe.patches.facebook.feed.aidetected.isModelListAccessor
import app.morphe.patches.facebook.feed.fillStoryModelStub
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.isModelEnumAccessor
import app.morphe.patches.facebook.feed.loadedClass
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.modelAccessors
import app.morphe.patches.facebook.feed.storyModelAccessors
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * Posts from groups you aren't in (#195). Read from 583, 2026-10-20; the obfuscated names are for
 * reviewers, the code never writes one down.
 *
 * A friend's post in a public group reaches Home as an ordinary story with a Join button next to the
 * group's name. The story's `to` (GraphQLStory.A0i, key 0xe7b as Profile 0xcce99c59) is the group, and
 * answers getTypeName() "Group", which is how Facebook's own LX/CE5;->A00 tells a group post apart.
 * The profile model (arm64 LX/40B, a direct BaseModelWithTree) reads viewer_join_state (0x5b7a8189)
 * through getCachedEnum as LX/3u7, whose constants are UNSET_OR_UNRECOGNIZED_ENUM_VALUE,
 * CANNOT_JOIN_OR_REQUEST, CAN_JOIN, CAN_REQUEST, MEMBER and REQUESTED. Facebook's join flow
 * (LX/2lC;->A01) writes the new state into that same `to`, and its Join button rule (LX/CMJ;->A01)
 * shows for CAN_JOIN and CAN_REQUEST. Home asks for the state only while MobileConfig
 * 0x10109e50005571b says so (LX/1aT;->A01, "should_include_viewer_join_state"), so an account without
 * it reads the unset default and keeps every post. The S22's account read unset for most group posts
 * (2026-10-20), so the patch hands that MobileConfig answer to the extension too, which says yes
 * while the switch is on.
 *
 * The fourth report (2026-10-30, read from 585) showed group posts whose `to` is empty and whose
 * shape names the group nowhere Debug logging looked. The story also carries `target_group`
 * (GraphQLStory.A0R on 585, key 0xf38a9a51 as Group 0x03937134), read as the same model class as
 * `to`, so the join state stub takes it as it is. A build that doesn't declare it keeps the `to` rule.
 */

internal const val STORY_TARGET_FIELD = "to"
internal const val STORY_TARGET_TYPE = "Profile"
internal const val STORY_TARGET_GROUP_FIELD = "target_group"
internal const val STORY_TARGET_GROUP_TYPE = "Group"
internal const val VIEWER_JOIN_STATE_FIELD = "viewer_join_state"

/**
 * Names the join state enum carries. The two Join button states are the extension's
 * `GroupPosts.NOT_JOINED`; MEMBER is the state that keeps your groups' posts.
 */
internal val JOIN_STATE_NAMES = listOf("CAN_JOIN", "CAN_REQUEST", "MEMBER")

/** The extension class that reads the join state, and the three accessors this patch fills in. */
internal const val GROUP_POSTS = "$EXTENSION_PACKAGE/feed/GroupPosts;"
internal const val STORY_TARGET_STUB = "storyTarget"
internal const val STORY_TARGET_GROUP_STUB = "storyTargetGroup"
internal const val JOIN_STATE_STUB = "joinState"

/** Every accessor [story] declares of its `to` as a Profile. The patch wants exactly one. */
internal fun storyTargetAccessors(story: ClassDef): List<Method> =
    storyModelAccessors(story, STORY_TARGET_FIELD, STORY_TARGET_TYPE)

/** Every accessor [story] declares of its `target_group` as a Group. The patch takes one, or none. */
internal fun storyTargetGroupAccessors(story: ClassDef): List<Method> =
    storyModelAccessors(story, STORY_TARGET_GROUP_FIELD, STORY_TARGET_GROUP_TYPE)

/** Every accessor [profile] declares of its join state. The patch wants exactly one. */
internal fun joinStateAccessors(profile: ClassDef): List<Method> =
    profile.methods.filter { isModelEnumAccessor(it, VIEWER_JOIN_STATE_FIELD) }

/** Whether [classDef] is the join state enum: an Enum whose static initializer names [JOIN_STATE_NAMES]. */
internal fun isJoinStateEnum(classDef: ClassDef): Boolean {
    if (classDef.superclass != "Ljava/lang/Enum;") return false
    val init = classDef.methods.firstOrNull { it.name == "<clinit>" } ?: return false
    return JOIN_STATE_NAMES.all { holdsString(init, it) }
}

/**
 * The story's accessor of its `to`, its accessor of its `target_group` (null when the build declares
 * none), and the profile's accessor of its join state.
 */
internal class GroupJoinAccessors(val target: Method, val targetGroup: Method?, val joinState: Method)

/**
 * The accessors, held to the evidence the rule rests on: one `to` accessor on GraphQLStory, its
 * profile a tree model the extension can ask for a type name, one join state accessor on that
 * profile, and an enum answering it that names the states. A `target_group` accessor is taken when
 * the story declares one, and it has to answer the class `to` does, since the join state stub casts
 * to it. Throws a [PatchException] otherwise.
 */
internal fun groupJoinAccessors(): GroupJoinAccessors {
    val story = classDefBy(GRAPHQL_STORY)
    val targets = storyTargetAccessors(story)
    val target = targets.singleOrNull() ?: throw PatchException(
        "GraphQLStory has ${targets.size} accessors of $STORY_TARGET_FIELD as $STORY_TARGET_TYPE, expected one: " +
            targets.joinToString { it.name },
    )
    val groups = storyTargetGroupAccessors(story)
    if (groups.size > 1) {
        throw PatchException(
            "GraphQLStory has ${groups.size} accessors of $STORY_TARGET_GROUP_FIELD as $STORY_TARGET_GROUP_TYPE, " +
                "expected at most one: ${groups.joinToString { it.name }}",
        )
    }
    val targetGroup = groups.singleOrNull()
    if (targetGroup != null && targetGroup.returnType != target.returnType) {
        throw PatchException(
            "GraphQLStory->${targetGroup.name} answers its $STORY_TARGET_GROUP_FIELD as ${targetGroup.returnType}, " +
                "not ${target.returnType} like its $STORY_TARGET_FIELD",
        )
    }
    val profile = classDefByOrNull(target.returnType)
        ?: throw PatchException("${target.returnType}, GraphQLStory's $STORY_TARGET_FIELD, isn't in this Facebook build")
    if (profile.superclass != BASE_MODEL_WITH_TREE) {
        throw PatchException("${profile.type} isn't a BaseModelWithTree, so its type name can't be read")
    }
    val states = joinStateAccessors(profile)
    val state = states.singleOrNull() ?: throw PatchException(
        "${profile.type} has ${states.size} accessors of $VIEWER_JOIN_STATE_FIELD, expected one: " +
            states.joinToString { it.name },
    )
    val enum = classDefByOrNull(state.returnType)
    if (enum == null || !isJoinStateEnum(enum)) {
        throw PatchException("${state.returnType} isn't an enum naming ${JOIN_STATE_NAMES.joinToString()}")
    }
    return GroupJoinAccessors(target, targetGroup, state)
}

/**
 * Fills in the extension's GroupPosts stubs with the accessors [groupJoinAccessors] finds, the
 * `target_group` one only when the build declares it. Answers what it found, so a caller can say
 * when a build has no `target_group`.
 */
internal fun fillGroupJoinStubs(): GroupJoinAccessors {
    val found = groupJoinAccessors()
    fillStoryModelStub(GROUP_POSTS, STORY_TARGET_STUB, found.target)
    found.targetGroup?.let { fillStoryModelStub(GROUP_POSTS, STORY_TARGET_GROUP_STUB, it) }
    fillStoryModelStub(GROUP_POSTS, JOIN_STATE_STUB, found.joinState)
    return found
}

/*
 * The shape of a story posted to no profile (#195, third report, read from 584 on 2026-10-29). A kept
 * group post with no `to` and no attached story names its group somewhere else, and Debug logging
 * says where, as GraphQL type names only: the entities the title's ranges point at
 * (GraphQLStory.A09 `title` as TextWithEntities 0xdb1d8904, GraphQLTextWithEntities.A03 `ranges`
 * as an EntityAtRange list of the generic model LX/45C, whose A0O `entity` is a GraphQLEntity), the
 * story's `shareable` (A02, a GraphQLEntity) and each attachment's `target` (GraphQLStoryAttachment.A05
 * `target` as Node, an LX/45C). LX/45C is the class the story's `to` is read as too, so a target
 * typed Group can be asked its join state through the join state stub. GraphQLEntity answers its
 * type name and nothing more.
 */
internal const val STORY_TITLE_FIELD = "title"
internal const val STORY_TITLE_TYPE = "TextWithEntities"
internal const val STORY_SHAREABLE_FIELD = "shareable"
internal const val STORY_SHAREABLE_TYPE = "Entity"
internal const val TITLE_RANGES_FIELD = "ranges"
internal const val TITLE_RANGE_TYPE = "EntityAtRange"
internal const val RANGE_ENTITY_FIELD = "entity"
internal const val RANGE_ENTITY_TYPE = "Entity"
internal const val ATTACHMENT_TARGET_FIELD = "target"
internal const val ATTACHMENT_TARGET_TYPE = "Node"

/** The five GroupPosts stubs the shape is read through. */
internal const val STORY_TITLE_STUB = "storyTitle"
internal const val STORY_SHAREABLE_STUB = "storyShareable"
internal const val TITLE_RANGES_STUB = "titleRanges"
internal const val RANGE_ENTITY_STUB = "rangeEntity"
internal const val ATTACHMENT_TARGET_STUB = "attachmentTarget"

/** The accessors a story's shape is read through, each on the class the one before it answers. */
internal class StoryShapeAccessors(
    val title: Method,
    val shareable: Method,
    val ranges: Method,
    val entity: Method,
    val target: Method,
)

private fun one(found: List<Method>, owner: String, field: String, type: String): Method =
    found.singleOrNull() ?: throw PatchException(
        "$owner has ${found.size} accessors of $field as $type, expected one: ${found.joinToString { it.name }}",
    )

/**
 * The five accessors, each held to one match on its class: the story's title and shareable, the
 * title class's ranges list, the range class's entity, and the attachment class's target. Throws a
 * [PatchException] when a class or an accessor is missing or ambiguous.
 */
internal fun storyShapeAccessors(): StoryShapeAccessors {
    val story = classDefBy(GRAPHQL_STORY)
    val title = one(modelAccessors(story, STORY_TITLE_FIELD, STORY_TITLE_TYPE), GRAPHQL_STORY, STORY_TITLE_FIELD, STORY_TITLE_TYPE)
    val shareable = one(
        modelAccessors(story, STORY_SHAREABLE_FIELD, STORY_SHAREABLE_TYPE), GRAPHQL_STORY, STORY_SHAREABLE_FIELD, STORY_SHAREABLE_TYPE,
    )
    val text = classDefByOrNull(title.returnType)
        ?: throw PatchException("${title.returnType}, GraphQLStory's $STORY_TITLE_FIELD, isn't in this Facebook build")
    val ranges = one(
        text.methods.filter { isModelListAccessor(it, text.type, TITLE_RANGES_FIELD, TITLE_RANGE_TYPE) },
        text.type, TITLE_RANGES_FIELD, TITLE_RANGE_TYPE,
    )
    val rangeClass = ranges.loadedClass()
        ?: throw PatchException("${text.type}->${ranges.name} doesn't name the class it reads its $TITLE_RANGES_FIELD as")
    val range = classDefByOrNull(rangeClass)
        ?: throw PatchException("$rangeClass, the $TITLE_RANGES_FIELD element, isn't in this Facebook build")
    val entity = one(modelAccessors(range, RANGE_ENTITY_FIELD, RANGE_ENTITY_TYPE), range.type, RANGE_ENTITY_FIELD, RANGE_ENTITY_TYPE)
    val attachment = classDefByOrNull(GRAPHQL_STORY_ATTACHMENT)
        ?: throw PatchException("$GRAPHQL_STORY_ATTACHMENT isn't in this Facebook build")
    val target = one(
        modelAccessors(attachment, ATTACHMENT_TARGET_FIELD, ATTACHMENT_TARGET_TYPE),
        GRAPHQL_STORY_ATTACHMENT, ATTACHMENT_TARGET_FIELD, ATTACHMENT_TARGET_TYPE,
    )
    // The join state stub casts to the class the story's `to` is read as, so a target handed to it
    // has to be read as that class too.
    val profile = storyTargetAccessors(story).singleOrNull()?.returnType
    if (target.returnType != profile) {
        throw PatchException("$GRAPHQL_STORY_ATTACHMENT->${target.name} answers ${target.returnType}, not $profile")
    }
    return StoryShapeAccessors(title, shareable, ranges, entity, target)
}

/** Fills in the extension's five shape stubs on GroupPosts with the accessors [storyShapeAccessors] finds. */
internal fun fillStoryShapeStubs() {
    val found = storyShapeAccessors()
    fillStoryModelStub(GROUP_POSTS, STORY_TITLE_STUB, found.title)
    fillStoryModelStub(GROUP_POSTS, STORY_SHAREABLE_STUB, found.shareable)
    fillStoryModelStub(GROUP_POSTS, TITLE_RANGES_STUB, found.ranges)
    fillStoryModelStub(GROUP_POSTS, RANGE_ENTITY_STUB, found.entity)
    fillStoryModelStub(GROUP_POSTS, ATTACHMENT_TARGET_STUB, found.target)
}

/*
 * A group a story's title names (#195). A title range's entity is a GraphQLEntity, which answers its
 * type name and nothing more, so one typed Group is read again as the class the story's `to` is read
 * as, the one the join state stub casts to. Facebook turns one model class into another the same way:
 * its TreeConverter (LX/02d3 on 585) and the group header's Join button call TreeJNI's public native
 * `reinterpret(Class, int)` with the class and the type tag wanted. The patch hands the extension that
 * class with a `const-class` in place of the stub's own load, and the extension makes the call by
 * reflection.
 */
internal const val TARGET_CLASS_STUB = "storyTargetClass"
internal const val TREE_REINTERPRET = "reinterpret"

/** Whether [tree] has the public `reinterpret(Class, int)` answering a tree that the extension calls. */
internal fun hasPublicReinterpret(tree: ClassDef): Boolean = tree.methods.any {
    it.name == TREE_REINTERPRET && it.returnType == TREE_JNI &&
        it.parameterTypes.map { type -> type.toString() } == listOf("Ljava/lang/Class;", "I") &&
        AccessFlags.PUBLIC.isSet(it.accessFlags) && !AccessFlags.STATIC.isSet(it.accessFlags)
}

/**
 * Fills in the extension's `storyTargetClass` stub on GroupPosts with the class GraphQLStory's one
 * `to` accessor answers. Throws a [PatchException] when TreeJNI has no public reinterpret, the story
 * has no single `to` accessor, its class isn't in the build or the stub is missing.
 */
internal fun fillStoryTargetClassStub() {
    val tree = classDefByOrNull(TREE_JNI) ?: throw PatchException("$TREE_JNI isn't in this Facebook build")
    if (!hasPublicReinterpret(tree)) throw PatchException("TreeJNI has no public $TREE_REINTERPRET(Class, int)")
    val targets = storyTargetAccessors(classDefBy(GRAPHQL_STORY))
    val target = targets.singleOrNull() ?: throw PatchException(
        "GraphQLStory has ${targets.size} accessors of $STORY_TARGET_FIELD as $STORY_TARGET_TYPE, expected one: " +
            targets.joinToString { it.name },
    )
    classDefByOrNull(target.returnType)
        ?: throw PatchException("${target.returnType}, GraphQLStory's $STORY_TARGET_FIELD, isn't in this Facebook build")
    val stub = mutableClassDefBy(GROUP_POSTS).methods.singleOrNull {
        it.name == TARGET_CLASS_STUB && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.returnType == "Ljava/lang/Object;" &&
            it.parameterTypes.map { type -> type.toString() } == listOf("Ljava/lang/Object;")
    } ?: throw PatchException("$GROUP_POSTS has no static Object $TARGET_CLASS_STUB(Object)")
    // The stub loads its NOT_PATCHED answer and returns it. The load becomes the class, in the
    // register the stub's own return reads, so the frame and the return stay the stub's.
    val register = notPatchedLoad(stub)
        ?: throw PatchException("$GROUP_POSTS->$TARGET_CLASS_STUB isn't a load of its answer and its return")
    stub.replaceInstruction(0, "const-class v$register, ${target.returnType}")
}

/** The register [stub]'s first instruction loads a static object into, when its second returns it. */
internal fun notPatchedLoad(stub: Method): Int? {
    val code = stub.implementation?.instructions?.toList() ?: return null
    if (code.size != 2 || code[0].opcode != Opcode.SGET_OBJECT || code[1].opcode != Opcode.RETURN_OBJECT) return null
    val register = (code[0] as OneRegisterInstruction).registerA
    return if ((code[1] as OneRegisterInstruction).registerA == register && register < 256) register else null
}

/** The query parameter asking Home for each group's join state. */
internal const val JOIN_STATE_QUERY_FLAG = "should_include_viewer_join_state"

internal const val ASK_FOR_JOIN_STATE = "$GROUP_POSTS->askForJoinState(Z)Z"

/**
 * The index of the `move-result` holding the boolean [method] hands over as [JOIN_STATE_QUERY_FLAG]:
 * right before the name, right after a call answering a boolean. Null unless the method holds the
 * name once, in that shape.
 */
internal fun joinStateFlagAnswer(method: Method): Int? {
    val code = method.implementation?.instructions?.toList() ?: return null
    val name = code.indices.singleOrNull { index ->
        ((code[index] as? ReferenceInstruction)?.reference as? StringReference)?.string == JOIN_STATE_QUERY_FLAG
    } ?: return null
    val answer = name - 1
    if (answer < 1 || code[answer].opcode != Opcode.MOVE_RESULT) return null
    val asked = (code[answer - 1] as? ReferenceInstruction)?.reference as? MethodReference ?: return null
    return if (asked.returnType == "Z") answer else null
}

/** The methods outside the extension holding [JOIN_STATE_QUERY_FLAG]. */
internal fun joinStateFlagHolders(): List<Method> =
    classDefByStrings(JOIN_STATE_QUERY_FLAG, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .distinctBy { it.type }
        .flatMap { methodsHolding(it, JOIN_STATE_QUERY_FLAG) }

/**
 * Hands Home's answer for [JOIN_STATE_QUERY_FLAG] to the extension as it comes back, in its own
 * register. Refuses unless one method sets the flag, once, from a boolean answer, and nothing jumps
 * to the name past the hook.
 */
internal fun askForJoinState() {
    val holders = joinStateFlagHolders()
    val method = holders.singleOrNull()
        ?: throw PatchException("expected one method setting \"$JOIN_STATE_QUERY_FLAG\", found ${holders.size}")
    val answer = joinStateFlagAnswer(method)
        ?: throw PatchException("${method.definingClass}->${method.name} doesn't set \"$JOIN_STATE_QUERY_FLAG\" from a boolean answer")
    val register = (method.implementation!!.instructions.elementAt(answer) as OneRegisterInstruction).registerA
    val mutable = mutableClassDefBy(method.definingClass).findMutableMethodOf(method)
    val name = mutable.implementation!!.instructions[answer + 1] as BuilderInstruction
    if (name.location.labels.isNotEmpty()) {
        throw PatchException("${method.definingClass}->${method.name} jumps to \"$JOIN_STATE_QUERY_FLAG\" past its answer")
    }
    mutable.addInstructions(
        answer + 1,
        """
            invoke-static/range { v$register .. v$register }, $ASK_FOR_JOIN_STATE
            move-result v$register
        """,
    )
}
