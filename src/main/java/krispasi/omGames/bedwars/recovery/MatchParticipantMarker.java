package krispasi.omGames.bedwars.recovery;

import java.util.List;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Marks players who carry match gear. It is saved with the player, so it survives a crash.
 */
public final class MatchParticipantMarker {
    private static final String KEY = "bw_in_match";
    // Changed by match events; their defaults are the normal player values.
    private static final List<Attribute> MATCH_ATTRIBUTES = List.of(
            Attribute.MAX_HEALTH, Attribute.SCALE, Attribute.GRAVITY, Attribute.JUMP_STRENGTH,
            Attribute.KNOCKBACK_RESISTANCE, Attribute.BLOCK_INTERACTION_RANGE);

    private MatchParticipantMarker() {
    }

    public static void mark(JavaPlugin plugin, Player player) {
        player.getPersistentDataContainer().set(new NamespacedKey(plugin, KEY), PersistentDataType.BYTE, (byte) 1);
    }

    public static void remove(JavaPlugin plugin, Player player) {
        player.getPersistentDataContainer().remove(new NamespacedKey(plugin, KEY));
    }

    /**
     * Takes the match gear and effects from a player whose match is gone.
     *
     * @return whether the player still had the mark
     */
    public static boolean cleanUp(JavaPlugin plugin, Player player) {
        if (!player.getPersistentDataContainer().has(new NamespacedKey(plugin, KEY), PersistentDataType.BYTE)) {
            return false;
        }
        remove(plugin, player);
        player.getInventory().clear();
        player.clearActivePotionEffects();
        player.setInvisible(false);
        for (Attribute attribute : MATCH_ATTRIBUTES) {
            AttributeInstance instance = player.getAttribute(attribute);
            if (instance != null) {
                instance.setBaseValue(instance.getDefaultValue());
            }
        }
        return true;
    }
}
