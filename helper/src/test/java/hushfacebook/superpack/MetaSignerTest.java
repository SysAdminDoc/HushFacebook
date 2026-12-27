package hushfacebook.superpack;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.android.apksig.ApkSigner;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Collections;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * The check Hush Unpacker and superpack-unpack.ps1 run before loading a build's library, on Facebook
 * Lite 544's arm64 build from HUSHFACEBOOK_FIXTURE_DIR (Meta's key with the rotated one beside it)
 * and on the same file signed again with a key that isn't Meta's.
 */
public class MetaSignerTest {
    private static final String LITE = "lite/facebook-lite-544.0.0.11.106-arm64-v8a.apk";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void metaSignedLiteIsTaken() {
        assertNull(MetaSigner.refusal(lite()));
    }

    @Test
    public void theSameFileSignedWithAnotherKeyIsRefusedByName() throws Exception {
        File copy = folder.newFile("lite-signed-again.apk");
        signWithNewKey(lite(), copy, "CN=Not Meta");

        String why = MetaSigner.refusal(copy);

        assertTrue(String.valueOf(why), why != null && why.startsWith("it's signed by CN=Not Meta (certificate SHA-256 ")
                && why.endsWith("), not by Meta"));
    }

    private static File lite() {
        String fixtures = System.getenv("HUSHFACEBOOK_FIXTURE_DIR");
        Assume.assumeTrue("HUSHFACEBOOK_FIXTURE_DIR is unset", fixtures != null && !fixtures.isEmpty());
        File apk = new File(fixtures, LITE);
        if (!apk.isFile()) fail("HUSHFACEBOOK_FIXTURE_DIR has no " + LITE);
        return apk;
    }

    private void signWithNewKey(File input, File output, String name) throws Exception {
        File store = new File(folder.getRoot(), "other.p12");
        String keytool = new File(System.getProperty("java.home"), "bin/keytool").getPath();
        Process process = new ProcessBuilder(keytool, "-genkeypair", "-keystore", store.getPath(), "-storetype", "PKCS12",
                "-storepass", "password", "-keypass", "password", "-alias", "other", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "1", "-dname", name).redirectErrorStream(true).start();
        process.getInputStream().readAllBytes();
        if (process.waitFor() != 0) fail("keytool couldn't make a key");

        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream(store)) {
            keys.load(in, "password".toCharArray());
        }
        ApkSigner.SignerConfig signer = new ApkSigner.SignerConfig.Builder("other",
                (PrivateKey) keys.getKey("other", "password".toCharArray()),
                Collections.singletonList((X509Certificate) keys.getCertificate("other"))).build();
        new ApkSigner.Builder(Collections.singletonList(signer)).setInputApk(input).setOutputApk(output).build().sign();
    }
}
