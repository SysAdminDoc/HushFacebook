/*
 * Modified for Hushfacebook (Facebook), 2026.
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe

import app.morphe.patcher.patch.SupportedAbi
import app.morphe.patches.shared.compat.AppCompatibilities
import java.io.File
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue

/**
 * The vendor Facebook builds the fixture tests read, from the folder `HUSHFACEBOOK_FIXTURE_DIR`
 * names.
 *
 * Unset, every fixture test skips and says which variable to set: the APKs are hundreds of
 * megabytes each and are not in the repository. Set, the folder has to hold what the test reads.
 * A variable pointing at a missing or empty folder is a broken setup, and skipping there would
 * read as a pass. There is no default folder: one used to be a path on the maintainer's machine,
 * which skipped quietly everywhere else and published that machine's layout.
 */
internal object Fixtures {
    const val VARIABLE = "HUSHFACEBOOK_FIXTURE_DIR"

    /** The files in the fixture folder that [accept] takes, sorted by name. */
    fun files(accept: (File) -> Boolean): List<File> {
        val configured = System.getenv(VARIABLE)
        assumeTrue(
            "$VARIABLE is not set, so the Facebook fixture tests skip. Point it at the folder " +
                "that holds the vendor Facebook APKs to run them.",
            !configured.isNullOrBlank(),
        )
        val directory = File(configured!!)
        if (!directory.isDirectory) fail("$VARIABLE names $directory, which is not a folder.")
        val found = directory.listFiles()?.filter { it.isFile && accept(it) }?.sortedBy { it.name }.orEmpty()
        if (found.isEmpty()) fail("$VARIABLE names $directory, which holds none of the Facebook files this test reads.")
        return found
    }

    /** Every Facebook APK in the fixture folder. */
    fun apks(): List<File> = files { it.extension == "apk" }

    /**
     * The Facebook build the next retarget moves to, read beside the declared one before the bundle
     * declares it, so every patch can be made to match both while the release still ships the old
     * one. The declaring commit drops this, with every value pinned for the old build.
     */
    const val NEXT_VERSION = "590.1.0.55.111"

    /**
     * The Facebook versions the fixture tests read: every declared one, and [NEXT_VERSION] until
     * it's declared. Each fixture test runs on every bundle of each, found by name.
     */
    fun versions(): Set<String> =
        AppCompatibilities.facebook().single().targets.mapNotNull { it.version }.toSet() + NEXT_VERSION

    /**
     * The ABIs the declared Facebook builds are for, spelled the way Android and APKMirror spell them:
     * arm64-v8a, armeabi-v7a, x86, x86_64. A test that has to see every ABI compares against this, so
     * declaring or dropping a build moves the check with it.
     */
    fun declaredAbis(): Set<String> =
        AppCompatibilities.facebook().single().targets.flatMap { it.versionCodes.orEmpty().keys }
            .map { if (it == SupportedAbi.X86_64) "x86_64" else it.name.lowercase().replace('_', '-') }.toSet()

    /**
     * The ABIs of the bundles a test checked, from their name suffixes, to compare against
     * [declaredAbis]. An Android 9 build ("arm64-v8a-minapi28-storeless") is another arm64-v8a bundle.
     */
    fun abisOf(suffixes: Collection<String>): Set<String> = suffixes.map { it.substringBefore("-minapi") }.toSet()

    /**
     * The unpacked Facebook Lite APKs in the fixture folder's `lite` subfolder, one per declared Lite
     * build: `facebook-lite-<version>-<abi>-storeless.apk`, which `scripts/superpack-unpack.ps1
     * -Desktop` writes from APKMirror's APK. Lite keeps its feed code in a Superpack store, so the
     * stock APK beside it holds only the start-up code and the patch reads the unpacked one.
     */
    fun liteApks(): List<File> {
        val configured = System.getenv(VARIABLE)
        assumeTrue(
            "$VARIABLE is not set, so the Facebook Lite fixture tests skip. Point it at the folder whose " +
                "lite subfolder holds the unpacked Facebook Lite APKs to run them.",
            !configured.isNullOrBlank(),
        )
        val folder = File(configured!!, "lite")
        if (!folder.isDirectory) fail("$VARIABLE has no lite folder at $folder for the Facebook Lite fixtures.")
        val declared = AppCompatibilities.facebookLite().single().targets.flatMap { target ->
            target.versionCodes.orEmpty().keys.map { abi -> "facebook-lite-${target.version}-${abiName(abi)}-storeless.apk" }
        }
        val missing = declared.filterNot { folder.resolve(it).isFile }
        if (missing.isNotEmpty()) fail("The Facebook Lite fixture folder $folder lacks $missing.")
        return declared.map { folder.resolve(it) }
    }

    private fun abiName(abi: SupportedAbi) = if (abi == SupportedAbi.X86_64) "x86_64" else abi.name.lowercase().replace('_', '-')
}
