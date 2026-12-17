package cn.cqjszx.wenshu.crypto;

import java.util.Objects;

/** 解密还原出的二维码业务数据。 */
public final class QrPayload {

    private final String studentNo;
    private final String issuer;
    private final long issuedAtEpochSecond;
    /** 新版二维码携带的班级标识；旧版二维码为 null。 */
    private final String classCode;

    public QrPayload(String studentNo, String issuer, long issuedAtEpochSecond) {
        this(studentNo, issuer, issuedAtEpochSecond, null);
    }

    public QrPayload(String studentNo, String issuer, long issuedAtEpochSecond, String classCode) {
        this.studentNo = studentNo;
        this.issuer = issuer;
        this.issuedAtEpochSecond = issuedAtEpochSecond;
        this.classCode = classCode;
    }

    public String getStudentNo() {
        return studentNo;
    }

    public String getIssuer() {
        return issuer;
    }

    public long getIssuedAtEpochSecond() {
        return issuedAtEpochSecond;
    }

    /** 可能为 null：旧版二维码没有班级标识。 */
    public String getClassCode() {
        return classCode;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof QrPayload)) {
            return false;
        }
        QrPayload other = (QrPayload) o;
        return issuedAtEpochSecond == other.issuedAtEpochSecond
                && studentNo.equals(other.studentNo)
                && issuer.equals(other.issuer)
                && Objects.equals(classCode, other.classCode);
    }

    @Override
    public int hashCode() {
        return Objects.hash(studentNo, issuer, issuedAtEpochSecond, classCode);
    }

    @Override
    public String toString() {
        return "QrPayload{studentNo='" + studentNo + "', issuer='" + issuer
                + "', issuedAt=" + issuedAtEpochSecond + ", classCode='" + classCode + "'}";
    }
}
