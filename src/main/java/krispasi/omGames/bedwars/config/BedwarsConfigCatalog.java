package krispasi.omGames.bedwars.config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import krispasi.omGames.bedwars.config.BedwarsConfigField.Type;
import krispasi.omGames.bedwars.shop.ShopItemLimitScope;
import org.bukkit.FireworkEffect;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Knows what the config menu lists and which settings each entry has.
 */
final class BedwarsConfigCatalog {
    static final String CATEGORIES = "shop.categories";
    static final String ITEMS = "shop.items";
    static final String CUSTOM_ITEMS = "custom-items";
    // The menus and the Java code behind an item rely on these, so changing them would only break it.
    private static final Set<String> STRUCTURAL_KEYS = Set.of("type", "behavior", "upgrade", "custom-item", "size");

    private BedwarsConfigCatalog() {
    }

    static List<BedwarsConfigEntry> entries(BedwarsConfigFile file, BedwarsConfigEntry.Kind kind,
                                            YamlConfiguration config) {
        List<BedwarsConfigEntry> entries = new ArrayList<>();
        if ((file == BedwarsConfigFile.MATCH) != (kind == BedwarsConfigEntry.Kind.MATCH_SETTINGS)) {
            return entries;
        }
        String root = switch (kind) {
            case SHOP_ITEM -> ITEMS;
            case CATEGORY -> CATEGORIES;
            case CUSTOM_ITEM -> CUSTOM_ITEMS;
            case MATCH_SETTINGS -> "";
        };
        collect(entries, file, kind, root.isEmpty() ? config : config.getConfigurationSection(root), root);
        return entries;
    }

    private static void collect(List<BedwarsConfigEntry> entries, BedwarsConfigFile file, BedwarsConfigEntry.Kind kind,
                                ConfigurationSection parent, String parentPath) {
        if (parent == null) {
            return;
        }
        for (String key : parent.getKeys(false)) {
            ConfigurationSection section = parent.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            String path = parentPath.isEmpty() ? key : parentPath + "." + key;
            if (kind == BedwarsConfigEntry.Kind.SHOP_ITEM && !section.isSet("material")) {
                // Rotating items are grouped by category.
                collect(entries, file, kind, section, path);
                continue;
            }
            entries.add(new BedwarsConfigEntry(file, path, key, kind));
        }
    }

    static List<BedwarsConfigField> fields(BedwarsConfigEntry entry, YamlConfiguration config) {
        Map<String, BedwarsConfigField> fields = new LinkedHashMap<>();
        for (BedwarsConfigField field : knownFields(entry)) {
            fields.put(field.label(), field);
        }
        ConfigurationSection section = config.getConfigurationSection(entry.path());
        if (section != null) {
            section.getKeys(true).stream()
                    .filter(label -> !section.isConfigurationSection(label))
                    .filter(label -> !fields.containsKey(label) && !STRUCTURAL_KEYS.contains(label))
                    .sorted(Comparator.naturalOrder())
                    .forEach(label -> fields.put(label, fieldFor(entry, label, section.get(label))));
        }
        return List.copyOf(fields.values());
    }

    private static List<BedwarsConfigField> knownFields(BedwarsConfigEntry entry) {
        List<BedwarsConfigField> fields = new ArrayList<>();
        switch (entry.kind()) {
            case CATEGORY -> {
                add(fields, entry, "title", Type.TEXT);
                add(fields, entry, "icon", Type.MATERIAL);
            }
            case SHOP_ITEM -> {
                add(fields, entry, "material", Type.MATERIAL);
                add(fields, entry, "amount", Type.INTEGER, 1, 64);
                add(fields, entry, "cost.material", Type.MATERIAL);
                add(fields, entry, "cost.amount", Type.INTEGER, 0, 2304);
                add(fields, entry, "display-name", Type.TEXT);
                add(fields, entry, "lore", Type.LINES);
                fields.add(BedwarsConfigField.choice(entry.path() + ".limit.scope", "limit.scope",
                        Arrays.stream(ShopItemLimitScope.values()).map(Enum::name).toList()));
                add(fields, entry, "limit.amount", Type.INTEGER, 0, 10000);
                add(fields, entry, "max-carry-amount", Type.INTEGER, 0, 2304);
                add(fields, entry, "tier", Type.INTEGER, 0, 100);
                add(fields, entry, "team-color", Type.TOGGLE);
                add(fields, entry, "knockback-bonus", Type.DECIMAL, 0, 100);
                add(fields, entry, "disable-after-sudden-death", Type.TOGGLE);
            }
            case CUSTOM_ITEM -> {
                add(fields, entry, "material", Type.MATERIAL);
                add(fields, entry, "damage", Type.DECIMAL);
                add(fields, entry, "knockback", Type.DECIMAL, 0, 100);
                add(fields, entry, "velocity", Type.DECIMAL, 0, 100);
                add(fields, entry, "yield", Type.DECIMAL, 0, 100);
                add(fields, entry, "incendiary", Type.TOGGLE);
                add(fields, entry, "health", Type.DECIMAL, -1, 1024);
                add(fields, entry, "heal", Type.DECIMAL, 0, 1024);
                add(fields, entry, "speed", Type.DECIMAL, 0, 100);
                add(fields, entry, "range", Type.DECIMAL, 0, 512);
                add(fields, entry, "uses", Type.INTEGER, 0, 10000);
                add(fields, entry, "lifetime-seconds", Type.INTEGER, 0, 86400);
                add(fields, entry, "cooldown-seconds", Type.INTEGER, 0, 86400);
                add(fields, entry, "max-blocks", Type.INTEGER, 0, 1024);
                add(fields, entry, "bridge-width", Type.INTEGER, 1, 15);
                add(fields, entry, "save-chance-percent", Type.DECIMAL, 0, 100);
            }
            case MATCH_SETTINGS -> {
                // All of them have a default, so they come from the file.
            }
        }
        return fields;
    }

    private static BedwarsConfigField fieldFor(BedwarsConfigEntry entry, String label, Object value) {
        String path = entry.path() + "." + label;
        if (label.startsWith("entries.")) {
            return BedwarsConfigField.ranged(path, label, Type.INTEGER, -1, 53);
        }
        if (label.startsWith("enchants.")) {
            return BedwarsConfigField.ranged(path, label, Type.INTEGER, 0, 255);
        }
        if (entry.kind() == BedwarsConfigEntry.Kind.MATCH_SETTINGS && value instanceof Number) {
            return matchSetting(path, label, value);
        }
        if (label.equals("potion-effects")) {
            return BedwarsConfigField.of(path, label, Type.EFFECTS);
        }
        if (label.equals("firework.power")) {
            return BedwarsConfigField.ranged(path, label, Type.INTEGER, 0, 127);
        }
        if (label.equals("firework.effect.type")) {
            return BedwarsConfigField.choice(path, label,
                    Arrays.stream(FireworkEffect.Type.values()).map(Enum::name).toList());
        }
        if (label.startsWith("firework.explosion.")) {
            return BedwarsConfigField.ranged(path, label, Type.DECIMAL, 0, 100);
        }
        Type type = switch (value) {
            case Boolean ignored -> Type.TOGGLE;
            case Integer ignored -> Type.INTEGER;
            case Number ignored -> Type.DECIMAL;
            case List<?> ignored -> Type.LINES;
            case null, default -> Type.TEXT;
        };
        return BedwarsConfigField.of(path, label, type);
    }

    private static BedwarsConfigField matchSetting(String path, String label, Object value) {
        if (label.endsWith("-percent")) {
            return BedwarsConfigField.ranged(path, label, Type.DECIMAL, 0, 100);
        }
        return switch (label) {
            case "missing-block-chance", "crate-chance" -> BedwarsConfigField.ranged(path, label, Type.DECIMAL, 0, 1);
            case "fall-speed-blocks-per-second" -> BedwarsConfigField.ranged(path, label, Type.DECIMAL, 0.1, 100);
            case "explosion-power-multiplier" -> BedwarsConfigField.ranged(path, label, Type.DECIMAL, 0, 10);
            // Asteroids this large already take a while to build.
            case "radius-min", "radius-max" -> BedwarsConfigField.ranged(path, label, Type.INTEGER, 1, 12);
            case "spawn-height-above-ground" -> BedwarsConfigField.ranged(path, label, Type.INTEGER, 5, 300);
            case "check-min-seconds", "check-max-seconds" -> BedwarsConfigField.ranged(path, label, Type.DECIMAL, 1, 3600);
            default -> BedwarsConfigField.ranged(path, label, value instanceof Integer ? Type.INTEGER : Type.DECIMAL, 0, 3600);
        };
    }

    private static void add(List<BedwarsConfigField> fields, BedwarsConfigEntry entry, String label, Type type) {
        fields.add(BedwarsConfigField.of(entry.path() + "." + label, label, type));
    }

    private static void add(List<BedwarsConfigField> fields, BedwarsConfigEntry entry, String label, Type type,
                            double min, double max) {
        fields.add(BedwarsConfigField.ranged(entry.path() + "." + label, label, type, min, max));
    }
}
