/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.tabbar

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.navigation.starttab.TAB_TAG
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Classic Home and Menu tabs (#724) on every Facebook build the bundle declares. The extension
 * only reorders the list the tab bar's builder keeps, so this holds the build to what that rests
 * on: the newer layout's Feed icon, missing logo and Menu button in the top bar each come from a
 * check on that same kept list (Reels' id on the lead tab, or no Menu id on the bar), the Menu tab
 * class keeps its one tab in a static field of its own type, and Tab order's call goes in once
 * when Hide tabs and Tab bar at the bottom both put it in. Reads the fixture bundles from
 * HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ClassicTabsFixtureTest {
    private companion object {
        const val FEED_TAB = "Lcom/facebook/feed/tab/FeedTab;"
        const val MENU_TAB = "Lcom/facebook/bookmark/tab/BookmarkTab;"
        const val WORDMARK_BAR = "Lcom/facebook/navigation/navbar/legacy/search/WordmarkNavigationBar;"

        /** FacebookTabs.MENU_ID and VIDEO_ID in the extension. */
        const val MENU_ID = 281710865595635L
        const val VIDEO_ID = 2392950137L
    }

    private fun Method.same(other: Method) = definingClass == other.definingClass && name == other.name &&
        returnType == other.returnType &&
        parameterTypes.map(CharSequence::toString) == other.parameterTypes.map(CharSequence::toString)

    private fun Method.code(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

    private fun Instruction.method(): MethodReference? = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun Method.loads(value: Long) = code().any { it is WideLiteralInstruction && it.wideLiteral == value }

    private fun MethodReference.named(other: Method) = definingClass == other.definingClass && name == other.name &&
        returnType == other.returnType &&
        parameterTypes.map(CharSequence::toString) == other.parameterTypes.map(CharSequence::toString)

    private fun ClassDef.calls(check: Method) = methods.any { method -> method.code().any { it.method()?.named(check) == true } }

    @Test
    fun `each declared build decides the newer layout from the kept tabs, and keeps one Menu tab`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (fixture in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = fixture.name
                val stores = mutableListOf<Pair<Method, Int>>()
                val classes = mutableMapOf<String, ClassDef>()
                var guava: ClassDef? = null
                FixtureDex.forEach(fixture) { dex ->
                    for (classDef in dex.classes) {
                        when (classDef.type) {
                            IMMUTABLE_LIST -> guava = ImmutableClassDef.of(classDef)
                            FEED_TAB, MENU_TAB, WORDMARK_BAR -> classes[classDef.type] = ImmutableClassDef.of(classDef)
                        }
                        if (classDef.fields.none { it.type == NAVIGATION_CONFIG }) continue
                        for (method in classDef.methods) {
                            val store = shownTabStore(method) ?: continue
                            stores += method to store
                            classes[classDef.type] = ImmutableClassDef.of(classDef)
                        }
                    }
                }
                assertEquals("$name: places that keep the shown tabs", 1, stores.size)
                val (builder, store) = stores.single()
                val state = classes.getValue(builder.definingClass)
                val kept = (state.methods.single { it.same(builder) }.code()[store] as ReferenceInstruction)
                    .reference as FieldReference

                // The state's getter of the kept tabs, which both checks read.
                val getters = state.methods.filter { method ->
                    method.parameterTypes.isEmpty() && method.returnType == IMMUTABLE_LIST &&
                        method.code().any {
                            it.opcode == Opcode.IGET_OBJECT && ((it as ReferenceInstruction).reference as FieldReference).let { field ->
                                field.definingClass == kept.definingClass && field.name == kept.name
                            }
                        }
                }
                assertTrue("$name: no getter of the kept tabs", getters.isNotEmpty())
                fun readsKept(method: Method) = method.code().any { call -> getters.any { call.method()?.named(it) == true } }
                fun stateCheck(method: MethodReference) = state.methods.singleOrNull { method.named(it) }

                // Reels on the lead tab: the kept tabs' lead compared with Reels' id.
                val reelsLead = state.methods.filter { method ->
                    method.parameterTypes.isEmpty() && method.returnType == "Z" && method.loads(VIDEO_ID) && readsKept(method) &&
                        method.code().any {
                            it.opcode == Opcode.CHECK_CAST && ((it as ReferenceInstruction).reference as TypeReference).type == TAB_TAG
                        }
                }
                assertEquals("$name: checks of Reels on the lead tab", 1, reelsLead.size)

                // The Menu button in the top bar: no tab with Menu's id among the kept tabs.
                val menuInHeader = state.methods.filter { method ->
                    method.parameterTypes.isEmpty() && method.returnType == "Z" && method.loads(MENU_ID) &&
                        method.code().any { call ->
                            call.method()?.let { stateCheck(it) }?.let { hasTab ->
                                hasTab.parameterTypes.map(CharSequence::toString) == listOf("J") && hasTab.returnType == "Z" &&
                                    readsKept(hasTab)
                            } == true
                        }
                }
                assertEquals("$name: checks for a Menu tab on the bar", 1, menuInHeader.size)

                val feedTab = assertNotNullAndGet("$name: no FeedTab", classes[FEED_TAB])
                assertTrue("$name: Home's icon doesn't ask whether Reels leads", feedTab.calls(reelsLead.single()))
                val wordmark = assertNotNullAndGet("$name: no WordmarkNavigationBar", classes[WORDMARK_BAR])
                assertTrue("$name: the top bar's logo doesn't ask whether Reels leads", wordmark.calls(reelsLead.single()))
                assertTrue("$name: the top bar's Menu button doesn't ask for a Menu tab", wordmark.calls(menuInHeader.single()))

                // Facebook's one Menu tab, which the extension reads when the bar has none.
                val menuTab = assertNotNullAndGet("$name: no BookmarkTab", classes[MENU_TAB])
                val own = menuTab.staticFields.filter { it.type == MENU_TAB }
                assertEquals("$name: BookmarkTab's static fields of its own type", 1, own.size)
                val init = menuTab.methods.single { it.name == "<clinit>" }.code()
                assertTrue("$name: BookmarkTab's <clinit> doesn't keep a new BookmarkTab in ${own.single().name}",
                    init.any { it.opcode == Opcode.NEW_INSTANCE && ((it as ReferenceInstruction).reference as TypeReference).type == MENU_TAB } &&
                        init.any {
                            it.opcode == Opcode.SPUT_OBJECT && ((it as ReferenceInstruction).reference as FieldReference).name == own.single().name
                        })

                // Hide tabs' Tab order and Tab bar at the bottom both put the call in; it goes in once.
                for (both in listOf(false, true)) {
                    val context = PatchContexts.of(listOf(state, guava!!))
                    if (both) tabOrderPatch.execute(context)
                    context.hookTabOrder()
                    val patched = context.mutableClassDefBy(state.type).methods.single { it.same(builder) }
                        .implementation!!.instructions.toList()
                    assertEquals("$name${if (both) " with Hide tabs" else ""}: order calls", 1,
                        patched.count { (it as? ReferenceInstruction)?.reference?.toString() == TAB_ORDER_CALL })
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private fun <T : Any> assertNotNullAndGet(message: String, value: T?): T {
        assertNotNull(message, value)
        return value!!
    }
}
