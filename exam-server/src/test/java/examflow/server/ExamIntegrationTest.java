package examflow.server;

import examflow.common.ExamData.*;
import examflow.common.Message;
import examflow.common.Results.*;
import examflow.common.Taking.*;
import examflow.common.Message.*;
import examflow.common.ObjectChannel;
import examflow.server.dao.Database;
import examflow.server.net.ExamServer;
import examflow.server.service.*;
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
        TestSchema.initialize(db);
        accounts = new AccountService(db);
        var tx = new Transactions(db);
        exams = new ExamService(tx, new RandomPaperGenerator(), Clock.systemUTC());
        bank = new BankService(tx);
        bank.addCourse(course);
        accounts.addClass(group);
        accounts.createTeacher(teacher, "教师甲", password);
        owner = accounts.login(new Login(teacher, password)).id();
        server = new ExamServer("127.0.0.1", 0, db);
    }

    @AfterEach void clean() throws Exception {
        if (server != null) server.close();
        if (db == null) return;
        try (var session = db.open()) {
            var c = session;
            c.setAutoCommit(false);
            if (!"examflow_test".equals(c.getCatalog()) || bank == null) return;
            // 按本次随机生成的课程和账号清理，保留其他用例及手工数据。
            String courseId = "(SELECT id FROM course WHERE name=?)";
            String examIds = "(SELECT id FROM exam WHERE course_id=" + courseId + ")";
            String topicIds = "(SELECT id FROM knowledge WHERE course_id=" + courseId + ")";
            for (var sql : List.of(
                    "DELETE FROM attempt_item WHERE attempt_id IN (SELECT a.id FROM attempt a JOIN exam_member m ON a.member_id=m.id WHERE m.exam_id IN " + examIds + ")",
                    "DELETE FROM attempt WHERE member_id IN (SELECT id FROM exam_member WHERE exam_id IN " + examIds + ")",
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
            var published = call(t, PUBLISH, id);
            assertTrue(published.success());
            assertTrue(published.message().contains("场次 #" + id.id() + "，试卷版本 1"));
            assertFalse(server.hasActiveExam());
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
            assertTrue(((Classes) call(t, HISTORY, id).data()).names()[2].contains("调整时间"));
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
        try (var session = db.open();
             var query = session.prepareStatement("SELECT COUNT(*) FROM exam WHERE teacher_id=?")) {
            query.setLong(1, owner);
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(0, rows.getInt(1));
            }
        }
    }

    private void moveStart(long id, int elapsed) throws Exception {
        try (var connection = db.open();
             var statement = connection.prepareStatement(
                     "UPDATE exam SET start_at=DATE_SUB(UTC_TIMESTAMP(3),INTERVAL ? MINUTE) WHERE id=?")) {
            statement.setInt(1, elapsed);
            statement.setLong(2, id);
            assertEquals(1, statement.executeUpdate());
        }
    }

    @Test void simultaneousFirstEntryCreatesSeparatePapers() throws Exception {
        activate(student);
        activate(other);
        var a = new Login(student, password);
        var b = new Login(other, password);
        long first = accounts.login(a).id();
        long second = accounts.login(b).id();
        var attempts = new AttemptService(new Transactions(db), Clock.systemUTC());
        var threads = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 5; i++) {
                long exam = started();
                var barrier = new CyclicBarrier(2);
                var left = threads.submit(() -> {
                    barrier.await();
                    return attempts.enter(first, exam, a.device());
                });
                var right = threads.submit(() -> {
                    barrier.await();
                    return attempts.enter(second, exam, b.device());
                });
                var firstSheet = left.get();
                var secondSheet = right.get();
                assertNotEquals(firstSheet.attempt(), secondSheet.attempt());
                assertEquals(3, firstSheet.count());
                assertEquals(3, secondSheet.count());
                var same = new CyclicBarrier(2);
                Callable<Sheet> enterAgain = () -> {
                    same.await();
                    return attempts.enter(first, exam, a.device());
                };
                var one = threads.submit(enterAgain);
                var two = threads.submit(enterAgain);
                assertEquals(firstSheet.attempt(), one.get().attempt());
                assertEquals(firstSheet.attempt(), two.get().attempt());
                assertEquals(Set.of(2, 3), Set.of(one.get().session(), two.get().session()));
            }
        } finally {
            threads.shutdownNow();
        }
    }

    @Test void twoStudentsResumeWithStableMappingAndVersionedAnswers() throws Exception {
        activate(student);
        activate(other);
        long exam = draft();
        exams.publish(owner, exams.check(owner, plan(exam, "", "")), exam);
        Id id = new Id(exam);
        Login login = new Login(student, password);
        try (var teacherChannel = connect(); var a = connect(); var b = connect()) {
            assertTrue(call(teacherChannel, LOGIN, new Login(teacher, password)).success());
            assertTrue(call(a, LOGIN, login).success());
            assertTrue(call(b, LOGIN, new Login(other, password)).success());
            assertFalse(call(a, ENTER, id).success());
            moveStart(exam, 1);
            Sheet first = (Sheet) call(a, ENTER, id).data();
            Sheet second = (Sheet) call(b, ENTER, id).data();
            assertNotEquals(first.attempt(), second.attempt());
            assertEquals(3, first.count());
            assertEquals(0, first.items()[2].options().length);
            assertEquals(Set.of("甲", "乙", "丙", "丁"), Set.of(first.items()[0].options()));
            long item = first.items()[0].id();
            Answer five = new Answer(first.attempt(), first.session(), item, 5, "B");
            assertFalse(call(b, SAVE_ANSWER, five).success());
            assertFalse(call(a, MONITOR, new Monitor(exam, 0)).success());
            assertTrue(call(a, SAVE_ANSWER, five).success());
            var stale = new Answer(first.attempt(), first.session(), item, 4, "A");
            assertEquals(new Ack(item, 5, "B", false), call(a, SAVE_ANSWER, stale).data());
            assertEquals(new Ack(item, 5, "B", false), call(a, SAVE_ANSWER, five).data());
            var conflict = new Answer(first.attempt(), first.session(), item, 5, "A");
            assertEquals(new Ack(item, 5, "B", true), call(a, SAVE_ANSWER, conflict).data());
            var report = (Report) call(teacherChannel, MONITOR, new Monitor(exam, 0)).data();
            assertEquals(2, report.entered());
            assertTrue(Arrays.stream(report.lines()).anyMatch(line -> line.contains("1/3")));
            try (var foreign = connect()) {
                assertFalse(call(foreign, LOGIN, new Login(student, password)).success());
            }
            assertTrue(call(a, LOGOUT, null).success());
            assertEquals(1, ((Report) call(teacherChannel, MONITOR, new Monitor(exam, 0)).data()).offline());
            assertTrue(call(b, SAVE_ANSWER, new Answer(second.attempt(), second.session(),
                    second.items()[2].id(), 1, "0")).success());
            moveStart(exam, 35);
            assertTrue(call(a, LOGIN, login).success());
            assertTrue(call(a, WAIT_ROOM, id).success());
            Sheet resume = (Sheet) call(a, ENTER, id).data();
            assertEquals(first.attempt(), resume.attempt());
            for (int i = 0; i < 3; i++) {
                assertEquals(first.items()[i].id(), resume.items()[i].id());
                assertArrayEquals(first.items()[i].options(), resume.items()[i].options());
            }
            assertEquals("B", resume.items()[0].answer());
            assertFalse(call(a, SAVE_ANSWER, five).success());
            var clear = new Answer(resume.attempt(), resume.session(), item, 6, "");
            assertEquals(new Ack(item, 6, "", false), call(a, SAVE_ANSWER, clear).data());
            assertEquals("", ((Sheet) call(a, ENTER, id).data()).items()[0].answer());
            moveStart(exam, 121);
            assertFalse(call(a, ENTER, id).success());
            assertFalse(call(b, SAVE_ANSWER, new Answer(second.attempt(), second.session(),
                    second.items()[2].id(), 2, "1")).success());
        }
    }

    private long started() throws Exception {
        long exam = draft();
        exams.publish(owner, exams.check(owner, plan(exam, "", "")), exam);
        moveStart(exam, 1);
        return exam;
    }

    private String letter(Item item, String text) {
        int i = Arrays.asList(item.options()).indexOf(text);
        assertTrue(i >= 0);
        return String.valueOf((char) ('A' + i));
    }

    private void answer(ObjectChannel channel, Sheet sheet, int index, String value) throws Exception {
        var input = new Answer(sheet.attempt(), sheet.session(), sheet.items()[index].id(), 1, value);
        assertTrue(call(channel, SAVE_ANSWER, input).success());
    }

    @Test void manualAndOfflineCollectionReviewAndRelease() throws Exception {
        activate(student);
        activate(other);
        accounts.enroll(teacher + "B", "缺考生", group);
        long exam = started();
        Id id = new Id(exam);
        try (var a = connect(); var b = connect(); var t = connect()) {
            call(t, LOGIN, new Login(teacher, password));
            call(a, LOGIN, new Login(student, password));
            call(b, LOGIN, new Login(other, password));
            Sheet first = (Sheet) call(a, ENTER, id).data();
            Sheet second = (Sheet) call(b, ENTER, id).data();
            var submit = new Submit(first.attempt(), first.session());
            assertFalse(call(a, SUBMIT, submit).success());
            String single = letter(first.items()[0], "甲");
            answer(a, first, 0, single);
            answer(a, first, 1, letter(first.items()[1], "丙"));
            answer(a, first, 2, "1");
            answer(b, second, 1, letter(second.items()[1], "丙") + letter(second.items()[1], "甲"));
            moveStart(exam, 35);
            assertFalse(call(b, SUBMIT, submit).success());
            var receipt = (Receipt) call(a, SUBMIT, submit).data();
            assertFalse(receipt.automatic());
            assertEquals(receipt, call(a, SUBMIT, submit).data());
            assertEquals(receipt, call(a, WAIT_ROOM, id).data());
            assertFalse(call(a, SAVE_ANSWER, new Answer(first.attempt(), first.session(),
                    first.items()[0].id(), 2, "")).success());
            assertFalse(call(t, RELEASE, id).success());
            assertTrue(call(b, LOGOUT, null).success());
            moveStart(exam, 121);
            var submissions = new SubmissionService(new Transactions(db), Clock.systemUTC(), uid -> false);
            submissions.collectDue();
            call(b, LOGIN, new Login(other, password));
            var auto = (Receipt) call(b, RECEIPT, id).data();
            assertTrue(auto.automatic() && auto.abnormal());
            Review mine = new Review(exam, student, Filter.ALL, 0);
            assertNull(call(a, REVIEW, mine).data());
            assertFalse(call(a, RELEASE, id).success());
            assertFalse(call(a, STATS, new Monitor(exam, 0)).success());
            var stats = (Details) call(t, STATS, new Monitor(exam, 0)).data();
            assertTrue(stats.title().contains("应考 3  实考 2  缺考 1"));
            assertTrue(stats.title().contains("最高 8.00  最低 4.00  平均 6.00"));
            assertTrue(Arrays.stream(stats.lines()).anyMatch(line -> line.contains("第 2 题  满分 4  均分 3.00")));
            assertTrue(Arrays.stream(stats.lines()).anyMatch(line -> line.contains("离线异常")));
            assertTrue(call(t, REVIEW, mine).success());
            assertTrue(call(t, RELEASE, id).success());
            assertFalse(call(t, RELEASE, id).success());
            assertFalse(call(b, REVIEW, mine).success());
            Details details = (Details) call(a, REVIEW, mine).data();
            assertEquals(3, details.lines().length);
            assertTrue(details.lines()[0].contains("正确答案 " + single));
            assertTrue(details.lines()[0].contains(single + ". 甲"));
            Details mistakes = (Details) call(a, REVIEW, new Review(exam, student, Filter.MISTAKES, 0)).data();
            assertEquals(1, mistakes.lines().length);
            assertTrue(mistakes.lines()[0].contains("得分 2.00/4（部分得分）"));
            assertTrue(mistakes.title().contains("多选 2.00/4"));
            var blanks = (Details) call(b, REVIEW, new Review(exam, other, Filter.BLANK, 0)).data();
            assertEquals(2, blanks.lines().length);
            assertTrue(Arrays.stream(blanks.lines()).allMatch(line -> line.contains("作答 未答")));
            assertTrue(blanks.title().contains("多选 4.00/4"));
            assertEquals(receipt, call(a, RECEIPT, id).data());
        }
    }

    @Test void emptyExamAndOtherTeacher() throws Exception {
        activate(student);
        long exam = started();
        moveStart(exam, 121);
        var results = new ResultService(new Transactions(db), Clock.systemUTC());
        var stats = results.stats(owner, exam, 0);
        assertTrue(stats.title().contains("实考 0  缺考 1  暂无数据"));
        assertThrows(BusinessException.class, () -> results.stats(owner + 1, exam, 0));
        assertThrows(BusinessException.class, () -> results.release(owner + 1, exam));
        results.release(owner, exam);
    }

    @Test void restartCollectsBlankPaperAndKeepsReceipt() throws Exception {
        activate(student);
        long exam = started();
        var login = new Login(student, password);
        long uid = accounts.login(login).id();
        var tx = new Transactions(db);
        var sheet = new AttemptService(tx, Clock.systemUTC()).enter(uid, exam, login.device());
        server.close();
        moveStart(exam, 121);
        var results = new ResultService(tx, Clock.systemUTC());
        assertTrue(exams.hasActiveExam());
        assertThrows(BusinessException.class, () -> results.release(owner, exam));
        server = new ExamServer("127.0.0.1", 0, db);
        var stats = results.stats(owner, exam, 0);
        assertFalse(server.hasActiveExam());
        assertTrue(stats.lines()[0].contains("白卷"));
        assertTrue(stats.title().contains("实考 1  缺考 0"));
        var submissions = new SubmissionService(tx, Clock.systemUTC(), user -> false);
        var receipt = submissions.receipt(uid, exam);
        assertTrue(receipt.abnormal());
        assertEquals(receipt, submissions.submit(uid, exam, login.device(), new Submit(sheet.attempt(), sheet.session())));
    }

    @Test void failedMarkRollsBackAndConcurrentCollectionCommitsOnce() throws Exception {
        activate(student);
        long exam = started();
        var login = new Login(student, password);
        long uid = accounts.login(login).id();
        var tx = new Transactions(db);
        var attempts = new AttemptService(tx, Clock.systemUTC());
        var sheet = attempts.enter(uid, exam, login.device());
        var input = new Submit(sheet.attempt(), sheet.session());
        attempts.save(uid, exam, login.device(), new Answer(sheet.attempt(), sheet.session(),
                sheet.items()[2].id(), 1, "1"));
        server.close();
        moveStart(exam, 35);
        var service = new SubmissionService(tx, Clock.systemUTC(), who -> true);
        try (var c = db.open();
             var fault = c.prepareStatement("UPDATE attempt_item SET earned=? WHERE id=?");
             var count = c.prepareStatement("SELECT COUNT(earned) FROM attempt_item WHERE attempt_id=?")) {
            // 让最后一项的防重复写入检查失败，确认前两项没有单独提交。
            fault.setInt(1, 0);
            fault.setLong(2, sheet.items()[2].id());
            assertEquals(1, fault.executeUpdate());
            assertThrows(IllegalStateException.class, () -> service.submit(uid, exam, login.device(), input));
            assertNull(service.receipt(uid, exam));
            count.setLong(1, sheet.attempt());
            try (var rows = count.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(1, rows.getInt(1));
            }
            fault.setNull(1, java.sql.Types.DECIMAL);
            fault.executeUpdate();
        }
        moveStart(exam, 121);
        var pool = Executors.newFixedThreadPool(3);
        var barrier = new CyclicBarrier(3);
        Callable<Receipt> manual = () -> {
            barrier.await();
            return service.submit(uid, exam, login.device(), input);
        };
        try {
            var first = pool.submit(manual);
            var second = pool.submit(manual);
            var scan = pool.submit(() -> {
                barrier.await();
                service.collectDue();
                return service.receipt(uid, exam);
            });
            assertEquals(first.get(), second.get());
            assertEquals(first.get(), scan.get());
            assertTrue(first.get().automatic());
            assertFalse(first.get().abnormal());
        } finally {
            pool.shutdownNow();
        }
        try (var c = db.open(); var check = c.prepareStatement("""
                SELECT a.score,SUM(i.earned),COUNT(i.earned) FROM attempt a JOIN attempt_item i ON i.attempt_id=a.id
                WHERE a.id=? AND a.state='SUBMITTED' GROUP BY a.id,a.score
                """)) {
            check.setLong(1, sheet.attempt());
            try (var rows = check.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(4, rows.getInt(1));
                assertEquals(rows.getBigDecimal(1), rows.getBigDecimal(2));
                assertEquals(3, rows.getInt(3));
                assertFalse(rows.next());
            }
        }
    }

    @Test void previewPaginatesLongQuestionsAndKeepsTheSameSelection() throws Exception {
        activate(student);
        db.checkSchema();
        var option = "选".repeat(149);
        for (int i = 0; i < 12; i++) {
            bank.save(owner, new Question(0, owner, course, "第一章", "集合", SINGLE,
                    "题".repeat(398) + i, option + "甲", option + "乙", option + "丙", option + "丁",
                    "B", "析".repeat(300), 3, Source.PRIVATE, true, true, 0), true);
        }
        var rule = new Rules(course, Source.PRIVATE, "", "集合", "", new Quota(12, 2),
                new Quota(0, 0), new Quota(0, 0), 24, new Targets("集合:12", "60", "5", "", "", "", ""));
        try (var t = connect()) {
            call(t, LOGIN, new Login(teacher, password));
            var ids = new HashSet<Long>();
            var page = (Preview) call(t, GENERATE, rule).data();
            assertEquals(12, page.size());
            assertTrue(page.report().contains("综合评分 95.00"));
            for (int index = 0; index < 12; index += 5) {
                if (index > 0) page = (Preview) call(t, PREVIEW_PAGE, new Id(index)).data();
                assertEquals(Math.min(5, 12 - index), page.rows().length);
                for (Question q : page.rows()) assertTrue(ids.add(q.id()));
            }
            assertFalse(call(t, PREVIEW_PAGE, new Id(12)).success());
            var id = (Id) call(t, SAVE_DRAFT, new Text("长题干预览")).data();
            exams.publish(owner, exams.check(owner, plan(id.id(), "", "")), id.id());
            moveStart(id.id(), 1);
            assertTrue(server.hasActiveExam());
            try (var a = connect()) {
                call(a, LOGIN, new Login(student, password));
                var first = (Sheet) call(a, ENTER, id).data();
                assertEquals(12, first.count());
                assertEquals(10, first.items().length);
                var next = new Page(first.attempt(), first.session(), 10);
                var last = (Sheet) call(a, SHEET_PAGE, next).data();
                assertEquals(2, last.items().length);
                assertEquals(11, last.items()[0].number());
                answer(a, last, 1, "B");
                var saved = (Sheet) call(a, SHEET_PAGE, next).data();
                assertEquals("B", saved.items()[1].answer());
                assertFalse(call(a, SHEET_PAGE, new Page(first.attempt(), first.session(), 12)).success());
            }
        }
    }

    @Test void advancedPreviewAndArchiveStayWithinTeacherAndStudentPermissions() throws Exception {
        activate(student);
        activate(other);
        accounts.createTeacher(teacher + "B", "教师乙", password);
        try (var a = connect(); var b = connect(); var t = connect(); var foreign = connect()) {
            call(t, LOGIN, new Login(teacher, password));
            call(foreign, LOGIN, new Login(teacher + "B", password));
            call(a, LOGIN, new Login(student, password));
            call(b, LOGIN, new Login(other, password));
            for (var kind : Kind.values()) {
                for (int i = 0; i < 2; i++) bank.save(owner, question(kind, Source.PRIVATE, "原题"), true);
            }
            var goals = new Targets("集合:3", "55", "5", "0,0,100,0,0", "第一章:100", "集合,线程", "100");
            var rule = new Rules(course, Source.MIXED, "", "集合", "", rules().single(),
                    rules().multiple(), rules().judge(), 10, goals);
            assertFalse(call(a, GENERATE, rule).success());
            assertFalse(call(t, OPTIMIZE, null).success());
            var preview = (Preview) call(t, GENERATE, rule).data();
            assertEquals(3, preview.size());
            assertTrue(preview.report().contains("综合评分 87.50"));
            assertTrue(((Preview) call(t, OPTIMIZE, null).data()).report().contains("综合评分 87.50"));
            var id = (Id) call(t, SAVE_DRAFT, new Text("进阶组卷")).data();
            long exam = id.id();
            assertFalse(call(t, ARCHIVE, id).success());
            exams.publish(owner, exams.check(owner, plan(exam, "", "")), exam);
            assertEquals("WAITING", ((Exams) call(a, EXAMS, null).data()).rows()[0].state());
            moveStart(exam, 1);
            assertEquals("RUNNING", ((Exams) call(b, EXAMS, null).data()).rows()[0].state());
            var first = (Sheet) call(a, ENTER, id).data();
            var second = (Sheet) call(b, ENTER, id).data();
            try (var c = db.open(); var change = c.prepareStatement(
                    "UPDATE question SET stem='修改后',answer_key='B',revision=revision+1 WHERE owner_id=? AND kind='SINGLE'")) {
                change.setLong(1, owner);
                assertEquals(2, change.executeUpdate());
            }
            answer(a, first, 0, letter(first.items()[0], "甲"));
            answer(b, second, 0, letter(second.items()[0], "甲"));
            moveStart(exam, 35);
            assertTrue(call(a, SUBMIT, new Submit(first.attempt(), first.session())).success());
            assertTrue(call(b, SUBMIT, new Submit(second.attempt(), second.session())).success());
            moveStart(exam, 121);
            assertEquals("ENDED", ((Exams) call(t, EXAMS, null).data()).rows()[0].state());
            assertFalse(call(t, RELEASE, id).success());
            var stats = (Details) call(t, STATS, new Monitor(exam, 0)).data();
            assertTrue(stats.title().contains("最低 2.00"));
            assertTrue(stats.canRelease());
            assertEquals("REVIEWING", ((Exams) call(t, EXAMS, null).data()).rows()[0].state());
            assertTrue(call(t, RELEASE, id).success());
            assertFalse(call(foreign, ARCHIVE, id).success());
            assertFalse(call(foreign, HISTORY, id).success());
            assertFalse(call(a, ARCHIVE, id).success());
            assertTrue(call(t, ARCHIVE, id).success());
            assertFalse(call(t, ARCHIVE, id).success());
            assertFalse(call(t, RELEASE, id).success());
            assertFalse(((Details) call(t, STATS, new Monitor(exam, 0)).data()).canRelease());
            assertEquals("ARCHIVED", ((Exams) call(a, EXAMS, null).data()).rows()[0].state());
            assertFalse(call(a, ENTER, id).success());
            assertFalse(call(a, HISTORY, id).success());
            var sheet = (Details) call(a, REVIEW, new Review(exam, student, Filter.ALL, 0)).data();
            assertTrue(sheet.lines()[0].contains("原题"));
            assertTrue(sheet.lines()[0].contains("得分 2.00/2"));
            var history = (Classes) call(t, HISTORY, id).data();
            assertEquals(5, history.names().length);
            assertTrue(history.names()[4].contains("归档"));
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
        try (var session = db.open()) {
            var c = session;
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
