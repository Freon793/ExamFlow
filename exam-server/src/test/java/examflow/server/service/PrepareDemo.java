package examflow.server.service;

import examflow.common.ExamData.*;
import examflow.server.dao.*;

import java.nio.file.*;
import java.sql.Connection;
import java.time.*;
import java.util.*;

/** 独立演示数据工具，随源码交付，不打入正式服务端。 */
public final class PrepareDemo {
    private static final String COURSE = "数据库原理";
    private static final String TEACHER = "shenlan";
    private static final String PENDING = "251451081603";
    private static final String[][] STUDENTS = {
            {"251451081501", "林知夏"}, {"251451081502", "陈亦舟"}, {"251451081503", "陆思齐"},
            {"251451081601", "许嘉宁"}, {"251451081602", "方沐阳"}, {PENDING, "宋清禾"}
    };

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("请传入演示库配置文件路径。");
        var config = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(args[0]))) {
            config.load(reader);
        }
        var db = new Database(config);
        db.checkSchema();
        var questions = readQuestions();
        var credentials = Path.of("runtime", "demo-accounts.txt");
        Files.createDirectories(credentials.getParent());
        try (var c = db.open()) {
            if (!"examflow_demo".equals(c.getCatalog())) throw new IllegalStateException("仅允许写入 examflow_demo。");
            c.setAutoCommit(false);
            try {
                var accounts = new AccountDao(c);
                var bank = new BankDao(c);
                if (!accounts.listClasses().isEmpty() || !bank.courses().isEmpty() || accounts.find(TEACHER) != null) {
                    throw new IllegalStateException("请使用空演示库，已有数据不会被覆盖。");
                }
                var logins = new ArrayList<String>();
                seedAccounts(accounts, logins);
                long owner = accounts.find(TEACHER).id();
                seedQuestions(bank, owner, questions);
                saveDraft(c, bank, owner);
                Files.write(credentials, logins, StandardOpenOption.CREATE_NEW);
                c.commit();
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        }
        System.out.println("演示数据已提交。账号和一次性激活码见 " + credentials);
    }

    private static void seedAccounts(AccountDao accounts, List<String> logins) {
        String teacherPassword = Secrets.newCode();
        accounts.addTeacher(TEACHER, "沈岚", Secrets.hash(teacherPassword));
        logins.add("沈岚  " + TEACHER + "  密码 " + teacherPassword);
        accounts.addClass("软工2515班");
        accounts.addClass("软工2516班");
        for (String[] row : STUDENTS) {
            String id = row[0], name = row[1];
            String group = "软工25" + id.substring(8, 10) + "班";
            String code = Secrets.newCode();
            String hash = Secrets.hash(code);
            if (accounts.addStudent(id, name, group, hash) != 1) throw new IllegalStateException("班级不存在");
            String prefix = group + "  " + name + "  " + id;
            if (PENDING.equals(id)) {
                logins.add(prefix + "  未激活，激活码 " + code);
            } else {
                String password = Secrets.newCode();
                if (accounts.activate(accounts.find(id).id(), hash, Secrets.hash(password)) != 1) {
                    throw new IllegalStateException("演示账号激活失败");
                }
                logins.add(prefix + "  密码 " + password);
            }
        }
    }

    private static List<Question> readQuestions() throws Exception {
        var result = new ArrayList<Question>();
        var stems = new HashSet<String>();
        var rows = Files.readAllLines(Path.of("demo", "questions.tsv"));
        for (int i = 1; i < rows.size(); i++) {
            var v = rows.get(i).split("\t", -1);
            if (v.length != 11 || !stems.add(v[4])) throw new IllegalArgumentException("题库行异常 " + (i + 1));
            Kind kind = Kind.valueOf(v[0]);
            for (int j = 5; j <= 8; j++) if (v[j].isEmpty()) v[j] = null;
            var question = new Question(0, 0, COURSE, v[1], v[2], kind, v[4], v[5], v[6], v[7], v[8],
                    v[9], v[10], Integer.parseInt(v[3]), Source.PRIVATE, kind != Kind.JUDGE, true, 1);
            BankService.validate(question);
            result.add(question);
        }
        return result;
    }

    private static void seedQuestions(BankDao bank, long teacher, List<Question> questions) {
        bank.addCourse(COURSE);
        long course = bank.courseId(COURSE);
        for (var q : questions) {
            bank.ensureTopic(course, q.chapter(), q.topic());
            bank.create(teacher, bank.lastId(), q);
        }
    }

    private static void saveDraft(Connection c, BankDao bank, long teacher) {
        var rules = new Rules(COURSE, Source.PRIVATE, "", "事务特性,封锁协议,视图,参照完整性", "",
                new Quota(2, 3), new Quota(2, 5), new Quota(2, 2), 20,
                new Targets("", "45", "5", "", "事务管理:25,并发控制:25,查询与视图:25,数据完整性:25", "", ""));
        var selection = new RandomPaperGenerator().generate(rules, bank.pool(teacher, rules));
        var candidate = new ExamService.Candidate(rules, selection.selected(), selection.score(), selection.report());
        ExamService.saveDraft(c, teacher, candidate, "数据库原理随堂测验", LocalDateTime.now(ZoneOffset.UTC));
    }
}
