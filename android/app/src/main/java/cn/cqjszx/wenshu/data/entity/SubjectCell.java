package cn.cqjszx.wenshu.data.entity;

/** 按科目导出的单元格：一名学生在一项作业上的状态，由 Room 投影直接填充。 */
public class SubjectCell {
    public long classId;
    public String className;
    public String studentNo;
    public String studentName;
    public long homeworkId;
    public String homeworkTitle;
    public long homeworkCreatedAt;
    public boolean submitted;
}
