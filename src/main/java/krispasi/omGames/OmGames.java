package krispasi.omGames;

import java.sql.SQLException;
import java.util.function.Consumer;
import java.util.logging.Level;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.command.BedwarsCommand;
import krispasi.omGames.bedwars.config.BedwarsConfigEditor;
import krispasi.omGames.bedwars.listener.BedwarsListener;
import krispasi.omGames.bedwars.setup.BedwarsSetupManager;
import krispasi.omGames.bank.BankCommand;
import krispasi.omGames.bank.BankListener;
import krispasi.omGames.bank.BankManager;
import krispasi.omGames.bank.fortuna.FortunaCommand;
import krispasi.omGames.bank.fortuna.FortunaListener;
import krispasi.omGames.bank.fortuna.FortunaManager;
import krispasi.omGames.chess.ChessCommand;
import krispasi.omGames.chess.ChessListener;
import krispasi.omGames.chess.ChessManager;
import krispasi.omGames.egghunt.EggHuntCommand;
import krispasi.omGames.egghunt.EggHuntListener;
import krispasi.omGames.egghunt.EggHuntManager;
import krispasi.omGames.hallsofcarnage.HallsOfCarnageCommand;
import krispasi.omGames.hallsofcarnage.HallsOfCarnageListener;
import krispasi.omGames.hallsofcarnage.HallsOfCarnageManager;
import krispasi.omGames.random.RandomCommand;
import krispasi.omGames.random.RandomGifManager;
import krispasi.omGames.random.RandomListener;
import krispasi.omGames.shared.menu.MenuListener;
import krispasi.omGames.storage.OmGamesDatabase;
import krispasi.omGames.storage.OmGamesDatabaseBackupService;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Main Bukkit plugin class for OmGames.
 * <p>Initializes BedWars configuration files and loads them through
 * {@link krispasi.omGames.bedwars.BedwarsManager}.</p>
 * <p>Registers the {@code /bw} command and the BedWars event listener, and
 * shuts down active sessions on disable.</p>
 * @see krispasi.omGames.bedwars.BedwarsManager
 * @see krispasi.omGames.bedwars.listener.BedwarsListener
 */
// Not final, because MockBukkit has to subclass it in the tests.
public class OmGames extends JavaPlugin {
    private static OmGames instance;
    private BedwarsManager bedwarsManager;
    private BedwarsSetupManager setupManager;
    private EggHuntManager eggHuntManager;
    private ChessManager chessManager;
    private BankManager bankManager;
    private FortunaManager fortunaManager;
    private RandomGifManager randomGifManager;
    private HallsOfCarnageManager hallsOfCarnageManager;
    private MenuListener menuListener;
    private OmGamesDatabase database;
    private OmGamesDatabaseBackupService databaseBackupService;

    @Override
    public void onEnable() {
        instance = this;

        databaseBackupService = new OmGamesDatabaseBackupService(this);
        databaseBackupService.start();

        database = new OmGamesDatabase(this);
        try {
            database.open();
            database.startCheckpoints();
        } catch (SQLException ex) {
            // The modules still start, but tell players that saved data is not available.
            getLogger().log(Level.SEVERE, "Failed to open the OmGames database. Nothing will be saved.", ex);
        }

        ensureBedwarsConfig("bedwars.yml");

        menuListener = new MenuListener(this);
        registerListener(menuListener);

        // Each module is started on its own, so one broken minigame does not take the others down.
        startModule("BedWars", () -> {
            BedwarsManager manager = new BedwarsManager(this, database);
            manager.loadConfigService();
            manager.loadMatchSettings();
            manager.loadArenas();
            manager.loadCustomItems();
            manager.loadShopConfig();
            manager.loadRotationHistory();
            manager.loadQuickBuy();
            manager.loadStats();
            manager.loadTimeCapsules();
            manager.loadKarma();
            manager.loadSkins();
            manager.startLobbyLeaderboard();
            bedwarsManager = manager;
            setupManager = new BedwarsSetupManager(this, manager);
            BedwarsConfigEditor configEditor = new BedwarsConfigEditor(manager);
            registerCommand("bw", new BedwarsCommand(manager, setupManager, configEditor));
            registerListener(configEditor);
            registerListener(new BedwarsListener(manager));
            registerListener(manager.getWorldRecovery());
            manager.getWorldRecovery().start();
        });
        startModule("EggHunt", () -> {
            EggHuntManager manager = new EggHuntManager(this);
            manager.load();
            eggHuntManager = manager;
            registerCommand("egghunt", new EggHuntCommand(manager));
            registerListener(new EggHuntListener(manager));
        });
        startModule("Chess", () -> {
            ChessManager manager = new ChessManager(this, database);
            manager.load();
            chessManager = manager;
            registerCommand("chess", new ChessCommand(manager));
            registerListener(new ChessListener(manager, this));
        });
        startModule("Bank", () -> {
            BankManager manager = new BankManager(this, database);
            manager.load();
            FortunaManager fortuna = new FortunaManager(this);
            fortuna.load();
            bankManager = manager;
            fortunaManager = fortuna;
            OmGamesAPI.setBankManager(manager);
            registerCommand("bank", new BankCommand(manager, new FortunaCommand(fortuna)));
            registerListener(new BankListener(manager, this));
            registerListener(new FortunaListener(fortuna, this));
        });
        startModule("Random", () -> {
            RandomGifManager manager = new RandomGifManager(this);
            manager.load();
            randomGifManager = manager;
            registerCommand("omgames", new RandomCommand(manager));
            registerListener(new RandomListener(manager, this));
        });
        startModule("Halls of Carnage", () -> {
            HallsOfCarnageManager manager = new HallsOfCarnageManager(this, database);
            manager.load();
            hallsOfCarnageManager = manager;
            registerCommand("hoc", new HallsOfCarnageCommand(manager));
            registerListener(new HallsOfCarnageListener(manager));
        });
/*      setupBedwars();
        setupBedwars1();
        setupBedwars2();
        setupBedwars3();
*/
    }

    @Override
    public void onDisable() {
        // A failing module must not stop the ones after it from saving.
        stopModule("Menus", menuListener, MenuListener::closeAll);
        stopModule("EggHunt", eggHuntManager, EggHuntManager::shutdown);
        stopModule("Chess", chessManager, ChessManager::shutdown);
        stopModule("Fortuna", fortunaManager, FortunaManager::shutdown);
        stopModule("Bank", bankManager, manager -> {
            OmGamesAPI.clearBankManager(manager);
            manager.shutdown();
        });
        stopModule("Random", randomGifManager, RandomGifManager::shutdown);
        stopModule("Halls of Carnage", hallsOfCarnageManager, HallsOfCarnageManager::shutdown);
        stopModule("BedWars", bedwarsManager, BedwarsManager::shutdown);
        stopModule("Database backup", databaseBackupService, OmGamesDatabaseBackupService::shutdown);
        // Last, because every module saves through it.
        stopModule("Database", database, OmGamesDatabase::close);
    }

    private void startModule(String name, Runnable start) {
        try {
            start.run();
        } catch (RuntimeException | LinkageError ex) {
            getLogger().log(Level.SEVERE, name + " failed to start and is disabled until the next restart.", ex);
        }
    }

    private <T> void stopModule(String name, T module, Consumer<T> stop) {
        if (module == null) {
            return;
        }
        try {
            stop.accept(module);
        } catch (RuntimeException | LinkageError ex) {
            getLogger().log(Level.SEVERE, name + " failed to shut down cleanly.", ex);
        }
    }

    private <T extends CommandExecutor & TabCompleter> void registerCommand(String name, T executor) {
        PluginCommand command = getCommand(name);
        if (command != null) {
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }
    }

    private void registerListener(Listener listener) {
        getServer().getPluginManager().registerEvents(listener, this);
    }

    private void ensureBedwarsConfig(String name) {
        java.io.File dataFolder = getDataFolder();
        java.io.File bedwarsFolder = new java.io.File(dataFolder, "Bedwars");
        if (!bedwarsFolder.exists()) {
            bedwarsFolder.mkdirs();
        }
        java.io.File target = new java.io.File(bedwarsFolder, name);
        if (target.exists()) {
            return;
        }
        try (java.io.InputStream input = getResource(name)) {
            if (input == null) {
                return;
            }
            java.nio.file.Files.copy(input, target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (java.io.IOException ex) {
            getLogger().warning("Failed to save Bedwars config " + name + ": " + ex.getMessage());
        }
    }

    public static OmGames getInstance() {
        return instance;
    }

    /**
     * The key under which data is stored on items. Items that players own depend on it.
     */
    public static NamespacedKey key(String name) {
        return new NamespacedKey("omgames", name);
    }

/*    private void setupBedwars() {
        WorldCreator creator = new WorldCreator("Rooftop");
        creator.environment(World.Environment.NORMAL);
        creator.type(WorldType.FLAT);

        // Void superflat preset
        creator.generatorSettings("""
                {
                  "type": "minecraft:flat",
                  "settings": {
                    "layers": [
                      {
                        "block": "minecraft:air",
                        "height": 1
                      }
                    ],
                    "biome": "minecraft:the_void",
                    "structure_overrides": []
                  }
                }
                """);

        World resourceWorld = Bukkit.createWorld(creator);
        if (resourceWorld != null) {
            resourceWorld.setGameRule(GameRules.KEEP_INVENTORY, true);
            resourceWorld.setGameRule(GameRules.PLAYERS_SLEEPING_PERCENTAGE, 1);
            resourceWorld.setDifficulty(Difficulty.HARD);
            resourceWorld.setSpawnLocation(new Location(resourceWorld, 0.5, 64, 0.5));
        } else {
            System.out.println("Failed to create bedwars");
        }
    }

    private void setupBedwars1() {
        WorldCreator creator = new WorldCreator("Mirage");
        creator.environment(World.Environment.NORMAL);
        creator.type(WorldType.FLAT);

        // Void superflat preset
        creator.generatorSettings("""
                {
                  "type": "minecraft:flat",
                  "settings": {
                    "layers": [
                      {
                        "block": "minecraft:air",
                        "height": 1
                      }
                    ],
                    "biome": "minecraft:the_void",
                    "structure_overrides": []
                  }
                }
                """);
        World resourceWorld = Bukkit.createWorld(creator);
        if (resourceWorld != null) {
            resourceWorld.setGameRule(GameRules.KEEP_INVENTORY, true);
            resourceWorld.setGameRule(GameRules.PLAYERS_SLEEPING_PERCENTAGE, 1);
            resourceWorld.setDifficulty(Difficulty.HARD);
            resourceWorld.setSpawnLocation(new Location(resourceWorld, 0.5, 64, 0.5));
        } else {
            System.out.println("Failed to create bedwars");
        }
    }
    private void setupBedwars2() {
        WorldCreator creator = new WorldCreator("Vigilante");
        creator.environment(World.Environment.NORMAL);
        creator.type(WorldType.FLAT);

        // Void superflat preset
        creator.generatorSettings("""
                {
                  "type": "minecraft:flat",
                  "settings": {
                    "layers": [
                      {
                        "block": "minecraft:air",
                        "height": 1
                      }
                    ],
                    "biome": "minecraft:the_void",
                    "structure_overrides": []
                  }
                }
                """);
        World resourceWorld = Bukkit.createWorld(creator);
        if (resourceWorld != null) {
            resourceWorld.setGameRule(GameRules.KEEP_INVENTORY, true);
            resourceWorld.setGameRule(GameRules.PLAYERS_SLEEPING_PERCENTAGE, 1);
            resourceWorld.setDifficulty(Difficulty.HARD);
            resourceWorld.setSpawnLocation(new Location(resourceWorld, 0.5, 64, 0.5));
        } else {
            System.out.println("Failed to create bedwars");
        }
    }
    private void setupBedwars3() {
        WorldCreator creator = new WorldCreator("Keep");
        creator.environment(World.Environment.NORMAL);
        creator.type(WorldType.FLAT);

        // Void superflat preset
        creator.generatorSettings("""
                {
                  "type": "minecraft:flat",
                  "settings": {
                    "layers": [
                      {
                        "block": "minecraft:air",
                        "height": 1
                      }
                    ],
                    "biome": "minecraft:the_void",
                    "structure_overrides": []
                  }
                }
                """);
        World resourceWorld = Bukkit.createWorld(creator);
        if (resourceWorld != null) {
            resourceWorld.setGameRule(GameRules.KEEP_INVENTORY, true);
            resourceWorld.setGameRule(GameRules.PLAYERS_SLEEPING_PERCENTAGE, 1);
            resourceWorld.setDifficulty(Difficulty.HARD);
            resourceWorld.setSpawnLocation(new Location(resourceWorld, 0.5, 64, 0.5));
        } else {
            System.out.println("Failed to create bedwars");
        }
*/
}
