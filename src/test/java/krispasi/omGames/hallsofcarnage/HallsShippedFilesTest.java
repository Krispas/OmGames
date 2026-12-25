package krispasi.omGames.hallsofcarnage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import krispasi.omGames.MockServerTest;
import org.bukkit.block.BlockFace;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The scenarios, level types, items and so on refer to each other by id.
 */
class HallsShippedFilesTest extends MockServerTest {
    private static final Set<String> SCRAP = Set.of("wood", "iron", "diamond", "redstone");

    private HallsOfCarnageManager manager;
    private List<HallsScenario> scenarios;
    private Map<String, HallsLevelType> levelTypes;
    private Set<String> craftable;

    @BeforeEach
    void setUp() {
        manager = readField(startOmGames(), "hallsOfCarnageManager");
        scenarios = readField(manager, "scenarios");
        levelTypes = readField(manager, "levelTypes");
        craftable = new HashSet<>(ids("itemTypes"));
        craftable.addAll(ids("buildingTypes"));
        assertTrue(scenarios.size() >= 4);
    }

    @Test
    void scenariosOnlyUseWhatExists() {
        for (HallsScenario scenario : scenarios) {
            for (HallsScenario.FloorDefinition floor : scenario.floors()) {
                assertKnown(scenario.id(), levelTypes.keySet(), List.of(floor.levelType()));
                if (!floor.boss().isBlank()) {
                    assertKnown(scenario.id(), ids("bossTypes"), List.of(floor.boss()));
                }
            }
            assertKnown(scenario.id(), levelTypes.keySet(), scenario.endlessLevelTypes());
            for (HallsScenario.BossChoice boss : scenario.endlessBossPool()) {
                assertKnown(scenario.id(), ids("bossTypes"), List.of(boss.boss()));
                assertKnown(scenario.id(), levelTypes.keySet(), List.of(boss.levelType()));
            }
            scenario.allowedItems().forEach((category, items) -> assertKnown(
                    scenario.id() + " " + category, category.equals("scrap") ? SCRAP : craftable, items));
            scenario.blueprintPools().values().forEach(pool -> assertKnown(scenario.id(), craftable, pool));
            scenario.levelTypeBlueprintPools().forEach((levelType, pools) -> {
                assertKnown(scenario.id(), levelTypes.keySet(), List.of(levelType));
                pools.values().forEach(pool -> assertKnown(scenario.id(), craftable, pool));
            });
            scenario.craftingStations().forEach((station, levels) -> {
                assertKnown(scenario.id(), ids("buildingTypes"), List.of(station));
                levels.values().forEach(recipes -> assertKnown(scenario.id(), craftable, recipes));
            });
        }
    }

    @Test
    void levelTypesOnlyUseWhatExists() {
        for (HallsLevelType levelType : levelTypes.values()) {
            assertKnown(levelType.id(), ids("monsterTypes"), levelType.commonMonsters());
            assertKnown(levelType.id(), ids("monsterTypes"), levelType.specialMonsters());
            assertKnown(levelType.id(), ids("vegetationTypes"),
                    levelType.vegetation().stream().map(HallsLevelType.VegetationEntry::id).toList());
        }
    }

    /**
     * Players wait in the elevator while this happens. It once took more than 20 seconds.
     */
    @Test
    @Timeout(60)
    void largestFloorsArePlannedQuickly() {
        HallsScenario scenario = scenarios.stream()
                .filter(candidate -> candidate.id().equals("dammed_corridors")).findFirst().orElseThrow();
        List<HallsLayout> layouts = List.of(new HallsLayout(
                List.of("OOOOOOOOOO", "OOXOOOOXOO", "OOOOOOOOOO", "OOOOOOOOOO", "OOXOOOOXOO", "OOOOOOOOOO"), 10, 6));
        for (HallsScenario.FloorDefinition floor : scenario.floors()) {
            if (!floor.kind().equals("exploration")) {
                continue;
            }
            HallsExplorationGenerator.Plan plan = HallsExplorationGenerator.generate(2000, 0, 160, 3, BlockFace.SOUTH,
                    layouts, floor, levelTypes.get(floor.levelType()).corridorGeneration(), 1.0, new Random(1));
            assertTrue(plan.reachable(), floor.levelType());
            assertEquals(floor.rooms(), plan.rooms().size(), floor.levelType());
        }
    }

    private Set<String> ids(String field) {
        Map<String, ?> types = readField(manager, field);
        return types.keySet();
    }

    private static void assertKnown(String where, Set<String> known, Collection<String> used) {
        Set<String> unknown = new TreeSet<>(used);
        unknown.removeAll(known);
        assertEquals(Set.of(), unknown, where);
    }
}
