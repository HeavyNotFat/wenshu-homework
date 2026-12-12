package cn.cqjszx.wenshu.print;

/**
 * A4 打印版面计算：纯几何，可在 JVM 单元测试中直接断言。
 *
 * <p>纸张固定 A4 纵向。网格从内容区左上角逐行铺开，行列数由「二维码边长 + 文字行高 + 间距」
 * 反推，保证不会溢出纸张；每个格子的位置以像素表示，300DPI 下 1mm ≈ 11.81px。
 *
 * <p>版面约定：每格 = 二维码（含 2 模块静区）+ 下方姓名/学号一行；
 * 顶部与底部留出页眉页脚空间，但不参与网格计算。
 */
public final class SheetLayout {

    public static final float A4_WIDTH_MM = 210f;
    public static final float A4_HEIGHT_MM = 297f;
    public static final int DEFAULT_DPI = 300;

    /** 页边距与间距（毫米）。 */
    private static final float MARGIN_LEFT_RIGHT_MM = 8f;
    private static final float CONTENT_TOP_MM = 12f;
    private static final float CONTENT_BOTTOM_MM = 8f;
    private static final float GAP_MM = 3f;
    /** 二维码四周留给静区的内边距。 */
    private static final float PADDING_MM = 0.5f;
    /** 姓名与学号那一行的高度。 */
    private static final float TEXT_HEIGHT_MM = 6f;
    /** 二维码静区模块数；2 模块足以在白纸上稳定识别，同时不浪费版面。 */
    public static final int QUIET_ZONE_MODULES = 2;

    public enum Preset {
        /** 二维码黑块约 4.1cm，A4 上通常 4×5 共 20 个/页。 */
        LARGE(45f, "大码（约4cm）"),
        /** 约 3.1cm 码，通常 4×6 共 24 个/页。 */
        MEDIUM(37f, "中码（约3.1cm）"),
        /** 约 2.5cm 码，通常 5×7 共 35 个/页。 */
        COMPACT(30f, "小码（约2.5cm）");

        public final float qrSizeMm;
        public final String label;

        Preset(float qrSizeMm, String label) {
            this.qrSizeMm = qrSizeMm;
            this.label = label;
        }
    }

    private final int dpi;
    private final float qrSizeMm;
    private final int pageWidthPx;
    private final int pageHeightPx;
    private final int columns;
    private final int rows;
    private final int tileWidthPx;
    private final int tileHeightPx;
    private final int gapPx;
    private final int contentLeftPx;
    private final int contentTopPx;
    private final int gridWidthPx;
    private final int gridHeightPx;

    private SheetLayout(int dpi, float qrSizeMm) {
        this(dpi, qrSizeMm, 0, 0);
    }

    /**
     * @param forcedColumns 大于 0 时使用固定列数（固定网格模式）
     * @param forcedRows    大于 0 时使用固定行数
     */
    private SheetLayout(int dpi, float qrSizeMm, int forcedColumns, int forcedRows) {
        this.dpi = dpi;
        this.qrSizeMm = qrSizeMm;
        this.pageWidthPx = Math.round(mmToPx(A4_WIDTH_MM, dpi));
        this.pageHeightPx = Math.round(mmToPx(A4_HEIGHT_MM, dpi));
        this.gapPx = Math.round(mmToPx(GAP_MM, dpi));
        this.tileWidthPx = Math.round(mmToPx(qrSizeMm + PADDING_MM * 2, dpi));
        this.tileHeightPx = Math.round(mmToPx(qrSizeMm + PADDING_MM * 2 + TEXT_HEIGHT_MM, dpi));
        this.contentTopPx = Math.round(mmToPx(CONTENT_TOP_MM, dpi));

        int marginPx = Math.round(mmToPx(MARGIN_LEFT_RIGHT_MM, dpi));
        int usableWidth = pageWidthPx - marginPx * 2;
        int usableHeight = pageHeightPx - contentTopPx
                - Math.round(mmToPx(CONTENT_BOTTOM_MM, dpi));
        int fittedColumns = Math.max(1, (usableWidth + gapPx) / (tileWidthPx + gapPx));
        int fittedRows = Math.max(1, (usableHeight + gapPx) / (tileHeightPx + gapPx));
        this.columns = forcedColumns > 0 ? Math.min(forcedColumns, fittedColumns) : fittedColumns;
        this.rows = forcedRows > 0 ? Math.min(forcedRows, fittedRows) : fittedRows;
        this.gridWidthPx = columns * tileWidthPx + (columns - 1) * gapPx;
        this.gridHeightPx = rows * tileHeightPx + (rows - 1) * gapPx;
        // 网格在页内水平居中，打印出来左右留白均匀
        this.contentLeftPx = Math.max(0, (pageWidthPx - gridWidthPx) / 2);
    }

    public static SheetLayout forPreset(Preset preset, int dpi) {
        return new SheetLayout(dpi, preset.qrSizeMm);
    }

    public static SheetLayout defaults() {
        return forPreset(Preset.LARGE, DEFAULT_DPI);
    }

    public static float mmToPx(float mm, int dpi) {
        return mm / 25.4f * dpi;
    }

    /** 指定行列数时的版面：二维码按能放下的最大尺寸收缩，并保持请求的行列数。 */
    public static SheetLayout forFixedGrid(int columns, int rows, int dpi) {
        int safeColumns = Math.max(1, columns);
        int safeRows = Math.max(1, rows);
        float usableWidth = A4_WIDTH_MM - MARGIN_LEFT_RIGHT_MM * 2;
        float usableHeight = A4_HEIGHT_MM - CONTENT_TOP_MM - CONTENT_BOTTOM_MM;
        float qrByWidth = (usableWidth - (safeColumns - 1) * GAP_MM) / safeColumns
                - PADDING_MM * 2;
        float qrByHeight = (usableHeight - (safeRows - 1) * GAP_MM) / safeRows
                - PADDING_MM * 2 - TEXT_HEIGHT_MM;
        float qr = Math.max(18f, Math.min(qrByWidth, qrByHeight));
        return new SheetLayout(dpi, qr, safeColumns, safeRows);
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

    public int getTileWidthPx() {
        return tileWidthPx;
    }

    public int getTileHeightPx() {
        return tileHeightPx;
    }

    public int getGapPx() {
        return gapPx;
    }

    public int getQrAreaPx() {
        return Math.round(mmToPx(qrSizeMm + PADDING_MM * 2, dpi));
    }

    public float getQrSizeMm() {
        return qrSizeMm;
    }

    public int getContentLeftPx() {
        return contentLeftPx;
    }

    public int getContentTopPx() {
        return contentTopPx;
    }

    public int getTextHeightPx() {
        return Math.round(mmToPx(TEXT_HEIGHT_MM, dpi));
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
        int column = indexInPage % columns;
        return contentLeftPx + column * (tileWidthPx + gapPx);
    }

    public int tileTop(int indexInPage) {
        int row = indexInPage / columns;
        return contentTopPx + row * (tileHeightPx + gapPx);
    }

    /** 网格整体水平居中，打印出来左右留白更均匀。 */
    public int gridLeft() {
        return Math.max(0, (pageWidthPx - gridWidthPx) / 2);
    }

    public int gridHeightPx() {
        return gridHeightPx;
    }

    public int gridWidthPx() {
        return gridWidthPx;
    }

    /** 实际二维码（黑块区域）直径，单位毫米，用于界面提示。 */
    public float actualQrMm(int modules) {
        int available = getQrAreaPx();
        int modulePx = Math.max(1, available / (modules + QUIET_ZONE_MODULES * 2));
        return modulePx * modules / mmToPx(1f, dpi);
    }
}
