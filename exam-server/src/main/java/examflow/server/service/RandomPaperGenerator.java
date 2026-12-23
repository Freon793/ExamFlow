package examflow.server.service;

import examflow.common.ExamData.*;
import java.util.*;

public final class RandomPaperGenerator implements PaperGenerator {
    @Override public List<Question> generate(Rules rules, List<Question> available) {
        BankService.checkText(rules.course(), "课程", 64);
        if (rules.source() == null || rules.chapter() == null || rules.chapter().length() > 64) {
            throw new BusinessException("题源或章节无效。");
        }
        Set<String> required = names(rules.required());
        Set<String> excluded = names(rules.excluded());
        if (!Collections.disjoint(required, excluded)) {
            throw new BusinessException("必考与排除知识点冲突。");
        }

        List<Kind> slots = new ArrayList<>();
        Map<Kind, List<Question>> buckets = new EnumMap<>(Kind.class);
        int total = 0;
        for (Kind kind : Kind.values()) {
            Quota quota = rules.quota(kind);
            if (quota == null || quota.count() < 0 || quota.count() > 200 || quota.points() < 0
                    || quota.points() > 1000 || quota.count() > 0 && quota.points() == 0) {
                throw new BusinessException("每类题量限 0 至 200 道，已选题型每题限 1 至 1000 分。");
            }
            total += quota.count() * quota.points();
            slots.addAll(Collections.nCopies(quota.count(), kind));
            buckets.put(kind, new ArrayList<>());
        }
        if (total <= 0 || total != rules.total()) throw new BusinessException("题型分值合计 " + total + "，请核对总分。");
        if (required.size() > slots.size()) throw new BusinessException("必考知识点数超过总题量。");

        Set<Long> seen = new HashSet<>();
        for (Question q : available) {
            if (q.enabled() && !excluded.contains(q.topic()) && seen.add(q.id())) buckets.get(q.kind()).add(q);
        }
        for (Kind kind : Kind.values()) {
            var bucket = buckets.get(kind);
            int missing = rules.quota(kind).count() - bucket.size();
            if (missing > 0) throw new BusinessException(kind.label + "题缺 " + missing + " 道。");
            Collections.shuffle(bucket);
        }

        // 一个题位只承担一个必考点。若已被占用，尝试把原知识点调往另一种题型。
        Map<String, Set<Kind>> choices = new LinkedHashMap<>();
        for (String topic : required) {
            var kinds = EnumSet.noneOf(Kind.class);
            for (Kind kind : Kind.values()) {
                if (buckets.get(kind).stream().anyMatch(q -> q.topic().equals(topic))) kinds.add(kind);
            }
            choices.put(topic, kinds);
        }
        String[] assigned = new String[slots.size()];
        for (String topic : required) {
            if (!assign(topic, slots, choices, assigned, new boolean[slots.size()])) {
                throw new BusinessException("题型配额下无法覆盖必考知识点 " + topic + "，请检查题源与配额。");
            }
        }
        Question[] result = new Question[slots.size()];
        for (int i = 0; i < slots.size(); i++) {
            if (assigned[i] == null) continue;
            var bucket = buckets.get(slots.get(i));
            String topic = assigned[i];
            result[i] = bucket.stream().filter(q -> q.topic().equals(topic)).findFirst().orElseThrow();
            bucket.remove(result[i]);
        }
        for (int i = 0; i < slots.size(); i++) {
            var bucket = buckets.get(slots.get(i));
            if (result[i] == null) result[i] = bucket.remove(bucket.size() - 1);
        }
        return List.of(result);
    }

    private boolean assign(String topic, List<Kind> slots, Map<String, Set<Kind>> choices,
                           String[] assigned, boolean[] visited) {
        for (int i = 0; i < slots.size(); i++) {
            if (visited[i] || !choices.get(topic).contains(slots.get(i))) continue;
            visited[i] = true;
            if (assigned[i] == null || assign(assigned[i], slots, choices, assigned, visited)) {
                assigned[i] = topic;
                return true;
            }
        }
        return false;
    }

    static Set<String> names(String input) {
        if (input == null || input.length() > 2048) throw new BusinessException("列表格式错误或超过 2048 字符。");
        Set<String> values = new LinkedHashSet<>();
        if (input.isBlank()) return values;
        for (String item : input.split("[,，]", -1)) {
            BankService.checkText(item.strip(), "列表项", 64);
            values.add(item.strip());
        }
        return values;
    }
}
