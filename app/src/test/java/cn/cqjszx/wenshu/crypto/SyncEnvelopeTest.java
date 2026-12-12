package cn.cqjszx.wenshu.crypto;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Properties;

/**
 * 验证 Android 与 tools/wenshu_cloud.py 的 AES-GCM 参数互通。
 * 夹具使用固定测试口令，不读取应用的本地密钥配置。
 */
public class SyncEnvelopeTest {

    private static final String INTEROP_TEST_SECRET = "wenshu-ci-fixture-secret-v1";

    @Test
    public void decryptsEnvelopeProducedByPythonTool() throws Exception {
        Properties properties = new Properties();
        try (InputStream stream = getClass().getClassLoader()
                .getResourceAsStream("sync_envelope.properties")) {
            assertNotNull("缺少互操作夹具", stream);
            properties.load(stream);
        }
        String kid = properties.getProperty("kid");
        byte[] iv = Base64.getUrlDecoder().decode(pad(properties.getProperty("iv")));
        byte[] cipherText = Base64.getUrlDecoder().decode(pad(properties.getProperty("ct")));
        byte[] expected = Base64.getDecoder().decode(properties.getProperty("plaintext_b64"));

        SyncEnvelope envelope = new SyncEnvelope(INTEROP_TEST_SECRET, kid);
        assertArrayEquals(expected, envelope.decrypt(iv, cipherText));
    }

    @Test
    public void roundTripWithinJava() throws Exception {
        SyncEnvelope envelope = new SyncEnvelope(QrCrypto.DEFAULT_SECRET,
                SyncEnvelope.DEFAULT_KEY_ID);
        byte[] plain = "{\"classes\":[],\"students\":[]}".getBytes(StandardCharsets.UTF_8);
        SyncEnvelope.Encrypted encrypted = envelope.encrypt(plain);
        assertArrayEquals(plain, envelope.decrypt(encrypted.iv, encrypted.cipherText));
    }

    @Test
    public void wrongSecretFails() throws Exception {
        SyncEnvelope envelope = new SyncEnvelope(QrCrypto.DEFAULT_SECRET,
                SyncEnvelope.DEFAULT_KEY_ID);
        SyncEnvelope.Encrypted encrypted = envelope.encrypt(
                "hello".getBytes(StandardCharsets.UTF_8));
        SyncEnvelope other = new SyncEnvelope("wrong-secret", SyncEnvelope.DEFAULT_KEY_ID);
        try {
            other.decrypt(encrypted.iv, encrypted.cipherText);
            fail("不同口令不应解封成功");
        } catch (java.security.GeneralSecurityException expected) {
            // AEADBadTagException 等子类都属于预期异常
        }
    }

    @Test
    public void tamperedCipherTextFails() throws Exception {
        SyncEnvelope envelope = new SyncEnvelope(QrCrypto.DEFAULT_SECRET,
                SyncEnvelope.DEFAULT_KEY_ID);
        SyncEnvelope.Encrypted encrypted = envelope.encrypt(
                "hello".getBytes(StandardCharsets.UTF_8));
        encrypted.cipherText[0] ^= 0x01;
        try {
            envelope.decrypt(encrypted.iv, encrypted.cipherText);
            fail("篡改后不应通过校验");
        } catch (java.security.GeneralSecurityException expected) {
            // 预期异常
        }
    }

    @Test
    public void differentKeyIdsProduceDifferentKeys() throws Exception {
        SyncEnvelope first = new SyncEnvelope(QrCrypto.DEFAULT_SECRET, "kid-a");
        SyncEnvelope second = new SyncEnvelope(QrCrypto.DEFAULT_SECRET, "kid-b");
        SyncEnvelope.Encrypted encrypted = first.encrypt("data".getBytes(StandardCharsets.UTF_8));
        try {
            second.decrypt(encrypted.iv, encrypted.cipherText);
            fail("密钥编号应参与派生");
        } catch (java.security.GeneralSecurityException expected) {
            // 预期异常
        }
    }

    private static String pad(String value) {
        StringBuilder sb = new StringBuilder(value);
        while (sb.length() % 4 != 0) {
            sb.append('=');
        }
        return sb.toString();
    }
}
