/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #778: the reels queries that can bring each reel's hot comment back with the reels. 589 sends
 * "should_fetch_hot_comment" from two queries; 591 sends it from the first page `VideoAppInits`
 * prefetches and "skip_fb_shorts_hot_comment" from the later pages, some as a boolean and some as
 * a Boolean. Every such put is found and, once asked, takes the extension's answer into the very
 * register it puts.
 */
class HotCommentQueryFixtureTest {
    @Test
    fun `every hot comment parameter a reels query puts takes the extension's answer, on each declared build`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = mutableMapOf<String, List<Method>>()
                val puts = hotCommentPuts { param ->
                    holders.getOrPut(param) {
                        FixtureDex.classesHolding(bundle, param).flatMap { it.methods }.filter { holdsString(it, param) }
                    }
                }
                val fetches = puts.count { it.hook == HOT_COMMENT_FETCH || it.hook == HOT_COMMENT_FETCH_BOXED }
                val skips = puts.count { it.hook == HOT_COMMENT_SKIP || it.hook == HOT_COMMENT_SKIP_BOXED }
                assertTrue("$name: no query puts \"$HOT_COMMENT_FETCH_PARAM\"", fetches >= 1)
                if (version.startsWith("591.")) {
                    // The later pages: 05yl's four, 07J7, 0VPn, 0UAq and 0VoD on arm64 (2026-12-25).
                    assertTrue("$name: only $skips puts of \"$HOT_COMMENT_SKIP_PARAM\"", skips >= 5)
                    assertTrue("$name: no Boolean put", puts.any { it.boxed })
                }

                for (put in puts) {
                    val where = "$name ${put.method.definingClass}->${put.method.name}"
                    val before = put.method.implementation!!.instructions.toList()
                    val patched = MutableMethod(put.method).apply { askBeforePut(put) }
                    val after = patched.implementation!!.instructions.toList()
                    assertEquals("$where: instructions added", before.size + 2, after.size)
                    val hook = after[put.index]
                    val call = (hook as ReferenceInstruction).reference as MethodReference
                    assertEquals("$where: the hook", put.hook,
                        "${call.definingClass}->${call.name}(${call.parameterTypes.joinToString("")})${call.returnType}")
                    assertEquals("$where: the hook reads the put's value", put.value,
                        hook.namedRegisters().single())
                    assertEquals("$where: and its answer goes back there", put.value, (after[put.index + 1] as OneRegisterInstruction).registerA)
                    assertEquals("$where: the put follows", before[put.index].opcode, after[put.index + 2].opcode)
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
