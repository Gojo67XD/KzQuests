package dev.kz.quests;

import dev.kz.quests.core.Quest;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.projectiles.ProjectileSource;

import java.util.*;

/** Tracks damage on configured bosses and turns their deaths into quest progress. */
public final class CombatListener implements Listener {
    private final KzQuestsPlugin plugin;
    private final Map<UUID, Map<UUID, Double>> damage = new HashMap<>();
    private final Map<UUID, Long> lastHit = new HashMap<>();

    CombatListener(KzQuestsPlugin plugin) { this.plugin = plugin; }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof LivingEntity victim) || victim instanceof Player) return;
        UUID attacker = attacker(event);
        if (attacker == null) return;
        String boss = plugin.mythic().mobName(victim);
        if (boss == null || !plugin.settings().bosses.containsKey(boss)) return;
        double dealt = Math.min(event.getFinalDamage(), victim.getHealth());
        if (dealt <= 0) return;
        damage.computeIfAbsent(victim.getUniqueId(), k -> new HashMap<>()).merge(attacker, dealt, Double::sum);
        lastHit.put(victim.getUniqueId(), System.currentTimeMillis());
    }

    private static UUID attacker(EntityDamageEvent event) {
        Entity source = event.getDamageSource().getCausingEntity();
        if (source == null) source = event.getDamageSource().getDirectEntity();
        if (source == null && event instanceof EntityDamageByEntityEvent by) source = by.getDamager();
        // Walk from projectile / cloud / TNT / pet back to the player behind it.
        for (int depth = 0; source != null && depth < 4; depth++) {
            if (source instanceof Player p) return p.getUniqueId();
            if (source instanceof Tameable pet) return pet.getOwnerUniqueId();
            ProjectileSource shooter = null;
            if (source instanceof Projectile p) shooter = p.getShooter();
            else if (source instanceof AreaEffectCloud cloud) shooter = cloud.getSource();
            if (shooter instanceof Entity e) source = e;
            else if (source instanceof TNTPrimed tnt) source = tnt.getSource();
            else if (source instanceof EvokerFangs fangs) source = fangs.getOwner();
            else return null;
        }
        return null;
    }

    void onBossDeath(String boss, Entity entity) {
        Map<UUID, Double> dealt = damage.remove(entity.getUniqueId());
        lastHit.remove(entity.getUniqueId());
        Long points = plugin.settings().bosses.get(boss);
        if (points == null) return;
        double max = 0;
        if (entity instanceof LivingEntity living) {
            AttributeInstance attribute = living.getAttribute(Attribute.MAX_HEALTH);
            if (attribute != null) max = attribute.getValue();
        }
        double needed = max * plugin.settings().minDamagePercent / 100.0;
        List<Quest.Name> eligible = new ArrayList<>();
        if (dealt != null) {
            dealt.entrySet().stream()
                    .filter(e -> e.getValue() + 1.0e-6 >= needed)
                    .sorted(Map.Entry.<UUID, Double>comparingByValue().reversed())
                    .forEach(e -> eligible.add(new Quest.Name(e.getKey(), Bukkit.getOfflinePlayer(e.getKey()).getName())));
        }
        plugin.debug("Boss " + boss + " died in " + entity.getWorld().getName() + ": maxHealth=" + max
                + " needed=" + needed + " damage=" + dealt + " eligible=" + eligible.size());
        plugin.quests().bossDeath(entity.getUniqueId(), points, eligible);
    }

    void restore(Map<UUID, Map<UUID, Double>> saved) {
        long now = System.currentTimeMillis();
        saved.forEach((entity, map) -> {
            damage.put(entity, new HashMap<>(map));
            lastHit.put(entity, now);
        });
    }

    Map<UUID, Map<UUID, Double>> copy() {
        Map<UUID, Map<UUID, Double>> out = new HashMap<>();
        damage.forEach((k, v) -> out.put(k, new HashMap<>(v)));
        return out;
    }

    void purge(long maxAge) {
        long cutoff = System.currentTimeMillis() - maxAge;
        lastHit.entrySet().removeIf(e -> {
            if (e.getValue() >= cutoff) return false;
            damage.remove(e.getKey());
            return true;
        });
    }
}
