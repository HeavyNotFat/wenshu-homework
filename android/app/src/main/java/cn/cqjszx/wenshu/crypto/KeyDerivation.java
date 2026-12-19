package cn.cqjszx.wenshu.crypto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 密钥派生与编码工具。
 *
 * <p>二维码密钥与云端同步密钥必须做域分离：同一个口令派生出的两把密钥互不影响，
 * 通过不同的 salt 前缀实现，避免一处泄露连带另一处。
 */
public final class KeyDerivation {

    public static final int ITERATIONS = 60_000;
    public static final int KEY_BITS = 256;

    private KeyDerivation() {
    }

    public static SecretKeySpec pbkdf2Sha256(String secret, String salt, int iterations,
                                             int keyBits) {
        PBEKeySpec spec = new PBEKeySpec(secret.toCharArray(), salt.getBytes(StandardCharsets.UTF_8),
                iterations, keyBits);
        try {
            byte[] derived = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded();
            return new SecretKeySpec(derived, "AES");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("当前运行环境缺少 PBKDF2 支持", e);
        } finally {
            spec.clearPassword();
        }
    }

    public static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("当前运行环境缺少 SHA-256 支持", e);
        }
    }

    public static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    public static String base64Url(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    public static byte[] parseBase64Url(String text) {
        if (text == null) {
            throw new IllegalArgumentException("缺少 Base64 数据");
        }
        String normalized = text.trim().replace(' ', '+')
                .replace('-', '+').replace('_', '/');
        while (normalized.length() % 4 != 0) {
            normalized = normalized + "=";
        }
        return Base64.getDecoder().decode(normalized);
    }
}
