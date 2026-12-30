package dev.kz.quests.hook;

import org.bukkit.entity.Entity;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.logging.Level;

/**
 * MythicMobs 5 access by reflection. Every class and method is resolved in the constructor,
 * so an incompatible MythicMobs version fails at startup with a clear message.
 */
public final class MythicHook {
    private final Plugin plugin;
    private final Method inst, getMobManager, getActiveMob, getMythicMob, getType, internalName, deathType, deathEntity;
    private final Class<? extends Event> deathEvent;
    private Method displayName, displayText; // cosmetic: absent methods fall back to the internal name

    public MythicHook(Plugin plugin, ClassLoader loader) throws ReflectiveOperationException {
        this.plugin = plugin;
        Class<?> bukkit = Class.forName("io.lumine.mythic.bukkit.MythicBukkit", true, loader);
        Class<?> activeMob = Class.forName("io.lumine.mythic.core.mobs.ActiveMob", true, loader);
        Class<?> mythicMob = Class.forName("io.lumine.mythic.api.mobs.MythicMob", true, loader);
        deathEvent = Class.forName("io.lumine.mythic.bukkit.events.MythicMobDeathEvent", true, loader)
                .asSubclass(Event.class);
        inst = bukkit.getMethod("inst");
        getMobManager = bukkit.getMethod("getMobManager");
        Class<?> manager = getMobManager.getReturnType();
        getActiveMob = manager.getMethod("getActiveMob", UUID.class);
        getMythicMob = manager.getMethod("getMythicMob", String.class);
        getType = activeMob.getMethod("getType");
        internalName = mythicMob.getMethod("getInternalName");
        deathType = deathEvent.getMethod("getMobType");
        deathEntity = deathEvent.getMethod("getEntity");
        try {
            displayName = mythicMob.getMethod("getDisplayName");
            displayText = displayName.getReturnType().getMethod("get");
        } catch (NoSuchMethodException e) {
            plugin.getLogger().warning("MythicMobs display names are unavailable; internal names will be shown.");
        }
    }

    /** The mob's display name without colour codes or tags, or its internal name if it has none. */
    public String displayName(String name) {
        try {
            Optional<?> mob = (Optional<?>) getMythicMob.invoke(manager(), name);
            if (mob.isEmpty() || displayText == null) return name;
            Object holder = displayName.invoke(mob.get());
            if (holder == null) return name;
            String plain = dev.kz.quests.core.Names.plain((String) displayText.invoke(holder));
            return plain.isEmpty() ? name : plain;
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Could not read the display name of " + name, e);
            return name;
        }
    }

    private Object manager() throws ReflectiveOperationException {
        return getMobManager.invoke(inst.invoke(null));
    }

    /** Internal name of the MythicMob this entity is, or null. */
    public String mobName(Entity entity) {
        try {
            Optional<?> mob = (Optional<?>) getActiveMob.invoke(manager(), entity.getUniqueId());
            if (mob.isEmpty()) return null;
            return (String) internalName.invoke(getType.invoke(mob.get()));
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().log(Level.WARNING, "MythicMobs lookup failed", e);
            return null;
        }
    }

    /** The correctly-cased internal name if such a MythicMob exists. */
    public Optional<String> findMob(String name) {
        try {
            Optional<?> mob = (Optional<?>) getMythicMob.invoke(manager(), name);
            if (mob.isEmpty()) return Optional.empty();
            return Optional.of((String) internalName.invoke(mob.get()));
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().log(Level.WARNING, "MythicMobs lookup failed", e);
            return Optional.empty();
        }
    }

    public void onDeath(Listener owner, BiConsumer<String, Entity> handler) {
        plugin.getServer().getPluginManager().registerEvent(deathEvent, owner, EventPriority.MONITOR, (l, event) -> {
            if (!deathEvent.isInstance(event)) return;
            try {
                String name = (String) internalName.invoke(deathType.invoke(event));
                handler.accept(name, (Entity) deathEntity.invoke(event));
            } catch (ReflectiveOperationException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not read MythicMobDeathEvent", e);
            }
        }, plugin);
    }
}
