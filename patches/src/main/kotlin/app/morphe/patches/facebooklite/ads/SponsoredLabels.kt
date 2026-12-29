/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Hiding a Lite ad by its "Sponsored" or "Ad" label, together with every feed row of the ad's
 * group, with Lite's hidden flag set and no height, follows ngkbthg/facebook-lite-morphe
 * (GPL-3.0, the BlazeFTL lineage, named in NOTICE), which does it
 * after Lite's props decoder fills in the feed list, component 30001. That project names one
 * build's fields. The anchors that find them in any build, the hook on the feed list's own layout
 * and this code are Hushfacebook's.
 */
package app.morphe.patches.facebooklite.ads

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.superclassChain
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

/** The extension class that reads Lite's feed for sponsored labels. */
internal const val LITE_LABELS_CLASS = "Lapp/morphe/extension/facebooklite/ads/SponsoredLabels;"

/** Called at the top of a list's layout, before the list stacks its rows by height. */
internal const val LITE_LAYING_OUT = "$LITE_LABELS_CLASS->layingOut(Ljava/lang/Object;)V"

/** The component id Lite gives its news feed list. */
internal const val LITE_FEED_LIST_ID = 30001

private const val ARRAY_LIST = "Ljava/util/ArrayList;"
private const val STRING = "Ljava/lang/String;"
private const val SPARSE_ARRAY = "Landroid/util/SparseArray;"
private const val MAP_GET = "Ljava/util/Map;->get(Ljava/lang/Object;)Ljava/lang/Object;"

/**
 * Lite's component tree, found in the APK being patched. Redex renames all of it in every build
 * (arm64 and armeabi-v7a differ too), so each part is found from what it does:
 *
 * - the feed list's layout is the method of the feed unit class (or a superclass) that compares a
 *   component's short [id] with [LITE_FEED_LIST_ID], and [node] is the class declaring that field;
 * - the [tree] interface is the node's interface with one method that answers an ArrayList, the
 *   component's children;
 * - [parent] is the node's one field of that interface, and [height] is the field its getHeight()
 *   reads;
 * - [hidden] is the flag the node's one boolean method answers, after it looks for an override in
 *   a Map (where the node is abstract, the flag its direct subclass's override of that method
 *   answers);
 * - [group] is the number Lite keys its per-post SparseArray with as it walks a list's children;
 * - the [text] interface extends one of the node's other interfaces and declares one getter and one
 *   setter of a String, the component's text.
 */
internal data class LiteFeedTree(
    val layout: Method,
    val node: String,
    val id: FieldReference,
    val tree: String,
    val children: String,
    val parent: FieldReference,
    val height: FieldReference,
    val hidden: FieldReference,
    val group: FieldReference,
    val text: String,
    val textGetter: String,
)

/** Finds [LiteFeedTree] and puts the hook at the top of the feed list's layout. */
internal fun hookLiteFeedLayout(unitClass: String): LiteFeedTree {
    val tree = findLiteFeedTree(unitClass)
    val layout = mutableClassDefBy(tree.layout.definingClass).methods.single {
        it.name == tree.layout.name && it.parameterTypes.isEmpty() && it.returnType == "V" &&
            !AccessFlags.STATIC.isSet(it.accessFlags)
    }
    layout.addInstructions(0, "invoke-static/range { p0 .. p0 }, $LITE_LAYING_OUT")
    return tree
}

internal fun findLiteFeedTree(unitClass: String): LiteFeedTree {
    val compares = superclassChain(unitClass).mapNotNull { classDefByOrNull(it) }.toList().flatMap { classDef ->
        classDef.methods.filter { method ->
            !AccessFlags.STATIC.isSet(method.accessFlags) && method.parameterTypes.isEmpty() && method.returnType == "V"
        }.mapNotNull { method -> method.feedListIdRead()?.let { method to it } }
    }
    val (layout, id) = compares.singleOrNull()
        ?: throw PatchException("${compares.size} layouts of $unitClass compare a component with the feed list's id $LITE_FEED_LIST_ID, not one")
    if (layout.liteCode().branchesOntoStart()) {
        throw PatchException("Something in ${layout.definingClass}->${layout.name} branches onto its first instruction")
    }
    val node = id.definingClass
    val nodeDef = classDefBy(node)

    val trees = nodeDef.interfaces.mapNotNull { type ->
        classDefByOrNull(type)?.methods?.filter { it.parameterTypes.isEmpty() && it.returnType == ARRAY_LIST }
            ?.singleOrNull()?.let { type to it.name }
    }
    val (tree, children) = trees.singleOrNull()
        ?: throw PatchException("$node has ${trees.size} interfaces with one method answering its children, not one")

    val parents = nodeDef.fields.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == tree }
    val parent = parents.singleOrNull() ?: throw PatchException("$node holds ${parents.size} fields of $tree, not its one parent")

    val height = nodeDef.methods.singleOrNull {
        it.name == "getHeight" && it.parameterTypes.isEmpty() && it.returnType == "I"
    }?.liteCode()?.filter { it.opcode == Opcode.IGET }?.map { it.fieldRead() }?.singleOrNull()
        ?: throw PatchException("$node->getHeight() doesn't read one int field")

    fun Method.answersBoolean() = !AccessFlags.STATIC.isSet(accessFlags) && parameterTypes.isEmpty() && returnType == "Z"
    val declared = nodeDef.methods.filter { it.answersBoolean() }
    // A build whose Redex kept the node abstract (545's armeabi-v7a 518102736) declares the getter
    // there with no body and answers it in the node's one direct subclass.
    val booleans = declared.filter { it.implementation != null }.ifEmpty {
        val names = declared.map { it.name }.toSet()
        val overrides = mutableListOf<Method>()
        if (names.isNotEmpty()) {
            classDefForEachReferencing(types = listOf(node)) { classDef ->
                if (classDef.superclass != node) return@classDefForEachReferencing
                overrides += classDef.methods.filter { it.name in names && it.implementation != null && it.answersBoolean() }
            }
        }
        overrides
    }
    val hidden = booleans.singleOrNull()?.liteCode()?.let { code ->
        val read = code.getOrNull(code.size - 2)
        if (code.lastOrNull()?.opcode == Opcode.RETURN && read?.opcode == Opcode.IGET_BOOLEAN &&
            code.any { it.methodDescriptor() == MAP_GET }
        ) {
            read.fieldRead()
        } else {
            null
        }
    } ?: throw PatchException("$node's ${booleans.size} boolean methods don't answer its hidden flag after a Map lookup")

    val groups = mutableSetOf<String>()
    var group: FieldReference? = null
    classDefForEachReferencing(types = listOf(SPARSE_ARRAY)) { classDef ->
        for (method in classDef.methods) {
            val code = method.liteCode()
            if (code.none { (it.methodCall()?.name == children) && it.methodCall()?.returnType == ARRAY_LIST }) continue
            for ((index, instruction) in code.withIndex()) {
                val call = instruction.methodCall() ?: continue
                if (call.definingClass != SPARSE_ARRAY || call.name != "get" || instruction !is FiveRegisterInstruction) continue
                val key = instruction.registerD
                val source = (index - 1 downTo 0).map { code[it] }.firstOrNull {
                    it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == key
                } ?: continue
                if (source.opcode != Opcode.IGET) continue
                val read = source.fieldRead()
                if (read.definingClass != node) continue
                groups += read.name
                group = read
            }
        }
    }
    if (groups.size != 1) throw PatchException("Lite keys its per-post SparseArray with ${groups.size} fields of $node, not one: $groups")

    val others = nodeDef.interfaces.filter { it != tree }
    val texts = mutableListOf<Pair<String, String>>()
    classDefForEachReferencing(types = others) { classDef ->
        if (!AccessFlags.INTERFACE.isSet(classDef.accessFlags) || classDef.interfaces.none { it in others }) {
            return@classDefForEachReferencing
        }
        val getters = classDef.methods.filter { it.parameterTypes.isEmpty() && it.returnType == STRING }
        val setters = classDef.methods.filter { it.parameterTypes.map(CharSequence::toString) == listOf(STRING) && it.returnType == "V" }
        if (getters.size == 1 && setters.size == 1) texts += classDef.type to getters.single().name
    }
    val (text, textGetter) = texts.singleOrNull()
        ?: throw PatchException("${texts.size} interfaces beside $tree read and set a component's text, not one")

    return LiteFeedTree(layout, node, id, tree, children, parent, height, hidden, group!!, text, textGetter)
}

/**
 * Fills the extension's stubs with reads of Lite's components. Each works in its own parameter
 * registers only, so a stub's register count doesn't matter, and the extension asks whether an
 * object is a component before it reads one.
 */
internal fun fillLiteFeedStubs(tree: LiteFeedTree) {
    val labels = mutableClassDefBy(LITE_LABELS_CLASS)
    fun stub(name: String, returnType: String, vararg parameters: String) = labels.methods.singleOrNull {
        it.name == name && it.returnType == returnType && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == parameters.toList()
    } ?: throw PatchException("$LITE_LABELS_CLASS has no static $returnType $name(${parameters.joinToString()})")

    val node = tree.node
    stub("isLiteComponent", "Z", "Ljava/lang/Object;").addInstructions(
        0,
        """
            instance-of p0, p0, $node
            return p0
        """,
    )
    stub("isLiteText", "Z", "Ljava/lang/Object;").addInstructions(
        0,
        """
            instance-of p0, p0, ${tree.text}
            return p0
        """,
    )
    for ((name, field) in listOf("componentId" to tree.id, "componentGroup" to tree.group, "componentHeight" to tree.height)) {
        val read = if (field.type == "S") "iget-short" else "iget"
        stub(name, "I", "Ljava/lang/Object;").addInstructions(
            0,
            """
                check-cast p0, $node
                $read p0, p0, ${field.smali()}
                return p0
            """,
        )
    }
    stub("componentParent", "Ljava/lang/Object;", "Ljava/lang/Object;").addInstructions(
        0,
        """
            check-cast p0, $node
            iget-object p0, p0, ${tree.parent.smali()}
            return-object p0
        """,
    )
    stub("componentChildren", "Ljava/lang/Object;", "Ljava/lang/Object;").addInstructions(
        0,
        """
            check-cast p0, ${tree.tree}
            invoke-interface { p0 }, ${tree.tree}->${tree.children}()$ARRAY_LIST
            move-result-object p0
            return-object p0
        """,
    )
    stub("componentText", STRING, "Ljava/lang/Object;").addInstructions(
        0,
        """
            check-cast p0, ${tree.text}
            invoke-interface { p0 }, ${tree.text}->${tree.textGetter}()$STRING
            move-result-object p0
            return-object p0
        """,
    )
    stub("hideComponent", "V", "Ljava/lang/Object;", "Z", "I").addInstructions(
        0,
        """
            check-cast p0, $node
            iput-boolean p1, p0, ${tree.hidden.smali()}
            iput p2, p0, ${tree.height.smali()}
            return-void
        """,
    )
}

/** The id field a layout reads and compares with [LITE_FEED_LIST_ID]: iget-short, the constant, then if-eq or if-ne on both. */
private fun Method.feedListIdRead(): FieldReference? {
    val code = liteCode()
    for (index in 0 until code.size - 2) {
        val read = code[index]
        val literal = code[index + 1]
        val compare = code[index + 2]
        if (read.opcode != Opcode.IGET_SHORT || (literal as? NarrowLiteralInstruction)?.narrowLiteral != LITE_FEED_LIST_ID) continue
        if (compare.opcode != Opcode.IF_NE && compare.opcode != Opcode.IF_EQ) continue
        val compared = setOf((compare as TwoRegisterInstruction).registerA, compare.registerB)
        if (compared != setOf((read as TwoRegisterInstruction).registerA, (literal as OneRegisterInstruction).registerA)) continue
        return read.fieldRead()
    }
    return null
}

/** Whether a branch or switch lands on the method's first instruction, where the hook goes. */
private fun List<Instruction>.branchesOntoStart(): Boolean {
    var address = 0
    for (instruction in this) {
        if (instruction is SwitchPayload || (instruction is OffsetInstruction && address + instruction.codeOffset == 0)) return true
        address += instruction.codeUnits
    }
    return false
}

private fun Method.liteCode(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

private fun Instruction.fieldRead(): FieldReference = (this as ReferenceInstruction).reference as FieldReference

private fun Instruction.methodDescriptor(): String? = methodCall()?.descriptor()
