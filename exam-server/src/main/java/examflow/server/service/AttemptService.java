package examflow.server.service;

import examflow.common.ExamData.Kind;
import examflow.common.Taking;
import examflow.common.Taking.*;
import examflow.server.dao.AttemptDao;
import examflow.server.dao.AttemptDao.*;
import examflow.server.dao.ExamDao;

import java.time.*;
import java.util.*;
import java.util.function.LongPredicate;

public record AttemptService(Transactions tx, Clock clock) {
    public void checkDevice(long user, String device) {
        if (device == null || !device.matches("[a-f0-9-]{36}")) throw new BusinessException("设备标识无效。");
        if (tx.run(c -> new AttemptDao(c).differentDevice(user, device, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)))) {
            throw new BusinessException("考试进行中，请使用原设备续考。");
        }
    }

    private long start(Access access) {
        return access.start().toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    private long deadline(Access access) {
        return start(access) + access.duration() * 60_000L;
    }

    private void check(Access access, Attempt attempt, String device) {
        if (access == null) throw new BusinessException("不在本场名单内或场次不可用。");
        long now = clock.millis();
        if (now < start(access)) throw new BusinessException("尚未开考，不能获取试题。");
        if (now >= deadline(access)) throw new BusinessException("考试已截止。");
        if (attempt == null && now >= start(access) + access.late() * 60_000L) {
            throw new BusinessException("已超过首次入场时限。");
        }
        if (attempt != null && (!attempt.device().equals(device) || !"ANSWERING".equals(attempt.state()))) {
            throw new BusinessException("设备不符或答卷已提交。");
        }
    }

    public Sheet enter(long user, long exam, String device) {
        return tx.run(c -> {
            var dao = new AttemptDao(c);
            Access access = dao.access(exam, user);
            Attempt attempt = access == null ? null : dao.lock(access.member());
            check(access, attempt, device);
            if (attempt == null) {
                long id = dao.create(access, device, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
                arrange(dao, id, access.paper());
            } else {
                dao.renew(attempt.id());
            }
            Attempt active = dao.lock(access.member());
            return page(dao, active, deadline(access), 0);
        });
    }

    private void arrange(AttemptDao dao, long id, long paper) {
        var groups = new EnumMap<Kind, List<Source>>(Kind.class);
        for (Source source : dao.sources(paper)) {
            groups.computeIfAbsent(source.kind(), key -> new ArrayList<>()).add(source);
        }
        int number = 0;
        for (var group : groups.values()) {
            Collections.shuffle(group);
            for (Source source : group) {
                var letters = new ArrayList<>(List.of("A", "B", "C", "D"));
                if (source.shuffle()) Collections.shuffle(letters);
                String order = source.kind() == Kind.JUDGE ? "" : String.join("", letters);
                dao.add(id, source.id(), ++number, order);
            }
        }
    }

    private Sheet page(AttemptDao dao, Attempt attempt, long deadline, int offset) {
        var items = dao.items(attempt.id(), 0);
        if (offset < 0 || offset >= items.size()) throw new BusinessException("题目位置无效。");
        return new Sheet(attempt.id(), attempt.version(), deadline, items.size(),
                items.stream().skip(offset).limit(10).toArray(Item[]::new));
    }

    private Attempt current(AttemptDao dao, Access access, String device, long id, int version) {
        Attempt active = access == null ? null : dao.lock(access.member());
        check(access, active, device);
        if (active == null || active.id() != id || active.version() != version) {
            throw new BusinessException("答卷会话已失效，请重新入场。");
        }
        return active;
    }

    public Sheet more(long user, long exam, String device, Page request) {
        return tx.run(c -> {
            var dao = new AttemptDao(c);
            Access access = dao.access(exam, user);
            var active = current(dao, access, device, request.attempt(), request.session());
            return page(dao, active, deadline(access), request.offset());
        });
    }

    public Ack save(long user, long exam, String device, Answer input) {
        return tx.run(c -> {
            var dao = new AttemptDao(c);
            current(dao, dao.access(exam, user), device, input.attempt(), input.session());
            var rows = dao.items(input.attempt(), input.item());
            if (input.item() <= 0 || rows.size() != 1) throw new BusinessException("题项不属于当前答卷。");
            Item item = rows.get(0);
            if (input.revision() <= 0 || !Taking.valid(item.kind(), input.value())) {
                throw new BusinessException("答案或版本无效。");
            }
            if (input.revision() <= item.revision()) {
                boolean conflict = input.revision() == item.revision() && !input.value().equals(item.answer());
                return new Ack(item.id(), item.revision(), item.answer(), conflict);
            }
            dao.save(item.id(), input.value(), input.revision());
            return new Ack(item.id(), input.revision(), input.value(), false);
        });
    }

    public Report monitor(long teacher, Monitor request, LongPredicate online) {
        long exam = request.exam();
        if (request.offset() < 0) throw new BusinessException("监考位置无效。");
        return tx.run(c -> {
            var header = new ExamDao(c).header(exam, teacher, false);
            if (header == null || !"PUBLISHED".equals(header.state())) throw new BusinessException("请选择本人已发布的考试。");
            var rows = new AttemptDao(c).progress(exam);
            int entered = 0, offline = 0, submitted = 0;
            List<String> lines = new ArrayList<>();
            for (var row : rows) {
                boolean connected = online.test(row.student());
                String state = "未入场";
                if (row.state() != null) {
                    entered++;
                    if (!connected) offline++;
                    if ("SUBMITTED".equals(row.state())) {
                        state = "已交卷";
                        submitted++;
                    } else state = "答题中";
                }
                lines.add(row.login() + " " + row.name() + "  " + state + (connected ? " 在线 " : " 离线 ")
                        + (row.count() == 0 ? "" : row.answered() + "/" + row.count()));
            }

            return new Report(rows.size(), entered, submitted, offline,
                    lines.stream().skip(request.offset()).limit(100).toArray(String[]::new));
        });
    }
}
