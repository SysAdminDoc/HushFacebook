/*
 * Modified for Hushfacebook (Facebook), 2026.
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.shared.compat

import app.morphe.Fixtures
import app.morphe.patcher.patch.SupportedAbi
import com.android.apksig.ApkVerifier
import com.android.apksig.apk.ApkUtils
import com.android.apksig.util.DataSources
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The signing certificates and version code the bundle declares have to be the ones on Facebook's
 * own builds. Morphe Manager warns about a picked APK whose certificate differs and treats a
 * version code it was not told about as unsupported, so a wrong value here would warn every user
 * who downloaded the genuine release.
 */
class AppCompatibilitiesMatchFixturesTest {

    @Test
    fun `every retained vendor build is signed by a declared certificate`() {
        val declared = AppCompatibilities.facebook().single().signatures.orEmpty()
        assertEquals(
            "declared signatures",
            setOf(AppCompatibilities.FACEBOOK_SIGNER_SHA256, AppCompatibilities.META_ROTATED_SIGNER_SHA256),
            declared,
        )
        val undeclared = mutableMapOf<String, Set<String>>()
        var checked = 0
        for (fixture in Fixtures.files { it.extension == "apk" || it.extension == "apkm" }) {
            apksIn(fixture) { name, apk ->
                val result = ApkVerifier.Builder(apk).build().verify()
                assertTrue("$name does not verify: ${result.errors}", result.isVerified)
                // v3.1 rotation puts the newer key in its own block, for Android 13 and newer, so
                // the certificates of every v3 and v3.1 signer count beside the headline ones.
                val signers = (result.signerCertificates +
                    result.v3SchemeSigners.flatMap { it.certificates } +
                    result.v31SchemeSigners.flatMap { it.certificates })
                    .map { sha256(it.encoded) }.toSet()
                assertTrue("$name carries no signer", signers.isNotEmpty())
                val other = signers - declared
                if (other.isNotEmpty()) undeclared[name] = other
                checked++
            }
        }
        assertTrue("no fixture APK was checked", checked > 0)
        assertEquals("fixtures a certificate the bundle does not declare signed",
            emptyMap<String, Set<String>>(), undeclared)
    }

    @Test
    fun `every declared target carries the version code and floor of its vendor build`() {
        val targets = AppCompatibilities.facebook().single().targets
        // The newest stable build first, and the one before it, which the next one's declaring drops.
        assertEquals("the declared versions",
            listOf(AppCompatibilities.FACEBOOK_TARGET_VERSION, AppCompatibilities.FACEBOOK_PREVIOUS_VERSION),
            targets.map { it.version })
        var checked = 0
        for (target in targets) {
            val version = checkNotNull(target.version)
            val codes = checkNotNull(target.versionCodes) { "the $version target declares no version codes" }
            val fixtures = Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }
            for (fixture in fixtures) {
                ZipFile(fixture).use { zip ->
                    val base = checkNotNull(zip.getEntry("base.apk")) { "${fixture.name} holds no base.apk" }
                    val copy = File.createTempFile("fixture-base", ".apk")
                    try {
                        zip.getInputStream(base).use { input -> copy.outputStream().use { input.copyTo(it) } }
                        // Each read walks the buffer to its end, so each one gets its own view.
                        val manifest = RandomAccessFile(copy, "r").use { file ->
                            ApkUtils.getAndroidManifest(DataSources.asDataSource(file))
                        }
                        // A fixture's file name says its ABI, and each ABI pins its own build.
                        val abi = SupportedAbi.entries.single { fixture.name.contains(abiName(it)) }
                        assertEquals(
                            "${fixture.name} version code",
                            checkNotNull(codes[abi]) { "the $version target pins no ${abiName(abi)} build" },
                            ApkUtils.getVersionCodeFromBinaryAndroidManifest(manifest.duplicate()),
                        )
                        assertEquals(
                            "${fixture.name} minSdk",
                            target.minSdk,
                            ApkUtils.getMinSdkVersionFromBinaryAndroidManifest(manifest.duplicate()),
                        )
                        checked++
                    } finally {
                        copy.delete()
                    }
                }
            }
        }
        assertEquals(
            "one retained fixture for each declared build",
            targets.sumOf { it.versionCodes.orEmpty().size },
            checked,
        )
    }

    /**
     * The same for Facebook Lite, on Meta's APK beside each unpacked one: Hush Unpacker's copy
     * carries no signature, and Manager holds the APK the user picked to the declared certificates.
     * From 543 on the arm64 build, and from 544 on the armeabi-v7a one, rotates to Meta's newer key
     * for Android 13 and newer, as Facebook does, so a set holding only the original key would warn
     * on that phone. Since 545 the two ABIs sit at different versions, each its own target with its
     * own floor, as Meta released 545 for armeabi-v7a only.
     */
    @Test
    fun `every declared Lite build is signed by a declared certificate and carries its version code`() {
        val lite = AppCompatibilities.facebookLite().single()
        val declared = lite.signatures.orEmpty()
        val folder = Fixtures.liteApks().first().parentFile
        val floors = mutableListOf<Int>()
        val abis = mutableListOf<SupportedAbi>()
        var checked = 0
        for (target in lite.targets) {
            val version = checkNotNull(target.version)
            val codes = checkNotNull(target.versionCodes) { "the Lite $version target declares no version codes" }
            for ((abi, code) in codes) {
                val apk = folder.resolve("facebook-lite-$version-${abiName(abi)}.apk")
                assertTrue("no Meta APK of Lite $version for ${abiName(abi)} at $apk", apk.isFile)
                val result = ApkVerifier.Builder(apk).build().verify()
                assertTrue("${apk.name} does not verify: ${result.errors}", result.isVerified)
                val signers = (result.signerCertificates +
                    result.v3SchemeSigners.flatMap { it.certificates } +
                    result.v31SchemeSigners.flatMap { it.certificates })
                    .map { sha256(it.encoded) }.toSet()
                assertTrue("${apk.name} carries no signer", signers.isNotEmpty())
                assertEquals("${apk.name}: certificates the bundle doesn't declare", emptySet<String>(), signers - declared)
                val manifest = RandomAccessFile(apk, "r").use { file ->
                    ApkUtils.getAndroidManifest(DataSources.asDataSource(file))
                }
                assertEquals("${apk.name} version code", code, ApkUtils.getVersionCodeFromBinaryAndroidManifest(manifest.duplicate()))
                floors += ApkUtils.getMinSdkVersionFromBinaryAndroidManifest(manifest.duplicate())
                abis += abi
                checked++
            }
            // One target holds one floor, the lowest of its APKs'.
            assertEquals("the Lite $version floor", floors.min(), target.minSdk)
            floors.clear()
        }
        assertTrue("no Lite APK was checked", checked > 0)
        // Split across versions, the targets still give each of Lite's two ABIs one build.
        assertEquals("the ABIs Lite's targets declare", listOf(SupportedAbi.ARM64_V8A, SupportedAbi.ARMEABI_V7A),
            abis.sortedBy { it.ordinal })
    }

    /** Every APK a fixture holds: itself, or each split inside an .apkm, copied out to a temp file. */
    private fun apksIn(fixture: File, check: (String, File) -> Unit) {
        if (fixture.extension == "apk") return check(fixture.name, fixture)
        ZipFile(fixture).use { zip ->
            val apks = zip.entries().asSequence().filter { it.name.endsWith(".apk") }.toList()
            assertTrue("${fixture.name} holds no APK", apks.isNotEmpty())
            for (entry in apks) {
                val copy = File.createTempFile("fixture-split", ".apk")
                try {
                    zip.getInputStream(entry).use { input -> copy.outputStream().use { input.copyTo(it) } }
                    check("${fixture.name}!${entry.name}", copy)
                } finally {
                    copy.delete()
                }
            }
        }
    }

    /** The ABI as Android and APKMirror spell it: arm64-v8a, armeabi-v7a, x86, x86_64. */
    private fun abiName(abi: SupportedAbi): String =
        if (abi == SupportedAbi.X86_64) "x86_64" else abi.name.lowercase().replace('_', '-')

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
