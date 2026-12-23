package examflow.server.service;

import examflow.common.ExamData.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static examflow.common.ExamData.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class RandomPaperGeneratorTest {
    private final PaperGenerator generator = new RandomPaperGenerator();

    private Question question(long id, Kind kind, String topic, String key) {
        boolean judge = kind == JUDGE;
        return new Question(id, 1, "Java", "第1章", topic, kind, "试题" + id,
                judge ? null : "甲", judge ? null : "乙", judge ? null : "丙", judge ? null : "丁",
                key, "", 3, Source.PRIVATE, !judge, true, 1);
    }

    private Rules rules(String required, String excluded) {
        return new Rules("Java", Source.MIXED, "", required, excluded,
                new Quota(1, 2), new Quota(1, 4), new Quota(1, 4), 10);
    }

    @Test void validatesAnswersBeforeStorage() {
        for (String key : List.of("", "A", "AA", "AE", "ABCDA")) {
            assertThrows(BusinessException.class, () -> BankService.validate(question(1, MULTIPLE, "集合", key)));
        }
        assertThrows(BusinessException.class, () -> BankService.validate(question(1, SINGLE, "集合", "AB")));
        assertThrows(BusinessException.class, () -> BankService.validate(question(1, JUDGE, "集合", "A")));
        BankService.validate(question(1, MULTIPLE, "集合", "CBA"));
        BankService.validate(question(2, SINGLE, "集合", "A"));
        BankService.validate(question(3, JUDGE, "线程", "0"));
    }

    @Test void matchesRequiredTopicsEvenWhenGreedyChoiceWouldBlockAnotherTopic() {
        var pool = List.of(question(1, SINGLE, "集合", "A"), question(2, MULTIPLE, "集合", "AC"),
                question(3, SINGLE, "泛型", "B"), question(4, JUDGE, "线程", "0"));
        var result = generator.generate(rules("集合,泛型", ""), pool).selected();
        assertEquals(List.of(3L, 2L, 4L), result.stream().map(Question::id).toList());
    }

    @Test void drawsWithoutReplacementAndRespectsExclusions() {
        var pool = List.of(question(1, SINGLE, "集合", "A"), question(2, MULTIPLE, "集合", "AC"),
                question(3, SINGLE, "泛型", "B"), question(4, JUDGE, "线程", "0"),
                question(5, MULTIPLE, "线程", "BC"), question(6, JUDGE, "泛型", "1"));
        var rules = rules("集合", "线程");
        for (int i = 0; i < 30; i++) {
            var result = generator.generate(rules, pool).selected();
            assertEquals(3, result.stream().map(Question::id).distinct().count());
            assertEquals(Set.of(SINGLE, MULTIPLE, JUDGE), result.stream().map(Question::kind).collect(Collectors.toSet()));
            assertTrue(result.stream().noneMatch(q -> q.topic().equals("线程")));
            assertEquals(10, result.stream().mapToInt(q -> rules.quota(q.kind()).points()).sum());
        }
    }

    @Test void rejectsInsufficientDistinctQuestionsAndConflictingRules() {
        var q1 = question(1, SINGLE, "集合", "B");
        var q2 = question(2, SINGLE, "集合", "C");
        var rules = new Rules("Java", Source.MIXED, "", "", "", new Quota(3, 2),
                new Quota(0, 0), new Quota(0, 0), 6);
        var missing = assertThrows(BusinessException.class, () -> generator.generate(rules, List.of(q1, q2, q1)));
        assertEquals("单选题缺 1 道。", missing.getMessage());
        var conflict = assertThrows(BusinessException.class, () -> generator.generate(rules("集合", "集合"), List.of()));
        assertTrue(conflict.getMessage().contains("冲突"));
        var badSum = new Rules("Java", Source.MIXED, "", "", "", new Quota(2, 2),
                new Quota(0, 0), new Quota(0, 0), 5);
        assertThrows(BusinessException.class, () -> generator.generate(badSum, List.of(q1, q2)));
    }

    @Test void rosterPagesKeepWholeRosterCounts() {
        var rows = new java.util.ArrayList<examflow.server.dao.ExamDao.Student>();
        for (int i = 0; i < 101; i++) {
            rows.add(new examflow.server.dao.ExamDao.Student(i, "00" + i, "学生", "班级", i == 100 ? "PENDING" : "ACTIVE"));
        }
        var confirmation = new ExamService.Confirmation(null, rows);
        assertEquals(100, confirmation.preview(0).students().length);
        assertEquals(101, confirmation.preview(0).total());
        assertEquals(1, confirmation.preview(0).pending());
        assertEquals(1, confirmation.preview(100).students().length);
        assertThrows(BusinessException.class, () -> confirmation.preview(101));
    }

    @Test void waitingAndFirstEntryUseServerClockAndHalfOpenIntervals() {
        long start = 1_800_000L;
        var exam = new ExamInfo(1, "测试", "Java", "PUBLISHED", start, 120, 15, 30, 30, 10, 3, 1);
        assertThrows(BusinessException.class, () -> ExamService.checkEntry(exam, start - 900_001, false));
        ExamService.checkEntry(exam, start - 900_000, false);
        var early = assertThrows(BusinessException.class, () -> ExamService.checkEntry(exam, start - 1, true));
        assertTrue(early.getMessage().contains("尚未开考"));
        ExamService.checkEntry(exam, start + 1_799_999, false);
        assertThrows(BusinessException.class, () -> ExamService.checkEntry(exam, start + 1_800_000, false));
        assertThrows(BusinessException.class, () -> ExamService.checkEntry(exam, start + 7_200_000, false));
    }
}
