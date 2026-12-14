package cn.cqjszx.wenshu.data.entity;

import java.util.ArrayList;
import java.util.List;

/**
 * 一个作业项的统计表：学生为行，布置日为列。
 *
 * <p>界面和导出共用这份结构，避免两边各自拼矩阵时错位。
 */
public class HomeworkStats {

    /** 未交。 */
    public static final int MISSING = -1;

    public String className;

    public String itemTitle;

    public final List<HomeworkSummary> days = new ArrayList<>();

    public final List<Student> students = new ArrayList<>();

    /** [学生下标][日期下标]，取值为 {@link #MISSING} / {@link Submission#STATUS_ON_TIME} 等。 */
    private int[][] grid = new int[0][0];

    public void initGrid() {
        grid = new int[students.size()][days.size()];
        for (int[] row : grid) {
            java.util.Arrays.fill(row, MISSING);
        }
    }

    public int statusAt(int studentIndex, int dayIndex) {
        if (studentIndex < 0 || studentIndex >= grid.length) {
            return MISSING;
        }
        int[] row = grid[studentIndex];
        if (dayIndex < 0 || dayIndex >= row.length) {
            return MISSING;
        }
        return row[dayIndex];
    }

    public void setStatus(int studentIndex, int dayIndex, int status) {
        if (studentIndex < 0 || studentIndex >= grid.length) {
            return;
        }
        int[] row = grid[studentIndex];
        if (dayIndex < 0 || dayIndex >= row.length) {
            return;
        }
        row[dayIndex] = status;
    }

    /** 某一列已交人数（含补交）。 */
    public int submittedIn(int dayIndex) {
        int count = 0;
        for (int[] row : grid) {
            if (dayIndex >= 0 && dayIndex < row.length
                    && (row[dayIndex] == Submission.STATUS_ON_TIME
                    || row[dayIndex] == Submission.STATUS_LATE)) {
                count++;
            }
        }
        return count;
    }

    public int leaveIn(int dayIndex) {
        int count = 0;
        for (int[] row : grid) {
            if (dayIndex >= 0 && dayIndex < row.length
                    && row[dayIndex] == Submission.STATUS_LEAVE) {
                count++;
            }
        }
        return count;
    }

    public boolean isEmpty() {
        return students.isEmpty() || days.isEmpty();
    }
}
