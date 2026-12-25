package krispasi.omGames.bedwars.config;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import krispasi.omGames.MockServerTest;
import krispasi.omGames.storage.OmGamesDatabase;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockbukkit.mockbukkit.MockBukkit;

class BedwarsConfigServiceTest extends MockServerTest {
    private VersionedPlugin plugin;
    private File folder;
    private OmGamesDatabase database;
    private BedwarsConfigService service;

    /**
     * Ships the real files, but lets a test change the version they were built with.
     */
    public static class VersionedPlugin extends JavaPlugin {
        private String version = "1";

        @Override
        public InputStream getResource(String name) {
            try (InputStream input = VersionedPlugin.class.getResourceAsStream("/" + name)) {
                String text = new String(input.readAllBytes(), StandardCharsets.UTF_8)
                        .replaceFirst("(?m)^(config-version: ).*$", "$1" + version);
                return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
            } catch (IOException ex) {
                throw new AssertionError(ex);
            }
        }
    }

    @BeforeEach
    void setUp() throws SQLException {
        plugin = MockBukkit.loadWith(VersionedPlugin.class,
                new PluginDescriptionFile("Versioned", "1", VersionedPlugin.class.getName()));
        folder = new File(plugin.getDataFolder(), "Bedwars");
        folder.mkdirs();
        start();
    }

    @AfterEach
    void stop() {
        service.shutdown();
        database.close();
    }

    private void start() throws SQLException {
        database = new OmGamesDatabase(plugin);
        database.open();
        service = new BedwarsConfigService(plugin, database);
        service.load(folder);
    }

    private void restart() throws SQLException {
        stop();
        start();
    }

    @Test
    void filesOfOlderVersionsAreRemovedExceptArenas() throws IOException, SQLException {
        for (String name : List.of("shop.yml", "custom-items.yml", ".config-sync-version", "bedwars.yml")) {
            Files.writeString(folder.toPath().resolve(name), "x: 1");
        }
        restart();
        assertArrayEquals(new String[]{"bedwars.yml"}, folder.list());
    }

    @Test
    void everyShippedValueIsAccepted() {
        List<Executable> checks = new ArrayList<>();
        for (BedwarsConfigFile file : BedwarsConfigFile.values()) {
            for (BedwarsConfigEntry.Kind kind : BedwarsConfigEntry.Kind.values()) {
                for (BedwarsConfigEntry entry : service.entries(file, kind)) {
                    for (BedwarsConfigField field : service.fields(entry)) {
                        checks.add(() -> checkShippedValue(file, field));
                    }
                }
            }
        }
        assertTrue(checks.size() > 1000, "only " + checks.size() + " settings found");
        assertAll(checks);
    }

    private void checkShippedValue(BedwarsConfigFile file, BedwarsConfigField field) {
        Object value = service.get(file).get(field.path());
        if (value == null || field.type() == BedwarsConfigField.Type.MATERIAL) {
            return;
        }
        String input = value instanceof List<?> list
                ? list.stream().map(String::valueOf).collect(Collectors.joining("|"))
                : String.valueOf(value);
        assertNull(service.set(file, field, field.parse(input)), field.path() + " = " + value);
        assertFalse(service.isChanged(file, field.path()), field.path() + " counts as changed");
    }

    @Test
    void changesSurviveRestartAndCanBeReset() throws SQLException {
        BedwarsConfigField amount = field(BedwarsConfigEntry.Kind.SHOP_ITEM, "wool", "cost.amount");
        BedwarsConfigField lore = field(BedwarsConfigEntry.Kind.SHOP_ITEM, "wool", "lore");
        int shipped = shop().getInt(amount.path());
        assertNull(service.set(BedwarsConfigFile.SHOP, amount, amount.parse("9")));
        assertNull(service.set(BedwarsConfigFile.SHOP, lore, lore.parse("a: b | c")));
        restart();
        assertEquals(9, shop().getInt(amount.path()));
        assertEquals(List.of("a: b", "c"), shop().getStringList(lore.path()));
        assertEquals(2, service.changeCount(BedwarsConfigFile.SHOP, ""));
        assertNull(service.reset(BedwarsConfigFile.SHOP, amount.path()));
        assertEquals(shipped, shop().getInt(amount.path()));
        assertEquals(1, service.changeCount(BedwarsConfigFile.SHOP, ""));
    }

    @Test
    void updateDiscardsChanges() throws SQLException {
        BedwarsConfigField amount = field(BedwarsConfigEntry.Kind.SHOP_ITEM, "wool", "cost.amount");
        int shipped = shop().getInt(amount.path());
        assertNull(service.set(BedwarsConfigFile.SHOP, amount, amount.parse("9")));
        plugin.version = "2";
        restart();
        assertEquals(shipped, shop().getInt(amount.path()));
        assertEquals(0, service.changeCount(BedwarsConfigFile.SHOP, ""));
    }

    @Test
    void wrongInputIsRefused() {
        BedwarsConfigField amount = field(BedwarsConfigEntry.Kind.SHOP_ITEM, "wool", "cost.amount");
        assertThrows(IllegalArgumentException.class, () -> amount.parse("NaN"));
        assertThrows(IllegalArgumentException.class, () -> amount.parse("a lot"));
    }

    @Test
    void twoShopItemsCannotShareOneSlot() {
        BedwarsConfigField wool = field(BedwarsConfigEntry.Kind.CATEGORY, "blocks", "entries.wool");
        int usedSlot = shop().getConfigurationSection(wool.path().replaceFirst("\\.wool$", "")).getValues(false)
                .entrySet().stream().filter(entry -> !entry.getKey().equals("wool"))
                .mapToInt(entry -> (Integer) entry.getValue()).filter(slot -> slot >= 0).findFirst().orElseThrow();
        assertNotNull(service.set(BedwarsConfigFile.SHOP, wool, usedSlot));
        assertNull(service.set(BedwarsConfigFile.SHOP, wool, -1));
    }

    private YamlConfiguration shop() {
        return service.get(BedwarsConfigFile.SHOP);
    }

    private BedwarsConfigField field(BedwarsConfigEntry.Kind kind, String id, String label) {
        return service.entries(BedwarsConfigFile.SHOP, kind).stream()
                .filter(entry -> entry.id().equals(id))
                .flatMap(entry -> service.fields(entry).stream())
                .filter(field -> field.label().equals(label))
                .findFirst().orElseThrow();
    }
}
