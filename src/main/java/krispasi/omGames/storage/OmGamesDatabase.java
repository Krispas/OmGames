package krispasi.omGames.storage;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.logging.Level;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * The one database connection every module shares.
 *
 * <p>Use it from the main thread only: a transaction would otherwise mix with the queries of another module.
 * Writes are cheap there because SQLite appends them to its log ({@code OmGames.db-wal}) without waiting for the
 * disk. The slow part, forcing that log onto the disk, happens every few seconds on another thread.</p>
 */
public final class OmGamesDatabase {
    private static final long CHECKPOINT_INTERVAL_TICKS = 20L * 15L;
    // Only a safety net in case the regular checkpoints stop working: about 40 MB of log.
    private static final int EMERGENCY_CHECKPOINT_PAGES = 10_000;

    private final JavaPlugin plugin;
    private final File file;
    private final Object checkpointLock = new Object();
    private Connection connection;
    private Connection checkpointConnection;
    private BukkitTask checkpointTask;

    @FunctionalInterface
    public interface Work<T> {
        T run() throws SQLException;
    }

    public OmGamesDatabase(JavaPlugin plugin) {
        this.plugin = plugin;
        this.file = OmGamesDatabaseFiles.getMainDatabaseFile(plugin.getDataFolder());
    }

    public void open() throws SQLException {
        if (connection != null) {
            return;
        }
        Connection opened = connect();
        boolean writeAheadLog;
        try (Statement statement = opened.createStatement()) {
            try (ResultSet resultSet = statement.executeQuery("PRAGMA journal_mode = WAL")) {
                writeAheadLog = resultSet.next() && "wal".equalsIgnoreCase(resultSet.getString(1));
            }
            if (writeAheadLog) {
                statement.execute("PRAGMA synchronous = NORMAL");
                statement.execute("PRAGMA wal_autocheckpoint = " + EMERGENCY_CHECKPOINT_PAGES);
            }
        } catch (SQLException ex) {
            opened.close();
            throw ex;
        }
        connection = opened;
        if (!writeAheadLog) {
            plugin.getLogger().warning("The disk does not support SQLite write-ahead logging. "
                    + "The database works, but saving can cause short lag.");
        }
    }

    /**
     * Moves the slow disk work off the main thread. Without this it happens when the log has grown large.
     */
    public void startCheckpoints() {
        if (connection == null || checkpointTask != null) {
            return;
        }
        checkpointTask = plugin.getServer().getScheduler().runTaskTimerAsynchronously(
                plugin, this::checkpoint, CHECKPOINT_INTERVAL_TICKS, CHECKPOINT_INTERVAL_TICKS);
    }

    /**
     * The shared connection. Modules must never close it.
     */
    public Connection connection() throws SQLException {
        if (connection == null) {
            throw new SQLException("The OmGames database is not available.");
        }
        return connection;
    }

    /**
     * Runs several statements so that either all of them are stored or none.
     */
    public <T> T transaction(Work<T> work) throws SQLException {
        Connection current = connection();
        if (!current.getAutoCommit()) {
            throw new IllegalStateException("Transactions cannot be nested.");
        }
        current.setAutoCommit(false);
        try {
            T result = work.run();
            current.commit();
            return result;
        } catch (SQLException | RuntimeException ex) {
            try {
                current.rollback();
            } catch (SQLException rollbackEx) {
                ex.addSuppressed(rollbackEx);
            }
            throw ex;
        } finally {
            current.setAutoCommit(true);
        }
    }

    /**
     * Adds a column that older versions of a table do not have yet.
     */
    public void ensureColumn(String table, String column, String definition) throws SQLException {
        try (Statement statement = connection().createStatement()) {
            try (ResultSet resultSet = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
                while (resultSet.next()) {
                    if (column.equalsIgnoreCase(resultSet.getString("name"))) {
                        return;
                    }
                }
            }
            statement.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
        }
    }

    public void close() {
        if (checkpointTask != null) {
            checkpointTask.cancel();
            checkpointTask = null;
        }
        synchronized (checkpointLock) {
            closeQuietly(checkpointConnection);
            checkpointConnection = null;
        }
        // The last connection to close writes the rest of the log into the database file.
        closeQuietly(connection);
        connection = null;
    }

    void checkpoint() {
        synchronized (checkpointLock) {
            try {
                if (checkpointConnection == null) {
                    checkpointConnection = connect();
                }
                try (Statement statement = checkpointConnection.createStatement()) {
                    // PASSIVE never makes the main thread wait.
                    statement.execute("PRAGMA wal_checkpoint(PASSIVE)");
                }
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to write the database log to the disk.", ex);
            }
        }
    }

    private Connection connect() throws SQLException {
        Connection opened = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
        try (Statement statement = opened.createStatement()) {
            statement.execute("PRAGMA busy_timeout = 5000");
        }
        return opened;
    }

    private void closeQuietly(Connection target) {
        if (target == null) {
            return;
        }
        try {
            target.close();
        } catch (SQLException ex) {
            plugin.getLogger().log(Level.WARNING, "Failed to close the database.", ex);
        }
    }
}
