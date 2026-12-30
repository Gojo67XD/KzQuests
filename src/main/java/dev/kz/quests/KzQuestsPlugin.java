package dev.kz.quests;

import dev.kz.quests.core.*;
import dev.kz.quests.hook.MythicHook;
import dev.kz.quests.hook.Papi;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.logging.Level;

public final class KzQuestsPlugin extends JavaPlugin implements Listener {
    private Settings settings;
    private DbWorker db;
    private boolean ready;
    private boolean loading;
    private boolean debug;
    private int ticks;
    private MythicHook mythic;
    private Papi papi;
    private QuestManager quests;
    private RewardService rewards;
    private BossBarService bars;
    private CombatListener combat;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Plugin mythicPlugin = getServer().getPluginManager().getPlugin("MythicMobs");
        try {
            if (mythicPlugin == null) throw new IllegalStateException("MythicMobs is not installed");
            mythic = new MythicHook(this, mythicPlugin.getClass().getClassLoader());
        } catch (ReflectiveOperationException | LinkageError | IllegalStateException e) {
            getLogger().log(Level.SEVERE, "Unsupported or missing MythicMobs (version 5 is required). Disabling.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        upgradeConfig();
        boolean valid = readSettings(Bukkit.getConsoleSender());
        if (!valid) {
            // Built-in messages only. The database is not opened, so a typo cannot switch MySQL users to SQLite.
            getLogger().severe("Fix config.yml, then run /kzquest reload. Nothing is counted until then.");
        }

        quests = new QuestManager(this);
        rewards = new RewardService(this);
        bars = new BossBarService(this);
        combat = new CombatListener(this);

        var manager = getServer().getPluginManager();
        manager.registerEvents(this, this);
        manager.registerEvents(combat, this);
        manager.registerEvents(bars, this);
        mythic.onDeath(combat, combat::onBossDeath);

        PluginCommand command = Objects.requireNonNull(getCommand("kzquest"));
        QuestCommand executor = new QuestCommand(this);
        command.setExecutor(executor);
        command.setTabCompleter(executor);

        if (manager.isPluginEnabled("PlaceholderAPI")) {
            try {
                papi = new Papi(this, this::placeholder);
            } catch (RuntimeException | LinkageError e) {
                getLogger().log(Level.WARNING, "PlaceholderAPI hook failed", e);
            }
        }
        if (valid) openDatabase();
        getServer().getScheduler().runTaskTimer(this, this::everySecond, 20L, 20L);
    }

    @Override
    public void onDisable() {
        if (bars != null) bars.clear();
        if (db != null) {
            if (ready) {
                quests.flush();
                var damage = combat.copy();
                db.write("save boss damage", s -> {
                    s.saveDamage(damage);
                    return null;
                }, null);
            }
            db.shutdown(10_000);
            db = null;
        }
        ready = false;
        if (papi != null) papi.close();
    }

    private void openDatabase() {
        if (db != null) db.shutdown(2_000);
        Storage.Config config = settings.database;
        try {
            Class.forName(config.mysql() ? "com.mysql.cj.jdbc.Driver" : "org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            getLogger().severe("JDBC driver not found: " + e.getMessage());
        }
        db = new DbWorker(new Storage(config), (what, e) ->
                getLogger().log(Level.SEVERE, "Database: " + what + (e == null ? "" : ": " + e.getMessage())));
        loadState();
    }

    private void loadState() {
        if (loading || ready) return;
        loading = true;
        DbWorker worker = db;
        worker.<Storage.Loaded>read("load quest state", s -> {
            s.init();
            return s.load();
        }, loaded -> main(() -> {
            if (db != worker || ready) return;
            loading = false;
            ready = true;
            bars.hidden.clear();
            bars.hidden.addAll(loaded.hiddenBars());
            combat.restore(loaded.damage());
            quests.restore(loaded.quest(), loaded.savedAt());
            getLogger().info("Quest data loaded.");
        }), e -> main(() -> {
            loading = false;
            getLogger().severe("Database unavailable; retrying in 30 seconds.");
        }));
    }

    private void everySecond() {
        ticks++;
        if (!ready) {
            if (db != null && ticks % 30 == 0) loadState();
            return;
        }
        quests.tick();
        bars.update();
        if (ticks % 60 == 0) combat.purge(settings.damageExpiryMillis);
        if (ticks % 3600 == 1) db.write("expire old rewards", s -> s.expire(System.currentTimeMillis()), null);
    }

    private File configFile() { return new File(getDataFolder(), "config.yml"); }

    private void upgradeConfig() {
        try {
            List<String> unused = ConfigMigration.migrate(configFile(),
                    getResource("config-1.0.0.yml"), getResource("config.yml"));
            if (unused == null) return;
            getLogger().info("config.yml upgraded for 1.1.0; the old file was saved as config-1.0.0-backup*.yml");
            if (!unused.isEmpty()) {
                getLogger().warning("These edited messages are no longer used in 1.1.0: " + String.join(", ", unused));
            }
        } catch (InvalidConfigurationException e) {
            // readSettings reports the error; the file is left exactly as it was.
        } catch (IOException e) {
            getLogger().log(Level.WARNING, "Could not upgrade config.yml", e);
        }
    }

    /** Keeps the previous settings if the file cannot be read. */
    private boolean readSettings(CommandSender report) {
        try {
            Settings next = Settings.load(configFile(), getResource("config.yml"), getDataFolder());
            next.problems.forEach(p -> getLogger().warning("config.yml: " + p));
            settings = next;
            if (!(report instanceof org.bukkit.command.ConsoleCommandSender)) {
                next.problems.forEach(p -> send(report, "config-problem", "problem", p));
            }
            next.bosses.keySet().stream().filter(b -> mythic.findMob(b).isEmpty()).forEach(b ->
                    getLogger().warning("config.yml: no MythicMob named '" + b + "' is loaded (yet)"));
            return true;
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("config.yml is invalid: " + e.getMessage());
            if (settings == null) settings = fallbackSettings();
            if (!(report instanceof org.bukkit.command.ConsoleCommandSender)) {
                send(report, "config-invalid", "problem", e.getMessage().split("\n")[0]);
            }
            return false;
        }
    }

    private Settings fallbackSettings() {
        try {
            File temp = File.createTempFile("kzquests", ".yml");
            try (var in = Objects.requireNonNull(getResource("config.yml"))) {
                java.nio.file.Files.copy(in, temp.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                return Settings.load(temp, getResource("config.yml"), getDataFolder());
            } finally {
                temp.delete();
            }
        } catch (IOException | InvalidConfigurationException e) {
            throw new IllegalStateException("The bundled config.yml is broken", e);
        }
    }

    void reload(CommandSender sender) {
        Storage.Config before = ready || db != null ? settings.database : null;
        upgradeConfig();
        if (!readSettings(sender)) return;
        if (!ready) {
            loading = false;
            openDatabase();
        } else if (!settings.database.equals(before)) {
            send(sender, "db-restart");
        }
        bars.clear();
        send(sender, "reloaded", "count", settings.bosses.size());
    }

    /** Adds (points != null) or removes a boss in config.yml, keeping comments. */
    boolean editBoss(CommandSender sender, String name, Integer points) {
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(configFile());
            var section = yaml.getConfigurationSection("bosses");
            if (section == null) section = yaml.createSection("bosses");
            section.set(name, points);
            yaml.save(configFile());
            return readSettings(sender);
        } catch (IOException | InvalidConfigurationException e) {
            send(sender, "config-edit-failed", "problem", e.getMessage().split("\n")[0]);
            return false;
        }
    }

    void toggleDebug(CommandSender sender) {
        debug = !debug;
        send(sender, debug ? "debug-on" : "debug-off");
        line(sender, "debug-database", "value", yesNo(ready));
        line(sender, "debug-papi", "value", yesNo(papi != null));
        line(sender, "debug-kzbosses", "value", yesNo(Bukkit.getPluginManager().isPluginEnabled(settings.boostPlugin)));
        line(sender, "debug-bosses", "value", settings.bosses.size());
    }

    private net.kyori.adventure.text.Component yesNo(boolean value) {
        return messages().render(value ? "yes" : "no");
    }

    void debug(String message) {
        if (debug) getLogger().info("[debug] " + message);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        var player = event.getPlayer();
        if (!ready || !settings.joinReminder) return;
        db.read("check rewards", s -> s.openRewards(player.getUniqueId(), System.currentTimeMillis()), rows -> {
            long pending = rows.stream().filter(r -> r.state().equals("PENDING")).count();
            if (pending > 0) main(() -> {
                if (player.isOnline()) send(player, "claim-reminder", "count", pending);
            });
        }, null);
    }

    /** Built per call so a reload takes effect immediately. */
    Messages messages() { return new Messages(settings::message, settings.prefix); }

    void send(CommandSender to, String key, Object... pairs) { messages().send(to, key, pairs); }

    void line(CommandSender to, String key, Object... pairs) { messages().line(to, key, pairs); }

    static String name(Contribution c) {
        return c.name() != null ? c.name() : c.player().toString().substring(0, 8);
    }

    private String placeholder(OfflinePlayer player, String params) {
        QuestManager.View v = quests.view();
        List<Contribution> ranking = v.ranking();
        switch (params) {
            case "progress": return Long.toString(v.progress());
            case "target": return Long.toString(v.target());
            case "percent": return Long.toString(v.target() == 0 ? 0 : v.progress() * 100 / v.target());
            case "time_left": return Times.format(v.status() != null && v.status().active() ? v.remaining() : 0);
            case "status": return v.status() == null ? "none" : v.status().name().toLowerCase(Locale.ROOT);
            case "contribution", "rank": {
                for (int i = 0; player != null && i < ranking.size(); i++) {
                    if (ranking.get(i).player().equals(player.getUniqueId())) {
                        return Long.toString(params.equals("rank") ? i + 1 : ranking.get(i).score());
                    }
                }
                return "0";
            }
            default:
        }
        if (params.matches("top_[123]_(name|amount)")) {
            int index = params.charAt(4) - '1';
            boolean name = params.endsWith("name");
            if (index >= ranking.size()) return name ? "-" : "0";
            return name ? name(ranking.get(index)) : Long.toString(ranking.get(index).score());
        }
        return null;
    }

    void main(Runnable task) {
        if (!isEnabled()) return;
        try {
            getServer().getScheduler().runTask(this, task);
        } catch (IllegalStateException | org.bukkit.plugin.IllegalPluginAccessException e) {
            getLogger().fine("Skipped task during shutdown");
        }
    }

    Settings settings() { return settings; }
    DbWorker db() { return db; }
    boolean ready() { return ready; }
    MythicHook mythic() { return mythic; }
    Papi papi() { return papi; }
    QuestManager quests() { return quests; }
    RewardService rewards() { return rewards; }
    BossBarService bars() { return bars; }
}
