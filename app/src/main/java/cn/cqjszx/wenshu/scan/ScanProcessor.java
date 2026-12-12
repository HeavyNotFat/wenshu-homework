package cn.cqjszx.wenshu.scan;

import cn.cqjszx.wenshu.crypto.InvalidQrException;
import cn.cqjszx.wenshu.crypto.QrCrypto;
import cn.cqjszx.wenshu.crypto.QrPayload;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.repo.AppRepository;

/**
 * 把「二维码原文」翻译成业务事件：解密、找学生、落库、去重。
 *
 * <p>全部工作在仓库的串行 IO 线程里完成（解密加数据库查询通常在 5ms 内），
 * 结果回投主线程，UI 只负责表现。
 */
public final class ScanProcessor {

    public interface Listener {
        /** 首次记录成功。 */
        void onRecorded(Student student);

        /** 本次作业已经记录过该学生。 */
        void onAlreadyRecorded(Student student);

        /** 解密成功但班级里没有这个学号。 */
        void onUnknownStudent(String studentNo);

        /** 非本系统生成的二维码 / 内容被篡改。 */
        void onInvalidQr(InvalidQrException error);

        /** 有效载荷在去重窗口内重复出现，静默忽略。 */
        void onIgnored();
    }

    private final QrCrypto qrCrypto;
    private final AppRepository repository;
    private final long homeworkId;
    private final long classId;
    private final ScanDedupCache payloadCache = ScanDedupCache.defaults();

    public ScanProcessor(QrCrypto qrCrypto, AppRepository repository, long homeworkId,
                         long classId) {
        this.qrCrypto = qrCrypto;
        this.repository = repository;
        this.homeworkId = homeworkId;
        this.classId = classId;
    }

    public void handle(String rawValue, Listener listener) {
        String normalized = QrCrypto.normalize(rawValue);
        if (normalized.isEmpty() || !payloadCache.accept(normalized)) {
            listener.onIgnored();
            return;
        }
        repository.run(() -> {
            QrPayload payload;
            try {
                payload = qrCrypto.decrypt(normalized);
            } catch (InvalidQrException e) {
                repository.executors().main(() -> listener.onInvalidQr(e));
                return;
            }
            Student student = repository.db().studentDao()
                    .findByNo(classId, payload.getStudentNo());
            if (student == null) {
                repository.executors().main(
                        () -> listener.onUnknownStudent(payload.getStudentNo()));
                return;
            }
            boolean created = repository.markSubmittedBlocking(homeworkId, student.id, normalized);
            repository.executors().main(() -> {
                if (created) {
                    listener.onRecorded(student);
                } else {
                    listener.onAlreadyRecorded(student);
                }
            });
        });
    }

    /** 页面退出时清空去重窗口，避免下次进入仍被旧记录挡住。 */
    public void reset() {
        payloadCache.clear();
    }
}
