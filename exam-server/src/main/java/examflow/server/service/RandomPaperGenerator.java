package examflow.server.service;

import examflow.common.ExamData.*;
import java.util.*;

public final class RandomPaperGenerator implements PaperGenerator {
    private static final int CANDIDATES = 5;
    private static final int SWAPS = 10;

    @Override public Selection generate(Rules rules, List<Question> available) {
        var evaluation = new PaperEvaluation(rules);
        var minimum = PaperEvaluation.pairs(rules.targets().minimums(), false);
        for (String name : names(rules.required())) minimum.putIfAbsent(name, 1);
        var excluded = names(rules.excluded());
        if (!Collections.disjoint(minimum.keySet(), excluded)) {
            throw new BusinessException("必考与排除知识点冲突。");
        }
        var buckets = pool(rules, available, excluded);
        var slots = new ArrayList<Kind>();
        for (Kind kind : Kind.values()) slots.addAll(Collections.nCopies(rules.quota(kind).count(), kind));
        if (minimum.values().stream().mapToInt(Integer::intValue).sum() > slots.size()) {
            throw new BusinessException("必考知识点最低题量合计超过试卷题数。");
        }
        var capacity = new HashMap<String, Map<Kind, Integer>>();
        for (String name : minimum.keySet()) capacity.put(name, new EnumMap<>(Kind.class));
        for (var bucket : buckets.values()) {
            for (Question q : bucket) {
                if (capacity.containsKey(q.topic())) capacity.get(q.topic()).merge(q.kind(), 1, Integer::sum);
            }
        }
        var topics = new ArrayList<>(minimum.keySet());
        topics.sort(Comparator.comparingInt(t -> capacity.get(t).values().stream().mapToInt(Integer::intValue).sum()));
        Selection best = null;
        var scores = new StringJoiner("  ");
        // 无软目标时，任意一份满足硬约束的试卷均可直接预览。
        for (int i = 0; i < CANDIDATES; i++) {
            Collections.shuffle(slots);
            String[] assigned = new String[slots.size()];
            for (String topic : topics) {
                for (int n = 0; n < minimum.get(topic); n++) {
                    if (!assign(topic, slots, capacity, assigned, EnumSet.noneOf(Kind.class))) {
                        throw new BusinessException("题型配额下无法覆盖必考知识点 " + topic
                                + "，请增加对应题源或降低最低题量。");
                    }
                }
            }
            // 还原本轮占用的知识点容量，下一轮可重新分配题型。
            for (int j = 0; j < assigned.length; j++) {
                if (assigned[j] != null) capacity.get(assigned[j]).merge(slots.get(j), 1, Integer::sum);
            }
            var paper = draw(buckets, slots, assigned);
            var quality = improve(paper, buckets, minimum, evaluation);
            if (!evaluation.hasGoals()) return new Selection(List.copyOf(paper), quality.score(), quality.report());
            scores.add(String.format(Locale.ROOT, "%.2f", quality.score()));
            if (best == null || quality.score() > best.score()) {
                best = new Selection(List.copyOf(paper), quality.score(), quality.report());
            }
        }
        return new Selection(best.selected(), best.score(), "五份候选评分  " + scores + "\n" + best.report());
    }

    private Map<Kind, List<Question>> pool(Rules rules, List<Question> available, Set<String> excluded) {
        BankService.checkText(rules.course(), "课程", 64);
        if (rules.source() == null || rules.chapter() == null || rules.chapter().length() > 64) {
            throw new BusinessException("题源或章节无效。");
        }
        Map<Kind, List<Question>> buckets = new EnumMap<>(Kind.class);
        int total = 0;
        for (Kind kind : Kind.values()) {
            Quota quota = rules.quota(kind);
            if (quota == null || quota.count() < 0 || quota.count() > 200 || quota.points() < 0
                    || quota.points() > 1000 || quota.count() > 0 && quota.points() == 0) {
                throw new BusinessException("每类题量限 0 至 200 道，已选题型每题限 1 至 1000 分。");
            }
            total += quota.count() * quota.points();
            buckets.put(kind, new ArrayList<>());
        }
        if (total <= 0 || total != rules.total()) throw new BusinessException("题型分值合计 " + total + "，请核对总分。");

        Set<Long> seen = new HashSet<>();
        for (Question q : available) {
            if (q.enabled() && q.course().equals(rules.course()) && !excluded.contains(q.topic())
                    && (rules.chapter().isEmpty() || rules.chapter().equals(q.chapter()))
                    && (rules.source() == Source.MIXED || rules.source() == q.scope())
                    && seen.add(q.id())) buckets.get(q.kind()).add(q);
        }
        for (Kind kind : Kind.values()) {
            var bucket = buckets.get(kind);
            int missing = rules.quota(kind).count() - bucket.size();
            if (missing > 0) throw new BusinessException(kind.label + "题缺 " + missing + " 道。");
        }
        return buckets;
    }

    // 一个知识点在某题型上最多使用该桶中的实际题数。满员时把旧需求移往别的题型。
    private boolean assign(String topic, List<Kind> slots, Map<String, Map<Kind, Integer>> capacity,
                           String[] assigned, Set<Kind> visited) {
        var left = capacity.get(topic);
        for (Kind kind : slots) {
            if (left.getOrDefault(kind, 0) == 0 || !visited.add(kind)) continue;
            for (int j = 0; j < slots.size(); j++) {
                if (slots.get(j) != kind || topic.equals(assigned[j])) continue;
                String old = assigned[j];
                if (old != null && !assign(old, slots, capacity, assigned, visited)) continue;
                if (old != null) capacity.get(old).merge(kind, 1, Integer::sum);
                left.merge(kind, -1, Integer::sum);
                assigned[j] = topic;
                return true;
            }
        }
        return false;
    }

    private List<Question> draw(Map<Kind, List<Question>> buckets, List<Kind> slots, String[] assigned) {
        var paper = new ArrayList<Question>();
        for (Kind kind : Kind.values()) {
            var pool = new ArrayList<>(buckets.get(kind));
            Collections.shuffle(pool);
            int free = 0;
            for (int i = 0; i < slots.size(); i++) {
                if (slots.get(i) != kind) continue;
                String topic = assigned[i];
                if (topic == null) {
                    free++;
                } else {
                    var q = pool.stream().filter(row -> topic.equals(row.topic())).findFirst().orElseThrow();
                    paper.add(q);
                    pool.remove(q);
                }
            }
            paper.addAll(pool.subList(0, free));
        }
        return paper;
    }

    private PaperEvaluation.Result improve(List<Question> paper, Map<Kind, List<Question>> buckets,
                                            Map<String, Integer> minimum, PaperEvaluation evaluation) {
        var best = evaluation.evaluate(paper);
        var used = new HashSet<Long>();
        var counts = new HashMap<String, Integer>();
        for (Question q : paper) {
            used.add(q.id());
            counts.merge(q.topic(), 1, Integer::sum);
        }
        var random = java.util.concurrent.ThreadLocalRandom.current();
        for (int i = 0; i < SWAPS && best.score() < 100; i++) {
            int index = random.nextInt(paper.size());
            var old = paper.get(index);
            var alternatives = buckets.get(old.kind()).stream()
                    .filter(q -> !used.contains(q.id()))
                    .filter(q -> q.topic().equals(old.topic())
                            || counts.get(old.topic()) > minimum.getOrDefault(old.topic(), 0)).toList();
            if (alternatives.isEmpty()) continue;
            var next = alternatives.get(random.nextInt(alternatives.size()));
            paper.set(index, next);
            var result = evaluation.evaluate(paper);
            if (result.score() > best.score()) {
                best = result;
                used.remove(old.id());
                used.add(next.id());
                counts.merge(old.topic(), -1, Integer::sum);
                counts.merge(next.topic(), 1, Integer::sum);
            } else paper.set(index, old);
        }
        return best;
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
