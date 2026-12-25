package krispasi.omGames.hallsofcarnage;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

/**
 * Creates the items of a run and keeps the inventory limited to the hotbar.
 */
final class HallsPlayerItems {
    static final String STARTER_ITEM_ID = "vagabonds_club";

    private final HallsSession session;
    private final JavaPlugin plugin;
    private final HallsScenario scenario;
    private final Map<String, HallsItemType> itemTypes;

    HallsPlayerItems(HallsSession session) {
        this.session = session;
        this.plugin = session.plugin;
        this.scenario = session.scenario;
        this.itemTypes = session.itemTypes;
    }

    ItemStack randomAllowedItem(String category, String rarity, int amount) {
        List<HallsItemType> candidates = scenario.allowedItems(category).stream()
                .map(itemTypes::get)
                .filter(item -> item != null && item.category().equals(category) && item.rarity().equals(rarity))
                .sorted(Comparator.comparing(HallsItemType::id))
                .toList();
        if (candidates.isEmpty()) {
            return null;
        }
        return definedItem(candidates.get(new Random().nextInt(candidates.size())), amount);
    }

    ItemStack blueprintFromScenario(String preferredPool, int rareChancePercent) {
        String pool = preferredPool;
        if (rareChancePercent > 0 && !scenario.blueprintPool("rare", session.activeLevelTypeId).isEmpty()
                && new Random().nextInt(100) < rareChancePercent) {
            pool = "rare";
        }
        List<String> ids = scenario.blueprintPool(pool, session.activeLevelTypeId);
        if (ids.isEmpty() && !pool.equals("normal")) {
            ids = scenario.blueprintPool("normal", session.activeLevelTypeId);
        }
        if (ids.isEmpty()) {
            return blueprintPlaceholder();
        }
        List<HallsItemType> candidates = ids.stream()
                .map(itemTypes::get)
                .filter(item -> item != null && item.category().equals("blueprint"))
                .sorted(Comparator.comparing(HallsItemType::id))
                .toList();
        if (candidates.isEmpty()) {
            return blueprintPlaceholder();
        }
        return definedItem(candidates.get(new Random().nextInt(candidates.size())), 1);
    }

    ItemStack definedItem(HallsItemType type, int amount) {
        return HallsItemFactory.create(plugin, type, amount);
    }

    HallsItemType itemType(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return null;
        }
        String itemId = item.getItemMeta().getPersistentDataContainer()
                .get(new org.bukkit.NamespacedKey(plugin, "hoc_item_id"), PersistentDataType.STRING);
        return itemId == null ? null : itemTypes.get(itemId);
    }

    String formatStatAmount(double value) {
        if (Math.rint(value) == value) {
            return Integer.toString((int) value);
        }
        return String.format(java.util.Locale.ROOT, "%.1f", value);
    }

    void dropPlayerSessionInventory(Player player) {
        Location location = player.getLocation().clone().add(0.0, 0.4, 0.0);
        PlayerInventory inventory = player.getInventory();
        for (int slot = 0; slot <= 8; slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item != null && !item.getType().isAir() && !isLockedSlotItem(plugin, item)) {
                session.drops().dropSessionItem(location, item.clone(), new Vector(Math.random() - 0.5, 0.2, Math.random() - 0.5));
            }
        }
        for (ItemStack item : inventory.getArmorContents()) {
            if (item != null && !item.getType().isAir()) {
                session.drops().dropSessionItem(location, item.clone(), new Vector(Math.random() - 0.5, 0.2, Math.random() - 0.5));
            }
        }
        ItemStack offhand = inventory.getItemInOffHand();
        if (!offhand.getType().isAir()) {
            session.drops().dropSessionItem(location, offhand.clone(), new Vector(Math.random() - 0.5, 0.2, Math.random() - 0.5));
        }
        inventory.clear();
        inventory.setArmorContents(null);
        inventory.setItemInOffHand(null);
    }

    void giveStarterItem(Player player) {
        HallsItemType type = itemTypes.get(STARTER_ITEM_ID);
        if (type == null) {
            return;
        }
        ItemStack item = HallsItemFactory.create(plugin, type, 1);
        int slot = firstAvailableHotbarSlot(player.getInventory());
        if (slot >= 0) {
            player.getInventory().setItem(slot, item);
        }
    }

    int firstAvailableHotbarSlot(PlayerInventory inventory) {
        for (int slot = 0; slot <= 8; slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item == null || item.getType().isAir()) {
                return slot;
            }
        }
        return -1;
    }

    private boolean tryEquipEmptyArmorSlot(PlayerInventory inventory, ItemStack item) {
        org.bukkit.inventory.EquipmentSlot slot = armorSlot(item);
        if (slot == null || inventory.getItem(slot) != null) {
            return false;
        }
        inventory.setItem(slot, item);
        return true;
    }

    private org.bukkit.inventory.EquipmentSlot armorSlot(ItemStack item) {
        return switch (item.getType()) {
            case LEATHER_HELMET, CHAINMAIL_HELMET, IRON_HELMET, GOLDEN_HELMET, DIAMOND_HELMET, NETHERITE_HELMET,
                 TURTLE_HELMET -> org.bukkit.inventory.EquipmentSlot.HEAD;
            case LEATHER_CHESTPLATE, CHAINMAIL_CHESTPLATE, IRON_CHESTPLATE, GOLDEN_CHESTPLATE, DIAMOND_CHESTPLATE,
                 NETHERITE_CHESTPLATE, ELYTRA -> org.bukkit.inventory.EquipmentSlot.CHEST;
            case LEATHER_LEGGINGS, CHAINMAIL_LEGGINGS, IRON_LEGGINGS, GOLDEN_LEGGINGS, DIAMOND_LEGGINGS,
                 NETHERITE_LEGGINGS -> org.bukkit.inventory.EquipmentSlot.LEGS;
            case LEATHER_BOOTS, CHAINMAIL_BOOTS, IRON_BOOTS, GOLDEN_BOOTS, DIAMOND_BOOTS, NETHERITE_BOOTS -> org.bukkit.inventory.EquipmentSlot.FEET;
            default -> null;
        };
    }

    ItemStack blueprintPlaceholder() {
        return namedItem(Material.PAPER, "blueprint", "Building Blueprint", NamedTextColor.AQUA);
    }

    ItemStack coinItem(int amount) {
        ItemStack item = namedItem(Material.GOLD_NUGGET, "coin", amount == 1 ? "Coin" : amount + " Coins", NamedTextColor.YELLOW);
        item.setAmount(Math.max(1, amount));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.getPersistentDataContainer().set(
                    new org.bukkit.NamespacedKey(plugin, "hoc_coin"),
                    PersistentDataType.BYTE,
                    (byte) 1
            );
            item.setItemMeta(meta);
        }
        return item;
    }

    /** The resource pack has the texture of these items as {@code om:hoc_<modelId>}. */
    private ItemStack namedItem(Material material, String modelId, String name, NamedTextColor color) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text(name, color));
            meta.setItemModel(new org.bukkit.NamespacedKey("om", "hoc_" + modelId));
            item.setItemMeta(meta);
        }
        return item;
    }

    ItemStack scrapItem(Material material, String name, NamedTextColor color, HallsBreakables.PropReward reward, int amount) {
        ItemStack item = namedItem(material, reward.name().toLowerCase(java.util.Locale.ROOT), name, color);
        item.setAmount(Math.max(1, amount));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setMaxStackSize(1);
            meta.getPersistentDataContainer().set(
                    new org.bukkit.NamespacedKey(plugin, "hoc_scrap_type"),
                    PersistentDataType.STRING,
                    reward.name()
            );
            meta.getPersistentDataContainer().set(
                    new org.bukkit.NamespacedKey(plugin, "hoc_scrap_unique"),
                    PersistentDataType.STRING,
                    UUID.randomUUID().toString()
            );
            item.setItemMeta(meta);
        }
        return item;
    }

    void markUniqueScrapItem(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        meta.setMaxStackSize(1);
        meta.getPersistentDataContainer().set(
                new org.bukkit.NamespacedKey(plugin, "hoc_scrap_unique"),
                PersistentDataType.STRING,
                UUID.randomUUID().toString()
        );
        item.setItemMeta(meta);
    }

    HallsBreakables.PropReward scrapType(ItemStack item) {
        if (!isScrapItem(item)) {
            return null;
        }
        String value = item.getItemMeta().getPersistentDataContainer()
                .get(new org.bukkit.NamespacedKey(plugin, "hoc_scrap_type"), PersistentDataType.STRING);
        try {
            return HallsBreakables.PropReward.valueOf(value);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    boolean isScrapItem(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return false;
        }
        return item.getItemMeta().getPersistentDataContainer()
                .has(new org.bukkit.NamespacedKey(plugin, "hoc_scrap_type"), PersistentDataType.STRING);
    }

    boolean isCoinItem(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return false;
        }
        Byte marker = item.getItemMeta().getPersistentDataContainer()
                .get(new org.bukkit.NamespacedKey(plugin, "hoc_coin"), PersistentDataType.BYTE);
        return marker != null && marker == (byte) 1;
    }

    void applyInventoryLimit(Player player) {
        ItemStack barrier = lockedSlotItem();
        for (int slot = 9; slot <= 35; slot++) {
            ItemStack current = player.getInventory().getItem(slot);
            if (current == null || current.getType().isAir() || isLockedSlotItem(plugin, current) || isSessionRangedAmmo(plugin, current)) {
                player.getInventory().setItem(slot, barrier.clone());
            }
        }
        player.updateInventory();
    }

    void restoreInventoryLimit(Player player) {
        clearLockedInventoryBarriers(player);
    }

    public static void clearLockedInventoryBarriers(JavaPlugin plugin, Player player) {
        if (player == null) {
            return;
        }
        for (int slot = 9; slot <= 35; slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (isLockedSlotItem(plugin, item) || isSessionRangedAmmo(plugin, item)) {
                player.getInventory().setItem(slot, null);
            }
        }
        player.updateInventory();
    }

    static boolean isSessionRangedAmmo(JavaPlugin plugin, ItemStack item) {
        if (plugin == null || item == null || item.getType() != Material.ARROW || !item.hasItemMeta()) {
            return false;
        }
        Byte marker = item.getItemMeta().getPersistentDataContainer()
                .get(new org.bukkit.NamespacedKey(plugin, "hoc_ranged_ammo"), PersistentDataType.BYTE);
        return marker != null && marker == (byte) 1;
    }

    public static boolean isLockedSlotItem(JavaPlugin plugin, ItemStack item) {
        if (plugin == null || item == null || item.getType() != Material.BARRIER || !item.hasItemMeta()) {
            return false;
        }
        Byte marker = item.getItemMeta().getPersistentDataContainer()
                .get(new org.bukkit.NamespacedKey(plugin, "hoc_locked_inventory_slot"), PersistentDataType.BYTE);
        return marker != null && marker == (byte) 1;
    }

    private void clearLockedInventoryBarriers(Player player) {
        clearLockedInventoryBarriers(plugin, player);
    }

    private ItemStack lockedSlotItem() {
        ItemStack item = new ItemStack(Material.BARRIER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text("Unavailable Slot", NamedTextColor.RED));
            meta.getPersistentDataContainer().set(
                    new org.bukkit.NamespacedKey(plugin, "hoc_locked_inventory_slot"),
                    PersistentDataType.BYTE,
                    (byte) 1
            );
            item.setItemMeta(meta);
        }
        return item;
    }
}
