package krispasi.omGames.hallsofcarnage;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Material;

/**
 * One block of a model that is put together from block displays.
 *
 * <p>In a model, north (-z) is the front. X and z are the middle of the part, y is its bottom.
 */
public record HallsModelPart(Material material,
                             String blockData,
                             double offsetX,
                             double offsetY,
                             double offsetZ,
                             double scaleX,
                             double scaleY,
                             double scaleZ,
                             double rotationX,
                             double rotationY,
                             double rotationZ) {

    static HallsModelPart block(Material material, double scale) {
        return new HallsModelPart(material, "", 0.0, 0.0, 0.0, scale, scale, scale, 0.0, 0.0, 0.0);
    }

    static List<HallsModelPart> parseAll(List<Map<?, ?>> rows) {
        List<HallsModelPart> parts = new ArrayList<>();
        for (Map<?, ?> row : rows) {
            parts.add(parse(row));
        }
        return List.copyOf(parts);
    }

    static HallsModelPart parse(Map<?, ?> row) {
        double[] offset = vector(row.get("offset"), 0.0);
        double[] scale = vector(row.get("scale"), 1.0);
        double[] rotation = vector(row.get("rotation"), 0.0);
        Object blockData = row.get("block-data");
        return new HallsModelPart(material(row.get("material")), blockData == null ? "" : String.valueOf(blockData).trim(),
                offset[0], offset[1], offset[2], scale[0], scale[1], scale[2], rotation[0], rotation[1], rotation[2]);
    }

    private static double[] vector(Object value, double fallback) {
        double[] vector = {fallback, fallback, fallback};
        if (value instanceof List<?> list && list.size() >= 3) {
            for (int i = 0; i < 3; i++) {
                vector[i] = list.get(i) instanceof Number number ? number.doubleValue() : fallback;
            }
        }
        return vector;
    }

    private static Material material(Object name) {
        Material material = name == null ? null : Material.matchMaterial(String.valueOf(name).toUpperCase(Locale.ROOT));
        return material == null ? Material.BARREL : material;
    }
}
