package examflow.server.dao;

import examflow.common.ExamData.Kind;
import examflow.common.Taking.Item;
import java.sql.Connection;
import java.time.LocalDateTime;
import java.util.List;

public final class AttemptDao extends Jdbc {
    public AttemptDao(Connection connection) { super(connection); }

    public record Access(long member, long paper, LocalDateTime start, int duration, int late, int early) {}
    public record Attempt(long id, String device, int version, String state) {}
    public record Source(long id, Kind kind, boolean shuffle) {}
    public record Progress(long student, String login, String name, String state, int answered, int count) {}

    // 对名单行加锁，首次入场时即使尚无答卷也能串行处理。
    public Access access(long exam, long user) {
        return access(exam, user, true);
    }

    // 即使考生账号停用，定时任务仍须处理已经开始的答卷。
    public Access access(long exam, long user, boolean requireActive) {
        return one("""
            SELECT m.id,p.id,e.start_at,e.duration_min,e.late_min,e.early_min
            FROM exam_member m JOIN user_account u ON u.id=m.student_id
            JOIN exam e ON e.id=m.exam_id JOIN paper p ON p.exam_id=e.id
            WHERE e.id=? AND u.id=? AND (?=FALSE OR u.status='ACTIVE') AND e.state='PUBLISHED' AND p.frozen
            FOR UPDATE OF m
            """, r -> new Access(r.getLong(1), r.getLong(2), r.getObject(3, LocalDateTime.class),
                r.getInt(4), r.getInt(5), r.getInt(6)), exam, user, requireActive);
    }

    // 入场事务已锁定本人名单行。首次查询用普通读，避免对尚不存在的答卷加间隙锁。
    public Attempt findForEntry(Access access) {
        return find(access.member(), false);
    }

    public Attempt lock(long member) {
        return find(member, true);
    }

    private Attempt find(long member, boolean lock) {
        return one("SELECT id,device,session_ver,state FROM attempt WHERE member_id=?" + (lock ? " FOR UPDATE" : ""),
                r -> new Attempt(r.getLong(1), r.getString(2), r.getInt(3), r.getString(4)), member);
    }

    public boolean differentDevice(long user, String device, LocalDateTime now) {
        return one("""
            SELECT COUNT(*) FROM attempt a JOIN exam_member m ON m.id=a.member_id JOIN exam e ON e.id=m.exam_id
            WHERE m.student_id=? AND a.device<>? AND a.state='ANSWERING'
              AND DATE_ADD(e.start_at,INTERVAL e.duration_min MINUTE)>?
            """, r -> r.getInt(1), user, device, now) > 0;
    }

    public long create(Access access, String device, LocalDateTime now) {
        update("INSERT INTO attempt(member_id,paper_id,device,started_at) VALUES(?,?,?,?)",
                access.member(), access.paper(), device, now);
        return one("SELECT LAST_INSERT_ID()", r -> r.getLong(1));
    }

    public void renew(long id) {
        update("UPDATE attempt SET session_ver=session_ver+1 WHERE id=?", id);
    }

    public List<Source> sources(long paper) {
        return query("SELECT id,kind,shuffle_ok FROM paper_item WHERE paper_id=? ORDER BY seq",
                r -> new Source(r.getLong(1), Kind.valueOf(r.getString(2)), r.getBoolean(3)), paper);
    }

    public void add(long attempt, long source, int number, String order) {
        update("INSERT INTO attempt_item(attempt_id,paper_item_id,display_no,option_order) VALUES(?,?,?,?)",
                attempt, source, number, order);
    }

    public int itemCount(long attempt) {
        return one("SELECT COUNT(*) FROM attempt_item WHERE attempt_id=?", r -> r.getInt(1), attempt);
    }

    public List<Item> items(long attempt, long item, int offset) {
        return query("""
            SELECT i.id,i.display_no,q.kind,q.points,q.stem,q.opt_a,q.opt_b,q.opt_c,q.opt_d,
                   i.option_order,i.answer,i.revision
            FROM attempt_item i JOIN paper_item q ON q.id=i.paper_item_id
            WHERE i.attempt_id=? AND (?=0 OR i.id=?) ORDER BY i.display_no LIMIT 10 OFFSET ?
            """, r -> {
            String order = r.getString("option_order");
            String[] choices = new String[order.length()];
            for (int j = 0; j < choices.length; j++) choices[j] = r.getString(6 + order.charAt(j) - 'A');
            return new Item(r.getLong(1), r.getInt(2), Kind.valueOf(r.getString(3)), r.getInt(4),
                    r.getString(5), choices, r.getString(11), r.getInt(12));
        }, attempt, item, item, offset);
    }

    public void save(long id, String value, int revision) {
        update("UPDATE attempt_item SET answer=?,revision=? WHERE id=? AND revision<?", value, revision, id, revision);
    }

    public List<Progress> progress(long exam) {
        return query("""
            SELECT m.student_id,u.login_name,m.name_copy,a.state,
                   COALESCE(SUM(i.answer<>''),0),COUNT(i.id)
            FROM exam_member m JOIN user_account u ON u.id=m.student_id
            LEFT JOIN attempt a ON a.member_id=m.id LEFT JOIN attempt_item i ON i.attempt_id=a.id
            WHERE m.exam_id=? GROUP BY m.student_id,u.login_name,m.name_copy,a.state ORDER BY u.login_name
            """, r -> new Progress(r.getLong(1), r.getString(2), r.getString(3), r.getString(4),
                r.getInt(5), r.getInt(6)), exam);
    }
}
