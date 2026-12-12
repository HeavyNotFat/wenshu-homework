package cn.cqjszx.wenshu.print;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** A4 版面几何：任何格子都必须落在纸张内，分页数量与容量自洽。 */
public class SheetLayoutTest {

    private static final int DPI = SheetLayout.DEFAULT_DPI;

    @Test
    public void a4PixelSizeAt300Dpi() {
        SheetLayout layout = SheetLayout.defaults();
        assertEquals(2480, layout.getPageWidthPx());
        assertEquals(3508, layout.getPageHeightPx());
    }

    @Test
    public void largePresetFitsFourByFiveOnOnePage() {
        SheetLayout layout = SheetLayout.forPreset(SheetLayout.Preset.LARGE, DPI);
        assertEquals(4, layout.getColumns());
        assertEquals(5, layout.getRows());
        assertEquals(20, layout.getPageCapacity());
    }

    @Test
    public void presetsTradeSizeForDensity() {
        SheetLayout large = SheetLayout.forPreset(SheetLayout.Preset.LARGE, DPI);
        SheetLayout medium = SheetLayout.forPreset(SheetLayout.Preset.MEDIUM, DPI);
        SheetLayout compact = SheetLayout.forPreset(SheetLayout.Preset.COMPACT, DPI);
        assertTrue(medium.getPageCapacity() >= large.getPageCapacity());
        assertTrue(compact.getPageCapacity() > medium.getPageCapacity());
        assertTrue(large.getQrSizeMm() > compact.getQrSizeMm());
    }

    @Test
    public void everyTileStaysInsidePaper() {
        for (SheetLayout.Preset preset : SheetLayout.Preset.values()) {
            SheetLayout layout = SheetLayout.forPreset(preset, DPI);
            for (int index = 0; index < layout.getPageCapacity(); index++) {
                int left = layout.tileLeft(index);
                int top = layout.tileTop(index);
                int right = left + layout.getTileWidthPx();
                int bottom = top + layout.getTileHeightPx();
                assertTrue(preset + " 第 " + index + " 格越过左边",
                        left >= 0);
                assertTrue(preset + " 第 " + index + " 格越过上边",
                        top >= 0);
                assertTrue(preset + " 第 " + index + " 格越过右边",
                        right <= layout.getPageWidthPx());
                assertTrue(preset + " 第 " + index + " 格越过下边",
                        bottom <= layout.getPageHeightPx());
            }
        }
    }

    @Test
    public void tilesDoNotOverlap() {
        SheetLayout layout = SheetLayout.forPreset(SheetLayout.Preset.LARGE, DPI);
        int firstRight = layout.tileLeft(0) + layout.getTileWidthPx();
        assertTrue("同一行相邻格子需留出间距", layout.tileLeft(1) >= firstRight + layout.getGapPx());
    }

    @Test
    public void pageCountMatchesCapacity() {
        SheetLayout layout = SheetLayout.forPreset(SheetLayout.Preset.LARGE, DPI);
        assertEquals(0, layout.pageCount(0));
        assertEquals(1, layout.pageCount(1));
        assertEquals(1, layout.pageCount(layout.getPageCapacity()));
        assertEquals(2, layout.pageCount(layout.getPageCapacity() + 1));
        assertEquals(4, layout.pageCount(62));
    }

    @Test
    public void largeQrActuallyReachesAboutFourCentimeters() {
        SheetLayout layout = SheetLayout.forPreset(SheetLayout.Preset.LARGE, DPI);
        // 典型载荷（约 82 字符）编出来是 37 模块的版本
        float actualMm = layout.actualQrMm(37);
        assertTrue("实际黑块约 4cm，当前 " + actualMm, actualMm >= 38f && actualMm <= 43f);
    }

    @Test
    public void fixedGridKeepsRequestedShape() {
        SheetLayout layout = SheetLayout.forFixedGrid(3, 8, DPI);
        assertEquals(3, layout.getColumns());
        assertEquals(8, layout.getRows());
        assertEquals(24, layout.getPageCapacity());
        assertTrue(layout.getQrSizeMm() > 0);
    }

    @Test
    public void gridIsHorizontallyCentered() {
        SheetLayout layout = SheetLayout.forPreset(SheetLayout.Preset.LARGE, DPI);
        int leftMargin = layout.tileLeft(0);
        int rightMargin = layout.getPageWidthPx()
                - (layout.tileLeft(layout.getColumns() - 1) + layout.getTileWidthPx());
        assertTrue(Math.abs(leftMargin - rightMargin) <= 2);
    }
}
