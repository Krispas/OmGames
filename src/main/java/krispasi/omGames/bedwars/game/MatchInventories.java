package krispasi.omGames.bedwars.game;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import krispasi.omGames.bedwars.item.ShopItemData;
import krispasi.omGames.bedwars.model.TeamColor;
import krispasi.omGames.bedwars.shop.ShopCost;
import krispasi.omGames.bedwars.shop.ShopItemDefinition;
import krispasi.omGames.bedwars.shop.ShopItemLimit;
import krispasi.omGames.bedwars.shop.ShopItemLimitScope;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Counts, takes and gives items in the inventories of players.
 */
public final class MatchInventories {
    private final GameSession session;

    MatchInventories(GameSession session) {
        this.session = session;
    }

    public int getRemainingLimit(UUID playerId, ShopItemDefinition item) {
        if (playerId == null || item == null) {
            return -1;
        }
        ShopItemLimit limit = item.getLimit();
        if (limit == null || !limit.isValid()) {
            return -1;
        }
        int current = 0;
        if (limit.scope() == ShopItemLimitScope.PLAYER) {
            Map<String, Integer> counts = session.purchases().playerPurchaseCounts.get(playerId);
            current = counts != null ? counts.getOrDefault(item.getId(), 0) : 0;
        } else if (limit.scope() == ShopItemLimitScope.TEAM) {
            TeamColor team = session.getTeam(playerId);
            if (team == null) {
                return 0;
            }
            Map<String, Integer> counts = session.purchases().teamPurchaseCounts.get(team);
            current = counts != null ? counts.getOrDefault(item.getId(), 0) : 0;
        }
        int remaining = limit.amount() - current;
        return Math.max(0, remaining);
    }

    public int getRemainingCarryAmount(UUID playerId, ShopItemDefinition item) {
        if (playerId == null || item == null) {
            return -1;
        }
        int maxCarryAmount = item.getMaxCarryAmount();
        if (maxCarryAmount <= 0) {
            return -1;
        }
        Player player = Bukkit.getPlayer(playerId);
        if (player == null) {
            return 0;
        }
        return Math.max(0, maxCarryAmount - countCarriedShopItem(player, item.getId()));
    }

    boolean hasInventoryItem(Player player, Material material) {
        if (player == null || material == null) {
            return false;
        }
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item != null && item.getType() == material) {
                return true;
            }
        }
        ItemStack main = player.getInventory().getItemInMainHand();
        if (main != null && main.getType() == material) {
            return true;
        }
        ItemStack offhand = player.getInventory().getItemInOffHand();
        return offhand != null && offhand.getType() == material;
    }

    boolean hasResources(Player player, ShopCost cost) {
        if (cost == null || !cost.isValid()) {
            return true;
        }
        int remaining = cost.amount();
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item == null || item.getType() != cost.material()) {
                continue;
            }
            remaining -= item.getAmount();
            if (remaining <= 0) {
                return true;
            }
        }
        ItemStack offhand = player.getInventory().getItemInOffHand();
        if (offhand != null && offhand.getType() == cost.material()) {
            remaining -= offhand.getAmount();
        }
        return remaining <= 0;
    }

    int countItem(Player player, Material material) {
        int count = 0;
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item != null && item.getType() == material) {
                count += item.getAmount();
            }
        }
        ItemStack offhand = player.getInventory().getItemInOffHand();
        if (offhand != null && offhand.getType() == material) {
            count += offhand.getAmount();
        }
        return count;
    }

    int countCarriedShopItem(Player player, String itemId) {
        if (player == null || itemId == null || itemId.isBlank()) {
            return 0;
        }
        int count = 0;
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item == null) {
                continue;
            }
            if (itemId.equalsIgnoreCase(ShopItemData.getId(item))) {
                count += item.getAmount();
            }
        }
        ItemStack offhand = player.getInventory().getItemInOffHand();
        if (offhand != null && itemId.equalsIgnoreCase(ShopItemData.getId(offhand))) {
            count += offhand.getAmount();
        }
        return count;
    }

    void removeResources(Player player, ShopCost cost) {
        if (cost == null || !cost.isValid()) {
            return;
        }
        int remaining = cost.amount();
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (item == null || item.getType() != cost.material()) {
                continue;
            }
            int amount = item.getAmount();
            if (amount <= remaining) {
                remaining -= amount;
                contents[i] = null;
            } else {
                item.setAmount(amount - remaining);
                remaining = 0;
            }
            if (remaining <= 0) {
                break;
            }
        }
        player.getInventory().setStorageContents(contents);
        if (remaining > 0) {
            ItemStack offhand = player.getInventory().getItemInOffHand();
            if (offhand != null && offhand.getType() == cost.material()) {
                int amount = offhand.getAmount();
                if (amount <= remaining) {
                    player.getInventory().setItemInOffHand(null);
                } else {
                    offhand.setAmount(amount - remaining);
                }
            }
        }
    }

    void giveItem(Player player, ItemStack item) {
        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(item);
        for (ItemStack leftover : leftovers.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), leftover);
        }
    }

    void removeItems(Player player, Set<Material> materials) {
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (item != null && materials.contains(item.getType())) {
                contents[i] = null;
            }
        }
        player.getInventory().setStorageContents(contents);
        ItemStack offhand = player.getInventory().getItemInOffHand();
        if (offhand != null && materials.contains(offhand.getType())) {
            player.getInventory().setItemInOffHand(null);
        }
    }
}
