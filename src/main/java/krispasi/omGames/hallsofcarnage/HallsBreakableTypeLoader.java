package krispasi.omGames.hallsofcarnage;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public final class HallsBreakableTypeLoader {
    private HallsBreakableTypeLoader() {
    }

    public static Map<String, HallsBreakableType> loadBreakableTypes(JavaPlugin plugin, File folder) {
        if (folder == null || !folder.isDirectory()) {
            return fallbackTypes();
        }
        Map<String, HallsBreakableType> types = new LinkedHashMap<>();
        loadFolder(plugin, folder, "", types);
        File[] levelTypeFolders = folder.listFiles(File::isDirectory);
        if (levelTypeFolders != null) {
            for (File levelTypeFolder : java.util.Arrays.stream(levelTypeFolders).sorted(Comparator.comparing(File::getName)).toList()) {
                loadFolder(plugin, levelTypeFolder, normalizeId(levelTypeFolder.getName()), types);
            }
        }
        return types.isEmpty() ? fallbackTypes() : Map.copyOf(types);
    }

    private static void loadFolder(JavaPlugin plugin, File folder, String levelType, Map<String, HallsBreakableType> types) {
        File[] files = folder.listFiles((dir, name) -> name.endsWith(".txt")
                || name.endsWith(".yml")
                || name.endsWith(".yaml"));
        if (files == null) {
            return;
        }
        for (File file : java.util.Arrays.stream(files).sorted(Comparator.comparing(File::getName)).toList()) {
            try {
                HallsBreakableType type = loadType(file, levelType);
                HallsBreakableType same = types.putIfAbsent(type.id(), type);
                if (same != null) {
                    throw new IllegalArgumentException("there is already a breakable with the id " + type.id());
                }
            } catch (IllegalArgumentException ex) {
                if (plugin != null) {
                    plugin.getLogger().warning("Failed to load Halls breakable " + file + ": " + ex.getMessage());
                }
            }
        }
    }

    private static HallsBreakableType loadType(File file, String levelType) {
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        String id = normalizeId(yaml.getString("id", stripExtension(file.getName())));
        String rarity = normalizeId(yaml.getString("rarity", "common"));
        String breakMessage = yaml.getString("break-message", "You broke " + id + ".");
        float hitboxHeight = (float) yaml.getDouble("hitbox-height", 1.0);
        Material particleMaterial = material(yaml.getString("particle-material"), Material.BARREL);
        List<String> scrapDrops = parseScrapDrops(yaml);
        List<HallsModelPart> parts = HallsModelPart.parseAll(yaml.getMapList("parts"));
        if (parts.isEmpty()) {
            throw new IllegalArgumentException("parts must not be empty");
        }
        return new HallsBreakableType(id, levelType, rarity, breakMessage, hitboxHeight, particleMaterial,
                normalizeId(yaml.getString("sound", "wood")), scrapDrops, parts,
                parseLoot(yaml.getMapList("loot")));
    }

    private static List<String> parseScrapDrops(YamlConfiguration yaml) {
        List<String> values = yaml.getStringList("scrap-drops").stream()
                .map(HallsBreakableTypeLoader::normalizeId)
                .filter(value -> !value.isBlank())
                .toList();
        if (values.isEmpty()) {
            values = List.of("wood_scrap", "iron_scrap");
        }
        return values.stream().limit(2).toList();
    }

    static List<HallsBreakableType.LootEntry> parseLoot(List<Map<?, ?>> rows) {
        List<HallsBreakableType.LootEntry> loot = new ArrayList<>();
        for (Map<?, ?> map : rows) {
            String item = normalizeId(String.valueOf(map.get("item")));
            int weight = intValue(map.get("weight"), 1);
            Object rawAmount = map.containsKey("amount") ? map.get("amount") : 1;
            int[] amount = amountRange(rawAmount);
            loot.add(new HallsBreakableType.LootEntry(item, weight, amount[0], amount[1]));
        }
        return loot;
    }

    private static int[] amountRange(Object value) {
        if (value instanceof Number number) {
            int amount = Math.max(1, number.intValue());
            return new int[]{amount, amount};
        }
        String raw = String.valueOf(value).trim();
        String[] parts = raw.split("-", 2);
        int min = parseInt(parts[0], 1);
        int max = parts.length > 1 ? parseInt(parts[1], min) : min;
        return new int[]{Math.max(1, min), Math.max(Math.max(1, min), max)};
    }

    private static Material material(String name, Material fallback) {
        if (name == null || name.equals("null")) {
            return fallback;
        }
        Material material = Material.matchMaterial(name.toUpperCase(Locale.ROOT));
        return material == null ? fallback : material;
    }

    private static int intValue(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        return parseInt(String.valueOf(value), fallback);
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static String normalizeId(String id) {
        if (id == null) {
            return "";
        }
        return id.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? name : name.substring(0, dot);
    }

    private static Map<String, HallsBreakableType> fallbackTypes() {
        Map<String, HallsBreakableType> types = new LinkedHashMap<>();
        addFallback(types, "barrel", "You broke open a dusty barrel.", 1.0f, Material.BARREL,
                List.of(HallsModelPart.block(Material.BARREL, 0.9)),
                List.of("wood_scrap", "iron_scrap"), List.of());
        addFallback(types, "chair", "You kicked apart a wooden chair.", 1.0f, Material.OAK_STAIRS,
                List.of(HallsModelPart.block(Material.OAK_STAIRS, 0.9)),
                List.of("wood_scrap", "iron_scrap"), List.of());
        return Map.copyOf(types);
    }

    private static void addFallback(Map<String, HallsBreakableType> types,
                                    String id,
                                    String breakMessage,
                                    float hitboxHeight,
                                    Material particleMaterial,
                                    List<HallsModelPart> parts,
                                    List<String> scrapDrops,
                                    List<HallsBreakableType.LootEntry> loot) {
        types.put(id, new HallsBreakableType(id, "", "common", breakMessage, hitboxHeight, particleMaterial, "wood",
                scrapDrops, parts, loot));
    }
}
