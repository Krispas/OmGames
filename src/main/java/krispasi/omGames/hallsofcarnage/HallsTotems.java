package krispasi.omGames.hallsofcarnage;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Lasting buffs from the health and speed totems of camps.
 */
final class HallsTotems {
    private static final String HEALTH_TOTEM_MODIFIER_PREFIX = "hoc_health_totem_";
    private static final String SPEED_TOTEM_MODIFIER_PREFIX = "hoc_speed_totem_";

    private final HallsSession session;
    private final JavaPlugin plugin;
    private final Set<UUID> participants;
    final Map<UUID, Map<Integer, Integer>> healthTotemLevels = new HashMap<>();
    final Map<UUID, Map<Integer, Integer>> speedTotemLevels = new HashMap<>();

    HallsTotems(HallsSession session) {
        this.session = session;
        this.plugin = session.plugin;
        this.participants = session.participants;
    }

    boolean applyHealthTotem(Player player, int plotId, int level) {
        if (player == null) {
            return false;
        }
        Map<Integer, Integer> active = healthTotemLevels.computeIfAbsent(player.getUniqueId(), ignored -> new HashMap<>());
        if (active.containsKey(plotId)) {
            player.sendActionBar(Component.text("You already carry this vitality totem blessing.", NamedTextColor.GRAY));
            return false;
        }
        int normalizedLevel = Math.max(1, Math.min(3, level));
        AttributeInstance attribute = player.getAttribute(Attribute.MAX_HEALTH);
        if (attribute == null) {
            player.sendActionBar(Component.text("Your max health cannot be changed here.", NamedTextColor.RED));
            return false;
        }
        String modifierKey = totemModifierKey(HEALTH_TOTEM_MODIFIER_PREFIX, plotId);
        removeModifier(attribute, modifierKey);
        attribute.addModifier(new AttributeModifier(new org.bukkit.NamespacedKey(plugin, modifierKey),
                2.0 * normalizedLevel, AttributeModifier.Operation.ADD_NUMBER));
        active.put(plotId, normalizedLevel);
        player.setHealth(Math.min(attribute.getValue(), player.getHealth() + 2.0 * normalizedLevel));
        return true;
    }

    boolean applySpeedTotem(Player player, int plotId, int level) {
        if (player == null) {
            return false;
        }
        Map<Integer, Integer> active = speedTotemLevels.computeIfAbsent(player.getUniqueId(), ignored -> new HashMap<>());
        if (active.containsKey(plotId)) {
            player.sendActionBar(Component.text("You already carry this speed totem blessing.", NamedTextColor.GRAY));
            return false;
        }
        int normalizedLevel = Math.max(1, Math.min(3, level));
        AttributeInstance attribute = player.getAttribute(Attribute.MOVEMENT_SPEED);
        if (attribute == null) {
            player.sendActionBar(Component.text("Your movement speed cannot be changed here.", NamedTextColor.RED));
            return false;
        }
        String modifierKey = totemModifierKey(SPEED_TOTEM_MODIFIER_PREFIX, plotId);
        removeModifier(attribute, modifierKey);
        attribute.addModifier(new AttributeModifier(new org.bukkit.NamespacedKey(plugin, modifierKey),
                0.05 * normalizedLevel, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        active.put(plotId, normalizedLevel);
        return true;
    }

    void restoreSavedTotemBuffs(Player player, HallsSaveData.PlayerState state) {
        if (player == null || state == null) {
            return;
        }
        clearTotemBuffs(player);
        int healthLevel = Math.max(0, state.healthTotemLevel());
        if (healthLevel > 0) {
            AttributeInstance attribute = player.getAttribute(Attribute.MAX_HEALTH);
            if (attribute != null) {
                String modifierKey = totemModifierKey(HEALTH_TOTEM_MODIFIER_PREFIX, -1);
                attribute.addModifier(new AttributeModifier(new org.bukkit.NamespacedKey(plugin, modifierKey),
                        2.0 * healthLevel, AttributeModifier.Operation.ADD_NUMBER));
                restoreLegacyTotemLevel(healthTotemLevels, player.getUniqueId(), healthLevel);
            }
        }
        int speedLevel = Math.max(0, state.speedTotemLevel());
        if (speedLevel > 0) {
            AttributeInstance attribute = player.getAttribute(Attribute.MOVEMENT_SPEED);
            if (attribute != null) {
                String modifierKey = totemModifierKey(SPEED_TOTEM_MODIFIER_PREFIX, -1);
                attribute.addModifier(new AttributeModifier(new org.bukkit.NamespacedKey(plugin, modifierKey),
                        0.05 * speedLevel, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
                restoreLegacyTotemLevel(speedTotemLevels, player.getUniqueId(), speedLevel);
            }
        }
    }

    void reapplyActiveTotemBuffs(Player player) {
        if (player == null) {
            return;
        }
        Map<Integer, Integer> healthLevels = new HashMap<>(healthTotemLevels.getOrDefault(player.getUniqueId(), Map.of()));
        Map<Integer, Integer> speedLevels = new HashMap<>(speedTotemLevels.getOrDefault(player.getUniqueId(), Map.of()));
        clearTotemAttributeModifiers(player);
        AttributeInstance health = player.getAttribute(Attribute.MAX_HEALTH);
        if (health != null) {
            for (Map.Entry<Integer, Integer> entry : healthLevels.entrySet()) {
                int level = totemModifierLevel(entry.getKey(), entry.getValue());
                health.addModifier(new AttributeModifier(new org.bukkit.NamespacedKey(plugin,
                        totemModifierKey(HEALTH_TOTEM_MODIFIER_PREFIX, entry.getKey())),
                        2.0 * level, AttributeModifier.Operation.ADD_NUMBER));
            }
        }
        AttributeInstance speed = player.getAttribute(Attribute.MOVEMENT_SPEED);
        if (speed != null) {
            for (Map.Entry<Integer, Integer> entry : speedLevels.entrySet()) {
                int level = totemModifierLevel(entry.getKey(), entry.getValue());
                speed.addModifier(new AttributeModifier(new org.bukkit.NamespacedKey(plugin,
                        totemModifierKey(SPEED_TOTEM_MODIFIER_PREFIX, entry.getKey())),
                        0.05 * level, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
            }
        }
    }

    void clearTotemBuffs(Player player) {
        if (player == null) {
            return;
        }
        clearTotemAttributeModifiers(player);
        healthTotemLevels.remove(player.getUniqueId());
        speedTotemLevels.remove(player.getUniqueId());
    }

    void clearAllTotemBuffs() {
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                clearTotemBuffs(player);
            }
        }
        healthTotemLevels.clear();
        speedTotemLevels.clear();
    }

    void clearTotemAttributeModifiers(Player player) {
        if (player == null) {
            return;
        }
        AttributeInstance health = player.getAttribute(Attribute.MAX_HEALTH);
        if (health != null) {
            removeKnownTotemModifiers(health, healthTotemLevels.getOrDefault(player.getUniqueId(), Map.of()),
                    HEALTH_TOTEM_MODIFIER_PREFIX);
            removeModifier(health, "hoc_health_totem");
            removeModifier(health, totemModifierKey(HEALTH_TOTEM_MODIFIER_PREFIX, -1));
            player.setHealth(Math.min(player.getHealth(), health.getValue()));
        }
        AttributeInstance speed = player.getAttribute(Attribute.MOVEMENT_SPEED);
        if (speed != null) {
            removeKnownTotemModifiers(speed, speedTotemLevels.getOrDefault(player.getUniqueId(), Map.of()),
                    SPEED_TOTEM_MODIFIER_PREFIX);
            removeModifier(speed, "hoc_speed_totem");
            removeModifier(speed, totemModifierKey(SPEED_TOTEM_MODIFIER_PREFIX, -1));
        }
    }

    private void removeKnownTotemModifiers(AttributeInstance attribute, Map<Integer, Integer> levels, String prefix) {
        for (Integer plotId : levels.keySet()) {
            removeModifier(attribute, totemModifierKey(prefix, plotId));
        }
    }

    private String totemModifierKey(String prefix, int plotId) {
        return prefix + (plotId < 0 ? "legacy" : plotId);
    }

    int aggregateTotemLevel(Map<UUID, Map<Integer, Integer>> source, UUID playerId) {
        int total = 0;
        for (int level : source.getOrDefault(playerId, Map.of()).values()) {
            total += Math.max(0, level);
        }
        return total;
    }

    private int totemModifierLevel(int plotId, int level) {
        if (plotId < 0) {
            return Math.max(1, level);
        }
        return Math.max(1, Math.min(3, level));
    }

    void restoreLegacyTotemLevel(Map<UUID, Map<Integer, Integer>> target, UUID playerId, int level) {
        int normalized = Math.max(0, level);
        if (normalized > 0) {
            target.computeIfAbsent(playerId, ignored -> new HashMap<>()).put(-1, normalized);
        }
    }

    private void removeModifier(AttributeInstance attribute, String key) {
        attribute.removeModifier(new org.bukkit.NamespacedKey(plugin, key));
    }
}
