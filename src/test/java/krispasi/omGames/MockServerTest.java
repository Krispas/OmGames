package krispasi.omGames;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/**
 * Base for tests that need a server. It is a fake one without real physics, chunks or clients.
 */
public abstract class MockServerTest {
    protected ServerMock server;

    private final List<LogRecord> log = new ArrayList<>();
    private final Handler logListener = new Handler() {
        @Override
        public void publish(LogRecord record) {
            synchronized (log) {
                log.add(record);
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

    @BeforeEach
    void startServer() {
        server = MockBukkit.mock();
        Logger.getLogger("").addHandler(logListener);
    }

    /**
     * The plugin catches most errors and only logs them, so a test also fails when there is one in the log.
     */
    @AfterEach
    void stopServer() {
        MockBukkit.unmock();
        Logger.getLogger("").removeHandler(logListener);
        for (LogRecord record : log) {
            if (record.getThrown() != null) {
                throw new AssertionError(record.getMessage(), record.getThrown());
            }
        }
    }

    protected void tick(int ticks) {
        for (int i = 0; i < ticks; i++) {
            // It remembers every event, which gets slow in long matches.
            server.getPluginManager().clearEvents();
            try {
                server.getScheduler().performOneTick();
            } catch (ConcurrentModificationException ex) {
                // The fake server cannot handle an entity that spawns another one, but all tasks have run by then.
                if (!isFromEntityTick(ex)) {
                    throw ex;
                }
            }
        }
    }

    private static boolean isFromEntityTick(RuntimeException ex) {
        for (StackTraceElement element : ex.getStackTrace()) {
            if (element.getClassName().startsWith("java.")) {
                continue;
            }
            return element.getMethodName().equals("processEntities");
        }
        return false;
    }

    protected List<String> loggedWarnings() {
        return log.stream().filter(record -> record.getLevel().intValue() >= Level.WARNING.intValue())
                .map(LogRecord::getMessage).toList();
    }

    /**
     * A plugin that only provides a data folder and a logger, for testing one service alone.
     */
    protected JavaPlugin emptyPlugin() {
        return MockBukkit.createMockPlugin();
    }

    /**
     * Starts OmGames itself with the files it is shipped with.
     */
    protected OmGames startOmGames() {
        return MockBukkit.load(OmGames.class);
    }

    @SuppressWarnings("unchecked")
    protected static <T> T readField(Object owner, String name) {
        for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return (T) field.get(owner);
            } catch (NoSuchFieldException ex) {
                // Look in the parent class.
            } catch (IllegalAccessException ex) {
                throw new AssertionError(ex);
            }
        }
        throw new AssertionError(owner.getClass() + " has no field " + name);
    }
}
