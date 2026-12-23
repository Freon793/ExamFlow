package examflow.server.service;

import examflow.common.ExamData.*;
import java.util.*;

import static examflow.server.service.RandomPaperGenerator.names;

/** 在同一题池的所有候选间复用解析后的指标。计算损失时各指标均归一化到 [0,1]。 */
final class PaperEvaluation {
    record Result(double score, String report) {}

    private final Rules rules;
    private final Double difficulty;
    private final double tolerance;
    private final Map<String, Integer> levels = new LinkedHashMap<>();
    private final Map<String, Integer> chapters;
    private final Set<String> topics;
    private final double coverage;

    PaperEvaluation(Rules rules) {
        this.rules = rules;
        Targets t = rules.targets();
        if (t == null) throw new BusinessException("请提供组卷目标。");
        for (String field : new String[]{t.minimums(), t.difficulty(), t.tolerance(), t.levels(),
                t.chapters(), t.topics(), t.coverage()}) {
            if (field == null || field.length() > 512) throw new BusinessException("进阶规则每项限 512 字符。");
        }
        difficulty = t.difficulty().isBlank() ? null : (double) percent(t.difficulty());
        tolerance = t.tolerance().isBlank() ? 0 : percent(t.tolerance());
        if (difficulty == null && !t.tolerance().isBlank()) throw new BusinessException("请同时指定难度目标。");
        if (!t.levels().isBlank()) {
            String[] values = t.levels().split("[,，]", -1);
            if (values.length != 5) throw new BusinessException("请按 1 至 5 级输入五档分值占比。");
            for (int i = 0; i < values.length; i++) levels.put(String.valueOf(i + 1), percent(values[i].strip()));
            checkSum(levels);
        }
        chapters = pairs(t.chapters(), true);
        checkSum(chapters);
        topics = names(t.topics());
        if (topics.isEmpty() != t.coverage().isBlank()) throw new BusinessException("覆盖知识点和覆盖率须一起填写。");
        coverage = topics.isEmpty() ? 0 : percent(t.coverage());
    }

    boolean hasGoals() {
        return difficulty != null || !levels.isEmpty() || !chapters.isEmpty() || !topics.isEmpty();
    }

    private static int percent(String text) {
        if (!text.matches("[0-9]{1,3}") || Integer.parseInt(text) > 100) {
            throw new BusinessException("请输入 0 到 100 的整数百分比，不加百分号。");
        }
        return Integer.parseInt(text);
    }

    private static void checkSum(Map<String, Integer> distribution) {
        if (!distribution.isEmpty() && distribution.values().stream().mapToInt(Integer::intValue).sum() != 100) {
            throw new BusinessException("难度分布和章节分值占比各自须合计 100%。");
        }
    }

    static Map<String, Integer> pairs(String input, boolean percentage) {
        Map<String, Integer> result = new LinkedHashMap<>();
        if (input.isBlank()) return result;
        for (String pair : input.split("[,，]", -1)) {
            String[] parts = pair.split("[:：]", -1);
            if (parts.length != 2) throw new BusinessException("请按 名称:数值 输入，用逗号分隔。");
            String name = parts[0].strip();
            BankService.checkText(name, "名称", 64);
            String value = parts[1].strip();
            if (!percentage && !value.matches("[1-9][0-9]{0,2}")) throw new BusinessException("最低题量须为正整数，最多三位。");
            if (result.put(name, percentage ? percent(value) : Integer.parseInt(value)) != null) {
                throw new BusinessException("规则名称重复：" + name);
            }
        }
        return result;
    }

    private static String line(String name, double target, double actual) {
        return String.format(Locale.ROOT, "%s  目标 %.2f%%  实际 %.2f%%  差额 %+.2f 个百分点%n",
                name, target, actual, actual - target);
    }

    private double distribution(String label, Map<String, Integer> target, Map<String, Integer> points,
                                StringBuilder out) {
        double delta = 0;
        int rest = rules.total();
        for (var entry : target.entrySet()) {
            int value = points.getOrDefault(entry.getKey(), 0);
            rest -= value;
            double actual = value * 100.0 / rules.total();
            out.append(line(label + entry.getKey(), entry.getValue(), actual));
            delta += Math.abs(actual - entry.getValue());
        }
        double other = rest * 100.0 / rules.total();
        if (rest > 0) out.append(line(label + "（未指定）", 0, other));
        return (delta + other) / 200;
    }

    Result evaluate(List<Question> questions) {
        int weighted = 0;
        var byLevel = new HashMap<String, Integer>();
        var byChapter = new HashMap<String, Integer>();
        var covered = new HashSet<String>();
        for (Question q : questions) {
            int points = rules.quota(q.kind()).points();
            weighted += (20 * q.level() - 10) * points;
            byLevel.merge(String.valueOf(q.level()), points, Integer::sum);
            byChapter.merge(q.chapter(), points, Integer::sum);
            if (topics.contains(q.topic())) covered.add(q.topic());
        }
        var out = new StringBuilder();
        var losses = new DoubleSummaryStatistics();
        double actual = weighted / (double) rules.total();
        if (difficulty != null) {
            out.append(line("综合难度", difficulty, actual)).append("允许偏差 ").append(tolerance).append(" 个百分点\n");
            losses.accept(Math.max(0, Math.abs(actual - difficulty) - tolerance) / 100);
        } else out.append(String.format(Locale.ROOT, "综合难度 %.2f%%%n", actual));
        if (!levels.isEmpty()) losses.accept(distribution("难度档 ", levels, byLevel, out));
        if (!chapters.isEmpty()) losses.accept(distribution("章节 ", chapters, byChapter, out));
        if (!topics.isEmpty()) {
            double ratio = 100.0 * covered.size() / topics.size();
            out.append(line("指定知识点覆盖率", coverage, ratio));
            losses.accept(Math.max(0, coverage - ratio) / 100);
        }
        double score = 100 * (1 - losses.getAverage());
        out.append(losses.getCount() == 0 ? "未设软目标，按硬约束随机抽取。"
                : String.format(Locale.ROOT, "综合评分 %.2f / 100", score));
        return new Result(score, out.toString());
    }
}
