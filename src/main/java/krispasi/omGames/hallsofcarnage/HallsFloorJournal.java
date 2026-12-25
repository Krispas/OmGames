package krispasi.omGames.hallsofcarnage;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.data.BlockData;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

/**
 * Remembers on disk where a run has placed blocks. A run removes its own blocks when it ends and then deletes the file.
 * If the file is still there when the server starts, the server went down during the run, and the blocks are removed now.
 */
final class HallsFloorJournal {
    private static final String FOLDER = "unfinished-floors";
    private static final long REPAIR_NANOS_PER_TICK = 10_000_000L;

    private final JavaPlugin plugin;
    private final Path file;
    private final Set<Long> chunks = new HashSet<>();
    private final StringBuilder pending = new StringBuilder();

    HallsFloorJournal(JavaPlugin plugin, File dataFolder, HallsConfig.BlockPoint origin) {
        this.plugin = plugin;
        this.file = dataFolder.toPath().resolve(FOLDER).resolve("floor_" + origin.x() + "_" + origin.y() + "_" + origin.z() + ".txt");
        pending.append("origin ").append(origin.x()).append(' ').append(origin.y()).append(' ').append(origin.z()).append('\n');
    }

    /** Has to be called before the block changes. Almost everything is placed where there was nothing. */
    void blockChanges(int x, int y, int z, BlockData original) {
        if (chunks.add((long) (x >> 4) << 32 | (z >> 4) & 0xFFFFFFFFL)) {
            pending.append("chunk ").append(x >> 4).append(' ').append(z >> 4).append('\n');
        }
        if (!original.getMaterial().isAir()) {
            pending.append("block ").append(x).append(' ').append(y).append(' ').append(z).append(' ')
                    .append(original.getAsString()).append('\n');
        }
    }

    /** Writes what is new. Called regularly, because a crash gives no warning. */
    void flush() {
        if (pending.isEmpty() || chunks.isEmpty()) {
            return;
        }
        try {
            Files.createDirectories(file.getParent());
            try (BufferedWriter writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                writer.append(pending);
            }
            pending.setLength(0);
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not note the blocks of a Halls floor in " + file + ": " + ex.getMessage());
        }
    }

    void delete() {
        chunks.clear();
        pending.setLength(0);
        try {
            Files.deleteIfExists(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not delete " + file + ": " + ex.getMessage());
        }
    }

    /** Removes the floors of all runs that a crash ended. Their places must not be used until that is done. */
    static List<Repair> repairAll(JavaPlugin plugin, File dataFolder, World world) {
        List<Repair> repairs = new ArrayList<>();
        File[] files = new File(dataFolder, FOLDER).listFiles((dir, name) -> name.endsWith(".txt"));
        for (File file : files == null ? new File[0] : files) {
            try {
                Repair repair = new Repair(plugin, world, file.toPath());
                repairs.add(repair);
                repair.runTaskTimer(plugin, 1L, 1L);
            } catch (IOException | RuntimeException ex) {
                plugin.getLogger().warning("Could not read " + file + ", so an old Halls floor may still be there: " + ex.getMessage());
            }
        }
        return repairs;
    }

    static final class Repair extends BukkitRunnable {
        private final JavaPlugin plugin;
        private final World world;
        private final Path file;
        private final Map<Long, BlockData> originals = new HashMap<>();
        private final List<int[]> columns = new ArrayList<>();
        private HallsConfig.BlockPoint origin;
        private int next;
        private boolean done;

        private Repair(JavaPlugin plugin, World world, Path file) throws IOException {
            this.plugin = plugin;
            this.world = world;
            this.file = file;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] words = line.split(" ");
                try {
                    read(words);
                } catch (IllegalArgumentException | IndexOutOfBoundsException ex) {
                    // The last line can be cut off, and an update can rename blocks.
                    plugin.getLogger().warning("Skipped a line in " + file.getFileName() + ": " + line);
                }
            }
            if (origin == null) {
                throw new IOException("it does not say where the floor is");
            }
        }

        private void read(String[] words) {
            switch (words[0]) {
                case "origin" -> origin = new HallsConfig.BlockPoint(
                        Integer.parseInt(words[1]), Integer.parseInt(words[2]), Integer.parseInt(words[3]));
                case "chunk" -> {
                    int chunkX = Integer.parseInt(words[1]);
                    int chunkZ = Integer.parseInt(words[2]);
                    for (int x = 0; x < 16; x++) {
                        columns.add(new int[]{(chunkX << 4) + x, chunkZ << 4});
                    }
                }
                case "block" -> originals.putIfAbsent(HallsBlocks.packBlockPosition(Integer.parseInt(words[1]),
                        Integer.parseInt(words[2]), Integer.parseInt(words[3])), Bukkit.createBlockData(words[4]));
                default -> throw new IllegalArgumentException(words[0]);
            }
        }

        HallsConfig.BlockPoint origin() {
            return origin;
        }

        boolean done() {
            return done;
        }

        @Override
        public void run() {
            long deadline = System.nanoTime() + REPAIR_NANOS_PER_TICK;
            while (next < columns.size() && System.nanoTime() < deadline) {
                int[] row = columns.get(next++);
                for (int z = row[1]; z < row[1] + 16; z++) {
                    repairColumn(row[0], z);
                }
            }
            if (next >= columns.size()) {
                cancel();
                done = true;
                try {
                    Files.deleteIfExists(file);
                } catch (IOException ex) {
                    plugin.getLogger().warning("Could not delete " + file + ": " + ex.getMessage());
                }
                plugin.getLogger().info("Removed the floor of a Halls run at " + origin.x() + " " + origin.z()
                        + " that ended in a crash. The run can be continued from its save.");
            }
        }

        private void repairColumn(int x, int z) {
            int minY = Math.max(world.getMinHeight(), origin.y() - HallsBlocks.CLEAR_DEPTH);
            int maxY = Math.min(world.getMaxHeight() - 1, origin.y() + HallsBlocks.CLEAR_HEIGHT);
            for (int y = minY; y <= maxY; y++) {
                Block block = world.getBlockAt(x, y, z);
                BlockData original = originals.get(HallsBlocks.packBlockPosition(x, y, z));
                if (original == null && block.getType() == Material.AIR) {
                    continue;
                }
                if (block.getState(false) instanceof Container container) {
                    container.getInventory().clear();
                }
                if (original == null) {
                    block.setType(Material.AIR, false);
                } else {
                    block.setBlockData(original, false);
                }
            }
        }
    }
}
