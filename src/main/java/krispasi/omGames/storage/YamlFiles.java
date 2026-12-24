package krispasi.omGames.storage;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * YAML reads and writes that never lose player or arena data.
 *
 * <p>{@link YamlConfiguration#loadConfiguration(File)} answers with an empty config when a file is
 * broken. Saving that config again erases everything in the file, so files that are written back
 * must be loaded through this class.</p>
 */
public final class YamlFiles {
    private static final DateTimeFormatter BACKUP_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private YamlFiles() {
    }

    /**
     * Loads a file that is about to be edited and saved again. A broken file is an error.
     */
    public static YamlConfiguration loadForEdit(File file) throws IOException {
        YamlConfiguration config = new YamlConfiguration();
        if (!file.exists()) {
            return config;
        }
        try {
            config.load(file);
        } catch (InvalidConfigurationException ex) {
            throw new IOException(file.getName() + " is not valid YAML, fix it first: " + ex.getMessage(), ex);
        }
        return config;
    }

    /**
     * Loads a plugin-owned data file. A broken file is copied aside first, so a later save cannot erase it.
     */
    public static YamlConfiguration loadOrBackup(File file, Logger logger) {
        try {
            return loadForEdit(file);
        } catch (IOException ex) {
            File backup = new File(file.getParentFile(),
                    file.getName() + ".broken-" + BACKUP_TIME_FORMAT.format(LocalDateTime.now()));
            try {
                Files.copy(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
                logger.log(Level.SEVERE, "Could not read " + file + ". It was kept as " + backup.getName() + ".", ex);
            } catch (IOException copyEx) {
                ex.addSuppressed(copyEx);
                logger.log(Level.SEVERE, "Could not read or back up " + file + ".", ex);
            }
            return new YamlConfiguration();
        }
    }

    /**
     * Writes to a temporary file and moves it into place, so a crash cannot leave half a file behind.
     */
    public static void save(YamlConfiguration config, File file) throws IOException {
        Path target = file.toPath();
        Path parent = target.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(temporary, config.saveToString(), StandardCharsets.UTF_8);
        try {
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
