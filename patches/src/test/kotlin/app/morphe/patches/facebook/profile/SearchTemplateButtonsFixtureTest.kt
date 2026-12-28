/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.profile

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.FixtureDex
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Add friend and Follow on people in search results drawn as native templates (#778), on every
 * declared Facebook build and ABI: the friend request and follow actions' template types resolve to
 * registry cases of their own, each node class that answers a template type gets TemplateNode, and
 * TemplateButtons gets the types.
 */
class SearchTemplateButtonsFixtureTest {
    /** The app as a fixture bundle holds it, each answer kept for the bundle. */
    private class FixtureTemplateDex(private val bundle: File) : TemplateDex {
        private val loading = HashMap<String, List<ClassDef>>()
        private val named = HashMap<String, ClassDef?>()
        private val naming = HashMap<String, List<ClassDef>>()

        override fun classesLoading(string: String) = loading.getOrPut(string) { FixtureDex.classesHolding(bundle, string) }

        override fun classNamed(type: String) = named.getOrPut(type) { FixtureDex.classes(bundle, setOf(type))[type] }

        override fun classesNaming(type: String) = naming.getOrPut(type) { FixtureDex.classesNaming(bundle, type) }
    }

    /** The friend request type read by hand from 591 arm64's registry (LX/05No;->JgA), 2026-12-28. */
    private val knownAddFriend = mapOf("facebook-591.1.0.61.56-arm64-v8a.apkm" to setOf(49792))

    @Test
    fun `native template friend and follow actions resolve, on each declared build and ABI`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val abis = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val actions = resolveTemplateActions(FixtureTemplateDex(bundle))
                println(
                    "$name: type getter ${actions.typeGetter}, add friend ${actions.addFriend}, follow ${actions.follow} " +
                        "(following ${actions.following}), ${actions.actions.size} action types",
                )
                assertEquals("$name: the type getter takes nothing", 0, actions.typeGetter.parameterTypes.size)
                assertEquals("$name: the type getter answers an int", "I", actions.typeGetter.returnType)
                assertTrue("$name: the friend request has a type", actions.addFriend.isNotEmpty())
                assertTrue("$name: following has a type", actions.following.isNotEmpty())
                assertTrue("$name: follow has a type of its own", (actions.follow - actions.following).isNotEmpty())
                assertTrue("$name: every found type is an action", actions.actions.containsAll(actions.addFriend + actions.follow))
                assertTrue("$name: the friend request shares no type with follow", actions.addFriend.none { it in actions.follow })
                assertTrue("$name: most action types are neither", actions.actions.size > 10 * (actions.addFriend.size + actions.follow.size))
                knownAddFriend[name]?.let { assertEquals("$name: the friend request type read by hand", it, actions.addFriend) }

                val found = mutableListOf<ClassDef>()
                FixtureDex.forEach(bundle) { dex -> dex.classes.filterTo(found, ::isBloksNode) }
                val nodes = found.map { ImmutableClassDef.of(it) }
                val context = PatchContexts.of(nodes + ExtensionDex.classDef(TEMPLATE_BUTTONS))
                val given = with(context) {
                    fillTemplateTypes(actions)
                    giveTemplateNodes(actions.typeGetter)
                }
                assertTrue("$name: a Bloks node class answers template types", given.isNotEmpty())
                for (type in given) {
                    val patched = context.mutableClassDefBy(type)
                    assertTrue("$name: $type implements TemplateNode", TEMPLATE_NODE in patched.interfaces)
                    val added = patched.methods.single { it.name == TEMPLATE_TYPE }
                    val code = added.implementation!!.instructions.toList()
                    assertEquals("$name: $type->$TEMPLATE_TYPE's code",
                        listOf(Opcode.INVOKE_INTERFACE, Opcode.MOVE_RESULT, Opcode.RETURN), code.map { it.opcode })
                    assertEquals("$name: $type->$TEMPLATE_TYPE asks the node's own type getter",
                        actions.typeGetter.toString(), (code[0] as ReferenceInstruction).reference.toString())
                }
                val buttons = context.mutableClassDefBy(TEMPLATE_BUTTONS)
                for ((stub, types) in listOf(
                    TEMPLATE_ADD_FRIEND_TYPES to actions.addFriend,
                    TEMPLATE_FOLLOW_TYPES to actions.follow,
                    TEMPLATE_ACTION_TYPES to actions.actions,
                )) {
                    val first = buttons.methods.single { it.name == stub }.implementation!!.instructions.first()
                    assertEquals("$name: TemplateButtons.$stub answers the types",
                        types.sorted().joinToString(","), ((first as ReferenceInstruction).reference as StringReference).string)
                }
                checked += version
                abis += name.substringAfter("-$version-").removeSuffix(".apkm")
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertEquals("a declared ABI has no fixture", Fixtures.declaredAbis(), Fixtures.abisOf(abis))
    }
}
