package krispasi.omGames.bedwars.item;

import krispasi.omGames.OmGames;
import java.util.UUID;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

/**
 * Persistent data helper for tagging {@link org.bukkit.inventory.ItemStack} with custom item ids.
 * <p>Used by shop items and listeners to recognize custom behaviors.</p>
 */
public final class CustomItemData {
    private static final NamespacedKey KEY =
            OmGames.key("custom_item");
    private static final NamespacedKey USES_KEY =
            OmGames.key("custom_item_uses");
    private static final NamespacedKey INSTANCE_KEY =
            OmGames.key("custom_item_instance");

    private CustomItemData() {
    }

    public static void apply(ItemMeta meta, String id) {
        if (meta == null || id == null || id.isBlank()) {
            return;
        }
        PersistentDataContainer container = meta.getPersistentDataContainer();
        container.set(KEY, PersistentDataType.STRING, id);
    }

    public static String getId(ItemStack stack) {
        if (stack == null) {
            return null;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return null;
        }
        return meta.getPersistentDataContainer().get(KEY, PersistentDataType.STRING);
    }

    public static int getUses(ItemStack stack) {
        if (stack == null) {
            return 0;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return 0;
        }
        Integer value = meta.getPersistentDataContainer().get(USES_KEY, PersistentDataType.INTEGER);
        return value != null ? value : 0;
    }

    public static void setUses(ItemMeta meta, int uses) {
        if (meta == null) {
            return;
        }
        PersistentDataContainer container = meta.getPersistentDataContainer();
        if (uses <= 0) {
            container.remove(USES_KEY);
            return;
        }
        container.set(USES_KEY, PersistentDataType.INTEGER, uses);
    }

    public static void markUnique(ItemMeta meta) {
        if (meta == null) {
            return;
        }
        meta.getPersistentDataContainer().set(
                INSTANCE_KEY,
                PersistentDataType.STRING,
                UUID.randomUUID().toString()
        );
    }
}
