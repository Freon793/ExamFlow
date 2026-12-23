package examflow.server.dao;

import examflow.common.ExamData.Kind;
import examflow.common.Results.Receipt;
import examflow.common.Results.Filter;

import java.math.BigDecimal;
import java.sql.Connection;
import java.time.*;
import java.util.List;

public final class ResultDao extends Jdbc {
    public ResultDao(Connection connection) { super(connection); }

    public record Due(long exam, long student) {}
    public record Mark(long id, Kind kind, int points, String key, String order, String answer) {}
    public record Grade(String login, String name, BigDecimal score, String method, boolean abnormal, int answered) {}
    public record Average(int number, int points, BigDecimal average, int lost) {}
    public record Detail(int number, String stem, String[] options, String answer, String key,
                         String order, BigDecimal earned, int points, String explanation) {}

    public List<Due> due(LocalDateTime now) {
        return query("""
            SELECT m.exam_id,m.student_id FROM attempt a JOIN exam_member m ON m.id=a.member_id
            JOIN exam e ON e.id=m.exam_id WHERE a.state='ANSWERING' AND e.state='PUBLISHED'
            AND DATE_ADD(e.start_at,INTERVAL e.duration_min MINUTE)<=?
            """, r -> new Due(r.getLong(1), r.getLong(2)), now);
    }

    public Receipt receipt(long exam, long student) {
        return one("""
            SELECT a.id,a.submitted_at,a.submit_kind,a.abnormal FROM attempt a
            JOIN exam_member m ON m.id=a.member_id
            WHERE m.exam_id=? AND m.student_id=? AND a.state='SUBMITTED'
            """, r -> new Receipt(r.getLong(1),
                r.getObject(2, LocalDateTime.class).toInstant(ZoneOffset.UTC).toEpochMilli(),
                "AUTO".equals(r.getString(3)), r.getBoolean(4)), exam, student);
    }

    public List<Mark> marks(long attempt) {
        return query("""
            SELECT i.id,q.kind,q.points,q.answer_key,i.option_order,i.answer
            FROM attempt_item i JOIN paper_item q ON q.id=i.paper_item_id WHERE i.attempt_id=? ORDER BY i.id
            """, r -> new Mark(r.getLong(1), Kind.valueOf(r.getString(2)), r.getInt(3),
                r.getString(4), r.getString(5), r.getString(6)), attempt);
    }

    public void mark(long id, BigDecimal earned) {
        if (update("UPDATE attempt_item SET earned=? WHERE id=? AND earned IS NULL", earned, id) != 1) {
            throw new IllegalStateException("题项已评分");
        }
    }

    public void finish(long id, LocalDateTime at, boolean automatic, boolean abnormal, BigDecimal score) {
        if (update("""
            UPDATE attempt SET submitted_at=?,submit_kind=?,abnormal=?,score=?,state='SUBMITTED'
            WHERE id=? AND state='ANSWERING'
            """, at, automatic ? "AUTO" : "MANUAL", abnormal, score, id) != 1) {
            throw new IllegalStateException("交卷状态冲突");
        }
    }

    public void lockRoster(long exam) {
        query("SELECT id FROM exam_member WHERE exam_id=? ORDER BY id FOR UPDATE", r -> r.getLong(1), exam);
    }

    public boolean pending(long exam) {
        return one("""
            SELECT COUNT(*) FROM exam_member m JOIN attempt a ON a.member_id=m.id
            WHERE m.exam_id=? AND (a.state<>'SUBMITTED' OR a.score IS NULL)
            """, r -> r.getInt(1), exam) > 0;
    }

    public int beginReview(long exam) {
        return update("UPDATE exam SET state='REVIEWING' WHERE id=? AND state='PUBLISHED'", exam);
    }

    public int release(long exam) {
        return update("UPDATE exam SET state='RELEASED' WHERE id=? AND state='REVIEWING'", exam);
    }

    public List<Grade> grades(long exam) {
        return query("""
            SELECT u.login_name,m.name_copy,a.score,a.submit_kind,a.abnormal,
                   (SELECT COUNT(*) FROM attempt_item i WHERE i.attempt_id=a.id AND i.answer<>'')
            FROM exam_member m JOIN user_account u ON u.id=m.student_id
            LEFT JOIN attempt a ON a.member_id=m.id WHERE m.exam_id=? ORDER BY u.login_name
            """, r -> new Grade(r.getString(1), r.getString(2), r.getBigDecimal(3),
                r.getString(4), r.getBoolean(5), r.getInt(6)), exam);
    }

    public List<Average> averages(long exam) {
        return query("""
            SELECT q.seq,q.points,ROUND(AVG(i.earned),2),SUM(i.earned<q.points)
            FROM paper p JOIN paper_item q ON q.paper_id=p.id LEFT JOIN attempt_item i ON i.paper_item_id=q.id
            WHERE p.exam_id=? GROUP BY q.id,q.seq,q.points ORDER BY q.seq
            """, r -> new Average(r.getInt(1), r.getInt(2), r.getBigDecimal(3), r.getInt(4)), exam);
    }

    public Grade grade(long exam, String login) {
        return one("""
            SELECT u.login_name,m.name_copy,a.score,a.submit_kind,a.abnormal
            FROM exam_member m JOIN user_account u ON u.id=m.student_id JOIN attempt a ON a.member_id=m.id
            WHERE m.exam_id=? AND u.login_name=? AND a.state='SUBMITTED'
            """, r -> new Grade(r.getString(1), r.getString(2), r.getBigDecimal(3),
                r.getString(4), r.getBoolean(5), 0), exam, login);
    }

    public record Subtotal(Kind kind, BigDecimal earned, int points) {}

    public List<Subtotal> subtotals(long exam, String login) {
        return query("""
            SELECT q.kind,SUM(i.earned),SUM(q.points)
            FROM exam_member m JOIN user_account u ON u.id=m.student_id JOIN attempt a ON a.member_id=m.id
            JOIN attempt_item i ON i.attempt_id=a.id JOIN paper_item q ON q.id=i.paper_item_id
            WHERE m.exam_id=? AND u.login_name=? AND a.state='SUBMITTED'
            GROUP BY q.kind ORDER BY MIN(i.display_no)
            """, r -> new Subtotal(Kind.valueOf(r.getString(1)), r.getBigDecimal(2), r.getInt(3)), exam, login);
    }

    public List<Detail> details(long exam, String login, Filter filter, int offset, int limit) {
        return query("""
            SELECT i.display_no,q.stem,q.opt_a,q.opt_b,q.opt_c,q.opt_d,i.answer,q.answer_key,
                   i.option_order,i.earned,q.points,q.explanation
            FROM exam_member m JOIN user_account u ON u.id=m.student_id JOIN attempt a ON a.member_id=m.id
            JOIN attempt_item i ON i.attempt_id=a.id JOIN paper_item q ON q.id=i.paper_item_id
            WHERE m.exam_id=? AND u.login_name=? AND a.state='SUBMITTED' AND (?='ALL'
                OR (?='MISTAKES' AND i.earned<q.points) OR (?='BLANK' AND i.answer=''))
            ORDER BY i.display_no LIMIT ? OFFSET ?
            """, r -> {
            String order = r.getString(9);
            String[] options = new String[order.length()];
            for (int j = 0; j < order.length(); j++) options[j] = r.getString(3 + order.charAt(j) - 'A');
            return new Detail(r.getInt(1), r.getString(2), options, r.getString(7), r.getString(8),
                    order, r.getBigDecimal(10), r.getInt(11), r.getString(12));
        }, exam, login, filter, filter, filter, limit, offset);
    }
}
