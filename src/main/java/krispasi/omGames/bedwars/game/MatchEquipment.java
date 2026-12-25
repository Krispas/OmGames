package krispasi.omGames.bedwars.game;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.item.ShopItemData;
import krispasi.omGames.bedwars.model.TeamColor;
import krispasi.omGames.bedwars.recovery.MatchParticipantMarker;
import krispasi.omGames.bedwars.shop.ShopConfig;
import krispasi.omGames.bedwars.shop.ShopItemBehavior;
import krispasi.omGames.bedwars.shop.ShopItemDefinition;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;

/**
 * The gear players keep during a match: armor, tools, shields and starter items.
 */
public final class MatchEquipment {
    private final GameSession session;
    private final BedwarsManager bedwarsManager;
    final Map<UUID, Integer> armorTiers = new HashMap<>();
    final Map<UUID, Integer> pickaxeTiers = new HashMap<>();
    final Map<UUID, Integer> axeTiers = new HashMap<>();
    final Set<UUID> shearsUnlocked = new HashSet<>();
    final Set<UUID> shieldUnlocked = new HashSet<>();

    MatchEquipment(GameSession session) {
        this.session = session;
        this.bedwarsManager = session.bedwarsManager;
    }

    void reset() {
        armorTiers.clear();
        pickaxeTiers.clear();
        axeTiers.clear();
        shearsUnlocked.clear();
        shieldUnlocked.clear();
    }

    public int getPickaxeTier(UUID playerId) {
        return pickaxeTiers.getOrDefault(playerId, 0);
    }

    public int getArmorTier(UUID playerId) {
        return armorTiers.getOrDefault(playerId, 0);
    }

    public int getAxeTier(UUID playerId) {
        return axeTiers.getOrDefault(playerId, 0);
    }

    public boolean hasShieldUnlocked(UUID playerId) {
        return playerId != null && shieldUnlocked.contains(playerId);
    }

    public void syncToolTiers(Player player) {
        if (player == null) {
            return;
        }
        UUID playerId = player.getUniqueId();
        if (!session.isActive() || !session.isParticipant(playerId)) {
            return;
        }
        if (!session.world().isInArenaWorld(player.getWorld())) {
            return;
        }
        ShopConfig config = bedwarsManager.getShopConfig();
        if (config == null) {
            return;
        }
        int pickaxeTier = resolveToolTier(player, config, ShopItemBehavior.PICKAXE);
        int axeTier = resolveToolTier(player, config, ShopItemBehavior.AXE);
        updateToolTier(pickaxeTiers, playerId, pickaxeTier);
        updateToolTier(axeTiers, playerId, axeTier);
        if (session.inventories().hasInventoryItem(player, Material.SHEARS)) {
            shearsUnlocked.add(playerId);
        } else {
            shearsUnlocked.remove(playerId);
        }
    }

    void giveStarterKit(Player player, TeamColor team) {
        MatchParticipantMarker.mark(bedwarsManager.getPlugin(), player);
        ItemStack sword = new ItemStack(Material.WOODEN_SWORD);
        player.getInventory().addItem(sword);
        equipBaseArmor(player, team);
    }

    private ItemStack colorLeatherArmor(Material material, org.bukkit.Color color) {
        ItemStack item = new ItemStack(material);
        LeatherArmorMeta meta = (LeatherArmorMeta) item.getItemMeta();
        meta.setColor(color);
        meta.setUnbreakable(true);
        meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);
        item.setItemMeta(meta);
        return item;
    }

    private void applyPermanentItems(Player player, TeamColor team) {
        ShopConfig config = bedwarsManager.getShopConfig();
        if (config == null || team == null) {
            return;
        }
        UUID playerId = player.getUniqueId();
        int armorTier = armorTiers.getOrDefault(playerId, 0);
        equipBaseArmor(player, team);
        if (armorTier > 0) {
            equipArmor(player, team, config, armorTier);
        }
        int pickaxeTier = pickaxeTiers.getOrDefault(playerId, 0);
        if (pickaxeTier > 0) {
            equipTieredItem(player, team, config, ShopItemBehavior.PICKAXE, pickaxeTier, GameSession.PICKAXE_MATERIALS);
        }
        int axeTier = axeTiers.getOrDefault(playerId, 0);
        if (axeTier > 0) {
            equipTieredItem(player, team, config, ShopItemBehavior.AXE, axeTier, GameSession.AXE_MATERIALS);
        }
        if (shearsUnlocked.contains(playerId)) {
            giveShears(player, team);
        }
        if (shieldUnlocked.contains(playerId)) {
            giveShield(player, team);
        }
        session.upgrades().applyTeamUpgrades(player, team);
        player.updateInventory();
    }

    void applyPermanentItemsWithShield(Player player, TeamColor team) {
        applyPermanentItems(player, team);
        equipShieldOffhand(player, team);
    }

    private void equipBaseArmor(Player player, TeamColor team) {
        if (team == null) {
            return;
        }
        org.bukkit.Color color = team.dyeColor().getColor();
        player.getInventory().setHelmet(session.skins().applySkinsToItem(player, colorLeatherArmor(Material.LEATHER_HELMET, color)));
        player.getInventory().setChestplate(session.skins().applySkinsToItem(player, colorLeatherArmor(Material.LEATHER_CHESTPLATE, color)));
        player.getInventory().setLeggings(session.skins().applySkinsToItem(player, colorLeatherArmor(Material.LEATHER_LEGGINGS, color)));
        player.getInventory().setBoots(session.skins().applySkinsToItem(player, colorLeatherArmor(Material.LEATHER_BOOTS, color)));
    }

    boolean applyTierUpgrade(Player player,
                                     ShopItemDefinition item,
                                     Map<UUID, Integer> tierMap,
                                     ShopItemBehavior behavior) {
        int tier = item.getTier();
        if (tier <= 0) {
            return false;
        }
        UUID playerId = player.getUniqueId();
        int current = tierMap.getOrDefault(playerId, 0);
        if (behavior == ShopItemBehavior.PICKAXE || behavior == ShopItemBehavior.AXE) {
            if (tier != current + 1) {
                return false;
            }
        } else if (tier <= current) {
            return false;
        }
        tierMap.put(playerId, tier);
        applyPermanentItems(player, session.getTeam(playerId));
        return true;
    }

    boolean applyShears(Player player, ShopItemDefinition item, TeamColor team) {
        UUID playerId = player.getUniqueId();
        if (shearsUnlocked.contains(playerId)) {
            return false;
        }
        shearsUnlocked.add(playerId);
        session.inventories().giveItem(player, item.createPurchaseItem(team));
        session.upgrades().applyTeamUpgrades(player, team);
        return true;
    }

    boolean applyShield(Player player) {
        UUID playerId = player.getUniqueId();
        if (shieldUnlocked.contains(playerId)) {
            return false;
        }
        shieldUnlocked.add(playerId);
        return true;
    }

    private void equipTieredItem(Player player,
                                 TeamColor team,
                                 ShopConfig config,
                                 ShopItemBehavior behavior,
                                 int tier,
                                 Set<Material> removeSet) {
        ShopItemDefinition definition = config.getTieredItem(behavior, tier).orElse(null);
        if (definition == null) {
            return;
        }
        session.inventories().removeItems(player, removeSet);
        ItemStack item = definition.createPurchaseItem(team);
        session.inventories().giveItem(player, session.skins().applySkinsToItem(player, item));
    }

    private int resolveToolTier(Player player, ShopConfig config, ShopItemBehavior behavior) {
        if (player == null || config == null) {
            return 0;
        }
        Map<Integer, ShopItemDefinition> tiered = config.getTieredItems(behavior);
        if (tiered == null || tiered.isEmpty()) {
            return 0;
        }
        Map<Material, Integer> materialTiers = new EnumMap<>(Material.class);
        for (Map.Entry<Integer, ShopItemDefinition> entry : tiered.entrySet()) {
            Integer tier = entry.getKey();
            ShopItemDefinition definition = entry.getValue();
            if (tier == null || tier <= 0 || definition == null) {
                continue;
            }
            Material material = definition.getMaterial();
            if (material == null) {
                continue;
            }
            materialTiers.merge(material, tier, Math::max);
        }
        if (materialTiers.isEmpty()) {
            return 0;
        }
        int foundTier = 0;
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item == null) {
                continue;
            }
            Integer tier = materialTiers.get(item.getType());
            if (tier != null) {
                foundTier = Math.max(foundTier, tier);
            }
        }
        ItemStack main = player.getInventory().getItemInMainHand();
        if (main != null) {
            Integer tier = materialTiers.get(main.getType());
            if (tier != null) {
                foundTier = Math.max(foundTier, tier);
            }
        }
        ItemStack offhand = player.getInventory().getItemInOffHand();
        if (offhand != null) {
            Integer tier = materialTiers.get(offhand.getType());
            if (tier != null) {
                foundTier = Math.max(foundTier, tier);
            }
        }
        return foundTier;
    }

    private void updateToolTier(Map<UUID, Integer> map, UUID playerId, int tier) {
        if (playerId == null) {
            return;
        }
        if (tier <= 0) {
            map.remove(playerId);
        } else {
            map.put(playerId, tier);
        }
    }

    private void equipArmor(Player player, TeamColor team, ShopConfig config, int tier) {
        ShopItemDefinition definition = config.getTieredItem(ShopItemBehavior.ARMOR, tier).orElse(null);
        if (definition == null) {
            return;
        }
        String base = armorBase(definition.getMaterial());
        Material leggings;
        Material boots;
        try {
            leggings = Material.valueOf(base + "_LEGGINGS");
            boots = Material.valueOf(base + "_BOOTS");
        } catch (IllegalArgumentException ex) {
            return;
        }
        org.bukkit.Color color = team.dyeColor().getColor();
        player.getInventory().setHelmet(session.skins().applySkinsToItem(player, colorLeatherArmor(Material.LEATHER_HELMET, color)));
        player.getInventory().setChestplate(session.skins().applySkinsToItem(player, colorLeatherArmor(Material.LEATHER_CHESTPLATE, color)));
        if ("LEATHER".equals(base)) {
            player.getInventory().setLeggings(session.skins().applySkinsToItem(player, colorLeatherArmor(leggings, color)));
            player.getInventory().setBoots(session.skins().applySkinsToItem(player, colorLeatherArmor(boots, color)));
        } else {
            player.getInventory().setLeggings(session.skins().applySkinsToItem(player, makeUnbreakable(new ItemStack(leggings))));
            player.getInventory().setBoots(session.skins().applySkinsToItem(player, makeUnbreakable(new ItemStack(boots))));
        }
    }

    boolean isPunchingStick(ItemStack item) {
        if (item == null || item.getType() != Material.STICK) {
            return false;
        }
        String id = ShopItemData.getId(item);
        return id != null && id.equalsIgnoreCase("knockback_stick");
    }

    private ItemStack makeUnbreakable(ItemStack item) {
        if (item == null) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        meta.setUnbreakable(true);
        meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);
        item.setItemMeta(meta);
        return item;
    }

    private String armorBase(Material material) {
        String name = material.name();
        if (name.endsWith("_HELMET")) {
            return name.substring(0, name.length() - "_HELMET".length());
        }
        if (name.endsWith("_CHESTPLATE")) {
            return name.substring(0, name.length() - "_CHESTPLATE".length());
        }
        if (name.endsWith("_LEGGINGS")) {
            return name.substring(0, name.length() - "_LEGGINGS".length());
        }
        if (name.endsWith("_BOOTS")) {
            return name.substring(0, name.length() - "_BOOTS".length());
        }
        return name;
    }

    private void giveShears(Player player, TeamColor team) {
        ShopConfig config = bedwarsManager.getShopConfig();
        if (config == null) {
            return;
        }
        if (player.getInventory().contains(Material.SHEARS)) {
            return;
        }
        ShopItemDefinition definition = config.getFirstByBehavior(ShopItemBehavior.SHEARS);
        if (definition != null) {
            session.inventories().giveItem(player, definition.createPurchaseItem(team));
        } else {
            session.inventories().giveItem(player, new ItemStack(Material.SHEARS));
        }
    }

    private void giveShield(Player player, TeamColor team) {
        if (session.inventories().countItem(player, Material.SHIELD) > 0) {
            return;
        }
        ItemStack shield = createShieldItem(team);
        if (shield != null) {
            session.inventories().giveItem(player, shield);
        }
    }

    private ItemStack createShieldItem(TeamColor team) {
        ShopConfig config = bedwarsManager.getShopConfig();
        if (config == null) {
            return new ItemStack(Material.SHIELD);
        }
        ShopItemDefinition definition = config.getFirstByBehavior(ShopItemBehavior.SHIELD);
        if (definition != null) {
            return definition.createPurchaseItem(team);
        }
        return new ItemStack(Material.SHIELD);
    }

    void equipShieldOffhand(Player player, TeamColor team) {
        if (player == null) {
            return;
        }
        if (!shieldUnlocked.contains(player.getUniqueId())) {
            return;
        }
        ItemStack offhand = player.getInventory().getItemInOffHand();
        if (offhand != null && offhand.getType() == Material.SHIELD) {
            return;
        }
        ItemStack shield = removeShieldFromStorage(player);
        if (shield == null) {
            shield = createShieldItem(team);
        }
        if (shield == null) {
            shield = new ItemStack(Material.SHIELD);
        }
        if (offhand != null && !offhand.getType().isAir()) {
            Map<Integer, ItemStack> leftovers = player.getInventory().addItem(offhand);
            for (ItemStack leftover : leftovers.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), leftover);
            }
        }
        player.getInventory().setItemInOffHand(shield);
    }

    private ItemStack removeShieldFromStorage(Player player) {
        if (player == null) {
            return null;
        }
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (item == null || item.getType() != Material.SHIELD) {
                continue;
            }
            contents[i] = null;
            player.getInventory().setStorageContents(contents);
            return item;
        }
        return null;
    }

    void downgradeTools(UUID playerId) {
        downgradeTier(pickaxeTiers, playerId);
        downgradeTier(axeTiers, playerId);
    }

    private void downgradeTier(Map<UUID, Integer> map, UUID playerId) {
        int tier = map.getOrDefault(playerId, 0);
        if (tier > 1) {
            map.put(playerId, tier - 1);
        }
    }
}
