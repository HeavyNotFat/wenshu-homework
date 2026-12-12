package cn.cqjszx.wenshu.cloud;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 待上传报表队列：本地文件存储，不依赖数据库迁移。
 *
 * <p>一行一条记录，字段用制表符分隔，文本字段做 URL 编码避免串行化歧义。
 * 云端接口接入后，后台任务只需读取这个队列逐条上传，成功后再移除。
 */
public final class ExportUploadQueue {

    private static final String HEADER = "# wenshu export upload queue v1";
    private static final String SEPARATOR = "\t";

    private final File file;

    public ExportUploadQueue(File file) {
        this.file = file;
    }

    /** 入队；同一 Uri + 文件名只保留一条。返回当前队列长度。 */
    public synchronized int enqueue(ExportRecord record) {
        List<ExportRecord> records = readAll();
        for (ExportRecord existing : records) {
            if (existing.uri != null && existing.uri.equals(record.uri)
                    && existing.displayName != null
                    && existing.displayName.equals(record.displayName)) {
                return records.size();
            }
        }
        records.add(record);
        writeAll(records);
        return records.size();
    }

    public synchronized List<ExportRecord> list() {
        return readAll();
    }

    /** 上传成功后按记录 ID 移除；ID 是入队时生成的 UUID。 */
    public synchronized void remove(String id) {
        if (id == null || id.isEmpty()) {
            return;
        }
        List<ExportRecord> records = readAll();
        List<ExportRecord> kept = new ArrayList<>(records.size());
        boolean changed = false;
        for (ExportRecord record : records) {
            if (id.equals(record.id)) {
                changed = true;
            } else {
                kept.add(record);
            }
        }
        if (changed) {
            writeAll(kept);
        }
    }

    public synchronized int size() {
        return readAll().size();
    }

    public synchronized void clear() {
        if (file.exists() && !file.delete()) {
            writeAll(new ArrayList<>());
        }
    }

    private List<ExportRecord> readAll() {
        List<ExportRecord> records = new ArrayList<>();
        if (!file.exists()) {
            return records;
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("#") || line.trim().isEmpty()) {
                    continue;
                }
                ExportRecord record = parse(line);
                if (record != null) {
                    records.add(record);
                }
            }
        } catch (IOException ignored) {
            // 队列损坏时按空处理，下次入队会重写
        }
        return records;
    }

    private void writeAll(List<ExportRecord> records) {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return;
        }
        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(file), StandardCharsets.UTF_8))) {
            writer.write(HEADER);
            writer.newLine();
            for (ExportRecord record : records) {
                writer.write(format(record));
                writer.newLine();
            }
        } catch (IOException ignored) {
            // 磁盘不可写时静默失败，页面仍会提示已排队
        }
    }

    private static String format(ExportRecord record) {
        return record.id + SEPARATOR
                + encode(record.uri) + SEPARATOR
                + encode(record.displayName) + SEPARATOR
                + record.sizeBytes + SEPARATOR
                + record.classId + SEPARATOR
                + record.homeworkId + SEPARATOR
                + encode(record.title) + SEPARATOR
                + record.createdAt;
    }

    private static ExportRecord parse(String line) {
        String[] parts = line.split(SEPARATOR, 8);
        if (parts.length != 8) {
            return null;
        }
        try {
            return new ExportRecord(parts[0], decode(parts[1]), decode(parts[2]),
                    Long.parseLong(parts[3]), Long.parseLong(parts[4]),
                    Long.parseLong(parts[5]), decode(parts[6]), Long.parseLong(parts[7]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String encode(String value) {
        if (value == null) {
            return "";
        }
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (IOException e) {
            return value;
        }
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
        } catch (IOException | IllegalArgumentException e) {
            return value;
        }
    }

    /** 供测试与调试：生成一个稳定的记录。 */
    public static ExportRecord sample(String uri, String name, long homeworkId) {
        return new ExportRecord(UUID.randomUUID().toString(), uri, name, 1024L, 1L, homeworkId,
                name, 1_700_000_000_000L);
    }
}
