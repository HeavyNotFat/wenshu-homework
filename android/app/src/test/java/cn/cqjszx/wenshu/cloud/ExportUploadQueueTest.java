package cn.cqjszx.wenshu.cloud;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** 待上传队列的文件格式、去重与容错。 */
public class ExportUploadQueueTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void enqueueAndReadBack() throws Exception {
        File file = new File(folder.newFolder(), "queue.tsv");
        ExportUploadQueue queue = new ExportUploadQueue(file);

        int size = queue.enqueue(ExportRecord.create("content://a/1",
                "文枢-12班-作业.xlsx", 2048L, 3L, 7L, "数学练习册"));
        assertEquals(1, size);

        List<ExportRecord> records = queue.list();
        assertEquals(1, records.size());
        ExportRecord record = records.get(0);
        assertEquals("content://a/1", record.uri);
        assertEquals("文枢-12班-作业.xlsx", record.displayName);
        assertEquals(2048L, record.sizeBytes);
        assertEquals(3L, record.classId);
        assertEquals(7L, record.homeworkId);
        assertEquals("数学练习册", record.title);
    }

    @Test
    public void duplicateUriAndNameIsIgnored() {
        ExportUploadQueue queue = new ExportUploadQueue(
                new File(folder.getRoot(), "dupe.tsv"));
        ExportRecord first = ExportRecord.create("content://a/1", "报表.xlsx", 10L, 1L, 1L, "x");
        queue.enqueue(first);
        queue.enqueue(ExportRecord.create("content://a/1", "报表.xlsx", 10L, 1L, 1L, "x"));
        assertEquals(1, queue.size());
        queue.enqueue(ExportRecord.create("content://a/2", "报表.xlsx", 10L, 1L, 1L, "x"));
        assertEquals(2, queue.size());
    }

    @Test
    public void fieldsWithTabsAndNewlinesSurvive() {
        ExportUploadQueue queue = new ExportUploadQueue(
                new File(folder.getRoot(), "tricky.tsv"));
        queue.enqueue(ExportRecord.create("content://a/3", "带\t制表符.xlsx", 1L, 1L, 1L,
                "标题\n换行"));
        ExportRecord record = queue.list().get(0);
        assertEquals("带\t制表符.xlsx", record.displayName);
        assertEquals("标题\n换行", record.title);
    }

    @Test
    public void clearEmptiesQueue() {
        ExportUploadQueue queue = new ExportUploadQueue(
                new File(folder.getRoot(), "clear.tsv"));
        queue.enqueue(ExportRecord.create("content://a/1", "a.xlsx", 1L, 1L, 1L, "a"));
        queue.clear();
        assertEquals(0, queue.size());
    }

    @Test
    public void removeByRecordIdKeepsOthers() {
        ExportUploadQueue queue = new ExportUploadQueue(
                new File(folder.getRoot(), "remove.tsv"));
        ExportRecord first = ExportRecord.create("content://a/1", "a.xlsx", 1L, 1L, 1L, "a");
        ExportRecord second = ExportRecord.create("content://a/2", "b.xlsx", 1L, 1L, 1L, "b");
        queue.enqueue(first);
        queue.enqueue(second);
        queue.remove(first.id);
        List<ExportRecord> records = queue.list();
        assertEquals(1, records.size());
        assertEquals(second.id, records.get(0).id);
        queue.remove("not-exist");
        assertEquals(1, queue.list().size());
    }

    @Test
    public void corruptedLinesAreSkipped() throws Exception {
        File file = new File(folder.getRoot(), "broken.tsv");
        Files.write(file.toPath(), ("# header\nnot-a-record\n"
                + "id\tcontent://a/9\t%E6%8A%A5%E8%A1%A8.xlsx\t12\t1\t2\t%E4%BD%9C%E4%B8%9A\t100\n")
                .getBytes(StandardCharsets.UTF_8));
        ExportUploadQueue queue = new ExportUploadQueue(file);
        List<ExportRecord> records = queue.list();
        assertEquals(1, records.size());
        assertEquals("content://a/9", records.get(0).uri);
        assertTrue(records.get(0).displayName.endsWith(".xlsx"));
    }

    @Test
    public void missingFileReadsAsEmpty() {
        ExportUploadQueue queue = new ExportUploadQueue(
                new File(folder.getRoot(), "not-created.tsv"));
        assertEquals(0, queue.size());
    }
}
