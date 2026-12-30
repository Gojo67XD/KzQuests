package dev.kz.quests.core;

import java.util.regex.Pattern;

/** Cleans MythicMobs display names, which may mix legacy codes, MiniMessage tags and placeholders. */
public final class Names {
    private Names() {}

    private static final Pattern CODES = Pattern.compile(
            "[&§]#[0-9a-fA-F]{6}|[&§][0-9a-fk-orxA-FK-ORX]|<[^<>]*>");

    public static String plain(String raw) {
        return raw == null ? "" : CODES.matcher(raw).replaceAll("").replaceAll("\\s+", " ").strip();
    }
}
