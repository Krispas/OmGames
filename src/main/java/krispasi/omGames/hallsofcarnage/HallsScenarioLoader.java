package krispasi.omGames.hallsofcarnage;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public final class HallsScenarioLoader {
    private HallsScenarioLoader() {
    }

    public static List<HallsScenario> loadScenarios(JavaPlugin plugin, File folder) {
        if (folder == null || !folder.exists()) {
            return List.of();
        }
        File[] files = folder.listFiles((dir, name) -> name.endsWith(".yml"));
        if (files == null || files.length == 0) {
            return List.of();
        }
        List<HallsScenario> scenarios = new ArrayList<>();
        for (File file : files) {
            HallsScenario scenario = loadScenario(plugin, file);
            if (scenario != null) {
                scenarios.add(scenario);
            }
        }
        scenarios.sort(Comparator.comparingInt(HallsScenario::ordering)
                .thenComparing(HallsScenario::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(HallsScenario::id, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(scenarios);
    }

    private static HallsScenario loadScenario(JavaPlugin plugin, File file) {
        YamlConfiguration config = YamlConfiguration.loadConfiguration(file);
        File root = file.getParentFile().getParentFile();
        YamlConfiguration floorFiles;
        YamlConfiguration researchFiles;
        YamlConfiguration lootFiles;
        YamlConfiguration blueprintFiles;
        try {
            floorFiles = combine(config, "floors", new File(root, "floors"));
            researchFiles = combine(config, "research", new File(root, "research"));
            lootFiles = combine(config, "loot-pool", new File(root, "loot_pools"));
            blueprintFiles = combine(config, "blueprint-pool", new File(root, "blueprint_pools"));
        } catch (IOException | InvalidConfigurationException ex) {
            plugin.getLogger().warning("Skipping Halls scenario " + file.getName() + ": " + ex.getMessage());
            return null;
        }
        Set<String> withoutModifiers = config.getStringList("without-modifiers").stream()
                .map(HallsScenarioLoader::normalizeId).collect(java.util.stream.Collectors.toUnmodifiableSet());
        String fallbackId = file.getName().replaceFirst("\\.[^.]+$", "");
        String id = normalizeId(config.getString("id", fallbackId));
        String name = config.getString("name", fallbackId);
        int ordering = config.getInt("ordering", 1000);
        String difficulty = config.getString("difficulty", "Unknown");
        String type = floorFiles.isConfigurationSection("endless") ? "endless" : "campaign";
        List<String> endlessLevelTypes = floorFiles.getStringList("endless.level-types").stream()
                .map(HallsScenarioLoader::normalizeId).filter(value -> !value.isBlank()).distinct().toList();
        List<HallsScenario.BossChoice> endlessBossPool = loadEndlessBossPool(floorFiles.getMapList("endless.boss-pool"));
        long endlessBossSeed = floorFiles.getLong("endless.boss-seed", 1L);
        String endlessBossLayout = floorFiles.getString("endless.boss-layout", "special/untold_depths_overdrive_spawner.txt");
        HallsScenario.EndlessProgression endlessProgression = loadEndlessProgression(floorFiles.getConfigurationSection("endless.progression"));
        List<String> description = config.getStringList("description");
        if (description.isEmpty()) {
            String singleLine = config.getString("description");
            if (singleLine != null && !singleLine.isBlank()) {
                description = List.of(singleLine);
            }
        }
        ConfigurationSection players = config.getConfigurationSection("players");
        int minPlayers = players == null ? 1 : Math.max(1, players.getInt("min", 1));
        int maxPlayers = players == null ? 6 : clamp(players.getInt("max", 6), minPlayers, 6);
        Map<String, List<String>> blueprintPools = loadStringListMap(blueprintFiles);
        Map<String, Map<String, List<String>>> levelTypeBlueprintPools = loadNestedStringListMap(blueprintFiles);
        Map<String, List<String>> allowedItems = new LinkedHashMap<>(loadStringListMap(lootFiles.getConfigurationSection("items")));
        List<String> blueprints = java.util.stream.Stream.concat(blueprintPools.values().stream(),
                        levelTypeBlueprintPools.values().stream().flatMap(pools -> pools.values().stream()))
                .flatMap(List::stream).distinct().sorted().toList();
        allowedItems.put("blueprint", blueprints);
        allowedItems.put("buildings", blueprints.stream().map(blueprint -> blueprint.replaceFirst("_blueprint$", "")).toList());
        Map<String, HallsResearchNode> researchNodes = loadResearchNodes(researchFiles);
        Map<String, Map<Integer, List<String>>> craftingStations =
                Map.of("camp_station", Map.of(1, campRecipes(allowedItems, researchNodes)));
        HallsScenario.CampSettings camp = loadCampSettings(config.getConfigurationSection("camp"));
        List<HallsScenario.FloorDefinition> floors = loadFloors(floorFiles);
        int floorCount = "endless".equals(type) ? Integer.MAX_VALUE - 1
                : floors.stream().mapToInt(HallsScenario.FloorDefinition::lastFloor).max().orElse(0);
        if (id.isBlank() || name == null || name.isBlank()) {
            plugin.getLogger().warning("Skipping invalid Halls scenario file " + file.getName() + ".");
            return null;
        }
        return new HallsScenario(id, name, ordering, difficulty, type, endlessLevelTypes, endlessBossPool,
                endlessBossSeed, endlessBossLayout, endlessProgression, List.copyOf(description), minPlayers, maxPlayers,
                floorCount, camp, withoutModifiers, allowedItems, loadBreakableLoot(lootFiles),
                blueprintPools, levelTypeBlueprintPools,
                craftingStations, researchNodes, List.copyOf(floors), debugLines(file, List.of(config, floorFiles, researchFiles, lootFiles, blueprintFiles),
                        floors, researchNodes.size()));
    }

    private static Map<String, HallsResearchNode> loadResearchNodes(ConfigurationSection section) {
        if (section == null) {
            return new LinkedHashMap<>();
        }
        Map<String, HallsResearchNode> nodes = new LinkedHashMap<>();
        for (String key : section.getKeys(false)) {
            ConfigurationSection nodeSection = section.getConfigurationSection(key);
            if (nodeSection == null) {
                continue;
            }
            String id = normalizeId(nodeSection.getString("id", key));
            if (id.isBlank()) {
                continue;
            }
            org.bukkit.Material icon = org.bukkit.Material.BOOK;
            String configuredIcon = nodeSection.getString("icon", "");
            if (configuredIcon != null && !configuredIcon.isBlank()) {
                try {
                    icon = org.bukkit.Material.valueOf(configuredIcon.trim().toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException ignored) {
                }
            }
            nodes.put(id, new HallsResearchNode(
                    id,
                    nodeSection.getString("name", id.replace('_', ' ')),
                    icon,
                    Math.max(0, nodeSection.getInt("cost", 1)),
                    nodeSection.getInt("row", 0),
                    nodeSection.getInt("column", 0),
                    nodeSection.getStringList("prerequisites"),
                    nodeSection.getStringList("unlocks")
            ));
        }
        return nodes;
    }

    /**
     * Reads the files that a scenario names, one or several. Several are put together: lists get longer, and for
     * anything else the later file counts.
     */
    private static YamlConfiguration combine(YamlConfiguration scenario, String key, File folder)
            throws IOException, InvalidConfigurationException {
        List<String> names = scenario.isList(key) ? scenario.getStringList(key) : List.of(scenario.getString(key, ""));
        YamlConfiguration combined = new YamlConfiguration();
        for (String name : names) {
            File file = new File(folder, normalizeId(name) + ".yml");
            if (!file.isFile()) {
                throw new IOException(key + ": there is no " + folder.getName() + "/" + file.getName());
            }
            YamlConfiguration part = new YamlConfiguration();
            part.load(file);
            for (String path : part.getKeys(true)) {
                if (part.isConfigurationSection(path)) {
                    continue;
                }
                if (combined.isList(path) && part.isList(path)) {
                    List<Object> both = new ArrayList<>(combined.getList(path));
                    both.addAll(part.getList(path));
                    combined.set(path, both);
                } else {
                    combined.set(path, part.get(path));
                }
            }
        }
        return combined;
    }

    private static Map<String, List<HallsBreakableType.LootEntry>> loadBreakableLoot(YamlConfiguration lootFiles) {
        Map<String, List<HallsBreakableType.LootEntry>> loot = new LinkedHashMap<>();
        ConfigurationSection rarities = lootFiles.getConfigurationSection("breakables");
        if (rarities != null) {
            for (String rarity : rarities.getKeys(false)) {
                loot.put(normalizeId(rarity), HallsBreakableTypeLoader.parseLoot(rarities.getMapList(rarity)));
            }
        }
        return loot;
    }

    /** Everything that the research unlocks can be crafted in the camp. */
    private static List<String> campRecipes(Map<String, List<String>> allowedItems, Map<String, HallsResearchNode> researchNodes) {
        Set<String> unlocked = researchNodes.values().stream()
                .flatMap(node -> node.unlocks().stream())
                .map(HallsScenarioLoader::normalizeId)
                .collect(java.util.stream.Collectors.toSet());
        return java.util.stream.Stream.of("food", "weapon", "utility", "armor")
                .flatMap(category -> allowedItems.getOrDefault(category, List.of()).stream())
                .filter(unlocked::contains)
                .toList();
    }

    private static HallsScenario.CampSettings loadCampSettings(ConfigurationSection section) {
        HallsScenario.CampSettings defaults = HallsScenario.CampSettings.defaults();
        if (section == null) {
            return defaults;
        }
        List<Integer> keyCosts = new ArrayList<>();
        for (Object value : section.getList("key-costs", List.of())) {
            int cost = positiveInt(value, 0);
            if (cost > 0) {
                keyCosts.add(cost);
            }
        }
        return new HallsScenario.CampSettings(
                section.getString("layout", defaults.layout()),
                section.getInt("team-lives", defaults.teamLives()),
                keyCosts.isEmpty() ? defaults.keyCosts() : List.copyOf(keyCosts)
        );
    }

    private static Map<String, List<String>> loadStringListMap(ConfigurationSection section) {
        if (section == null) {
            return Map.of();
        }
        Map<String, List<String>> values = new LinkedHashMap<>();
        for (String key : section.getKeys(false)) {
            List<String> entries = section.getStringList(key).stream()
                    .map(HallsScenarioLoader::normalizeId)
                    .filter(value -> !value.isBlank())
                    .distinct()
                    .toList();
            if (!entries.isEmpty()) {
                values.put(normalizeId(key), entries);
            }
        }
        return Map.copyOf(values);
    }

    private static Map<String, Map<String, List<String>>> loadNestedStringListMap(ConfigurationSection section) {
        if (section == null) {
            return Map.of();
        }
        Map<String, Map<String, List<String>>> values = new LinkedHashMap<>();
        for (String key : section.getKeys(false)) {
            ConfigurationSection nested = section.getConfigurationSection(key);
            if (nested == null) {
                continue;
            }
            Map<String, List<String>> pools = loadStringListMap(nested);
            if (!pools.isEmpty()) {
                values.put(normalizeId(key), pools);
            }
        }
        return Map.copyOf(values);
    }

    private static List<HallsScenario.FloorDefinition> loadFloors(YamlConfiguration config) {
        List<HallsScenario.FloorDefinition> floors = new ArrayList<>();
        for (Object row : config.getList("floors", List.of())) {
            if (!(row instanceof java.util.Map<?, ?> map)) {
                continue;
            }
            FloorRange range = floorRange(map.get("number"));
            if (range.lastFloor() <= 0) {
                continue;
            }
            TrapRange trapRange = trapRange(map.get("traps-per-room"));
            floors.add(new HallsScenario.FloorDefinition(
                    range.firstFloor(),
                    range.lastFloor(),
                    stringValue(map.get("kind"), "exploration"),
                    normalizeId(stringValue(map.get("level-type"), "howling_corridors")),
                    stringValue(map.get("difficulty"), "0"),
                    positiveInt(map.get("rooms"), 8),
                    positiveInt(map.get("items"), 0),
                    positiveInt(map.get("breakables"), 16),
                    positiveInt(map.get("traps"), 5),
                    trapRange.min(),
                    trapRange.max(),
                    positiveInt(map.get("holes"), 1),
                    positiveInt(map.get("sculk-patches"), 2),
                    positiveInt(map.get("coin-quota"), 0),
                    blueprintDistilleryCount(map.get("blueprint-distilleries")),
                    stringValue(map.get("layout"), ""),
                    normalizeId(stringValue(map.get("boss"), ""))
            ));
        }
        floors.sort(Comparator.comparingInt(HallsScenario.FloorDefinition::firstFloor));
        return floors;
    }

    private static List<String> debugLines(File file,
                                           List<YamlConfiguration> files,
                                           List<HallsScenario.FloorDefinition> floors,
                                           int researchNodeCount) {
        List<String> lines = new ArrayList<>();
        lines.add("source-file: " + file.getName());
        lines.add("research-nodes: " + Math.max(0, researchNodeCount));
        lines.add("parsed-floor-definitions:");
        if (floors.isEmpty()) {
            lines.add("  <none>");
        } else {
            for (HallsScenario.FloorDefinition floor : floors) {
                lines.add("  " + floor.firstFloor() + "-" + floor.lastFloor()
                        + " kind=" + floor.kind()
                        + " level-type=" + floor.levelType()
                        + " difficulty=" + floor.difficulty()
                        + " rooms=" + floor.rooms()
                        + " items=" + floor.items()
                        + " breakables=" + floor.breakables()
                        + " trapped-rooms=" + floor.trappedRooms()
                        + " traps-per-room=" + floor.minTrapsPerRoom() + "-" + floor.maxTrapsPerRoom()
                        + " holes=" + floor.holes()
                        + " sculk-patches=" + floor.sculkPatches()
                        + " coin-quota=" + floor.coinQuota()
                        + " blueprint-distilleries=" + floor.blueprintDistilleries()
                        + " layout=" + floor.layout());
            }
        }
        lines.add("loaded-yaml:");
        files.stream().flatMap(yaml -> yaml.saveToString().lines())
                .map(line -> "  " + line)
                .forEach(lines::add);
        return List.copyOf(lines);
    }

    private static FloorRange floorRange(Object value) {
        if (value instanceof Number number) {
            int floor = Math.max(0, number.intValue());
            return new FloorRange(floor, floor);
        }
        if (!(value instanceof String text)) {
            return new FloorRange(0, 0);
        }
        String trimmed = text.trim();
        int dash = trimmed.indexOf('-');
        if (dash >= 0 && dash + 1 < trimmed.length()) {
            int first = parsePositiveInt(trimmed.substring(0, dash), 0);
            int last = parsePositiveInt(trimmed.substring(dash + 1), first);
            return new FloorRange(Math.min(first, last), Math.max(first, last));
        }
        int floor = parsePositiveInt(trimmed, 0);
        return new FloorRange(floor, floor);
    }

    private static String stringValue(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    private static int positiveInt(Object value, int fallback) {
        if (value instanceof Number number) {
            return Math.max(0, number.intValue());
        }
        return parsePositiveInt(String.valueOf(value), fallback);
    }

    private static TrapRange trapRange(Object value) {
        if (value instanceof java.util.Map<?, ?> map) {
            int min = positiveInt(map.get("min"), 1);
            int max = positiveInt(map.get("max"), Math.max(min, 2));
            return new TrapRange(min, Math.max(min, max));
        }
        if (value instanceof Number number) {
            int amount = Math.max(0, number.intValue());
            return new TrapRange(amount, amount);
        }
        if (value instanceof String text && !text.isBlank()) {
            String trimmed = text.trim();
            int dash = trimmed.indexOf('-');
            if (dash >= 0 && dash + 1 < trimmed.length()) {
                int min = parsePositiveInt(trimmed.substring(0, dash), 1);
                int max = parsePositiveInt(trimmed.substring(dash + 1), Math.max(min, 2));
                return new TrapRange(min, Math.max(min, max));
            }
            int amount = parsePositiveInt(trimmed, 1);
            return new TrapRange(amount, amount);
        }
        return new TrapRange(1, 2);
    }

    private static List<HallsScenario.BossChoice> loadEndlessBossPool(List<Map<?, ?>> rows) {
        List<HallsScenario.BossChoice> choices = new ArrayList<>();
        for (Map<?, ?> row : rows) {
            Object rawLevelType = row.containsKey("level-type") ? row.get("level-type") : "howling_corridors";
            Object rawBoss = row.containsKey("boss") ? row.get("boss") : "";
            String levelType = normalizeId(String.valueOf(rawLevelType));
            String boss = normalizeId(String.valueOf(rawBoss));
            if (!levelType.isBlank() && !boss.isBlank()) choices.add(new HallsScenario.BossChoice(levelType, boss));
        }
        return List.copyOf(choices);
    }

    private static HallsScenario.EndlessProgression loadEndlessProgression(ConfigurationSection section) {
        HallsScenario.EndlessProgression d = HallsScenario.EndlessProgression.defaults();
        if (section == null) return d;
        return new HallsScenario.EndlessProgression(section.getDouble("starting-difficulty", d.startingDifficulty()),
                section.getDouble("difficulty-per-module", d.difficultyPerModule()),
                section.getDouble("starting-rooms", d.startingRooms()),
                section.getDouble("rooms-per-exploration", d.roomsPerExploration()),
                section.getInt("max-rooms", d.maxRooms()),
                section.getDouble("starting-breakables", d.startingBreakables()),
                section.getDouble("breakables-per-exploration", d.breakablesPerExploration()),
                section.getDouble("starting-traps", d.startingTraps()),
                section.getDouble("traps-per-exploration", d.trapsPerExploration()),
                section.getDouble("starting-holes", d.startingHoles()),
                section.getDouble("holes-per-exploration", d.holesPerExploration()),
                section.getDouble("starting-sculk-patches", d.startingSculkPatches()),
                section.getDouble("sculk-patches-per-exploration", d.sculkPatchesPerExploration()),
                section.getDouble("starting-coin-quota", d.startingCoinQuota()),
                section.getDouble("quota-per-exploration", d.quotaPerExploration()),
                section.getInt("blueprint-distilleries-on-final-exploration", d.blueprintDistilleriesOnFinalExploration()),
                section.getInt("boss-every-modules", d.bossEveryModules()));
    }

    private static int blueprintDistilleryCount(Object value) {
        if (value instanceof Boolean enabled) {
            return enabled ? 5 : 0;
        }
        if (value instanceof Number number) {
            return Math.max(0, number.intValue());
        }
        if (value instanceof String text && !text.isBlank()) {
            String normalized = normalizeId(text);
            if (normalized.equals("true") || normalized.equals("yes")) {
                return 5;
            }
            if (normalized.equals("false") || normalized.equals("no")) {
                return 0;
            }
            return parsePositiveInt(text, 0);
        }
        return 0;
    }

    private static int parsePositiveInt(String text, int fallback) {
        try {
            return Math.max(0, Integer.parseInt(text.trim()));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String normalizeId(String value) {
        if (value == null) {
            return "";
        }
        return value.trim().toLowerCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private record FloorRange(int firstFloor, int lastFloor) {
    }

    private record TrapRange(int min, int max) {
    }
}
