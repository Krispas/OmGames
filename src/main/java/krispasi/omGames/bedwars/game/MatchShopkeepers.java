package krispasi.omGames.bedwars.game;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.gui.ShopMenu;
import krispasi.omGames.bedwars.gui.UpgradeShopMenu;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.ShopLocation;
import krispasi.omGames.bedwars.model.ShopType;
import krispasi.omGames.bedwars.shop.ShopCategoryType;
import krispasi.omGames.bedwars.shop.ShopConfig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;

/**
 * The villagers that sell items and upgrades.
 */
public final class MatchShopkeepers {
    private final GameSession session;
    private final BedwarsManager bedwarsManager;
    private final Arena arena;
    private final Set<UUID> shopNpcIds = new HashSet<>();

    MatchShopkeepers(GameSession session) {
        this.session = session;
        this.bedwarsManager = session.bedwarsManager;
        this.arena = session.arena;
    }

    void reset() {
        shopNpcIds.clear();
    }

    public void openShop(Player player, ShopType type) {
        if (!session.isActive() || !session.isParticipant(player.getUniqueId()) || !session.world().isInArenaWorld(player.getWorld())) {
            return;
        }
        if (type == ShopType.UPGRADES) {
            new UpgradeShopMenu(session, player).open(player);
            return;
        }
        ShopConfig config = bedwarsManager.getShopConfig();
        if (config == null) {
            player.sendMessage(Component.text("Shop config is not loaded.", NamedTextColor.RED));
            return;
        }
        new ShopMenu(session, config, ShopCategoryType.QUICK_BUY, player).open(player);
    }

    void spawnShops() {
        despawnShops();
        World world = arena.getWorld();
        if (world == null) {
            return;
        }
        for (ShopLocation main : arena.getMainShops().values()) {
            if (main != null) {
                spawnShopNpc(world, main, ShopType.ITEM);
            }
        }
        for (ShopLocation upgrades : arena.getUpgradeShops().values()) {
            if (upgrades != null) {
                spawnShopNpc(world, upgrades, ShopType.UPGRADES);
            }
        }
    }

    void despawnShops() {
        for (UUID id : shopNpcIds) {
            org.bukkit.entity.Entity entity = Bukkit.getEntity(id);
            if (entity != null) {
                entity.remove();
            }
        }
        shopNpcIds.clear();
        World world = arena.getWorld();
        if (world == null) {
            return;
        }
        for (org.bukkit.entity.Entity entity : world.getEntitiesByClass(Villager.class)) {
            if (entity.getScoreboardTags().contains(GameSession.ITEM_SHOP_TAG)
                    || entity.getScoreboardTags().contains(GameSession.UPGRADES_SHOP_TAG)) {
                entity.remove();
            }
        }
    }

    private void spawnShopNpc(World world, ShopLocation location, ShopType type) {
        Location spawn = location.toLocation(world);
        clearExistingShopNpc(world, spawn);
        Villager villager = world.spawn(spawn, Villager.class, entity -> {
            entity.setAI(false);
            entity.setInvulnerable(true);
            entity.setCollidable(false);
            entity.setSilent(true);
            entity.setRemoveWhenFarAway(false);
            entity.setPersistent(true);
            entity.customName(Component.text(type.displayName(), NamedTextColor.YELLOW));
            entity.setCustomNameVisible(true);
            entity.addScoreboardTag(type == ShopType.ITEM ? GameSession.ITEM_SHOP_TAG : GameSession.UPGRADES_SHOP_TAG);
        });
        shopNpcIds.add(villager.getUniqueId());
    }

    private void clearExistingShopNpc(World world, Location spawn) {
        if (world == null || spawn == null) {
            return;
        }
        int blockX = spawn.getBlockX();
        int blockY = spawn.getBlockY();
        int blockZ = spawn.getBlockZ();
        for (org.bukkit.entity.Entity entity : world.getNearbyEntities(spawn, 0.6, 0.6, 0.6)) {
            if (!(entity instanceof Villager villager)) {
                continue;
            }
            Location location = villager.getLocation();
            if (location.getBlockX() == blockX
                    && location.getBlockY() == blockY
                    && location.getBlockZ() == blockZ) {
                villager.remove();
            }
        }
    }
}
