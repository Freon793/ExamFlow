package examflow.server.dao;

import examflow.common.ExamData.*;

import java.sql.*;
import java.util.*;

public final class BankDao extends Jdbc {
    public BankDao(Connection connection) { super(connection); }

    private static final String VISIBLE = """
        SELECT q.id, q.owner_id, c.name AS course, k.chapter, k.name AS topic, q.kind,
               q.stem, q.opt_a, q.opt_b, q.opt_c, q.opt_d, q.answer_key, q.explanation,
               q.level, q.scope, q.shuffle_ok, q.enabled, q.revision
        FROM question q JOIN knowledge k ON q.main_kid=k.id JOIN course c ON k.course_id=c.id
        WHERE q.deleted=FALSE AND (q.owner_id=? OR q.scope='PUBLIC')
        """;

    private Question question(ResultSet r) throws SQLException {
        return new Question(r.getLong("id"), r.getLong("owner_id"), r.getString("course"),
                r.getString("chapter"), r.getString("topic"), Kind.valueOf(r.getString("kind")),
                r.getString("stem"), r.getString("opt_a"), r.getString("opt_b"), r.getString("opt_c"),
                r.getString("opt_d"), r.getString("answer_key"), r.getString("explanation"),
                r.getInt("level"), Source.valueOf(r.getString("scope")), r.getBoolean("shuffle_ok"),
                r.getBoolean("enabled"), r.getInt("revision"));
    }

    public void addCourse(String name) {
        update("""
            INSERT INTO course(name) VALUES(?)
            """,
                name);
    }

    public List<String> courses() {
        return query("""
            SELECT name FROM course ORDER BY name
            """,
                r -> r.getString(1));
    }

    public Long courseId(String name) {
        return one("""
            SELECT id FROM course WHERE name=?
            """,
                r -> r.getLong(1), name);
    }

    public void ensureTopic(long course, String chapter, String name) {
        update("""
            INSERT INTO knowledge(course_id,chapter,name) VALUES(?,?,?)
            ON DUPLICATE KEY UPDATE id=LAST_INSERT_ID(id)
            """,
                course, chapter, name);
    }

    public long lastId() {
        return one("""
            SELECT LAST_INSERT_ID()
            """,
                r -> r.getLong(1));
    }

    public List<Question> search(long teacher, Search filter) {
        return query(VISIBLE + """
            AND (? IS NULL OR q.kind=?)
            AND (LOCATE(?, q.stem)>0 OR LOCATE(?, k.name)>0)
            ORDER BY q.id DESC LIMIT 11 OFFSET ?
            """,
                this::question, teacher, filter.kind(), filter.kind(), filter.keyword(),
                filter.keyword(), filter.offset());
    }

    public Question find(long teacher, long id) {
        return one(VISIBLE + """
            AND q.id=?
            """,
                this::question, teacher, id);
    }

    public List<Question> pool(long teacher, Rules rules) {
        return query(VISIBLE + """
            AND q.enabled=TRUE AND c.name=?
            AND (?='' OR k.chapter=?)
            AND (?='MIXED' OR q.scope=?)
            ORDER BY q.id
            """,
                this::question, teacher, rules.course(), rules.chapter(), rules.chapter(),
                rules.source(), rules.source());
    }

    public int create(long teacher, long topic, Question q) {
        return update("""
            INSERT INTO question(owner_id,main_kid,kind,stem,opt_a,opt_b,opt_c,opt_d,answer_key,
                                 explanation,level,scope,shuffle_ok,enabled)
            VALUES(?,?,?,?,?,?,?,?,
                   ?,?,?,?,?,?)
            """,
                teacher, topic, q.kind(), q.stem(), q.optA(),
                q.optB(), q.optC(), q.optD(), q.answerKey(), q.explanation(),
                q.level(), q.scope(), q.shuffleOk(), q.enabled());
    }

    public int edit(long teacher, long topic, Question q) {
        return update("""
            UPDATE question SET main_kid=?,kind=?,stem=?,opt_a=?,
              opt_b=?,opt_c=?,opt_d=?,answer_key=?,
              explanation=?,level=?,scope=?,
              shuffle_ok=?,enabled=?,revision=revision+1
            WHERE id=? AND owner_id=? AND revision=? AND deleted=FALSE
            """,
                topic, q.kind(), q.stem(), q.optA(), q.optB(),
                q.optC(), q.optD(), q.answerKey(), q.explanation(), q.level(),
                q.scope(), q.shuffleOk(), q.enabled(), q.id(), teacher,
                q.revision());
    }

    public int change(long teacher, Change change, boolean delete) {
        return update("""
            UPDATE question SET deleted=?,enabled=?,revision=revision+1
            WHERE id=? AND owner_id=? AND revision=? AND deleted=FALSE
            """,
                delete, change.enabled(), change.id(), teacher, change.revision());
    }
}
