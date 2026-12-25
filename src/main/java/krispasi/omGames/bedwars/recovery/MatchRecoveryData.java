package krispasi.omGames.bedwars.recovery;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import krispasi.omGames.bedwars.model.BlockPoint;

/**
 * The content of one match journal: what has to be put back when the match never ended properly.
 *
 * <p>Every line ends with {@link #LINE_END}. A crash can cut the last line short, and a shortened block name
 * can still be a valid one, so lines without the ending are ignored.</p>
 */
record MatchRecoveryData(String worldName, Map<BlockPoint, String> blocks, List<Sweep> sweeps,
                         Border border, Time time, Chunks chunks) {
    static final String LINE_END = " ;";

    /** Area an asteroid flew through. Its own material does not belong there. */
    record Sweep(String material, BlockPoint min, BlockPoint max) {
    }

    record Border(double size, double centerX, double centerZ, double damageAmount, double damageBuffer,
                  int warningDistance) {
    }

    record Time(long time, boolean advancing) {
    }

    record Chunks(int minX, int minZ, int maxX, int maxZ) {
    }

    static MatchRecoveryData parse(List<String> lines) {
        String worldName = null;
        Map<BlockPoint, String> blocks = new LinkedHashMap<>();
        List<Sweep> sweeps = new ArrayList<>();
        Border border = null;
        Time time = null;
        Chunks chunks = null;
        for (String line : lines) {
            if (!line.endsWith(LINE_END)) {
                continue;
            }
            String[] parts = line.substring(0, line.length() - LINE_END.length()).split(" ", 2);
            if (parts.length < 2) {
                continue;
            }
            String content = parts[1];
            try {
                // The first record of anything is the state from before the match.
                switch (parts[0]) {
                    case "world" -> worldName = worldName == null ? content : worldName;
                    case "block" -> {
                        String[] block = content.split(" ", 4);
                        blocks.putIfAbsent(point(block, 0), block[3]);
                    }
                    case "sweep" -> {
                        String[] sweep = content.split(" ");
                        sweeps.add(new Sweep(sweep[0], point(sweep, 1), point(sweep, 4)));
                    }
                    case "border" -> {
                        String[] values = content.split(" ");
                        Border parsed = new Border(Double.parseDouble(values[0]), Double.parseDouble(values[1]),
                                Double.parseDouble(values[2]), Double.parseDouble(values[3]),
                                Double.parseDouble(values[4]), Integer.parseInt(values[5]));
                        border = border == null ? parsed : border;
                    }
                    case "time" -> {
                        String[] values = content.split(" ");
                        Time parsed = new Time(Long.parseLong(values[0]), Boolean.parseBoolean(values[1]));
                        time = time == null ? parsed : time;
                    }
                    case "chunks" -> {
                        String[] values = content.split(" ");
                        chunks = new Chunks(Integer.parseInt(values[0]), Integer.parseInt(values[1]),
                                Integer.parseInt(values[2]), Integer.parseInt(values[3]));
                    }
                    default -> {
                        // Written by a newer plugin version.
                    }
                }
            } catch (NumberFormatException | ArrayIndexOutOfBoundsException ignored) {
                // One damaged line must not stop the rest of the map from being restored.
            }
        }
        return new MatchRecoveryData(worldName, blocks, sweeps, border, time, chunks);
    }

    private static BlockPoint point(String[] values, int start) {
        return new BlockPoint(Integer.parseInt(values[start]), Integer.parseInt(values[start + 1]),
                Integer.parseInt(values[start + 2]));
    }
}
