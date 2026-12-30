/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite.coexist

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.coexist.APP_COMMUNICATION
import app.morphe.patches.facebook.coexist.EXTENSION_ROOT
import app.morphe.patches.facebook.coexist.RECEIVER_ACCESS
import app.morphe.patches.facebook.coexist.SET_PACKAGE
import app.morphe.patches.facebook.coexist.loadedString
import app.morphe.patches.facebook.coexist.ownAuthorities
import app.morphe.patches.facebook.coexist.ownAuthority
import app.morphe.patches.facebook.coexist.renameForClone
import app.morphe.patches.facebook.coexist.renameSharedPermissions
import app.morphe.patches.facebook.coexist.renamed
import app.morphe.patches.facebooklite.liteClasses
import app.morphe.patches.facebooklite.liteExtensionClasses
import app.morphe.patches.shared.compat.AppCompatibilities
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.reandroid.apk.ApkModule
import com.reandroid.apk.ApkModuleXmlDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Attr
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Clone install in Lite (D#55) on every declared Lite build: the decoded manifest moves whole under
 * the clone, with nothing left that the Lite Meta signed would also claim, and every literal of
 * Lite's code that names one of its own providers, its own package where only this app can be
 * meant, or Meta's shared permission names the clone instead. Lite's name in Meta's app tables
 * stays. The device ID file Lite opens by its own name opens under the clone's, the file chat login
 * reads, after the old file's keys move over (#798). Reads the storeless Lite fixtures from
 * HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class LiteCloneInstallFixtureTest {
    private val lite = AppCompatibilities.FACEBOOK_LITE_PACKAGE
    private val clone = LITE_CLONE_DEFAULT_PACKAGE

    /** The APK's manifest decoded by ARSCLib, the decoder Morphe's resource coder extends. */
    private fun decodedManifest(apk: File): Document {
        val work = Files.createTempDirectory("hushfacebook-lite-clone").toFile()
        try {
            val module = ApkModule.loadApkFile(apk)
            try {
                ApkModuleXmlDecoder(module).decodeAndroidManifest(work)
            } finally {
                module.close()
            }
            return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(work.walk().single { it.name == "AndroidManifest.xml" })
        } finally {
            work.deleteRecursively()
        }
    }

    private fun Document.all(tag: String): List<Element> =
        getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

    private fun Document.values(): List<String> = all("*").flatMap { element ->
        (0 until element.attributes.length).map { (element.attributes.item(it) as Attr).value }
    }

    @Test
    fun `each declared Lite build's manifest moves whole under the clone`() {
        val checked = mutableListOf<String>()
        for (apk in Fixtures.liteApks()) {
            val name = apk.name
            val manifest = decodedManifest(apk)
            val stockAuthorities = manifest.ownAuthorities(lite)
            assertTrue("$name: Lite's push dedup provider", "$lite.ClientMessagePushDedupInfoProvider" in stockAuthorities)
            manifest.renameSharedPermissions()
            val renamed = manifest.renameForClone(clone, LITE_CLONE_DEFAULT_LABEL, LITE_CLONE)

            assertEquals(name, clone, manifest.documentElement.getAttribute("package"))
            assertEquals("$name: every own authority moved", stockAuthorities, renamed.authorities.keys)
            assertTrue("$name: Lite's push category", renamed.pushCategories >= 1)
            val stray = manifest.values().filter { value ->
                value == lite || value in stockAuthorities || value == APP_COMMUNICATION || value == RECEIVER_ACCESS ||
                    value.startsWith("$lite.") && !value.startsWith("$clone.") && manifest.all("permission").any { it.getAttribute("android:name") == value }
            }
            assertEquals("$name: names Lite installed beside it would also claim", emptyList<String>(), stray)
            val declared = manifest.all("permission").map { it.getAttribute("android:name") }.sorted()
            assertEquals(
                "$name: the permissions the clone declares",
                listOf(renamed(APP_COMMUNICATION), renamed(RECEIVER_ACCESS), "$clone.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION").sorted(),
                declared,
            )
            val affinities = manifest.all("*").filter { it.hasAttribute("android:taskAffinity") }.map { it.getAttribute("android:taskAffinity") }
            assertTrue("$name: an affinity outside the clone: $affinities", affinities.all { it.isEmpty() || it.startsWith(":") || it.startsWith("$clone.") })
            checked += name
        }
        assertEquals("both declared ABIs", 2, checked.size)
    }

    @Test
    fun `each declared Lite build's code names the clone where it means itself`() {
        val checked = mutableListOf<String>()
        for (apk in Fixtures.liteApks()) {
            val name = apk.name
            val authorities = decodedManifest(apk).ownAuthorities(lite)
            val classes = liteClasses(apk)
            val context = PatchContexts.of(classes + liteExtensionClasses())
            val rewritten = rewriteLiteNames(authorities, clone)

            assertTrue("$name: Lite's own provider names in its code ($rewritten)", rewritten.authorities >= 3)
            assertTrue("$name: Meta's shared permission in Lite's code ($rewritten)", rewritten.permissions >= 1)
            assertTrue("$name: Lite's package where it means itself ($rewritten)", rewritten.packageNames >= 5)

            val loads = classes.filterNot { it.type.startsWith(EXTENSION_ROOT) }.flatMap { stock ->
                context.mutableClassDefBy(stock.type).methods.flatMap { method ->
                    method.implementation?.instructions?.toList().orEmpty().withIndex().mapNotNull { (at, instruction) ->
                        instruction.loadedString()?.let { Triple(method, at, it) }
                    }
                }
            }
            val left = loads.filter { (_, _, literal) -> literal.ownAuthority(authorities) != null || literal == APP_COMMUNICATION }
            assertEquals("$name: Lite's own providers or Meta's permission still named", emptyList<String>(), left.map { it.third })
            assertTrue("$name: the dedup provider Lite clears, under the clone", loads.any { it.third == "content://$clone.ClientMessagePushDedupInfoProvider/mutestatus" })

            // A setPackage right after a load of the clone's name is Lite sending to its own receivers.
            val ownIntents = loads.filter { (method, at, literal) ->
                literal == clone && (method.implementation!!.instructions.toList().getOrNull(at + 1) as? ReferenceInstruction)
                    ?.reference?.toString() == SET_PACKAGE
            }
            assertTrue("$name: Lite's own receivers' intents name the clone", ownIntents.isNotEmpty())
            assertTrue("$name: Meta's app tables keep Lite's name", loads.any { it.third == lite })

            // #798: the device ID file Lite opens by its own name has to be the one chat login reads by the running app's.
            val byLiteName = loads.filter { (method, at, literal) -> literal == lite && method.opensPreferencesAt(at) != null }
            assertEquals("$name: preferences files Lite still opens by its own name", emptyList<Int>(), byLiteName.map { it.second })
            val byCloneName = loads.mapNotNull { (method, at, literal) ->
                if (literal != clone) return@mapNotNull null
                method.opensPreferencesAt(at)?.let { call -> method.implementation!!.instructions.toList() to call }
            }
            assertEquals("$name: the device ID file under the clone's name", 1, byCloneName.size)
            val (code, call) = byCloneName.single()
            val move = code[call - 1]
            assertEquals("$name: the old file's keys move first", MOVE_ONCE, (move as ReferenceInstruction).reference.toString())
            assertEquals(
                "$name: with the context the file opens from",
                (code[call] as FiveRegisterInstruction).registerC,
                (move as RegisterRangeInstruction).startRegister,
            )
            checked += name
        }
        assertEquals("both declared ABIs", 2, checked.size)
    }

    /**
     * The index of the getSharedPreferences call that takes what the const-string at [at] loads as
     * its file name, before anything writes that register again, or null.
     */
    private fun Method.opensPreferencesAt(at: Int): Int? {
        val code = implementation?.instructions?.toList() ?: return null
        val register = (code[at] as OneRegisterInstruction).registerA
        for (index in at + 1 until code.size) {
            val instruction = code[index]
            if ((instruction as? ReferenceInstruction)?.reference?.toString() == GET_SHARED_PREFERENCES) {
                if ((instruction as FiveRegisterInstruction).registerD == register) return index
            }
            if (instruction.opcode.setsRegister() && (instruction as? OneRegisterInstruction)?.registerA == register) return null
        }
        return null
    }

    private companion object {
        const val GET_SHARED_PREFERENCES =
            "Landroid/content/Context;->getSharedPreferences(Ljava/lang/String;I)Landroid/content/SharedPreferences;"
        const val MOVE_ONCE = "Lapp/morphe/extension/facebooklite/coexist/LiteClonePreferences;->moveOnce(Landroid/content/Context;)V"
    }
}
