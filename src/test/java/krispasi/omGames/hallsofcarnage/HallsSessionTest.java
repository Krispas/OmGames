package krispasi.omGames.hallsofcarnage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import krispasi.omGames.MockServerTest;
import krispasi.omGames.OmGames;
import krispasi.omGames.TestWorld;
import krispasi.omGames.storage.YamlFiles;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

class HallsSessionTest extends MockServerTest {
    private TestWorld world;
    private HallsOfCarnageManager manager;
    private PlayerMock host;
    private PlayerMock friend;

    @BeforeEach
    void setUp() {
        world = new TestWorld("om:halls_of_carnage");
        server.addWorld(world);
        OmGames plugin = startOmGames();
        manager = readField(plugin, "hallsOfCarnageManager");
        host = addLobbyPlayer("Host");
        friend = addLobbyPlayer("Friend");
    }

    /**
     * Builds every floor and runs through some of its rooms, into traps and monsters, using all items on the way.
     */
    @ParameterizedTest
    @CsvSource({"untold_depths, 40", "dammed_corridors, 20", "endless_mixed, 10", "endless_base_game, 10"})
    void everyFloorIsPlayable(String scenario, int floors) {
        HallsSession session = start(scenario);
        List<String> items = new ArrayList<>(this.<Map<String, HallsItemType>>field(manager, "itemTypes").keySet());
        Random random = new Random(floors);
        Collections.shuffle(items, random);
        int nextItem = 0;
        for (int floor = 2; floor <= floors; floor++) {
            String place = scenario + " floor " + floor;
            assertTrue(session.forceBuildFloor(floor), place);
            assertEquals(session.activeTargetRooms(), session.activeGeneratedRooms(), place + " misses rooms");
            Set<HallsExplorationGenerator.Cell> walkable = field(session, "activeFloorMapCells");
            List<HallsExplorationGenerator.Cell> cells = new ArrayList<>(walkable);
            Collections.shuffle(cells, random);
            for (int step = 0; step < 10; step++) {
                PlayerMock player = step % 3 == 2 ? friend : host;
                Location target = cells.isEmpty()
                        ? new Location(world, session.origin().x() + step, session.origin().y(), session.origin().z() + 8)
                        : new Location(world, cells.get(step).x() + 0.5, session.origin().y(), cells.get(step).z() + 0.5);
                String item = items.get(nextItem++ % items.size());
                try {
                    revive(session, player);
                    player.simulatePlayerMove(target);
                    player.teleport(target);
                    useItem(player, item);
                    touchEverything(player);
                    tick(15);
                } catch (RuntimeException ex) {
                    throw new AssertionError(place + " at " + target + " with " + item, ex);
                }
            }
        }
        assertTrue(manager.stopSession(String.valueOf(session.id())).success());
        tick(20);
        assertEquals(List.of(), world.getEntities().stream().filter(entity -> !(entity instanceof Player)).toList());
    }

    @Test
    void elevatorBringsEveryoneToTheNextFloor() throws InterruptedException {
        HallsSession session = start("untold_depths");
        session.storage().addStoredScrap("wood_scrap", 1000);
        Block button = world.getBlockAt(session.elevator().elevatorMachineInnerX(), session.origin().y() + 1, session.origin().z());
        assertTrue(session.elevator().handleElevatorButton(host, button));
        for (int i = 0; i < 4000 && (session.currentFloor() < 2 || session.isTransitioning()); i++) {
            tick(1);
            // The floor is planned on another thread.
            Thread.sleep(1);
        }
        assertEquals(2, session.currentFloor());
        assertFalse(session.isTransitioning());
        assertEquals(session.activeTargetRooms(), session.activeGeneratedRooms());
    }

    @Test
    void runContinuesFromItsSave() {
        HallsSession session = start("untold_depths");
        session.storage().addStoredScrap("iron_scrap", 7);
        assertTrue(manager.giveItem(host, anyWeapon(), 1).success());
        assertTrue(session.forceBuildFloor(5));
        List<String> hotbar = hotbar(host);
        assertFalse(hotbar.isEmpty());
        Set<String> unlocked = Set.copyOf(session.storage().unlockedResearch);
        assertTrue(manager.leaveSession(host).success());
        tick(20);
        assertTrue(hotbar(host).isEmpty());

        HallsSession loaded = load();
        assertEquals(5, loaded.currentFloor());
        assertEquals(7, loaded.storage().ironScrap);
        assertEquals(unlocked, loaded.storage().unlockedResearch);
        assertEquals(hotbar, hotbar(host));
    }

    @Test
    void gearOfDisconnectedPlayerIsSaved() {
        HallsSession session = start("untold_depths");
        assertTrue(manager.giveItem(friend, anyWeapon(), 1).success());
        List<String> hotbar = hotbar(friend);
        friend.disconnect();
        tick(5);
        session.saver().save("test");
        assertTrue(manager.stopSession(String.valueOf(session.id())).success());
        friend.reconnect();
        tick(5);
        friend.teleport(manager.getLobbySpawn());
        load();
        assertEquals(hotbar, hotbar(friend));
    }

    @Test
    void easySavesOfOlderVersionsStayEasy() throws IOException {
        HallsSession session = start("untold_depths");
        session.saver().save("test");
        assertTrue(manager.stopSession(String.valueOf(session.id())).success());
        HallsSaveData save = manager.savesFor(host).getFirst();
        YamlConfiguration yaml = YamlFiles.loadForEdit(save.file());
        yaml.set("difficulty.id", "easy");
        yaml.set("difficulty.multiplier", 1.0);
        YamlFiles.save(yaml, save.file());
        assertEquals(0.85, this.<Double>field(load(), "difficultyMultiplier"));
    }

    @Test
    void damagedSaveIsNotLoaded() throws IOException {
        HallsSession session = start("untold_depths");
        session.saver().save("test");
        HallsSaveData save = manager.savesFor(host).getFirst();
        Files.writeString(save.file().toPath(), "scenario: untold_depths\nhost: nobody\nparticipants: []\n");
        assertNull(HallsSaveData.load(save.file()));
        assertTrue(manager.savesFor(host).isEmpty());
    }

    @Test
    void everyoneDyingStartsOver() {
        HallsSession session = start("untold_depths");
        assertTrue(session.forceBuildFloor(2));
        tick(5);
        kill(host);
        Set<UUID> ghosts = session.lives().ghostPlayers;
        assertEquals(Set.of(host.getUniqueId()), Set.copyOf(ghosts));
        tick(300);
        assertEquals(2, session.currentFloor());
        kill(friend);
        tick(300);
        assertEquals(1, session.currentFloor());
        assertTrue(ghosts.isEmpty());
    }

    /** Camp and boss floors are built over several ticks on the way down, and at once by commands and loaded saves. */
    @ParameterizedTest
    @CsvSource({"camp, untold_depths", "camp, dammed_corridors", "combat, untold_depths", "combat, dammed_corridors"})
    void stagedFloorLooksLikeTheInstantOne(String kind, String scenario) {
        HallsSession session = start(scenario);
        int floor = 2;
        while (!session.floorDefinition(floor).kind().equals(kind) || kind.equals("combat") && session.floorDefinition(floor).boss().isBlank()) {
            floor++;
        }
        session.saver().savedCampStates.put(session.saver().sharedCampStateKey(), List.of(campBuilding()));
        assertTrue(session.forceBuildFloor(floor));
        Map<String, String> expected = world.blocks();
        int entities = world.getEntities().size();
        // An exploration floor in between, larger than the next one.
        assertTrue(session.forceBuildFloor(2));
        session.transitioning = true;
        session.builder().startStagedFloorBuild(floor);
        int ticks = 0;
        while (session.isTransitioning()) {
            tick(1);
            if (++ticks == 3) {
                // Saving a half-built camp must not lose the buildings in it.
                session.saver().save("test");
                assertTrue(hasCampBuilding(session));
            }
            assertTrue(ticks <= 1000);
        }
        assertTrue(ticks >= 100);
        assertEquals(floor, session.currentFloor());
        assertEquals(expected, world.blocks());
        assertEquals(entities, world.getEntities().size());
        session.saver().save("test");
        assertTrue(hasCampBuilding(session));
    }

    private boolean hasCampBuilding(HallsSession session) {
        return session.saver().savedCampStates.get(session.saver().sharedCampStateKey()).stream()
                .anyMatch(plot -> plot.buildingId().equals(campBuilding().buildingId()));
    }

    private HallsCampRuntime.PlotState campBuilding() {
        Map<String, HallsBuildingType> buildings = field(manager, "buildingTypes");
        String building = buildings.keySet().stream().filter(id -> !id.equals("camp_station")).sorted().findFirst().orElseThrow();
        return new HallsCampRuntime.PlotState(2, building, 1, 0, 0, new ItemStack[0]);
    }

    private HallsSession start(String scenario) {
        HallsOfCarnageManager.Result result = manager.startScenario(host, scenario, List.of(host, friend));
        assertTrue(result.success(), result.message());
        return activeSession();
    }

    private HallsSession load() {
        HallsOfCarnageManager.Result result = manager.startLoadedSave(host, manager.savesFor(host).getFirst());
        assertTrue(result.success(), result.message());
        return activeSession();
    }

    private HallsSession activeSession() {
        Map<Integer, HallsSession> sessions = field(manager, "activeSessions");
        HallsSession session = sessions.values().iterator().next();
        assertNotNull(session);
        return session;
    }

    private PlayerMock addLobbyPlayer(String name) {
        PlayerMock player = server.addPlayer(name);
        player.teleport(manager.getLobbySpawn());
        return player;
    }

    private String anyWeapon() {
        Map<String, HallsItemType> items = field(manager, "itemTypes");
        return items.keySet().stream().filter(id -> id.endsWith("sword")).sorted().findFirst().orElseThrow();
    }

    private static List<String> hotbar(PlayerMock player) {
        List<String> items = new ArrayList<>();
        for (int slot = 0; slot < 9; slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (item != null && !item.isEmpty()) {
                String id = item.getPersistentDataContainer().get(OmGames.key("hoc_item_id"), PersistentDataType.STRING);
                items.add(slot + ": " + item.getAmount() + " " + item.getType() + " " + id);
            }
        }
        return items;
    }

    private void revive(HallsSession session, PlayerMock player) {
        session.lives().ghostPlayers.clear();
        if (player.isDead()) {
            player.respawn();
        }
        player.setHealth(20);
        player.getInventory().clear();
    }

    private void useItem(PlayerMock player, String itemId) {
        manager.giveItem(player, itemId, 1);
        for (int slot = 0; slot < 9; slot++) {
            if (player.getInventory().getItem(slot) != null) {
                player.getInventory().setHeldItemSlot(slot);
            }
        }
        ItemStack item = player.getInventory().getItemInMainHand();
        Block ground = player.getLocation().add(1, -1, 0).getBlock();
        call(new PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR, item, null, BlockFace.SELF, EquipmentSlot.HAND));
        call(new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, item, ground, BlockFace.UP, EquipmentSlot.HAND));
        if (item.getType() != Material.AIR && item.getType().isEdible()) {
            call(new PlayerItemConsumeEvent(player, item, EquipmentSlot.HAND));
        }
        player.dropItem(true);
    }

    private void touchEverything(PlayerMock player) {
        for (Entity entity : List.copyOf(world.getNearbyEntities(player.getLocation(), 6, 4, 6))) {
            if (entity instanceof Player) {
                continue;
            }
            call(new PlayerInteractEntityEvent(player, entity, EquipmentSlot.HAND));
            Inventory menu = player.getOpenInventory().getTopInventory();
            for (int slot = 0; slot < menu.getSize(); slot += 4) {
                player.simulateInventoryClick(slot);
            }
            player.closeInventory();
            if (entity instanceof LivingEntity monster && !(entity instanceof ArmorStand)) {
                monster.damage(5, player);
            }
        }
    }

    private static void kill(PlayerMock player) {
        EntityDamageEvent event = new EntityDamageEvent(player, EntityDamageEvent.DamageCause.CUSTOM,
                DamageSource.builder(DamageType.GENERIC).build(), 1000);
        call(event);
        assertTrue(event.isCancelled());
    }

    private static void call(Event event) {
        Bukkit.getPluginManager().callEvent(event);
    }

    private <T> T field(Object owner, String name) {
        return readField(owner, name);
    }
}
