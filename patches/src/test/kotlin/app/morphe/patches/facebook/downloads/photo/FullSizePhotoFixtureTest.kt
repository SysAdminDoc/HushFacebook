/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.downloads.photo

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.util.MethodUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Open photos at full size on every declared build (#725): the photo viewer's queries leave by one
 * bridge method, SizeAwareImageUtil sets their sizes through one setter and names both sizes the
 * patch sets again, and the patched method hands the query to the helper just before it returns it.
 * Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 *
 * Read 2026-12-21: the method is 589 `E9B` and 591 `EFV`, the query 589 `LX/0GF5;` and 591 `LX/0GKC;`.
 */
class FullSizePhotoFixtureTest {
    private val versions = Fixtures.versions()

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.called() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun Instruction.string() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

    @Test
    fun `each declared build's photo queries ask the extension for their size on the way out`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val owner = FixtureDex.classes(bundle, setOf(PAGINATED_MEDIA_QUERY))[PAGINATED_MEDIA_QUERY]
                assertNotNull("$name: no $PAGINATED_MEDIA_QUERY", owner)
                val found = photoQueryDoor(owner!!)
                assertNotNull("$name: the photo queries don't leave by one method", found)
                val query = found!!.returnType

                val sizers = FixtureDex.classesHolding(bundle, SIZE_AWARE_IMAGES)
                val setter = sizers.flatMap { it.methods }.mapNotNull { querySetter(it, query) }
                    .distinctBy { it.toString() }.singleOrNull()
                assertNotNull("$name: $SIZE_AWARE_IMAGES has no single setter on $query", setter)
                val named = sizers.flatMap { it.methods }.filter { it.implementation != null }
                    .flatMap { method -> method.code().mapNotNull { it.string() } }
                assertTrue("$name: $SIZE_AWARE_IMAGES doesn't set $HIGH_SIZE_PARAMS", named.containsAll(HIGH_SIZE_PARAMS))

                val context = PatchContexts.of(sizers + owner + ExtensionDex.classDef(FULL_SIZE_PHOTOS))
                askForFullSizePhotos()

                val patched = context.mutableClassDefBy(PAGINATED_MEDIA_QUERY)
                val door = patched.methods.single { MethodUtil.methodSignaturesMatch(it, found) }.code()
                val exit = door.indexOfFirst { it.opcode == Opcode.RETURN_OBJECT }
                assertEquals("$name: the query isn't handed to the helper just before it leaves",
                    "$PAGINATED_MEDIA_QUERY->$FULL_SIZE_HELPER($query)V", door[exit - 1].called().toString())
                assertEquals("$name: the call to the subclass's builder isn't left alone",
                    query, door.mapNotNull { it.called() }.last { it.name != FULL_SIZE_HELPER }.returnType)
                assertEquals("$name: the query it returns", (found.code().last() as OneRegisterInstruction).registerA,
                    (door[exit] as OneRegisterInstruction).registerA)

                val helper = patched.methods.single { it.name == FULL_SIZE_HELPER }
                assertTrue("$name: the helper is public and static",
                    AccessFlags.PUBLIC.isSet(helper.accessFlags) && AccessFlags.STATIC.isSet(helper.accessFlags))
                assertEquals("$name: the helper asks once and sets both sizes",
                    listOf(FULL_SIZE_SIDE, setter.toString(), setter.toString()), helper.code().mapNotNull { it.called()?.toString() })
                assertEquals("$name: the sizes it sets", HIGH_SIZE_PARAMS, helper.code().mapNotNull { it.string() })

                val inBuild = context.mutableClassDefBy(FULL_SIZE_PHOTOS).methods.single { it.name == "inBuild" }.code()
                assertEquals("$name: the switch is left out of a build that has it", 1,
                    (inBuild.first { it.opcode == Opcode.CONST_4 } as NarrowLiteralInstruction).narrowLiteral)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
