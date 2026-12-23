package examflow.server.service;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static examflow.common.ExamData.Kind.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ScoringQuestionTest {
    @Test void multipleChoiceUsesSetsAndExactHalfPoints() {
        var q = ScoringQuestion.of(MULTIPLE, 4, "ABC", "ABCD");
        assertEquals(BigDecimal.valueOf(4), q.score("CBA"));
        assertEquals(BigDecimal.valueOf(2), q.score("AB"));
        assertEquals(BigDecimal.valueOf(2), q.score("A"));
        assertEquals(BigDecimal.ZERO, q.score("ABD"));
        assertEquals(BigDecimal.ZERO, q.score(""));
        assertEquals(new BigDecimal("1.5"), ScoringQuestion.of(MULTIPLE, 3, "ABC", "DCBA").score("B"));
    }

    @Test void exactAnswersRespectPersonalOrder() {
        var q = ScoringQuestion.of(SINGLE, 3, "A", "BCAD");
        assertEquals(BigDecimal.valueOf(3), q.score("C"));
        assertEquals(BigDecimal.ZERO, q.score("A"));
        var judge = ScoringQuestion.of(JUDGE, 1, "0", "");
        assertEquals(BigDecimal.ONE, judge.score("0"));
        assertEquals(BigDecimal.ZERO, judge.score("1"));
        assertEquals(BigDecimal.ZERO, judge.score(""));
    }
}
