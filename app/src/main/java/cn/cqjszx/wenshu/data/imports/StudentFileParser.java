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

    private static final String[] NO_ALIASES = {"学号", "编号", "考号", "学籍号", "no", "id"};
    private static final String[] NAME_ALIASES = {"姓名", "名字", "学生姓名", "name"};

    private StudentFileParser() {
    }

    public static Result parse(InputStream inputStream, String displayName) throws IOException {
        String lower = displayName == null ? "" : displayName.toLowerCase();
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
        List<String> header = rows.get(0);
        int noIndex = findColumn(header, NO_ALIASES);
        int nameIndex = findColumn(header, NAME_ALIASES);
        String note;
        if (noIndex < 0 || nameIndex < 0) {
            if (header.size() < 2) {
                throw new IOException("未找到「学号」「姓名」列");
            }
            noIndex = 0;
            nameIndex = 1;
            note = "未识别到表头，按前两列（学号, 姓名）解析";
        } else {
            note = "按表头识别列";
        }

        List<ImportRow> result = new ArrayList<>();
        for (int i = 1; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            String studentNo = cell(row, noIndex);
            String name = cell(row, nameIndex);
            if (studentNo.isEmpty() && name.isEmpty()) {
                continue;
            }
            result.add(new ImportRow(clean(studentNo), clean(name)));
        }
        if (result.isEmpty()) {
            throw new IOException("「" + sheetName + "」没有数据行");
        }
        return new Result(result, source + " · " + note, sheetName);
    }

    private static int findColumn(List<String> header, String[] aliases) {
        for (int i = 0; i < header.size(); i++) {
            String cell = header.get(i).trim().toLowerCase();
            if (cell.isEmpty()) {
                continue;
            }
            for (String alias : aliases) {
                if (cell.equals(alias) || cell.contains(alias)) {
                    return i;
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
