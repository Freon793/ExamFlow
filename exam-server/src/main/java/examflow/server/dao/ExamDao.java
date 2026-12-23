package examflow.server.dao;

import examflow.common.ExamData.*;
import java.time.LocalDateTime;

import java.sql.*;
import java.util.*;

public final class ExamDao extends Jdbc {
    public ExamDao(Connection connection) { super(connection); }
    public record Student(long id, String loginName, String name, String className, String status) {}
    public record Header(long id, long paperId, String state, LocalDateTime startAt, int total, int duration, int version) {}
    public record Item(long questionId, int revision, int points) {}

    private Student student(ResultSet r) throws SQLException {
        return new Student(r.getLong("id"), r.getString("login_name"), r.getString("name"),
                r.getString("class_name"), r.getString("status"));
    }

    private ExamInfo info(ResultSet r) throws SQLException {
        return new ExamInfo(r.getLong("id"), r.getString("title"), r.getString("course"),
                r.getString("state"), r.getLong("start_at"), r.getInt("duration_min"),
                r.getInt("wait_min"), r.getInt("late_min"), r.getInt("early_min"),
                r.getInt("total"), r.getInt("item_count"), r.getInt("member_count"));
    }

    public void insertExam(long teacher, long courseId, String title) {
        update("""
            INSERT INTO exam(teacher_id,course_id,title) VALUES(?,?,?)
            """,
                teacher, courseId, title);
    }

    public void insertPaper(long examId, int total, String summary) {
        update("""
            INSERT INTO paper(exam_id,total,rule_summary) VALUES(?,?,?)
            """,
                examId, total, summary);
    }

    public int copyItem(long paperId, int seq, int points, long teacher, Question q) {
        return update("""
            INSERT INTO paper_item(paper_id,question_id,revision,seq,points,kind,stem,opt_a,opt_b,opt_c,opt_d,
                                   answer_key,explanation,main_kid,level,shuffle_ok)
            SELECT ?,id,revision,?,?,kind,stem,opt_a,opt_b,opt_c,opt_d,
                   answer_key,explanation,main_kid,level,shuffle_ok
            FROM question WHERE id=? AND revision=? AND enabled AND NOT deleted
                AND (owner_id=? OR scope='PUBLIC')
            """,
                paperId, seq, points, q.id(), q.revision(),
                teacher);
    }

    public Header header(long examId, long teacher, boolean lock) {
        return one("""
            SELECT e.id,p.id AS paper_id,e.state,e.start_at,p.total,e.duration_min,p.version FROM exam e JOIN paper p ON p.exam_id=e.id
            WHERE e.id=? AND e.teacher_id=?
            """ + (lock ? " FOR UPDATE" : ""),
                r -> new Header(r.getLong(1), r.getLong(2), r.getString(3), r.getObject(4, LocalDateTime.class), r.getInt(5), r.getInt(6), r.getInt(7)), examId, teacher);
    }

    public List<Item> items(long paperId) {
        return query("""
            SELECT i.question_id,i.revision,i.points FROM paper_item i
            JOIN question q ON i.question_id=q.id
            WHERE i.paper_id=? AND i.revision=q.revision AND q.enabled AND NOT q.deleted
            ORDER BY i.question_id FOR SHARE
            """,
                r -> new Item(r.getLong(1), r.getInt(2), r.getInt(3)), paperId);
    }

    public List<Student> students(Set<String> classes, Set<String> logins, boolean lock) {
        List<Object> params = new ArrayList<>();
        String where = "FALSE";
        if (!classes.isEmpty()) {
            where += " OR c.name IN (" + String.join(",", Collections.nCopies(classes.size(), "?")) + ")";
            params.addAll(classes);
        }
        if (!logins.isEmpty()) {
            where += " OR a.login_name IN (" + String.join(",", Collections.nCopies(logins.size(), "?")) + ")";
            params.addAll(logins);
        }
        return query("SELECT a.id,a.login_name,a.name,c.name AS class_name,a.status "
                + "FROM user_account a JOIN class_group c ON c.id=a.class_id "
                + "WHERE a.role='STUDENT' AND (" + where + ") ORDER BY a.login_name"
                + (lock ? " FOR SHARE" : ""), this::student, params.toArray());
    }

    public void addMember(long examId, Student student) {
        update("""
            INSERT INTO exam_member(exam_id,student_id,name_copy,class_copy)
            VALUES(?,?,?,?)
            """,
                examId, student.id(), student.name(), student.className());
    }

    public int freeze(long paperId) {
        return update("""
            UPDATE paper SET frozen=TRUE WHERE id=? AND frozen=FALSE
            """,
                paperId);
    }

    public int publish(Plan plan, LocalDateTime start) {
        return update("""
            UPDATE exam SET state='PUBLISHED',start_at=?,duration_min=?,
                   wait_min=?,late_min=?,early_min=?
            WHERE id=? AND state='DRAFT'
            """,
                start, plan.durationMin(), plan.waitMin(), plan.lateMin(), plan.earlyMin(),
                plan.examId());
    }

    public int cancel(long examId, String reason) {
        return update("""
            UPDATE exam SET state='CANCELLED',cancel_reason=? WHERE id=? AND state='PUBLISHED'
            """,
                reason, examId);
    }

    public boolean hasActiveExam(LocalDateTime now) {
        return one("""
            SELECT EXISTS (
                SELECT 1 FROM exam e WHERE e.state='PUBLISHED' AND e.start_at<=?
                AND (DATE_ADD(e.start_at, INTERVAL e.duration_min MINUTE)>?
                  OR EXISTS (SELECT 1 FROM exam_member m JOIN attempt a ON a.member_id=m.id
                             WHERE m.exam_id=e.id AND a.state='ANSWERING'))
            )
            """, r -> r.getBoolean(1), now, now);
    }

    public void event(long exam, long teacher, LocalDateTime at, String action, String detail) {
        update("INSERT INTO exam_event(exam_id,teacher_id,happened_at,action_name,detail) VALUES(?,?,?,?,?)",
                exam, teacher, at, action, detail);
    }

    public List<String> history(long exam) {
        return query("""
            SELECT h.happened_at,u.login_name,h.action_name,h.detail FROM exam_event h
            JOIN user_account u ON u.id=h.teacher_id WHERE h.exam_id=? ORDER BY h.id
            """, r -> r.getObject(1, LocalDateTime.class) + " UTC  " + r.getString(2)
                + "  " + r.getString(3) + "  " + r.getString(4), exam);
    }

    public int archive(long exam, long teacher) {
        return update("UPDATE exam SET state='ARCHIVED' WHERE id=? AND teacher_id=? AND state='RELEASED'",
                exam, teacher);
    }

    public List<ExamInfo> exams(long user, boolean teacher, long id, LocalDateTime now) {
        return query("""
            SELECT e.id,e.title,c.name AS course,
                   CASE WHEN e.state<>'PUBLISHED' THEN e.state
                        WHEN ? < DATE_SUB(e.start_at,INTERVAL e.wait_min MINUTE) THEN 'PUBLISHED'
                        WHEN ? < e.start_at THEN 'WAITING'
                        WHEN ? < DATE_ADD(e.start_at,INTERVAL e.duration_min MINUTE) THEN 'RUNNING'
                        WHEN EXISTS (SELECT 1 FROM exam_member m JOIN attempt a ON a.member_id=m.id
                                     WHERE m.exam_id=e.id AND a.state='ANSWERING') THEN 'COLLECTING'
                        ELSE 'ENDED' END AS state,
                   COALESCE(CAST(TIMESTAMPDIFF(MICROSECOND,'1970-01-01',e.start_at) DIV 1000 AS SIGNED),0) AS start_at,
                   COALESCE(e.duration_min,0) AS duration_min,COALESCE(e.wait_min,0) AS wait_min,
                   COALESCE(e.late_min,0) AS late_min,COALESCE(e.early_min,0) AS early_min,p.total,
                   (SELECT COUNT(*) FROM paper_item WHERE paper_id=p.id) AS item_count,
                   (SELECT COUNT(*) FROM exam_member WHERE exam_id=e.id) AS member_count
            FROM exam e JOIN course c ON e.course_id=c.id JOIN paper p ON p.exam_id=e.id
            """ + (teacher ? " WHERE e.teacher_id=?" :
                " JOIN exam_member m ON m.exam_id=e.id JOIN user_account a ON a.id=m.student_id"
                + " WHERE a.id=? AND a.status='ACTIVE' AND e.state IN ('PUBLISHED','REVIEWING','RELEASED','ARCHIVED') AND p.frozen")
                + " AND (?=0 OR e.id=?) ORDER BY e.id DESC LIMIT 100",
                this::info, now, now, now, user, id, id);
    }

    public Student member(long examId, long user) {
        return one("""
            SELECT a.id,a.login_name,m.name_copy AS name,m.class_copy AS class_name,a.status
            FROM exam_member m JOIN user_account a ON a.id=m.student_id
            WHERE m.exam_id=? AND m.student_id=? AND a.status='ACTIVE'
            """,
                this::student, examId, user);
    }
}
