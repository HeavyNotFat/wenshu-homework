package cn.cqjszx.wenshu.crypto;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Random;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 云端同步载荷的 AES-256-GCM 封装。
 *
 * <p>传输层已有 TLS，这里再做一层应用层加密是为了满足「数据上云必须密文」的要求：
 * 即便对象存储/日志/备份被读取，也只有持有共享口令的一端能还原学生名单。
 *
 * <p>与二维码密钥做域分离（salt 前缀不同），业务侧可以独立轮换。
 */
public final class SyncEnvelope {

    public static final int VERSION = 1;
    public static final String ALGORITHM = "AES-256-GCM";
    public static final String DEFAULT_KEY_ID = "cqjszx-1";

    private static final String KDF_SALT_PREFIX = "wenshu.cloud.v1.";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final String keyId;
    private final Random random = new Random();

    public SyncEnvelope(String secret, String keyId) {
        String effectiveSecret = secret == null || secret.trim().isEmpty()
                ? QrCrypto.DEFAULT_SECRET : secret.trim();
        this.keyId = keyId == null || keyId.trim().isEmpty() ? DEFAULT_KEY_ID : keyId.trim();
        this.key = KeyDerivation.pbkdf2Sha256(effectiveSecret,
                KDF_SALT_PREFIX + this.keyId, KeyDerivation.ITERATIONS, KeyDerivation.KEY_BITS);
    }

    public SyncEnvelope(String secret) {
        this(secret, DEFAULT_KEY_ID);
    }

    /** 加密结果：随机 IV 与密文（含 16 字节认证标签）。 */
    public static final class Encrypted {
        public final byte[] iv;
        public final byte[] cipherText;

        public Encrypted(byte[] iv, byte[] cipherText) {
            this.iv = iv;
            this.cipherText = cipherText;
        }
    }

    public Encrypted encrypt(byte[] plaintext) {
        byte[] nonce = new byte[NONCE_BYTES];
        synchronized (random) {
            random.nextBytes(nonce);
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad());
            return new Encrypted(nonce, cipher.doFinal(plaintext));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("云端载荷加密失败", e);
        }
    }

    public byte[] decrypt(byte[] iv, byte[] cipherText) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
        cipher.updateAAD(aad());
        return cipher.doFinal(cipherText);
    }

    public String decryptToString(byte[] iv, byte[] cipherText) throws GeneralSecurityException {
        return new String(decrypt(iv, cipherText), StandardCharsets.UTF_8);
    }

    public String getKeyId() {
        return keyId;
    }

    private byte[] aad() {
        return ("wenshu.sync.v" + VERSION + "|" + keyId).getBytes(StandardCharsets.UTF_8);
    }
}
