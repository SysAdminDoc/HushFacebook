/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed

import app.morphe.Fixtures
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the "Stories you might like" rule reads, found in the Facebook builds the bundle declares
 * the way the "Hide suggested and promoted posts" patch finds it.
 *
 * Every declared build has to carry exactly one `getTypeName()` answering DiscoverFeedUnit, the
 * shared model that also answers StoriesTrayFeedUnit or, on 591, the unit's own model under its kept
 * name; DiscoverUnitComponent's kept layout manager
 * has to take exactly one class that reads the unconnected flag, itself or (585) through the unit
 * model's accessor; that class and the accessors it asks have to be the only places in the APK the
 * flag is read; and every method that builds it has to check the unit's type
 * tag is DiscoverFeedUnit first, or hold a unit of 591's own model, which ties the flag to that unit.
 * Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class StoriesYouMightLikeFixtureTest {
    private fun isTypeName(method: Method) =
        method.name == "getTypeName" && method.parameterTypes.isEmpty() && method.returnType == "Ljava/lang/String;"

    private fun builds(method: Method, types: Set<String>) = method.implementation?.instructions?.any {
        it.opcode == Opcode.NEW_INSTANCE && ((it as ReferenceInstruction).reference as TypeReference).type in types
    } == true

    /** Whether [method] asks whether something is a [type], or reads a field declared as one. */
    private fun holdsA(method: Method, type: String) = method.implementation?.instructions?.any {
        when (it.opcode) {
            Opcode.INSTANCE_OF -> ((it as ReferenceInstruction).reference as TypeReference).type == type
            Opcode.IGET_OBJECT -> ((it as ReferenceInstruction).reference as FieldReference).type == type
            else -> false
        }
    } == true

    private fun loads(method: Method, literal: Int) = method.implementation?.instructions?.any {
        it is NarrowLiteralInstruction && it.opcode.name.startsWith("const") && it.narrowLiteral == literal
    } == true

    @Test
    fun `every declared build reads the unconnected flag once, in the Discover unit's component`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableMapOf<String, String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val layout = FixtureDex.classes(bundle, setOf(DISCOVER_UNIT_LAYOUT))[DISCOVER_UNIT_LAYOUT]
                    ?: throw AssertionError("${bundle.name} has no $DISCOVER_UNIT_LAYOUT")
                val parameters = layout.methods.filter { it.name == "<init>" }
                    .flatMap { constructor -> constructor.parameterTypes.map { it.toString() } }.toSet()
                val parameterClasses = FixtureDex.classes(bundle, parameters)

                val typeNames = mutableListOf<Method>()
                val flagReads = mutableListOf<Method>()
                val parameterBuilders = mutableListOf<Method>()
                FixtureDex.methodsWhere(bundle, { true }) { method ->
                    if (isTypeName(method) && holdsString(method, DISCOVER_FEED_UNIT_TYPE)) typeNames += method
                    if (readsUnconnectedStoriesFlag(method)) flagReads += method
                    if (builds(method, parameters)) parameterBuilders += method
                    false
                }
                // The patch's walk visits the classes naming an accessor's owner; only the ones reading
                // the flag answer, so the readers' own classes stand in for it here.
                val readerClasses = FixtureDex.classes(bundle, flagReads.map { it.definingClass }.toSet())
                val flagAccessors = { owners: Set<String> ->
                    readerClasses.values.flatMap { unconnectedStoriesAccessors(it, owners) }.toSet()
                }
                val readers = unconnectedStoriesReaders(layout, flagAccessors) { parameterClasses[it] }
                assertEquals("${bundle.name}: layout parameters reading $UNCONNECTED_STORIES_FLAG: ${readers.map { it.type }}",
                    1, readers.size)
                val component = readers.single().type
                val asked = readers.single().methods.flatMap(::booleanAccessorCalls).toSet()
                val builders = parameterBuilders.filter { builds(it, setOf(component)) }

                assertEquals("${bundle.name}: getTypeName() answering $DISCOVER_FEED_UNIT_TYPE", 1, typeNames.size)
                if (version in StoriesBetweenPostsFixtureTest.OWN_DISCOVER_MODEL) {
                    assertEquals("${bundle.name}: the $DISCOVER_FEED_UNIT_TYPE model isn't its own",
                        StoriesBetweenPostsFixtureTest.DISCOVER_FEED_UNIT_MODEL, typeNames.single().definingClass)
                } else {
                    assertTrue("${bundle.name}: the $DISCOVER_FEED_UNIT_TYPE model isn't the shared Stories one",
                        holdsString(typeNames.single(), StoriesBetweenPostsFixtureTest.STORIES_TRAY))
                }
                // Every read of the flag is the component's own, or an accessor the component asks.
                assertTrue("${bundle.name}: nothing reads $UNCONNECTED_STORIES_FLAG", flagReads.isNotEmpty())
                for (read in flagReads) {
                    val owner = readerClasses.getValue(read.definingClass)
                    assertTrue("${bundle.name}: ${read.definingClass}->${read.name} reads $UNCONNECTED_STORIES_FLAG " +
                        "outside $component and the accessors it asks",
                        read.definingClass == component ||
                            (owner.interfaces + owner.type).any { "$it->${read.name}" in asked })
                }
                // The control that ties the flag to the unit: the component is built only after a
                // check of the DiscoverFeedUnit type tag, or with a unit of the model of its own.
                assertTrue("${bundle.name}: nothing outside $component builds it",
                    builders.any { it.definingClass != component })
                for (builder in builders.filter { it.definingClass != component }) {
                    val tied = if (version in StoriesBetweenPostsFixtureTest.OWN_DISCOVER_MODEL) {
                        holdsA(builder, StoriesBetweenPostsFixtureTest.DISCOVER_FEED_UNIT_MODEL)
                    } else {
                        loads(builder, treeTypeTag(DISCOVER_FEED_UNIT_TYPE))
                    }
                    assertTrue("${bundle.name}: ${builder.definingClass}->${builder.name} builds $component " +
                        "without a $DISCOVER_FEED_UNIT_TYPE", tied)
                }
                checked[version] = "$component, built by ${builders.map { it.definingClass + "->" + it.name }}"
            }
        }
        assertEquals("a declared build went unchecked: $checked", versions.toSet(), checked.keys)
    }
}
