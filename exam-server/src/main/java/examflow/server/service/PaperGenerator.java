package examflow.server.service;

import examflow.common.ExamData.Question;
import examflow.common.ExamData.Rules;
import java.util.List;

public interface PaperGenerator {
    List<Question> generate(Rules rules, List<Question> available);
}
