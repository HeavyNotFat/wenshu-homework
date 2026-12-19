package cn.cqjszx.wenshu.scan;

import cn.cqjszx.wenshu.crypto.ClassQrCode;
import cn.cqjszx.wenshu.crypto.InvalidQrException;
import cn.cqjszx.wenshu.crypto.QrCrypto;
import cn.cqjszx.wenshu.crypto.QrPayload;
import cn.cqjszx.wenshu.data.entity.SchoolClass;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.repo.AppRepository;

/**
 * 把「二维码原文」翻译成业务事件：解密、校验班级、找学生、落库、去重。
 *
 * <p>新版二维码带班级标识，扫到别的班的码不会落到当前班的库里，而是回调
 * {@link Listener#onOtherClass(String, String)} 让界面提示；旧版二维码没有班级标识，
 * 先按学号查当前班，查不到再跨班找，尽量识别出串班。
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

        /** 扫到其他班级的二维码；className 为空表示无法确定是哪个班。 */
        void onOtherClass(String className, String studentNo);

        /** 有效载荷在去重窗口内重复出现，静默忽略。 */
        void onIgnored();
    }

    private final QrCrypto qrCrypto;
    private final AppRepository repository;
    private final long homeworkId;
    private final long classId;
    private final ScanDedupCache payloadCache = ScanDedupCache.defaults();
    private final ScanDedupCache otherClassCache = new ScanDedupCache(30_000L, 256);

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
            String studentNo = payload.getStudentNo();
            String classCode = payload.getClassCode();
            SchoolClass currentClass = repository.loadClassBlocking(classId);
            if (classCode != null) {
                if (currentClass == null || !ClassQrCode.matches(classCode, currentClass)) {
                    AppRepository.OtherClassHit hit =
                            repository.findOtherClassByCodeBlocking(classCode, classId,
                                    studentNo);
                    notifyOtherClass(listener, normalized,
                            hit == null || hit.schoolClass == null
                                    ? null : hit.schoolClass.name, studentNo);
                    return;
                }
            }
            Student student = repository.findStudentBlocking(classId, studentNo);
            if (student == null) {
                if (classCode == null) {
                    AppRepository.OtherClassHit hit =
                            repository.findStudentInOtherClassBlocking(classId, studentNo);
                    if (hit != null) {
                        notifyOtherClass(listener, normalized, hit.schoolClass.name, studentNo);
                        return;
                    }
                }
                repository.executors().main(
                        () -> listener.onUnknownStudent(studentNo));
                return;
            }
            boolean created = repository.markSubmittedBlocking(classId, homeworkId, student.id,
                    normalized);
            repository.executors().main(() -> {
                if (created) {
                    listener.onRecorded(student);
                } else {
                    listener.onAlreadyRecorded(student);
                }
            });
        });
    }

    private void notifyOtherClass(Listener listener, String normalized, String className,
                                  String studentNo) {
        if (!otherClassCache.accept(normalized)) {
            return;
        }
        repository.executors().main(() -> listener.onOtherClass(className, studentNo));
    }

    /** 页面退出时清空去重窗口，避免下次进入仍被旧记录挡住。 */
    public void reset() {
        payloadCache.clear();
        otherClassCache.clear();
    }
}
