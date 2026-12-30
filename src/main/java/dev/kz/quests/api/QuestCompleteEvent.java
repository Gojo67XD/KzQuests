package dev.kz.quests.api;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.List;
import java.util.UUID;

/** Fired on the main thread, once, when a quest reaches its target. */
public final class QuestCompleteEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();

    /** A contributor and their final score. */
    public record Contributor(UUID playerId, long score) {}

    private final UUID questId;
    private final List<Contributor> contributors;

    public QuestCompleteEvent(UUID questId, List<Contributor> contributors) {
        this.questId = questId;
        this.contributors = List.copyOf(contributors);
    }

    public UUID getQuestId() { return questId; }

    /** Ranked best first; ties are ordered by who reached the score first. */
    public List<Contributor> getContributors() { return contributors; }

    @Override
    public HandlerList getHandlers() { return HANDLERS; }

    public static HandlerList getHandlerList() { return HANDLERS; }
}
