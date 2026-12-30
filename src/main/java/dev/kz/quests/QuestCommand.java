package dev.kz.quests;

import dev.kz.quests.core.Contribution;
import dev.kz.quests.core.QuestStatus;
import dev.kz.quests.core.Storage;
import dev.kz.quests.core.Times;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.*;

public final class QuestCommand implements TabExecutor {
    /** Sub command to its arguments, in help order. */
    private static final Map<String, String> SUBS = new LinkedHashMap<>();

    static {
        for (String s : new String[]{"help", "status", "top", "bosses", "claim", "bar"}) SUBS.put(s, "");
        SUBS.put("start", " <target> <duration>");
        for (String s : new String[]{"pause", "resume", "stop", "reload"}) SUBS.put(s, "");
        SUBS.put("addboss", " <name> <points>");
        SUBS.put("removeboss", " <name>");
        SUBS.put("setprogress", " <amount>");
        SUBS.put("debug", "");
        SUBS.put("info", " <player>");
        SUBS.put("reissue", " <player>");
    }

    private final KzQuestsPlugin plugin;

    QuestCommand(KzQuestsPlugin plugin) { this.plugin = plugin; }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        if (!SUBS.containsKey(sub)) {
            help(sender);
            return true;
        }
        if (!sender.hasPermission("kzquest.command." + sub)) {
            plugin.send(sender, "no-permission");
            return true;
        }
        switch (sub) { // these work even without quest data
            case "help" -> { help(sender); return true; }
            case "bosses" -> { bosses(sender); return true; }
            case "reload" -> { plugin.reload(sender); return true; }
            case "debug" -> { plugin.toggleDebug(sender); return true; }
            default -> { }
        }
        if (!plugin.ready()) {
            plugin.send(sender, "not-ready");
            return true;
        }
        switch (sub) {
            case "status" -> status(sender);
            case "top" -> top(sender);
            case "claim" -> {
                if (sender instanceof Player p) plugin.rewards().claim(p.getUniqueId(), "PENDING", sender);
                else plugin.send(sender, "players-only");
            }
            case "bar" -> bar(sender);
            case "start" -> start(sender, args);
            case "pause" -> change(sender, plugin.quests().pause(), "paused-admin", "not-running");
            case "resume" -> change(sender, plugin.quests().resume(), "resumed-admin", "not-paused");
            case "stop" -> change(sender, plugin.quests().stop(), "stopped-admin", "not-active");
            case "addboss" -> addBoss(sender, args);
            case "removeboss" -> removeBoss(sender, args);
            case "setprogress" -> setProgress(sender, args);
            case "info" -> info(sender, args);
            case "reissue" -> reissue(sender, args);
            default -> { }
        }
        return true;
    }

    private void help(CommandSender sender) {
        plugin.send(sender, "help-header");
        for (var entry : SUBS.entrySet()) {
            if (!sender.hasPermission("kzquest.command." + entry.getKey())) continue;
            plugin.line(sender, "help-line", "usage", entry.getKey() + entry.getValue(),
                    "description", plugin.messages().render("help-" + entry.getKey()));
        }
    }

    private void usage(CommandSender sender, String sub) {
        plugin.send(sender, "usage", "usage", "/kzquest " + sub + SUBS.get(sub));
    }

    /** Parses a whole number of at least {@code min}, or tells the sender and returns null. */
    private Long number(CommandSender sender, String text, long min) {
        try {
            long value = Long.parseLong(text);
            if (value >= min) return value;
        } catch (NumberFormatException ignored) { }
        plugin.send(sender, "invalid-number", "value", text, "min", min);
        return null;
    }

    private void change(CommandSender sender, boolean ok, String success, String failure) {
        if (!ok) {
            plugin.send(sender, failure);
            return;
        }
        QuestManager.View v = plugin.quests().view();
        plugin.send(sender, success, "progress", v.progress(), "target", v.target(),
                "time_left", Times.format(v.remaining()));
    }

    private void status(CommandSender sender) {
        QuestManager.View v = plugin.quests().view();
        if (v.status() == null) {
            plugin.send(sender, "no-quest");
            return;
        }
        Messages m = plugin.messages();
        plugin.send(sender, "status-header");
        plugin.line(sender, "status-state", "state",
                m.render("state-" + v.status().name().toLowerCase(Locale.ROOT)));
        plugin.line(sender, "status-progress", "progress", v.progress(), "target", v.target(),
                "percent", (long) (v.progress() * 100.0 / v.target()));
        plugin.line(sender, "status-bar", "bar",
                m.progressBar(v.progress(), v.target(), plugin.settings().progressBarLength));
        if (v.status() == QuestStatus.RUNNING || v.status() == QuestStatus.PAUSED) {
            plugin.line(sender, "status-time", "time_left", Times.format(v.remaining()));
        }
    }

    private void top(CommandSender sender) {
        List<Contribution> ranking = plugin.quests().view().ranking();
        if (ranking.isEmpty()) {
            plugin.send(sender, "top-empty");
            return;
        }
        plugin.send(sender, "top-header");
        for (int i = 0; i < Math.min(10, ranking.size()); i++) {
            Contribution c = ranking.get(i);
            plugin.line(sender, "top-line", "rank", i + 1, "player", KzQuestsPlugin.name(c),
                    "score", c.score(), "unit", plugin.messages().points(c.score()));
        }
    }

    private void bosses(CommandSender sender) {
        var bosses = plugin.settings().bosses.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .toList();
        if (bosses.isEmpty()) {
            plugin.send(sender, "bosses-empty");
            return;
        }
        plugin.send(sender, "bosses-header", "count", bosses.size());
        int number = 0;
        for (var boss : bosses) {
            plugin.line(sender, "bosses-line", "number", ++number,
                    "display", plugin.mythic().displayName(boss.getKey()), "name", boss.getKey(),
                    "points", boss.getValue(), "unit", plugin.messages().points(boss.getValue()));
        }
    }

    private void bar(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "players-only");
            return;
        }
        UUID id = p.getUniqueId();
        boolean hide = !plugin.bars().hidden.contains(id);
        if (hide) {
            plugin.bars().hidden.add(id);
            plugin.bars().remove(p);
        } else {
            plugin.bars().hidden.remove(id);
        }
        plugin.db().write("save bar preference", s -> {
            s.setBarHidden(id, hide);
            return null;
        }, null);
        plugin.send(sender, hide ? "bar-hidden" : "bar-shown");
    }

    private void start(CommandSender sender, String[] args) {
        if (args.length != 3) {
            usage(sender, "start");
            return;
        }
        Long target = number(sender, args[1], 1);
        if (target == null) return;
        long duration = Times.parse(args[2]);
        if (duration <= 0) plugin.send(sender, "invalid-duration", "value", args[2]);
        else if (!plugin.quests().start(target, duration)) plugin.send(sender, "already-running");
    }

    private void setProgress(CommandSender sender, String[] args) {
        if (args.length != 2) {
            usage(sender, "setprogress");
            return;
        }
        Long amount = number(sender, args[1], 0);
        if (amount != null) change(sender, plugin.quests().setProgress(amount), "progress-set", "not-active");
    }

    private void addBoss(CommandSender sender, String[] args) {
        if (args.length != 3) {
            usage(sender, "addboss");
            return;
        }
        Long points = number(sender, args[2], 1);
        if (points == null) return;
        if (points > Integer.MAX_VALUE) {
            plugin.send(sender, "invalid-number", "value", args[2], "min", 1);
            return;
        }
        Optional<String> mob = plugin.mythic().findMob(args[1]);
        if (mob.isEmpty() || mob.get().contains(".")) {
            plugin.send(sender, "unknown-mob", "name", args[1]);
            return;
        }
        String name = mob.get();
        Long old = plugin.settings().bosses.get(name);
        if (plugin.editBoss(sender, name, points.intValue())) {
            plugin.send(sender, old == null ? "boss-added" : "boss-updated", "name", name, "points", points,
                    "unit", plugin.messages().points(points), "old", old == null ? 0 : old);
        }
    }

    private void removeBoss(CommandSender sender, String[] args) {
        if (args.length != 2) {
            usage(sender, "removeboss");
            return;
        }
        Long old = plugin.settings().bosses.get(args[1]);
        if (old == null) {
            plugin.send(sender, "boss-not-configured", "name", args[1]);
        } else if (plugin.editBoss(sender, args[1], null)) {
            plugin.send(sender, "boss-removed", "name", args[1], "points", old,
                    "unit", plugin.messages().points(old));
        }
    }

    private void reissue(CommandSender sender, String[] args) {
        if (args.length != 2) {
            usage(sender, "reissue");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) plugin.send(sender, "player-offline", "player", args[1]);
        else plugin.rewards().claim(target.getUniqueId(), "FAILED", sender);
    }

    private void info(CommandSender sender, String[] args) {
        if (args.length != 2) {
            usage(sender, "info");
            return;
        }
        OfflinePlayer target = Bukkit.getPlayerExact(args[1]);
        if (target == null) target = Bukkit.getOfflinePlayerIfCached(args[1]);
        if (target == null) {
            plugin.send(sender, "unknown-player", "player", args[1]);
            return;
        }
        UUID id = target.getUniqueId();
        List<Contribution> ranking = plugin.quests().view().ranking();
        long score = 0;
        Object rank = plugin.messages().render("unranked");
        for (int i = 0; i < ranking.size(); i++) {
            if (ranking.get(i).player().equals(id)) {
                score = ranking.get(i).score();
                rank = i + 1;
            }
        }
        long finalScore = score;
        Object finalRank = rank;
        // Everything is sent after the read so the block is never split by other chat.
        plugin.db().read("read rewards of " + id, s -> s.openRewards(id, System.currentTimeMillis()),
                rows -> plugin.main(() -> {
                    plugin.send(sender, "info-header", "player", args[1]);
                    plugin.line(sender, "info-score", "score", finalScore);
                    plugin.line(sender, "info-rank", "rank", finalRank);
                    if (rows.isEmpty()) plugin.line(sender, "info-no-rewards");
                    else plugin.line(sender, "info-rewards");
                    rows.forEach(r -> reward(sender, r));
                }),
                e -> plugin.main(() -> plugin.send(sender, "database-error")));
    }

    private void reward(CommandSender sender, Storage.RewardRow row) {
        Messages m = plugin.messages();
        String[] kind = row.kind().split(":", 2);
        String number = kind.length > 1 ? kind[1] : "";
        Component reward = m.render("reward-" + kind[0], "percent", number, "rank", number);
        String state = row.interrupted() ? "interrupted" : switch (row.state()) {
            case "PENDING" -> "pending";
            case "CLAIMING" -> "delivering";
            default -> "failed";
        };
        String error = row.error() == null || row.interrupted() ? "" : row.error();
        plugin.line(sender, "info-reward", "id", row.id(), "reward", reward, "kind", row.kind(),
                "state", m.render("reward-" + state), "error", error);
        if (!error.isEmpty()) plugin.line(sender, "info-reward-error", "error", error);
    }

    private List<String> allowed(CommandSender sender) {
        return SUBS.keySet().stream().filter(s -> sender.hasPermission("kzquest.command." + s)).toList();
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        List<String> options = new ArrayList<>();
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 1) {
            options.addAll(allowed(sender));
        } else if (SUBS.containsKey(sub) && sender.hasPermission("kzquest.command." + sub)) {
            if (args.length == 2) {
                switch (sub) {
                    case "start" -> options.addAll(List.of("100", "500", "1000"));
                    case "removeboss" -> options.addAll(plugin.settings().bosses.keySet());
                    case "info", "reissue" -> Bukkit.getOnlinePlayers().forEach(p -> options.add(p.getName()));
                    default -> { }
                }
            } else if (args.length == 3) {
                if (sub.equals("start")) options.addAll(List.of("30m", "2h", "1d"));
                if (sub.equals("addboss")) options.addAll(List.of("1", "5", "10"));
            }
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(typed)).toList();
    }
}
