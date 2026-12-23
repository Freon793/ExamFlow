package examflow.server;

import examflow.common.ExamData.*;
import examflow.common.Message;
import examflow.common.Message.*;
import examflow.common.ObjectChannel;
import examflow.server.dao.Database;
import examflow.server.net.ExamServer;
import examflow.server.service.*;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.jdbc.ScriptRunner;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.net.Socket;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;

import static examflow.common.ExamData.Kind.*;
import static examflow.common.Message.Type.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "examflow.testConfig", matches = ".+")
@Timeout(60)
class ExamIntegrationTest {
    private final String suffix = UUID.randomUUID().toString().substring(0, 10);
    private final String group = "软工" + suffix;
    private final String course = "Java" + suffix;
    private final String teacher = "T" + suffix;
    private final String student = "00" + suffix;
    private final String other = "01" + suffix;
    private final String password = UUID.randomUUID().toString();
    private AccountService accounts;
    private ExamService exams;
    private BankService bank;
    private Database db;
    private ExamServer server;
    private long owner;
    private long sequence;

    @BeforeEach void prepare() throws Exception {
        var config = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(System.getProperty("examflow.testConfig")))) {
            config.load(reader);
        }
        db = new Database(config);
        try (var session = db.sessions().openSession(); var script = Resources.getResourceAsReader("schema.sql")) {
            var connection = session.getConnection();
            assertEquals("examflow_test", connection.getCatalog());
            var runner = new ScriptRunner(connection);
            runner.setStopOnError(true);
            runner.setLogWriter(null);
            runner.runScript(script);
        }
        accounts = new AccountService(db.sessions());
        var tx = new Transactions(db.sessions());
        exams = new ExamService(tx, new RandomPaperGenerator(), Clock.systemUTC());
        bank = new BankService(tx);
        bank.addCourse(course);
        accounts.addClass(group);
        accounts.createTeacher(teacher, "教师甲", password);
        owner = accounts.login(new Login(teacher, password)).id();
        server = new ExamServer("127.0.0.1", 0, db.sessions());
    }

    @AfterEach void clean() throws Exception {
        if (server != null) server.close();
        if (db == null) return;
        try (var database = db; var session = database.sessions().openSession()) {
            var c = session.getConnection();
            if (!"examflow_test".equals(c.getCatalog()) || bank == null) return;
            // 按本次随机生成的课程和账号清理，保留其他用例及手工数据。
            String courseId = "(SELECT id FROM course WHERE name=?)";
            String examIds = "(SELECT id FROM exam WHERE course_id=" + courseId + ")";
            String topicIds = "(SELECT id FROM knowledge WHERE course_id=" + courseId + ")";
            for (var sql : List.of(
                    "DELETE FROM exam_member WHERE exam_id IN " + examIds,
                    "DELETE FROM paper_item WHERE paper_id IN (SELECT id FROM paper WHERE exam_id IN " + examIds + ")",
                    "DELETE FROM paper WHERE exam_id IN " + examIds,
                    "DELETE FROM exam WHERE course_id=" + courseId,
                    "DELETE FROM question WHERE main_kid IN " + topicIds,
                    "DELETE FROM knowledge WHERE course_id=" + courseId,
                    "DELETE FROM course WHERE name=?")) {
                try (var statement = c.prepareStatement(sql)) {
                    statement.setString(1, course);
                    statement.executeUpdate();
                }
            }
            try (var users = c.prepareStatement("DELETE FROM user_account WHERE login_name IN (?,?,?,?)");
                 var groups = c.prepareStatement("DELETE FROM class_group WHERE name=?")) {
                users.setString(1, teacher);
                users.setString(2, teacher + "B");
                users.setString(3, student);
                users.setString(4, other);
                users.executeUpdate();
                groups.setString(1, group);
                groups.executeUpdate();
            }
            c.commit();
        }
    }

    private Question question(Kind kind, Source scope, String stem) {
        boolean judge = kind == JUDGE;
        return new Question(0, 99, course, "第一章", "集合", kind, stem,
                judge ? null : "甲", judge ? null : "乙", judge ? null : "丙", judge ? null : "丁",
                judge ? "1" : kind == SINGLE ? "A" : "AC", "解析", 3, scope, !judge, true, 0);
    }

    private Rules rules() {
        return new Rules(course, Source.MIXED, "第一章", "集合", "",
                new Quota(1, 2), new Quota(1, 4), new Quota(1, 4), 10);
    }

    private long draft() {
        for (var kind : Kind.values()) bank.save(owner, question(kind, Source.PRIVATE, "原题"), true);
        return exams.save(owner, exams.generate(owner, rules()), "Java 小测");
    }

    private Plan plan(long id, String included, String excluded) {
        return new Plan(id, System.currentTimeMillis() + 600_000, 120, 15, 30, 30, group, included, excluded);
    }

    private void activate(String login) {
        String code = accounts.enroll(login, "学生", group);
        accounts.activate(new Activation(login, "学生", code, password));
    }

    private ObjectChannel connect() throws Exception {
        var socket = new Socket("127.0.0.1", server.port());
        socket.setSoTimeout(10000);
        return new ObjectChannel(socket);
    }

    private Message call(ObjectChannel channel, Type type, Payload data) throws Exception {
        channel.send(Message.request(++sequence, type, data));
        var reply = channel.receive();
        assertEquals(sequence, reply.requestId());
        return reply;
    }

    @Test void questionOwnershipVisibilityRevisionAndSoftDeletion() {
        accounts.createTeacher(teacher + "B", "教师乙", password);
        long another = accounts.login(new Login(teacher + "B", password)).id();
        long id = bank.save(owner, question(SINGLE, Source.PUBLIC, course + "测试"), true);
        long hidden = bank.save(owner, question(JUDGE, Source.PRIVATE, "私有"), true);
        assertThrows(BusinessException.class, () -> bank.get(another, hidden));
        var found = bank.search(another, new Search(course, SINGLE, 0));
        assertEquals(1, found.rows().length);
        var q = bank.get(another, id);
        assertEquals(owner, q.ownerId());
        assertThrows(BusinessException.class, () -> bank.save(another, q, false));
        assertThrows(BusinessException.class, () -> bank.change(another, new Change(id, 1, false), true));
        bank.save(owner, q, false);
        assertThrows(BusinessException.class, () -> bank.save(owner, q, false));
        bank.change(owner, new Change(id, 2, false), false);
        assertFalse(bank.get(owner, id).enabled());
        var publicOnly = new Rules(course, Source.PUBLIC, "", "", "", new Quota(1, 2),
                new Quota(0, 0), new Quota(0, 0), 2);
        assertThrows(BusinessException.class, () -> exams.generate(another, publicOnly));
        bank.change(owner, new Change(id, 3, true), false);
        assertEquals(id, exams.generate(another, publicOnly).selected().get(0).id());
        bank.change(owner, new Change(id, 4, false), true);
        assertThrows(BusinessException.class, () -> bank.get(owner, id));
    }

    @Test void teacherPublishesStudentWaitsAndOutsiderCannotEnter() throws Exception {
        activate(student);
        activate(other);
        try (var t = connect(); var s = connect(); var o = connect()) {
            assertFalse(call(s, EXAMS, null).success());
            assertTrue(call(t, LOGIN, new Login(teacher, password)).success());
            assertTrue(call(s, LOGIN, new Login(student, password)).success());
            assertTrue(call(o, LOGIN, new Login(other, password)).success());
            assertFalse(call(s, GENERATE, rules()).success());
            assertFalse(call(s, SEARCH, new Search("", null, 0)).success());
            for (var k : Kind.values()) {
                for (int i = 1; i <= 2; i++) {
                    assertTrue(call(t, CREATE_QUESTION, question(k, Source.PRIVATE, "原题" + i)).success());
                }
            }
            var preview = (Preview) call(t, GENERATE, rules()).data();
            assertEquals(3, preview.rows().length);
            assertEquals(10, preview.rules().total());
            var id = (Id) call(t, SAVE_DRAFT, new Text("期末考试")).data();
            assertEquals(0, ((Exams) call(s, EXAMS, null).data()).rows().length);
            assertFalse(call(t, PUBLISH, id).success());
            Plan plan = plan(id.id(), student + "," + student, other);
            var roster = (Roster) call(t, CHECK_ROSTER, plan).data();
            assertEquals(1, roster.students().length);
            assertFalse(call(s, PUBLISH, id).success());
            assertTrue(call(t, PUBLISH, id).success());
            assertFalse(call(t, PUBLISH, id).success());
            assertFalse(call(o, WAIT_ROOM, id).success());
            assertFalse(call(o, ENTER, id).success());
            assertEquals(0, ((Exams) call(o, EXAMS, null).data()).rows().length);
            Room room = (Room) call(s, WAIT_ROOM, id).data();
            assertEquals(group, room.className());
            assertEquals(plan.startAt(), room.exam().startAt());
            var early = call(s, ENTER, id);
            assertFalse(early.success());
            assertNull(early.data());
            assertTrue(early.message().contains("尚未开考"));
            assertFalse(call(s, QUESTION, new Id(preview.rows()[0].id())).success());
            assertTrue(call(t, CANCEL, new Cancel(id.id(), "调整时间")).success());
            assertFalse(call(s, WAIT_ROOM, id).success());
        }
    }

    @Test void rejectsStaleRostersAndChangedSourcesWithoutPublishing() throws Exception {
        long id = draft();
        String code = accounts.enroll(student, "学生", group);
        assertThrows(BusinessException.class, () -> exams.check(owner, plan(id, "unknown" + suffix, "")));
        assertThrows(BusinessException.class, () -> exams.check(owner, plan(id, "", student)));
        assertThrows(BusinessException.class, () -> exams.check(owner + 1, plan(id, "", "")));
        var first = exams.check(owner, plan(id, student, ""));
        assertEquals(1, first.preview(0).pending());
        accounts.activate(new Activation(student, "学生", code, password));
        assertThrows(BusinessException.class, () -> exams.publish(owner, first, id));
        var second = exams.check(owner, first.plan());
        var q = exams.generate(owner, rules()).selected().get(0);
        bank.change(owner, new Change(q.id(), q.revision(), false), false);
        assertThrows(BusinessException.class, () -> exams.publish(owner, second, id));
        var draft = exams.list(accounts.login(new Login(teacher, password))).rows()[0];
        assertEquals("DRAFT", draft.state());
        assertEquals(0, draft.memberCount());
    }

    @Test void staleLastQuestionRollsBackDraftAndEarlierCopies() throws Exception {
        for (Kind kind : Kind.values()) bank.save(owner, question(kind, Source.PUBLIC, "原题"), true);
        var candidate = exams.generate(owner, rules());
        Question last = candidate.selected().get(2);
        bank.change(owner, new Change(last.id(), last.revision(), false), false);
        var error = assertThrows(BusinessException.class, () -> exams.save(owner, candidate, "部分失败"));
        assertTrue(error.getMessage().contains("题目已变更"));
        try (var session = db.sessions().openSession();
             var query = session.getConnection().prepareStatement("SELECT COUNT(*) FROM exam WHERE teacher_id=?")) {
            query.setLong(1, owner);
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(0, rows.getInt(1));
            }
        }
    }

    @Test void competingPublishesFreezeOnePaperAndPreserveCopies() throws Exception {
        activate(student);
        long id = draft();
        var confirmation = exams.check(owner, plan(id, student, ""));
        var threads = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        Callable<Boolean> task = () -> {
            barrier.await();
            try {
                exams.publish(owner, confirmation, id);
                return true;
            } catch (BusinessException e) {
                return false;
            }
        };
        try {
            var a = threads.submit(task);
            var b = threads.submit(task);
            assertNotEquals(a.get(), b.get());
        } finally {
            threads.shutdownNow();
        }
        try (var session = db.sessions().openSession(true)) {
            var c = session.getConnection();
            try (var update = c.prepareStatement("UPDATE question SET stem='修改后',revision=revision+1 WHERE owner_id=?");
                 var rename = c.prepareStatement("UPDATE class_group SET name=? WHERE name=?");
                 var frozen = c.prepareStatement("""
                         SELECT COUNT(*), SUM(i.points) FROM paper p JOIN paper_item i ON p.id=i.paper_id
                         WHERE p.exam_id=? AND p.frozen AND i.stem='原题'
                         """)) {
                update.setLong(1, owner);
                update.executeUpdate();
                rename.setString(1, group + "新");
                rename.setString(2, group);
                rename.executeUpdate();
                try {
                    frozen.setLong(1, id);
                    try (var rows = frozen.executeQuery()) {
                        assertTrue(rows.next());
                        assertEquals(3, rows.getInt(1));
                        assertEquals(10, rows.getInt(2));
                    }
                    var room = exams.room(accounts.login(new Login(student, password)).id(), id, false);
                    assertEquals(group, room.className());
                    assertEquals(1, room.exam().memberCount());
                } finally {
                    rename.setString(1, group);
                    rename.setString(2, group + "新");
                    rename.executeUpdate();
                }
            }
        }
    }
}
