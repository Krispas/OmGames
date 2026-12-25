package krispasi.omGames.bank;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import krispasi.omGames.MockServerTest;
import krispasi.omGames.bank.fortuna.FortunaManager;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

class FortunaFileTest extends MockServerTest {
    @Test
    void brokenMatchIsReportedAndKept() throws IOException {
        JavaPlugin plugin = emptyPlugin();
        File file = new File(plugin.getDataFolder(), "Bank/Fortuna/fortuna.yml");
        FortunaManager fortuna = new FortunaManager(plugin);
        file.getParentFile().mkdirs();
        Files.writeString(file.toPath(), """
                matches:
                  - id: 7
                    home-name: Reds
                    away-name: Blues
                    scheduled-at: tomorrow
                    odds-home: 1.5
                    odds-away: 2.5
                  - id: 3
                    home-name: Greens
                    away-name: Whites
                    scheduled-at: '2026-01-01T10:00:00'
                    odds-home: 1.5
                    odds-draw: 2
                    odds-away: 2.5
                """);
        fortuna.load();
        assertEquals(1, fortuna.getMatchesForMenu().size());
        assertTrue(loggedWarnings().stream().anyMatch(line -> line.contains("Fortuna match 7 (Reds vs Blues)")
                && line.contains("scheduled-at is invalid (tomorrow), odds-draw is missing")), loggedWarnings().toString());

        // Changing something else keeps it, and its id is not used again.
        assertTrue(fortuna.deleteMatch(3).success());
        YamlConfiguration saved = YamlConfiguration.loadConfiguration(file);
        assertEquals(1, saved.getMapList("matches").size());
        assertEquals("tomorrow", saved.getMapList("matches").getFirst().get("scheduled-at"));
        assertEquals(8, saved.getInt("next-match-id"));
    }
}
