package examflow.server.service;

import examflow.common.ExamData.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static examflow.common.ExamData.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class PaperEvaluationTest {
    private final RandomPaperGenerator generator = new RandomPaperGenerator();

    private Question question(long id, Kind kind, String chapter, String topic, int level) {
        return new Question(id, 1, "Java", chapter, topic, kind, "题" + id, "甲", "乙", "丙", "丁",
                "A", "", level, Source.PRIVATE, false, true, 1);
    }

    private Rules rules(Targets goals, int singles, int multiples) {
        return new Rules("Java", Source.MIXED, "", "", "", new Quota(singles, 2),
                new Quota(multiples, 4), new Quota(0, 0), singles * 2 + multiples * 4, goals);
    }

    @Test void reproducesDesignExampleWithWeightedDifficultyAndCoverageGap() {
        var goals = new Targets("", "55", "5", "", "", "A,B,C,D,E", "90");
        var rules = new Rules("Java", Source.MIXED, "", "", "", new Quota(3, 3),
                new Quota(1, 7), new Quota(1, 4), 20, goals);
        var result = new PaperEvaluation(rules).evaluate(List.of(
                question(1, SINGLE, "一", "A", 3), question(2, SINGLE, "一", "B", 3),
                question(3, SINGLE, "一", "C", 3), question(4, MULTIPLE, "二", "D", 4),
                question(5, JUDGE, "二", "A", 3)));
        assertEquals(95, result.score(), 1e-8);
        assertTrue(result.report().contains("实际 57.00%"));
        assertTrue(result.report().contains("差额 -10.00 个百分点"));
    }

    @Test void distributionsUsePointsAndIncludeUnspecifiedChapters() {
        var goals = new Targets("", "", "", "50,0,0,0,50", "第一章:100", "", "");
        var result = generator.generate(rules(goals, 2, 1), List.of(
                question(1, SINGLE, "第一章", "甲", 1), question(2, SINGLE, "第一章", "乙", 1),
                question(3, MULTIPLE, "第二章", "丙", 5)));
        assertEquals(75, result.score(), 1e-8);
        assertTrue(result.report().contains("未指定"));
    }

    @Test void localReplacementChoosesTheBetterOfTwoSingleQuestions() {
        var goals = new Targets("", "90", "0", "", "", "", "");
        var result = generator.generate(rules(goals, 1, 0), List.of(
                question(1, SINGLE, "一", "甲", 1), question(2, SINGLE, "二", "乙", 5)));
        assertEquals(2, result.selected().get(0).id());
        assertEquals(100, result.score(), 1e-8);
    }

    @Test void minimumUsesDistinctQuestionsAndSurvivesOptimization() {
        var goals = new Targets("甲:2,乙:1", "90", "", "", "", "", "");
        var pool = List.of(question(1, SINGLE, "一", "甲", 1), question(2, MULTIPLE, "二", "甲", 1),
                question(3, SINGLE, "一", "乙", 1), question(4, SINGLE, "一", "丙", 5),
                question(5, MULTIPLE, "二", "丙", 5));
        for (int i = 0; i < 10; i++) {
            var result = generator.generate(rules(goals, 2, 1), pool);
            assertEquals(Set.of(1L, 2L, 3L), new HashSet<>(result.selected().stream().map(Question::id).toList()));
        }
        assertThrows(BusinessException.class, () -> generator.generate(rules(goals, 1, 2), pool));
    }

    @Test void largestPaperKeepsAllSixHundredIdsUnique() {
        var goals = new Targets("甲:600", "50", "0", "", "", "", "");
        var quota = new Quota(200, 1);
        var rules = new Rules("Java", Source.MIXED, "", "", "", quota, quota, quota, 600, goals);
        var pool = new ArrayList<Question>();
        for (Kind kind : Kind.values()) {
            for (int i = 0; i < 200; i++) pool.add(question(pool.size() + 1, kind, "一", "甲", 3));
        }
        var result = generator.generate(rules, pool);
        assertEquals(600, result.selected().stream().map(Question::id).distinct().count());
        assertEquals(100, result.score());
    }

    @Test void rejectsMalformedGoalsInsteadOfSilentlyChangingThem() {
        for (Targets goals : List.of(
                new Targets("甲:1,甲:2", "", "", "", "", "", ""),
                new Targets("", "101", "", "", "", "", ""),
                new Targets("", "", "5", "", "", "", ""),
                new Targets("", "", "", "10,20,30,20,10", "", "", ""),
                new Targets("", "", "", "", "第一章:80", "", ""),
                new Targets("", "", "", "", "", "甲", ""))) {
            assertThrows(BusinessException.class, () -> generator.generate(rules(goals, 1, 0),
                    List.of(question(1, SINGLE, "一", "甲", 1))));
        }
    }
}
