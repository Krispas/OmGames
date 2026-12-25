package krispasi.omGames.hallsofcarnage;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

/**
 * Builds exploration, camp and boss floors out of blocks.
 */
final class HallsFloorBuilder {
    private static final int ROOM_HEIGHT = 5;
    private static final int CAMP_ELEVATOR_CORRIDOR_LENGTH = 5;
    private static final int MIN_ELEVATOR_TRANSITION_TICKS = 100;
    private static final int BOSS_ROOM_HEIGHT = 10;
    private static final int CLEAR_COLUMNS_PER_STEP = 3;
    private static final long BUILD_NANOS_PER_TICK = 5_000_000L;

    private final HallsSession session;
    private final JavaPlugin plugin;
    private final HallsScenario scenario;
    private final World world;
    private final HallsConfig.BlockPoint origin;
    private final File dataFolder;
    private final Set<UUID> participants;
    private BukkitTask floorBuildTask;
    private volatile HallsSession.ExplorationBuild pendingFloorBuild;
    private volatile boolean floorPlanningStarted;
    private volatile int planningFloor;
    private boolean buildingCamp;

    HallsFloorBuilder(HallsSession session) {
        this.session = session;
        this.plugin = session.plugin;
        this.scenario = session.scenario;
        this.world = session.world;
        this.origin = session.origin;
        this.dataFolder = session.dataFolder;
        this.participants = session.participants;
    }

    void buildFloor(int floor) {
        HallsScenario.FloorDefinition definition = session.floorDefinition(floor);
        if ("camp".equalsIgnoreCase(definition.kind())) {
            buildCampFloor(floor, true);
        } else if (isBossFloor(definition)) {
            bossFloorSteps(floor, HallsSession.CLEAR_RADIUS).runAll();
        } else {
            buildExplorationFloor(floor);
        }
    }

    private void buildExplorationFloor(int floor) {
        session.saver().captureCurrentCampState();
        session.elevator().captureElevatorChestContents();
        session.removeSessionEntities();
        session.activeClearRadius = clearRadiusFor(session.floorDefinition(floor));
        HallsSession.ExplorationBuild build = session.planner().planExplorationBuild(floor, session.planner().scannedFloorModifiers.remove(floor));
        session.blocks().clearBuildVolume();
        session.elevator().buildElevator();
        session.currentFloor = floor;
        session.researchCrates().researchCrateDepositedThisFloor = false;
        session.explorationFloorsSinceCamp++;
        session.floorStartedAtMillis = System.currentTimeMillis();
        renderExplorationRooms(build);
        renderExplorationCorridors(build);
        Set<HallsExplorationGenerator.Cell> reservedCells = renderExplorationTraps(build, Set.of());
        session.activeLiquidCells = session.decoration().renderExplorationLiquids(build, reservedCells);
        Set<HallsExplorationGenerator.Cell> liquidReservedCells = session.decoration().withReserved(reservedCells, session.activeLiquidCells);
        Set<HallsExplorationGenerator.Cell> vegetationCells = session.decoration().renderExplorationVegetation(build, liquidReservedCells);
        renderExplorationSculk(build, reservedCells);
        Set<HallsExplorationGenerator.Cell> contentReservedCells = session.decoration().withReserved(reservedCells, vegetationCells);
        Set<HallsExplorationGenerator.Cell> researchCrateCells = session.researchCrates().placeResearchCrate(build, contentReservedCells);
        Set<HallsExplorationGenerator.Cell> distilleryCells = session.distilleries().placeBlueprintDistilleries(build,
                session.decoration().withReserved(contentReservedCells, researchCrateCells));
        Set<HallsExplorationGenerator.Cell> ventCells = session.vents().placeLibraryVents(build,
                session.decoration().withReserved(session.decoration().withReserved(contentReservedCells, researchCrateCells), distilleryCells));
        session.breakables().renderExplorationContents(build, session.decoration().withReserved(session.decoration().withReserved(session.decoration().withReserved(contentReservedCells, researchCrateCells), distilleryCells), ventCells));
        startExplorationMonsters(build);
        session.elevator().restoreElevatorChestContents();
        session.elevator().closeElevatorDoors();
        session.elevator().teleportParticipantsToElevator("Floor " + floor, explorationFloorSubtitle(build.levelType()));
        session.utilities().applyCompassModifier();
    }

    /** Removes the old floor. The steps after this one build the new one. */
    private void leaveOldFloor(int floor, HallsLevelType levelType) {
        session.saver().captureCurrentCampState();
        session.elevator().captureElevatorChestContents();
        session.removeSessionEntities();
        session.currentFloor = floor;
        session.researchCrates().researchCrateDepositedThisFloor = false;
        session.activeLevelTypeId = levelType.id();
        session.activeTargetRooms = 1;
        session.activeGeneratedRooms = 1;
        session.activeFloorModifiers = HallsFloorModifiers.none();
    }

    private void addClearSteps(HallsBuildSteps steps, int radius) {
        int maxX = origin.x() + radius;
        for (int x = origin.x() - radius; x <= maxX; x += CLEAR_COLUMNS_PER_STEP) {
            int firstX = x;
            steps.add("Clearing", () -> session.blocks().clearBuildVolumeColumns(
                    firstX, Math.min(maxX, firstX + CLEAR_COLUMNS_PER_STEP - 1), radius));
        }
        steps.add("Elevator", this::buildFloorElevator);
    }

    private HallsBuildSteps bossFloorSteps(int floor, int clearRadius) {
        HallsScenario.FloorDefinition floorDefinition = session.planner().adjustedDifficulty(session.floorDefinition(floor));
        HallsLevelType levelType = session.levelTypeFor(floorDefinition);
        HallsLayout layout = loadBossLayout(floorDefinition);
        int roomStartX = origin.x() - layout.width() / 2;
        int roomStartZ = origin.z() - HallsElevator.ELEVATOR_OUTER_RADIUS - 6 - layout.depth();
        int openingX = layout.width() / 2;
        Location bossLocation = bossCenterLocation(layout, roomStartX, roomStartZ);

        HallsBuildSteps steps = new HallsBuildSteps();
        steps.add("Clearing", () -> {
            leaveOldFloor(floor, levelType);
            session.activeClearRadius = HallsSession.CLEAR_RADIUS;
            session.activeFloorMapCells = Set.of();
        });
        addClearSteps(steps, clearRadius);
        for (int z = -1; z <= layout.depth(); z++) {
            int row = z;
            steps.add("Arena", () -> buildBossLayoutRow(layout, row, roomStartX, origin.y(), roomStartZ,
                    Map.of(BlockFace.SOUTH, openingX), levelType));
        }
        steps.add("Arena", () -> placeBossArenaLights(layout, roomStartX, origin.y(), roomStartZ, levelType,
                bossLocation, BOSS_ROOM_HEIGHT));
        steps.add("Corridors", () -> buildConnector(origin.x(), origin.y(), session.elevator().elevatorFrontZ(1),
                roomStartZ + layout.depth(), levelType, 1));
        steps.add("Arrival", () -> {
            HallsSessionBossRuntime.DoorSeal seal = new HallsSessionBossRuntime.DoorSeal(
                    roomStartX + openingX - 1,
                    roomStartX + openingX + 1,
                    origin.y(),
                    roomStartZ + layout.depth(),
                    roomStartZ + layout.depth(),
                    wallMaterial(levelType, roomStartX + openingX, origin.y(), roomStartZ + layout.depth(), false, 0xB055)
            );
            session.bossRuntime.prepare(floorDefinition.boss(), bossLocation, seal,
                    bossArenaCells(layout, roomStartX, roomStartZ),
                    session.planner().parseDifficulty(floorDefinition.difficulty(), floorDefinition.firstFloor()));
            arrive(floor, "Floor " + floor, "Boss: " + bossName(floorDefinition.boss()));
        });
        return steps;
    }

    private void arrive(int floor, String title, String subtitle) {
        session.floorStartedAtMillis = System.currentTimeMillis();
        session.elevator().restoreElevatorChestContents();
        session.elevator().closeElevatorDoors();
        session.elevator().teleportParticipantsToElevator(title, subtitle);
    }

    private Set<HallsExplorationGenerator.Cell> bossArenaCells(HallsLayout layout, int roomStartX, int roomStartZ) {
        Set<HallsExplorationGenerator.Cell> cells = new HashSet<>();
        for (HallsSession.Cell cell : openInteriorCells(layout)) {
            cells.add(new HallsExplorationGenerator.Cell(roomStartX + cell.x(), roomStartZ + cell.z()));
        }
        return cells;
    }

    private void placeBossArenaLights(HallsLayout layout,
                                      int startX,
                                      int y,
                                      int startZ,
                                      HallsLevelType levelType,
                                      Location bossLocation,
                                      int height) {
        List<HallsSession.Cell> cells = openInteriorCells(layout);
        if (cells.isEmpty()) {
            return;
        }
        Material light = levelType.light();
        int centerX = bossLocation.getBlockX();
        int centerZ = bossLocation.getBlockZ();
        session.blocks().setBlock(centerX, y - 1, centerZ, light);

        int minX = cells.stream().mapToInt(HallsSession.Cell::x).min().orElse(layout.width() / 2);
        int maxX = cells.stream().mapToInt(HallsSession.Cell::x).max().orElse(layout.width() / 2);
        int minZ = cells.stream().mapToInt(HallsSession.Cell::z).min().orElse(layout.depth() / 2);
        int maxZ = cells.stream().mapToInt(HallsSession.Cell::z).max().orElse(layout.depth() / 2);
        int[][] positions = {
                {minX + 2, minZ + 2},
                {maxX - 2, minZ + 2},
                {minX + 2, maxZ - 2},
                {maxX - 2, maxZ - 2},
                {(minX + maxX) / 2, minZ + 1},
                {(minX + maxX) / 2, maxZ - 1},
                {minX + 1, (minZ + maxZ) / 2},
                {maxX - 1, (minZ + maxZ) / 2}
        };
        for (int[] position : positions) {
            HallsSession.Cell cell = nearestOpenCell(layout, position[0], position[1], cells);
            if (cell != null) {
                session.blocks().setBlock(startX + cell.x(), y + height, startZ + cell.z(), light);
            }
        }
    }

    private HallsSession.Cell nearestOpenCell(HallsLayout layout, int targetX, int targetZ, List<HallsSession.Cell> cells) {
        HallsSession.Cell best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (HallsSession.Cell cell : cells) {
            if (layout.at(cell.x(), cell.z()) != 'O') {
                continue;
            }
            int distance = Math.abs(cell.x() - targetX) + Math.abs(cell.z() - targetZ);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = cell;
            }
        }
        return best;
    }

    private Location bossCenterLocation(HallsLayout layout, int roomStartX, int roomStartZ) {
        int minX = layout.width();
        int maxX = -1;
        int minZ = layout.depth();
        int maxZ = -1;
        for (int z = 0; z < layout.depth(); z++) {
            for (int x = 0; x < layout.width(); x++) {
                if (layout.at(x, z) == 'X') {
                    continue;
                }
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minZ = Math.min(minZ, z);
                maxZ = Math.max(maxZ, z);
            }
        }
        if (maxX < minX || maxZ < minZ) {
            return new Location(world, roomStartX + layout.width() / 2.0 + 0.5,
                    origin.y(), roomStartZ + layout.depth() / 2.0 + 0.5, 0.0f, 0.0f);
        }
        return new Location(world, roomStartX + (minX + maxX) / 2.0 + 0.5,
                origin.y(), roomStartZ + (minZ + maxZ) / 2.0 + 0.5, 0.0f, 0.0f);
    }

    private HallsLayout loadBossLayout(HallsScenario.FloorDefinition floorDefinition) {
        String layoutPath = floorDefinition.layout().isBlank() ? "special/final_floor_1.txt" : floorDefinition.layout();
        File dataLayout = new File(dataFolder, "level/" + layoutPath);
        try {
            return HallsLayoutLoader.load(dataLayout);
        } catch (IOException ex) {
            try (java.io.InputStream bundled = plugin.getResource("hallsOfCarnage/level/" + layoutPath)) {
                if (bundled != null) {
                    return HallsLayoutLoader.load(bundled);
                }
            } catch (IOException bundledEx) {
                plugin.getLogger().warning("Failed to load bundled Halls boss layout " + layoutPath
                        + " for session " + session.id + ": " + bundledEx.getMessage());
            }
            plugin.getLogger().warning("Failed to load Halls boss layout " + dataLayout
                    + " for session " + session.id + ": " + ex.getMessage());
            return new HallsLayout(List.of(
                    "OOOOOOOOOOO",
                    "OOOOOOOOOOO",
                    "OOOOOOOOOOO",
                    "OOOOOOOOOOO",
                    "OOOOOOOOOOO",
                    "OOOOOOOOOOO",
                    "OOOOOOOOOOO",
                    "OOOOOOOOOOO",
                    "OOOOOOOOOOO",
                    "OOOOOOOOOOO",
                    "OOOOOOOOOOO"
            ), 11, 11);
        }
    }

    private String bossName(String bossId) {
        HallsBossType type = session.bossTypes.get(session.normalizeId(bossId));
        return type == null ? bossId : type.name();
    }

    boolean isCurrentFloorBoss() {
        HallsScenario.FloorDefinition definition = session.floorDefinition(session.currentFloor);
        return isBossFloor(definition);
    }

    private boolean isBossFloor(HallsScenario.FloorDefinition definition) {
        return "combat".equalsIgnoreCase(definition.kind()) && !definition.boss().isBlank();
    }

    void unlockBossFloorExit() {
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.getWorld().equals(world)) {
                player.sendTitle("Boss defeated", "The elevator can descend again.", 10, 55, 15);
            }
        }
        world.playSound(new Location(world, origin.x() + 0.5, origin.y() + 1.0, origin.z() + 0.5),
                Sound.BLOCK_BEACON_ACTIVATE, 0.9f, 1.1f);
    }

    void buildCampFloor(int floor, boolean refreshRunUses) {
        campFloorSteps(floor, refreshRunUses, HallsSession.CLEAR_RADIUS).runAll();
    }

    private HallsBuildSteps campFloorSteps(int floor, boolean refreshRunUses, int minClearRadius) {
        // Before the steps, because they need it when the old floor is this camp as well.
        session.saver().captureCurrentCampState();
        HallsLevelType levelType = session.levelTypeFor(session.floorDefinition(floor));
        HallsCampLayout layout = loadCampLayout();
        HallsCampLayout.Cell link = layout.elevatorLink();
        int linkX = link == null ? layout.width() / 2 : link.x();
        int linkZ = link == null ? 0 : link.z();
        int roomStartX = origin.x() - linkX;
        boolean southDock = link != null && link.z() >= Math.max(0, layout.depth() - 2);
        int roomStartZ = southDock
                ? session.elevator().elevatorFrontZ(1) - CAMP_ELEVATOR_CORRIDOR_LENGTH - linkZ
                : origin.z() + HallsElevator.ELEVATOR_OUTER_RADIUS + 10 - linkZ;
        int entranceX = southDock || link == null || link.z() != 0
                ? (southDock ? linkX : nearestCampEntranceX(layout, origin.x() - roomStartX))
                : link.x();
        int clearRadius = Math.max(HallsSession.CLEAR_RADIUS, 16 + Math.max(layout.width(), layout.depth()));

        HallsBuildSteps steps = new HallsBuildSteps();
        steps.add("Clearing", () -> {
            leaveOldFloor(floor, levelType);
            // From here on the camp is only partly there, and must not be saved like that.
            buildingCamp = true;
            session.activeClearRadius = clearRadius;
        });
        addClearSteps(steps, Math.max(clearRadius, minClearRadius));
        steps.add("Camp Plots", () -> session.campRuntime.startLayout(layout, roomStartX, origin.y(), roomStartZ,
                session.saver().savedCampUnlockedDoors.getOrDefault(session.saver().sharedCampStateKey(),
                        session.saver().savedCampUnlockedDoors.get(floor))));
        HallsCampFloorBuilder.BlockPlacer campBlockPlacer = new HallsCampFloorBuilder.BlockPlacer() {
            @Override
            public void setBlock(int x, int y, int z, Material material, BlockFace facing) {
                session.blocks().setBlock(x, y, z, material, facing);
            }

            @Override
            public Material wallMaterial(HallsLevelType type, int x, int y, int z, boolean pillar) {
                return HallsFloorBuilder.this.wallMaterial(type, x, y, z, pillar, 0xCA9E1L);
            }
        };
        new HallsCampFloorBuilder(campBlockPlacer, session.campRuntime).addSteps(steps, layout, roomStartX, origin.y(),
                roomStartZ, levelType, entranceX, southDock ? BlockFace.SOUTH : BlockFace.NORTH);
        steps.add("Vegetation", () -> session.decoration().renderLayoutVegetation(layout, roomStartX, origin.y(),
                roomStartZ, levelType, new Random((((long) session.id) << 32) ^ (((long) floor) << 16) ^ 0xCA4F),
                session.decoration().campVegetationReservedCells(layout, roomStartX, roomStartZ), 0.75));
        List<HallsCampRuntime.PlotState> buildings = session.saver().savedCampStates.getOrDefault(
                session.saver().sharedCampStateKey(), session.saver().savedCampStates.getOrDefault(floor, List.of()));
        for (HallsCampRuntime.PlotState building : buildings) {
            steps.add("Buildings", () -> session.campRuntime.restore(List.of(building)));
        }
        steps.add("Corridors", () -> buildCampConnector(roomStartX + linkX, origin.y(),
                southDock ? roomStartZ + linkZ + 1 : roomStartZ + linkZ - 1, levelType));
        steps.add("Arrival", () -> {
            buildingCamp = false;
            if (refreshRunUses) {
                session.saver().refreshCurrentCampRunUses();
            }
            session.lives().lastCampFloor = Math.max(session.lives().lastCampFloor, floor);
            session.storage().depositCampBankCoins();
            session.totems().clearAllTotemBuffs();
            arrive(floor, "Camp Floor " + floor, "Keys " + session.storage().campKeys + " | "
                    + session.storage().nextCampKeyProgressLabel());
            session.lives().captureLastCampCheckpoint();
            session.saver().save("camp-floor");
        });
        return steps;
    }

    private HallsCampLayout loadCampLayout() {
        try {
            return HallsCampFloorBuilder.load(dataFolder, scenario);
        } catch (IOException ex) {
            plugin.getLogger().warning("Failed to load Halls camp layout for session " + session.id + ": " + ex.getMessage());
            return new HallsCampLayout(List.of("OOOOO", "OCCCO", "OCNCO", "OCCCO", "OOOOO"), 5, 5,
                    List.of(new HallsCampLayout.BuildSpot(1, 1, 3, 1, 3, 2, 2, BlockFace.NORTH, "medium")),
                    List.of(), null);
        }
    }

    boolean isBuildingCamp() {
        return buildingCamp;
    }

    private int nearestCampEntranceX(HallsCampLayout layout, int targetX) {
        int bestX = -1;
        int bestDistance = Integer.MAX_VALUE;
        for (int x = 0; x < layout.width(); x++) {
            if (!layout.openAt(x, 0)) {
                continue;
            }
            int distance = Math.abs(x - targetX);
            if (distance < bestDistance) {
                bestDistance = distance;
                bestX = x;
            }
        }
        return bestX >= 0 ? bestX : layout.width() / 2;
    }

    private void buildCampConnector(int targetX, int y, int targetZ, HallsLevelType levelType) {
        int startZ = session.elevator().elevatorFrontZ(1);
        int turnZ = HallsElevator.ELEVATOR_FRONT_FACE == BlockFace.NORTH
                ? Math.max(targetZ, startZ - 2)
                : Math.min(targetZ, startZ + 2);
        buildConnector(origin.x(), y, startZ, turnZ, levelType, 1);
        for (int x = Math.min(origin.x(), targetX); x <= Math.max(origin.x(), targetX); x++) {
            buildCorridorCell(x, y, turnZ, 1, false, levelType,
                    new Random((((long) x) << 32) ^ turnZ ^ 0xCA6FL));
        }
        buildConnector(targetX, y, turnZ, targetZ, levelType, 1);
    }

    void startStagedFloorBuild(int floor) {
        cancelFloorBuildTask();
        HallsScenario.FloorDefinition definition = session.floorDefinition(floor);
        int oldClearRadius = session.activeClearRadius;
        if ("camp".equalsIgnoreCase(definition.kind()) || isBossFloor(definition)) {
            if (isBossFloor(definition)) {
                // The way to a boss is open as soon as it is built.
                startSteps(floor, bossFloorSteps(floor, oldClearRadius), 0);
            } else {
                startSteps(floor, campFloorSteps(floor, true, oldClearRadius), MIN_ELEVATOR_TRANSITION_TICKS);
            }
            return;
        }
        session.activeClearRadius = clearRadiusFor(session.floorDefinition(floor));
        HallsSessionFloorBuildJob job = new HallsSessionFloorBuildJob(session, floor,
                Math.max(oldClearRadius, session.activeClearRadius), origin.x());
        updateFloorBuildProgress(0.0, "Planning");
        floorBuildTask = Bukkit.getScheduler().runTaskTimer(plugin, job::tick, 1L, 1L);
    }

    private void startSteps(int floor, HallsBuildSteps steps, int minTicks) {
        updateFloorBuildProgress(0.0, steps.phase());
        floorBuildTask = new BukkitRunnable() {
            private int ticks;

            @Override
            public void run() {
                ticks++;
                try {
                    // The last step lets the players in.
                    if (!steps.isLast()) {
                        steps.runFor(BUILD_NANOS_PER_TICK);
                        updateFloorBuildProgress(steps.progress(), steps.phase());
                    } else if (ticks >= minTicks) {
                        steps.runAll();
                        openFloor();
                        cancelFloorBuildTask();
                    }
                } catch (RuntimeException ex) {
                    plugin.getLogger().log(Level.SEVERE, "Failed to build Halls floor " + floor + ".", ex);
                    cancelFloorBuildTask();
                    openFloor();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private void openFloor() {
        session.elevator().openElevatorDoors();
        session.transitioning = false;
        world.playSound(new Location(world, origin.x() + 0.5, origin.y() + 1.0, origin.z() + 0.5),
                Sound.BLOCK_IRON_DOOR_OPEN, 0.9f, 0.8f);
    }

    private String explorationFloorSubtitle(HallsLevelType levelType) {
        if (levelType == null) {
            return "Unknown Halls";
        }
        ChatColor color = levelType.nameColor() == null ? ChatColor.WHITE : levelType.nameColor();
        return color + levelType.name();
    }

    private void renderExplorationRooms(HallsSession.ExplorationBuild build) {
        if (build.plan().rooms().isEmpty()) {
            return;
        }
        for (HallsExplorationGenerator.Room room : build.plan().rooms()) {
            buildLayoutRoom(room.layout(), room.startX(), origin.y(), room.startZ(),
                    room.openings(), build.levelType(), build.random());
        }
    }

    private void renderExplorationCorridors(HallsSession.ExplorationBuild build) {
        if (!build.plan().rooms().isEmpty()) {
            for (HallsExplorationGenerator.Cell point : build.plan().corridorShellCells()) {
                buildGeneratedCorridorCell(build.plan(), build.levelType(), point);
            }
        }
    }

    private Set<HallsExplorationGenerator.Cell> renderExplorationTraps(HallsSession.ExplorationBuild build,
                                                                       Set<HallsExplorationGenerator.Cell> liquidCells) {
        if (build.plan().rooms().isEmpty()) {
            return Set.of();
        }
        long started = System.nanoTime();
        Set<HallsExplorationGenerator.Cell> reserved = session.trapRuntime.placeGeneratedTraps(build.plan(), build.random(),
                build.floorDefinition(), build.levelType(), session.activeFloorModifiers, liquidCells);
        session.planner().debugGeneration("traps", started, "traps " + session.trapRuntime.activeTrapCount() + ", reserved cells " + reserved.size());
        return reserved;
    }

    private void startExplorationMonsters(HallsSession.ExplorationBuild build) {
        if (build == null || build.plan().rooms().isEmpty()) {
            session.monsterRuntime.clear();
            return;
        }
        session.debug("Starting monster runtime on floor " + build.floor() + ": " + build.levelType().id() + ".");
        session.monsterRuntime.startExplorationFloor(build.plan(), build.floorDefinition(), build.levelType(), session.activeFloorModifiers,
                build.random(), session.difficultyId.equals("easy"));
    }

    private void renderExplorationSculk(HallsSession.ExplorationBuild build, Set<HallsExplorationGenerator.Cell> reservedCells) {
        if (build == null || build.plan().rooms().isEmpty()) {
            session.sculkRuntime.clearFloor();
            return;
        }
        session.sculkRuntime.placePatches(build.plan(), build.floorDefinition(), build.random(), reservedCells);
    }

    private int clearRadiusFor(HallsScenario.FloorDefinition floorDefinition) {
        int rooms = Math.max(1, floorDefinition.rooms());
        return Math.max(HallsSession.CLEAR_RADIUS, 30 + (int) Math.ceil(Math.sqrt(rooms) * 14.0));
    }

    private void placeRoomCeilingLights(HallsLayout layout,
                                        int startX,
                                        int y,
                                        int startZ,
                                        HallsLevelType levelType,
                                        Random random) {
        List<HallsSession.Cell> cells = openInteriorCells(layout);
        if (cells.isEmpty()) {
            return;
        }
        java.util.Collections.shuffle(cells, random);
        int targetLights = Math.max(1, Math.min(4, cells.size() / 36));
        int placed = 0;
        for (HallsSession.Cell cell : cells) {
            if (placed >= targetLights) {
                return;
            }
            if (isNearLayoutEdge(layout, cell)) {
                continue;
            }
            session.blocks().setBlock(startX + cell.x(), y + ROOM_HEIGHT, startZ + cell.z(), levelType.light());
            placed++;
        }
        if (placed == 0) {
            HallsSession.Cell cell = cells.getFirst();
            session.blocks().setBlock(startX + cell.x(), y + ROOM_HEIGHT, startZ + cell.z(), levelType.light());
        }
    }

    private boolean isNearLayoutEdge(HallsLayout layout, HallsSession.Cell cell) {
        return cell.x() <= 1 || cell.z() <= 1
                || cell.x() >= layout.width() - 2
                || cell.z() >= layout.depth() - 2;
    }

    void buildLayoutRoom(HallsLayout layout,
                                 int startX,
                                 int y,
                                 int startZ,
                                 Map<BlockFace, Integer> openings,
                                 HallsLevelType levelType,
                                 Random random) {
        Material floor = levelType.floor();
        Material ceiling = levelType.ceiling();
        for (int z = -1; z <= layout.depth(); z++) {
            for (int x = -1; x <= layout.width(); x++) {
                boolean border = x < 0 || z < 0 || x >= layout.width() || z >= layout.depth();
                boolean opening = border && isRoomOpening(layout, x, z, openings, levelType);
                char cell = border ? 'X' : layout.at(x, z);
                int blockX = startX + x;
                int blockZ = startZ + z;
                boolean wallColumn = !opening && (border || cell == 'X');
                session.blocks().setBlock(blockX, y - 1, blockZ, wallColumn
                        ? roomWallMaterial(levelType, layout, x, z, blockX, y - 1, blockZ)
                        : floor);
                session.blocks().setBlock(blockX, y + ROOM_HEIGHT, blockZ, ceiling);
                if (wallColumn) {
                    for (int dy = 0; dy < ROOM_HEIGHT; dy++) {
                        session.blocks().setBlock(blockX, y + dy, blockZ,
                                roomWallMaterial(levelType, layout, x, z, blockX, y + dy, blockZ));
                    }
                } else {
                    for (int dy = 0; dy < ROOM_HEIGHT; dy++) {
                        session.blocks().setBlock(blockX, y + dy, blockZ, opening && dy >= 3
                                ? roomWallMaterial(levelType, layout, x, z, blockX, y + dy, blockZ)
                                : Material.AIR);
                    }
                }
            }
        }
        placeRoomCeilingLights(layout, startX, y, startZ, levelType, random);
    }

    private void buildBossLayoutRow(HallsLayout layout,
                                    int z,
                                    int startX,
                                    int y,
                                    int startZ,
                                    Map<BlockFace, Integer> openings,
                                    HallsLevelType levelType) {
        Material floor = levelType.floor();
        Material ceiling = levelType.ceiling();
        int height = BOSS_ROOM_HEIGHT;
        for (int x = -1; x <= layout.width(); x++) {
            boolean border = x < 0 || z < 0 || x >= layout.width() || z >= layout.depth();
            boolean opening = border && isRoomOpening(layout, x, z, openings, levelType);
            char cell = border ? 'X' : layout.at(x, z);
            int blockX = startX + x;
            int blockZ = startZ + z;
            boolean wallColumn = !opening && (border || cell == 'X');
            session.blocks().setBlock(blockX, y - 1, blockZ, wallColumn
                    ? roomWallMaterial(levelType, layout, x, z, blockX, y - 1, blockZ)
                    : floor);
            session.blocks().setBlock(blockX, y + height, blockZ, ceiling);
            for (int dy = 0; dy < height; dy++) {
                session.blocks().setBlock(blockX, y + dy, blockZ,
                        wallColumn
                                ? roomWallMaterial(levelType, layout, x, z, blockX, y + dy, blockZ)
                                : opening && dy >= 3
                                        ? roomWallMaterial(levelType, layout, x, z, blockX, y + dy, blockZ)
                                        : Material.AIR);
            }
        }
    }

    private boolean isRoomOpening(HallsLayout layout,
                                  int x,
                                  int z,
                                  Map<BlockFace, Integer> openings,
                                  HallsLevelType levelType) {
        int centerX = layout.width() / 2;
        int centerZ = layout.depth() / 2;
        int halfWidth = wideRoomOpenings(levelType) ? 1 : 0;
        if (z == -1) {
            return Math.abs(x - openings.getOrDefault(BlockFace.NORTH, centerX + 1000)) <= halfWidth;
        }
        if (z == layout.depth()) {
            return Math.abs(x - openings.getOrDefault(BlockFace.SOUTH, centerX + 1000)) <= halfWidth;
        }
        if (x == -1) {
            return Math.abs(z - openings.getOrDefault(BlockFace.WEST, centerZ + 1000)) <= halfWidth;
        }
        if (x == layout.width()) {
            return Math.abs(z - openings.getOrDefault(BlockFace.EAST, centerZ + 1000)) <= halfWidth;
        }
        return false;
    }

    private boolean wideRoomOpenings(HallsLevelType levelType) {
        if (levelType == null || levelType.corridorGeneration() == null) {
            return false;
        }
        String mode = levelType.corridorGeneration().trim().toLowerCase(java.util.Locale.ROOT).replace('-', '_');
        return mode.equals("large_corridors") || mode.equals("large_corridor")
                || mode.equals("wide") || mode.equals("wide_corridors")
                || mode.equals("open_halls") || mode.equals("open_hall");
    }

    private void buildConnector(int x, int y, int startZ, int endZ) {
        buildConnector(x, y, startZ, endZ, HallsLevelType.fallback("howling_corridors"));
    }

    void buildConnector(int x, int y, int startZ, int endZ, HallsLevelType levelType) {
        buildConnector(x, y, startZ, endZ, levelType, 0);
    }

    private void buildConnector(int x, int y, int startZ, int endZ, HallsLevelType levelType, int baseHalfWidth) {
        for (int z = Math.min(startZ, endZ); z <= Math.max(startZ, endZ); z++) {
            int halfWidth = Math.max(baseHalfWidth, z == session.elevator().elevatorFrontZ(1) ? 1 : 0);
            buildCorridorCell(x, y, z, halfWidth, true, levelType, new Random((((long) x) << 32) ^ z));
        }
    }

    private void buildCorridorCell(int x, int y, int z, int halfWidth, boolean northSouth) {
        buildCorridorCell(x, y, z, halfWidth, northSouth, HallsLevelType.fallback("howling_corridors"), new Random());
    }

    private void buildCorridorCell(int x,
                                   int y,
                                   int z,
                                   int halfWidth,
                                   boolean northSouth,
                                   HallsLevelType levelType,
                                   Random random) {
        Material floor = levelType.corridorFloor();
        Material ceiling = levelType.corridorCeiling();
        int pathMin = -halfWidth;
        int pathMax = halfWidth;
        Set<HallsExplorationGenerator.Cell> openCells = new HashSet<>();
        for (int offset = pathMin; offset <= pathMax; offset++) {
            int openX = northSouth ? x + offset : x;
            int openZ = northSouth ? z : z + offset;
            openCells.add(new HallsExplorationGenerator.Cell(openX, openZ));
        }
        for (int offset = pathMin - 1; offset <= pathMax + 1; offset++) {
            int blockX = northSouth ? x + offset : x;
            int blockZ = northSouth ? z : z + offset;
            if (isProtectedElevatorTransferCell(blockX, blockZ)) {
                continue;
            }
            boolean path = offset >= pathMin && offset <= pathMax;
            HallsExplorationGenerator.Cell wallCell = new HallsExplorationGenerator.Cell(blockX, blockZ);
            session.blocks().setBlock(blockX, y - 1, blockZ, path
                    ? floor
                    : corridorWallMaterial(levelType, wallCell, y - 1, openCells));
            session.blocks().setBlock(blockX, y + 3, blockZ, path && isCorridorLightCell(blockX, blockZ) ? levelType.light() : ceiling);
            for (int dy = 0; dy < 3; dy++) {
                session.blocks().setBlock(blockX, y + dy, blockZ, path
                        ? Material.AIR
                        : corridorWallMaterial(levelType, wallCell, y + dy, openCells));
            }
        }
    }

    private boolean isRoomCorner(HallsLayout layout, int x, int z) {
        return (x < 0 || x >= layout.width()) && (z < 0 || z >= layout.depth());
    }

    private boolean isRoomPillarColumn(HallsLayout layout, int x, int z) {
        if (isRoomCorner(layout, x, z)) {
            return true;
        }
        if (x < 0 || z < 0 || x >= layout.width() || z >= layout.depth() || layout.at(x, z) != 'X') {
            return false;
        }
        boolean northOpen = layout.at(x, z - 1) == 'O';
        boolean southOpen = layout.at(x, z + 1) == 'O';
        boolean eastOpen = layout.at(x + 1, z) == 'O';
        boolean westOpen = layout.at(x - 1, z) == 'O';
        return (northOpen || southOpen) && (eastOpen || westOpen);
    }

    private Material roomWallMaterial(HallsLevelType levelType, HallsLayout layout, int x, int z, int blockX, int y, int blockZ) {
        return wallMaterial(levelType, blockX, y, blockZ, isRoomPillarColumn(layout, x, z), 0x5A17);
    }

    private Material corridorWallMaterial(HallsLevelType levelType,
                                          HallsExplorationGenerator.Cell point,
                                          int y,
                                          Set<HallsExplorationGenerator.Cell> openCells) {
        return wallMaterial(levelType, point.x(), y, point.z(), isCorridorPillarColumn(point, openCells), 0xC011);
    }

    Material wallMaterial(HallsLevelType levelType, int x, int y, int z, boolean pillar, long salt) {
        int groupX = Math.floorDiv(x, 7);
        int groupZ = Math.floorDiv(z, 7);
        Random paletteRandom = new Random((((long) groupX) * 341873128712L)
                ^ (((long) groupZ) * 132897987541L)
                ^ (((long) session.id) << 24)
                ^ (((long) session.currentFloor) << 8)
                ^ salt);
        HallsLevelType.BlockPalette palette = pillar
                ? levelType.pillarPalette(paletteRandom)
                : levelType.wallPalette(paletteRandom);
        Random columnRandom = new Random((((long) x) * 341873128712L)
                ^ (((long) y) * 42317861L)
                ^ (((long) z) * 132897987541L)
                ^ (((long) session.id) << 24)
                ^ (((long) session.currentFloor) << 8)
                ^ salt
                ^ 0x51EC1A7EL);
        return palette.material(columnRandom);
    }

    private void buildGeneratedCorridorMask(HallsExplorationGenerator.Plan plan,
                                            HallsLevelType levelType) {
        for (HallsExplorationGenerator.Cell point : plan.corridorShellCells()) {
            buildGeneratedCorridorCell(plan, levelType, point);
        }
    }

    private void buildGeneratedCorridorCell(HallsExplorationGenerator.Plan plan,
                                            HallsLevelType levelType,
                                            HallsExplorationGenerator.Cell point) {
        if (isProtectedElevatorTransferCell(point.x(), point.z())) {
            return;
        }
        Set<HallsExplorationGenerator.Cell> openCells = plan.corridorCells();
        boolean open = openCells.contains(point);
        boolean lowCeiling = open && plan.lowCeilingCorridorCells().contains(point);
        boolean insideRoomShell = isInsideGeneratedRoomShell(point, plan.rooms());
        if (!open && insideRoomShell) {
            return;
        }
        session.blocks().setBlock(point.x(), origin.y() - 1, point.z(), open
                ? (plan.liquidCells().contains(point) ? levelType.liquid().material() : levelType.corridorFloor())
                : corridorWallMaterial(levelType, point, origin.y() - 1, openCells));
        if (open && plan.liquidCells().contains(point)) {
            session.blocks().setBlock(point.x(), origin.y() - 2, point.z(), levelType.liquid().material());
            session.blocks().setBlock(point.x(), origin.y() - 3, point.z(),
                    corridorWallMaterial(levelType, point, origin.y() - 3, openCells));
        }
        if (!insideRoomShell) {
            int ceilingY = origin.y() + (lowCeiling ? 2 : 3);
            Material ceilingMaterial = open && isCorridorLightCell(point.x(), point.z())
                    ? levelType.light()
                    : levelType.corridorCeiling();
            if (open && isBunkerCenterLamp(levelType, ceilingMaterial)) {
                session.blocks().setBlock(point.x(), ceilingY, point.z(), ceilingMaterial, null, litBunkerLamp(point));
            } else {
                session.blocks().setBlock(point.x(), ceilingY, point.z(), ceilingMaterial);
            }
            if (lowCeiling) {
                session.blocks().setBlock(point.x(), origin.y() + 3, point.z(), corridorWallMaterial(levelType, point,
                        origin.y() + 3, openCells));
            }
        }
        int clearHeight = lowCeiling ? 2 : 3;
        for (int dy = 0; dy < clearHeight; dy++) {
            session.blocks().setBlock(point.x(), origin.y() + dy, point.z(), open
                    ? Material.AIR
                    : corridorWallMaterial(levelType, point, origin.y() + dy, openCells));
        }
        if (!open && lowCeiling) {
            session.blocks().setBlock(point.x(), origin.y() + 2, point.z(), corridorWallMaterial(levelType, point,
                    origin.y() + 2, openCells));
        }
        if (open && plan.ventGateCells().contains(point)) {
            BlockFace barFacing = ventGateBarFacing(plan, point);
            session.blocks().setBlock(point.x(), origin.y(), point.z(), Material.IRON_BARS, barFacing);
            session.blocks().setBlock(point.x(), origin.y() + 1, point.z(), Material.IRON_BARS, barFacing);
        }
    }

    private boolean isBunkerCenterLamp(HallsLevelType levelType, Material ceilingMaterial) {
        return levelType != null
                && "bunker".equalsIgnoreCase(levelType.id())
                && ceilingMaterial == Material.REDSTONE_LAMP;
    }

    private boolean litBunkerLamp(HallsExplorationGenerator.Cell point) {
        return Math.floorMod((point.x() * 43) ^ (point.z() * 19) ^ (session.id * 7) ^ session.currentFloor, 100) < 40;
    }

    private BlockFace ventGateBarFacing(HallsExplorationGenerator.Plan plan, HallsExplorationGenerator.Cell point) {
        for (BlockFace face : List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)) {
            HallsExplorationGenerator.Cell neighbor = new HallsExplorationGenerator.Cell(
                    point.x() + face.getModX(),
                    point.z() + face.getModZ()
            );
            if (plan.corridorCells().contains(neighbor) && !plan.lowCeilingCorridorCells().contains(neighbor)) {
                return face == BlockFace.NORTH || face == BlockFace.SOUTH ? BlockFace.EAST : BlockFace.NORTH;
            }
        }
        return BlockFace.NORTH;
    }

    private boolean isCorridorPillarColumn(HallsExplorationGenerator.Cell point,
                                           Set<HallsExplorationGenerator.Cell> openCells) {
        boolean northOpen = openCells.contains(new HallsExplorationGenerator.Cell(point.x(), point.z() - 1));
        boolean southOpen = openCells.contains(new HallsExplorationGenerator.Cell(point.x(), point.z() + 1));
        boolean eastOpen = openCells.contains(new HallsExplorationGenerator.Cell(point.x() + 1, point.z()));
        boolean westOpen = openCells.contains(new HallsExplorationGenerator.Cell(point.x() - 1, point.z()));
        return (northOpen || southOpen) && (eastOpen || westOpen);
    }

    private boolean isCorridorLightCell(int x, int z) {
        return Math.floorMod((x * 31) ^ (z * 17) ^ (session.id * 13) ^ session.currentFloor, 11) == 0;
    }

    boolean isInsideGeneratedRoomShell(HallsExplorationGenerator.Cell point,
                                               List<HallsExplorationGenerator.Room> rooms) {
        for (HallsExplorationGenerator.Room room : rooms) {
            if (point.x() >= room.startX() - 1
                    && point.x() <= room.startX() + room.layout().width()
                    && point.z() >= room.startZ() - 1
                    && point.z() <= room.startZ() + room.layout().depth()) {
                return true;
            }
        }
        return false;
    }

    private RoomBounds protectedElevatorBounds() {
        return new RoomBounds(origin.x() - HallsElevator.ELEVATOR_OUTER_RADIUS, origin.x() + HallsElevator.ELEVATOR_OUTER_RADIUS,
                origin.z() - HallsElevator.ELEVATOR_OUTER_RADIUS, origin.z() + HallsElevator.ELEVATOR_OUTER_RADIUS);
    }

    private boolean isProtectedElevatorCell(int x, int z) {
        return protectedElevatorBounds().contains(x, z);
    }

    boolean isProtectedElevatorTransferCell(int x, int z) {
        return isProtectedElevatorCell(x, z)
                || (z == session.elevator().elevatorFrontZ(1)
                && x >= origin.x() - HallsElevator.ELEVATOR_INNER_RADIUS
                && x <= origin.x() + HallsElevator.ELEVATOR_INNER_RADIUS);
    }

    List<HallsSession.Cell> openInteriorCells(RoomPlacement room) {
        List<HallsSession.Cell> cells = new ArrayList<>();
        for (int z = 1; z < room.layout().depth() - 1; z++) {
            for (int x = 1; x < room.layout().width() - 1; x++) {
                if (room.layout().at(x, z) == 'O' && !session.breakables().isNearRoomExit(room, x, z)) {
                    cells.add(new HallsSession.Cell(x, z));
                }
            }
        }
        return cells;
    }

    List<HallsSession.Cell> openInteriorCells(HallsExplorationGenerator.Room room) {
        List<HallsSession.Cell> cells = new ArrayList<>();
        for (int z = 1; z < room.layout().depth() - 1; z++) {
            for (int x = 1; x < room.layout().width() - 1; x++) {
                if (room.layout().at(x, z) == 'O' && !session.breakables().isNearRoomExit(room, x, z)) {
                    cells.add(new HallsSession.Cell(x, z));
                }
            }
        }
        return cells;
    }

    List<HallsSession.Cell> openInteriorCells(HallsLayout layout) {
        List<HallsSession.Cell> cells = new ArrayList<>();
        for (int z = 1; z < layout.depth() - 1; z++) {
            for (int x = 1; x < layout.width() - 1; x++) {
                if (layout.at(x, z) == 'O') {
                    cells.add(new HallsSession.Cell(x, z));
                }
            }
        }
        return cells;
    }

    void updateFloorBuildProgress(double progress, String phase) {
        session.floorBuildProgress.update(progress, phase);
    }

    void cancelFloorBuildTask() {
        if (floorBuildTask != null) {
            floorBuildTask.cancel();
            floorBuildTask = null;
        }
        floorPlanningStarted = false;
        pendingFloorBuild = null;
        session.floorBuildProgress.clear();
    }

    HallsSession.ExplorationBuild beginFloorBuild(int floor) {
        if (floorPlanningStarted) {
            return pendingFloorBuild;
        }
        session.elevator().captureElevatorChestContents();
        session.removeSessionEntities();
        session.currentFloor = floor;
        session.researchCrates().researchCrateDepositedThisFloor = false;
        planningFloor = floor;
        floorPlanningStarted = true;
        pendingFloorBuild = null;
        HallsFloorModifiers scannedModifiers = session.planner().scannedFloorModifiers.remove(floor);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                HallsSession.ExplorationBuild planned = session.planner().planExplorationBuild(floor, scannedModifiers);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (session.running && floorPlanningStarted && planningFloor == floor) {
                        pendingFloorBuild = planned;
                        HallsScenario.FloorDefinition definition = session.planner().adjustedDifficulty(session.floorDefinition(floor));
                        session.planner().debugModifierAdjustments(definition, planned.floorDefinition(), session.activeFloorModifiers, planned.levelType());
                        session.planner().revealFloorModifiers(session.activeFloorModifiers);
                    }
                });
            } catch (Throwable failure) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!session.running || !floorPlanningStarted || planningFloor != floor) {
                        return;
                    }
                    plugin.getLogger().log(java.util.logging.Level.SEVERE,
                            "Failed to plan Halls floor " + floor + ".", failure);
                    cancelFloorBuildTask();
                    session.transitioning = false;
                    session.elevator().openElevatorDoors();
                });
            }
        });
        return null;
    }

    boolean floorBuildPlanningStarted() {
        return floorPlanningStarted;
    }

    boolean floorBuildPlanReady() {
        return pendingFloorBuild != null;
    }

    HallsSession.ExplorationBuild takeFloorBuildPlan() {
        HallsSession.ExplorationBuild build = pendingFloorBuild;
        pendingFloorBuild = null;
        floorPlanningStarted = false;
        return build;
    }

    boolean floorBuildRunning() {
        return session.running;
    }

    int floorBuildClearRadius() {
        return session.activeClearRadius;
    }

    void buildFloorElevator() {
        session.elevator().buildElevator();
        session.elevator().ensureElevatorWaypoint();
        session.elevator().closeElevatorDoors();
    }

    void buildFloorRoom(HallsSession.ExplorationBuild build, HallsExplorationGenerator.Room room) {
        buildLayoutRoom(room.layout(), room.startX(), origin.y(), room.startZ(),
                room.openings(), build.levelType(), build.random());
    }

    void buildFloorCorridor(HallsSession.ExplorationBuild build, HallsExplorationGenerator.Cell cell) {
        buildGeneratedCorridorCell(build.plan(), build.levelType(), cell);
    }

    HallsSessionTrapRuntime.GeneratedTrapPlacement beginFloorTraps(HallsSession.ExplorationBuild build) {
        HallsSessionTrapRuntime.GeneratedTrapPlacement placement = session.trapRuntime.beginGeneratedTraps(
                build.plan(), build.random(), build.floorDefinition(),
                build.levelType(), session.activeFloorModifiers, Set.of());
        session.trapRuntime.pause();
        return placement;
    }

    HallsSessionSculkRuntime.PatchPlacement beginFloorSculk(HallsSession.ExplorationBuild build,
                                                         Set<HallsExplorationGenerator.Cell> reserved) {
        return session.sculkRuntime.beginPatches(build.plan(), build.floorDefinition(), build.random(), reserved);
    }

    void setFloorLiquids(Set<HallsExplorationGenerator.Cell> cells) {
        session.activeLiquidCells = Set.copyOf(cells);
    }

    List<HallsExplorationGenerator.Cell> floorRoomVegetationCells(HallsExplorationGenerator.Room room) {
        return openInteriorCells(room).stream()
                .map(cell -> new HallsExplorationGenerator.Cell(room.startX() + cell.x(), room.startZ() + cell.z()))
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }

    void finishFloorBuild(HallsSession.ExplorationBuild build) {
        session.elevator().restoreElevatorChestContents();
        session.elevator().closeElevatorDoors();
        session.floorStartedAtMillis = System.currentTimeMillis();
        session.elevator().teleportParticipantsToElevator("Floor " + build.floor(), explorationFloorSubtitle(build.levelType()));
        session.utilities().applyCompassModifier();
        session.elevator().openElevatorDoors();
        session.transitioning = false;
        session.trapRuntime.resume();
        startExplorationMonsters(build);
        world.playSound(new Location(world, origin.x() + 0.5, origin.y() + 1.0, origin.z() + 0.5),
                Sound.BLOCK_IRON_DOOR_OPEN, 0.9f, 0.8f);
        cancelFloorBuildTask();
    }

    private record RoomBounds(int minX, int maxX, int minZ, int maxZ) {
        private static RoomBounds of(RoomPlacement room) {
            return new RoomBounds(room.startX() - 1, room.startX() + room.layout().width(),
                    room.startZ() - 1, room.startZ() + room.layout().depth());
        }

        private RoomBounds inflate(int amount) {
            return new RoomBounds(minX - amount, maxX + amount, minZ - amount, maxZ + amount);
        }

        private boolean intersects(RoomBounds other) {
            return minX <= other.maxX && maxX >= other.minX && minZ <= other.maxZ && maxZ >= other.minZ;
        }

        private boolean contains(int x, int z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }
    }

    record RoomPlacement(HallsLayout layout, int startX, int startZ) {
        private int centerX() {
            return startX + layout.width() / 2;
        }

        private int centerZ() {
            return startZ + layout.depth() / 2;
        }

        private int northExitZ() {
            return startZ - 1;
        }

        private int southExitZ() {
            return startZ + layout.depth();
        }

        private int westExitX() {
            return startX - 1;
        }

        private int eastExitX() {
            return startX + layout.width();
        }
    }
}
