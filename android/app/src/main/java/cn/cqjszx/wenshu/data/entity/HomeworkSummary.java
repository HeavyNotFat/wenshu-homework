package cn.cqjszx.wenshu.data.entity;

/** 某个布置日（一列）的聚合视图：已交人数 / 应交人数。 */
public class HomeworkSummary {

    public long id;
    public long classId;
    public String title;
    public String subject;
    /** 当次布置内容备注，如「P110」。 */
    public String note;
    public long dueAt;
    public long createdAt;
    public int submittedCount;
    public int lateCount;
    public int leaveCount;
    public int totalStudents;
}
