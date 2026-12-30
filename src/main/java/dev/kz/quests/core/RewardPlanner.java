package dev.kz.quests.core;

import java.util.*;

/** Decides who is owed what. Command text is stored with everything but {player} filled in. */
public final class RewardPlanner {
    private RewardPlanner() {}

    /** @param kind unique per quest and player, e.g. "milestone:50", "completion", "top:1" */
    public record Reward(UUID quest, UUID player, String kind, List<String> commands,
                         long created, long expires) {}

    public record Rules(Map<Integer, List<String>> milestones, boolean milestonesToAllOnline,
                        List<String> completion, long minContribution,
                        Map<Integer, List<String>> top, long expiryMillis) {}

    public static List<Reward> milestone(Quest q, int percent, Rules rules, Collection<UUID> online, long now) {
        List<String> commands = rules.milestones().getOrDefault(percent, List.of());
        if (commands.isEmpty()) return List.of();
        Map<UUID, Long> scores = new LinkedHashMap<>();
        Map<UUID, Integer> ranks = new HashMap<>();
        int rank = 0;
        for (Contribution c : q.ranking()) {
            scores.put(c.player(), c.score());
            ranks.put(c.player(), ++rank);
        }
        Collection<UUID> players = rules.milestonesToAllOnline() ? online : scores.keySet();
        List<Reward> out = new ArrayList<>();
        for (UUID p : players) {
            out.add(reward(q, p, "milestone:" + percent, commands, scores.getOrDefault(p, 0L),
                    ranks.getOrDefault(p, 0), percent, rules, now));
        }
        return out;
    }

    public static List<Reward> completion(Quest q, Rules rules, long now) {
        List<Reward> out = new ArrayList<>();
        int rank = 0;
        for (Contribution c : q.ranking()) {
            rank++;
            if (c.score() < rules.minContribution()) continue;
            if (!rules.completion().isEmpty()) {
                out.add(reward(q, c.player(), "completion", rules.completion(), c.score(), rank, 100, rules, now));
            }
            List<String> top = rules.top().getOrDefault(rank, List.of());
            if (!top.isEmpty()) {
                out.add(reward(q, c.player(), "top:" + rank, top, c.score(), rank, 100, rules, now));
            }
        }
        return out;
    }

    private static Reward reward(Quest q, UUID player, String kind, List<String> commands, long score,
                                 int rank, int milestone, Rules rules, long now) {
        List<String> filled = commands.stream().map(c -> c
                .replace("{uuid}", player.toString())
                .replace("{quest_id}", q.id().toString())
                .replace("{score}", Long.toString(score))
                .replace("{rank}", Integer.toString(rank))
                .replace("{milestone}", Integer.toString(milestone))
                .replace("{progress}", Long.toString(q.progress()))
                .replace("{target}", Long.toString(q.target()))).toList();
        long expires = rules.expiryMillis() <= 0 ? 0 : now + rules.expiryMillis();
        return new Reward(q.id(), player, kind, filled, now, expires);
    }
}
