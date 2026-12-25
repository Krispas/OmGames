package krispasi.omGames.hallsofcarnage;

import java.util.HashMap;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Lightable;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Places the blocks of a floor, and remembers what was there before so everything can be restored.
 */
final class HallsBlocks {
    static final int CLEAR_HEIGHT = 12;
    static final int CLEAR_DEPTH = 16;
    private static final long JOURNAL_INTERVAL_TICKS = 20L;
    private static final long RESTORE_NANOS_PER_TICK = 10_000_000L;

    private final HallsSession session;
    private final JavaPlugin plugin;
    private final World world;
    private final HallsConfig.BlockPoint origin;
    // First original block of every changed position, by packed coordinates. AIR written over AIR is skipped.
    final Map<Long, BlockData> originalBlocks = new HashMap<>();
    // Equal block data is shared, since most of a floor is a handful of materials.
    private final Map<BlockData, BlockData> sharedBlockData = new HashMap<>();
    private final HallsFloorJournal journal;
    private BukkitTask journalTask;
    private BukkitTask restoreTask;
    private long[] restoreQueue;
    private int restoreIndex;

    HallsBlocks(HallsSession session) {
        this.session = session;
        this.plugin = session.plugin;
        this.world = session.world;
        this.origin = session.origin;
        this.journal = new HallsFloorJournal(plugin, session.dataFolder, origin);
    }

    void clearBuildVolume() {
        clearBuildVolumeColumns(origin.x() - session.activeClearRadius, origin.x() + session.activeClearRadius, session.activeClearRadius);
    }

    void clearBuildVolumeColumns(int minX, int maxX, int radius) {
        // Almost all of the volume is air already. Chunk snapshots make skipping it far cheaper than world lookups.
        int minZ = origin.z() - radius;
        int maxZ = origin.z() + radius;
        int minY = Math.max(world.getMinHeight(), origin.y() - CLEAR_DEPTH);
        int maxY = Math.min(world.getMaxHeight() - 1, origin.y() + CLEAR_HEIGHT);
        for (int chunkX = minX >> 4; chunkX <= maxX >> 4; chunkX++) {
            for (int chunkZ = minZ >> 4; chunkZ <= maxZ >> 4; chunkZ++) {
                ChunkSnapshot chunk = world.getChunkAt(chunkX, chunkZ).getChunkSnapshot(false, false, false);
                for (int x = Math.max(minX, chunkX << 4); x <= Math.min(maxX, (chunkX << 4) + 15); x++) {
                    for (int z = Math.max(minZ, chunkZ << 4); z <= Math.min(maxZ, (chunkZ << 4) + 15); z++) {
                        if (session.builder().isProtectedElevatorTransferCell(x, z)) {
                            continue;
                        }
                        for (int y = minY; y <= maxY; y++) {
                            if (chunk.getBlockType(x & 15, y, z & 15) != Material.AIR) {
                                setBlock(x, y, z, Material.AIR);
                            }
                        }
                    }
                }
            }
        }
    }

    void restoreBlocks() {
        restoreQueue = originalBlocks.keySet().stream().mapToLong(Long::longValue).sorted().toArray();
        restoreIndex = 0;
        if (!plugin.isEnabled()) {
            // The server is stopping, so there are no more ticks to spread the work over.
            finishRestore();
            return;
        }
        restoreTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long deadline = System.nanoTime() + RESTORE_NANOS_PER_TICK;
            while (restoreIndex < restoreQueue.length && System.nanoTime() < deadline) {
                restoreBlock(restoreQueue[restoreIndex++]);
            }
            if (restoreIndex >= restoreQueue.length) {
                finishRestore();
            }
        }, 1L, 1L);
    }

    /**
     * True while the floor of a stopped session is still being removed. Its slot must not be reused yet.
     */
    boolean isRestoring() {
        return restoreQueue != null;
    }

    void finishRestore() {
        if (restoreTask != null) {
            restoreTask.cancel();
            restoreTask = null;
        }
        while (restoreQueue != null && restoreIndex < restoreQueue.length) {
            restoreBlock(restoreQueue[restoreIndex++]);
        }
        restoreQueue = null;
        if (journalTask != null) {
            journalTask.cancel();
            journalTask = null;
        }
        journal.delete();
        originalBlocks.clear();
        sharedBlockData.clear();
    }

    private void restoreBlock(long key) {
        Block block = world.getBlockAt((int) (key >> 38), (int) (key << 52 >> 52), (int) (key << 26 >> 38));
        if (block.getState(false) instanceof Container container) {
            container.getInventory().clear();
        }
        block.setBlockData(originalBlocks.get(key), false);
    }

    static long packBlockPosition(int x, int y, int z) {
        return ((long) x & 0x3FFFFFFL) << 38 | ((long) z & 0x3FFFFFFL) << 12 | (long) y & 0xFFFL;
    }

    void setBlock(int x, int y, int z, Material material) {
        setBlock(x, y, z, material, null);
    }

    void setBlock(int x, int y, int z, Material material, BlockFace facing) {
        setBlock(x, y, z, material, facing, true);
    }

    void setBlock(int x, int y, int z, Material material, BlockFace facing, boolean lightRedstoneLamp) {
        Block block = world.getBlockAt(x, y, z);
        if (material == Material.AIR && block.getType() == Material.AIR) {
            return;
        }
        long key = packBlockPosition(x, y, z);
        if (!originalBlocks.containsKey(key)) {
            BlockData original = block.getBlockData();
            BlockData shared = sharedBlockData.putIfAbsent(original, original);
            originalBlocks.put(key, shared == null ? original : shared);
            journal.blockChanges(x, y, z, original);
            if (journalTask == null) {
                journalTask = Bukkit.getScheduler().runTaskTimer(plugin, journal::flush, 1L, JOURNAL_INTERVAL_TICKS);
            }
        }
        if (block.getState(false) instanceof Container container) {
            container.getInventory().clear();
        }
        block.setType(material, false);
        if (material == Material.REDSTONE_LAMP && block.getBlockData() instanceof Lightable lightable) {
            lightable.setLit(lightRedstoneLamp);
            block.setBlockData(lightable, false);
        }
        if (facing != null && block.getBlockData() instanceof Directional directional) {
            directional.setFacing(facing);
            block.setBlockData(directional, false);
        }
        if (facing != null && block.getBlockData() instanceof MultipleFacing multipleFacing) {
            for (BlockFace face : multipleFacing.getAllowedFaces()) {
                multipleFacing.setFace(face, multipleFacingState(material, facing, face, x, y, z));
            }
            block.setBlockData(multipleFacing, false);
        }
    }

    private boolean multipleFacingState(Material material, BlockFace configuredFace, BlockFace face, int x, int y, int z) {
        if (isDoorBar(material)) {
            return face == configuredFace || face == configuredFace.getOppositeFace();
        }
        if (material == Material.SCULK_VEIN) {
            return face == configuredFace;
        }
        return world.getBlockAt(x + face.getModX(), y + face.getModY(), z + face.getModZ()).getType().isSolid();
    }

    private boolean isDoorBar(Material material) {
        String name = material.name();
        return name.endsWith("_BARS") || name.equals("IRON_BARS") || name.equals("COPPER_BARS");
    }
}
