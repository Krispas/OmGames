package krispasi.omGames.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import krispasi.omGames.MockServerTest;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OmGamesDatabaseTest extends MockServerTest {
    private OmGamesDatabase database;
    private File file;

    @BeforeEach
    void open() throws SQLException {
        JavaPlugin plugin = emptyPlugin();
        file = OmGamesDatabaseFiles.getMainDatabaseFile(plugin.getDataFolder());
        database = new OmGamesDatabase(plugin);
        database.open();
        execute("CREATE TABLE numbers (value INTEGER)");
    }

    @AfterEach
    void close() {
        database.close();
    }

    @Test
    void failedTransactionLeavesNothingBehind() throws SQLException {
        assertThrows(IllegalStateException.class, () -> database.transaction(() -> {
            execute("INSERT INTO numbers VALUES (1)");
            throw new IllegalStateException();
        }));
        assertEquals(0, count(database.connection()));
        assertTrue(database.connection().getAutoCommit());
    }

    @Test
    void missingColumnIsAddedOnce() throws SQLException {
        database.ensureColumn("numbers", "note", "TEXT NOT NULL DEFAULT 'old'");
        database.ensureColumn("numbers", "note", "TEXT NOT NULL DEFAULT 'old'");
        execute("INSERT INTO numbers (value) VALUES (1)");
        try (Statement statement = database.connection().createStatement();
             ResultSet result = statement.executeQuery("SELECT note FROM numbers")) {
            assertTrue(result.next());
            assertEquals("old", result.getString(1));
        }
    }

    @Test
    void writesSurviveCheckpointsFromAnotherThread() throws SQLException {
        AtomicBoolean running = new AtomicBoolean(true);
        CompletableFuture<Void> checkpoints = CompletableFuture.runAsync(() -> {
            while (running.get()) {
                database.checkpoint();
            }
        });
        for (int i = 0; i < 2000; i++) {
            execute("INSERT INTO numbers VALUES (" + i + ")");
        }
        running.set(false);
        checkpoints.join();
        assertEquals(2000, count(database.connection()));
    }

    @Test
    void closingLeavesOneCompleteFile() throws SQLException {
        execute("INSERT INTO numbers VALUES (1)");
        database.close();
        assertFalse(new File(file.getPath() + "-wal").exists());
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file)) {
            assertEquals(1, count(connection));
        }
    }

    private void execute(String sql) throws SQLException {
        try (Statement statement = database.connection().createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private static int count(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM numbers")) {
            return result.getInt(1);
        }
    }
}
