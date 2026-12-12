package cn.cqjszx.wenshu.data.xlsx;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * 轻量 xlsx 读取器：直接解析 SpreadsheetML（zip + XML）。
 *
 * <p>为什么不用 Apache POI：POI 的 XSSF 依赖 XmlBeans 与 StAX（{@code javax.xml.stream}），
 * ART 并不提供该包，运行期必然 {@code NoClassDefFoundError}；即便改用 android 移植版也会让
 * APK 增加十几 MB。而班主任名单元数据只有一两个工作表和少量列，这里用 JDK/Android 都自带的
 * DOM 解析即可，首次导入耗时在几十毫秒量级。
 *
 * <p>为防 XXE，解析时禁用了 DTD 与外部实体；读取大小也做了上限保护。
 */
public final class XlsxReader {

    private static final int MAX_FILE_BYTES = 32 * 1024 * 1024;
    private static final long MAX_ENTRY_BYTES = 64L * 1024 * 1024;
    private static final Pattern INTEGER_LIKE = Pattern.compile("^-?\\d+\\.0+$");

    private XlsxReader() {
    }

    /** 一个工作簿：表名有序，内容按需解析。 */
    public static final class Workbook {
        private final List<String> names = new ArrayList<>();
        private final Map<String, byte[]> sheets = new LinkedHashMap<>();
        private final List<String> sharedStrings = new ArrayList<>();

        public List<String> getSheetNames() {
            return new ArrayList<>(names);
        }

        public List<List<String>> readSheet(int index) throws IOException {
            if (index < 0 || index >= names.size()) {
                throw new IOException("工作表序号越界：" + index);
            }
            byte[] xml = sheets.get(names.get(index));
            if (xml == null) {
                throw new IOException("缺少工作表数据：" + names.get(index));
            }
            return parseSheet(xml, sharedStrings);
        }
    }

    public static Workbook read(InputStream inputStream) throws IOException {
        byte[] zipBytes = readAll(inputStream, MAX_FILE_BYTES);
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            long total = 0;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (!isInteresting(name)) {
                    continue;
                }
                byte[] data = readAll(zip, MAX_ENTRY_BYTES);
                total += data.length;
                if (total > MAX_ENTRY_BYTES) {
                    throw new IOException("xlsx 解压后过大");
                }
                entries.put(name, data);
            }
        }
        byte[] workbookXml = entries.get("xl/workbook.xml");
        if (workbookXml == null) {
            throw new IOException("不是有效的 xlsx 文件（缺少 workbook.xml）");
        }

        Workbook workbook = new Workbook();
        byte[] sharedXml = entries.get("xl/sharedStrings.xml");
        if (sharedXml != null) {
            workbook.sharedStrings.addAll(parseSharedStrings(sharedXml));
        }
        parseWorkbookNames(workbookXml, workbook, entries);
        if (workbook.names.isEmpty()) {
            throw new IOException("xlsx 中没有工作表");
        }
        return workbook;
    }

    private static boolean isInteresting(String name) {
        return "xl/workbook.xml".equals(name)
                || "xl/sharedStrings.xml".equals(name)
                || (name.startsWith("xl/worksheets/") && name.endsWith(".xml"));
    }

    private static void parseWorkbookNames(byte[] xml, Workbook workbook,
                                           Map<String, byte[]> entries) throws IOException {
        Document document = parseXml(xml);
        NodeList sheetNodes = document.getElementsByTagName("sheet");
        // workbook.xml 里的顺序就是用户看到的标签顺序，与 sheetN.xml 的编号一致
        for (int i = 0; i < sheetNodes.getLength(); i++) {
            Element element = (Element) sheetNodes.item(i);
            String name = element.getAttribute("name");
            if (name == null || name.isEmpty()) {
                name = "Sheet" + (i + 1);
            }
            byte[] data = entries.get("xl/worksheets/sheet" + (i + 1) + ".xml");
            if (data == null) {
                continue;
            }
            workbook.names.add(name);
            workbook.sheets.put(name, data);
        }
    }

    private static List<String> parseSharedStrings(byte[] xml) throws IOException {
        List<String> result = new ArrayList<>();
        Document document = parseXml(xml);
        NodeList items = document.getElementsByTagName("si");
        for (int i = 0; i < items.getLength(); i++) {
            result.add(textOf((Element) items.item(i)));
        }
        return result;
    }

    /** 富文本 {@code <si><r><t>a</t></r><r><t>b</t></r></si>} 需要把片段拼起来。 */
    private static String textOf(Element parent) {
        StringBuilder sb = new StringBuilder();
        NodeList texts = parent.getElementsByTagName("t");
        for (int i = 0; i < texts.getLength(); i++) {
            Node node = texts.item(i);
            sb.append(node.getTextContent());
        }
        return sb.toString();
    }

    private static List<List<String>> parseSheet(byte[] xml, List<String> sharedStrings)
            throws IOException {
        List<List<String>> rows = new ArrayList<>();
        Document document = parseXml(xml);
        NodeList rowNodes = document.getElementsByTagName("row");
        for (int i = 0; i < rowNodes.getLength(); i++) {
            Element rowElement = (Element) rowNodes.item(i);
            List<String> cells = new ArrayList<>();
            NodeList children = rowElement.getChildNodes();
            for (int j = 0; j < children.getLength(); j++) {
                Node node = children.item(j);
                if (!(node instanceof Element) || !"c".equals(node.getNodeName())) {
                    continue;
                }
                Element cell = (Element) node;
                int column = columnIndex(cell.getAttribute("r"));
                while (cells.size() <= column) {
                    cells.add("");
                }
                cells.set(column, cellValue(cell, sharedStrings));
            }
            rows.add(cells);
        }
        return rows;
    }

    private static String cellValue(Element cell, List<String> sharedStrings) {
        String type = cell.getAttribute("t");
        if ("inlineStr".equals(type)) {
            NodeList inline = cell.getElementsByTagName("is");
            if (inline.getLength() > 0) {
                return textOf((Element) inline.item(0));
            }
            return "";
        }
        NodeList values = cell.getElementsByTagName("v");
        if (values.getLength() == 0) {
            return "";
        }
        String raw = values.item(0).getTextContent();
        if (raw == null) {
            return "";
        }
        raw = raw.trim();
        if ("s".equals(type)) {
            try {
                int index = Integer.parseInt(raw);
                return index >= 0 && index < sharedStrings.size() ? sharedStrings.get(index) : "";
            } catch (NumberFormatException e) {
                return "";
            }
        }
        if ("b".equals(type)) {
            return "1".equals(raw) ? "TRUE" : "FALSE";
        }
        return normalizeNumber(raw);
    }

    /** Excel 把整数存成 "1.0" 的情况很常见，导入学号时要去掉无意义的小数。 */
    private static String normalizeNumber(String raw) {
        if (INTEGER_LIKE.matcher(raw).matches()) {
            return raw.substring(0, raw.indexOf('.'));
        }
        return raw;
    }

    private static int columnIndex(String reference) {
        if (reference == null || reference.isEmpty()) {
            return 0;
        }
        int index = 0;
        int i = 0;
        while (i < reference.length()) {
            char c = reference.charAt(i);
            if (c < 'A' || c > 'Z') {
                break;
            }
            index = index * 26 + (c - 'A' + 1);
            i++;
        }
        return Math.max(0, index - 1);
    }

    private static Document parseXml(byte[] xml) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            // Android 的 DocumentBuilderFactoryImpl 只支持部分特性，逐个尝试设置，
            // 不支持时忽略（ART 的解析器本身不解析外部实体）
            setFeatureQuietly(factory, "http://apache.org/xml/features/disallow-doctype-decl",
                    true);
            setFeatureQuietly(factory, "http://xml.org/sax/features/external-general-entities",
                    false);
            setFeatureQuietly(factory, "http://xml.org/sax/features/external-parameter-entities",
                    false);
            setFeatureQuietly(factory,
                    "http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            try {
                factory.setExpandEntityReferences(false);
            } catch (RuntimeException ignored) {
                // 部分实现不支持该开关
            }
            factory.setNamespaceAware(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            return builder.parse(new ByteArrayInputStream(xml));
        } catch (Exception e) {
            throw new IOException("解析 xlsx 内部 XML 失败：" + e.getMessage(), e);
        }
    }

    private static void setFeatureQuietly(DocumentBuilderFactory factory, String feature,
                                          boolean value) {
        try {
            factory.setFeature(feature, value);
        } catch (Exception ignored) {
            // 该实现不支持这个特性，保持默认行为
        }
    }

    private static byte[] readAll(InputStream inputStream, long limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        long total = 0;
        int read;
        while ((read = inputStream.read(buffer)) != -1) {
            total += read;
            if (total > limit) {
                throw new IOException("文件过大，已停止读取");
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    static String decodeUtf8(byte[] data) {
        return new String(data, StandardCharsets.UTF_8);
    }
}
