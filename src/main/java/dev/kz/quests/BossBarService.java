package dev.kz.quests;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.*;

public final class BossBarService implements Listener {
    private final KzQuestsPlugin plugin;
    private final Map<UUID, BossBar> bars = new HashMap<>();
    final Set<UUID> hidden = new HashSet<>();

    BossBarService(KzQuestsPlugin plugin) { this.plugin = plugin; }

    void update() {
        QuestManager.View view = plugin.quests().view();
        if (!plugin.settings().barEnabled || view.status() == null || !view.status().active()) {
            clear();
            return;
        }
        Component base = MiniMessage.miniMessage().deserialize(plugin.settings().barTitle,
                Placeholder.unparsed("progress", Long.toString(view.progress())),
                Placeholder.unparsed("target", Long.toString(view.target())),
                Placeholder.unparsed("time_left", dev.kz.quests.core.Times.format(view.remaining())),
                Placeholder.unparsed("status", view.status().name().toLowerCase(Locale.ROOT)));
        float fill = (float) Math.max(0, Math.min(1, view.progress() / (double) view.target()));
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (hidden.contains(player.getUniqueId())) {
                remove(player);
                continue;
            }
            Settings.Threshold threshold = threshold(player);
            BossBar.Color color = threshold == null ? plugin.settings().barDefault : threshold.color();
            Component title = threshold == null || threshold.titleColor() == null ? base
                    : Component.text(PlainTextComponentSerializer.plainText().serialize(base), threshold.titleColor());
            BossBar bar = bars.get(player.getUniqueId());
            if (bar == null) {
                bar = BossBar.bossBar(title, fill, color, BossBar.Overlay.PROGRESS);
                bars.put(player.getUniqueId(), bar);
                player.showBossBar(bar);
            } else {
                bar.name(title);
                bar.progress(fill);
                bar.color(color);
            }
        }
    }

    private Settings.Threshold threshold(Player player) {
        Settings s = plugin.settings();
        if (plugin.papi() == null || !Bukkit.getPluginManager().isPluginEnabled(s.boostPlugin)) return null;
        double boost;
        try {
            String text = plugin.papi().resolve(player, s.boostPlaceholder).replace("%", "").strip();
            boost = Double.parseDouble(text);
        } catch (RuntimeException e) {
            return null;
        }
        if (!Double.isFinite(boost)) return null;
        Settings.Threshold match = null;
        for (Settings.Threshold t : s.thresholds) {
            if (boost >= t.min()) match = t;
        }
        return match;
    }

    void remove(Player player) {
        BossBar bar = bars.remove(player.getUniqueId());
        if (bar != null) player.hideBossBar(bar);
    }

    void clear() {
        bars.forEach((id, bar) -> {
            Player player = Bukkit.getPlayer(id);
            if (player != null) player.hideBossBar(bar);
        });
        bars.clear();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) { remove(event.getPlayer()); }
}
