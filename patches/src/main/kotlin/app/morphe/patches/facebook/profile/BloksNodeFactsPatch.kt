/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.profile

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.util.executeBytecode
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

/** The extension's interface each Bloks node class gets. */
internal const val BLOKS_NODE = "$EXTENSION_PACKAGE/profile/BloksNode;"

/** Its methods and the field behind the last two. */
internal const val NODE_ATTRIBUTES = "hushfacebookAttributes"
internal const val NODE_FACTS = "hushfacebookFacts"
internal const val NODE_SET_FACTS = "hushfacebookSetFacts"
internal const val NODE_FACTS_FIELD = "hushfacebookFacts"

/**
 * Gives each Bloks node class the extension's BloksNode (#727, discussion #719): a method answering
 * the SparseArray the node keeps its attributes in, and an int field with a getter and a setter
 * where the hooks on the child getters keep what they learned about the node. Those getters run
 * before every Bloks list the app lays out, so the hooks read each node once, without reflection,
 * and a list that's neither the Menu nor a profile costs a field read per child.
 *
 * Shared by every patch hooking those getters. When it can't find the node classes the hooks read
 * nodes by reflection, as before.
 */
internal val bloksNodeFactsPatch = patch {
    dependsOn(facebookExtensionPatch)

    executeBytecode {
        try {
            giveBloksNodesFacts()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so the Bloks hooks read each node by reflection.")
        }
    }
}

/** Adds BloksNode to every Bloks node class; answers their types. */
internal fun BytecodePatchContext.giveBloksNodesFacts(): List<String> =
    bloksNodes().map { node ->
        mutableClassDefBy(node.type).giveFacts()
        node.type
    }

/**
 * Adds BloksNode to this node class: its one instance SparseArray field answered, and a volatile int
 * of its own. Refuses a class with no such field, or two, or one that already has these names.
 */
internal fun MutableClass.giveFacts() {
    val attributes = instanceFields.filter { it.type == SPARSE_ARRAY }
    val field = attributes.singleOrNull()
        ?: throw PatchException("$PROFILE_NOTES_PATCH: Bloks node $type has ${attributes.size} SparseArray fields of its own, not one")
    if (methods.any { it.name in setOf(NODE_ATTRIBUTES, NODE_FACTS, NODE_SET_FACTS) } || instanceFields.any { it.name == NODE_FACTS_FIELD }) {
        throw PatchException("$PROFILE_NOTES_PATCH: Bloks node $type already has a $NODE_FACTS")
    }
    if (BLOKS_NODE !in interfaces) interfaces.add(BLOKS_NODE)
    instanceFields.add(
        ImmutableField(type, NODE_FACTS_FIELD, "I", AccessFlags.PUBLIC.value or AccessFlags.VOLATILE.value, null, null, null)
            .toMutable(),
    )
    addMethod(NODE_ATTRIBUTES, emptyList(), SPARSE_ARRAY, 2,
        """
            iget-object v0, p0, $type->${field.name}:$SPARSE_ARRAY
            return-object v0
        """)
    addMethod(NODE_FACTS, emptyList(), "I", 2,
        """
            iget v0, p0, $type->$NODE_FACTS_FIELD:I
            return v0
        """)
    addMethod(NODE_SET_FACTS, listOf("I"), "V", 2,
        """
            iput p1, p0, $type->$NODE_FACTS_FIELD:I
            return-void
        """)
}

private fun MutableClass.addMethod(name: String, parameters: List<String>, returns: String, registers: Int, smali: String) {
    ImmutableMethod(
        type,
        name,
        parameters.map { ImmutableMethodParameter(it, null, null) },
        returns,
        AccessFlags.PUBLIC.value,
        null,
        null,
        MutableMethodImplementation(registers),
    ).toMutable().apply {
        addInstructions(0, smali)
        methods.add(this)
    }
}
