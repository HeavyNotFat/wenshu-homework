package cn.cqjszx.wenshu.crypto;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.BeforeClass;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

/** 二维码载荷的加密强度与容错行为。 */
public class QrCryptoTest {

    private static QrCrypto crypto;

    @BeforeClass
    public static void setUpClass() {
        crypto = new QrCrypto("", "CQJSZX");
    }

    @Test
    public void roundTripKeepsStudentNoAndTimestamp() throws Exception {
        String payload = crypto.encrypt("20231201", 1_700_000_000L);
        assertNotEquals("20231201", payload);
        assertFalse("二维码不能包含明文学号", payload.contains("20231201"));

        QrPayload decoded = crypto.decrypt(payload);
        assertEquals("20231201", decoded.getStudentNo());
        assertEquals(1_700_000_000L, decoded.getIssuedAtEpochSecond());
        assertEquals("CQJSZX", decoded.getIssuer());
    }

    @Test
    public void classPayloadRoundTripKeepsClassCode() throws Exception {
        String classCode = "r0123456789ab";
        String payload = crypto.encryptForClass("20231201", classCode);
        QrPayload decoded = crypto.decrypt(payload);
        assertEquals("20231201", decoded.getStudentNo());
        assertEquals(classCode, decoded.getClassCode());
        assertEquals("新版不携带生成时间", 0L, decoded.getIssuedAtEpochSecond());
    }

    @Test
    public void classPayloadUsesVersion2HeaderAndLegacyStaysVersion1() {
        String classPayload = crypto.encryptForClass("01", "l0123456789ab");
        String legacy = crypto.encrypt("01", 1_700_000_000L);
        assertEquals(2, KeyDerivation.parseBase64Url(classPayload)[0] & 0xFF);
        assertEquals(1, KeyDerivation.parseBase64Url(legacy)[0] & 0xFF);
    }

    @Test
    public void legacyPayloadHasNoClassCode() throws Exception {
        assertEquals(null, crypto.decrypt(crypto.encrypt("01", 1_700_000_000L)).getClassCode());
    }

    @Test
    public void classPayloadKeepsTypicalQrSize() {
        String payload = crypto.encryptForClass("20231201", "r0123456789ab");
        int modules = cn.cqjszx.wenshu.qr.QrEncoder.build(payload).size();
        assertTrue("带班级标识后仍应保持 37 模块，实际 " + modules, modules <= 37);
    }

    @Test
    public void classCodeWithTabIsRefused() {
        try {
            crypto.encryptForClass("01", "bad\tcode");
            fail("班级标识不应包含分隔符");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("班级标识"));
        }
    }

    @Test
    public void sameStudentProducesDifferentCipherTextEachTime() {
        String first = crypto.encrypt("01", 1_700_000_000L);
        String second = crypto.encrypt("01", 1_700_000_000L);
        assertNotEquals("随机 nonce 应保证两次密文不同", first, second);
    }

    @Test
    public void tamperedCipherTextIsRejected() throws Exception {
        String payload = crypto.encrypt("02", 1_700_000_000L);
        byte[] raw = KeyDerivation.parseBase64Url(payload);
        raw[raw.length - 3] ^= 0x01;
        String tampered = KeyDerivation.base64Url(raw);
        try {
            crypto.decrypt(tampered);
            fail("篡改后的密文不应通过 GCM 校验");
        } catch (InvalidQrException e) {
            assertEquals(InvalidQrException.Reason.AUTH_FAILED, e.getReason());
        }
    }

    @Test
    public void plainTextQrCodeIsRejected() {
        try {
            crypto.decrypt("20231201");
            fail("明文学号二维码必须被拒绝");
        } catch (InvalidQrException e) {
            assertTrue("应归类为格式或长度错误",
                    e.getReason() == InvalidQrException.Reason.TOO_SHORT
                            || e.getReason() == InvalidQrException.Reason.NOT_BASE64
                            || e.getReason() == InvalidQrException.Reason.BAD_PAYLOAD);
        }
    }

    @Test
    public void differentSecretCannotDecrypt() throws Exception {
        String payload = crypto.encrypt("03", 1_700_000_000L);
        QrCrypto other = new QrCrypto("another-shared-secret", "CQJSZX");
        try {
            other.decrypt(payload);
            fail("换了密钥必须解不开");
        } catch (InvalidQrException e) {
            assertEquals(InvalidQrException.Reason.AUTH_FAILED, e.getReason());
        }
    }

    @Test
    public void differentIssuerIsRejected() throws Exception {
        QrCrypto source = new QrCrypto("", "Wenshu");
        String payload = source.encrypt("04", 1_700_000_000L);
        QrCrypto otherSchool = new QrCrypto("", "OTHER");
        try {
            otherSchool.decrypt(payload);
            fail("跨机构二维码必须被拒绝");
        } catch (InvalidQrException e) {
            assertEquals(InvalidQrException.Reason.ISSUER_MISMATCH, e.getReason());
        }
    }

    @Test
    public void legacyIssuerStillAccepted() throws Exception {
        QrCrypto legacy = new QrCrypto("", "CQJSZX");
        String payload = legacy.encrypt("05", 1_700_000_000L);
        assertEquals("05", new QrCrypto("", "Wenshu").decrypt(payload).getStudentNo());
    }

    @Test
    public void emptyInputIsReportedAsEmpty() {
        try {
            crypto.decrypt("   ");
            fail();
        } catch (InvalidQrException e) {
            assertEquals(InvalidQrException.Reason.EMPTY, e.getReason());
        }
    }

    @Test
    public void standardBase64WithPaddingIsAccepted() throws Exception {
        String payload = crypto.encrypt("05", 1_700_000_000L);
        String standard = java.util.Base64.getEncoder()
                .encodeToString(KeyDerivation.parseBase64Url(payload));
        assertEquals("05", crypto.decrypt(standard).getStudentNo());
    }

    @Test
    public void newlineFromScannerIsTrimmed() throws Exception {
        String payload = crypto.encrypt("06", 1_700_000_000L);
        assertEquals("06", crypto.decrypt(payload + "\r\n").getStudentNo());
    }

    @Test
    public void issuerAndSecretAreBindToKeyFingerprint() {
        String fingerprint = crypto.keyFingerprint();
        assertEquals(8, fingerprint.length());
        QrCrypto same = new QrCrypto("", "CQJSZX");
        assertEquals(fingerprint, same.keyFingerprint());
        assertNotEquals(fingerprint, new QrCrypto("x", "CQJSZX").keyFingerprint());
    }

    @Test
    public void studentNoWithTabIsRefused() {
        try {
            crypto.encrypt("a\tb", 1_700_000_000L);
            fail("学号不应包含分隔符");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("制表符"));
        }
    }

    @Test
    public void payloadIsUrlSafeBase64() throws Exception {
        String payload = crypto.encrypt("07", 1_700_000_000L);
        assertFalse(payload.contains("+"));
        assertFalse(payload.contains("/"));
        assertFalse(payload.contains("="));
        assertTrue(payload.length() > 40);
        assertTrue(new String(payload.getBytes(StandardCharsets.US_ASCII)).length() == payload.length());
    }
}
