package cn.cqjszx.wenshu.data.entity;

import java.util.ArrayList;
import java.util.List;

/**
 * 作业项（如「数学大本」）+ 它名下的若干布置日。
 *
 * <p>作业项不单独建表：同一班级里 title 相同的一批 homeworks 行就是同一项，
 * 每行是该项的一天（一列）。这样同步协议不需要新增实体。
 */
public class HomeworkItem {

    public String title;

    public String subject;

    /** 按日期升序，最后一个是最近一次布置。 */
    public final List<HomeworkSummary> days = new ArrayList<>();

    public int totalStudents;

    /** 最近一列的已交人数，卡片上用。 */
    public int latestSubmitted;

    /** 最近一列里补交的人数。 */
    public int latestLateCount;

    public int latestLeaveCount;

    public long latestCreatedAt;

    public String latestNote;

    public HomeworkItem(String title) {
        this.title = title;
    }

    public int dayCount() {
        return days.size();
    }

    /** 所有列里最好的完成度，用于卡片上的进度条。 */
    public int bestSubmitted() {
        int best = 0;
        for (HomeworkSummary day : days) {
            best = Math.max(best, day.submittedCount);
        }
        return best;
    }
}
