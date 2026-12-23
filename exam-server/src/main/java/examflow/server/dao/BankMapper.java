package examflow.server.dao;

import examflow.common.ExamData.*;
import java.util.List;

public interface BankMapper {
    void addCourse(String name);
    List<String> courses();
    Long courseId(String name);
    void ensureTopic(long course, String chapter, String name);
    long lastId();
    List<Question> search(long teacher, Search filter);
    Question find(long teacher, long id);
    List<Question> pool(long teacher, Rules rules);
    int create(long teacher, long topic, Question q);
    int edit(long teacher, long topic, Question q);
    int change(long teacher, Change change, boolean delete);
}
