package krispasi.omGames.hallsofcarnage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The rooms in {@code level/<level type>/exploration_*.txt}.
 */
class HallsRoomsTest {
    private static final int ROOMS_PER_LEVEL_TYPE = 50;

    @ParameterizedTest
    @CsvSource({
            "backrooms, backrooms", "bunker, bunker", "deep_crypt, maze", "factory, open_halls", "frozen_halls, cave",
            "howling_corridors, normal", "infernal_chambers, large_corridors", "library, library", "sewer, sewer"
    })
    void roomsAreUsableAndFillAFloor(String levelType, String corridors) throws IOException {
        Map<String, HallsLayout> rooms = rooms(levelType);
        assertEquals(ROOMS_PER_LEVEL_TYPE, rooms.size());
        Map<List<String>, String> known = new HashMap<>();
        List<HallsLayout> layouts = new ArrayList<>();
        rooms.forEach((name, room) -> {
            assertOneOpenArea(name, room);
            HallsLayout turned = room;
            for (int turn = 0; turn < 4; turn++) {
                assertNotEquals("X".repeat(turned.width()), turned.rows().getFirst(), name + " has a filled edge");
                String same = known.put(turned.rows(), name);
                assertTrue(same == null || same.equals(name), name + " is the same room as " + same);
                layouts.add(turned);
                turned = turn(turned);
            }
        });

        HallsScenario.FloorDefinition floor = new HallsScenario.FloorDefinition(1, 1, "exploration", levelType, "1",
                45, 0, 0, 0, 0, 0, 0, 0, 0, 0, "", "");
        for (int seed = 0; seed < 3; seed++) {
            // The planner makes the floor larger as well when the rooms do not fit.
            HallsExplorationGenerator.Plan plan = null;
            for (int radius = 124; radius <= 188 && (plan == null || plan.rooms().size() < 45 || !plan.reachable()); radius += 32) {
                plan = HallsExplorationGenerator.generate(0, 0, radius, HallsElevator.ELEVATOR_OUTER_RADIUS,
                        HallsElevator.ELEVATOR_FRONT_FACE, layouts, floor, corridors, 1.0, new Random(seed));
            }
            assertEquals(45, plan.rooms().size(), levelType);
            assertTrue(plan.reachable(), levelType);
        }
    }

    @Test
    void roomFilesOnlyUseKnownCells() throws IOException {
        for (Path file : roomFiles(Path.of("src/main/resources/hallsOfCarnage/level"))) {
            assertNull(Files.readAllLines(file).stream()
                    .filter(row -> !row.strip().matches("[OX]*")).findFirst().orElse(null), file.toString());
        }
    }

    private static void assertOneOpenArea(String name, HallsLayout room) {
        Set<List<Integer>> open = new HashSet<>();
        for (int z = 0; z < room.depth(); z++) {
            assertEquals(room.width(), room.rows().get(z).length(), name + " row " + (z + 1));
            for (int x = 0; x < room.width(); x++) {
                if (room.at(x, z) == 'O') {
                    open.add(List.of(x, z));
                }
            }
        }
        List<Integer> start = open.iterator().next();
        Deque<List<Integer>> queue = new ArrayDeque<>(List.of(start));
        open.remove(start);
        while (!queue.isEmpty()) {
            List<Integer> cell = queue.remove();
            for (int[] step : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                List<Integer> next = List.of(cell.get(0) + step[0], cell.get(1) + step[1]);
                if (open.remove(next)) {
                    queue.add(next);
                }
            }
        }
        assertTrue(open.isEmpty(), name + " has closed off cells " + open);
    }

    private static HallsLayout turn(HallsLayout room) {
        List<String> rows = new ArrayList<>();
        for (int x = 0; x < room.width(); x++) {
            StringBuilder row = new StringBuilder();
            for (int z = room.depth() - 1; z >= 0; z--) {
                row.append(room.at(x, z));
            }
            rows.add(row.toString());
        }
        return new HallsLayout(rows, room.depth(), room.width());
    }

    private static Map<String, HallsLayout> rooms(String levelType) throws IOException {
        Map<String, HallsLayout> rooms = new HashMap<>();
        for (Path file : roomFiles(Path.of("src/main/resources/hallsOfCarnage/level", levelType))) {
            rooms.put(levelType + "/" + file.getFileName(), HallsLayoutLoader.load(file.toFile()));
        }
        return rooms;
    }

    private static List<Path> roomFiles(Path folder) throws IOException {
        try (Stream<Path> files = Files.walk(folder)) {
            return files.filter(file -> file.getFileName().toString().startsWith("exploration_")).toList();
        }
    }
}
