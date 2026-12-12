package cn.cqjszx.wenshu.crypto;

import java.util.Objects;

/** 解密还原出的二维码业务数据。 */
public final class QrPayload {

    private final String studentNo;
    private final String issuer;
    private final long issuedAtEpochSecond;

    public QrPayload(String studentNo, String issuer, long issuedAtEpochSecond) {
        this.studentNo = studentNo;
        this.issuer = issuer;
        this.issuedAtEpochSecond = issuedAtEpochSecond;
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
                && issuer.equals(other.issuer);
    }

    @Override
    public int hashCode() {
        return Objects.hash(studentNo, issuer, issuedAtEpochSecond);
    }

    @Override
    public String toString() {
        return "QrPayload{studentNo='" + studentNo + "', issuer='" + issuer
                + "', issuedAt=" + issuedAtEpochSecond + '}';
    }
}
