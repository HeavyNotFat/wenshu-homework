package cn.cqjszx.wenshu.crypto;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import cn.cqjszx.wenshu.data.entity.SchoolClass;

/**
 * 二维码里的班级标识。已经同步过的班级用云端 remoteId 生成，跨设备一致；
 * 尚未同步的班级用本机 id + createdAt 生成，同一台设备上保持稳定。
 *
 * <p>班级 ID 是自增的，会跨设备重复，所以只在本机离线场景使用；
 * 同步后新打印的码改用 remoteId。扫描端同时接受同一个班的远程码和本机码，
 * 避免同步前打印的二维码在同步后失效。
 */
public final class ClassQrCode {

    private static final int HASH_HEX_LENGTH = 12;

    private ClassQrCode() {
    }

    /**
     * 当前应该写进新打印二维码的班级标识。
     *
     * :param schoolClass: 班级记录，不能为空
     * :returns: 以 r 或 l 开头的 13 位标识；参数为空时返回空串
     */
    public static String current(SchoolClass schoolClass) {
        if (schoolClass == null) {
            return "";
        }
        String remoteId = schoolClass.remoteId;
        if (remoteId != null && !remoteId.trim().isEmpty()) {
            return "r" + shortHash("remote|" + remoteId.trim());
        }
        return local(schoolClass);
    }

    /**
     * 本机离线班级标识，只保证同一设备同一班级稳定。
     *
     * :param schoolClass: 班级记录
     * :returns: 以 l 开头的 13 位标识
     */
    public static String local(SchoolClass schoolClass) {
        if (schoolClass == null) {
            return "";
        }
        return "l" + shortHash("local|" + schoolClass.id + "|" + schoolClass.createdAt);
    }

    /**
     * 判断二维码里的班级标识是否属于当前班级。
     *
     * <p>同时接受远程码和本机码：同步前打印、同步后仍在本机使用的旧码不能失效。
     *
     * :param code: 二维码载荷里的班级标识
     * :param schoolClass: 当前班级
     * :returns: true 表示属于当前班级
     */
    public static boolean matches(String code, SchoolClass schoolClass) {
        if (code == null || code.isEmpty() || schoolClass == null) {
            return false;
        }
        if (code.equals(current(schoolClass))) {
            return true;
        }
        return code.equals(local(schoolClass));
    }

    private static String shortHash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(HASH_HEX_LENGTH);
            for (int i = 0; i < HASH_HEX_LENGTH / 2; i++) {
                builder.append(String.format("%02x", digest[i]));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
