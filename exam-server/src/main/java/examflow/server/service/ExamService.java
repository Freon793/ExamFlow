package examflow.server.service;

import examflow.common.ExamData.*;
import examflow.common.Message.Classes;
import examflow.common.Message.Profile;
import examflow.common.Message.Role;
import examflow.server.dao.AccountDao;
import examflow.server.dao.BankDao;
import examflow.server.dao.ExamDao;
import examflow.server.dao.AttemptDao;
import examflow.server.dao.ExamDao.Header;
import examflow.server.dao.ExamDao.Student;
import java.sql.Connection;

import java.time.*;
import java.util.*;

import static examflow.server.service.RandomPaperGenerator.names;

public final class ExamService {
    private final Transactions tx;
    private final PaperGenerator generator;
    private final Clock clock;

    public ExamService(Transactions tx, PaperGenerator generator, Clock clock) {
        this.tx = tx;
        this.generator = generator;
        this.clock = clock;
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    public record Candidate(Rules rules, List<Question> selected, double score, String report) {
        public Preview page(long offset) {
            if (offset < 0 || offset >= selected.size()) throw new BusinessException("预览位置无效。");
            Question[] rows = selected.stream().skip(offset).limit(5).toArray(Question[]::new);
            return new Preview(rules, rows, selected.size(), offset == 0 ? report : "");
        }
    }

    public record Confirmation(Plan plan, List<Student> members) {
        public Roster preview(long offset) {
            if (offset < 0 || offset >= members.size()) throw new BusinessException("名单位置无效。");
            // 限制单帧大小，班级人数多时分批预览。
            String[] labels = members.stream().skip(offset).limit(100).map(s -> s.loginName() + " " + s.name() + " " + s.className()
                    + ("PENDING".equals(s.status()) ? "（待激活）" : "")).toArray(String[]::new);
            int pending = (int) members.stream().filter(s -> "PENDING".equals(s.status())).count();
            return new Roster(labels, pending, members.size());
        }
    }

    public Candidate generate(long teacher, Rules rules) {
        if (rules.source() == null) throw new BusinessException("请选择题源。");
        var pool = tx.run(session -> new BankDao(session).pool(teacher, rules));
        var result = generator.generate(rules, pool);
        return new Candidate(rules, result.selected(), result.score(), result.report());
    }

    public Candidate optimize(long teacher, Candidate previous) {
        if (previous == null) throw new BusinessException("请先组卷。");
        var current = generate(teacher, previous.rules());
        return current.score() > previous.score() ? current : previous;
    }

    public long save(long teacher, Candidate candidate, String title) {
        return tx.run(c -> saveDraft(c, teacher, candidate, title, now()));
    }

    static long saveDraft(Connection session, long teacher, Candidate candidate, String title, LocalDateTime at) {
        BankService.checkText(title, "考试名称", 80);
        if (candidate == null) throw new BusinessException("请先生成并预览试卷。");
        var bank = new BankDao(session);
        var dao = new ExamDao(session);
        Rules rules = candidate.rules();
        dao.insertExam(teacher, bank.courseId(rules.course()), title);
        long examId = bank.lastId();
        dao.insertPaper(examId, rules.total(), rules + "\n" + candidate.report());
        long paperId = bank.lastId();
        int seq = 0;
        for (Question q : candidate.selected()) {
            int points = rules.quota(q.kind()).points();
            if (dao.copyItem(paperId, ++seq, points, teacher, q) != 1) {
                throw new BusinessException("题目已变更，请重新组卷。");
            }
        }
        dao.event(examId, teacher, at, "创建草稿", title);
        return examId;
    }

    public Confirmation check(long teacher, Plan plan) {
        return tx.run(session -> {
            draft(new ExamDao(session), teacher, plan.examId(), false);
            return confirm(session, plan, false);
        });
    }

    private Header draft(ExamDao dao, long teacher, long id, boolean lock) {
        Header header = dao.header(id, teacher, lock);
        if (header == null || !"DRAFT".equals(header.state())) {
            throw new BusinessException("只能发布本人尚未发布的草稿。");
        }
        return header;
    }

    private Confirmation confirm(Connection session, Plan plan, boolean lock) {
        checkTime(plan);
        Set<String> classes = names(plan.classes());
        Set<String> include = names(plan.include());
        Set<String> exclude = names(plan.exclude());
        if (!new AccountDao(session).listClasses().containsAll(classes)) {
            throw new BusinessException("班级不存在，请核对班级名称。");
        }
        Set<String> logins = new LinkedHashSet<>(include);
        logins.addAll(exclude);
        var rows = new ExamDao(session).students(classes, logins, lock);
        List<Student> members = new ArrayList<>();
        for (Student row : rows) {
            logins.remove(row.loginName());
            if (exclude.contains(row.loginName())) continue;
            if ("DISABLED".equals(row.status())) throw new BusinessException("请排除已禁用账号 " + row.loginName());
            members.add(row);
        }
        if (!logins.isEmpty()) throw new BusinessException("未知学号 " + logins.iterator().next());
        if (members.isEmpty()) throw new BusinessException("考试名单不能为空。");
        return new Confirmation(plan, List.copyOf(members));
    }

    private void checkTime(Plan plan) {
        if (plan.startAt() <= clock.millis() || plan.startAt() >= 253402300800000L) {
            throw new BusinessException("请选择未来的开考时间。");
        }
        if (plan.durationMin() <= 0 || plan.durationMin() > 1440 || plan.waitMin() < 0 || plan.waitMin() > 1440
                || plan.lateMin() <= 0 || plan.lateMin() > plan.durationMin()
                || plan.earlyMin() < 0 || plan.earlyMin() > plan.durationMin()) {
            throw new BusinessException("时长限 1 至 1440 分钟，候考提前量限 0 至 1440，入场及交卷时间须在考试时段内。");
        }
    }

    public boolean hasActiveExam() {
        return tx.run(c -> new ExamDao(c).hasActiveExam(now()));
    }

    public int publish(long teacher, Confirmation confirmed, long examId) {
        if (confirmed == null || confirmed.plan().examId() != examId) {
            throw new BusinessException("请先核对本场考试名单。");
        }
        return tx.run(session -> {
            var dao = new ExamDao(session);
            Header draft = draft(dao, teacher, examId, true);
            Plan plan = confirmed.plan();
            if (!confirmed.equals(confirm(session, plan, true))) {
                throw new BusinessException("名单或账号状态已变化，请重新核对。");
            }
            // 每题分值均为正。锁定版本仍然一致的来源题，少任意一题都会使总分不符。
            int sum = dao.items(draft.paperId()).stream().mapToInt(ExamDao.Item::points).sum();
            if (sum != draft.total()) throw new BusinessException("来源题已修改、停用或删除，请重新组卷。");
            for (Student student : confirmed.members()) dao.addMember(examId, student);
            checkTime(plan);
            LocalDateTime start = LocalDateTime.ofInstant(Instant.ofEpochMilli(plan.startAt()), ZoneOffset.UTC);
            if (dao.freeze(draft.paperId()) != 1 || dao.publish(plan, start) != 1) {
                throw new BusinessException("发布失败，草稿状态已改变。");
            }
            dao.event(examId, teacher, now(), "发布考试", "应考 " + confirmed.members().size() + " 人");
            return draft.version();
        });
    }

    public void cancel(long teacher, Cancel request) {
        BankService.checkText(request.reason(), "取消原因", 200);
        tx.run(session -> {
            var dao = new ExamDao(session);
            Header row = dao.header(request.examId(), teacher, true);
            if (row == null || !"PUBLISHED".equals(row.state())
                    || !row.startAt().toInstant(ZoneOffset.UTC).isAfter(clock.instant())
                    || dao.cancel(row.id(), request.reason()) != 1) {
                throw new BusinessException("只能在开考前取消本人已发布的考试。");
            }
            dao.event(row.id(), teacher, now(), "取消考试", request.reason());
            return null;
        });
    }

    public void archive(long teacher, long exam) {
        tx.run(c -> {
            var dao = new ExamDao(c);
            if (dao.archive(exam, teacher) != 1) throw new BusinessException("只能归档本人成绩已发布的考试。");
            dao.event(exam, teacher, now(), "归档", "只读");
            return null;
        });
    }

    public Classes history(long teacher, long exam) {
        return tx.run(c -> {
            var dao = new ExamDao(c);
            if (dao.header(exam, teacher, false) == null) throw new BusinessException("请选择本人的考试。");
            var lines = dao.history(exam);
            if (lines.isEmpty()) throw new BusinessException("该场次暂无变更记录。");
            return new Classes(lines.toArray(String[]::new));
        });
    }

    public Exams list(Profile user) {
        return tx.run(session -> new Exams(new ExamDao(session)
                .exams(user.id(), user.role() == Role.TEACHER, 0, now()).toArray(ExamInfo[]::new)));
    }

    public Room room(long student, long id, boolean entering) {
        return tx.run(session -> {
            var dao = new ExamDao(session);
            Student member = dao.member(id, student);
            var exams = dao.exams(student, false, id, now());
            if (member == null || exams.isEmpty()) throw new BusinessException("不在本场名单内或场次不可用。");
            ExamInfo exam = exams.get(0);
            var access = new AttemptDao(session);
            var info = access.access(id, student);
            if (info == null) throw new BusinessException("场次不可用。");
            if (access.lock(info.member()) == null) checkEntry(exam, clock.millis(), entering);
            else if (clock.millis() >= exam.startAt() + exam.durationMin() * 60_000L) {
                throw new BusinessException("考试已截止。");
            }
            return new Room(exam, member.loginName(), member.name(), member.className());
        });
    }

    static void checkEntry(ExamInfo exam, long now, boolean entering) {
        long elapsed = now - exam.startAt();
        if (elapsed >= exam.durationMin() * 60_000L) throw new BusinessException("考试已截止。");
        if (elapsed >= exam.lateMin() * 60_000L) throw new BusinessException("已超过首次入场时限。");
        if (entering && elapsed < 0) throw new BusinessException("尚未开考，不能获取试题。");
        if (elapsed < -exam.waitMin() * 60_000L) throw new BusinessException("候考室尚未开放。");

    }
}
