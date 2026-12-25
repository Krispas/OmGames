package krispasi.omGames.bedwars.recovery;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.BlockPoint;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Remembers how the arena looked before a match changed it.
 *
 * <p>The match restores the map from memory when it ends. The same records are written to a file as they happen,
 * so {@link MatchWorldRecovery} can restore the map after a server crash.</p>
 */
public final class MatchWorldJournal {
    // Gives the server time to write the restored chunks before the file is dropped.
    private static final long DELETE_DELAY_TICKS = 200L;

    private final JavaPlugin plugin;
    private final Path file;
    private final Map<BlockPoint, BlockData> originals = new HashMap<>();
    private BufferedWriter writer;
    private boolean flushScheduled;

    private MatchWorldJournal(JavaPlugin plugin, Path file) {
        this.plugin = plugin;
        this.file = file;
    }

    static MatchWorldJournal open(JavaPlugin plugin, Path folder, Arena arena) {
        String name = arena.getId().replaceAll("[^A-Za-z0-9_-]", "_") + "-" + System.currentTimeMillis()
                + MatchWorldRecovery.FILE_ENDING;
        MatchWorldJournal journal = new MatchWorldJournal(plugin, folder.resolve(name));
        try {
            Files.createDirectories(folder);
            journal.writer = Files.newBufferedWriter(journal.file, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            plugin.getLogger().log(Level.WARNING, "BedWars cannot restore this map after a crash: the match journal "
                    + "could not be created.", ex);
        }
        journal.write("world " + arena.getWorldName());
        // The world is changed right after this, so the file must say which one it is.
        journal.flush();
        return journal;
    }

    /**
     * Call before changing a block. Only the first call for a position counts.
     */
    public void record(Block block) {
        BlockPoint point = new BlockPoint(block.getX(), block.getY(), block.getZ());
        if (!originals.containsKey(point)) {
            record(point, block.getBlockData());
        }
    }

    public void record(BlockPoint point, BlockData original) {
        if (originals.putIfAbsent(point, original) == null) {
            write("block " + format(point) + " " + original.getAsString());
        }
    }

    public boolean contains(BlockPoint point) {
        return originals.containsKey(point);
    }

    /**
     * Notes the path of a falling asteroid. Writing every block it passes would make the file huge.
     */
    public void recordSweep(World world, Material material, BlockPoint min, BlockPoint max) {
        for (int x = min.x(); x <= max.x(); x++) {
            for (int z = min.z(); z <= max.z(); z++) {
                for (int y = min.y(); y <= max.y(); y++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (block.getType() == material) {
                        // This one is part of the map and has to survive the clean-up of the path.
                        record(block);
                    }
                }
            }
        }
        write("sweep " + material.name() + " " + format(min) + " " + format(max));
    }

    public void recordBorder(WorldBorder border) {
        write("border " + border.getSize() + " " + border.getCenter().getX() + " " + border.getCenter().getZ() + " "
                + border.getDamageAmount() + " " + border.getDamageBuffer() + " " + border.getWarningDistance());
    }

    public void recordTime(long time, boolean advancing) {
        write("time " + time + " " + advancing);
    }

    public void recordChunks(int minX, int minZ, int maxX, int maxZ) {
        write("chunks " + minX + " " + minZ + " " + maxX + " " + maxZ);
    }

    public void restore(World world) {
        originals.forEach((point, original) ->
                world.getBlockAt(point.x(), point.y(), point.z()).setBlockData(original, false));
    }

    /**
     * Call once the map is restored. The file is only removed after the restored map has been saved.
     */
    public void finish(World world) {
        originals.clear();
        if (writer != null) {
            try {
                writer.close();
            } catch (IOException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to close the BedWars match journal.", ex);
            }
            writer = null;
        }
        if (!plugin.isEnabled()) {
            // The server is stopping and saves all worlds next.
            delete();
            return;
        }
        if (world.isAutoSave()) {
            world.save();
        }
        plugin.getServer().getScheduler().runTaskLater(plugin, this::delete, DELETE_DELAY_TICKS);
    }

    private void delete() {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ex) {
            plugin.getLogger().log(Level.WARNING, "Failed to delete BedWars match journal " + file + ".", ex);
        }
    }

    private static String format(BlockPoint point) {
        return point.x() + " " + point.y() + " " + point.z();
    }

    private void write(String line) {
        if (writer == null) {
            return;
        }
        try {
            writer.write(line + MatchRecoveryData.LINE_END + "\n");
        } catch (IOException ex) {
            fail(ex);
            return;
        }
        if (!flushScheduled && plugin.isEnabled()) {
            flushScheduled = true;
            plugin.getServer().getScheduler().runTask(plugin, this::flush);
        }
    }

    private void flush() {
        flushScheduled = false;
        if (writer == null) {
            return;
        }
        try {
            writer.flush();
        } catch (IOException ex) {
            fail(ex);
        }
    }

    private void fail(IOException ex) {
        plugin.getLogger().log(Level.WARNING, "Writing the BedWars match journal failed. The map can still be "
                + "restored when the match ends, but not after a crash.", ex);
        writer = null;
    }
}
