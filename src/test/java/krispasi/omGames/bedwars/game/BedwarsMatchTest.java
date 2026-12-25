package krispasi.omGames.bedwars.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import krispasi.omGames.MockServerTest;
import krispasi.omGames.OmGames;
import krispasi.omGames.TestWorld;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.config.BedwarsConfigEntry;
import krispasi.omGames.bedwars.config.BedwarsConfigField;
import krispasi.omGames.bedwars.config.BedwarsConfigFile;
import krispasi.omGames.bedwars.config.BedwarsConfigService;
import krispasi.omGames.bedwars.event.BedwarsMatchEventType;
import krispasi.omGames.bedwars.gui.ShopMenu;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.BedState;
import krispasi.omGames.bedwars.model.BlockPoint;
import krispasi.omGames.bedwars.model.ShopType;
import krispasi.omGames.bedwars.model.TeamColor;
import krispasi.omGames.bedwars.shop.ShopCategoryType;
import krispasi.omGames.bedwars.shop.ShopItemDefinition;
import krispasi.omGames.bedwars.stats.BedwarsPlayerStats;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

class BedwarsMatchTest extends MockServerTest {
    private static final Set<Material> RESOURCES =
            Set.of(Material.IRON_INGOT, Material.GOLD_INGOT, Material.DIAMOND, Material.EMERALD);

    private TestWorld world;
    private BedwarsManager manager;
    private GameSession session;
    private PlayerMock red;
    private PlayerMock blue;

    @BeforeEach
    void setUp() {
        server.addWorld(new TestWorld("bedwars_lobby"));
        world = new TestWorld("bedwars");
        server.addWorld(world);
        OmGames plugin = startOmGames();
        manager = readField(plugin, "bedwarsManager");
        red = server.addPlayer("Red");
        blue = server.addPlayer("Blue");
    }

    /**
     * Buys and uses everything there is, then lets the match run through all phases to its end.
     */
    @ParameterizedTest
    @EnumSource
    void wholeMatchWithEverythingUsed(BedwarsMatchEventType event) {
        List<Arena> arenas = manager.getArenas().stream().sorted((a, b) -> a.getId().compareTo(b.getId())).toList();
        Arena arena = arenas.get(event.ordinal() % arenas.size());
        buildMap(arena);
        Map<String, String> map = world.blocks();
        start(arena, event);
        assertEquals(event, session.events().getActiveMatchEvent());
        // Every rotating item is for sale.
        Set<String> rotatingItems = session.rotatingItems().rotatingItemIds;
        rotatingItems.addAll(manager.getShopConfig().getItems().keySet());

        int bought = 0;
        for (ShopItemDefinition item : manager.getShopConfig().getItems().values()) {
            giveResources(red);
            if (session.isRunning() && session.purchases().handleShopPurchase(red, item)) {
                bought++;
                useInventory(item.getId());
            }
        }
        assertTrue(bought > 40, "only " + bought + " items could be bought");
        clickThroughShops();
        session.triggerKarmaCause();
        for (int phase = 0; phase < 10 && session.isRunning(); phase++) {
            session.phases().skipNextPhase();
            tick(20 * 30);
        }
        assertFalse(session.isActive());
        tick(100);
        assertEquals(map, world.blocks());
        for (PlayerMock player : List.of(red, blue)) {
            if (player.isDead()) {
                player.respawn();
            }
            assertEquals("bedwars_lobby", player.getWorld().getName());
            assertTrue(player.getInventory().isEmpty());
        }
    }

    @Test
    void matchSettingsChangeInGame() {
        assertEquals(40, manager.getMatchEventConfig().chancePercent());
        assertEquals(100, manager.getKarmaEventConfig().maxCheckSeconds());
        assertEquals(5, manager.getMoonBigConfig().radiusMax());
        changeSetting("match-events", "chance-percent", "0");
        changeSetting("match-events", "events.sumo.weight", "7");
        changeSetting("karma-events", "check-max-seconds", "30");
        changeSetting("moon-big", "radius-max", "3");
        manager.reloadConfigs();
        assertEquals(0, manager.getMatchEventConfig().chancePercent());
        assertEquals(7, manager.getMatchEventConfig().weight(BedwarsMatchEventType.SUMO));
        assertEquals(30, manager.getKarmaEventConfig().maxCheckSeconds());
        assertEquals(3, manager.getMoonBigConfig().radiusMax());
    }

    private void changeSetting(String entryId, String label, String value) {
        BedwarsConfigService configs = manager.getConfigService();
        BedwarsConfigEntry entry = configs.entries(BedwarsConfigFile.MATCH, BedwarsConfigEntry.Kind.MATCH_SETTINGS).stream()
                .filter(candidate -> candidate.id().equals(entryId)).findFirst().orElseThrow();
        BedwarsConfigField field = configs.fields(entry).stream()
                .filter(candidate -> candidate.label().equals(label)).findFirst().orElseThrow();
        assertNull(configs.set(BedwarsConfigFile.MATCH, field, field.parse(value)));
    }

    @Test
    void lastTeamWins() {
        Arena arena = manager.getArena("Slumber");
        buildMap(arena);
        start(arena, null);
        BlockPoint bed = arena.getBeds().get(TeamColor.BLUE).head();
        red.teleport(new Location(world, bed.x() + 1.5, bed.y(), bed.z() + 0.5));
        red.simulateBlockBreak(world.getBlockAt(bed.x(), bed.y(), bed.z()));
        assertEquals(BedState.DESTROYED, session.beds().getBedState(TeamColor.BLUE));
        assertEquals(BedState.ALIVE, session.beds().getBedState(TeamColor.RED));

        blue.setKiller(red);
        blue.damage(1000, red);
        tick(200);

        assertFalse(session.isActive());
        BedwarsPlayerStats winner = manager.getStatsService().getStats(red.getUniqueId());
        BedwarsPlayerStats loser = manager.getStatsService().getStats(blue.getUniqueId());
        assertEquals(1, winner.getWins());
        assertEquals(1, winner.getFinalKills());
        assertEquals(1, winner.getBedsBroken());
        assertEquals(1, winner.getGamesPlayed());
        assertEquals(0, loser.getWins());
        assertEquals(1, loser.getFinalDeaths());
        assertEquals(1, loser.getGamesPlayed());
    }

    @Test
    void playerWithBedComesBack() {
        Arena arena = manager.getArena("Slumber");
        buildMap(arena);
        start(arena, null);
        blue.setKiller(red);
        blue.damage(1000, red);
        if (blue.isDead()) {
            blue.respawn();
        }
        tick(20 * 15);
        assertTrue(session.isRunning());
        assertFalse(session.respawns().isPendingRespawn(blue.getUniqueId()));
        assertFalse(session.respawns().isEliminated(blue.getUniqueId()));
        assertEquals(0, manager.getStatsService().getStats(red.getUniqueId()).getFinalKills());
        assertEquals(1, manager.getStatsService().getStats(red.getUniqueId()).getKills());
    }

    @Test
    void gameOfOfflinePlayerIsNotCounted() {
        Arena arena = manager.getArena("Slumber");
        buildMap(arena);
        blue.disconnect();
        start(arena, null);
        assertEquals(1, gamesPlayed(red));
        assertEquals(0, gamesPlayed(blue));

        // It counts once they really play, and only once.
        blue.reconnect();
        assertEquals(1, gamesPlayed(blue));
        blue.disconnect();
        blue.reconnect();
        tick(20);
        assertEquals(1, gamesPlayed(blue));
        assertEquals("bedwars", blue.getWorld().getName());
    }

    @Test
    void teleportingOutWithoutBedEliminatesTheTeam() {
        Arena arena = manager.getArena("Slumber");
        buildMap(arena);
        start(arena, null);
        breakBlueBed(arena);
        assertTrue(session.isRunning());
        blue.teleport(new Location(survivalWorld(), 0, 5, 0));
        assertTrue(blue.getInventory().isEmpty());
        assertFalse(session.isActive());
        assertEquals(1, manager.getStatsService().getStats(red.getUniqueId()).getWins());
        assertEquals("smp", blue.getWorld().getName());
    }

    @Test
    void bedBreaksWhilePlayerIsInAnotherWorld() {
        Arena arena = manager.getArena("Slumber");
        buildMap(arena);
        start(arena, null);
        blue.teleport(new Location(survivalWorld(), 0, 5, 0));
        assertTrue(session.isRunning());
        breakBlueBed(arena);
        assertFalse(session.isActive());
        assertEquals("smp", blue.getWorld().getName());
    }

    @Test
    void survivalItemsAreSafeAfterLeavingTheMatch() {
        Arena arena = manager.getArena("Slumber");
        buildMap(arena);
        start(arena, null);
        assertFalse(blue.getInventory().isEmpty());
        blue.teleport(new Location(survivalWorld(), 0, 5, 0));
        assertTrue(blue.getInventory().isEmpty());
        blue.getInventory().addItem(new ItemStack(Material.DIAMOND, 3));

        blue.disconnect();
        blue.reconnect();
        assertEquals("smp", blue.getWorld().getName());
        assertTrue(blue.getInventory().contains(Material.DIAMOND, 3));

        manager.endSession(session, TeamColor.RED);
        assertEquals("smp", blue.getWorld().getName());
        assertTrue(blue.getInventory().contains(Material.DIAMOND, 3));
        assertEquals("bedwars_lobby", red.getWorld().getName());
    }

    @Test
    void playerWithBedReturnsAfterTeleportingOut() {
        Arena arena = manager.getArena("Slumber");
        buildMap(arena);
        start(arena, null);
        blue.teleport(new Location(survivalWorld(), 0, 5, 0));
        blue.teleport(arena.getCenter().toLocation(world));
        assertTrue(session.isRunning());
        assertFalse(blue.getInventory().isEmpty());
        assertEquals(arena.getSpawn(TeamColor.BLUE).toVector(), blue.getLocation().toVector());
        breakBlueBed(arena);
        assertTrue(session.isRunning());

        blue.teleport(new Location(server.getWorld("bedwars_lobby"), 0, 5, 0));
        assertFalse(session.isActive());
    }

    private WorldMock survivalWorld() {
        WorldMock smp = new TestWorld("smp");
        server.addWorld(smp);
        return smp;
    }

    private int gamesPlayed(PlayerMock player) {
        return manager.getStatsService().getStats(player.getUniqueId()).getGamesPlayed();
    }

    private void breakBlueBed(Arena arena) {
        BlockPoint bed = arena.getBeds().get(TeamColor.BLUE).head();
        red.teleport(new Location(world, bed.x() + 1.5, bed.y(), bed.z() + 0.5));
        red.simulateBlockBreak(world.getBlockAt(bed.x(), bed.y(), bed.z()));
        assertEquals(BedState.DESTROYED, session.beds().getBedState(TeamColor.BLUE));
    }

    @Test
    void onlyPlacedBlocksCanBeBroken() {
        Arena arena = manager.getArena("Slumber");
        buildMap(arena);
        start(arena, null);
        Block mapBlock = world.getBlockAt(arena.getCenter().x(), arena.getCenter().y() - 1, arena.getCenter().z());
        red.teleport(mapBlock.getLocation().add(0.5, 1, 0.5));
        red.simulateBlockBreak(mapBlock);
        assertFalse(mapBlock.isEmpty());
        // Close to generators nothing can be placed.
        Block placed = mapBlock.getRelative(BlockFace.UP);
        while (session.world().isPlacementBlocked(new BlockPoint(placed.getX(), placed.getY(), placed.getZ()))) {
            assertTrue(place(red, placed, new ItemStack(Material.WHITE_WOOL)).isCancelled());
            placed = placed.getRelative(BlockFace.EAST);
        }
        assertFalse(place(red, placed, new ItemStack(Material.WHITE_WOOL)).isCancelled());
        red.simulateBlockBreak(placed);
        assertTrue(placed.isEmpty());
    }

    private void start(Arena arena, BedwarsMatchEventType event) {
        session = new GameSession(manager, arena);
        session.assignTeam(red.getUniqueId(), TeamColor.RED);
        session.assignTeam(blue.getUniqueId(), TeamColor.BLUE);
        session.setStatsEnabled(true);
        if (event == null) {
            session.events().setMatchEventRollEnabled(false);
        } else {
            session.events().setForcedMatchEvent(event);
        }
        manager.startSession(red, session);
        tick(200);
        assertTrue(session.isRunning());
    }

    /**
     * Beds, and some ground at the spawns and in the middle.
     */
    private void buildMap(Arena arena) {
        arena.getBeds().forEach((team, bed) -> {
            Block head = world.getBlockAt(bed.head().x(), bed.head().y(), bed.head().z());
            Block foot = world.getBlockAt(bed.foot().x(), bed.foot().y(), bed.foot().z());
            String facing = foot.getFace(head).name().toLowerCase(Locale.ROOT);
            String material = team.bed().getKey().toString();
            head.setBlockData(Bukkit.createBlockData(material + "[facing=" + facing + ",part=head]"));
            foot.setBlockData(Bukkit.createBlockData(material + "[facing=" + facing + ",part=foot]"));
        });
        arena.getSpawns().values().forEach(spawn -> buildGround(spawn.x(), spawn.y() - 1, spawn.z()));
        buildGround(arena.getCenter().x(), arena.getCenter().y() - 1, arena.getCenter().z());
    }

    private void buildGround(int x, int y, int z) {
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                Block block = world.getBlockAt(x + dx, y, z + dz);
                if (block.isEmpty()) {
                    block.setType(Material.END_STONE);
                }
            }
        }
    }

    private static void giveResources(PlayerMock player) {
        player.getInventory().clear();
        for (Material resource : RESOURCES) {
            for (int i = 0; i < (resource == Material.GOLD_INGOT ? 4 : 2); i++) {
                player.getInventory().addItem(new ItemStack(resource, 64));
            }
        }
    }

    private void useInventory(String itemId) {
        for (int slot = 0; slot < 36; slot++) {
            ItemStack item = red.getInventory().getItem(slot);
            if (item == null || RESOURCES.contains(item.getType())) {
                continue;
            }
            int hotbarSlot = Math.min(slot, 8);
            red.getInventory().setItem(slot, null);
            red.getInventory().setItem(hotbarSlot, item);
            red.getInventory().setHeldItemSlot(hotbarSlot);
            try {
                use(red.getInventory().getItemInMainHand());
            } catch (RuntimeException ex) {
                throw new AssertionError("Using " + itemId, ex);
            }
        }
    }

    private void use(ItemStack item) {
        Location home = red.getLocation();
        blue.teleport(home.clone().add(3, 0, 0));
        Block ground = home.clone().add(2, -1, 0).getBlock();
        call(new PlayerInteractEvent(red, Action.RIGHT_CLICK_AIR, item, null, BlockFace.SELF, EquipmentSlot.HAND));
        call(new PlayerInteractEvent(red, Action.RIGHT_CLICK_BLOCK, item, ground, BlockFace.UP, EquipmentSlot.HAND));
        call(new PlayerInteractEvent(red, Action.LEFT_CLICK_AIR, item, null, BlockFace.SELF, EquipmentSlot.HAND));
        call(new PlayerInteractEntityEvent(red, blue, EquipmentSlot.HAND));
        if (item.getType().isBlock() && !item.isEmpty()) {
            place(red, home.clone().add(5, 1, 2).getBlock(), item);
            Block second = home.clone().add(5, 2, 3).getBlock();
            place(red, second, item);
            red.simulateBlockBreak(second);
        }
        if (item.getType().isEdible() || item.getType() == Material.POTION) {
            call(new PlayerItemConsumeEvent(red, item, EquipmentSlot.HAND));
        }
        blue.damage(1, red);
        red.dropItem(true);
        tick(12);
        for (PlayerMock player : List.of(red, blue)) {
            if (player.isDead()) {
                player.respawn();
                tick(200);
            }
        }
    }

    private BlockPlaceEvent place(PlayerMock player, Block block, ItemStack item) {
        BlockState replaced = block.getState();
        block.setType(item.getType());
        BlockPlaceEvent event = new BlockPlaceEvent(block, replaced, block.getRelative(BlockFace.DOWN), item, player,
                true, EquipmentSlot.HAND);
        call(event);
        if (event.isCancelled()) {
            replaced.update(true, false);
        }
        return event;
    }

    private void clickThroughShops() {
        for (int slot = 0; slot < 54 && session.isRunning(); slot++) {
            giveResources(red);
            session.shopkeepers().openShop(red, ShopType.UPGRADES);
            clickSlot(red, slot);
            for (ShopCategoryType category : ShopCategoryType.values()) {
                giveResources(blue);
                new ShopMenu(session, manager.getShopConfig(), category, blue).open(blue);
                clickSlot(blue, slot);
            }
            tick(1);
        }
    }

    private static void clickSlot(PlayerMock player, int slot) {
        if (slot < player.getOpenInventory().getTopInventory().getSize()) {
            player.simulateInventoryClick(slot);
        }
    }

    private static void call(Event event) {
        Bukkit.getPluginManager().callEvent(event);
    }

}
