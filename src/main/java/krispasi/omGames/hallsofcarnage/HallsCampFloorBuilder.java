package krispasi.omGames.hallsofcarnage;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;

public final class HallsCampFloorBuilder {
    public interface BlockPlacer {
        void setBlock(int x, int y, int z, Material material, BlockFace facing);

        default void setBlock(int x, int y, int z, Material material) {
            setBlock(x, y, z, material, null);
        }

        default Material wallMaterial(HallsLevelType levelType, int x, int y, int z, boolean pillar) {
            Random random = new Random((((long) x) * 341873128712L)
                    ^ (((long) y) * 42317861L)
                    ^ (((long) z) * 132897987541L)
                    ^ 0xCA4F);
            return (pillar ? levelType.pillarPalette(random) : levelType.wallPalette(random)).material(random);
        }
    }

    private static final int ROOM_HEIGHT = 5;
    private static final int LIGHT_SPACING = 4;
    private static final int LIGHT_REACH = 4;

    private final BlockPlacer blockPlacer;
    private final HallsCampRuntime campRuntime;

    public HallsCampFloorBuilder(BlockPlacer blockPlacer,
                                 HallsCampRuntime campRuntime) {
        this.blockPlacer = blockPlacer;
        this.campRuntime = campRuntime;
    }

    public static HallsCampLayout load(File dataFolder, HallsScenario.FloorDefinition floorDefinition) throws IOException {
        String layoutPath = floorDefinition.layout().isBlank() ? "camps/camp_1.txt" : floorDefinition.layout();
        if (layoutPath.startsWith("level/")) {
            layoutPath = layoutPath.substring("level/".length());
        }
        return HallsCampLayoutLoader.load(new File(dataFolder, "level/" + layoutPath));
    }

    public static HallsCampLayout load(File dataFolder, HallsScenario scenario) throws IOException {
        String layoutPath = scenario == null || scenario.camp().layout().isBlank()
                ? "camps/camp_1.txt"
                : scenario.camp().layout();
        if (layoutPath.startsWith("level/")) {
            layoutPath = layoutPath.substring("level/".length());
        }
        return HallsCampLayoutLoader.load(new File(dataFolder, "level/" + layoutPath));
    }

    void addSteps(HallsBuildSteps steps,
                  HallsCampLayout layout,
                  int roomStartX,
                  int y,
                  int roomStartZ,
                  HallsLevelType levelType,
                  int openingX,
                  BlockFace openingFace) {
        for (int z = -1; z <= layout.depth(); z++) {
            int row = z;
            steps.add("Rooms", () -> buildRow(layout, row, roomStartX, y, roomStartZ, levelType, openingX, openingFace));
        }
        steps.add("Rooms", () -> placeLights(layout, roomStartX, y, roomStartZ, levelType));
        steps.add("Camp Plots", () -> layPlotFloors(layout, roomStartX, y, roomStartZ));
        for (HallsCampLayout.BuildSpot spot : layout.buildSpots()) {
            steps.add("Camp Plots", () -> campRuntime.addPlot(
                    roomStartX + spot.centerX(), y, roomStartZ + spot.centerZ(), spot));
        }
        for (HallsCampLayout.DoorCell door : layout.doors()) {
            steps.add("Camp Doors", () -> placeDoor(layout, door, roomStartX, y, roomStartZ, levelType));
        }
    }

    private void buildRow(HallsCampLayout layout,
                          int z,
                          int startX,
                          int y,
                          int startZ,
                          HallsLevelType levelType,
                          int openingX,
                          BlockFace openingFace) {
        for (int x = -1; x <= layout.width(); x++) {
            boolean border = x < 0 || z < 0 || x >= layout.width() || z >= layout.depth();
            boolean opening = border && x >= 0 && x < layout.width()
                    && Math.abs(x - openingX) <= 1
                    && ((openingFace == BlockFace.NORTH && z == -1)
                    || (openingFace == BlockFace.SOUTH && z == layout.depth()));
            boolean wall = !opening && (border || layout.at(x, z) == 'X');
            int blockX = startX + x;
            int blockZ = startZ + z;
            boolean pillar = pillarColumn(layout, x, z, border);
            Material wallMaterial = blockPlacer.wallMaterial(levelType, blockX, y, blockZ, pillar);
            blockPlacer.setBlock(blockX, y - 1, blockZ, wall ? wallMaterial : levelType.floor());
            blockPlacer.setBlock(blockX, y + ROOM_HEIGHT, blockZ, levelType.ceiling());
            for (int dy = 0; dy < ROOM_HEIGHT; dy++) {
                boolean openingHeader = opening && dy >= 3;
                blockPlacer.setBlock(blockX, y + dy, blockZ, wall || openingHeader
                        ? blockPlacer.wallMaterial(levelType, blockX, y + dy, blockZ, pillar)
                        : Material.AIR);
            }
        }
    }

    private boolean pillarColumn(HallsCampLayout layout, int x, int z, boolean border) {
        if (border) {
            return (x < 0 || x >= layout.width()) && (z < 0 || z >= layout.depth());
        }
        if (layout.at(x, z) != 'X') {
            return false;
        }
        boolean northOpen = layout.openAt(x, z - 1);
        boolean southOpen = layout.openAt(x, z + 1);
        boolean eastOpen = layout.openAt(x + 1, z);
        boolean westOpen = layout.openAt(x - 1, z);
        return (northOpen || southOpen) && (eastOpen || westOpen);
    }

    /**
     * Lights in even rows, the same distance from opposite walls of a room. Corridors and corners that the rows miss
     * get lights of their own, so that no spot is more than a few blocks away from one.
     */
    private void placeLights(HallsCampLayout layout, int startX, int y, int startZ, HallsLevelType levelType) {
        for (List<Cell> room : campRooms(layout)) {
            for (Cell cell : lightCells(room)) {
                blockPlacer.setBlock(startX + cell.x(), y + ROOM_HEIGHT, startZ + cell.z(), levelType.light());
            }
        }
    }

    private static Set<Cell> lightCells(List<Cell> room) {
        Set<Cell> cells = new HashSet<>(room);
        int minX = room.stream().mapToInt(Cell::x).min().orElse(0);
        int maxX = room.stream().mapToInt(Cell::x).max().orElse(0);
        int minZ = room.stream().mapToInt(Cell::z).min().orElse(0);
        int maxZ = room.stream().mapToInt(Cell::z).max().orElse(0);
        Set<Cell> lit = new LinkedHashSet<>();
        for (int x : lightRow(minX, maxX)) {
            for (int z : lightRow(minZ, maxZ)) {
                Cell cell = new Cell(x, z);
                if (cells.contains(cell)) {
                    lit.add(cell);
                }
            }
        }
        for (Cell cell : room) {
            if (lit.stream().noneMatch(light -> Math.abs(light.x() - cell.x()) + Math.abs(light.z() - cell.z()) <= LIGHT_REACH)) {
                lit.add(cell);
            }
        }
        return lit;
    }

    /** Mirrored positions between two walls, about {@link #LIGHT_SPACING} blocks apart. */
    static int[] lightRow(int min, int max) {
        int length = max - min + 1;
        int count = Math.max(1, Math.round(length / (float) LIGHT_SPACING));
        int[] row = new int[count];
        for (int i = 0; i < count; i++) {
            boolean firstHalf = i < (count + 1) / 2;
            int offset = length * (2 * (firstHalf ? i : count - 1 - i) + 1) / (2 * count);
            row[i] = firstHalf ? min + offset : max - offset;
        }
        return row;
    }

    private List<List<Cell>> campRooms(HallsCampLayout layout) {
        List<List<Cell>> rooms = new ArrayList<>();
        Set<Cell> visited = new HashSet<>();
        for (int z = 0; z < layout.depth(); z++) {
            for (int x = 0; x < layout.width(); x++) {
                Cell start = new Cell(x, z);
                if (visited.contains(start) || !isCampRoomCell(layout, x, z)) {
                    continue;
                }
                List<Cell> room = new ArrayList<>();
                ArrayDeque<Cell> queue = new ArrayDeque<>();
                queue.add(start);
                visited.add(start);
                while (!queue.isEmpty()) {
                    Cell cell = queue.remove();
                    room.add(cell);
                    for (BlockFace face : List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)) {
                        Cell next = new Cell(cell.x() + face.getModX(), cell.z() + face.getModZ());
                        if (visited.contains(next) || !isCampRoomCell(layout, next.x(), next.z())) {
                            continue;
                        }
                        visited.add(next);
                        queue.add(next);
                    }
                }
                rooms.add(room);
            }
        }
        return rooms;
    }

    private boolean isCampRoomCell(HallsCampLayout layout, int x, int z) {
        char cell = layout.at(x, z);
        return cell != 'X' && cell != 'D';
    }

    private record Cell(int x, int z) {
    }

    private void layPlotFloors(HallsCampLayout layout, int roomStartX, int y, int roomStartZ) {
        for (int z = 0; z < layout.depth(); z++) {
            for (int x = 0; x < layout.width(); x++) {
                char cell = layout.at(x, z);
                if (cell == 'C' || cell == 'N' || cell == 'S' || cell == 'E' || cell == 'W') {
                    blockPlacer.setBlock(roomStartX + x, y - 1, roomStartZ + z, Material.OAK_PLANKS);
                }
            }
        }
    }

    private void placeDoor(HallsCampLayout layout,
                           HallsCampLayout.DoorCell door,
                           int roomStartX,
                           int y,
                           int roomStartZ,
                           HallsLevelType levelType) {
        int worldX = roomStartX + door.x();
        int worldZ = roomStartZ + door.z();
        blockPlacer.setBlock(worldX, y - 1, worldZ, levelType.floor());
        blockPlacer.setBlock(worldX, y + ROOM_HEIGHT, worldZ, levelType.ceiling());
        BlockFace barFacing = doorBarFacing(layout, door);
        for (int dy = 0; dy < ROOM_HEIGHT; dy++) {
            if (dy < 3) {
                blockPlacer.setBlock(worldX, y + dy, worldZ, Material.IRON_BARS, barFacing);
            } else {
                blockPlacer.setBlock(worldX, y + dy, worldZ,
                        blockPlacer.wallMaterial(levelType, worldX, y + dy, worldZ, false));
            }
        }
        campRuntime.addDoor(worldX, y, worldZ, door);
    }

    private BlockFace doorBarFacing(HallsCampLayout layout, HallsCampLayout.DoorCell door) {
        boolean northOpen = layout.openAt(door.x(), door.z() - 1);
        boolean southOpen = layout.openAt(door.x(), door.z() + 1);
        boolean eastOpen = layout.openAt(door.x() + 1, door.z());
        boolean westOpen = layout.openAt(door.x() - 1, door.z());
        if ((northOpen || southOpen) && !(eastOpen || westOpen)) {
            return BlockFace.EAST;
        }
        if ((eastOpen || westOpen) && !(northOpen || southOpen)) {
            return BlockFace.NORTH;
        }
        return BlockFace.EAST;
    }
}
