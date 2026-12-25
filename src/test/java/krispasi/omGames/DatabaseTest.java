package krispasi.omGames;

import java.sql.SQLException;
import krispasi.omGames.storage.OmGamesDatabase;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/**
 * Base for tests of the services that store their data in OmGames.db.
 */
public abstract class DatabaseTest extends MockServerTest {
    protected JavaPlugin plugin;
    protected OmGamesDatabase database;

    @BeforeEach
    void openDatabase() throws SQLException {
        plugin = emptyPlugin();
        database = new OmGamesDatabase(plugin);
        database.open();
    }

    @AfterEach
    void closeDatabase() {
        database.close();
    }

    /**
     * Closes the database and opens it again, so only what was really stored is left.
     */
    protected void reopenDatabase() {
        database.close();
        try {
            database = new OmGamesDatabase(plugin);
            database.open();
        } catch (SQLException ex) {
            throw new AssertionError(ex);
        }
    }
}
