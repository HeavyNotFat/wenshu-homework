package cn.cqjszx.wenshu.data.entity;

/**
 * 作业统计表的扁平投影：一行 = 某个布置日 × 某名学生。
 *
 * <p>用 LEFT JOIN 生成，未交记录同样出现（status 为 null），
 * 保证表格和导出里每个学生每列都有格子。
 */
public class StatsCell {

    public String itemTitle;

    public long dayId;

    public long dayCreatedAt;

    public String note;

    public int seatNo;

    public long studentId;

    public String studentNo;

    public String studentName;

    /** null 表示这一格没有收缴记录。 */
    public Integer status;
}
