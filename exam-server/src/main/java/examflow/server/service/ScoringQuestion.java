package examflow.server.service;

import examflow.common.ExamData.Kind;
import java.math.BigDecimal;

/** 先把快照答案换成考生看到的字母，再按题型评分。 */
public abstract class ScoringQuestion {
    private final BigDecimal points;
    private final String key;

    private ScoringQuestion(int points, String key) {
        this.points = BigDecimal.valueOf(points);
        this.key = key;
    }

    public static ScoringQuestion of(Kind kind, int points, String key, String order) {
        return switch (kind) {
            case SINGLE -> new Exact(points, displayKey(key, order));
            case JUDGE -> new Exact(points, key);
            case MULTIPLE -> new Multiple(points, displayKey(key, order));
        };
    }

    public static String displayKey(String key, String order) {
        if (order.isEmpty()) return key;
        var result = new StringBuilder();
        for (int i = 0; i < order.length(); i++) {
            if (key.indexOf(order.charAt(i)) >= 0) result.append((char) ('A' + i));
        }
        return result.toString();
    }

    public final BigDecimal score(String answer) {
        if (answer.isEmpty()) return BigDecimal.ZERO;
        return grade(answer, key, points);
    }

    protected abstract BigDecimal grade(String answer, String key, BigDecimal points);

    private static final class Exact extends ScoringQuestion {
        Exact(int points, String key) { super(points, key); }

        @Override protected BigDecimal grade(String answer, String key, BigDecimal points) {
            return key.equals(answer) ? points : BigDecimal.ZERO;
        }
    }

    private static final class Multiple extends ScoringQuestion {
        Multiple(int points, String key) { super(points, key); }

        @Override protected BigDecimal grade(String answer, String key, BigDecimal points) {
            if (answer.chars().distinct().count() != answer.length()
                    || !answer.chars().allMatch(ch -> key.indexOf(ch) >= 0)) return BigDecimal.ZERO;
            return answer.length() == key.length() ? points : points.divide(BigDecimal.valueOf(2));
        }
    }
}
