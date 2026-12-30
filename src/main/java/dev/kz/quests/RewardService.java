package dev.kz.quests;

import dev.kz.quests.core.RewardPlanner;
import dev.kz.quests.core.Storage;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.logging.Level;

/** Claims are committed to the database before any command runs, so nothing is paid twice. */
public final class RewardService {
    private final KzQuestsPlugin plugin;

    RewardService(KzQuestsPlugin plugin) { this.plugin = plugin; }

    /** Call after the rewards have been committed. */
    void autoClaim(List<RewardPlanner.Reward> rewards) {
        if (!plugin.settings().autoClaim) return;
        Set<UUID> players = new LinkedHashSet<>();
        rewards.forEach(r -> players.add(r.player()));
        for (UUID id : players) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) claim(id, "PENDING", null);
        }
    }

    /**
     * @param from   PENDING for a normal claim, FAILED for an admin reissue
     * @param report who to tell the outcome, or null for silent
     */
    void claim(UUID playerId, String from, CommandSender report) {
        plugin.db().read("claim rewards for " + playerId,
                s -> s.claim(playerId, from, System.currentTimeMillis()),
                claimed -> plugin.main(() -> run(playerId, from, claimed, report)),
                e -> plugin.main(() -> {
                    if (report != null) plugin.send(report, "database-error");
                }));
    }

    private static String playerName(UUID id) {
        String name = Bukkit.getOfflinePlayer(id).getName();
        return name != null ? name : id.toString();
    }

    private void run(UUID playerId, String from, List<Storage.Claimed> claimed, CommandSender report) {
        if (claimed.isEmpty()) {
            if (report == null) return;
            if (from.equals("FAILED")) plugin.send(report, "reissue-nothing", "player", playerName(playerId));
            else plugin.send(report, "nothing-to-claim");
            return;
        }
        Player player = Bukkit.getPlayer(playerId);
        int paid = 0, failed = 0;
        for (Storage.Claimed reward : claimed) {
            if (player == null || !player.isOnline()) {
                plugin.db().write("release reward " + reward.id(), s -> {
                    s.release(reward.id(), from);
                    return null;
                }, null);
                continue;
            }
            if (reward.interrupted()) {
                plugin.getLogger().warning("Reissuing interrupted reward " + reward.id() + " (" + reward.kind()
                        + ") for " + player.getName() + "; some commands may have run before the crash.");
            }
            List<String> remaining = new ArrayList<>();
            String error = null;
            for (String template : reward.commands()) {
                String command = template.replace("{player}", player.getName());
                try {
                    if (!Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command)) {
                        remaining.add(template);
                        error = "unknown command: " + command;
                        plugin.getLogger().severe("Reward " + reward.id() + " failed, " + error);
                    }
                } catch (RuntimeException e) {
                    remaining.add(template);
                    error = "command threw " + e.getClass().getSimpleName() + ": " + command;
                    plugin.getLogger().log(Level.SEVERE, "Reward " + reward.id() + " failed: " + command, e);
                }
            }
            if (remaining.isEmpty()) {
                paid++;
                plugin.db().write("mark reward " + reward.id() + " paid", s -> {
                    s.paid(reward.id());
                    return null;
                }, null);
            } else {
                failed++;
                String reason = error;
                plugin.getLogger().severe("Fix the command, then run: /kzquest reissue " + player.getName());
                plugin.db().write("mark reward " + reward.id() + " failed", s -> {
                    s.failed(reward.id(), remaining, reason);
                    return null;
                }, null);
            }
        }
        if (report == null || paid + failed == 0) return;
        String kind = from.equals("FAILED") ? "reissue" : "claim";
        plugin.send(report, kind + (failed == 0 ? "-success" : "-partial"),
                "paid", paid, "failed", failed, "player", playerName(playerId));
    }
}
