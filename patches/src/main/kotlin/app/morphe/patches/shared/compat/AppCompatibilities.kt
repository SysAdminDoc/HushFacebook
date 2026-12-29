/*
 * Forked from:
 * https://github.com/RookieEnough/De-Vanced/blob/9ac979883a6b6eeab5cefb4fc5d955073f2f2bc2/patches/src/main/kotlin/app/morphe/patches/shared/compat/AppCompatibilities.kt
 * (GPL-3.0), by way of
 * https://github.com/icysymmetra/tiktok-patches-for-morphe/blob/ebf6296845cb889608cdc6681348ccb2e550f2bc/patches/src/main/kotlin/app/morphe/patches/shared/compat/AppCompatibilities.kt
 * and Hushfeed. The tiktok-patches-for-morphe copy, Hushfeed's until 7e3f278bd and this file's own
 * header at c15d4f79 cite a ReVanced path that never held this file; De-Vanced's cites none.
 * `AppTarget` and `ApkFileType` are Morphe's own API.
 *
 * Modified for Hushfacebook (Facebook), 2026. The Facebook target follows
 * https://github.com/andrewliang25/morphe-patches/blob/5db2e57e133aede5297c48b419168cf30fd89953/patches/src/main/kotlin/app/andrewliang/patches/shared/Constants.kt
 * (GPL-3.0, Andrew Liang).
 *
 * Central Morphe `Compatibility` metadata so Morphe Manager shows human-readable app names.
 */
package app.morphe.patches.shared.compat

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.SupportedAbi

internal object AppCompatibilities {
    /** Facebook's brand blue. */
    private const val FACEBOOK_COLOR = 0x0866FF

    const val FACEBOOK_PACKAGE = "com.facebook.katana"

    /**
     * SHA-256 of Facebook's signing certificate (CN=Facebook Corporation, O=Facebook Mobile): the
     * "certificate SHA-256 digest" that `apksigner verify --print-certs` prints for a genuine build.
     * Facebook's own trust table holds the same digest for itself, as
     * `4_nh4M-Z0OVqBVumXiQbM5n3zqUkMmsM3W7BMn7Q_cE`. Morphe Manager holds an APK picked from storage
     * to it and warns before patching one another key signed.
     */
    const val FACEBOOK_SIGNER_SHA256 = "e3f9e1e0cf99d0e56a055ba65e241b3399f7cea524326b0cdd6ec1327ed0fdc1"

    /**
     * SHA-256 of Meta's newer signing certificate (CN=Meta Platforms Inc). Builds from 573 on carry
     * an APK Signature Scheme v3.1 rotation: the original key signs for Android 12L and older, this
     * one for Android 13 and newer, and its lineage is authorized by the original.
     */
    const val META_ROTATED_SIGNER_SHA256 = "911d604446084ca7f4760b775bfc160fa8702441240a7258645d7a72c4312d27"

    /**
     * The newest stable Facebook release, the one the README and a device build name. Every patch
     * here declares it beside [FACEBOOK_PREVIOUS_VERSION], was applied to both and read against
     * both. The next stable build joins in the same way, and the older of the two then goes.
     */
    const val FACEBOOK_TARGET_VERSION = "591.1.0.61.56"

    /**
     * The version code of the arm64-v8a build of [FACEBOOK_TARGET_VERSION] (APKMirror's
     * 160-640dpi, Android 11+ bundle, the widest density range 591 has for Android 11+; 589 and
     * 588 had a 120-480dpi one, 587 a 240-640dpi one, and 585 and 586 a 120-640dpi one). Each
     * APKMirror variant of a Facebook release is its own build with different DEX, not a split of
     * one bundle, so the code of the tested variant is pinned. APKMirror adds splits to a bundle
     * after it's first up (591's went from 4 to 18 within three days), so its sha256 can change
     * while its code and its base.apk stay the same.
     */
    const val FACEBOOK_TARGET_VERSION_CODE = 708120120

    /**
     * The version code of the armeabi-v7a build of [FACEBOOK_TARGET_VERSION] (APKMirror's 320dpi,
     * Android 11+ bundle). The 32-bit DEX is a separate rebuild, so it is a build of its own and
     * every patch is applied to it in full by verify-all-patches, and its bundle is signed with the
     * same two Meta certificates.
     */
    const val FACEBOOK_V7A_TARGET_VERSION_CODE = 708120119

    /**
     * The stable release before [FACEBOOK_TARGET_VERSION], still declared so a phone on it can
     * patch without updating Facebook first. The declaring of the next stable build drops it.
     */
    const val FACEBOOK_PREVIOUS_VERSION = "589.0.0.103.55"

    /** The version code of the arm64-v8a build of [FACEBOOK_PREVIOUS_VERSION] (120-480dpi, Android 11+). */
    const val FACEBOOK_PREVIOUS_VERSION_CODE = 707827137

    /**
     * The version code of the armeabi-v7a build of [FACEBOOK_PREVIOUS_VERSION] (320dpi, Android
     * 11+). Up to 588 a 32-bit build's obfuscated names shared nothing with the arm64 build's apart
     * from kept names; 589's share them, but its code still differs.
     */
    const val FACEBOOK_V7A_PREVIOUS_VERSION_CODE = 707827136

    /** Facebook's own floor on every declared build, Android 11. */
    const val FACEBOOK_TARGET_MIN_SDK = 30

    fun facebook(): Array<Compatibility> = arrayOf(
        Compatibility(
            name = "Facebook",
            packageName = FACEBOOK_PACKAGE,
            apkFileType = ApkFileType.APKM,
            appIconColor = FACEBOOK_COLOR,
            signatures = setOf(FACEBOOK_SIGNER_SHA256, META_ROTATED_SIGNER_SHA256),
            targets = listOf(
                AppTarget(
                    version = FACEBOOK_TARGET_VERSION,
                    versionCodes = mapOf(
                        SupportedAbi.ARM64_V8A to FACEBOOK_TARGET_VERSION_CODE,
                        SupportedAbi.ARMEABI_V7A to FACEBOOK_V7A_TARGET_VERSION_CODE,
                    ),
                    minSdk = FACEBOOK_TARGET_MIN_SDK,
                ),
                AppTarget(
                    version = FACEBOOK_PREVIOUS_VERSION,
                    versionCodes = mapOf(
                        SupportedAbi.ARM64_V8A to FACEBOOK_PREVIOUS_VERSION_CODE,
                        SupportedAbi.ARMEABI_V7A to FACEBOOK_V7A_PREVIOUS_VERSION_CODE,
                    ),
                    minSdk = FACEBOOK_TARGET_MIN_SDK,
                ),
            ),
        ),
    )

    const val FACEBOOK_LITE_PACKAGE = "com.facebook.lite"

    /**
     * The newest Facebook Lite build the Lite patches declare: the newest stable release on
     * 2026-12-29, for armeabi-v7a. Lite ships as one APK per ABI and keeps all but its start-up
     * code in a Superpack store that Hush Unpacker turns into plain dex files before Manager
     * patches it. Each release comes as several APKs per ABI, each its own build (another store,
     * classes.dex and manifest), and one code per ABI is declared and tested. 545's other
     * armeabi-v7a builds, 518102736 and 518102744, take the patches too but stay undeclared, so
     * Manager calls them another build of the version. 545 has no arm64-v8a build: the arm64 APK
     * Meta released beside it, 518102723, is named 544, so arm64 stays on
     * [FACEBOOK_LITE_ARM64_TARGET_VERSION].
     */
    const val FACEBOOK_LITE_TARGET_VERSION = "545.0.0.8.109"

    /**
     * The Facebook Lite build the Lite patches declare for arm64-v8a, the newest Meta has released
     * for it. Meta's arm64 APK beside 545, 518102723, still carries this version name, so it's the
     * declared one: the newest arm64 build, and the one APKMirror lists first. 544's other arm64
     * builds, 518002410, 518002418 and 518002427, take the patches too but stay undeclared.
     */
    const val FACEBOOK_LITE_ARM64_TARGET_VERSION = "544.0.0.11.106"

    /**
     * The arm64-v8a APK of [FACEBOOK_LITE_ARM64_TARGET_VERSION], for Android 8 and newer. From 543
     * on it carries Facebook's APK Signature Scheme v3.1 rotation: the original key for Android 12L
     * and older, [META_ROTATED_SIGNER_SHA256] for Android 13 and newer. 542's was signed by the
     * original key alone.
     */
    const val FACEBOOK_LITE_TARGET_VERSION_CODE = 518102723

    /**
     * The armeabi-v7a APK of [FACEBOOK_LITE_TARGET_VERSION], for Android 6 and newer. From 544 on it
     * carries the same v3.1 rotation as the arm64 one; 543's was signed by the original key alone.
     * Its dex is a separate Redex build: the classes the patch reads have other obfuscated names
     * than arm64's.
     */
    const val FACEBOOK_LITE_V7A_TARGET_VERSION_CODE = 518102752

    /** The floor of the declared armeabi-v7a APK, Android 6. */
    const val FACEBOOK_LITE_TARGET_MIN_SDK = 23

    /** The floor of the declared arm64-v8a APK, Android 8. */
    const val FACEBOOK_LITE_ARM64_TARGET_MIN_SDK = 26

    fun facebookLite(): Array<Compatibility> = arrayOf(
        Compatibility(
            name = "Facebook Lite",
            packageName = FACEBOOK_LITE_PACKAGE,
            apkFileType = ApkFileType.APK,
            appIconColor = FACEBOOK_COLOR,
            signatures = setOf(FACEBOOK_SIGNER_SHA256, META_ROTATED_SIGNER_SHA256),
            targets = listOf(
                AppTarget(
                    version = FACEBOOK_LITE_TARGET_VERSION,
                    versionCodes = mapOf(
                        SupportedAbi.ARMEABI_V7A to FACEBOOK_LITE_V7A_TARGET_VERSION_CODE,
                    ),
                    minSdk = FACEBOOK_LITE_TARGET_MIN_SDK,
                ),
                AppTarget(
                    version = FACEBOOK_LITE_ARM64_TARGET_VERSION,
                    versionCodes = mapOf(
                        SupportedAbi.ARM64_V8A to FACEBOOK_LITE_TARGET_VERSION_CODE,
                    ),
                    minSdk = FACEBOOK_LITE_ARM64_TARGET_MIN_SDK,
                ),
            ),
        ),
    )
}
