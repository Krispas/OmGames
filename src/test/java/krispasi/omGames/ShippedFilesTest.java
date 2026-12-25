package krispasi.omGames;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.generator.GeneratorType;
import krispasi.omGames.bedwars.model.Arena;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.potion.PotionEffectType;
import org.junit.jupiter.api.Test;

/**
 * Mistakes in the yml files usually only cause a warning, and then something is missing in the game.
 */
class ShippedFilesTest extends MockServerTest {
    @Test
    void pluginStartsWithoutWarnings() {
        startOmGames();
        tick(200);
        List<String> warnings = loggedWarnings().stream()
                // The maps have to be made on the server first.
                .filter(warning -> !warning.startsWith("Fortuna display map id"))
                // Sulfur exists since 26.2. Older versions leave it out.
                .filter(warning -> !warning.contains("material 'SULFUR'"))
                .toList();
        assertEquals(List.of(), warnings);
    }

    @Test
    void arenasAreComplete() throws IOException {
        BedwarsManager manager = readField(startOmGames(), "bedwarsManager");
        ConfigurationSection arenas = resource("bedwars.yml").getConfigurationSection("arenas");
        assertEquals(arenas.getKeys(false).size(), manager.getArenas().size());
        for (Arena arena : manager.getArenas()) {
            Set<?> teams = arena.getBeds().keySet();
            assertTrue(teams.size() >= 2, arena.getId());
            assertEquals(teams, arena.getSpawns().keySet(), arena.getId() + " spawns");
            assertEquals(teams, arena.getMainShops().keySet(), arena.getId() + " item shops");
            assertEquals(teams, arena.getUpgradeShops().keySet(), arena.getId() + " upgrade shops");
            assertEquals(teams.size(), arena.getGenerators().stream()
                    .filter(generator -> generator.type() == GeneratorType.BASE).count(), arena.getId() + " generators");
            // Settings that are indented too little do not belong to any arena.
            for (String settings : List.of("generator-settings", "event-times")) {
                assertTrue(arenas.isConfigurationSection(arena.getId() + "." + settings),
                        arena.getId() + " has no " + settings);
            }
        }
    }

    @Test
    void potionsHaveEffects() throws IOException {
        startOmGames();
        for (String file : List.of("shop.yml", "rotating-items.yml")) {
            YamlConfiguration config = resource(file);
            for (String path : config.getKeys(true)) {
                if (path.endsWith(".potion-effects")) {
                    for (String effect : config.getStringList(path)) {
                        assertFalse(PotionEffectType.getByName(effect.split(":")[0]) == null, path + ": " + effect);
                    }
                }
            }
        }
    }

    /**
     * Items that players already own are recognized by these keys.
     */
    @Test
    void itemKeysStayTheSame() {
        OmGames plugin = startOmGames();
        assertEquals(new NamespacedKey(plugin, "custom_item"), OmGames.key("custom_item"));
    }

    private static YamlConfiguration resource(String name) throws IOException {
        try (InputStream input = ShippedFilesTest.class.getResourceAsStream("/" + name)) {
            return YamlConfiguration.loadConfiguration(new InputStreamReader(input, StandardCharsets.UTF_8));
        }
    }
}
