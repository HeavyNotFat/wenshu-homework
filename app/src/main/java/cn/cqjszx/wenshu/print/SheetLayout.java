package cn.cqjszx.wenshu.print;

/**
 * A4 打印版面计算：纯几何，可在 JVM 单元测试中直接断言。
 *
 * <p>边框只留打印机不可打印区（5mm），其余全是「二维码 + 姓名学号」卡片，卡片之间没有间距、
 * 没有圆角，裁切线正好落在卡片边界上。
 *
 * <p>二维码本身尺寸固定（2.5 / 3.0 / 3.5cm），行列数由「这个尺寸在一张 A4 上最多排几个」反推，
 * 排完剩下的零头平均分到四边。尺寸按毫米定义、像素只做换算，换 DPI 版面不变。
 */
public final class SheetLayout {

    public static final float A4_WIDTH_MM = 210f;
    public static final float A4_HEIGHT_MM = 297f;
    public static final int DEFAULT_DPI = 300;

    /** 打印机边距：多数激光/喷墨机边 4~6mm 打不出来，留 5mm 刚好不裁到内容。 */
    public static final float MIN_MARGIN_MM = 5f;
    /** 每格底部姓名 + 学号那一行的高度。 */
    public static final float LABEL_HEIGHT_MM = 6.5f;
    /** 二维码静区模块数；2 模块足够稳定识别，相邻两格拼起来正好是标准 4 模块。 */
    public static final int QUIET_ZONE_MODULES = 2;
    /** 典型载荷（约 82 字符 AES-GCM）编出来是 37 模块，版面按它预留静区。 */
    public static final int NOMINAL_MODULES = 37;
    /** 手动行列数上限，防止输入 999×999 时算出 0.1mm 的码。 */
    public static final int MAX_GRID_SIDE = 12;
    /** 再小打印出来就扫不动了，自定义行列低于这个尺寸直接拒绝。 */
    public static final float MIN_BLOCK_MM = 15f;

    public enum Preset {
        /** 码本身 3.5cm，一页 5×6 共 30 个。 */
        LARGE(35f, "大码 3.5cm"),
        /** 码本身 3.0cm，一页 6×7 共 42 个。 */
        MEDIUM(30f, "中码 3.0cm"),
        /** 码本身 2.5cm，一页 7×8 共 56 个。 */
        COMPACT(25f, "小码 2.5cm");

        /** 二维码黑块边长（毫米），不含静区。 */
        public final float qrSizeMm;
        public final String label;

        Preset(float qrSizeMm, String label) {
            this.qrSizeMm = qrSizeMm;
            this.label = label;
        }
    }

    private final int dpi;
    private final float qrSizeMm;
    private final float blockMm;
    private final int columns;
    private final int rows;
    private final int pageWidthPx;
    private final int pageHeightPx;
    private final int tileWidthPx;
    private final int tileHeightPx;
    private final int labelHeightPx;
    private final int contentLeftPx;
    private final int contentTopPx;

    private SheetLayout(int dpi, float qrSizeMm, float blockMm, int columns, int rows,
                        int contentLeftPx, int contentTopPx) {
        this.dpi = dpi;
        this.qrSizeMm = qrSizeMm;
        this.blockMm = blockMm;
        this.columns = columns;
        this.rows = rows;
        this.pageWidthPx = Math.round(mmToPx(A4_WIDTH_MM, dpi));
        this.pageHeightPx = Math.round(mmToPx(A4_HEIGHT_MM, dpi));
        this.tileWidthPx = Math.round(mmToPx(blockMm, dpi));
        this.tileHeightPx = Math.round(mmToPx(blockMm + LABEL_HEIGHT_MM, dpi));
        this.labelHeightPx = Math.round(mmToPx(LABEL_HEIGHT_MM, dpi));
        this.contentLeftPx = contentLeftPx;
        this.contentTopPx = contentTopPx;
    }

    /** 含静区的二维码方块：码越大，两模块静区也按比例变宽。 */
    private static float blockMmFor(float qrSizeMm) {
        return qrSizeMm * (NOMINAL_MODULES + QUIET_ZONE_MODULES * 2) / NOMINAL_MODULES;
    }

    public static SheetLayout forPreset(Preset preset, int dpi) {
        int pageWidth = Math.round(mmToPx(A4_WIDTH_MM, dpi));
        int pageHeight = Math.round(mmToPx(A4_HEIGHT_MM, dpi));
        int marginPx = Math.round(mmToPx(MIN_MARGIN_MM, dpi));
        float blockMm = blockMmFor(preset.qrSizeMm);
        int tileWidth = Math.round(mmToPx(blockMm, dpi));
        int tileHeight = Math.round(mmToPx(blockMm + LABEL_HEIGHT_MM, dpi));
        int columns = Math.max(1, (pageWidth - marginPx * 2) / tileWidth);
        int rows = Math.max(1, (pageHeight - marginPx * 2) / tileHeight);
        return new SheetLayout(dpi, preset.qrSizeMm, blockMm, columns, rows,
                (pageWidth - columns * tileWidth) / 2,
                (pageHeight - rows * tileHeight) / 2);
    }

    public static SheetLayout defaults() {
        return forPreset(Preset.LARGE, DEFAULT_DPI);
    }

    /** 指定行列数时的版面：格子均分纸张，二维码按放得下的最大尺寸绘制。 */
    public static SheetLayout forFixedGrid(int columns, int rows, int dpi) {
        int pageWidth = Math.round(mmToPx(A4_WIDTH_MM, dpi));
        int pageHeight = Math.round(mmToPx(A4_HEIGHT_MM, dpi));
        int marginPx = Math.round(mmToPx(MIN_MARGIN_MM, dpi));
        int safeColumns = clampSide(columns);
        int safeRows = clampSide(rows);
        int tileWidth = (pageWidth - marginPx * 2) / safeColumns;
        int tileHeight = (pageHeight - marginPx * 2) / safeRows;
        int labelHeight = Math.round(mmToPx(LABEL_HEIGHT_MM, dpi));
        float blockMm = Math.min(tileWidth, tileHeight - labelHeight) / mmToPx(1f, dpi);
        float qrSizeMm = blockMm * NOMINAL_MODULES
                / (NOMINAL_MODULES + QUIET_ZONE_MODULES * 2);
        return new SheetLayout(dpi, qrSizeMm, blockMm, safeColumns, safeRows,
                marginPx + (pageWidth - marginPx * 2 - safeColumns * tileWidth) / 2,
                marginPx + (pageHeight - marginPx * 2 - safeRows * tileHeight) / 2);
    }

    private static int clampSide(int side) {
        return Math.max(1, Math.min(MAX_GRID_SIDE, side));
    }

    public static float mmToPx(float mm, int dpi) {
        return mm / 25.4f * dpi;
    }

    public int getDpi() {
        return dpi;
    }

    public int getPageWidthPx() {
        return pageWidthPx;
    }

    public int getPageHeightPx() {
        return pageHeightPx;
    }

    public int getColumns() {
        return columns;
    }

    public int getRows() {
        return rows;
    }

    /** 卡片宽度：二维码方块（含静区）刚好填满。 */
    public int getTileWidthPx() {
        return tileWidthPx;
    }

    /** 卡片高度：二维码方块 + 姓名学号行，格子之间不留空白。 */
    public int getTileHeightPx() {
        return tileHeightPx;
    }

    public int getLabelHeightPx() {
        return labelHeightPx;
    }

    /** 二维码黑块边长（毫米），不含静区。 */
    public float getQrSizeMm() {
        return qrSizeMm;
    }

    public float getQrBlockMm() {
        return blockMm;
    }

    public int getContentLeftPx() {
        return contentLeftPx;
    }

    public int getContentTopPx() {
        return contentTopPx;
    }

    public int getGridWidthPx() {
        return columns * tileWidthPx;
    }

    public int getGridHeightPx() {
        return rows * tileHeightPx;
    }

    public int getPageCapacity() {
        return columns * rows;
    }

    public int pageCount(int totalItems) {
        if (totalItems <= 0) {
            return 0;
        }
        return (totalItems + getPageCapacity() - 1) / getPageCapacity();
    }

    /** 每个格子的左上角坐标（整页坐标系，像素）。 */
    public int tileLeft(int indexInPage) {
        return columnLeft(indexInPage % columns);
    }

    public int tileTop(int indexInPage) {
        return rowTop(indexInPage / columns);
    }

    /** 第 column 条裁剪竖线的 x 坐标；0 是左边框，columns 是右边框。 */
    public int columnLeft(int column) {
        return contentLeftPx + column * tileWidthPx;
    }

    /** 第 row 条裁剪横线的 y 坐标；0 是上边框，rows 是下边框。 */
    public int rowTop(int row) {
        return contentTopPx + row * tileHeightPx;
    }

    /** 实际二维码（黑块区域）边长，单位毫米；按整数/小数字模块绘制后与目标值略有出入。 */
    public float actualQrMm(int modules) {
        float modulePx = Math.min(mmToPx(qrSizeMm, dpi) / modules,
                tileWidthPx / (float) (modules + QUIET_ZONE_MODULES * 2));
        return modulePx * modules / mmToPx(1f, dpi);
    }
}
