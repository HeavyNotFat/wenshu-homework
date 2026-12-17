package cn.cqjszx.wenshu.crypto;

/** 解密还原出的二维码业务数据。 */
public final class QrPayload {

    private final String studentNo;
    /** 新版二维码携带的班级标识；旧版二维码为 null。 */
    private final String classCode;

    public QrPayload(String studentNo, String classCode) {
        this.studentNo = studentNo;
        this.classCode = classCode;
    }

    public String getStudentNo() {
        return studentNo;
    }

    /** 可能为 null：旧版二维码没有班级标识。 */
    public String getClassCode() {
        return classCode;
    }
}
