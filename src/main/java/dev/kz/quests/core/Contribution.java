package dev.kz.quests.core;

import java.util.UUID;

/** @param reached sequence number at which the current score was reached (lower = earlier) */
public record Contribution(UUID player, String name, long score, long reached) {}
