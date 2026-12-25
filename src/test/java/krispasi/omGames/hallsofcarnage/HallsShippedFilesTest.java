package krispasi.omGames.hallsofcarnage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import krispasi.omGames.MockServerTest;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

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

    /** The loader replaces unknown materials and block states without a word. */
    @Test
    void buildingModelsOnlyUseWhatExists() throws IOException {
        Path folder = Path.of("src/main/resources/hallsOfCarnage/buildings");
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.toList()) {
                ConfigurationSection levels = YamlConfiguration.loadConfiguration(file.toFile()).getConfigurationSection("levels");
                for (String level : levels.getKeys(false)) {
                    String where = file.getFileName() + " level " + level;
                    List<Map<?, ?>> parts = new ArrayList<>(levels.getMapList(level + ".parts"));
                    assertFalse(parts.isEmpty(), where);
                    parts.addAll(levels.getMapList(level + ".empty-parts"));
                    for (Map<?, ?> part : parts) {
                        Material material = Material.getMaterial(String.valueOf(part.get("material")));
                        assertNotNull(material, where + " " + part);
                        assertTrue(material.isBlock(), where + " " + part);
                        for (String vector : List.of("offset", "scale")) {
                            assertEquals(3, ((List<?>) part.get(vector)).size(), where + " " + part);
                        }
                        // Camp rooms are 5 blocks high.
                        double top = number(part, "offset") + number(part, "scale");
                        assertTrue(number(part, "offset") >= 0 && top <= 5, where + " " + part);
                    }
                }
            }
        }
    }

    private static double number(Map<?, ?> part, String vector) {
        return ((Number) ((List<?>) part.get(vector)).get(1)).doubleValue();
    }

    @Test
    void blueprintsAreAsRareAsTheirPool() {
        Map<String, HallsItemType> items = readField(manager, "itemTypes");
        for (HallsScenario scenario : scenarios) {
            for (String levelType : levelTypes.keySet()) {
                for (String rarity : List.of("normal", "rare")) {
                    List<String> blueprints = scenario.blueprintPool(rarity, levelType);
                    String where = scenario.id() + " " + levelType + " " + rarity;
                    assertFalse(blueprints.isEmpty(), where);
                    assertTrue(scenario.allowedItems("blueprint").containsAll(blueprints), where);
                    blueprints.forEach(id -> assertEquals(rarity, items.get(id).rarity(), where + " " + id));
                }
            }
        }
    }

    @Test
    void scenariosArePutTogetherFromTheirFiles() {
        HallsScenario dammed = scenario("dammed_corridors");
        HallsScenario untold = scenario("untold_depths");
        assertEquals(19, untold.researchNodes().size());
        assertEquals(9, dammed.researchNodes().size());
        assertEquals(untold.researchNodes(), scenario("endless_mixed").researchNodes());
        assertTrue(untold.allowedItems("buildings").contains("scanner"));
        assertFalse(dammed.allowedItems("buildings").contains("scanner"));
        assertFalse(dammed.allowedItems("blueprint").contains("research_table_blueprint"));
        assertEquals(untold.allowedItems("weapon"), dammed.allowedItems("weapon"));
        assertEquals(9, dammed.blueprintPool("normal", "sewer").size());
        assertEquals(3, untold.blueprintPool("normal", "sewer").size());
        assertEquals(46, dammed.craftingRecipes("camp_station", 1).size());
        assertEquals(73, untold.craftingRecipes("camp_station", 1).size());
        assertTrue(dammed.withoutModifiers().contains("death_fog"));
        assertTrue(scenario("endless_mixed").endless());
        assertEquals(9, scenario("endless_mixed").endlessLevelTypes().size());
        assertEquals(20, dammed.floorCount());
        for (HallsScenario scenario : scenarios) {
            assertEquals(Set.of("common", "rare"), scenario.breakableLoot().keySet());
            assertEquals(8, scenario.breakableLoot().get("common").size());
            assertEquals(scenario.allowedItems("blueprint").size(), scenario.allowedItems("buildings").size());
            assertTrue(ids("buildingTypes").containsAll(scenario.allowedItems("buildings")));
        }
    }

    /** What a new scenario with some content of its own looks like. */
    @Test
    void newScenariosCanMixOldAndNewFiles() throws IOException {
        Path folder = manager.getDataFolder().toPath();
        Files.writeString(folder.resolve("loot_pools/dlc.yml"), "items:\n  weapon:\n    - ice_pick\n");
        Files.writeString(folder.resolve("scenarios/Dlc.yml"),
                "id: dlc\nfloors: endless\nresearch: early\nloot-pool: [base_game, dlc]\nblueprint-pool: untold_depths\n");
        Files.writeString(folder.resolve("scenarios/Broken.yml"), "id: broken\nfloors: nowhere\n");
        List<HallsScenario> loaded = HallsScenarioLoader.loadScenarios(readField(manager, "plugin"), folder.resolve("scenarios").toFile());
        assertEquals(scenarios.size() + 1, loaded.size());
        HallsScenario dlc = loaded.stream().filter(candidate -> candidate.id().equals("dlc")).findFirst().orElseThrow();
        List<String> weapons = dlc.allowedItems("weapon");
        assertEquals(scenario("untold_depths").allowedItems("weapon").size() + 1, weapons.size());
        assertEquals("ice_pick", weapons.getLast());
        assertTrue(dlc.endless());
        assertEquals(8, dlc.breakableLoot().get("common").size());
    }

    @Test
    void updatesReplaceOldFilesAndKeepChangedOnes() throws IOException {
        Path folder = manager.getDataFolder().toPath();
        Path untouched = folder.resolve("monsters/zombie.yml");
        Path changed = folder.resolve("bosses/archaic_guard.yml");
        Path retired = folder.resolve("modifiers/untold_depths/shared.yml");
        Path own = folder.resolve("level/factory/exploration_mine.txt");
        String bundledZombie = Files.readString(untouched);
        String bundledGuard = Files.readString(changed);

        // An admin's change stays while the plugin's version of that file stays the same.
        Files.writeString(changed, "health: 1");
        Files.writeString(own, "OOO");
        Files.createDirectories(retired.getParent());
        Files.writeString(retired, "modifiers: {}");
        // From before every level type had its own breakables. It would appear everywhere.
        Files.writeString(folder.resolve("breakables/barrel.yml"), "id: barrel");
        HallsResourceManager.Update update = HallsResourceManager.update(folder.toFile());
        assertEquals("health: 1", Files.readString(changed));
        assertEquals("OOO", Files.readString(own));
        assertFalse(Files.exists(retired));
        assertFalse(Files.exists(folder.resolve("breakables/barrel.yml")));
        assertEquals(Set.of("modifiers/untold_depths/shared.yml", "breakables/barrel.yml"), Set.copyOf(update.replaced()));

        // Now both files were installed by an older version, and somebody changed one of them.
        Path list = folder.resolve("installed-files.txt");
        Files.writeString(untouched, "old");
        String oldHash = "cba06b5736faf67e54b07b561eae94395e774c517a7d910a54369e1263ccfbd4";
        Files.writeString(list, oldHash + " monsters/zombie.yml\n" + oldHash + " bosses/archaic_guard.yml\n");
        update = HallsResourceManager.update(folder.toFile());
        assertEquals(bundledZombie, Files.readString(untouched));
        assertEquals(bundledGuard, Files.readString(changed));
        assertEquals(List.of("bosses/archaic_guard.yml"), update.replaced());
        assertEquals("health: 1", Files.readString(update.replacedFolder().resolve("bosses/archaic_guard.yml")));
        assertEquals(0, HallsResourceManager.update(folder.toFile()).updated());
    }

    /** Rows have the same distance to both walls. */
    @Test
    void campLightsAreEven() {
        for (int length = 1; length < 30; length++) {
            int[] row = HallsCampFloorBuilder.lightRow(5, 4 + length);
            for (int i = 0; i < row.length; i++) {
                assertTrue(row[i] >= 5 && row[i] <= 4 + length);
                if (i < row.length / 2) {
                    assertEquals(row[i] - 5, 4 + length - row[row.length - 1 - i]);
                }
            }
        }
    }

    /** The loader replaces unknown materials and block states without a word. */
    @Test
    void breakableAndBossModelsOnlyUseWhatExists() throws IOException {
        List<Map<?, ?>> parts = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/resources/hallsOfCarnage/breakables"))) {
            files.filter(Files::isRegularFile).forEach(file -> parts.addAll(YamlConfiguration.loadConfiguration(file.toFile()).getMapList("parts")));
        }
        try (Stream<Path> files = Files.list(Path.of("src/main/resources/hallsOfCarnage/bosses"))) {
            files.forEach(file -> {
                YamlConfiguration boss = YamlConfiguration.loadConfiguration(file.toFile());
                ConfigurationSection display = boss.getConfigurationSection("display.parts");
                display.getKeys(false).forEach(key -> parts.add(display.getConfigurationSection(key).getValues(false)));
                assertFalse(boss.getMapList("display.totem").isEmpty());
                parts.addAll(boss.getMapList("display.totem"));
            });
        }
        assertTrue(parts.size() > 450);
        for (Map<?, ?> part : parts) {
            Material material = Material.getMaterial(String.valueOf(part.get("material")));
            assertNotNull(material, part.toString());
            assertTrue(material.isBlock(), part.toString());
        }
    }

    @Test
    void everyLevelTypeHasEightBreakables() {
        Map<String, HallsBreakableType> types = readField(manager, "breakableTypes");
        for (String levelType : levelTypes.keySet()) {
            List<HallsBreakableType> own = types.values().stream().filter(type -> type.levelType().equals(levelType)).toList();
            assertEquals(8, own.size(), levelType);
            assertTrue(own.stream().allMatch(type -> type.rarity().equals("common")), levelType);
            // Otherwise a level type would be better or worse for some recipes.
            for (String scrap : SCRAP) {
                long sources = own.stream().filter(type -> type.scrapDrops().contains(scrap + "_scrap")).count();
                assertTrue(sources >= 3 && sources <= 5, levelType + " " + scrap + " " + sources);
            }
        }
        List<HallsBreakableType> shared = types.values().stream().filter(type -> type.levelType().isEmpty()).toList();
        assertFalse(shared.isEmpty());
        assertTrue(shared.stream().allMatch(type -> type.rarity().equals("rare")));
        assertEquals(levelTypes.size() * 8 + shared.size(), types.size());
        for (HallsBreakableType type : types.values()) {
            for (String action : List.of("_HIT", "_BREAK")) {
                String sound = "BLOCK_" + type.sound().toUpperCase(java.util.Locale.ROOT) + action;
                assertTrue(Stream.of(org.bukkit.Sound.class.getFields()).anyMatch(field -> field.getName().equals(sound)),
                        type.id() + " " + sound);
            }
        }
    }

    @Test
    void dammedCorridorsHasTheRareBlueprintsOfUntoldDepths() {
        HallsScenario dammed = scenario("dammed_corridors");
        HallsScenario untold = scenario("untold_depths");
        for (String levelType : levelTypes.keySet()) {
            assertEquals(untold.blueprintPool("rare", levelType), dammed.blueprintPool("rare", levelType), levelType);
        }
    }

    private HallsScenario scenario(String id) {
        return scenarios.stream().filter(candidate -> candidate.id().equals(id)).findFirst().orElseThrow();
    }

    /** The resource pack has a texture for each of these, and worn armor for each set and each single piece. */
    @Test
    void itemsHaveTheirOwnTexture() {
        Map<String, HallsItemType> items = readField(manager, "itemTypes");
        items.forEach((id, item) -> {
            assertEquals("om:hoc_" + id, item.itemModel());
            assertEquals(item.category().equals("armor"), item.armorModel().startsWith("om:hoc_"), id);
        });
    }

    /** The position of a part and its own direction have to turn the same way. */
    @ParameterizedTest
    @EnumSource(names = {"NORTH", "EAST", "SOUTH", "WEST"})
    void buildingsFaceTheMarkerOfTheirPlot(BlockFace facing) {
        HallsModelPart part = new HallsModelPart(Material.STONE, "", 0, 0, -2, 1, 1, 1, 0, 0, 0);
        Location place = HallsDisplayTransforms.partLocation(new Location(null, 0, 0, 0), part, facing);
        assertEquals(facing.getModX() * 2, place.getX(), 0.001);
        assertEquals(facing.getModZ() * 2, place.getZ(), 0.001);
        Vector3f front = HallsDisplayTransforms.partTransformation(part, facing).getLeftRotation().transform(new Vector3f(0, 0, -1));
        assertEquals(facing.getModX(), front.x, 0.001);
        assertEquals(facing.getModZ(), front.z, 0.001);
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
