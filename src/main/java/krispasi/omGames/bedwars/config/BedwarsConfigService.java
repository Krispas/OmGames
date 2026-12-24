package krispasi.omGames.bedwars.config;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import krispasi.omGames.storage.OmGamesDatabaseFiles;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * The BedWars shop and item settings: the defaults inside the plugin plus temporary changes made in game.
 *
 * <p>Changes are stored in the database and survive restarts. They are deleted as soon as a plugin update
 * brings a new version number or different defaults.</p>
 */
public final class BedwarsConfigService {
    private static final String OVERRIDES_SQL = """
            CREATE TABLE IF NOT EXISTS bedwars_config_overrides (
              config TEXT NOT NULL,
              path TEXT NOT NULL,
              value TEXT NOT NULL,
              PRIMARY KEY (config, path)
            )
            """;
    private static final String STATE_SQL = """
            CREATE TABLE IF NOT EXISTS bedwars_config_state (
              id INTEGER PRIMARY KEY CHECK (id = 1),
              defaults_hash TEXT NOT NULL
            )
            """;
    // Written by older plugin versions. Nothing reads them any more.
    private static final List<String> OBSOLETE_FILES = List.of(
            "shop.yml", "rotating-items.yml", "custom-items.yml", ".config-sync-version");

    private final JavaPlugin plugin;
    private final Logger logger;
    private final File databaseFile;
    private final Map<BedwarsConfigFile, String> defaultTexts = new EnumMap<>(BedwarsConfigFile.class);
    private final Map<BedwarsConfigFile, YamlConfiguration> defaults = new EnumMap<>(BedwarsConfigFile.class);
    private final Map<BedwarsConfigFile, YamlConfiguration> effective = new EnumMap<>(BedwarsConfigFile.class);
    private final Map<BedwarsConfigFile, Map<String, Object>> overrides = new EnumMap<>(BedwarsConfigFile.class);
    private Connection connection;

    public BedwarsConfigService(JavaPlugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
        this.databaseFile = OmGamesDatabaseFiles.getMainDatabaseFile(plugin.getDataFolder());
    }

    public void load(File bedwarsFolder) {
        for (BedwarsConfigFile file : BedwarsConfigFile.values()) {
            String text = readBundled(file);
            defaultTexts.put(file, text);
            defaults.put(file, parse(file, text));
            overrides.put(file, new TreeMap<>());
        }
        try {
            openConnection();
            if (!defaultsHash().equals(storedHash())) {
                discardAfterUpdate();
            }
            readOverrides();
        } catch (SQLException ex) {
            logger.log(Level.SEVERE, "Failed to load BedWars config changes. The plugin defaults are used.", ex);
            closeConnection();
        }
        for (BedwarsConfigFile file : BedwarsConfigFile.values()) {
            rebuild(file);
        }
        removeObsoleteFiles(bedwarsFolder);
    }

    public void shutdown() {
        closeConnection();
    }

    /**
     * The defaults with every in-game change applied.
     */
    public YamlConfiguration get(BedwarsConfigFile file) {
        return effective.get(file);
    }

    public Object defaultValue(BedwarsConfigFile file, String path) {
        return defaults.get(file).get(path);
    }

    public boolean isChanged(BedwarsConfigFile file, String path) {
        return overrides.get(file).containsKey(path);
    }

    /**
     * Number of changes at or below a path. An empty path counts the whole file.
     */
    public int changeCount(BedwarsConfigFile file, String path) {
        return (int) overrides.get(file).keySet().stream().filter(changed -> isInside(changed, path)).count();
    }

    public List<BedwarsConfigEntry> entries(BedwarsConfigFile file, BedwarsConfigEntry.Kind kind) {
        List<BedwarsConfigEntry> entries = BedwarsConfigCatalog.entries(file, kind, defaults.get(file));
        if (file != BedwarsConfigFile.SHOP || kind != BedwarsConfigEntry.Kind.SHOP_ITEM) {
            return entries;
        }
        // A rotating item replaces the shop item with the same id, so only the rotating one is worth editing.
        List<String> rotatingIds = BedwarsConfigCatalog.entries(BedwarsConfigFile.ROTATING, kind,
                defaults.get(BedwarsConfigFile.ROTATING)).stream().map(BedwarsConfigEntry::id).toList();
        return entries.stream().filter(entry -> !rotatingIds.contains(entry.id())).toList();
    }

    public List<BedwarsConfigField> fields(BedwarsConfigEntry entry) {
        return BedwarsConfigCatalog.fields(entry, defaults.get(entry.file()));
    }

    /**
     * Changes one setting until the next plugin update.
     *
     * @return null on success, otherwise the reason for the admin
     */
    public String set(BedwarsConfigFile file, BedwarsConfigField field, Object value) {
        String problem = slotProblem(file, field.path(), value);
        if (problem != null) {
            return problem;
        }
        if (sameValue(value, defaultValue(file, field.path()))) {
            return reset(file, field.path());
        }
        if (connection == null) {
            return "The database is not available, so nothing was changed.";
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT OR REPLACE INTO bedwars_config_overrides (config, path, value) VALUES (?, ?, ?)")) {
            statement.setString(1, file.name());
            statement.setString(2, field.path());
            statement.setString(3, encode(value));
            statement.executeUpdate();
        } catch (SQLException ex) {
            logger.log(Level.WARNING, "Failed to save BedWars config change " + field.path() + ".", ex);
            return "Saving failed, so nothing was changed. Check the console.";
        }
        overrides.get(file).put(field.path(), value);
        rebuild(file);
        return null;
    }

    /**
     * Returns everything at or below a path to the plugin defaults. An empty path resets the whole file.
     *
     * @return null on success, otherwise the reason for the admin
     */
    public String reset(BedwarsConfigFile file, String path) {
        List<String> changed = overrides.get(file).keySet().stream().filter(key -> isInside(key, path)).toList();
        if (changed.isEmpty()) {
            return null;
        }
        if (connection == null) {
            return "The database is not available, so nothing was changed.";
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "DELETE FROM bedwars_config_overrides WHERE config = ? AND path = ?")) {
            for (String key : changed) {
                statement.setString(1, file.name());
                statement.setString(2, key);
                statement.executeUpdate();
                overrides.get(file).remove(key);
            }
        } catch (SQLException ex) {
            logger.log(Level.WARNING, "Failed to reset BedWars config " + path + ".", ex);
            return "Resetting failed. Check the console.";
        } finally {
            rebuild(file);
        }
        return null;
    }

    private boolean isInside(String path, String parent) {
        return parent.isEmpty() || path.equals(parent) || path.startsWith(parent + ".");
    }

    // Two items in one slot would silently hide one of them.
    private String slotProblem(BedwarsConfigFile file, String path, Object value) {
        int split = path.indexOf(".entries.");
        if (split < 0 || !(value instanceof Integer slot) || slot < 0) {
            return null;
        }
        String category = path.substring(0, split);
        YamlConfiguration config = effective.get(file);
        int size = Integer.parseInt(config.getString(category + ".size", "54"));
        if (slot >= size) {
            return "This category only has slots 0 to " + (size - 1) + ".";
        }
        ConfigurationSection entries = config.getConfigurationSection(category + ".entries");
        String id = path.substring(split + ".entries.".length());
        if (slot < 9 || slot >= size - 9 || slot % 9 == 0 || slot % 9 == 8) {
            return "The shop does not show items in its border slots. Choose another slot.";
        }
        for (String other : entries == null ? List.<String>of() : List.copyOf(entries.getKeys(false))) {
            if (!other.equals(id) && entries.getInt(other, -1) == slot) {
                return "Slot " + slot + " is used by " + other + ". Move that item first.";
            }
        }
        return null;
    }

    private static boolean sameValue(Object left, Object right) {
        if (left instanceof Number first && right instanceof Number second) {
            return first.doubleValue() == second.doubleValue();
        }
        return left != null && right != null && (left.equals(right)
                || !(left instanceof List<?>) && left.toString().equals(right.toString()));
    }

    private void rebuild(BedwarsConfigFile file) {
        YamlConfiguration config = parse(file, defaultTexts.get(file));
        overrides.get(file).forEach(config::set);
        effective.put(file, config);
    }

    private String readBundled(BedwarsConfigFile file) {
        try (InputStream input = plugin.getResource(file.resourceName())) {
            if (input != null) {
                return new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
            logger.severe(file.resourceName() + " is missing from the plugin jar.");
        } catch (IOException ex) {
            logger.log(Level.SEVERE, "Failed to read " + file.resourceName() + " from the plugin jar.", ex);
        }
        return "";
    }

    private YamlConfiguration parse(BedwarsConfigFile file, String text) {
        YamlConfiguration config = new YamlConfiguration();
        try {
            config.loadFromString(text);
        } catch (InvalidConfigurationException ex) {
            logger.log(Level.SEVERE, file.resourceName() + " in the plugin jar is not valid YAML.", ex);
        }
        return config;
    }

    // The bundled files contain the plugin version, so a new version always gives a new hash.
    private String defaultsHash() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            defaultTexts.values().forEach(text -> digest.update(text.getBytes(StandardCharsets.UTF_8)));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Every Java runtime has SHA-256", ex);
        }
    }

    private String storedHash() throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT defaults_hash FROM bedwars_config_state")) {
            return resultSet.next() ? resultSet.getString(1) : null;
        }
    }

    private void discardAfterUpdate() throws SQLException {
        int discarded;
        try (Statement statement = connection.createStatement()) {
            discarded = statement.executeUpdate("DELETE FROM bedwars_config_overrides");
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT OR REPLACE INTO bedwars_config_state (id, defaults_hash) VALUES (1, ?)")) {
            statement.setString(1, defaultsHash());
            statement.executeUpdate();
        }
        if (discarded > 0) {
            logger.info("The plugin was updated: " + discarded
                    + " temporary BedWars config changes were replaced by the new defaults.");
        }
    }

    private void readOverrides() throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT config, path, value FROM bedwars_config_overrides")) {
            while (resultSet.next()) {
                String path = resultSet.getString("path");
                try {
                    overrides.get(BedwarsConfigFile.valueOf(resultSet.getString("config")))
                            .put(path, decode(resultSet.getString("value")));
                } catch (IllegalArgumentException | InvalidConfigurationException ex) {
                    logger.warning("Ignored unreadable BedWars config change " + path + ".");
                }
            }
        }
    }

    private static String encode(Object value) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("value", value);
        return yaml.saveToString();
    }

    private static Object decode(String text) throws InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml.get("value");
    }

    private void removeObsoleteFiles(File bedwarsFolder) {
        for (String name : OBSOLETE_FILES) {
            try {
                if (Files.deleteIfExists(bedwarsFolder.toPath().resolve(name))) {
                    logger.info("Removed unused BedWars file " + name + ". Use /bw config instead.");
                }
            } catch (IOException ex) {
                logger.warning("Could not remove unused BedWars file " + name + ": " + ex.getMessage());
            }
        }
    }

    private void openConnection() throws SQLException {
        if (connection != null) {
            return;
        }
        connection = DriverManager.getConnection("jdbc:sqlite:" + databaseFile.getAbsolutePath());
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout = 5000");
            statement.execute(OVERRIDES_SQL);
            statement.execute(STATE_SQL);
        }
    }

    private void closeConnection() {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException ex) {
            logger.log(Level.WARNING, "Failed to close the BedWars config database.", ex);
        }
        connection = null;
    }
}
