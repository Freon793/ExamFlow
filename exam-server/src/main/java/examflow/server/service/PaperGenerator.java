package examflow.server.service;

import examflow.common.ExamData.Question;
import examflow.common.ExamData.Rules;
import java.util.List;

public interface PaperGenerator {
    record Selection(List<Question> selected, double score, String report) {}

    Selection generate(Rules rules, List<Question> available);
}
