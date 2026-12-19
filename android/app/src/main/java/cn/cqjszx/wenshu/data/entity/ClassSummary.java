package cn.cqjszx.wenshu.data.entity;

/** 班级列表的聚合视图，避免 UI 每行再查一次学生数。 */
public class ClassSummary {

    public long id;
    public String name;
    public String grade;
    public int studentCount;
    public int homeworkCount;
    public long updatedAt;
}
