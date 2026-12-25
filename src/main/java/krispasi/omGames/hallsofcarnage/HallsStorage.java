package krispasi.omGames.hallsofcarnage;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/**
 * What the team owns together: scrap, coins, camp keys and research.
 */
final class HallsStorage {
    private final HallsSession session;
    private final HallsScenario scenario;
    private final World world;
    private final HallsConfig.BlockPoint origin;
    private final Set<UUID> participants;
    final Set<String> unlockedResearch = new HashSet<>();
    int woodScrap;
    int ironScrap;
    int diamondScrap;
    int redstoneScrap;
    int coins;
    int campBankCoins;
    int campKeys;
    int campKeysEarned;
    int researchPoints;
    int runShame;

    HallsStorage(HallsSession session) {
        this.session = session;
        this.scenario = session.scenario;
        this.world = session.world;
        this.origin = session.origin;
        this.participants = session.participants;
    }

    public boolean handleScrapDeposit(Player player, Block block) {
        if (!session.running || player == null || block == null || !player.getWorld().equals(world)) {
            return false;
        }
        if (session.lives().ghostPlayers.contains(player.getUniqueId())) {
            player.sendActionBar(Component.text("Ghosts cannot deposit scrap.", NamedTextColor.GRAY));
            return true;
        }
        if (block.getX() != session.elevator().elevatorMachineInnerX()
                || block.getY() != origin.y() + 2
                || block.getZ() != origin.z()) {
            return false;
        }
        int deposited = depositSelectedScrap(player.getInventory());
        if (deposited <= 0) {
            player.sendActionBar(Component.text("No scrap to deposit.", NamedTextColor.GRAY));
            return true;
        }
        int gained = multipliedCoins(deposited);
        coins += gained;
        addRunShame(gained);
        world.playSound(block.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.8f, 0.7f);
        session.monsterRuntime.alert(block.getLocation());
        player.sendActionBar(Component.text("Deposited " + deposited + " scrap.", NamedTextColor.GOLD));
        return true;
    }

    String campHudBankProgress() {
        int nextCost = scenario.camp().nextKeyCost(campKeysEarned);
        return nextCost <= 0 ? "complete" : campBankCoins + "/" + nextCost;
    }

    int multipliedCoins(int amount) {
        return Math.max(1, (int) Math.round(amount * session.activeFloorModifiers.coinMultiplier()));
    }

    void addRunShame(int amount) {
        if (amount <= 0 || scenario.endless()) {
            return;
        }
        runShame = Math.max(0, runShame + amount);
    }

    int adjustedCompletionShame() {
        double factor = switch (session.difficultyId) {
            case "easy" -> 3.0;
            case "hard" -> 0.7;
            case "extreme" -> 0.5;
            default -> 1.0;
        };
        return Math.max(0, (int) Math.round(Math.max(0, runShame) * factor));
    }

    int multipliedScrap(int amount) {
        return Math.max(1, (int) Math.round(amount * session.activeFloorModifiers.scrapDropMultiplier()));
    }

    String scrapRewardId(HallsBreakables.PropReward reward) {
        return switch (reward) {
            case WOOD_SCRAP -> "wood_scrap";
            case IRON_SCRAP -> "iron_scrap";
            case DIAMOND_SCRAP -> "diamond_scrap";
            case REDSTONE_SCRAP -> "redstone_scrap";
        };
    }

    private int depositSelectedScrap(PlayerInventory inventory) {
        int slot = inventory.getHeldItemSlot();
        ItemStack selected = inventory.getItem(slot);
        int deposited = depositScrapStack(selected);
        if (deposited > 0) {
            inventory.setItem(slot, null);
        }
        return deposited;
    }

    private int depositScrapStack(ItemStack item) {
        HallsBreakables.PropReward scrapType = session.items().scrapType(item);
        if (scrapType == null) {
            return 0;
        }
        int amount = Math.max(1, item.getAmount());
        switch (scrapType) {
            case WOOD_SCRAP -> woodScrap += amount;
            case IRON_SCRAP -> ironScrap += amount;
            case DIAMOND_SCRAP -> diamondScrap += amount;
            case REDSTONE_SCRAP -> redstoneScrap += amount;
            default -> {
                return 0;
            }
        }
        return amount;
    }

    public boolean addStoredScrap(String rawType, int amount) {
        HallsBreakables.PropReward scrapType = parseScrapReward(rawType);
        if (scrapType == null || amount <= 0) {
            return false;
        }
        switch (scrapType) {
            case WOOD_SCRAP -> woodScrap += amount;
            case IRON_SCRAP -> ironScrap += amount;
            case DIAMOND_SCRAP -> diamondScrap += amount;
            case REDSTONE_SCRAP -> redstoneScrap += amount;
            default -> {
                return false;
            }
        }
        int gained = multipliedCoins(amount);
        coins += gained;
        addRunShame(gained);
        return true;
    }

    boolean addStoredScrapNoCoins(String rawType, int amount) {
        HallsBreakables.PropReward scrapType = parseScrapReward(rawType);
        if (scrapType == null || amount <= 0) {
            return false;
        }
        switch (scrapType) {
            case WOOD_SCRAP -> woodScrap += amount;
            case IRON_SCRAP -> ironScrap += amount;
            case DIAMOND_SCRAP -> diamondScrap += amount;
            case REDSTONE_SCRAP -> redstoneScrap += amount;
            default -> {
                return false;
            }
        }
        return true;
    }

    int storedScrapAmount(String rawType) {
        HallsBreakables.PropReward scrapType = parseScrapReward(rawType);
        if (scrapType == null) {
            return 0;
        }
        return switch (scrapType) {
            case WOOD_SCRAP -> woodScrap;
            case IRON_SCRAP -> ironScrap;
            case DIAMOND_SCRAP -> diamondScrap;
            case REDSTONE_SCRAP -> redstoneScrap;
            default -> 0;
        };
    }

    public int addResearchPoints(int amount) {
        if (amount <= 0) {
            return researchPoints;
        }
        researchPoints += amount;
        addRunShame(amount);
        session.saver().save("test-research-points");
        return researchPoints;
    }

    public static boolean isScrapId(String rawType) {
        return parseScrapReward(rawType) != null;
    }

    private static HallsBreakables.PropReward parseScrapReward(String rawType) {
        if (rawType == null) {
            return null;
        }
        return switch (rawType.trim().toLowerCase(java.util.Locale.ROOT).replace('-', '_').replace(' ', '_')) {
            case "wood", "wood_scrap" -> HallsBreakables.PropReward.WOOD_SCRAP;
            case "iron", "iron_scrap" -> HallsBreakables.PropReward.IRON_SCRAP;
            case "diamond", "diamond_scrap" -> HallsBreakables.PropReward.DIAMOND_SCRAP;
            case "redstone", "redstone_scrap" -> HallsBreakables.PropReward.REDSTONE_SCRAP;
            default -> null;
        };
    }

    boolean spendStoredScrap(Map<String, Integer> cost) {
        if (cost == null || cost.isEmpty()) {
            return true;
        }
        int wood = cost.getOrDefault("wood", cost.getOrDefault("wood_scrap", 0));
        int iron = cost.getOrDefault("iron", cost.getOrDefault("iron_scrap", 0));
        int diamond = cost.getOrDefault("diamond", cost.getOrDefault("diamond_scrap", 0));
        int redstone = cost.getOrDefault("redstone", cost.getOrDefault("redstone_scrap", 0));
        if (!hasStoredScrap(wood, iron, diamond, redstone)) {
            return false;
        }
        woodScrap -= wood;
        ironScrap -= iron;
        diamondScrap -= diamond;
        redstoneScrap -= redstone;
        return true;
    }

    boolean hasStoredScrap(Map<String, Integer> cost) {
        if (cost == null || cost.isEmpty()) {
            return true;
        }
        int wood = cost.getOrDefault("wood", cost.getOrDefault("wood_scrap", 0));
        int iron = cost.getOrDefault("iron", cost.getOrDefault("iron_scrap", 0));
        int diamond = cost.getOrDefault("diamond", cost.getOrDefault("diamond_scrap", 0));
        int redstone = cost.getOrDefault("redstone", cost.getOrDefault("redstone_scrap", 0));
        return hasStoredScrap(wood, iron, diamond, redstone);
    }

    private boolean hasStoredScrap(int wood, int iron, int diamond, int redstone) {
        return woodScrap >= wood && ironScrap >= iron && diamondScrap >= diamond && redstoneScrap >= redstone;
    }

    void depositCampBankCoins() {
        if (coins > 0) {
            campBankCoins += coins;
            coins = 0;
        }
        int earned = 0;
        int nextCost = scenario.camp().nextKeyCost(campKeysEarned);
        while (nextCost > 0 && campBankCoins >= nextCost) {
            campBankCoins -= nextCost;
            campKeys++;
            campKeysEarned++;
            earned++;
            nextCost = scenario.camp().nextKeyCost(campKeysEarned);
        }
        if (earned <= 0) {
            return;
        }
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.getWorld().equals(world)) {
                player.sendMessage(Component.text("Camp bank produced " + earned + " key"
                        + (earned == 1 ? "." : "s."), NamedTextColor.GOLD));
            }
        }
    }

    void unlockRootResearch() {
        if (scenario == null || !scenario.usesResearch()) {
            return;
        }
        unlockedResearch.addAll(scenario.rootResearchNodes());
    }

    boolean isItemResearched(String itemId) {
        if (scenario == null || !scenario.usesResearch()) {
            return true;
        }
        HallsResearchNode node = scenario.researchNodeForItem(itemId);
        return node != null && unlockedResearch.contains(node.id());
    }

    boolean canUnlockResearch(String nodeId) {
        HallsResearchNode node = scenario == null ? null : scenario.researchNode(nodeId);
        if (node == null || unlockedResearch.contains(node.id()) || researchPoints < node.cost()) {
            return false;
        }
        return node.prerequisites().isEmpty()
                || node.prerequisites().stream().anyMatch(unlockedResearch::contains);
    }

    boolean unlockResearch(String nodeId) {
        HallsResearchNode node = scenario == null ? null : scenario.researchNode(nodeId);
        if (node == null || !canUnlockResearch(node.id())) {
            return false;
        }
        researchPoints -= node.cost();
        unlockedResearch.add(node.id());
        session.saver().save("research");
        return true;
    }

    String nextCampKeyProgressLabel() {
        int nextCost = scenario.camp().nextKeyCost(campKeysEarned);
        if (nextCost <= 0) {
            return "key track complete";
        }
        return Math.max(0, nextCost - campBankCoins) + " coins to next key";
    }
}
