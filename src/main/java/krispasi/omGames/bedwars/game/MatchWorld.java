package krispasi.omGames.bedwars.game;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.generator.GeneratorInfo;
import krispasi.omGames.bedwars.generator.GeneratorType;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.BlockPoint;
import krispasi.omGames.bedwars.model.TeamColor;
import krispasi.omGames.bedwars.recovery.MatchParticipantMarker;
import krispasi.omGames.bedwars.recovery.MatchWorldJournal;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * The map of a match: placed blocks, and restoring everything afterwards.
 */
public final class MatchWorld {
    public static final String MOON_BIG_ASTEROID_TAG = "bw_moon_big_asteroid";

    private final GameSession session;
    private final BedwarsManager bedwarsManager;
    private final Arena arena;
    private final Map<UUID, TeamColor> assignments;
    final Set<BlockPoint> placedBlocks = new HashSet<>();
    // How the map looked before the match. Open from the lobby phase until the map is restored.
    MatchWorldJournal worldJournal;
    private final Map<BlockPoint, ItemStack> placedBlockItems = new HashMap<>();
    private final Set<Long> forcedChunks = new HashSet<>();

    MatchWorld(GameSession session) {
        this.session = session;
        this.bedwarsManager = session.bedwarsManager;
        this.arena = session.arena;
        this.assignments = session.assignments;
    }

    void reset() {
        placedBlocks.clear();
        placedBlockItems.clear();
        forcedChunks.clear();
    }

    public boolean isInArenaWorld(World world) {
        return world != null && world.getName().equalsIgnoreCase(arena.getWorldName());
    }

    public boolean isPlacedBlock(BlockPoint point) {
        return placedBlocks.contains(point);
    }

    public boolean isPlacementBlocked(BlockPoint point) {
        int baseRadius = arena.getBaseGeneratorRadius();
        int advancedRadius = arena.getAdvancedGeneratorRadius();
        if (baseRadius <= 0 && advancedRadius <= 0) {
            return false;
        }
        for (GeneratorInfo generator : arena.getGenerators()) {
            int radius = generator.type() == GeneratorType.BASE ? baseRadius : advancedRadius;
            if (radius <= 0) {
                continue;
            }
            if (isWithinRadius(point, generator.location(), radius)) {
                return true;
            }
        }
        return false;
    }

    public boolean isInsideMap(BlockPoint point) {
        BlockPoint corner1 = arena.getCorner1();
        BlockPoint corner2 = arena.getCorner2();
        if (corner1 == null || corner2 == null) {
            return true;
        }
        int minX = Math.min(corner1.x(), corner2.x());
        int maxX = Math.max(corner1.x(), corner2.x());
        int minY = Math.min(corner1.y(), corner2.y());
        int maxY = Math.max(corner1.y(), corner2.y());
        int minZ = Math.min(corner1.z(), corner2.z());
        int maxZ = Math.max(corner1.z(), corner2.z());
        return point.x() >= minX && point.x() <= maxX
                && point.y() >= minY && point.y() <= maxY
                && point.z() >= minZ && point.z() <= maxZ;
    }

    /**
     * For events that already changed the block and hand over its previous state.
     */
    public void rememberOriginalBlock(BlockState replaced) {
        if (replaced != null && worldJournal != null) {
            worldJournal.record(new BlockPoint(replaced.getX(), replaced.getY(), replaced.getZ()),
                    replaced.getBlockData());
        }
    }

    public boolean isChangedBlock(BlockPoint point) {
        return placedBlocks.contains(point) || worldJournal != null && worldJournal.contains(point);
    }

    public void recordPlacedBlock(BlockPoint point) {
        recordPlacedBlock(point, null);
    }

    public void recordPlacedBlock(BlockPoint point, ItemStack item) {
        if (point == null) {
            return;
        }
        placedBlocks.add(point);
        if (worldJournal != null) {
            // Blocks that replace something are remembered before they are placed; the rest went into air.
            worldJournal.record(point, Material.AIR.createBlockData());
        }
        if (item == null || item.getType() == Material.AIR) {
            placedBlockItems.remove(point);
            return;
        }
        ItemStack stored = item.clone();
        stored.setAmount(1);
        placedBlockItems.put(point, stored);
    }

    public void removePlacedBlock(BlockPoint point) {
        placedBlocks.remove(point);
        placedBlockItems.remove(point);
        session.events().moonBigAsteroidCrateLoot.remove(point);
        if (session.proximityMineRuntime != null) {
            session.proximityMineRuntime.remove(point);
        }
    }

    public ItemStack removePlacedBlockItem(BlockPoint point) {
        placedBlocks.remove(point);
        session.events().moonBigAsteroidCrateLoot.remove(point);
        if (session.proximityMineRuntime != null) {
            session.proximityMineRuntime.remove(point);
        }
        return placedBlockItems.remove(point);
    }

    private boolean isWithinRadius(BlockPoint a, BlockPoint b, int radius) {
        int dx = a.x() - b.x();
        int dz = a.z() - b.z();
        return dx * dx + dz * dz <= radius * radius;
    }

    /**
     * Must be called before match code changes a block that players did not place themselves.
     */
    public void rememberOriginalBlock(Block block) {
        if (block != null && worldJournal != null) {
            worldJournal.record(block);
        }
    }

    void cleanupWorld() {
        World world = arena.getWorld();
        if (world == null) {
            return;
        }
        clearDroppedItems(world);
        clearContainerInventories(world);
        session.shopkeepers().despawnShops();
        session.beds().removeActivePlacedBeds();
        for (BlockPoint point : placedBlocks) {
            world.getBlockAt(point.x(), point.y(), point.z()).setType(Material.AIR, false);
        }
        if (worldJournal != null) {
            worldJournal.restore(world);
        }
        session.beds().restoreBeds();
        Location lobby = bedwarsManager.getLobbyLocation();
        Set<UUID> relocatedPlayers = new HashSet<>();
        for (UUID playerId : assignments.keySet()) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || session.connections().hasLeftArena(playerId)) {
                continue;
            }
            relocatedPlayers.add(playerId);
            MatchParticipantMarker.remove(bedwarsManager.getPlugin(), player);
            player.setGameMode(GameMode.SURVIVAL);
            player.setAllowFlight(false);
            player.setFlying(false);
            player.getInventory().clear();
            player.getInventory().setArmorContents(null);
            player.getInventory().setItemInOffHand(null);
            session.upgrades().clearUpgradeEffects(player);
            if (lobby != null) {
                player.teleport(lobby);
                player.setRespawnLocation(lobby, true);
            }
        }
        if (lobby == null) {
            return;
        }
        for (Player player : world.getPlayers()) {
            if (player == null || relocatedPlayers.contains(player.getUniqueId())) {
                continue;
            }
            if (player.getGameMode() != GameMode.SPECTATOR) {
                continue;
            }
            session.upgrades().clearUpgradeEffects(player);
            session.sidebar().restoreSidebar(player.getUniqueId());
            player.teleport(lobby);
            player.setRespawnLocation(lobby, true);
        }
    }

    void prepareWorld() {
        World world = arena.getWorld();
        if (world == null) {
            return;
        }
        if (worldJournal == null) {
            worldJournal = bedwarsManager.getWorldRecovery().openJournal(arena);
        }
        forceLoadMap(world);
        clearDroppedItems(world);
        session.phases().applyWorldBorder(world);
    }

    private void forceLoadMap(World world) {
        BlockPoint corner1 = arena.getCorner1();
        BlockPoint corner2 = arena.getCorner2();
        if (corner1 == null || corner2 == null) {
            return;
        }
        int minX = Math.min(corner1.x(), corner2.x());
        int maxX = Math.max(corner1.x(), corner2.x());
        int minZ = Math.min(corner1.z(), corner2.z());
        int maxZ = Math.max(corner1.z(), corner2.z());
        int minChunkX = Math.floorDiv(minX, 16);
        int maxChunkX = Math.floorDiv(maxX, 16);
        int minChunkZ = Math.floorDiv(minZ, 16);
        int maxChunkZ = Math.floorDiv(maxZ, 16);
        worldJournal.recordChunks(minChunkX, minChunkZ, maxChunkX, maxChunkZ);
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                world.setChunkForceLoaded(chunkX, chunkZ, true);
                world.getChunkAt(chunkX, chunkZ);
                forcedChunks.add(chunkKey(chunkX, chunkZ));
            }
        }
    }

    void releaseForcedChunks() {
        if (forcedChunks.isEmpty()) {
            return;
        }
        World world = arena.getWorld();
        if (world == null) {
            forcedChunks.clear();
            return;
        }
        for (long key : forcedChunks) {
            int chunkX = (int) (key >> 32);
            int chunkZ = (int) key;
            world.setChunkForceLoaded(chunkX, chunkZ, false);
        }
        forcedChunks.clear();
    }

    private long chunkKey(int chunkX, int chunkZ) {
        return (((long) chunkX) << 32) ^ (chunkZ & 0xffffffffL);
    }

    private void clearDroppedItems(World world) {
        for (Item item : world.getEntitiesByClass(Item.class)) {
            item.remove();
        }
    }

    void despawnSummons() {
        World world = arena.getWorld();
        if (world == null) {
            return;
        }
        for (org.bukkit.entity.Entity entity : world.getEntities()) {
            if (entity.getScoreboardTags().contains(GameSession.BED_BUG_TAG)
                    || entity.getScoreboardTags().contains(GameSession.DREAM_DEFENDER_TAG)
                    || entity.getScoreboardTags().contains(GameSession.CRYSTAL_TAG)
                    || entity.getScoreboardTags().contains(GameSession.HAPPY_GHAST_TAG)
                    || entity.getScoreboardTags().contains(GameSession.CREEPING_CREEPER_TAG)
                    || entity.getScoreboardTags().contains(GameSession.ABYSSAL_RIFT_TAG)
                    || entity.getScoreboardTags().contains(GameSession.ABYSSAL_RIFT_DISPLAY_TAG)
                    || entity.getScoreboardTags().contains(GameSession.ABYSSAL_RIFT_NAME_TAG)
                    || entity.getScoreboardTags().contains(MOON_BIG_ASTEROID_TAG)
                    || (session.wardenFamilyRuntime != null && entity.getScoreboardTags().contains(session.wardenFamilyRuntime.scoreboardTag()))) {
                entity.remove();
            }
        }
    }

    private void clearContainerInventories(World world) {
        BlockPoint corner1 = arena.getCorner1();
        BlockPoint corner2 = arena.getCorner2();
        if (corner1 == null || corner2 == null) {
            for (Chunk chunk : world.getLoadedChunks()) {
                clearChunkContainers(chunk);
            }
            return;
        }
        int minX = Math.min(corner1.x(), corner2.x());
        int maxX = Math.max(corner1.x(), corner2.x());
        int minZ = Math.min(corner1.z(), corner2.z());
        int maxZ = Math.max(corner1.z(), corner2.z());
        int minChunkX = minX >> 4;
        int maxChunkX = maxX >> 4;
        int minChunkZ = minZ >> 4;
        int maxChunkZ = maxZ >> 4;
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                Chunk chunk = world.getChunkAt(chunkX, chunkZ);
                clearChunkContainers(chunk);
            }
        }
    }

    private void clearChunkContainers(Chunk chunk) {
        if (chunk == null) {
            return;
        }
        for (BlockState state : chunk.getTileEntities()) {
            if (state instanceof Container container) {
                container.getInventory().clear();
            }
        }
    }
}
