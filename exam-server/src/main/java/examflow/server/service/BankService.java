package examflow.server.service;

import examflow.common.ExamData.*;
import examflow.server.dao.BankMapper;
import java.util.List;
import java.util.function.Function;

public final class BankService {
    private final Transactions tx;

    public BankService(Transactions tx) {
        this.tx = tx;
    }

    private <T> T run(Function<BankMapper, T> work) {
        return tx.run(session -> work.apply(session.getMapper(BankMapper.class)));
    }

    public void addCourse(String name) {
        checkText(name, "课程名", 64);
        run(mapper -> {
            if (mapper.courseId(name) != null) throw new BusinessException("课程已存在。");
            mapper.addCourse(name);
            return null;
        });
    }

    public List<String> courses() {
        return run(BankMapper::courses);
    }

    public Questions search(long teacher, Search filter) {
        if (filter.keyword() == null || filter.keyword().length() > 400 || filter.offset() < 0) {
            throw new BusinessException("关键词或分页位置无效。");
        }
        List<Question> rows = run(mapper -> mapper.search(teacher, filter));
        return new Questions(rows.stream().limit(10).toArray(Question[]::new), rows.size() > 10);
    }

    public Question get(long teacher, long id) {
        Question q = run(mapper -> mapper.find(teacher, id));
        if (q == null) throw new BusinessException("题目不存在或不可见。");
        return q;
    }

    public long save(long teacher, Question q, boolean create) {
        validate(q);
        return run(mapper -> {
            Long course = mapper.courseId(q.course());
            if (course == null) throw new BusinessException("课程不存在，请先在服务端建课。");
            mapper.ensureTopic(course, q.chapter(), q.topic());
            long topic = mapper.lastId();
            if (create) {
                mapper.create(teacher, topic, q);
                return mapper.lastId();
            }
            requireUpdated(mapper.edit(teacher, topic, q));
            return q.id();
        });
    }

    public void change(long teacher, Change input, boolean delete) {
        var change = new Change(input.id(), input.revision(), !delete && input.enabled());
        requireUpdated(run(mapper -> mapper.change(teacher, change, delete)));
    }

    private static void requireUpdated(int rows) {
        if (rows != 1) throw new BusinessException("仅作者可维护本人试题。若题目已变更，请重新查询。");
    }

    static void checkText(String value, String label, int max) {
        if (value == null || value.isBlank() || value.length() > max || !value.equals(value.strip())
                || value.chars().anyMatch(Character::isISOControl)) {
            throw new BusinessException(label + "需为 1 至 " + max + " 个字符，不能含控制字符或首尾空格。");
        }
    }

    static void validate(Question q) {
        checkText(q.course(), "课程", 64);
        checkText(q.chapter(), "章节", 64);
        checkText(q.topic(), "知识点", 64);
        checkText(q.stem(), "题干", 400);
        checkText(q.answerKey(), "答案", 4);
        if (q.explanation() == null) throw new BusinessException("解析格式错误。");
        if (!q.explanation().isEmpty()) checkText(q.explanation(), "解析", 300);
        if (q.kind() == null || q.scope() == null || q.scope() == Source.MIXED || q.level() < 1 || q.level() > 5) {
            throw new BusinessException("请选择题型、私有或公共范围以及 1 至 5 级难度。");
        }
        String[] options = {q.optA(), q.optB(), q.optC(), q.optD()};
        if (q.kind() == Kind.JUDGE) {
            if (!q.answerKey().matches("[01]") || q.shuffleOk()) {
                throw new BusinessException("判断题答案只能是 1 或 0，不能打乱选项。");
            }
            for (String option : options) {
                if (option != null) throw new BusinessException("判断题不能带有选择项。");
            }
            return;
        }
        for (String option : options) checkText(option, "选项", 150);
        String key = q.answerKey();
        if (!key.matches("[A-D]+") || key.chars().distinct().count() != key.length()
                || (q.kind() == Kind.SINGLE ? key.length() != 1 : key.length() < 2)) {
            throw new BusinessException("单选填一个字母，多选填至少两个不同字母，范围 A 至 D。");
        }
    }
}
