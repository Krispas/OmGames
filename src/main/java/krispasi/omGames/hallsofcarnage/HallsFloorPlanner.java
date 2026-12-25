package krispasi.omGames.hallsofcarnage;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Decides what the next exploration floor looks like: its layouts, modifiers and generated plan.
 */
final class HallsFloorPlanner {
    private final HallsSession session;
    private final JavaPlugin plugin;
    private final HallsScenario scenario;
    private final World world;
    private final HallsConfig.BlockPoint origin;
    private final File dataFolder;
    private final Map<String, HallsModifierType> modifierTypes;
    private final Set<UUID> participants;
    final Map<Integer, HallsFloorModifiers> scannedFloorModifiers = new HashMap<>();

    HallsFloorPlanner(HallsSession session) {
        this.session = session;
        this.plugin = session.plugin;
        this.scenario = session.scenario;
        this.world = session.world;
        this.origin = session.origin;
        this.dataFolder = session.dataFolder;
        this.modifierTypes = session.modifierTypes;
        this.participants = session.participants;
    }

    // Usually runs off the main thread, so it must not touch the session's collections.
    HallsSession.ExplorationBuild planExplorationBuild(int floor, HallsFloorModifiers scannedModifiers) {
        long started = System.nanoTime();
        HallsScenario.FloorDefinition rawFloorDefinition = adjustedDifficulty(session.floorDefinition(floor));
        HallsLevelType levelType = session.levelTypeFor(rawFloorDefinition);
        Random random = floorRandom();
        session.activeFloorModifiers = scannedModifiers;
        if (session.activeFloorModifiers == null) {
            session.activeFloorModifiers = selectFloorModifiers(rawFloorDefinition, levelType, random, false);
        }
        HallsScenario.FloorDefinition floorDefinition = session.activeFloorModifiers.adjustFloor(rawFloorDefinition, random);
        session.activeLevelTypeId = levelType.id();
        session.activeTargetRooms = Math.max(1, floorDefinition.rooms());
        session.activeGeneratedRooms = 0;
        session.activeVentGateCells = Set.of();
        session.distilleries().blueprintDistilleryRewardClaimedThisFloor = false;
        List<HallsLayout> layouts = loadExplorationLayouts(levelType);
        HallsExplorationGenerator.Plan plan = HallsExplorationGenerator.generate(
                origin.x(),
                origin.z(),
                session.activeClearRadius,
                HallsElevator.ELEVATOR_OUTER_RADIUS,
                HallsElevator.ELEVATOR_FRONT_FACE,
                layouts,
                floorDefinition,
                levelType.corridorGeneration(),
                session.activeFloorModifiers.corridorDistanceMultiplier(levelType.corridorGeneration()),
                random
        );
        int targetRooms = session.activeTargetRooms;
        int expansions = 0;
        while ((plan.rooms().size() < targetRooms || !plan.reachable()) && expansions++ < maxPlanningExpansions(levelType)) {
            session.activeClearRadius += 32;
            random = floorRandom();
            plan = HallsExplorationGenerator.generate(
                    origin.x(),
                    origin.z(),
                    session.activeClearRadius,
                    HallsElevator.ELEVATOR_OUTER_RADIUS,
                    HallsElevator.ELEVATOR_FRONT_FACE,
                    layouts,
                    floorDefinition,
                    levelType.corridorGeneration(),
                    session.activeFloorModifiers.corridorDistanceMultiplier(levelType.corridorGeneration()),
                    random
            );
        }
        if (plan.rooms().isEmpty()) {
            debugGeneration("plan", started, "rooms 0/" + session.activeTargetRooms + ", reachable " + plan.reachable());
            return new HallsSession.ExplorationBuild(floor, floorDefinition, levelType, random, plan);
        }
        session.activeGeneratedRooms = plan.rooms().size();
        session.activeFloorMapCells = plan.walkableCells();
        session.activeVentGateCells = plan.ventGateCells();
        debugGeneration("plan", started, "rooms " + session.activeGeneratedRooms + "/" + session.activeTargetRooms
                + ", corridors " + plan.corridorCells().size() + ", reachable " + plan.reachable());
        return new HallsSession.ExplorationBuild(floor, floorDefinition, levelType, random, plan);
    }

    private int maxPlanningExpansions(HallsLevelType levelType) {
        String mode = levelType.corridorGeneration();
        if (mode != null) {
            String normalized = mode.trim().toLowerCase(java.util.Locale.ROOT).replace('-', '_');
            if (normalized.equals("maze") || normalized.equals("backrooms")) {
                return 1;
            }
        }
        return 4;
    }

    void debugModifierAdjustments(HallsScenario.FloorDefinition before,
                                          HallsScenario.FloorDefinition after,
                                          HallsFloorModifiers modifiers,
                                          HallsLevelType levelType) {
        if (before == null || after == null || modifiers == null || modifiers.empty()) {
            return;
        }
        String corridorMode = levelType == null ? "" : levelType.corridorGeneration();
        String details = "modifiers " + modifiers.displaySummary()
                + "; rooms " + before.rooms() + " -> " + after.rooms()
                + ", breakables " + before.breakables() + " -> " + after.breakables()
                + ", trapped rooms " + before.trappedRooms() + " -> " + after.trappedRooms()
                + ", traps/room " + before.minTrapsPerRoom() + "-" + before.maxTrapsPerRoom()
                + " -> " + after.minTrapsPerRoom() + "-" + after.maxTrapsPerRoom()
                + ", holes " + before.holes() + " -> " + after.holes()
                + ", sculk patches " + before.sculkPatches() + " -> " + after.sculkPatches()
                + ", coin quota " + before.coinQuota() + " -> " + after.coinQuota()
                + ", enemy x" + formatMultiplier(modifiers.enemySpawnMultiplier())
                + ", loot x" + formatMultiplier(modifiers.lootMultiplier())
                + ", traps x" + formatMultiplier(modifiers.trapMultiplier())
                + ", sculk x" + formatMultiplier(modifiers.sculkMultiplier())
                + ", coins x" + formatMultiplier(modifiers.coinMultiplier())
                + ", corridor distance x" + formatMultiplier(modifiers.corridorDistanceMultiplier(corridorMode));
        List<String> boostedTraps = modifiers.trapBoostKinds();
        if (!boostedTraps.isEmpty()) {
            details += ", boosted traps " + String.join(",", boostedTraps);
        }
        session.debug(details);
    }

    private String formatMultiplier(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }

    void debugGeneration(String phase, long startedNanos, String details) {
        long elapsedMillis = Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
        session.debug("Generation " + phase + " took " + elapsedMillis + "ms; " + details + ".");
    }

    Random floorRandom() {
        long seed = java.util.concurrent.ThreadLocalRandom.current().nextLong()
                ^ System.nanoTime()
                ^ UUID.randomUUID().getMostSignificantBits()
                ^ UUID.randomUUID().getLeastSignificantBits();
        return new Random(seed);
    }

    private HallsFloorModifiers selectFloorModifiers(HallsScenario.FloorDefinition floorDefinition,
                                                     HallsLevelType levelType,
                                                     Random random,
                                                     boolean reveal) {
        if (floorDefinition == null || !"exploration".equalsIgnoreCase(floorDefinition.kind()) || modifierTypes.isEmpty()) {
            return HallsFloorModifiers.none();
        }
        int difficulty = parseDifficulty(floorDefinition.difficulty(), floorDefinition.firstFloor());
        int goodChance = Math.max(0, Math.min(100, 50 - difficulty));
        String modifierScenario = scenario.id();
        List<HallsModifierType> good = applicableModifiers(levelType, true, modifierScenario);
        List<HallsModifierType> bad = applicableModifiers(levelType, false, modifierScenario);
        List<HallsModifierType> selected = new ArrayList<>();
        for (int slot = 0; slot < 3; slot++) {
            boolean wantGood = random.nextInt(100) < goodChance;
            HallsModifierType modifier = weightedModifier(wantGood ? good : bad, random);
            if (modifier == null) {
                modifier = weightedModifier(wantGood ? bad : good, random);
            }
            if (modifier != null) {
                selected.add(modifier);
            }
        }
        HallsFloorModifiers modifiers = new HallsFloorModifiers(selected);
        if (reveal) {
            revealFloorModifiers(modifiers);
        }
        return modifiers;
    }

    List<String> scanUpcomingFloors(int scannerLevel) {
        if (!session.isCurrentFloorCamp()) {
            return List.of("Scanner only works from camp floors.");
        }
        int remaining = Math.max(1, Math.min(3, scannerLevel));
        List<String> lines = new ArrayList<>();
        for (int floor = session.currentFloor + 1; floor <= scenario.floorCount() && lines.size() < remaining; floor++) {
            HallsScenario.FloorDefinition raw = adjustedDifficulty(session.floorDefinition(floor));
            if (raw == null || !"exploration".equalsIgnoreCase(raw.kind())) {
                continue;
            }
            HallsLevelType levelType = session.levelTypeFor(raw);
            HallsFloorModifiers modifiers = scannedFloorModifiers.computeIfAbsent(floor,
                    ignored -> selectFloorModifiers(raw, levelType, floorRandom(), false));
            lines.add("F" + floor + " " + levelType.name() + ": " + modifiers.displaySummary());
        }
        return lines.isEmpty() ? List.of("No upcoming exploration floors found.") : lines;
    }

    private List<HallsModifierType> applicableModifiers(HallsLevelType levelType, boolean good, String scenarioId) {
        String levelTypeId = levelType == null ? "" : levelType.id();
        return modifierTypes.values().stream()
                .filter(modifier -> modifier.weight() > 0 && modifier.good() == good)
                .filter(modifier -> {
                    Object scopedScenario = modifier.effects().get("scenario");
                    if (scopedScenario == null || !session.normalizeId(String.valueOf(scopedScenario))
                            .equals(session.normalizeId(scenarioId))) return false;
                    Object restricted = modifier.effects().get("level_type");
                    return restricted == null || session.normalizeId(String.valueOf(restricted)).equals(levelTypeId);
                })
                .sorted(Comparator.comparing(HallsModifierType::id))
                .toList();
    }

    private HallsModifierType weightedModifier(List<HallsModifierType> pool, Random random) {
        if (pool == null || pool.isEmpty()) {
            return null;
        }
        int totalWeight = pool.stream().mapToInt(HallsModifierType::weight).sum();
        int roll = random.nextInt(Math.max(1, totalWeight));
        for (HallsModifierType modifier : pool) {
            roll -= modifier.weight();
            if (roll < 0) {
                return modifier;
            }
        }
        return pool.getFirst();
    }

    void revealFloorModifiers(HallsFloorModifiers modifiers) {
        if (modifiers == null || modifiers.empty()) {
            return;
        }
        List<HallsModifierType> selected = modifiers.selected();
        for (int i = 0; i < selected.size(); i++) {
            HallsModifierType modifier = selected.get(i);
            int delay = 24 + i * 32;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!session.running) {
                    return;
                }
                for (UUID playerId : participants) {
                    Player player = Bukkit.getPlayer(playerId);
                    if (player != null && player.getWorld().equals(world)) {
                        player.sendTitle("Modifier", modifier.icon() + " " + modifier.displayName(), 0, 48, 16);
                        player.playSound(player.getLocation(),
                                modifier.good() ? Sound.BLOCK_NOTE_BLOCK_CHIME : Sound.BLOCK_NOTE_BLOCK_BASS,
                                0.8f,
                                modifier.good() ? 1.6f : 0.65f);
                    }
                }
            }, delay);
        }
    }

    int parseDifficulty(String difficulty, int floor) {
        if (difficulty == null || difficulty.isBlank()) {
            return 0;
        }
        String normalized = difficulty.replace("floor", Integer.toString(floor)).replace(" ", "");
        int plus = normalized.indexOf('+');
        if (plus > 0) {
            return parseInt(normalized.substring(0, plus), 0) + parseInt(normalized.substring(plus + 1), 0);
        }
        return parseInt(normalized, 0);
    }

    private int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private List<HallsLayout> loadExplorationLayouts(HallsLevelType levelType) {
        File folder = new File(dataFolder, "level/" + levelType.id());
        File[] files = folder.listFiles((dir, name) -> name.startsWith("exploration_") && name.endsWith(".txt"));
        if (files == null || files.length == 0) {
            return List.of(fallbackExplorationLayout());
        }
        List<HallsLayout> layouts = new ArrayList<>();
        for (File file : java.util.Arrays.stream(files).sorted(Comparator.comparing(File::getName)).toList()) {
            try {
                addLayoutRotations(layouts, HallsLayoutLoader.load(file));
            } catch (IOException ex) {
                plugin.getLogger().warning("Failed to load Halls exploration template " + file + ": " + ex.getMessage());
            }
        }
        return layouts.isEmpty() ? List.of(fallbackExplorationLayout()) : layouts;
    }

    private void addLayoutRotations(List<HallsLayout> layouts, HallsLayout layout) {
        HallsLayout current = layout;
        for (int i = 0; i < 4; i++) {
            if (!layouts.contains(current)) {
                layouts.add(current);
            }
            current = rotateClockwise(current);
        }
    }

    private HallsLayout rotateClockwise(HallsLayout layout) {
        List<String> rows = new ArrayList<>();
        for (int z = 0; z < layout.width(); z++) {
            StringBuilder row = new StringBuilder();
            for (int x = layout.depth() - 1; x >= 0; x--) {
                row.append(layout.at(z, x));
            }
            rows.add(row.toString());
        }
        return new HallsLayout(rows, layout.depth(), layout.width());
    }

    private HallsLayout fallbackExplorationLayout() {
        return new HallsLayout(List.of(
                "OOOOOOOOO",
                "OOOXOOOOO",
                "OOOXOOXOO",
                "OOOOOOXOO",
                "OXOOOOOOO",
                "OOOOOOOOO"
        ), 9, 6);
    }

    HallsScenario.FloorDefinition adjustedDifficulty(HallsScenario.FloorDefinition floor) {
        if (floor == null || Math.abs(session.difficultyMultiplier - 1.0) < 0.0001) {
            return floor;
        }
        int difficulty = Math.max(0, (int) Math.round(parseDifficulty(floor.difficulty(), floor.firstFloor()) * session.difficultyMultiplier));
        boolean easy = session.difficultyId.equals("easy");
        int trappedRooms = Math.max(0, (int) Math.round(floor.trappedRooms() * (easy ? 1.0 : session.difficultyMultiplier)));
        int holes = Math.max(0, (int) Math.round(floor.holes() * (easy ? 1.0 : session.difficultyMultiplier)));
        int sculkPatches = Math.max(0, (int) Math.round(floor.sculkPatches() * (easy ? 1.0 : session.difficultyMultiplier)));
        int coinQuota = Math.max(0, (int) Math.round(floor.coinQuota() * (easy ? 0.75 : session.difficultyMultiplier)));
        return new HallsScenario.FloorDefinition(
                floor.firstFloor(),
                floor.lastFloor(),
                floor.kind(),
                floor.levelType(),
                Integer.toString(difficulty),
                floor.rooms(),
                floor.items(),
                floor.breakables(),
                trappedRooms,
                floor.minTrapsPerRoom(),
                floor.maxTrapsPerRoom(),
                holes,
                sculkPatches,
                coinQuota,
                floor.blueprintDistilleries(),
                floor.layout(),
                floor.boss());
    }
}
