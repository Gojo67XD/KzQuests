package dev.kz.quests;

import dev.kz.quests.api.QuestCompleteEvent;
import dev.kz.quests.core.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.*;

/** Owns the quest on the main thread and persists every change. */
public final class QuestManager {
    /** Immutable view for placeholders, which may be requested from other threads. */
    public record View(QuestStatus status, long progress, long target, long remaining, List<Contribution> ranking) {
        static final View NONE = new View(null, 0, 0, 0, List.of());
    }

    private final KzQuestsPlugin plugin;
    private Quest quest;
    private volatile View view = View.NONE;
    private long lastTick = System.nanoTime();
    private long leftoverNanos;
    private int sinceSave;

    QuestManager(KzQuestsPlugin plugin) { this.plugin = plugin; }

    Quest quest() { return quest; }
    View view() { return view; }

    void restore(Quest loaded, long savedAt) {
        quest = loaded;
        lastTick = System.nanoTime();
        leftoverNanos = 0;
        if (quest != null && plugin.settings().countOfflineTime && quest.elapse(System.currentTimeMillis() - savedAt)) {
            persist(List.of());
            announce("failed");
        }
        refresh();
    }

    void tick() {
        advanceClock();
        if (quest != null && quest.status() == QuestStatus.RUNNING
                && ++sinceSave >= plugin.settings().saveIntervalSeconds) {
            persist(List.of());
        }
        refresh();
    }

    private void advanceClock() {
        long now = System.nanoTime();
        long nanos = now - lastTick + leftoverNanos;
        lastTick = now;
        leftoverNanos = nanos % 1_000_000;
        if (quest != null && quest.elapse(nanos / 1_000_000)) {
            persist(List.of());
            announce("failed");
        }
    }

    boolean start(long target, long duration) {
        if (quest != null && quest.status().active()) return false;
        quest = new Quest(UUID.randomUUID(), target, duration);
        lastTick = System.nanoTime();
        leftoverNanos = 0;
        persist(List.of());
        refresh();
        announce("start");
        return true;
    }

    boolean pause() {
        advanceClock();
        if (quest == null || !quest.pause()) return false;
        persist(List.of());
        refresh();
        announce("pause");
        return true;
    }

    boolean resume() {
        advanceClock();
        if (quest == null || !quest.resume()) return false;
        persist(List.of());
        refresh();
        announce("resume");
        return true;
    }

    boolean stop() {
        advanceClock();
        if (quest == null || !quest.stop()) return false;
        persist(List.of());
        refresh();
        announce("stopped");
        return true;
    }

    boolean setProgress(long amount) {
        advanceClock();
        if (quest == null || !quest.status().active()) return false;
        quest.setProgress(amount);
        evaluate();
        return true;
    }

    void bossDeath(UUID entity, long points, List<Quest.Name> eligible) {
        if (!plugin.ready()) {
            plugin.getLogger().warning("A boss died while the database was unavailable; it was not counted.");
            return;
        }
        advanceClock();
        if (quest != null && quest.recordDeath(entity, points, eligible)) evaluate();
    }

    /** Fires milestones and completion, then saves progress and rewards in one transaction. */
    private void evaluate() {
        long now = System.currentTimeMillis();
        List<UUID> online = Bukkit.getOnlinePlayers().stream().map(Player::getUniqueId).toList();
        List<Integer> crossed = quest.fireMilestones(plugin.settings().milestones);
        List<RewardPlanner.Reward> rewards = new ArrayList<>();
        for (int m : crossed) rewards.addAll(RewardPlanner.milestone(quest, m, plugin.settings().rules, online, now));
        boolean completed = quest.tryComplete();
        if (completed) rewards.addAll(RewardPlanner.completion(quest, plugin.settings().rules, now));
        persist(rewards);
        refresh();
        for (int m : crossed) announce("milestone", "milestone", m);
        if (completed) {
            announce("completed");
            Bukkit.getPluginManager().callEvent(new QuestCompleteEvent(quest.id(), quest.ranking().stream()
                    .map(c -> new QuestCompleteEvent.Contributor(c.player(), c.score())).toList()));
        }
    }

    void persist(List<RewardPlanner.Reward> rewards) {
        if (quest == null) return;
        sinceSave = 0;
        Quest.Snapshot snapshot = quest.drain();
        long now = System.currentTimeMillis();
        plugin.db().write("save quest progress", s -> {
            s.save(snapshot, rewards, now);
            return null;
        }, rewards.isEmpty() ? null : x -> plugin.main(() -> plugin.rewards().autoClaim(rewards)));
    }

    /** Final save on shutdown. */
    void flush() {
        long nanos = System.nanoTime() - lastTick;
        lastTick = System.nanoTime();
        if (quest != null) quest.elapse(nanos / 1_000_000);
        persist(List.of());
    }

    private void refresh() {
        view = quest == null ? View.NONE : new View(quest.status(), quest.progress(), quest.target(),
                quest.remainingMillis(), List.copyOf(quest.ranking()));
    }

    private void announce(String key, Object... extra) {
        List<Object> values = new ArrayList<>(List.of("progress", quest.progress(), "target", quest.target(),
                "time_left", Times.format(quest.remainingMillis()), "percent", (long) quest.percentExact()));
        values.addAll(List.of(extra));
        Object[] array = values.toArray();
        plugin.send(Bukkit.getConsoleSender(), key, array);
        Bukkit.getOnlinePlayers().forEach(p -> plugin.send(p, key, array));
    }
}
