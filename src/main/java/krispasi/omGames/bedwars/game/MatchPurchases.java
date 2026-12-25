package krispasi.omGames.bedwars.game;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.event.BedwarsMatchEventType;
import krispasi.omGames.bedwars.item.CustomItemData;
import krispasi.omGames.bedwars.item.CustomItemDefinition;
import krispasi.omGames.bedwars.model.TeamColor;
import krispasi.omGames.bedwars.shop.ShopCost;
import krispasi.omGames.bedwars.shop.ShopItemBehavior;
import krispasi.omGames.bedwars.shop.ShopItemDefinition;
import krispasi.omGames.bedwars.shop.ShopItemLimit;
import krispasi.omGames.bedwars.shop.ShopItemLimitScope;
import krispasi.omGames.bedwars.upgrade.TeamUpgradeState;
import krispasi.omGames.bedwars.upgrade.TeamUpgradeType;
import krispasi.omGames.bedwars.upgrade.TrapType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Buying items, upgrades and traps.
 */
public final class MatchPurchases {
    private static final Set<Material> WOODEN_SWORD_ONLY = EnumSet.of(Material.WOODEN_SWORD);
    private static final Set<Material> BOW_MATERIALS = EnumSet.of(Material.BOW);
    private static final int TRAP_MAX_COUNT = 3;

    private final GameSession session;
    private final BedwarsManager bedwarsManager;
    final Map<TeamColor, Map<String, Integer>> teamPurchaseCounts = new EnumMap<>(TeamColor.class);
    final Map<UUID, Map<String, Integer>> playerPurchaseCounts = new HashMap<>();

    MatchPurchases(GameSession session) {
        this.session = session;
        this.bedwarsManager = session.bedwarsManager;
    }

    void reset() {
        teamPurchaseCounts.clear();
        playerPurchaseCounts.clear();
    }

    public boolean handleShopPurchase(Player player, ShopItemDefinition item) {
        if (!session.isActive() || !session.isParticipant(player.getUniqueId()) || !session.world().isInArenaWorld(player.getWorld())) {
            return false;
        }
        String blockedByMatchEventReason = session.events().getShopItemBlockedByMatchEventReason(item);
        if (blockedByMatchEventReason != null) {
            player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            player.sendMessage(Component.text(blockedByMatchEventReason, NamedTextColor.RED));
            return false;
        }
        if (!session.rotatingItems().isRotatingItemAvailable(item)) {
            player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            player.sendMessage(Component.text("This rotating item is not available in this match.", NamedTextColor.RED));
            return false;
        }
        if (item.getBehavior() == ShopItemBehavior.UPGRADE) {
            return handleUpgradePurchaseInternal(player, item.getUpgradeType());
        }
        ShopCost cost = session.events().getEffectiveShopCost(item);
        if (cost == null || !cost.isValid() || !session.inventories().hasResources(player, cost)) {
            player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return false;
        }
        if (!canPurchaseLimitedItem(player, item)) {
            player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            player.sendMessage(Component.text("Purchase limit reached.", NamedTextColor.RED));
            return false;
        }
        if (!canCarryPurchasedItem(player, item)) {
            player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            int maxCarryAmount = item.getMaxCarryAmount();
            if (maxCarryAmount > 0) {
                player.sendMessage(Component.text("You can only carry " + maxCarryAmount + " of this item.", NamedTextColor.RED));
            }
            return false;
        }
        if (!grantPurchasedItem(player, item)) {
            player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return false;
        }
        session.inventories().removeResources(player, cost);
        recordLimitedPurchase(player, item);
        if (item.getBehavior() == ShopItemBehavior.SHIELD) {
            session.equipment().equipShieldOffhand(player, session.getTeam(player.getUniqueId()));
            player.updateInventory();
        }
        player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.2f);
        return true;
    }

    public boolean handleUpgradePurchase(Player player, TeamUpgradeType type) {
        return handleUpgradePurchaseInternal(player, type);
    }

    private boolean handleUpgradePurchaseInternal(Player player, TeamUpgradeType type) {
        if (player == null || type == null) {
            return false;
        }
        if (!session.isActive() || !session.isParticipant(player.getUniqueId()) || !session.world().isInArenaWorld(player.getWorld())) {
            return false;
        }
        if (!session.rotatingItems().isRotatingUpgradeAvailable(type)) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            player.sendMessage(Component.text("This rotating upgrade is not available in this match.", NamedTextColor.RED));
            return false;
        }
        TeamColor team = session.getTeam(player.getUniqueId());
        if (team == null) {
            return false;
        }
        TeamUpgradeState state = session.upgrades().getUpgradeState(team);
        int currentTier = type == TeamUpgradeType.WARDEN_FAMILY
                ? getSharedUpgradeTier(type)
                : state.getTier(type);
        ShopCost shopCost = getEffectiveUpgradeCost(type, currentTier);
        if (shopCost == null || !shopCost.isValid()) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return false;
        }
        if (!session.inventories().hasResources(player, shopCost)) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return false;
        }
        int nextTier = currentTier + 1;
        if (type == TeamUpgradeType.WARDEN_FAMILY) {
            setSharedUpgradeTier(type, nextTier);
        } else {
            state.setTier(type, nextTier);
        }
        session.inventories().removeResources(player, shopCost);
        if (type == TeamUpgradeType.FORGE && session.generatorManager != null) {
            session.generatorManager.setBaseForgeTier(team, nextTier);
        }
        if (type == TeamUpgradeType.BROKEN_MIRROR && session.karmaRuntime != null) {
            session.karmaRuntime.applyBrokenMirrorLevel(team);
        }
        if (type == TeamUpgradeType.WARDEN_FAMILY && session.wardenFamilyRuntime != null) {
            session.wardenFamilyRuntime.applySharedTier(nextTier);
        }
        session.upgrades().applyTeamUpgradeEffects(team);
        session.upgrades().announceTeamUpgrade(team, player, type, nextTier);
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.2f);
        return true;
    }

    public boolean handleTrapPurchase(Player player, TrapType trap) {
        if (!session.isActive() || !session.isParticipant(player.getUniqueId()) || !session.world().isInArenaWorld(player.getWorld())) {
            return false;
        }
        if (trap == null) {
            return false;
        }
        TeamColor team = session.getTeam(player.getUniqueId());
        if (team == null) {
            return false;
        }
        TeamUpgradeState state = session.upgrades().getUpgradeState(team);
        if (!session.rotatingItems().isRotatingTrapAvailable(trap)) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return false;
        }
        ShopCost shopCost = getEffectiveTrapCost(team, trap);
        if (shopCost == null || !shopCost.isValid()) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return false;
        }
        if (!session.inventories().hasResources(player, shopCost)) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return false;
        }
        state.addTrap(trap);
        session.inventories().removeResources(player, shopCost);
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.2f);
        return true;
    }

    private boolean canPurchaseLimitedItem(Player player, ShopItemDefinition item) {
        ShopItemLimit limit = item.getLimit();
        if (limit == null || !limit.isValid()) {
            return true;
        }
        ShopItemLimitScope scope = limit.scope();
        String itemId = item.getId();
        if (scope == ShopItemLimitScope.PLAYER) {
            Map<String, Integer> counts = playerPurchaseCounts.get(player.getUniqueId());
            int current = counts != null ? counts.getOrDefault(itemId, 0) : 0;
            return current < limit.amount();
        }
        if (scope == ShopItemLimitScope.TEAM) {
            TeamColor team = session.getTeam(player.getUniqueId());
            if (team == null) {
                return false;
            }
            Map<String, Integer> counts = teamPurchaseCounts.get(team);
            int current = counts != null ? counts.getOrDefault(itemId, 0) : 0;
            return current < limit.amount();
        }
        return true;
    }

    private boolean canCarryPurchasedItem(Player player, ShopItemDefinition item) {
        return canCarryAdditionalAmount(player, item, item != null ? item.getAmount() : 0);
    }

    public boolean canCarryAdditionalAmount(Player player, ShopItemDefinition item, int amount) {
        if (player == null || item == null) {
            return false;
        }
        int maxCarryAmount = item.getMaxCarryAmount();
        if (maxCarryAmount <= 0) {
            return true;
        }
        return session.inventories().countCarriedShopItem(player, item.getId()) + Math.max(1, amount) <= maxCarryAmount;
    }

    private void recordLimitedPurchase(Player player, ShopItemDefinition item) {
        ShopItemLimit limit = item.getLimit();
        if (limit == null || !limit.isValid()) {
            return;
        }
        ShopItemLimitScope scope = limit.scope();
        String itemId = item.getId();
        if (scope == ShopItemLimitScope.PLAYER) {
            playerPurchaseCounts
                    .computeIfAbsent(player.getUniqueId(), key -> new HashMap<>())
                    .merge(itemId, 1, Integer::sum);
            return;
        }
        if (scope == ShopItemLimitScope.TEAM) {
            TeamColor team = session.getTeam(player.getUniqueId());
            if (team == null) {
                return;
            }
            teamPurchaseCounts
                    .computeIfAbsent(team, key -> new HashMap<>())
                    .merge(itemId, 1, Integer::sum);
        }
    }

    public int getUpgradeTier(TeamColor team, TeamUpgradeType type) {
        if (type == TeamUpgradeType.WARDEN_FAMILY) {
            return getSharedUpgradeTier(type);
        }
        if (team == null) {
            return 0;
        }
        return session.upgrades().getUpgradeState(team).getTier(type);
    }

    public int getSharedUpgradeTier(TeamUpgradeType type) {
        if (type == null) {
            return 0;
        }
        int tier = 0;
        for (TeamColor team : session.teamsInMatch) {
            tier = Math.max(tier, session.upgrades().getUpgradeState(team).getTier(type));
        }
        return tier;
    }

    public void setSharedUpgradeTier(TeamUpgradeType type, int tier) {
        if (type == null) {
            return;
        }
        int clamped = Math.max(0, Math.min(type.maxTier(), tier));
        for (TeamColor team : session.teamsInMatch) {
            session.upgrades().getUpgradeState(team).setTier(type, clamped);
        }
        if (type == TeamUpgradeType.WARDEN_FAMILY && session.wardenFamilyRuntime != null) {
            session.wardenFamilyRuntime.applySharedTier(clamped);
        }
    }

    public ShopCost getEffectiveTrapCost(TeamColor team, TrapType trap) {
        if (team == null || trap == null) {
            return null;
        }
        TeamUpgradeState state = session.upgrades().getUpgradeState(team);
        int count = state.getTrapCount();
        if (count >= TRAP_MAX_COUNT) {
            return null;
        }
        if (trap.oneTimePurchase() && state.hasPurchasedTrap(trap)) {
            return null;
        }
        return getEffectiveTrapCost(trap, count);
    }

    boolean grantPurchasedItem(Player player, ShopItemDefinition item) {
        TeamColor team = session.getTeam(player.getUniqueId());
        ShopItemBehavior behavior = item.getBehavior();
        CustomItemDefinition custom = resolveCustomPurchaseDefinition(item);
        return switch (behavior) {
            case BLOCK, UTILITY, POTION -> {
                session.inventories().giveItem(player, createPurchaseItem(player, item, team));
                if (behavior == ShopItemBehavior.UTILITY
                        && team != null
                        && session.upgrades().hasTeamUpgrade(team, TeamUpgradeType.FIRE_ASPECT)
                        && GameSession.ATTACK_MATERIALS.contains(item.getMaterial())) {
                    session.upgrades().applyFireAspect(player);
                }
                yield true;
            }
            case SWORD -> {
                if (item.getMaterial() != Material.WOODEN_SWORD) {
                    session.inventories().removeItems(player, WOODEN_SWORD_ONLY);
                }
                session.inventories().giveItem(player, createPurchaseItem(player, item, team));
                if (team != null && session.upgrades().hasTeamUpgrade(team, TeamUpgradeType.SHARPNESS)) {
                    session.upgrades().applySharpness(player);
                }
                if (team != null && session.upgrades().hasTeamUpgrade(team, TeamUpgradeType.FIRE_ASPECT)) {
                    session.upgrades().applyFireAspect(player);
                }
                yield true;
            }
            case BOW -> {
                session.inventories().removeItems(player, BOW_MATERIALS);
                session.inventories().giveItem(player, createPurchaseItem(player, item, team));
                yield true;
            }
            case CROSSBOW -> {
                if (session.inventories().countItem(player, Material.CROSSBOW) >= 3) {
                    yield false;
                }
                session.inventories().giveItem(player, createPurchaseItem(player, item, team));
                yield true;
            }
            case ARMOR -> session.equipment().applyTierUpgrade(player, item, session.equipment().armorTiers, ShopItemBehavior.ARMOR);
            case PICKAXE -> session.equipment().applyTierUpgrade(player, item, session.equipment().pickaxeTiers, ShopItemBehavior.PICKAXE);
            case AXE -> session.equipment().applyTierUpgrade(player, item, session.equipment().axeTiers, ShopItemBehavior.AXE);
            case SHEARS -> session.equipment().applyShears(player, item, team);
            case SHIELD -> session.equipment().applyShield(player);
            case UPGRADE -> handleUpgradePurchaseInternal(player, item.getUpgradeType());
        };
    }

    private CustomItemDefinition resolveCustomPurchaseDefinition(ShopItemDefinition item) {
        if (item == null) {
            return null;
        }
        String customId = item.getCustomItemId();
        if (customId == null || customId.isBlank()) {
            return null;
        }
        return bedwarsManager.getCustomItemConfig().getItem(customId);
    }

    private ItemStack createPurchaseItem(Player player, ShopItemDefinition item, TeamColor team) {
        ItemStack stack = createEventAdjustedPurchaseItem(item, team);
        applyCustomItemMetadata(stack, item);
        return session.skins().applySkinsToItem(player, stack);
    }

    private ItemStack createEventAdjustedPurchaseItem(ShopItemDefinition item, TeamColor team) {
        if (item == null) {
            return null;
        }
        if (session.events().activeMatchEvent == BedwarsMatchEventType.APRIL_FOOLS
                && "bedrock".equalsIgnoreCase(item.getId())) {
            ItemStack stack = new ItemStack(Material.BARRIER, Math.max(1, item.getAmount()));
            ItemMeta meta = stack.getItemMeta();
            meta.displayName(Component.text("Barrier", NamedTextColor.RED));
            meta.lore(List.of(
                    Component.text("April Fools.", NamedTextColor.RED),
                    Component.text("The bedrock was fake.", NamedTextColor.GRAY)
            ));
            stack.setItemMeta(meta);
            return stack;
        }
        return item.createPurchaseItem(team);
    }

    private void applyCustomItemMetadata(ItemStack item, ShopItemDefinition definition) {
        if (item == null || definition == null) {
            return;
        }
        String customId = definition.getCustomItemId();
        if (customId == null || customId.isBlank()) {
            return;
        }
        CustomItemDefinition custom = bedwarsManager.getCustomItemConfig().getItem(customId);
        if (custom == null) {
            return;
        }
        if (custom.getUses() > 0) {
            ItemMeta meta = item.getItemMeta();
            if (meta == null) {
                return;
            }
            CustomItemData.markUnique(meta);
            CustomItemData.setUses(meta, custom.getUses());
            updateUsesLore(meta, custom.getUses());
            item.setItemMeta(meta);
        }
    }

    private void updateUsesLore(ItemMeta meta, int uses) {
        if (meta == null) {
            return;
        }
        List<Component> lore = meta.lore();
        if (lore == null) {
            lore = new ArrayList<>();
        } else {
            lore = new ArrayList<>(lore);
        }
        Component line = Component.text("Uses: " + uses, NamedTextColor.GRAY);
        boolean replaced = false;
        for (int i = 0; i < lore.size(); i++) {
            Component existing = lore.get(i);
            if (existing == null) {
                continue;
            }
            String plain = PlainTextComponentSerializer.plainText().serialize(existing);
            if (plain != null && plain.toLowerCase(Locale.ROOT).startsWith("uses:")) {
                lore.set(i, line);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            lore.add(line);
        }
        meta.lore(lore);
    }

    public ShopCost getEffectiveUpgradeCost(TeamUpgradeType type, int currentTier) {
        if (type == null) {
            return null;
        }
        int cost = type.nextCost(currentTier);
        if (cost < 0) {
            return null;
        }
        if (session.events().activeMatchEvent == BedwarsMatchEventType.CHAOS) {
            return session.events().resolveChaosShopCost("upgrade:" + type.name() + ":" + currentTier);
        }
        return new ShopCost(Material.DIAMOND, cost);
    }

    public ShopCost getEffectiveTrapCost(TrapType trap, int trapCount) {
        if (trap == null || trapCount < 0 || trapCount >= TRAP_MAX_COUNT) {
            return null;
        }
        int baseCost = trap.baseCost(session.maxTeamSize);
        int cost = baseCost * (1 << trapCount);
        if (cost <= 0) {
            return null;
        }
        if (session.events().activeMatchEvent == BedwarsMatchEventType.CHAOS) {
            return session.events().resolveChaosShopCost("trap:" + trap.name() + ":" + trapCount);
        }
        return new ShopCost(Material.DIAMOND, cost);
    }
}
