package cn.cqjszx.wenshu.print;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** A4 版面几何：码尺寸固定、四边只留打印边距、格子紧贴无间隙、分页数量与容量自洽。 */
public class SheetLayoutTest {

    private static final int DPI = SheetLayout.DEFAULT_DPI;
    private static final int MARGIN_PX = Math.round(SheetLayout.mmToPx(SheetLayout.MIN_MARGIN_MM, DPI));

    @Test
    public void a4PixelSizeAt300Dpi() {
        SheetLayout layout = SheetLayout.defaults();
        assertEquals(2480, layout.getPageWidthPx());
        assertEquals(3508, layout.getPageHeightPx());
    }

    @Test
    public void marginsStayPrinterSafe() {
        for (SheetLayout.Preset preset : SheetLayout.Preset.values()) {
            SheetLayout layout = SheetLayout.forPreset(preset, DPI);
            int rightMargin = layout.getPageWidthPx() - layout.columnLeft(layout.getColumns());
            int bottomMargin = layout.getPageHeightPx() - layout.rowTop(layout.getRows());
            assertTrue(preset + " 左边距 " + layout.getContentLeftPx(),
                    layout.getContentLeftPx() >= MARGIN_PX - 1);
            assertTrue(preset + " 上边距 " + layout.getContentTopPx(),
                    layout.getContentTopPx() >= MARGIN_PX - 1);
            assertTrue(preset + " 右边距 " + rightMargin, rightMargin >= MARGIN_PX - 1);
            assertTrue(preset + " 下边距 " + bottomMargin, bottomMargin >= MARGIN_PX - 1);
        }
    }

    @Test
    public void tilesTouchWithoutGaps() {
        SheetLayout layout = SheetLayout.forPreset(SheetLayout.Preset.LARGE, DPI);
        for (int index = 0; index + 1 < layout.getPageCapacity(); index++) {
            if ((index + 1) % layout.getColumns() != 0) {
                assertEquals("第 " + index + " 格右边应紧贴下一格",
                        layout.tileLeft(index) + layout.getTileWidthPx(), layout.tileLeft(index + 1));
            }
        }
        assertEquals(layout.tileTop(0) + layout.getTileHeightPx(),
                layout.tileTop(layout.getColumns()));
    }

    @Test
    public void presetsFillPageWithExpectedCapacity() {
        assertEquals(30, SheetLayout.forPreset(SheetLayout.Preset.LARGE, DPI).getPageCapacity());
        assertEquals(42, SheetLayout.forPreset(SheetLayout.Preset.MEDIUM, DPI).getPageCapacity());
        assertEquals(56, SheetLayout.forPreset(SheetLayout.Preset.COMPACT, DPI).getPageCapacity());
    }

    @Test
    public void presetsTradeSizeForDensity() {
        SheetLayout large = SheetLayout.forPreset(SheetLayout.Preset.LARGE, DPI);
        SheetLayout medium = SheetLayout.forPreset(SheetLayout.Preset.MEDIUM, DPI);
        SheetLayout compact = SheetLayout.forPreset(SheetLayout.Preset.COMPACT, DPI);
        assertTrue(medium.getPageCapacity() > large.getPageCapacity());
        assertTrue(compact.getPageCapacity() > medium.getPageCapacity());
        assertTrue(large.getQrSizeMm() > medium.getQrSizeMm());
        assertTrue(medium.getQrSizeMm() > compact.getQrSizeMm());
    }

    @Test
    public void printedQrKeepsPresetSize() {
        // 典型载荷（带班级标识后约 82 字符）编出来仍是 37 模块的版本
        assertQrAround(35f, SheetLayout.forPreset(SheetLayout.Preset.LARGE, DPI));
        assertQrAround(30f, SheetLayout.forPreset(SheetLayout.Preset.MEDIUM, DPI));
        assertQrAround(25f, SheetLayout.forPreset(SheetLayout.Preset.COMPACT, DPI));
    }

    private static void assertQrAround(float expectedMm, SheetLayout layout) {
        float actualMm = layout.actualQrMm(37);
        assertTrue("实际 " + actualMm + "mm，期望 " + expectedMm + "mm",
                Math.abs(actualMm - expectedMm) <= 0.3f);
    }

    @Test
    public void everyTileStaysInsidePaper() {
        for (SheetLayout.Preset preset : SheetLayout.Preset.values()) {
            SheetLayout layout = SheetLayout.forPreset(preset, DPI);
            for (int index = 0; index < layout.getPageCapacity(); index++) {
                int left = layout.tileLeft(index);
                int top = layout.tileTop(index);
                assertTrue(preset + " 第 " + index + " 格越过左边", left >= MARGIN_PX - 1);
                assertTrue(preset + " 第 " + index + " 格越过上边", top >= MARGIN_PX - 1);
                assertTrue(preset + " 第 " + index + " 格越过右边",
                        left + layout.getTileWidthPx() <= layout.getPageWidthPx() - MARGIN_PX + 1);
                assertTrue(preset + " 第 " + index + " 格越过下边",
                        top + layout.getTileHeightPx() <= layout.getPageHeightPx() - MARGIN_PX + 1);
            }
        }
    }

    @Test
    public void pageCountMatchesCapacity() {
        SheetLayout layout = SheetLayout.forPreset(SheetLayout.Preset.LARGE, DPI);
        assertEquals(0, layout.pageCount(0));
        assertEquals(1, layout.pageCount(1));
        assertEquals(1, layout.pageCount(layout.getPageCapacity()));
        assertEquals(2, layout.pageCount(layout.getPageCapacity() + 1));
        assertEquals(3, layout.pageCount(62));
    }

    @Test
    public void fixedGridKeepsRequestedShape() {
        SheetLayout layout = SheetLayout.forFixedGrid(3, 8, DPI);
        assertEquals(3, layout.getColumns());
        assertEquals(8, layout.getRows());
        assertEquals(24, layout.getPageCapacity());
        assertTrue("二维码不能小于 " + SheetLayout.MIN_BLOCK_MM + "mm",
                layout.getQrBlockMm() + 0.01f >= SheetLayout.MIN_BLOCK_MM);
        assertTrue(layout.getContentLeftPx() >= MARGIN_PX - 1);
    }
}
