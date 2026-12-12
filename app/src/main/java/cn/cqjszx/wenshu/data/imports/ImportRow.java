package cn.cqjszx.wenshu.data.imports;

/** 从 Excel / CSV 解析出的一行学生数据。 */
public final class ImportRow {

    public final String studentNo;
    public final String name;

    public ImportRow(String studentNo, String name) {
        this.studentNo = studentNo;
        this.name = name;
    }

    public boolean isBlank() {
        return (studentNo == null || studentNo.trim().isEmpty())
                && (name == null || name.trim().isEmpty());
    }

    @Override
    public String toString() {
        return studentNo + " " + name;
    }
}
