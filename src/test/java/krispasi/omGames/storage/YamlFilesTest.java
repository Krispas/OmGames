package krispasi.omGames.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class YamlFilesTest {
    private static final String BROKEN = "arenas:\n  a: 1\n bad: [\n";

    private final Logger logger = Logger.getAnonymousLogger();
    @TempDir
    Path folder;
    private Path file;

    @BeforeEach
    void setUp() {
        logger.setLevel(Level.OFF);
        file = folder.resolve("config.yml");
    }

    @Test
    void brokenFileIsNotEdited() throws IOException {
        Files.writeString(file, BROKEN);
        assertThrows(IOException.class, () -> YamlFiles.loadForEdit(file.toFile()));
        assertEquals(BROKEN, Files.readString(file));
    }

    @Test
    void brokenFileIsKeptAsBackup() throws IOException {
        Files.writeString(file, BROKEN);
        assertTrue(YamlFiles.loadOrBackup(file.toFile(), logger).getKeys(false).isEmpty());
        try (Stream<Path> files = Files.list(folder)) {
            Path backup = files.filter(path -> path.toString().contains(".broken-")).findFirst().orElseThrow();
            assertEquals(BROKEN, Files.readString(backup));
        }
    }

    @Test
    void savedFileCanBeReadAgain() throws IOException {
        Path nested = folder.resolve("new folder/config.yml");
        YamlConfiguration config = new YamlConfiguration();
        config.set("value", 3);
        YamlFiles.save(config, nested.toFile());
        config.set("value", 4);
        YamlFiles.save(config, nested.toFile());
        assertEquals(4, YamlFiles.loadForEdit(nested.toFile()).getInt("value"));
        assertFalse(Files.exists(nested.resolveSibling("config.yml.tmp")));
    }
}
