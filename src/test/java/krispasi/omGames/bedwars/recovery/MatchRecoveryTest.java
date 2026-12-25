package krispasi.omGames.bedwars.recovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import krispasi.omGames.MockServerTest;
import krispasi.omGames.OmGames;
import krispasi.omGames.TestWorld;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.BlockPoint;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MatchRecoveryTest extends MockServerTest {
    private BedwarsManager manager;
    private Arena arena;
    private TestWorld world;
    private Path folder;

    @BeforeEach
    void setUp() {
        OmGames plugin = startOmGames();
        manager = readField(plugin, "bedwarsManager");
        arena = manager.getArenas().iterator().next();
        world = addWorld(arena.getWorldName());
        folder = manager.getBedwarsDataFolder().toPath().resolve("match-recovery");
    }

    @Test
    void worldIsRestoredAfterCrash() throws IOException {
        world.getBlockAt(1, 10, 1).setType(Material.STONE);
        world.getBlockAt(4, 20, 4).setType(Material.MAGMA_BLOCK);
        world.setTime(6000);
        world.setGameRule(GameRules.ADVANCE_TIME, false);
        world.getWorldBorder().setSize(500);

        MatchWorldJournal journal = manager.getWorldRecovery().openJournal(arena);
        journal.record(world.getBlockAt(1, 10, 1));
        world.getBlockAt(1, 10, 1).setType(Material.AIR);
        journal.record(world.getBlockAt(1, 10, 1));
        journal.record(world.getBlockAt(2, 10, 1));
        world.getBlockAt(2, 10, 1).setType(Material.WHITE_WOOL);
        journal.recordSweep(world, Material.MAGMA_BLOCK, new BlockPoint(4, 15, 4), new BlockPoint(4, 25, 4));
        world.getBlockAt(4, 22, 4).setType(Material.MAGMA_BLOCK);
        journal.recordTime(6000, false);
        world.setTime(18000);
        world.setGameRule(GameRules.ADVANCE_TIME, true);
        journal.recordBorder(world.getWorldBorder());
        world.getWorldBorder().setSize(20);
        var leftover = world.spawnEntity(new Location(world, 0, 10, 0), EntityType.ARMOR_STAND);
        leftover.addScoreboardTag("bw_generator");
        // The journal writes in the background of the match, a tick later at most.
        server.getScheduler().performTicks(40);

        // Nobody finishes the journal: that is the crash.
        new MatchWorldRecovery(manager).start();

        assertEquals(Material.STONE, world.getBlockAt(1, 10, 1).getType());
        assertEquals(Material.AIR, world.getBlockAt(2, 10, 1).getType());
        assertEquals(Material.MAGMA_BLOCK, world.getBlockAt(4, 20, 4).getType());
        assertEquals(Material.AIR, world.getBlockAt(4, 22, 4).getType());
        assertEquals(6000, world.getTime());
        assertEquals(false, world.getGameRuleValue(GameRules.ADVANCE_TIME));
        assertEquals(500, world.getWorldBorder().getSize());
        assertTrue(leftover.isDead());
        assertEquals(1, world.saves());
        assertTrue(journals().isEmpty());
    }

    @Test
    void finishedMatchLeavesNoJournal() throws IOException {
        MatchWorldJournal journal = manager.getWorldRecovery().openJournal(arena);
        world.getBlockAt(1, 10, 1).setType(Material.STONE);
        journal.record(world.getBlockAt(1, 10, 1));
        world.getBlockAt(1, 10, 1).setType(Material.AIR);
        assertEquals(1, journals().size());
        journal.restore(world);
        journal.finish(world);
        server.getScheduler().performTicks(20 * 60);
        assertEquals(Material.STONE, world.getBlockAt(1, 10, 1).getType());
        assertTrue(journals().isEmpty());
    }

    @Test
    void lineCutOffByTheCrashIsSkipped() {
        MatchRecoveryData data = MatchRecoveryData.parse(List.of(
                "world map with space ;", "block 1 2 3 minecraft:stone ;", "block x 2 3 minecraft:dirt ;", "block 4 ;",
                "border 100.5 0.5 -0.5 0.2 5.0 5 ;", "border 9 9 9 9 9 9 ;", "sweep MAGMA_BLOCK 1 2 3 4 5 6 ;",
                "something newer ;", "block 7 7 7 minecraft:sto"));
        assertEquals("map with space", data.worldName());
        assertEquals(List.of(new BlockPoint(1, 2, 3)), List.copyOf(data.blocks().keySet()));
        assertEquals(1, data.sweeps().size());
    }

    @Test
    void worldThatIsNotLoadedKeepsItsJournal() throws IOException {
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("map-1.journal"), "world later ;\nblock 1 5 1 minecraft:stone ;\n");
        MatchWorldRecovery recovery = new MatchWorldRecovery(manager);
        recovery.start();
        assertFalse(journals().isEmpty());
        World later = addWorld("later");
        recovery.recover(later);
        assertEquals(Material.STONE, later.getBlockAt(1, 5, 1).getType());
        assertTrue(journals().isEmpty());
    }

    private TestWorld addWorld(String name) {
        TestWorld added = new TestWorld(name);
        server.addWorld(added);
        return added;
    }

    private List<Path> journals() throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.toList();
        }
    }
}
