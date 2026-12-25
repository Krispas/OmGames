package krispasi.omGames.hallsofcarnage;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Vegetation, liquids and everything else that only makes a floor look alive.
 */
final class HallsFloorDecoration {
    private final HallsSession session;
    private final World world;
    private final HallsConfig.BlockPoint origin;
    private final Map<String, HallsVegetationType> vegetationTypes;
    final Set<UUID> vegetationDisplays = new HashSet<>();

    HallsFloorDecoration(HallsSession session) {
        this.session = session;
        this.world = session.world;
        this.origin = session.origin;
        this.vegetationTypes = session.vegetationTypes;
    }

    Set<HallsExplorationGenerator.Cell> renderExplorationVegetation(HallsSession.ExplorationBuild build,
                                                                            Set<HallsExplorationGenerator.Cell> reservedCells) {
        if (build == null || build.plan().rooms().isEmpty() || vegetationTypes.isEmpty()
                || build.levelType().vegetationChance() <= 0.0 || build.levelType().vegetation().isEmpty()) {
            return Set.of();
        }
        long started = System.nanoTime();
        Set<HallsExplorationGenerator.Cell> occupied = new HashSet<>();
        placeVegetationInCells(build, vegetationRoomCells(build), reservedCells, occupied, 1.0);
        placeVegetationInCells(build, vegetationCorridorCells(build), reservedCells, occupied, 0.5);
        session.planner().debugGeneration("vegetation", started, "displays " + occupied.size());
        return Set.copyOf(occupied);
    }

    Set<HallsExplorationGenerator.Cell> renderLayoutVegetation(HallsLayout layout,
                                                                       int startX,
                                                                       int y,
                                                                       int startZ,
                                                                       HallsLevelType levelType,
                                                                       Random random,
                                                                       Set<HallsExplorationGenerator.Cell> reservedCells,
                                                                       double chanceMultiplier) {
        if (layout == null || vegetationTypes.isEmpty()
                || levelType.vegetationChance() <= 0.0 || levelType.vegetation().isEmpty()) {
            return Set.of();
        }
        Set<HallsExplorationGenerator.Cell> occupied = new HashSet<>();
        List<HallsExplorationGenerator.Cell> cells = layoutVegetationCells(layout, startX, startZ);
        java.util.Collections.shuffle(cells, random);
        double chance = Math.max(0.0, Math.min(1.0, levelType.vegetationChance() * chanceMultiplier));
        for (HallsExplorationGenerator.Cell cell : cells) {
            if (random.nextDouble() >= chance) {
                continue;
            }
            if ((reservedCells != null && reservedCells.contains(cell)) || occupied.contains(cell)) {
                continue;
            }
            HallsVegetationType type = weightedVegetation(levelType, random);
            if (type == null) {
                continue;
            }
            spawnVegetationDisplay(cell.x(), y, cell.z(), type, random);
            occupied.add(cell);
        }
        return Set.copyOf(occupied);
    }

    Set<HallsExplorationGenerator.Cell> renderLayoutVegetation(HallsCampLayout layout,
                                                                       int startX,
                                                                       int y,
                                                                       int startZ,
                                                                       HallsLevelType levelType,
                                                                       Random random,
                                                                       Set<HallsExplorationGenerator.Cell> reservedCells,
                                                                       double chanceMultiplier) {
        if (layout == null || vegetationTypes.isEmpty()
                || levelType.vegetationChance() <= 0.0 || levelType.vegetation().isEmpty()) {
            return Set.of();
        }
        Set<HallsExplorationGenerator.Cell> occupied = new HashSet<>();
        List<HallsExplorationGenerator.Cell> cells = campLayoutVegetationCells(layout, startX, startZ);
        java.util.Collections.shuffle(cells, random);
        double chance = Math.max(0.0, Math.min(1.0, levelType.vegetationChance() * chanceMultiplier));
        for (HallsExplorationGenerator.Cell cell : cells) {
            if (random.nextDouble() >= chance) {
                continue;
            }
            if ((reservedCells != null && reservedCells.contains(cell)) || occupied.contains(cell)) {
                continue;
            }
            HallsVegetationType type = weightedVegetation(levelType, random);
            if (type == null) {
                continue;
            }
            spawnVegetationDisplay(cell.x(), y, cell.z(), type, random);
            occupied.add(cell);
        }
        return Set.copyOf(occupied);
    }

    private List<HallsExplorationGenerator.Cell> layoutVegetationCells(HallsLayout layout, int startX, int startZ) {
        List<HallsExplorationGenerator.Cell> cells = new ArrayList<>();
        for (int z = 1; z < layout.depth() - 1; z++) {
            for (int x = 1; x < layout.width() - 1; x++) {
                if (layout.at(x, z) == 'O') {
                    cells.add(new HallsExplorationGenerator.Cell(startX + x, startZ + z));
                }
            }
        }
        return cells;
    }

    List<HallsExplorationGenerator.Cell> campLayoutVegetationCells(HallsCampLayout layout, int startX, int startZ) {
        List<HallsExplorationGenerator.Cell> cells = new ArrayList<>();
        for (int z = 1; z < layout.depth() - 1; z++) {
            for (int x = 1; x < layout.width() - 1; x++) {
                if (layout.openAt(x, z)) {
                    cells.add(new HallsExplorationGenerator.Cell(startX + x, startZ + z));
                }
            }
        }
        return cells;
    }

    Set<HallsExplorationGenerator.Cell> campVegetationReservedCells(HallsCampLayout layout, int startX, int startZ) {
        Set<HallsExplorationGenerator.Cell> reserved = new HashSet<>();
        for (HallsCampLayout.BuildSpot spot : layout.buildSpots()) {
            for (int z = spot.minZ(); z <= spot.maxZ(); z++) {
                for (int x = spot.minX(); x <= spot.maxX(); x++) {
                    reserved.add(new HallsExplorationGenerator.Cell(startX + x, startZ + z));
                }
            }
        }
        for (HallsCampLayout.DoorCell door : layout.doors()) {
            reserved.add(new HallsExplorationGenerator.Cell(startX + door.x(), startZ + door.z()));
        }
        HallsCampLayout.Cell link = layout.elevatorLink();
        if (link != null) {
            reserved.add(new HallsExplorationGenerator.Cell(startX + link.x(), startZ + link.z()));
        }
        return Set.copyOf(reserved);
    }

    Set<HallsExplorationGenerator.Cell> renderExplorationLiquids(HallsSession.ExplorationBuild build,
                                                                         Set<HallsExplorationGenerator.Cell> reservedCells) {
        if (build == null || build.plan().rooms().isEmpty() || !build.levelType().liquid().enabled()) {
            return Set.of();
        }
        long started = System.nanoTime();
        Set<HallsExplorationGenerator.Cell> liquidCells = new HashSet<>(build.plan().liquidCells());
        for (HallsExplorationGenerator.Room room : build.plan().rooms()) {
            liquidCells.addAll(roomLiquidCells(build, room, reservedCells));
        }
        for (HallsExplorationGenerator.Cell cell : liquidCells) {
            renderLiquidCell(cell, build.levelType(), liquidCells);
        }
        session.planner().debugGeneration("liquids", started, "cells " + liquidCells.size());
        return Set.copyOf(liquidCells);
    }

    Set<HallsExplorationGenerator.Cell> roomLiquidCells(HallsSession.ExplorationBuild build,
                                                                HallsExplorationGenerator.Room room,
                                                                Set<HallsExplorationGenerator.Cell> reservedCells) {
        List<HallsExplorationGenerator.Cell> candidates = roomLiquidCandidateCells(room).stream()
                .map(cell -> new HallsExplorationGenerator.Cell(room.startX() + cell.x(), room.startZ() + cell.z()))
                .filter(cell -> canPlaceRoomLiquid(cell, build.plan(), reservedCells))
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        if (candidates.isEmpty()) {
            return Set.of();
        }
        double coverage = Math.max(build.levelType().liquid().roomCoverage(), isSewer(build.levelType()) ? 0.45 : 0.0);
        int target = Math.max(1, (int) Math.round(candidates.size() * coverage));
        HallsExplorationGenerator.Cell start = candidates.get(build.random().nextInt(candidates.size()));
        Set<HallsExplorationGenerator.Cell> candidateSet = new HashSet<>(candidates);
        Set<HallsExplorationGenerator.Cell> result = new HashSet<>();
        java.util.ArrayDeque<HallsExplorationGenerator.Cell> queue = new java.util.ArrayDeque<>();
        while (result.size() < target && result.size() < candidateSet.size()) {
            HallsExplorationGenerator.Cell seed = result.isEmpty()
                    ? start
                    : candidates.stream()
                    .filter(cell -> !result.contains(cell))
                    .skip(build.random().nextInt(Math.max(1, candidateSet.size() - result.size())))
                    .findFirst()
                    .orElse(null);
            if (seed == null) {
                break;
            }
            queue.add(seed);
            result.add(seed);
            while (!queue.isEmpty() && result.size() < target) {
                HallsExplorationGenerator.Cell current = queue.remove();
                List<HallsExplorationGenerator.Cell> nextCells = new ArrayList<>();
                for (BlockFace face : List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)) {
                    HallsExplorationGenerator.Cell next = new HallsExplorationGenerator.Cell(
                            current.x() + face.getModX(),
                            current.z() + face.getModZ());
                    if (candidateSet.contains(next) && !result.contains(next)) {
                        nextCells.add(next);
                    }
                }
                java.util.Collections.shuffle(nextCells, build.random());
                for (HallsExplorationGenerator.Cell next : nextCells) {
                    result.add(next);
                    queue.add(next);
                    if (result.size() >= target) {
                        break;
                    }
                }
            }
        }
        return result;
    }

    private boolean canPlaceRoomLiquid(HallsExplorationGenerator.Cell cell,
                                       HallsExplorationGenerator.Plan plan,
                                       Set<HallsExplorationGenerator.Cell> reservedCells) {
        if (plan.corridorCells().contains(cell)
                || (reservedCells != null && reservedCells.contains(cell))) {
            return false;
        }
        for (BlockFace face : List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)) {
            HallsExplorationGenerator.Cell side = new HallsExplorationGenerator.Cell(
                    cell.x() + face.getModX(),
                    cell.z() + face.getModZ());
            if (reservedCells != null && reservedCells.contains(side)) {
                return false;
            }
        }
        return true;
    }

    private boolean isSewer(HallsLevelType levelType) {
        return levelType != null && levelType.id().equals("sewer");
    }

    private List<HallsSession.Cell> roomLiquidCandidateCells(HallsExplorationGenerator.Room room) {
        List<HallsSession.Cell> cells = new ArrayList<>();
        for (int z = 0; z < room.layout().depth(); z++) {
            for (int x = 0; x < room.layout().width(); x++) {
                if (room.layout().at(x, z) == 'O') {
                    cells.add(new HallsSession.Cell(x, z));
                }
            }
        }
        return cells;
    }

    void renderLiquidCell(HallsExplorationGenerator.Cell cell,
                                  HallsLevelType levelType,
                                  Set<HallsExplorationGenerator.Cell> liquidCells) {
        Material liquid = levelType.liquid().material();
        session.blocks().setBlock(cell.x(), origin.y() - 1, cell.z(), liquid);
        session.blocks().setBlock(cell.x(), origin.y() - 2, cell.z(), liquid);
        session.blocks().setBlock(cell.x(), origin.y() - 3, cell.z(), session.builder().wallMaterial(levelType, cell.x(), origin.y() - 3, cell.z(), false, 0xA710));
        for (BlockFace face : List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)) {
            HallsExplorationGenerator.Cell side = new HallsExplorationGenerator.Cell(
                    cell.x() + face.getModX(),
                    cell.z() + face.getModZ());
            if (liquidCells.contains(side)) {
                continue;
            }
            session.blocks().setBlock(side.x(), origin.y() - 2, side.z(),
                    session.builder().wallMaterial(levelType, side.x(), origin.y() - 2, side.z(), false, 0xA710));
            session.blocks().setBlock(side.x(), origin.y() - 3, side.z(),
                    session.builder().wallMaterial(levelType, side.x(), origin.y() - 3, side.z(), false, 0xA710));
        }
    }

    void placeVegetationInCells(HallsSession.ExplorationBuild build,
                                        List<HallsExplorationGenerator.Cell> cells,
                                        Set<HallsExplorationGenerator.Cell> reservedCells,
                                        Set<HallsExplorationGenerator.Cell> occupied,
                                        double chanceMultiplier) {
        if (cells.isEmpty() || vegetationTypes.isEmpty() || build.levelType().vegetation().isEmpty()) {
            return;
        }
        java.util.Collections.shuffle(cells, build.random());
        double chance = Math.max(0.0, Math.min(1.0, build.levelType().vegetationChance() * chanceMultiplier));
        for (HallsExplorationGenerator.Cell absolute : cells) {
            if (build.random().nextDouble() >= chance) {
                continue;
            }
            if ((reservedCells != null && reservedCells.contains(absolute)) || occupied.contains(absolute)) {
                continue;
            }
            HallsVegetationType type = weightedVegetation(build.levelType(), build.random());
            if (type == null) {
                continue;
            }
            spawnVegetationDisplay(absolute.x(), origin.y(), absolute.z(), type, build.random());
            occupied.add(absolute);
        }
    }

    private List<HallsExplorationGenerator.Cell> vegetationRoomCells(HallsSession.ExplorationBuild build) {
        List<HallsExplorationGenerator.Cell> cells = new ArrayList<>();
        for (HallsExplorationGenerator.Room room : build.plan().rooms()) {
            for (HallsSession.Cell cell : session.builder().openInteriorCells(room)) {
                cells.add(new HallsExplorationGenerator.Cell(room.startX() + cell.x(), room.startZ() + cell.z()));
            }
        }
        return cells;
    }

    List<HallsExplorationGenerator.Cell> vegetationCorridorCells(HallsSession.ExplorationBuild build) {
        return build.plan().corridorCells().stream()
                .filter(cell -> Math.abs(cell.x() - origin.x()) + Math.abs(cell.z() - origin.z()) > 12)
                .filter(cell -> !session.builder().isInsideGeneratedRoomShell(cell, build.plan().rooms()))
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }

    Set<HallsExplorationGenerator.Cell> withReserved(Set<HallsExplorationGenerator.Cell> first,
                                                             Set<HallsExplorationGenerator.Cell> second) {
        if ((first == null || first.isEmpty()) && (second == null || second.isEmpty())) {
            return Set.of();
        }
        Set<HallsExplorationGenerator.Cell> result = new HashSet<>();
        if (first != null) {
            result.addAll(first);
        }
        if (second != null) {
            result.addAll(second);
        }
        return Set.copyOf(result);
    }

    private HallsVegetationType weightedVegetation(HallsLevelType levelType, Random random) {
        int totalWeight = levelType.vegetation().stream()
                .filter(entry -> entry.weight() > 0 && vegetationTypes.containsKey(entry.id()))
                .mapToInt(HallsLevelType.VegetationEntry::weight)
                .sum();
        if (totalWeight <= 0) {
            return null;
        }
        int roll = random.nextInt(totalWeight);
        for (HallsLevelType.VegetationEntry entry : levelType.vegetation()) {
            HallsVegetationType type = vegetationTypes.get(entry.id());
            if (type == null || entry.weight() <= 0) {
                continue;
            }
            roll -= entry.weight();
            if (roll < 0) {
                return type;
            }
        }
        return null;
    }

    private void spawnVegetationDisplay(int x, int y, int z, HallsVegetationType type, Random random) {
        Location displayLocation = new Location(world, x, y + type.offsetY(), z);
        BlockDisplay display = world.spawn(displayLocation, BlockDisplay.class, entity -> {
            entity.setBlock(session.drops().displayBlockData(type.material(), type.blockData()));
            entity.setTransformation(vegetationTransformation(type, random));
            entity.setPersistent(false);
            entity.addScoreboardTag("omgames_hoc_vegetation");
        });
        vegetationDisplays.add(display.getUniqueId());
    }

    private Transformation vegetationTransformation(HallsVegetationType type, Random random) {
        float scale = session.drops().randomDisplayScale(type.scale());
        float yaw = type.randomYaw() ? (float) (random.nextDouble() * Math.PI * 2.0) : 0.0f;
        Vector3f pivot = new Vector3f(0.5f, 0.0f, 0.5f);
        Vector3f transformedPivot = new Vector3f(pivot).mul(scale).rotate(new Quaternionf().rotateY(yaw));
        return new Transformation(
                new Vector3f(pivot).sub(transformedPivot),
                new Quaternionf().rotateY(yaw),
                new Vector3f(scale, scale, scale),
                new Quaternionf());
    }
}
