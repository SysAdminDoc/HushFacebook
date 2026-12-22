/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.ads.sponsoredreels

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.reels.FOLLOWED_REEL_SECTION_FILTER
import app.morphe.patches.facebook.reels.INJECTED_VIDEO
import app.morphe.patches.facebook.reels.THREADS_CARD_ITEM_FILTER
import app.morphe.patches.facebook.reels.THREADS_CARD_SECTION_FILTER
import app.morphe.patches.facebook.reels.filterSectionsWithControllerFirst
import app.morphe.patches.facebook.reels.markInjectedVideo
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * The three methods a Reels page enters by, found in each declared build the way the patch finds
 * them, with both page filters put on each as the two patches put them, and Clean up Reels' Threads
 * card filter on the controller's page method too: the page copied down into
 * v0, the class name in v1, and the answer copied back. 577's controller page method has 15
 * registers, its page in v14, so two more would have put the page out of the filter call's reach.
 *
 * The second test covers the inserts 581's client-side Reels loader uses (#47): the one-item insert,
 * which drops an item both filters empty out, and the static append 580 and 581 have.
 */
class ReelPagesFixtureTest {
    @Before
    @After
    fun forgetMatches() {
        SfdAdInsertFingerprint.clearMatch()
        VideoHomeInsertAdsFingerprint.clearMatch()
    }

    /**
     * Registers and the page's register of the page insert, the announcement and the controller's
     * page method, by build and ABI. 585's arm64 controller page method has 11 registers (584's 13),
     * which still keeps its page in range of the filter call, and 588's has 13 again on both ABIs.
     * 586's Android 9 page insert has one register more than the phone builds', with the page in the
     * last.
     */
    private val expected = mapOf(
        "589.0.0.103.55" to mapOf(
            "arm64-v8a" to listOf(6 to 5, 7 to 6, 13 to 12),
            "armeabi-v7a" to listOf(6 to 5, 7 to 6, 13 to 12),
            "arm64-v8a-minapi28-storeless" to listOf(7 to 6, 7 to 6, 13 to 12),
        ),
        // 590, read by the fixture run 2026-12-13.
        "591.1.0.61.56" to mapOf(
            "arm64-v8a" to listOf(6 to 5, 7 to 6, 11 to 10),
            "armeabi-v7a" to listOf(6 to 5, 7 to 6, 11 to 10),
            "arm64-v8a-minapi28-storeless" to listOf(7 to 6, 7 to 6, 11 to 10),
        ),
    )

    private fun pin(bundle: java.io.File, version: String) =
        expected.getValue(version)[bundle.name.substringAfter("-$version-").substringBefore(".apkm")]
            ?: throw AssertionError("${bundle.name} has no pin")

    private fun MutableMethod.assertFilteredAtTop(where: String, page: Int, at: Int) {
        val body = implementation!!.instructions.toList()
        val copy = body[at] as TwoRegisterInstruction
        assertEquals("$where: copy down", listOf(Opcode.MOVE_OBJECT_FROM16, 0, page), listOf(body[at].opcode, copy.registerA, copy.registerB))
        val call = body[at + 2] as FiveRegisterInstruction
        assertEquals("$where: the filter call", listOf(0, 1), listOf(call.registerC, call.registerD))
        val back = body[at + 4] as TwoRegisterInstruction
        assertEquals("$where: copy back", listOf(Opcode.MOVE_OBJECT_16, page, 0), listOf(body[at + 4].opcode, back.registerA, back.registerB))
    }

    @Test
    fun `both page filters go on the three page methods of each declared build in v0 and v1`() {
        val versions = Fixtures.versions()
        assertEquals("the declared builds", expected.keys, versions)
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                forgetMatches()
                val anchors = FixtureDex.classesHolding(bundle, "VideoHomeDataControllerSfdAdsUtil") +
                    FixtureDex.classesHolding(bundle, "VideoHomeDataControllerImpl.maybeInsertAds")
                val taken = anchors.flatMap { it.methods }.filter { it.name == "<init>" }
                    .flatMap { method -> method.parameterTypes.map { it.toString() } }
                    .filter { it.startsWith("L") }.toSet()
                val classes = anchors + FixtureDex.classes(bundle, taken).values
                val context = PatchContexts.of(classes)

                val pages = with(context) { reelPages(SPONSORED_REELS_PATCH) }
                val methods = listOf(pages.insertPage, pages.announcePage, pages.addPage)
                assertEquals(
                    "${bundle.name}: registers and page register",
                    pin(bundle, version),
                    methods.map { it.implementation!!.registerCount to it.implementation!!.registerCount - 1 },
                )

                pages.insertPage.filterPageFirst("fixture.Ad")
                pages.announcePage.filterPageFirst("fixture.Ad")
                pages.addPage.filterSectionsFirst("fixture.Ad")
                // Hide AI-detected posts puts its own in front, on the same methods.
                pages.insertPage.filterPageFirst("fixture.Model", "Lfixture/Reels;->pages(Ljava/util/Collection;Ljava/lang/String;)Ljava/util/Collection;")
                pages.announcePage.filterPageFirst("fixture.Model", "Lfixture/Reels;->pages(Ljava/util/Collection;Ljava/lang/String;)Ljava/util/Collection;")
                pages.addPage.filterSectionsFirst("fixture.Model", "Lfixture/Reels;->sections(Ljava/util/List;Ljava/lang/String;)Ljava/util/List;")
                // And Clean up Reels its Threads card filter, on the controller's page method only.
                pages.addPage.filterSectionsFirst("fixture.MidCard", THREADS_CARD_SECTION_FILTER, "Clean up Reels")

                methods.forEachIndexed { index, method ->
                    val page = pin(bundle, version)[index].second
                    val where = "${bundle.name}: ${method.definingClass}->${method.name}"
                    val first = if (method == pages.addPage) 5 else 0
                    if (method == pages.addPage) method.assertFilteredAtTop("$where, the Threads card filter", page, at = 0)
                    method.assertFilteredAtTop("$where, the AI filter", page, at = first)
                    method.assertFilteredAtTop("$where, the ad filter", page, at = first + 5)
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /**
     * Only reels from accounts I follow's section filter on the controller's page method, with the
     * controller in front so the extension can keep each viewer's first reel: `this` copied into v0,
     * the page into v1, the class name in v2, and the answer copied back into the page's register.
     * The controller also passes the injected launch list just before inserting it (#715).
     */
    @Test
    fun `each build passes the launch list separately from the controller and its fetched sections`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                forgetMatches()
                val anchors = FixtureDex.classesHolding(bundle, "VideoHomeDataControllerSfdAdsUtil") +
                    FixtureDex.classesHolding(bundle, "VideoHomeDataControllerImpl.maybeInsertAds")
                val taken = anchors.flatMap { it.methods }.filter { it.name == "<init>" }
                    .flatMap { method -> method.parameterTypes.map { it.toString() } }
                    .filter { it.startsWith("L") }.toSet()
                val context = PatchContexts.of(anchors + FixtureDex.classes(bundle, taken).values)
                val pages = with(context) { reelPages(SPONSORED_REELS_PATCH) }
                val addPage = pages.addPage
                val page = pin(bundle, version)[2].second
                val where = "${bundle.name}: ${addPage.definingClass}->${addPage.name}"

                val helper = with(context) { markInjectedVideo(pages) }
                val seed = helper.implementation!!.instructions.toList()
                val at = seed.indices.single { (seed[it] as? ReferenceInstruction)?.reference?.toString() == INJECTED_VIDEO }
                val mark = seed[at] as FiveRegisterInstruction
                val append = seed[at + 1] as FiveRegisterInstruction
                assertEquals("$where: the injected video", Opcode.INVOKE_STATIC, seed[at].opcode)
                assertEquals("$where: the launch list only", 1, mark.registerCount)
                assertEquals("$where: the collection's page", append.registerD, mark.registerC)
                assertEquals("$where: the launch list register", 2, mark.registerC)

                addPage.filterSectionsWithControllerFirst("fixture.Model", FOLLOWED_REEL_SECTION_FILTER)

                val body = addPage.implementation!!.instructions.toList()
                assertEquals(
                    "$where: the controller, the page and the answer",
                    listOf(
                        listOf(Opcode.MOVE_OBJECT_FROM16, 0, page - 1),
                        listOf(Opcode.MOVE_OBJECT_FROM16, 1, page),
                        listOf(Opcode.MOVE_OBJECT_16, page, 1),
                    ),
                    listOf(0, 1, 5).map { at ->
                        val move = body[at] as TwoRegisterInstruction
                        listOf(body[at].opcode, move.registerA, move.registerB)
                    },
                )
                val call = body[3] as FiveRegisterInstruction
                assertEquals("$where: the filter call", listOf(3, 0, 1, 2),
                    listOf(call.registerCount, call.registerC, call.registerD, call.registerE))
                assertEquals("$where: the filter", FOLLOWED_REEL_SECTION_FILTER,
                    ((body[3] as ReferenceInstruction).reference as MethodReference).toString())
                assertEquals("$where: the answer", listOf(Opcode.MOVE_RESULT_OBJECT, 1),
                    listOf(body[4].opcode, (body[4] as OneRegisterInstruction).registerA))
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /**
     * Registers and the item's register of the one-item insert, then the static append's, null where
     * a build has none, by build and ABI. 585's arm64 build has no static append: only the
     * one-item insert (and the page insert) feed the Reels list. 586's three builds have none either.
     */
    private val inserts = mapOf(
        "589.0.0.103.55" to mapOf(
            "arm64-v8a" to listOf(6 to 4, null),
            "armeabi-v7a" to listOf(6 to 4, null),
            "arm64-v8a-minapi28-storeless" to listOf(6 to 4, null),
        ),
        // 590, read by the fixture run 2026-12-13.
        "591.1.0.61.56" to mapOf(
            "arm64-v8a" to listOf(6 to 4, null),
            "armeabi-v7a" to listOf(6 to 4, null),
            "arm64-v8a-minapi28-storeless" to listOf(6 to 4, null),
        ),
    )

    /** The one-item drop at [at]: the item copied into a one-item list in v0, the filter's answer asked if empty. */
    private fun MutableMethod.assertItemDropAt(where: String, item: Int, at: Int, next: Int) {
        val body = implementation!!.instructions.toList()
        val copy = body[at] as TwoRegisterInstruction
        assertEquals("$where: copy down", listOf(Opcode.MOVE_OBJECT_FROM16, 0, item), listOf(body[at].opcode, copy.registerA, copy.registerB))
        val call = body[at + 4] as FiveRegisterInstruction
        assertEquals("$where: the filter call", listOf(0, 1), listOf(call.registerC, call.registerD))
        assertEquals(
            "$where: the drop",
            listOf(Opcode.INVOKE_INTERFACE, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID),
            body.subList(at + 6, at + 10).map { it.opcode },
        )
        assertEquals("$where: a kept item goes on", next, (body[at + 8] as BuilderOffsetInstruction).target.location.index)
    }

    @Test
    fun `the one-item insert and the static append each build adds the Reels tab's reels by carry both filters`() {
        val checked = mutableSetOf<String>()
        for ((version, byAbi) in inserts) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val shapes = byAbi[bundle.name.substringAfter("-$version-").substringBefore(".apkm")]
                    ?: throw AssertionError("${bundle.name} has no pin")
                forgetMatches()
                val anchors = FixtureDex.classesHolding(bundle, "VideoHomeDataControllerSfdAdsUtil") +
                    FixtureDex.classesHolding(bundle, "VideoHomeDataControllerImpl.maybeInsertAds")
                val taken = anchors.flatMap { it.methods }.filter { it.name == "<init>" }
                    .flatMap { method -> method.parameterTypes.map { it.toString() } }
                    .filter { it.startsWith("L") }.toSet()
                val context = PatchContexts.of(anchors + FixtureDex.classes(bundle, taken).values)
                val pages = with(context) { reelPages(SPONSORED_REELS_PATCH) }

                val item = shapes[0]!!
                val append = shapes[1]
                assertEquals("${bundle.name}: the one-item insert", item, pages.insertItem.implementation!!.let { it.registerCount to it.registerCount - 2 })
                assertEquals("${bundle.name}: the static append", append, pages.appendPage?.implementation?.let { it.registerCount to it.registerCount - 1 })
                assertEquals("${bundle.name}: the page inserts", if (append == null) 1 else 2, pages.pageInserts.count { it !in pages.appendPages })

                // Hide sponsored reels first, then Hide AI-detected posts in front of it.
                pages.insertItem.dropItemFirst("fixture.Ad")
                pages.insertItem.dropItemFirst("fixture.Model", "Lfixture/Reels;->pages(Ljava/util/Collection;Ljava/lang/String;)Ljava/util/Collection;")
                val where = "${bundle.name}: ${pages.insertItem.definingClass}->${pages.insertItem.name}"
                pages.insertItem.assertItemDropAt("$where, the AI drop", item.second, at = 0, next = 10)
                pages.insertItem.assertItemDropAt("$where, the ad drop", item.second, at = 10, next = 20)

                pages.appendPage?.let { method ->
                    method.filterPageFirst("fixture.Ad")
                    method.filterPageFirst("fixture.Model", "Lfixture/Reels;->pages(Ljava/util/Collection;Ljava/lang/String;)Ljava/util/Collection;")
                    method.assertFilteredAtTop("${bundle.name}: the append, the AI filter", append!!.second, at = 0)
                    method.assertFilteredAtTop("${bundle.name}: the append, the ad filter", append.second, at = 5)
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", inserts.keys, checked)
    }

    /**
     * The static placer's registers and its item's register, then the registers and page register
     * of each static append taking an out-list and a map, by ABI, read from each bundle's dex. 587's
     * arm64 placer `LX/04vS;->A05` has 7 registers with the item in v4, its appends `A03` 8 (page in
     * v5) and `A0A` 6 (page in v3); the armeabi build's `LX/04v9;` has the same shapes. 588's Android 9
     * build has the same placer, and its appends have 7 registers (page in v4) and 6 (page in v3).
     */
    private val placers = mapOf(
        "589.0.0.103.55" to mapOf(
            "arm64-v8a" to ((7 to 4) to setOf(8 to 5, 6 to 3)),
            "armeabi-v7a" to ((7 to 4) to setOf(8 to 5, 6 to 3)),
            "arm64-v8a-minapi28-storeless" to ((7 to 4) to setOf(8 to 5, 6 to 3)),
        ),
        // 590, read by the fixture run 2026-12-13.
        "591.1.0.61.56" to mapOf(
            "arm64-v8a" to ((7 to 4) to setOf(9 to 6, 7 to 4)),
            "armeabi-v7a" to ((7 to 4) to setOf(9 to 6, 7 to 4)),
            "arm64-v8a-minapi28-storeless" to ((7 to 4) to setOf(9 to 6, 7 to 4)),
        ),
    )

    /**
     * #85 and #441: 587's client-side Reels loader swaps a reel or a card in with the static placer
     * the one-item insert calls, and appends its pages through two static helpers, so neither the
     * one-item insert's drop nor the controller's section filter ever saw what came in that way.
     * The one-item drop goes on the placer, and every page filter on both appends, Clean up Reels'
     * mid-card filter among them.
     */
    @Test
    fun `the client-side loader's placer and both appends carry the reel filters in each declared build`() {
        val checked = mutableSetOf<String>()
        for ((version, byAbi) in placers) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val (place, appends) = byAbi[bundle.name.substringAfter("-$version-").substringBefore(".apkm")]
                    ?: throw AssertionError("${bundle.name} has no pin")
                forgetMatches()
                val anchors = FixtureDex.classesHolding(bundle, "VideoHomeDataControllerSfdAdsUtil") +
                    FixtureDex.classesHolding(bundle, "VideoHomeDataControllerImpl.maybeInsertAds")
                val taken = anchors.flatMap { it.methods }.filter { it.name == "<init>" }
                    .flatMap { method -> method.parameterTypes.map { it.toString() } }
                    .filter { it.startsWith("L") }.toSet()
                val context = PatchContexts.of(anchors + FixtureDex.classes(bundle, taken).values)
                val pages = with(context) { reelPages(SPONSORED_REELS_PATCH) }

                val placer = pages.placeItem ?: throw AssertionError("${bundle.name}: no static item placer")
                assertEquals("${bundle.name}: the placer", place, placer.implementation!!.let { it.registerCount to it.registerCount - 3 })
                assertEquals("${bundle.name}: the one-item drop goes on the placer", placer, pages.itemInsert)
                assertEquals(
                    "${bundle.name}: the appends",
                    appends,
                    pages.appendPages.map { it.implementation!!.let { code -> code.registerCount to code.registerCount - 3 } }.toSet(),
                )
                assertEquals("${bundle.name}: every page insert", 1 + appends.size, pages.pageInserts.size)

                // Hide sponsored reels first, then Clean up Reels' mid-card filter in front of it.
                pages.itemInsert.dropItemFirst("fixture.Ad")
                pages.itemInsert.dropItemFirst("fixture.MidCard", THREADS_CARD_ITEM_FILTER, "Clean up Reels")
                val where = "${bundle.name}: ${placer.definingClass}->${placer.name}"
                placer.assertItemDropAt("$where, the mid-card drop", place.second, at = 0, next = 10)
                placer.assertItemDropAt("$where, the ad drop", place.second, at = 10, next = 20)
                assertEquals("$where: the mid-card filter", THREADS_CARD_ITEM_FILTER,
                    ((placer.implementation!!.instructions.toList()[4] as ReferenceInstruction).reference as MethodReference).toString())

                for (method in pages.appendPages) {
                    val page = method.implementation!!.registerCount - 3
                    method.filterPageFirst("fixture.Ad")
                    method.filterPageFirst("fixture.MidCard", THREADS_CARD_ITEM_FILTER, "Clean up Reels")
                    method.assertFilteredAtTop("${bundle.name}: ${method.name}, the mid-card filter", page, at = 0)
                    method.assertFilteredAtTop("${bundle.name}: ${method.name}, the ad filter", page, at = 5)
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", placers.keys, checked)
    }
}
