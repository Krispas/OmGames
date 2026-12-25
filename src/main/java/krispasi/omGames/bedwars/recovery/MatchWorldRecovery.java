package krispasi.omGames.bedwars.recovery;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.game.GameSession;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.BlockPoint;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.WorldLoadEvent;

/**
 * Restores arenas whose match was cut off by a server crash.
 */
public final class MatchWorldRecovery implements Listener {
    static final String FILE_ENDING = ".journal";
    private static final String MATCH_ENTITY_TAG_PREFIX = "bw_";
    // These belong to the lobby, not to a match.
    private static final Set<String> LOBBY_ENTITY_TAGS = Set.of(
            "bw_lobby_menu_villager", "bw_parkour_leaderboard", "bw_lobby_leaderboard");

    private final BedwarsManager manager;
    private final Logger logger;
    private final Path folder;
    // Journals of worlds that are not loaded yet, newest first.
    private final List<PendingJournal> pending = new ArrayList<>();

    private record PendingJournal(Path file, MatchRecoveryData data) {
    }

    public MatchWorldRecovery(BedwarsManager manager) {
        this.manager = manager;
        this.logger = manager.getPlugin().getLogger();
        this.folder = manager.getBedwarsDataFolder().toPath().resolve("match-recovery");
    }

    public MatchWorldJournal openJournal(Arena arena) {
        return MatchWorldJournal.open(manager.getPlugin(), folder, arena);
    }

    /**
     * Restores everything left over from before this server start.
     */
    public void start() {
        for (Path file : journalFiles()) {
            try {
                // A crash can cut a character in half, so broken text must not make the file unreadable.
                String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                MatchRecoveryData data = MatchRecoveryData.parse(text.lines().toList());
                if (data.worldName() == null) {
                    // The crash came before the match changed anything.
                    Files.delete(file);
                    continue;
                }
                pending.add(new PendingJournal(file, data));
            } catch (IOException ex) {
                logger.log(Level.WARNING, "Failed to read BedWars match journal " + file + ".", ex);
            }
        }
        for (World world : List.copyOf(Bukkit.getWorlds())) {
            recover(world);
            if (isIdleArenaWorld(world)) {
                removeMatchEntities(world.getEntities());
            }
        }
        for (PendingJournal journal : pending) {
            logger.warning("BedWars world " + journal.data().worldName()
                    + " has to be restored after a crash. This happens as soon as it is loaded.");
        }
    }

    private List<Path> journalFiles() {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(file -> file.getFileName().toString().endsWith(FILE_ENDING))
                    .sorted(Comparator.comparingLong(MatchWorldRecovery::createdAt).reversed())
                    .toList();
        } catch (IOException ex) {
            logger.log(Level.WARNING, "Failed to look for BedWars match journals.", ex);
            return List.of();
        }
    }

    // The name ends with the start time: <arena>-<millis>.journal
    static long createdAt(Path file) {
        String name = file.getFileName().toString();
        try {
            return Long.parseLong(name.substring(name.lastIndexOf('-') + 1, name.length() - FILE_ENDING.length()));
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }

    /**
     * Restores a world if a crash left it in the middle of a match.
     */
    public void recover(World world) {
        // Newest first, so the state from before the oldest match is what remains.
        List<PendingJournal> journals = pending.stream()
                .filter(journal -> journal.data().worldName().equalsIgnoreCase(world.getName()))
                .toList();
        if (journals.isEmpty()) {
            return;
        }
        pending.removeAll(journals);
        try {
            int blocks = 0;
            for (PendingJournal journal : journals) {
                restore(world, journal.data());
                blocks += journal.data().blocks().size();
            }
            if (world.isAutoSave()) {
                // Must be on disk before the journal goes, or a second crash could not be repaired.
                world.save();
            }
            for (PendingJournal journal : journals) {
                Files.deleteIfExists(journal.file());
            }
            logger.info("Restored BedWars world " + world.getName() + " after a crash (" + blocks + " blocks).");
        } catch (IOException | RuntimeException ex) {
            logger.log(Level.SEVERE, "Failed to restore BedWars world " + world.getName()
                    + ". It is tried again on the next start.", ex);
        }
    }

    private void restore(World world, MatchRecoveryData data) {
        for (MatchRecoveryData.Sweep sweep : data.sweeps()) {
            clearSweep(world, sweep);
        }
        int unknown = 0;
        for (Map.Entry<BlockPoint, String> entry : data.blocks().entrySet()) {
            BlockPoint point = entry.getKey();
            try {
                world.getBlockAt(point.x(), point.y(), point.z())
                        .setBlockData(Bukkit.createBlockData(entry.getValue()), false);
            } catch (IllegalArgumentException ex) {
                unknown++;
            }
        }
        if (unknown > 0) {
            logger.warning(unknown + " blocks in " + world.getName() + " could not be restored: unknown block data.");
        }
        restoreBorder(world, data.border());
        if (data.time() != null) {
            world.setGameRule(GameRules.ADVANCE_TIME, data.time().advancing());
            world.setTime(data.time().time());
        }
        if (data.chunks() != null) {
            cleanChunks(world, data.chunks());
        }
    }

    private void clearSweep(World world, MatchRecoveryData.Sweep sweep) {
        Material material = Material.matchMaterial(sweep.material());
        if (material == null) {
            return;
        }
        for (int x = sweep.min().x(); x <= sweep.max().x(); x++) {
            for (int z = sweep.min().z(); z <= sweep.max().z(); z++) {
                for (int y = sweep.min().y(); y <= sweep.max().y(); y++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (block.getType() == material) {
                        block.setType(Material.AIR, false);
                    }
                }
            }
        }
    }

    private void restoreBorder(World world, MatchRecoveryData.Border saved) {
        if (saved == null) {
            return;
        }
        WorldBorder border = world.getWorldBorder();
        border.setCenter(new Location(world, saved.centerX(), 0.0, saved.centerZ()));
        border.setSize(saved.size());
        border.setDamageAmount(saved.damageAmount());
        border.setDamageBuffer(saved.damageBuffer());
        border.setWarningDistance(saved.warningDistance());
    }

    // A finished match also empties the chests and lets the chunks unload.
    private void cleanChunks(World world, MatchRecoveryData.Chunks chunks) {
        for (int x = chunks.minX(); x <= chunks.maxX(); x++) {
            for (int z = chunks.minZ(); z <= chunks.maxZ(); z++) {
                Chunk chunk = world.getChunkAt(x, z);
                for (BlockState state : chunk.getTileEntities()) {
                    if (state instanceof Container container) {
                        container.getInventory().clear();
                    }
                }
                world.setChunkForceLoaded(x, z, false);
            }
        }
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        recover(event.getWorld());
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        if (isIdleArenaWorld(event.getWorld())) {
            removeMatchEntities(event.getEntities());
        }
    }

    private boolean isIdleArenaWorld(World world) {
        GameSession session = manager.getActiveSession();
        if (session != null && session.world().isInArenaWorld(world)) {
            return false;
        }
        return manager.getArenas().stream().anyMatch(arena -> world.getName().equalsIgnoreCase(arena.getWorldName()));
    }

    private void removeMatchEntities(List<Entity> entities) {
        for (Entity entity : entities) {
            if (entity instanceof Player) {
                continue;
            }
            Set<String> tags = entity.getScoreboardTags();
            if (tags.stream().anyMatch(tag -> tag.startsWith(MATCH_ENTITY_TAG_PREFIX))
                    && tags.stream().noneMatch(LOBBY_ENTITY_TAGS::contains)) {
                entity.remove();
            }
        }
    }
}
