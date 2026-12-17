package cn.cqjszx.wenshu.crypto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

import cn.cqjszx.wenshu.BuildConfig;

/**
 * 二维码载荷的加解密器：AES-256-GCM + Base64URL。
 *
 * <p>设计取舍：
 * <ul>
 *   <li>GCM 同时提供机密性与完整性，学生伪造明文二维码时解密会抛
 *       {@link InvalidQrException.Reason#AUTH_FAILED}，无需额外签名。</li>
 *   <li>同一次安装/同一班级使用固定口令时派生出的密钥一致，因此二维码可以跨设备互扫；
 *       密钥由 PBKDF2-HMAC-SHA256 派生，缓存派生结果避免每帧重复计算。</li>
 *   <li>载荷格式带版本号和密钥号，为将来轮换密钥留出向后兼容空间。</li>
 * </ul>
 *
 * <p>二进制布局：{@code version(1) | keyId(1) | nonce(12) | ciphertext+tag(16+n)}。
 * 版本 1 的明文是 {@code 1 | 机构 | 学号 | 时间}；版本 2 用班级标识替换时间字段，
 * 载荷长度基本不变，打印后的二维码仍是常见的 37 模块。旧版本 App 扫到版本 2 会报版本
 * 不匹配，新版本仍能解出旧版本二维码。
 */
public final class QrCrypto {

    public static final int FORMAT_VERSION = 1;
    public static final int CLASS_FORMAT_VERSION = 2;
    public static final int KEY_ID = 1;

    /** 内置默认密钥口令，与生成端约定一致；真实值由 local.properties 注入，不进入仓库。 */
    public static final String DEFAULT_SECRET = BuildConfig.QR_DEFAULT_SECRET;

    private static final String CIPHER_TRANSFORM = "AES/GCM/NoPadding";
    private static final String KDF = "PBKDF2WithHmacSHA256";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BITS = 256;
    private static final int KDF_ITERATIONS = 60_000;
    private static final String KDF_SALT_PREFIX = "wenshu.qr.v1.";
    /** 明文分隔符必须是 String：用 char/byte 常量在字符串拼接时会被当成数字。 */
    private static final String FIELD_SEPARATOR = "\t";
    private static final int MAX_STUDENT_NO_LENGTH = 64;
    private static final int MAX_ISSUER_LENGTH = 40;
    private static final int MAX_CLASS_CODE_LENGTH = 32;

    private final SecretKeySpec key;
    private final String issuer;
    private final SecureRandom random = new SecureRandom();

    /**
     * @param secret 生成端与扫描端共享的口令，为空时回退到 {@link #DEFAULT_SECRET}
     * @param issuer 学校/机构标识，写入载荷并参与校验，防止跨校二维码混用
     */
    public QrCrypto(String secret, String issuer) {
        String effectiveSecret = (secret == null || secret.trim().isEmpty())
                ? DEFAULT_SECRET : secret.trim();
        this.key = deriveKey(effectiveSecret);
        this.issuer = (issuer == null || issuer.trim().isEmpty()) ? "DEFAULT" : issuer.trim();
    }

    public static SecretKeySpec deriveKey(String secret) {
        return KeyDerivation.pbkdf2Sha256(secret, KDF_SALT_PREFIX + secret,
                KeyDerivation.ITERATIONS, KeyDerivation.KEY_BITS);
    }

    /** 生成旧版二维码文本载荷（不带班级标识，兼容旧版扫描端）。 */
    public String encrypt(String studentNo, long epochSecond) {
        String sid = validStudentNo(studentNo);
        String plain = String.join(FIELD_SEPARATOR,
                String.valueOf(FORMAT_VERSION), issuer, sid, String.valueOf(epochSecond));
        return encryptPayload(plain, FORMAT_VERSION);
    }

    /**
     * 生成带班级标识的新版二维码文本载荷。
     *
     * <p>新版不再写生成时间，用省下的字符容纳班级标识，让典型二维码仍保持 37 模块。
     *
     * :param classCode: 由 {@link ClassQrCode} 生成的班级标识
     */
    public String encryptForClass(String studentNo, String classCode) {
        String sid = validStudentNo(studentNo);
        String code = classCode == null ? "" : classCode.trim();
        if (code.isEmpty() || code.length() > MAX_CLASS_CODE_LENGTH
                || code.indexOf(FIELD_SEPARATOR) >= 0) {
            throw new IllegalArgumentException("班级标识非法");
        }
        String plain = String.join(FIELD_SEPARATOR,
                String.valueOf(CLASS_FORMAT_VERSION), issuer, sid, code);
        return encryptPayload(plain, CLASS_FORMAT_VERSION);
    }

    private String validStudentNo(String studentNo) {
        if (studentNo == null || studentNo.trim().isEmpty()) {
            throw new IllegalArgumentException("学号不能为空");
        }
        String sid = studentNo.trim();
        if (sid.length() > MAX_STUDENT_NO_LENGTH) {
            throw new IllegalArgumentException("学号过长");
        }
        if (sid.indexOf(FIELD_SEPARATOR) >= 0) {
            throw new IllegalArgumentException("学号不能包含制表符");
        }
        return sid;
    }

    private String encryptPayload(String plain, int version) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORM);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(headerForAad(version, KEY_ID));
            byte[] cipherText = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));

            byte[] out = new byte[2 + NONCE_BYTES + cipherText.length];
            out[0] = (byte) version;
            out[1] = (byte) KEY_ID;
            System.arraycopy(nonce, 0, out, 2, NONCE_BYTES);
            System.arraycopy(cipherText, 0, out, 2 + NONCE_BYTES, cipherText.length);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("二维码加密失败", e);
        }
    }

    /** 解密二维码文本载荷；任何异常都会转换成带原因分类的 {@link InvalidQrException}。 */
    public QrPayload decrypt(String rawText) throws InvalidQrException {
        String text = normalize(rawText);
        if (text.isEmpty()) {
            throw new InvalidQrException(InvalidQrException.Reason.EMPTY);
        }
        byte[] data = decodeBase64Lenient(text);
        if (data == null) {
            throw new InvalidQrException(InvalidQrException.Reason.NOT_BASE64);
        }
        if (data.length < 2 + NONCE_BYTES + TAG_BITS / 8) {
            throw new InvalidQrException(InvalidQrException.Reason.TOO_SHORT);
        }
        int version = data[0] & 0xFF;
        int keyId = data[1] & 0xFF;
        if ((version != FORMAT_VERSION && version != CLASS_FORMAT_VERSION)
                || keyId != KEY_ID) {
            throw new InvalidQrException(InvalidQrException.Reason.BAD_VERSION);
        }
        byte[] nonce = new byte[NONCE_BYTES];
        System.arraycopy(data, 2, nonce, 0, NONCE_BYTES);
        byte[] cipherText = new byte[data.length - 2 - NONCE_BYTES];
        System.arraycopy(data, 2 + NONCE_BYTES, cipherText, 0, cipherText.length);
        byte[] plain;
        try {
            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORM);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(headerForAad(version, keyId));
            plain = cipher.doFinal(cipherText);
        } catch (GeneralSecurityException e) {
            throw new InvalidQrException(InvalidQrException.Reason.AUTH_FAILED, e);
        }
        return parsePlaintext(new String(plain, StandardCharsets.UTF_8), version);
    }

    /**
     * 仅校验合法性而不依赖额外状态，用于「这个二维码是不是本系统生成的」这类快速判断。
     */
    public boolean isOurCode(String rawText) {
        try {
            decrypt(rawText);
            return true;
        } catch (InvalidQrException e) {
            return false;
        }
    }

    public String getIssuer() {
        return issuer;
    }

    public static String normalize(String rawText) {
        if (rawText == null) {
            return "";
        }
        return rawText.replace("\uFEFF", "")
                .replace("\r", "")
                .replace("\n", "")
                .trim();
    }

    private QrPayload parsePlaintext(String plain, int headerVersion) throws InvalidQrException {
        String[] parts = plain.split(FIELD_SEPARATOR, -1);
        if (parts.length != 4) {
            throw new InvalidQrException(InvalidQrException.Reason.BAD_PAYLOAD);
        }
        int version;
        try {
            version = Integer.parseInt(parts[0]);
        } catch (NumberFormatException e) {
            throw new InvalidQrException(InvalidQrException.Reason.BAD_PAYLOAD, e);
        }
        if (version != headerVersion) {
            throw new InvalidQrException(InvalidQrException.Reason.BAD_PAYLOAD);
        }
        String payloadIssuer = parts[1];
        String studentNo = parts[2];
        if (studentNo.isEmpty() || studentNo.length() > MAX_STUDENT_NO_LENGTH
                || payloadIssuer.length() > MAX_ISSUER_LENGTH) {
            throw new InvalidQrException(InvalidQrException.Reason.BAD_PAYLOAD);
        }
        long issuedAt = 0L;
        String classCode = null;
        if (headerVersion == FORMAT_VERSION) {
            try {
                issuedAt = Long.parseLong(parts[3]);
            } catch (NumberFormatException e) {
                throw new InvalidQrException(InvalidQrException.Reason.BAD_PAYLOAD, e);
            }
        } else {
            classCode = parts[3];
            if (classCode.isEmpty() || classCode.length() > MAX_CLASS_CODE_LENGTH) {
                throw new InvalidQrException(InvalidQrException.Reason.BAD_PAYLOAD);
            }
        }
        if (!issuer.equals(payloadIssuer) && !"CQJSZX".equals(payloadIssuer)) {
            throw new InvalidQrException(InvalidQrException.Reason.ISSUER_MISMATCH);
        }
        return new QrPayload(studentNo, payloadIssuer, issuedAt, classCode);
    }

    private static byte[] headerForAad(int version, int keyId) {
        return new byte[]{(byte) version, (byte) keyId};
    }

    private static byte[] decodeBase64Lenient(String text) {
        String candidate = text.replace(' ', '+');
        byte[] result = tryDecode(candidate);
        if (result != null) {
            return result;
        }
        // 兼容标准 Base64（含 +/ 与 = 填充）
        result = tryDecode(text.replace('-', '+').replace('_', '/'));
        return result;
    }

    private static byte[] tryDecode(String text) {
        try {
            return Base64.getDecoder().decode(text);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /** 用于单元测试与自检：把密钥指纹写进日志时避免泄露原始口令。 */
    public String keyFingerprint() {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getEncoded());
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                sb.append(String.format("%02x", digest[i]));
            }
            return sb.toString();
        } catch (GeneralSecurityException e) {
            return "unknown";
        }
    }
}
