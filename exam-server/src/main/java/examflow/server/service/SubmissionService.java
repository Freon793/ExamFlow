package examflow.server.service;

import examflow.common.Results.*;
import examflow.server.dao.AttemptDao;
import examflow.server.dao.ResultDao;

import java.math.BigDecimal;
import java.time.*;
import java.util.function.LongPredicate;

public record SubmissionService(Transactions tx, Clock clock, LongPredicate online) {
    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    public Receipt receipt(long student, long exam) {
        return tx.run(c -> new ResultDao(c).receipt(exam, student));
    }

    public Receipt submit(long student, long exam, String device, Submit input) {
        return collect(student, exam, device, input);
    }

    // 每份答卷独立提交。某一份失败时继续处理同场其他人，下次扫描重试。
    public void collectDue() {
        try {
            var due = tx.run(c -> new ResultDao(c).due(now()));
            for (var row : due) {
                if (Thread.currentThread().isInterrupted()) return;
                try {
                    collect(row.student(), row.exam(), null, null);
                } catch (RuntimeException e) {
                    System.err.printf("场次 #%d 收卷失败，将重试 (%s)%n", row.exam(), e.getClass().getSimpleName());
                }
            }
        } catch (RuntimeException e) {
            System.err.println("扫描到期答卷失败，将重试 (" + e.getClass().getSimpleName() + ")");
        }
    }

    private Receipt collect(long student, long exam, String device, Submit input) {
        return tx.run(c -> {
            var attempts = new AttemptDao(c);
            var results = new ResultDao(c);
            // 与入场、暂存保持相同的锁顺序。等待锁的时间也计入考试用时。
            var access = attempts.access(exam, student, input != null);
            var attempt = access == null ? null : attempts.lock(access.member());
            if (attempt == null || "SUBMITTED".equals(attempt.state())) {
                Receipt saved = results.receipt(exam, student);
                if (input == null || (saved != null && saved.attempt() == input.attempt())) return saved;
                throw new BusinessException("无有效答卷。");
            }
            var time = now();
            var deadline = access.start().plusMinutes(access.duration());
            boolean automatic = !time.isBefore(deadline);
            if (input == null && !automatic) return null;
            if (input != null && (attempt.id() != input.attempt() || !attempt.device().equals(device)
                    || attempt.version() != input.session())) throw new BusinessException("答卷会话已失效。");
            if (!automatic && time.isBefore(access.start().plusMinutes(access.early()))) {
                throw new BusinessException("尚未到最早交卷时间。");
            }
            BigDecimal total = BigDecimal.ZERO;
            var marks = results.marks(attempt.id());
            if (marks.isEmpty()) throw new IllegalStateException("答卷缺少题项");
            for (var mark : marks) {
                var question = ScoringQuestion.of(mark.kind(), mark.points(), mark.key(), mark.order());
                BigDecimal earned = question.score(mark.answer());
                results.mark(mark.id(), earned);
                total = total.add(earned);
            }
            results.finish(attempt.id(), automatic ? deadline : time, automatic,
                    automatic && !online.test(student), total);
            return results.receipt(exam, student);
        });
    }
}
