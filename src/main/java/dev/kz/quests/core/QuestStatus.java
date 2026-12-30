package dev.kz.quests.core;

public enum QuestStatus {
    RUNNING, PAUSED, COMPLETED, FAILED, STOPPED;

    public boolean active() { return this == RUNNING || this == PAUSED; }
}
