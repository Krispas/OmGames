package krispasi.omGames.bedwars.game;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import krispasi.omGames.bedwars.model.BedState;
import krispasi.omGames.bedwars.model.TeamColor;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;

/**
 * Ender chests that only exist during a match.
 */
public final class MatchEnderChests {
    private final GameSession session;
    private final Map<UUID, TeamColor> assignments;
    final Map<UUID, Inventory> fakeEnderChests = new HashMap<>();

    MatchEnderChests(GameSession session) {
        this.session = session;
        this.assignments = session.assignments;
    }

    void reset() {
        fakeEnderChests.clear();
    }

    public void openFakeEnderChest(Player viewer, UUID ownerId) {
        if (viewer == null) {
            return;
        }
        Inventory inventory = getFakeEnderChest(ownerId != null ? ownerId : viewer.getUniqueId());
        if (inventory != null) {
            viewer.openInventory(inventory);
        }
    }

    public Inventory getFakeEnderChest(UUID ownerId) {
        if (ownerId == null) {
            return null;
        }
        return fakeEnderChests.computeIfAbsent(ownerId,
                id -> Bukkit.createInventory(null, 27, Component.text("Ender Chest")));
    }

    public boolean canAccessBaseChest(Player player, Block block) {
        if (player == null || block == null) {
            return false;
        }
        TeamColor ownerTeam = session.bases().resolveBaseOwner(block);
        if (ownerTeam == null) {
            return true;
        }
        TeamColor playerTeam = session.getTeam(player.getUniqueId());
        if (playerTeam == ownerTeam || session.beds().getBedState(ownerTeam) == BedState.DESTROYED) {
            return true;
        }
        return session.customItemRuntime.hasChestLockpickAccess(player.getUniqueId(), ownerTeam);
    }

    public UUID resolveAccessibleEnderChestOwner(Player player, Block chestBlock, boolean allowLockpickAccess) {
        if (player == null) {
            return null;
        }
        TeamColor ownerTeam = session.bases().resolveBaseOwner(chestBlock);
        UUID overrideOwner = allowLockpickAccess && ownerTeam != null
                ? session.customItemRuntime.resolveEnderChestLockpickTarget(player.getUniqueId(), ownerTeam)
                : null;
        return overrideOwner != null ? overrideOwner : player.getUniqueId();
    }

    public Inventory getAccessibleEnderChest(Player player, Block chestBlock, boolean allowLockpickAccess) {
        UUID ownerId = resolveAccessibleEnderChestOwner(player, chestBlock, allowLockpickAccess);
        return ownerId == null ? null : getFakeEnderChest(ownerId);
    }

    public void openAccessibleEnderChest(Player player, Block chestBlock, boolean allowLockpickAccess) {
        UUID ownerId = resolveAccessibleEnderChestOwner(player, chestBlock, allowLockpickAccess);
        openFakeEnderChest(player, ownerId);
    }

    void closeFakeEnderChests() {
        for (UUID playerId : assignments.keySet()) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null) {
                continue;
            }
            Inventory open = player.getOpenInventory().getTopInventory();
            if (fakeEnderChests.containsValue(open)) {
                player.closeInventory();
            }
        }
        for (Inventory inventory : fakeEnderChests.values()) {
            inventory.clear();
        }
    }
}
