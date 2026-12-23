package examflow.server.dao;

import examflow.common.ExamData.*;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

public interface ExamMapper {
    record Student(long id, String loginName, String name, String className, String status) {}
    record Header(long id, long paperId, String state, LocalDateTime startAt, int total) {}
    record Item(long questionId, int revision, int points) {}

    void insertExam(long teacher, long courseId, String title);
    void insertPaper(long examId, int total, String summary);
    int copyItem(long paperId, int seq, int points, long teacher, Question q);
    Header header(long examId, long teacher, boolean lock);
    List<Item> items(long paperId);
    List<Student> students(Set<String> classes, Set<String> logins, boolean lock);
    void addMember(long examId, Student student);
    int freeze(long paperId);
    int publish(Plan plan, LocalDateTime start);
    int cancel(long examId, String reason);
    List<ExamInfo> exams(long user, boolean teacher, long id);
    Student member(long examId, long user);
}
