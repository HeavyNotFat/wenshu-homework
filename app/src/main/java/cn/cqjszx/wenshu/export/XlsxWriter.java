package cn.cqjszx.wenshu.export;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 最小可用的 xlsx 写入器：直接生成 SpreadsheetML 包，不依赖 Apache POI。
 *
 * <p>只覆盖报表需要的子集：多工作表、加粗/表头样式、列宽、冻结首行、自动筛选。
 * 文本一律走 inlineStr，避免共享字符串表，也让「01」这类学号保持原样。
 */
public final class XlsxWriter {

    /** 单元格样式。 */
    public enum Style {
        /** 正文。 */
        NORMAL(0),
        /** 加粗标签。 */
        BOLD(1),
        /** 表头：加粗 + 浅蓝底 + 下边框。 */
        HEADER(2),
        /** 已交状态：绿色加粗居中。 */
        STATUS_OK(3),
        /** 未交状态：红色加粗居中。 */
        STATUS_BAD(4),
        /** 分区抬头：大号加粗 + 浅黄底，横跨整行。 */
        TITLE(5),
        /** 补交状态：琥珀色加粗居中。 */
        STATUS_LATE(6),
        STATUS_LEAVE(7);

        final int index;

        Style(int index) {
            this.index = index;
        }
    }

    public static final class Cell {
        public final String text;
        public final Style style;

        public Cell(String text, Style style) {
            this.text = text == null ? "" : text;
            this.style = style == null ? Style.NORMAL : style;
        }

        public static Cell of(String text) {
            return new Cell(text, Style.NORMAL);
        }

        public static Cell bold(String text) {
            return new Cell(text, Style.BOLD);
        }

        public static Cell header(String text) {
            return new Cell(text, Style.HEADER);
        }
    }

    public static final class Sheet {
        private final String name;
        private final List<List<Cell>> rows = new ArrayList<>();
        private final List<Integer> columnWidths = new ArrayList<>();
        /** 合并区：{行下标, 起始列, 结束列}。 */
        private final List<int[]> merges = new ArrayList<>();
        private boolean freezeHeader;
        private boolean autoFilter;

        public Sheet(String name) {
            this.name = sanitizeName(name);
        }

        public Sheet row(Cell... cells) {
            List<Cell> row = new ArrayList<>(cells.length);
            for (Cell cell : cells) {
                row.add(cell == null ? Cell.of("") : cell);
            }
            rows.add(row);
            return this;
        }

        public Sheet row(List<Cell> cells) {
            rows.add(new ArrayList<>(cells));
            return this;
        }

        /**
         * 写一行独占抬头并横向合并到整张表的宽度。
         *
         * :param text: 抬头文字
         * :param span: 合并的列数，不足 2 时不合并
         */
        public Sheet title(String text, int span) {
            rows.add(new ArrayList<>(java.util.Collections.singletonList(
                    new Cell(text, Style.TITLE))));
            if (span > 1) {
                merges.add(new int[]{rows.size() - 1, 0, span - 1});
            }
            return this;
        }

        /** 列宽（以字符为单位），不足的列使用默认值。 */
        public Sheet widths(int... widths) {
            columnWidths.clear();
            if (widths != null) {
                for (int width : widths) {
                    columnWidths.add(width);
                }
            }
            return this;
        }

        public Sheet freezeHeader() {
            this.freezeHeader = true;
            return this;
        }

        public Sheet autoFilter() {
            this.autoFilter = true;
            return this;
        }

        public String getName() {
            return name;
        }

        public int rowCount() {
            return rows.size();
        }

        public int columnCount() {
            int count = 0;
            for (List<Cell> row : rows) {
                count = Math.max(count, row.size());
            }
            for (int[] merge : merges) {
                count = Math.max(count, merge[2] + 1);
            }
            return count;
        }
    }

    private XlsxWriter() {
    }

    public static void write(OutputStream outputStream, List<Sheet> sheets) throws IOException {
        if (sheets == null || sheets.isEmpty()) {
            throw new IllegalArgumentException("至少需要一个工作表");
        }
        ZipOutputStream zip = new ZipOutputStream(outputStream, StandardCharsets.UTF_8);
        zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
        zip.write(contentTypes(sheets).getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();

        zip.putNextEntry(new ZipEntry("_rels/.rels"));
        zip.write(packageRels().getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();

        zip.putNextEntry(new ZipEntry("xl/workbook.xml"));
        zip.write(workbook(sheets).getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();

        zip.putNextEntry(new ZipEntry("xl/_rels/workbook.xml.rels"));
        zip.write(workbookRels(sheets).getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();

        zip.putNextEntry(new ZipEntry("xl/styles.xml"));
        zip.write(STYLES.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();

        for (int i = 0; i < sheets.size(); i++) {
            zip.putNextEntry(new ZipEntry("xl/worksheets/sheet" + (i + 1) + ".xml"));
            zip.write(worksheet(sheets.get(i)).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        zip.finish();
        zip.flush();
    }

    private static String contentTypes(List<Sheet> sheets) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        sb.append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">");
        sb.append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>");
        sb.append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>");
        sb.append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>");
        sb.append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
        for (int i = 0; i < sheets.size(); i++) {
            sb.append("<Override PartName=\"/xl/worksheets/sheet").append(i + 1)
                    .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
        }
        sb.append("</Types>");
        return sb.toString();
    }

    private static String packageRels() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "</Relationships>";
    }

    private static String workbook(List<Sheet> sheets) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        sb.append("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" ");
        sb.append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">");
        sb.append("<bookViews><workbookView activeTab=\"0\"/></bookViews><sheets>");
        for (int i = 0; i < sheets.size(); i++) {
            sb.append("<sheet name=\"").append(escapeAttribute(sheets.get(i).name))
                    .append("\" sheetId=\"").append(i + 1)
                    .append("\" r:id=\"rId").append(i + 1).append("\"/>");
        }
        sb.append("</sheets></workbook>");
        return sb.toString();
    }

    private static String workbookRels(List<Sheet> sheets) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        sb.append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
        for (int i = 0; i < sheets.size(); i++) {
            sb.append("<Relationship Id=\"rId").append(i + 1)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
                    .append(i + 1).append(".xml\"/>");
        }
        sb.append("<Relationship Id=\"rId").append(sheets.size() + 1)
                .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
        sb.append("</Relationships>");
        return sb.toString();
    }

    private static String worksheet(Sheet sheet) {
        int rowCount = Math.max(1, sheet.rowCount());
        int columnCount = Math.max(1, sheet.columnCount());
        String dimension = "A1:" + columnLetter(columnCount - 1) + rowCount;

        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
        sb.append("<dimension ref=\"").append(dimension).append("\"/>");
        sb.append("<sheetViews><sheetView tabSelected=\"1\" workbookViewId=\"0\">");
        if (sheet.freezeHeader) {
            sb.append("<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>");
            sb.append("<selection pane=\"bottomLeft\" activeCell=\"A2\" sqref=\"A2\"/>");
        }
        sb.append("</sheetView></sheetViews>");
        sb.append("<sheetFormatPr defaultRowHeight=\"16\"/>");

        if (!sheet.columnWidths.isEmpty()) {
            sb.append("<cols>");
            for (int i = 0; i < sheet.columnWidths.size(); i++) {
                sb.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1)
                        .append("\" width=\"").append(sheet.columnWidths.get(i))
                        .append("\" customWidth=\"1\"/>");
            }
            sb.append("</cols>");
        }

        sb.append("<sheetData>");
        for (int r = 0; r < sheet.rows.size(); r++) {
            List<Cell> row = sheet.rows.get(r);
            boolean headerRow = r == 0 && isHeaderRow(row);
            sb.append("<row r=\"").append(r + 1).append('"');
            if (hasStyle(row, Style.TITLE)) {
                sb.append(" ht=\"26\" customHeight=\"1\"");
            } else if (headerRow) {
                sb.append(" ht=\"22\" customHeight=\"1\"");
            }
            sb.append('>');
            for (int c = 0; c < row.size(); c++) {
                Cell cell = row.get(c);
                String ref = columnLetter(c) + (r + 1);
                if (cell.text.isEmpty()) {
                    sb.append("<c r=\"").append(ref).append("\"/>");
                    continue;
                }
                sb.append("<c r=\"").append(ref).append("\" t=\"inlineStr\" s=\"")
                        .append(cell.style.index).append("\">");
                sb.append("<is><t xml:space=\"preserve\">").append(escapeText(cell.text))
                        .append("</t></is></c>");
            }
            sb.append("</row>");
        }
        sb.append("</sheetData>");

        if (!sheet.merges.isEmpty()) {
            sb.append("<mergeCells count=\"").append(sheet.merges.size()).append("\">");
            for (int[] merge : sheet.merges) {
                sb.append("<mergeCell ref=\"").append(columnLetter(merge[1]))
                        .append(merge[0] + 1).append(':').append(columnLetter(merge[2]))
                        .append(merge[0] + 1).append("\"/>");
            }
            sb.append("</mergeCells>");
        }

        if (sheet.autoFilter && rowCount > 1) {
            sb.append("<autoFilter ref=\"A1:").append(columnLetter(columnCount - 1))
                    .append(rowCount).append("\"/>");
        }
        sb.append("</worksheet>");
        return sb.toString();
    }

    private static boolean isHeaderRow(List<Cell> row) {
        return hasStyle(row, Style.HEADER);
    }

    private static boolean hasStyle(List<Cell> row, Style style) {
        for (Cell cell : row) {
            if (cell.style == style) {
                return true;
            }
        }
        return false;
    }

    private static String columnLetter(int index) {
        StringBuilder sb = new StringBuilder();
        int value = index + 1;
        while (value > 0) {
            int remainder = (value - 1) % 26;
            sb.insert(0, (char) ('A' + remainder));
            value = (value - 1) / 26;
        }
        return sb.toString();
    }

    private static String escapeText(String text) {
        StringBuilder sb = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&':
                    sb.append("&amp;");
                    break;
                case '<':
                    sb.append("&lt;");
                    break;
                case '>':
                    sb.append("&gt;");
                    break;
                default:
                    if (c >= 0x20 || c == '\t' || c == '\n' || c == '\r') {
                        sb.append(c);
                    }
                    break;
            }
        }
        return sb.toString();
    }

    private static String escapeAttribute(String text) {
        return escapeText(text).replace("\"", "&quot;");
    }

    private static String sanitizeName(String name) {
        String cleaned = name == null ? "" : name.replaceAll("[\\\\/:*?\\[\\]]", "_");
        cleaned = cleaned.trim();
        if (cleaned.isEmpty()) {
            cleaned = "Sheet";
        }
        return cleaned.length() > 31 ? cleaned.substring(0, 31) : cleaned;
    }

    private static final String STYLES =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                    + "<fonts count=\"7\">"
                    + "<font><sz val=\"11\"/><name val=\"等线\"/></font>"
                    + "<font><b/><sz val=\"11\"/><name val=\"等线\"/></font>"
                    + "<font><b/><sz val=\"12\"/><color rgb=\"FF1B7F3B\"/><name val=\"等线\"/></font>"
                    + "<font><b/><sz val=\"12\"/><color rgb=\"FFC62828\"/><name val=\"等线\"/></font>"
                    + "<font><b/><sz val=\"14\"/><color rgb=\"FF1F3A5F\"/><name val=\"等线\"/></font>"
                    + "<font><b/><sz val=\"12\"/><color rgb=\"FFB26A00\"/><name val=\"等线\"/></font>"
                    + "<font><b/><sz val=\"12\"/><color rgb=\"FF1F6FEB\"/><name val=\"等线\"/></font>"
                    + "</fonts>"
                    + "<fills count=\"4\">"
                    + "<fill><patternFill patternType=\"none\"/></fill>"
                    + "<fill><patternFill patternType=\"gray125\"/></fill>"
                    + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFEAF2FF\"/><bgColor indexed=\"64\"/></patternFill></fill>"
                    + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFFFF6E0\"/><bgColor indexed=\"64\"/></patternFill></fill>"
                    + "</fills>"
                    + "<borders count=\"2\">"
                    + "<border><left/><right/><top/><bottom/><diagonal/></border>"
                    + "<border><left/><right/><top/><bottom style=\"thin\"><color rgb=\"FFBFD4F5\"/></bottom><diagonal/></border>"
                    + "</borders>"
                    + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                    + "<cellXfs count=\"8\">"
                    + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
                    + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>"
                    + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"center\"/></xf>"
                    + "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
                    + "<xf numFmtId=\"0\" fontId=\"3\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
                    + "<xf numFmtId=\"0\" fontId=\"4\" fillId=\"3\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"center\"/></xf>"
                    + "<xf numFmtId=\"0\" fontId=\"5\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
                    + "<xf numFmtId=\"0\" fontId=\"6\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
                    + "</cellXfs>"
                    + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                    + "</styleSheet>";
}
