package dev.kz.quests;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Upgrades a 1.0.0 config.yml. Messages still at their old default are replaced with the new one;
 * edited messages are kept. Nothing outside the message settings is touched.
 */
public final class ConfigMigration {
    public static final int VERSION = 2;

    private ConfigMigration() {}

    /**
     * @return null if nothing needed doing, otherwise the names of edited 1.0.0 messages that 1.1.0 no longer uses
     * @throws InvalidConfigurationException if the user's file is not valid YAML (it is left untouched)
     */
    public static List<String> migrate(File file, InputStream oldDefaults, InputStream newDefaults)
            throws IOException, InvalidConfigurationException {
        try (oldDefaults; newDefaults) {
            YamlConfiguration user = new YamlConfiguration();
            user.load(file);
            if (user.contains("config-version")) return null;
            YamlConfiguration before = read(oldDefaults);
            YamlConfiguration after = read(newDefaults);

            File backup = new File(file.getParentFile(), "config-1.0.0-backup.yml");
            for (int i = 2; backup.exists(); i++) {
                backup = new File(file.getParentFile(), "config-1.0.0-backup-" + i + ".yml");
            }
            Files.copy(file.toPath(), backup.toPath());

            List<String> unused = new ArrayList<>();
            for (String key : before.getConfigurationSection("messages").getKeys(false)) {
                String path = "messages." + key;
                if (!user.contains(path)) continue;
                boolean edited = !before.getString(path).equals(user.getString(path));
                if (!after.contains(path)) {
                    if (edited) unused.add(key);
                    else user.set(path, null);
                } else if (!edited) {
                    user.set(path, after.getString(path));
                }
            }
            for (String key : after.getConfigurationSection("messages").getKeys(false)) {
                if (!user.contains("messages." + key)) user.set("messages." + key, after.getString("messages." + key));
            }
            for (String key : List.of("prefix", "progress-bar-length")) {
                if (!user.contains(key)) {
                    user.set(key, after.get(key));
                    user.setComments(key, after.getComments(key));
                }
            }
            user.set("config-version", VERSION);
            user.save(file);
            return unused;
        }
    }

    private static YamlConfiguration read(InputStream in) {
        return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
    }
}
