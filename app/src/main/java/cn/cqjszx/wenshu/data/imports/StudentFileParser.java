package cn.cqjszx.wenshu.data.imports;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.data.xlsx.XlsxReader;

/**
 * 学生名单解析入口：按文件后缀分派到 xlsx 或 csv，并识别「学号」「姓名」列。
 *
 * <p>表头识别规则对真实表格做了容错：常见别名（编号/考号、名字/学生姓名）都接受，
 * 识别不到时退回前两列，避免因为多一行标题就整份导入失败。
 */
public final class StudentFileParser {

    public static final class Result {
        public final List<ImportRow> rows;
        public final String headerNote;
        public final String sheetName;

        Result(List<ImportRow> rows, String headerNote, String sheetName) {
            this.rows = rows;
            this.headerNote = headerNote;
            this.sheetName = sheetName;
        }
    }

    private static final String[] NO_ALIASES = {"学号", "编号", "序号", "考号", "学籍号", "no", "id"};
    private static final String[] NAME_ALIASES = {"姓名", "名字", "学生姓名", "name"};
    private static final String[] HEADER_WORDS = {"序号", "学号", "姓名", "名字", "学生姓名",
            "编号", "考号", "学籍号", "班级", "名单", "学生信息", "统计"};

    private StudentFileParser() {
    }

    public static Result parse(InputStream inputStream, String displayName) throws IOException {
        String lower = displayName == null ? ""
                : displayName.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".csv") || lower.endsWith(".txt")) {
            List<List<String>> rows = parseCsv(inputStream);
            return convert(rows, "CSV 文件", "");
        }
        byte[] bytes = readAll(inputStream);
        if (isCsvContent(bytes)) {
            return convert(parseCsv(new java.io.ByteArrayInputStream(bytes)), "CSV 内容", "");
        }
        XlsxReader.Workbook workbook = XlsxReader.read(new java.io.ByteArrayInputStream(bytes));
        IOException lastError = null;
        for (int i = 0; i < workbook.getSheetNames().size(); i++) {
            String sheetName = workbook.getSheetNames().get(i);
            try {
                List<List<String>> rows = workbook.readSheet(i);
                Result result = convert(rows, "xlsx", sheetName);
                if (!result.rows.isEmpty()) {
                    return result;
                }
            } catch (IOException e) {
                lastError = e;
            }
        }
        if (lastError != null) {
            throw lastError;
        }
        throw new IOException("所有工作表都没有可导入的数据");
    }

    private static Result convert(List<List<String>> rows, String source, String sheetName)
            throws IOException {
        if (rows.isEmpty()) {
            throw new IOException("表格为空");
        }
        boolean hasTwoColumns = false;
        for (List<String> row : rows) {
            if (row.size() >= 2) {
                hasTwoColumns = true;
                break;
            }
        }
        if (!hasTwoColumns) {
            throw new IOException("未找到「学号」「姓名」列");
        }
        int noIndex = -1;
        int nameIndex = -1;
        int headerIndex = -1;
        int scanLimit = Math.min(rows.size(), 10);
        for (int i = 0; i < scanLimit; i++) {
            List<String> row = rows.get(i);
            int no = findColumn(row, NO_ALIASES);
            int name = findColumn(row, NAME_ALIASES);
            if (no >= 0 && name >= 0) {
                noIndex = no;
                nameIndex = name;
                headerIndex = i;
                break;
            }
        }
        String note;
        int dataStart;
        if (headerIndex >= 0) {
            note = "按表头识别列";
            dataStart = headerIndex + 1;
        } else {
            noIndex = 0;
            nameIndex = 1;
            note = "未识别到表头，按前两列（学号, 姓名）解析";
            dataStart = firstDataRow(rows);
        }

        List<ImportRow> result = new ArrayList<>();
        for (int i = dataStart; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            String studentNo = cell(row, noIndex);
            String name = cell(row, nameIndex);
            if (studentNo.isEmpty() && name.isEmpty()) {
                continue;
            }
            if (looksLikeHeader(studentNo) || looksLikeHeader(name)) {
                continue;
            }
            result.add(new ImportRow(clean(studentNo), clean(name)));
        }
        if (result.isEmpty()) {
            throw new IOException("「" + sheetName + "」没有数据行");
        }
        return new Result(result, source + " · " + note, sheetName);
    }

    private static int firstDataRow(List<List<String>> rows) {
        for (int i = 0; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            String studentNo = cell(row, 0);
            String name = cell(row, 1);
            if (studentNo.isEmpty() || name.isEmpty()) {
                continue;
            }
            if (looksLikeHeader(studentNo) || looksLikeHeader(name)) {
                continue;
            }
            if (!studentNo.matches(".*\\d.*") || name.matches(".*\\d.*")) {
                continue;
            }
            return i;
        }
        return 0;
    }

    private static boolean looksLikeHeader(String value) {
        if (value == null) {
            return false;
        }
        String text = value.trim().toLowerCase(java.util.Locale.ROOT);
        if (text.isEmpty()) {
            return false;
        }
        for (String word : HEADER_WORDS) {
            if (text.equals(word) || text.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private static int findColumn(List<String> header, String[] aliases) {
        for (int pass = 0; pass < 2; pass++) {
            for (String alias : aliases) {
                for (int i = 0; i < header.size(); i++) {
                    String cell = header.get(i).trim().toLowerCase(java.util.Locale.ROOT);
                    if (cell.isEmpty()) {
                        continue;
                    }
                    if (pass == 0 ? cell.equals(alias) : cell.contains(alias)) {
                        return i;
                    }
                }
            }
        }
        return -1;
    }

    private static String cell(List<String> row, int index) {
        if (index < 0 || index >= row.size()) {
            return "";
        }
        String value = row.get(index);
        return value == null ? "" : value.trim();
    }

    /** 去掉表格里常见的不可见字符与首尾空白。 */
    private static String clean(String value) {
        return value.replace('\u00A0', ' ').replace("\uFEFF", "").trim();
    }

    private static List<List<String>> parseCsv(InputStream inputStream) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(inputStream, StandardCharsets.UTF_8));
        boolean first = true;
        String line;
        while ((line = reader.readLine()) != null) {
            if (first) {
                if (line.startsWith("\uFEFF")) {
                    line = line.substring(1);
                }
                first = false;
            }
            if (line.trim().isEmpty()) {
                continue;
            }
            rows.add(splitCsvLine(line));
        }
        return rows;
    }

    private static List<String> splitCsvLine(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if ((c == ',' || c == '\t' || c == ';') && !quoted) {
                cells.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        cells.add(current.toString());
        return cells;
    }

    private static boolean isCsvContent(byte[] bytes) {
        // xlsx 是 zip，前四字节固定为 PK\x03\x04；其余按文本 CSV 处理
        return !(bytes.length >= 4 && bytes[0] == 'P' && bytes[1] == 'K'
                && bytes[2] == 3 && bytes[3] == 4);
    }

    private static byte[] readAll(InputStream inputStream) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = inputStream.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }
}
