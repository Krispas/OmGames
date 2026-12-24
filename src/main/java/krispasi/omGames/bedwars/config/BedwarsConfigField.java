package krispasi.omGames.bedwars.config;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.bukkit.Material;

/**
 * One editable setting: where it is stored and which input it accepts.
 *
 * @param path full path inside the config file
 * @param label path inside the entry, shown to the admin
 */
public record BedwarsConfigField(String path, String label, Type type, double min, double max, List<String> choices) {
    public enum Type {
        INTEGER("a whole number"),
        DECIMAL("a number"),
        TOGGLE("true or false"),
        TEXT("text"),
        LINES("text, with | between lines"),
        MATERIAL("a material name, or \"hand\" for the item you are holding"),
        EFFECTS("effects as TYPE:LEVEL:SECONDS, with | between effects"),
        CHOICE("one of the listed options");

        private final String hint;

        Type(String hint) {
            this.hint = hint;
        }
    }

    public static BedwarsConfigField of(String path, String label, Type type) {
        return new BedwarsConfigField(path, label, type, 0.0, 100000.0, List.of());
    }

    public static BedwarsConfigField ranged(String path, String label, Type type, double min, double max) {
        return new BedwarsConfigField(path, label, type, min, max, List.of());
    }

    public static BedwarsConfigField choice(String path, String label, List<String> choices) {
        return new BedwarsConfigField(path, label, Type.CHOICE, 0.0, 0.0, choices);
    }

    public String hint() {
        return switch (type) {
            case INTEGER, DECIMAL -> type.hint + " from " + number(min) + " to " + number(max);
            case CHOICE -> String.join(", ", choices);
            default -> type.hint;
        };
    }

    /**
     * Converts typed input to the value stored in the config.
     *
     * @throws IllegalArgumentException with a message for the admin when the input is not valid
     */
    public Object parse(String input) {
        String text = input.trim();
        return switch (type) {
            case INTEGER -> (int) checkRange(parseNumber(text, true));
            case DECIMAL -> checkRange(parseNumber(text, false));
            case TOGGLE -> parseToggle(text);
            case TEXT -> text;
            case LINES -> splitLines(text);
            case MATERIAL -> parseMaterial(text);
            case EFFECTS -> parseEffects(text);
            case CHOICE -> parseChoice(text);
        };
    }

    private double parseNumber(String text, boolean whole) {
        try {
            return whole ? Integer.parseInt(text) : Double.parseDouble(text.replace(',', '.'));
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Enter " + hint() + ".");
        }
    }

    private double checkRange(double value) {
        // Written this way round so NaN is refused too.
        if (!(value >= min && value <= max)) {
            throw new IllegalArgumentException("Enter " + hint() + ".");
        }
        return value;
    }

    private boolean parseToggle(String text) {
        if (!text.equalsIgnoreCase("true") && !text.equalsIgnoreCase("false")) {
            throw new IllegalArgumentException("Enter true or false.");
        }
        return Boolean.parseBoolean(text);
    }

    private List<String> splitLines(String text) {
        return Arrays.stream(text.split("\\|")).map(String::trim).filter(line -> !line.isEmpty()).toList();
    }

    private List<String> parseEffects(String text) {
        List<String> effects = splitLines(text.toUpperCase(Locale.ROOT));
        for (String effect : effects) {
            if (!effect.matches("[A-Z_]+:\\d{1,3}:\\d{1,5}")) {
                throw new IllegalArgumentException("\"" + effect + "\" is not TYPE:LEVEL:SECONDS, like SPEED:2:45.");
            }
        }
        return effects;
    }

    private String parseMaterial(String text) {
        String name = text.toUpperCase(Locale.ROOT);
        Material material = switch (name) {
            case "IRON" -> Material.IRON_INGOT;
            case "GOLD" -> Material.GOLD_INGOT;
            default -> Material.matchMaterial(name);
        };
        if (material == null || material.isAir()) {
            throw new IllegalArgumentException("Unknown material: " + text + ".");
        }
        return material.name();
    }

    private String parseChoice(String text) {
        return choices.stream()
                .filter(choice -> choice.equalsIgnoreCase(text))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Choose one of: " + String.join(", ", choices) + "."));
    }

    private static String number(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }
}
