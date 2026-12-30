package dev.kz.quests.hook;

import me.clip.placeholderapi.PlaceholderAPI;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.function.BiFunction;

/** Only loaded when PlaceholderAPI is installed. */
public final class Papi {
    private final PlaceholderExpansion expansion;

    public Papi(Plugin plugin, BiFunction<OfflinePlayer, String, String> values) {
        expansion = new PlaceholderExpansion() {
            @Override public String getIdentifier() { return "kzquest"; }
            @Override public String getAuthor() { return "Kz1eu"; }
            @Override public String getVersion() { return plugin.getPluginMeta().getVersion(); }
            @Override public boolean persist() { return true; }
            @Override public String onRequest(OfflinePlayer player, String params) {
                return values.apply(player, params);
            }
        };
        expansion.register();
    }

    public String resolve(Player player, String text) {
        return PlaceholderAPI.setPlaceholders(player, text);
    }

    public void close() { expansion.unregister(); }
}
