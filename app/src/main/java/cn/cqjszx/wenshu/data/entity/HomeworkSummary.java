package cn.cqjszx.wenshu.data.entity;

/** 作业列表的聚合视图：已交人数 / 应交人数。 */
public class HomeworkSummary {

    public long id;
    public long classId;
    public String title;
    public String subject;
    public long dueAt;
    public long createdAt;
    public int submittedCount;
    public int totalStudents;
}
