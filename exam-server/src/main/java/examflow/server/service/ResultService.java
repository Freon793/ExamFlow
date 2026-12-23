package examflow.server.service;

import examflow.common.Message.Profile;
import examflow.common.Message.Role;
import examflow.common.Results.*;
import examflow.server.dao.ExamDao;
import examflow.server.dao.ResultDao;

import java.math.*;
import java.sql.Connection;
import java.time.*;
import java.util.*;

public record ResultService(Transactions tx, Clock clock) {
    private static final int PAGE = 10;

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private ExamDao.Header ready(Connection c, long teacher, long exam, boolean lock) {
        var header = new ExamDao(c).header(exam, teacher, lock);
        if (header == null || !Set.of("PUBLISHED", "REVIEWING", "RELEASED", "ARCHIVED").contains(header.state())) {
            throw new BusinessException("请选择本人已发布的考试。");
        }
        if (clock.instant().isBefore(header.startAt().plusMinutes(header.duration()).toInstant(ZoneOffset.UTC))) {
            throw new BusinessException("考试尚未截止。");
        }
        var results = new ResultDao(c);
        // 等待截止前尚未提交的入场事务，避免把正在创建答卷的考生算作缺考。
        if (lock) results.lockRoster(exam);
        if (results.pending(exam)) throw new BusinessException("仍有答卷待收，请稍后再试。");
        return header;
    }

    public void release(long teacher, long exam) {
        tx.run(c -> {
            ready(c, teacher, exam, true);
            if (new ResultDao(c).release(exam) != 1) throw new BusinessException("请先复核，已发布或归档的成绩无法再次发布。");
            new ExamDao(c).event(exam, teacher, now(), "发布成绩", "全场发布");
            return null;
        });
    }

    public Details stats(long teacher, long exam, int offset) {
        if (offset < 0) throw new BusinessException("分页位置无效。");
        return tx.run(c -> {
            var header = ready(c, teacher, exam, true);
            var dao = new ResultDao(c);
            if ("PUBLISHED".equals(header.state()) && dao.beginReview(exam) == 1) {
                new ExamDao(c).event(exam, teacher, now(), "开始复核", "");
            }
            var rows = dao.grades(exam);
            var lines = new ArrayList<String>();
            var scores = new ArrayList<BigDecimal>();
            for (var row : rows) {
                String name = row.login() + " " + row.name() + "  ";
                if (row.score() == null) {
                    lines.add(name + "缺考");
                    continue;
                }
                scores.add(row.score());
                lines.add(name + row.score() + " 分  " + ("AUTO".equals(row.method()) ? "到点收卷" : "主动交卷")
                        + (row.answered() == 0 ? " 白卷" : "") + (row.abnormal() ? " 离线异常" : ""));
            }
            for (var q : dao.averages(exam)) {
                lines.add("原卷第 " + q.number() + " 题  满分 " + q.points() + "  均分 "
                        + (q.average() == null ? "暂无数据" : q.average()) + "  失分人数 " + q.lost());
            }
            String phase = switch (header.state()) {
                case "ARCHIVED" -> "已归档";
                case "RELEASED" -> "成绩已发布";
                default -> "阅卷中";
            };
            String title = phase
                    + "  应考 " + rows.size() + "  实考 " + scores.size() + "  缺考 " + (rows.size() - scores.size());
            if (scores.isEmpty()) title += "  暂无数据";
            else {
                var sum = scores.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
                title += "  最高 " + Collections.max(scores) + "  最低 " + Collections.min(scores)
                        + "  平均 " + sum.divide(BigDecimal.valueOf(scores.size()), 2, RoundingMode.HALF_UP);
            }
            return new Details(title, lines.stream().skip(offset).limit(50).toArray(String[]::new),
                    (long) offset + 50 < lines.size(), Set.of("PUBLISHED", "REVIEWING").contains(header.state()));
        });
    }

    public Details review(Profile user, Review request) {
        if (request.filter() == null || request.offset() < 0 || request.exam() <= 0) throw new BusinessException("场次或分页位置无效。");
        return tx.run(c -> {
            long exam = request.exam();
            String login = request.login();
            if (user.role() == Role.TEACHER) {
                ready(c, user.id(), exam, false);
            } else {
                if (!user.loginName().equals(login)) throw new BusinessException("只能查询本人答卷。");
                var list = new ExamDao(c).exams(user.id(), false, exam, now());
                if (list.isEmpty() || !Set.of("RELEASED", "ARCHIVED").contains(list.get(0).state())) {
                    throw new BusinessException("成绩尚未发布或不在名单内。");
                }
            }
            var dao = new ResultDao(c);
            var grade = dao.grade(exam, login);
            if (grade == null) throw new BusinessException("未找到已交答卷，请核对学号或缺考情况。");
            var rows = dao.details(exam, login, request.filter(), request.offset(), PAGE + 1);
            String title = login + " " + grade.name() + "  总分 " + grade.score()
                    + (grade.abnormal() ? " 离线异常" : "");
            for (var part : dao.subtotals(exam, login)) {
                title += "  " + part.kind().label + " " + part.earned() + "/" + part.points();
            }
            return new Details(title, rows.stream().limit(PAGE).map(this::format).toArray(String[]::new),
                    rows.size() > PAGE, false);
        });
    }

    private String format(ResultDao.Detail row) {
        var line = new StringBuilder("第 " + row.number() + " 题  " + row.stem());
        for (int i = 0; i < row.options().length; i++) {
            line.append("\n").append((char) ('A' + i)).append(". ").append(row.options()[i]);
        }
        return line + "\n作答 " + (row.answer().isEmpty() ? "未答" : row.answer())
                + "  正确答案 " + ScoringQuestion.displayKey(row.key(), row.order())
                + "  得分 " + row.earned() + "/" + row.points()
                + (row.earned().signum() > 0 && row.earned().compareTo(BigDecimal.valueOf(row.points())) < 0
                    ? "（部分得分）" : "") + "  解析 " + row.explanation();
    }
}
