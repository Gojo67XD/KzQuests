package dev.kz.quests.core;

import java.util.*;

/** In-memory quest state. Not thread safe: owned by the server main thread. */
public final class Quest {
    private final UUID id;
    private final long target;
    private final long durationMillis;
    private long remainingMillis;
    private long progress;
    private long sequence;
    private QuestStatus status;
    private final Map<UUID, Contribution> contributors = new HashMap<>();
    private final Set<Integer> firedMilestones = new TreeSet<>();
    private final Set<UUID> countedDeaths = new HashSet<>();
    private final Set<UUID> dirtyContributors = new HashSet<>();
    private final List<UUID> newDeaths = new ArrayList<>();

    public Quest(UUID id, long target, long durationMillis) {
        this.id = id;
        this.target = target;
        this.durationMillis = durationMillis;
        this.remainingMillis = durationMillis;
        this.status = QuestStatus.RUNNING;
    }

    /** Rebuild from storage. */
    public static Quest restore(UUID id, long target, long duration, long remaining, long progress, long sequence,
                                QuestStatus status, Collection<Integer> milestones,
                                Collection<Contribution> contributions, Collection<UUID> deaths) {
        Quest q = new Quest(id, target, duration);
        q.remainingMillis = remaining;
        q.progress = progress;
        q.sequence = sequence;
        q.status = status;
        q.firedMilestones.addAll(milestones);
        contributions.forEach(c -> q.contributors.put(c.player(), c));
        q.countedDeaths.addAll(deaths);
        return q;
    }

    public record Name(UUID player, String name) {}

    /**
     * Counts one boss death. Does nothing unless running or if this entity was already counted.
     * @param eligible players who passed the damage threshold, highest damage first
     */
    public boolean recordDeath(UUID entity, long points, List<Name> eligible) {
        if (status != QuestStatus.RUNNING || points <= 0 || !countedDeaths.add(entity)) return false;
        newDeaths.add(entity);
        progress = saturatingAdd(progress, points);
        for (Name n : eligible) {
            Contribution old = contributors.get(n.player());
            long score = saturatingAdd(old == null ? 0 : old.score(), points);
            String name = n.name() != null ? n.name() : old == null ? null : old.name();
            contributors.put(n.player(), new Contribution(n.player(), name, score, ++sequence));
            dirtyContributors.add(n.player());
        }
        return true;
    }

    private static long saturatingAdd(long a, long b) {
        long r = a + b;
        return r < 0 ? Long.MAX_VALUE : r;
    }

    /** Returns milestones newly crossed by the current progress and marks them fired. */
    public List<Integer> fireMilestones(Collection<Integer> configured) {
        List<Integer> out = new ArrayList<>();
        if (!status.active()) return out;
        for (int m : new TreeSet<>(configured)) {
            if (percentExact() >= m && firedMilestones.add(m)) out.add(m);
        }
        return out;
    }

    /** Moves to COMPLETED if the target is reached. Returns true only on the transition. */
    public boolean tryComplete() {
        if (!status.active() || progress < target) return false;
        status = QuestStatus.COMPLETED;
        return true;
    }

    /** Advances the clock. Returns true if the quest just failed. Paused quests do not tick. */
    public boolean elapse(long millis) {
        if (status != QuestStatus.RUNNING) return false;
        remainingMillis = Math.max(0, remainingMillis - Math.max(0, millis));
        if (remainingMillis > 0) return false;
        status = QuestStatus.FAILED;
        return true;
    }

    public boolean pause() { return change(QuestStatus.RUNNING, QuestStatus.PAUSED); }
    public boolean resume() { return change(QuestStatus.PAUSED, QuestStatus.RUNNING); }

    public boolean stop() {
        if (!status.active()) return false;
        status = QuestStatus.STOPPED;
        return true;
    }

    private boolean change(QuestStatus from, QuestStatus to) {
        if (status != from) return false;
        status = to;
        return true;
    }

    public void setProgress(long amount) { progress = Math.max(0, amount); }

    public List<Contribution> ranking() {
        List<Contribution> list = new ArrayList<>(contributors.values());
        list.sort(Comparator.comparingLong(Contribution::score).reversed()
                .thenComparingLong(Contribution::reached));
        return list;
    }

    /** Immutable copy of everything that changed since the last call, for one transaction. */
    public Snapshot drain() {
        List<Contribution> changed = dirtyContributors.stream().map(contributors::get).toList();
        List<UUID> deaths = List.copyOf(newDeaths);
        dirtyContributors.clear();
        newDeaths.clear();
        return new Snapshot(id, target, durationMillis, remainingMillis, progress, sequence, status,
                List.copyOf(firedMilestones), changed, deaths);
    }

    public record Snapshot(UUID id, long target, long duration, long remaining, long progress, long sequence,
                           QuestStatus status, List<Integer> milestones,
                           List<Contribution> contributors, List<UUID> deaths) {}

    public UUID id() { return id; }
    public long target() { return target; }
    public long progress() { return progress; }
    public long remainingMillis() { return remainingMillis; }
    public QuestStatus status() { return status; }
    public double percentExact() { return progress * 100.0 / target; }
}
