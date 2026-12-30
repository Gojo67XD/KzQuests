package dev.kz.quests;

import dev.kz.quests.core.RewardPlanner;
import dev.kz.quests.core.Storage;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Validated view of config.yml. Bad values are reported and replaced with defaults. */
public final class Settings {
    public record Threshold(double min, BossBar.Color color, NamedTextColor titleColor) {}

    public final List<String> problems = new ArrayList<>();
    public Storage.Config database;
    public final Map<String, Long> bosses = new LinkedHashMap<>();
    public double minDamagePercent;
    public long damageExpiryMillis;
    public boolean countOfflineTime;
    public int saveIntervalSeconds;
    public boolean autoClaim;
    public boolean joinReminder;
    public List<Integer> milestones = new ArrayList<>();
    public RewardPlanner.Rules rules;
    public String prefix;
    public int progressBarLength;
    public boolean barEnabled;
    public String barTitle;
    public BossBar.Color barDefault;
    public String boostPlugin;
    public String boostPlaceholder;
    public final List<Threshold> thresholds = new ArrayList<>();
    private YamlConfiguration yaml;
    private YamlConfiguration defaults;

    private Settings() {}

    /** @throws InvalidConfigurationException if the file is not valid YAML */
    public static Settings load(File file, InputStream bundled, File dataFolder)
            throws IOException, InvalidConfigurationException {
        Settings s = new Settings();
        s.yaml = new YamlConfiguration();
        s.yaml.load(file);
        try (bundled; var reader = new InputStreamReader(bundled, StandardCharsets.UTF_8)) {
            s.defaults = YamlConfiguration.loadConfiguration(reader);
        }
        s.parse(dataFolder);
        return s;
    }

    public String message(String key) {
        String value = yaml.getString("messages." + key);
        return value != null ? value : defaults.getString("messages." + key, key);
    }

    private void parse(File dataFolder) {
        String type = yaml.getString("database.type", "sqlite").toLowerCase(Locale.ROOT);
        if (!type.equals("sqlite") && !type.equals("mysql")) {
            problems.add("database.type must be sqlite or mysql (got '" + type + "'); using sqlite");
            type = "sqlite";
        }
        String prefix = yaml.getString("database.mysql.table-prefix", "kzq_");
        if (!prefix.matches("[A-Za-z0-9_]{0,32}")) {
            problems.add("database.mysql.table-prefix may only contain letters, digits and _; using kzq_");
            prefix = "kzq_";
        }
        database = new Storage.Config(type.equals("mysql"),
                new File(dataFolder, yaml.getString("database.sqlite.file", "quests.db")).getPath(),
                yaml.getString("database.mysql.host", "localhost"),
                (int) number("database.mysql.port", 3306, 1, 65535),
                yaml.getString("database.mysql.database", "minecraft"),
                yaml.getString("database.mysql.username", "root"),
                yaml.getString("database.mysql.password", ""),
                prefix,
                yaml.getString("database.mysql.properties", "connectTimeout=5000&socketTimeout=10000"));

        ConfigurationSection section = yaml.getConfigurationSection("bosses");
        if (section != null) {
            for (String name : section.getKeys(false)) {
                long points = section.getLong(name, 0);
                if (!section.isInt(name) && !section.isLong(name) || points <= 0) {
                    problems.add("bosses." + name + " must be a whole number above 0; boss ignored");
                } else {
                    bosses.put(name, points);
                }
            }
        }
        minDamagePercent = number("contribution.min-damage-percent", 10, 0, 100);
        damageExpiryMillis = (long) (number("contribution.damage-expiry-minutes", 360, 1, 100000) * 60_000);
        countOfflineTime = yaml.getBoolean("timer.count-offline-time", false);
        saveIntervalSeconds = (int) number("timer.save-interval-seconds", 5, 1, 300);
        autoClaim = yaml.getBoolean("rewards.auto-claim-online", true);
        joinReminder = yaml.getBoolean("rewards.claim-reminder-on-join", true);

        List<?> raw = yaml.isList("rewards.milestones.percentages")
                ? yaml.getList("rewards.milestones.percentages") : List.of(25, 50, 75);
        if (yaml.contains("rewards.milestones.percentages") && !yaml.isList("rewards.milestones.percentages")) {
            problems.add("rewards.milestones.percentages must be a list like [25, 50, 75]; using the default");
        }
        for (Object o : raw) {
            if (o instanceof Integer i && i >= 1 && i <= 100) milestones.add(i);
            else problems.add("rewards.milestones.percentages: '" + o + "' is not a whole number from 1 to 100");
        }
        List<String> shared = commands("rewards.milestones.commands");
        Map<Integer, List<String>> milestoneCommands = new HashMap<>();
        for (int m : milestones) {
            String path = "rewards.milestones.overrides." + m;
            milestoneCommands.put(m, yaml.contains(path) ? commands(path) : shared);
        }
        Map<Integer, List<String>> top = new HashMap<>();
        for (int i = 1; i <= 3; i++) top.put(i, commands("rewards.top." + i));
        String audience = yaml.getString("rewards.milestones.audience", "CONTRIBUTORS").toUpperCase(Locale.ROOT);
        if (!audience.equals("CONTRIBUTORS") && !audience.equals("ONLINE")) {
            problems.add("rewards.milestones.audience must be CONTRIBUTORS or ONLINE; using CONTRIBUTORS");
        }
        rules = new RewardPlanner.Rules(milestoneCommands, audience.equals("ONLINE"),
                commands("rewards.completion"),
                (long) number("rewards.min-contribution", 1, 0, Long.MAX_VALUE),
                top, (long) (number("rewards.expiry-days", 30, 0, 36500) * 86_400_000L));

        this.prefix = yaml.getString("prefix", defaults.getString("prefix", ""));
        progressBarLength = (int) number("progress-bar-length", 30, 5, 100);
        barEnabled = yaml.getBoolean("bossbar.enabled", true);
        barTitle = yaml.getString("bossbar.title", "Boss Quest <progress>/<target> <time_left>");
        barDefault = color(yaml.getString("bossbar.default-color", "GREEN"), BossBar.Color.GREEN);
        boostPlugin = yaml.getString("bossbar.boost.plugin", "KzBosses");
        boostPlaceholder = yaml.getString("bossbar.boost.placeholder", "%kzbosses_boost%");
        for (Map<?, ?> entry : yaml.getMapList("bossbar.boost.thresholds")) {
            if (!(entry.get("min") instanceof Number min)) {
                problems.add("bossbar.boost.thresholds: every entry needs a numeric 'min'");
                continue;
            }
            NamedTextColor title = null;
            if (entry.get("title-color") != null) {
                title = NamedTextColor.NAMES.value(String.valueOf(entry.get("title-color")).toLowerCase(Locale.ROOT));
                if (title == null) problems.add("Unknown title-color: " + entry.get("title-color"));
            }
            thresholds.add(new Threshold(min.doubleValue(),
                    color(String.valueOf(entry.get("color")), barDefault), title));
        }
        thresholds.sort(Comparator.comparingDouble(Threshold::min));
    }

    private double number(String path, double fallback, double min, double max) {
        if (!yaml.contains(path)) return fallback;
        Object o = yaml.get(path);
        if (o instanceof Number n && n.doubleValue() >= min && n.doubleValue() <= max) return n.doubleValue();
        problems.add(path + " has an invalid value '" + o + "'; using " + (long) fallback);
        return fallback;
    }

    private BossBar.Color color(String name, BossBar.Color fallback) {
        try {
            return BossBar.Color.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            problems.add("Unknown boss bar colour '" + name + "' (use PINK, BLUE, RED, GREEN, YELLOW, PURPLE or WHITE)");
            return fallback;
        }
    }

    private List<String> commands(String path) {
        if (!yaml.contains(path)) return List.of();
        if (!yaml.isList(path)) {
            problems.add(path + " must be a list of commands; ignored");
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String c : yaml.getStringList(path)) {
            String trimmed = c.strip();
            if (trimmed.startsWith("/")) trimmed = trimmed.substring(1);
            if (trimmed.isEmpty() || trimmed.contains("\n")) problems.add(path + " contains an empty or multi-line command");
            else out.add(trimmed);
        }
        return out;
    }
}
