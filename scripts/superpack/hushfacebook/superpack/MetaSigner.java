package hushfacebook.superpack;

import com.android.apksig.ApkVerifier;

import java.io.File;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.List;

/**
 * Whether Meta signed an APK, checked before a decoder loads the libsuperpack-jni.so inside it.
 * The library is native code, so a repackaged "Facebook" from a mirror would otherwise run its own
 * code in Hush Unpacker, on the adb route's device or in the desktop emulator; Manager's signer
 * check only sees the output. The two digests are the certificate SHA-256 values
 * AppCompatibilities.kt declares for every Facebook and Lite build.
 *
 * Hush Unpacker compiles this in. scripts/superpack-unpack.ps1 runs {@link #main} before it hands
 * the library on: from the desktop decoder's jars with -Desktop, as a source file against the
 * Android SDK's apksigner.jar on the adb route. The adb route's on-device jar leaves it out.
 */
public final class MetaSigner {
    /** CN=Facebook Corporation. */
    static final String FACEBOOK = "e3f9e1e0cf99d0e56a055ba65e241b3399f7cea524326b0cdd6ec1327ed0fdc1";
    /** Meta Platforms, the rotated key Android 13 and newer see. */
    static final String META_ROTATED = "911d604446084ca7f4760b775bfc160fa8702441240a7258645d7a72c4312d27";

    private MetaSigner() {
    }

    /** Null when the file's signature verifies and every signer is Meta's, otherwise why not. */
    public static String refusal(File apk) {
        ApkVerifier.Result result;
        try {
            // The decoded builds run on Android 9 and newer, which read v2 and v3 signatures, so a
            // build without a v1 signature (Lite 544's arm64) is fine.
            result = new ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(28).build().verify();
        } catch (Exception unreadable) {
            return "its signature can't be read (" + unreadable.getMessage() + ")";
        }
        if (!result.isVerified()) {
            List<ApkVerifier.IssueWithParams> errors = result.getAllErrors();
            return "its signature doesn't verify" + (errors.isEmpty() ? "" : " (" + errors.get(0) + ")");
        }
        List<X509Certificate> signers = result.getSignerCertificates();
        if (signers.isEmpty()) return "it has no signer";
        for (X509Certificate signer : signers) {
            String digest;
            try {
                digest = sha256(signer.getEncoded());
            } catch (Exception unreadable) {
                return "its certificate can't be read (" + unreadable.getMessage() + ")";
            }
            if (!digest.equals(FACEBOOK) && !digest.equals(META_ROTATED)) {
                return "it's signed by " + signer.getSubjectX500Principal().getName()
                        + " (certificate SHA-256 " + digest + "), not by Meta";
            }
        }
        return null;
    }

    private static String sha256(byte[] bytes) throws Exception {
        StringBuilder hex = new StringBuilder(64);
        for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) hex.append(String.format("%02x", b & 0xff));
        return hex.toString();
    }

    /** Prints META or REFUSED for each file and exits 1 when any is refused. */
    public static void main(String[] args) {
        int refused = 0;
        for (String path : args) {
            File file = new File(path);
            String why = refusal(file);
            if (why == null) {
                System.out.println("META " + file.getName());
            } else {
                System.out.println("REFUSED " + file.getName() + ": " + why);
                refused++;
            }
        }
        System.exit(refused == 0 ? 0 : 1);
    }
}
