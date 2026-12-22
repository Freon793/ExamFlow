package examflow.server;

import examflow.common.Message;
import examflow.common.Message.*;
import examflow.common.ObjectChannel;
import examflow.server.dao.AccountMapper;
import examflow.server.dao.Database;
import examflow.server.net.ExamServer;
import examflow.server.service.AccountService;
import examflow.server.service.BusinessException;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.jdbc.ScriptRunner;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.IOException;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** 仅在显式传入独立测试库配置时执行，所有账号均为临时生成。 */
@EnabledIfSystemProperty(named = "examflow.testConfig", matches = ".+")
@Timeout(45)
class AccountIntegrationTest {
    private final String suffix = UUID.randomUUID().toString().substring(0, 12);
    private final String group = "演示班" + suffix;
    private final String student = "00" + suffix;
    private final String teacher = "T" + suffix;
    private final String password = UUID.randomUUID().toString();
    private Database db;
    private AccountService accounts;
    private ExamServer server;
    private String code;

    @BeforeEach void setUp() throws Exception {
        Properties properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(System.getProperty("examflow.testConfig")))) {
            properties.load(reader);
        }
        db = new Database(properties);
        try (var session = db.sessions().openSession();
             var script = Resources.getResourceAsReader("schema.sql")) {
            var connection = session.getConnection();
            assertEquals("examflow_test", connection.getCatalog(), "集成测试仅允许使用 examflow_test");
            var runner = new ScriptRunner(connection);
            runner.setStopOnError(true);
            runner.setLogWriter(null);
            runner.runScript(script);
        }
        accounts = new AccountService(db.sessions());
        accounts.addClass(group);
        accounts.createTeacher(teacher, "教师甲", password);
        code = accounts.enroll(student, "学生甲", group);
        server = new ExamServer("127.0.0.1", 0, accounts);
    }

    @AfterEach void tearDown() throws Exception {
        if (server != null) server.close();
        if (db == null) return;
        try (var database = db; var session = database.sessions().openSession(true)) {
            var connection = session.getConnection();
            if (!"examflow_test".equals(connection.getCatalog())) return;
            try (var users = connection.prepareStatement("DELETE FROM user_account WHERE login_name IN (?, ?)");
                 var groups = connection.prepareStatement("DELETE FROM class_group WHERE name = ?")) {
                users.setString(1, teacher);
                users.setString(2, student);
                users.executeUpdate();
                groups.setString(1, group);
                groups.executeUpdate();
            }
        }
    }

    private ObjectChannel connect() throws IOException {
        Socket socket = new Socket("127.0.0.1", server.port());
        socket.setSoTimeout(12_000);
        return new ObjectChannel(socket);
    }

    private Message call(ObjectChannel client, long id, Type type, Payload data) throws IOException {
        client.send(Message.request(id, type, data));
        Message response = client.receive();
        assertEquals(Type.RESPONSE, response.type());
        assertEquals(id, response.requestId());
        return response;
    }

    @Test void activationRaceHasOneWinnerAndSurvivesRestart() throws Exception {
        String anotherPassword = UUID.randomUUID().toString();
        var threads = Executors.newFixedThreadPool(2);
        try (var a = connect(); var b = connect()) {
            var barrier = new CyclicBarrier(2);
            var first = threads.submit(() -> {
                barrier.await();
                return call(a, 1, Type.ACTIVATE, new Activation(student, "学生甲", code, password));
            });
            var second = threads.submit(() -> {
                barrier.await();
                return call(b, 1, Type.ACTIVATE, new Activation(student, "学生甲", code, anotherPassword));
            });
            boolean won = first.get().success();
            assertNotEquals(won, second.get().success());
            assertFalse(call(a, 2, Type.ACTIVATE, new Activation(student, "学生甲", code, password)).success());
            try (var session = db.sessions().openSession()) {
                var row = session.getMapper(AccountMapper.class).find(student);
                assertNull(row.activationHash());
                assertEquals("ACTIVE", row.status());
                assertNotEquals(password, row.passwordHash());
            }
            server.close();
            server = new ExamServer("127.0.0.1", 0, new AccountService(db.sessions()));
            try (var c = connect()) {
                assertFalse(call(c, 1, Type.LOGIN, new Login(student, won ? anotherPassword : password)).success());
                var login = call(c, 2, Type.LOGIN, new Login(student, won ? password : anotherPassword));
                assertTrue(login.success());
                assertEquals(student, ((Profile) login.data()).loginName());
            }
        } finally {
            threads.shutdownNow();
        }
    }

    @Test void twoRolesStayIndependentAndReplacementKeepsNewSession() throws Exception {
        accounts.activate(new Activation(student, "学生甲", code, password));
        try (var t = connect(); var s = connect(); var replacement = connect()) {
            assertFalse(call(t, 1, Type.CLASS_LIST, null).success());
            t.send(Message.request(2, Type.LOGIN, new Login(teacher, password)));
            s.send(Message.request(1, Type.LOGIN, new Login(student, password)));
            assertEquals(Role.TEACHER, ((Profile) t.receive().data()).role());
            Profile profile = (Profile) s.receive().data();
            assertEquals(Role.STUDENT, profile.role());
            assertEquals(group, profile.className());
            assertEquals(2, server.online());
            assertFalse(call(s, 2, Type.CLASS_LIST, null).success());
            assertFalse(call(s, 3, Type.CLASS_LIST, new Profile(1, teacher, "伪造", Role.TEACHER, null)).success());
            var classes = (Classes) call(t, 3, Type.CLASS_LIST, null).data();
            assertTrue(java.util.List.of(classes.names()).contains(group));
            assertTrue(call(replacement, 1, Type.LOGIN, new Login(student, password)).success());
            assertEquals(Type.REPLACED, s.receive().type());
            assertThrows(IOException.class, s::receive);
            assertTrue(call(t, 4, Type.LOGOUT, null).success());
            assertFalse(call(t, 5, Type.PROFILE, null).success());
            t.close();
            assertEquals(profile, call(replacement, 2, Type.PROFILE, null).data());
            assertEquals(1, server.online());
        }
    }

    @Test void invalidInputsDoNotConsumeCodeOrBreakConnection() throws Exception {
        assertThrows(BusinessException.class, () -> accounts.addClass(group));
        assertThrows(BusinessException.class, () -> accounts.enroll(student, "学生甲", group));
        assertThrows(BusinessException.class, () -> accounts.enroll("x", "学生甲", group + "不存在"));
        try (var session = db.sessions().openSession()) {
            var row = session.getMapper(AccountMapper.class).find(student);
            assertNull(row.passwordHash());
            assertNotEquals(code, row.activationHash());
        }
        try (var s = connect()) {
            assertFalse(call(s, 1, Type.LOGIN, new Login(student, password)).success());
            assertFalse(call(s, 2, Type.LOGIN, null).success());
            assertFalse(call(s, 3, Type.ACTIVATE, new Login(teacher, password)).success());
            assertFalse(call(s, 4, Type.ACTIVATE, new Activation(student, "误填", code, password)).success());
            assertFalse(call(s, 5, Type.ACTIVATE, new Activation(student, "学生甲", "错码", password)).success());
            assertFalse(call(s, 6, Type.ACTIVATE, new Activation("unknown" + suffix, "学生甲", code, password)).success());
            assertFalse(call(s, 7, Type.ACTIVATE, new Activation(student, "学生甲", code, "short")).success());
            assertTrue(call(s, 8, Type.ACTIVATE, new Activation(student, "学生甲", code, password)).success());
            assertTrue(call(s, 9, Type.HEARTBEAT, null).success());
            try (var session = db.sessions().openSession(true);
                 var query = session.getConnection().prepareStatement(
                         "UPDATE user_account SET status='DISABLED' WHERE login_name=?")) {
                query.setString(1, student);
                assertEquals(1, query.executeUpdate());
            }
            assertFalse(call(s, 10, Type.LOGIN, new Login(student, password)).success());
        }
    }
}
