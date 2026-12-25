package krispasi.omGames.hallsofcarnage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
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
import org.bukkit.entity.Display;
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

    @Test
    void adminsCanReviveGhosts() {
        HallsSession session = start("untold_depths");
        assertTrue(session.forceBuildFloor(2));
        tick(5);
        host.performCommand("hoc revive Friend");
        assertFalse(manager.revivePlayer(friend).success());
        kill(friend);
        host.setOp(false);
        host.performCommand("hoc revive Friend");
        assertEquals(Set.of(friend.getUniqueId()), Set.copyOf(session.lives().ghostPlayers));
        host.setOp(true);
        host.performCommand("hoc revive Friend");
        assertTrue(session.lives().ghostPlayers.isEmpty());
        assertFalse(friend.isInvisible());
        assertFalse(friend.getAllowFlight());
        assertEquals(10, friend.getHealth());
        assertTrue(session.elevator().isInsideElevator(friend.getLocation()));

        // Also in time to stop a game over.
        session.monsterRuntime.clear();
        kill(host);
        int shame = session.storage().runShame;
        kill(friend);
        host.performCommand("hoc revive Friend");
        assertEquals(shame + 5, session.storage().runShame);
        tick(300);
        assertEquals(2, session.currentFloor());
        assertEquals(Set.of(host.getUniqueId()), Set.copyOf(session.lives().ghostPlayers));
    }

    @Test
    void floorsHaveTheBreakablesOfTheirLevelType() {
        HallsSession session = start("untold_depths");
        Map<String, HallsBreakableType> types = readField(manager, "breakableTypes");
        Set<String> seen = new HashSet<>();
        for (int floor = 2; floor <= session.scenario().floorCount(); floor++) {
            String levelType = session.floorDefinition(floor).levelType();
            if (!session.floorDefinition(floor).kind().equals("exploration") || !seen.add(levelType)) {
                continue;
            }
            assertTrue(session.forceBuildFloor(floor));
            Map<String, Integer> kinds = new HashMap<>();
            for (HallsBreakables.BreakableProp prop : new HashSet<>(session.breakables().breakableProps.values())) {
                kinds.merge(this.<String>field(prop, "breakMessage"), 1, Integer::sum);
            }
            int rare = 0;
            for (HallsBreakableType type : types.values()) {
                Integer count = kinds.remove(type.breakMessage());
                if (type.rarity().equals("rare")) {
                    rare += count == null ? 0 : count;
                } else {
                    assertEquals(type.levelType().equals(levelType), count != null, levelType + " " + type.id());
                }
            }
            assertEquals(1, rare, levelType);
            assertTrue(kinds.isEmpty(), levelType + " " + kinds);
        }
        assertEquals(9, seen.size());
    }

    /** Pits, bridges and walls must leave a way to everything. Pits may not even block it together. */
    @Test
    void everythingOnAFloorCanBeReached() {
        HallsSession session = start("untold_depths");
        Map<String, Integer> floors = new HashMap<>();
        for (int floor = 2; floor <= session.scenario().floorCount(); floor++) {
            if (session.floorDefinition(floor).kind().equals("exploration")) {
                // The last floor of each type is the largest.
                floors.put(session.floorDefinition(floor).levelType(), floor);
            }
        }
        assertEquals(9, floors.size());
        HallsExplorationGenerator.Cell start =
                new HallsExplorationGenerator.Cell(session.origin().x(), session.elevator().elevatorFrontZ(1));
        floors.forEach((type, floor) -> {
            for (int round = 0; round < 2; round++) {
                assertTrue(session.forceBuildFloor(floor));
                Set<HallsExplorationGenerator.Cell> walkable = field(field(session, "trapRuntime"), "floorWalkableCells");
                Set<HallsExplorationGenerator.Cell> reachable = new HashSet<>(Set.of(start));
                Deque<HallsExplorationGenerator.Cell> queue = new ArrayDeque<>(reachable);
                while (!queue.isEmpty()) {
                    HallsExplorationGenerator.Cell cell = queue.remove();
                    for (BlockFace face : List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)) {
                        HallsExplorationGenerator.Cell next =
                                new HallsExplorationGenerator.Cell(cell.x() + face.getModX(), cell.z() + face.getModZ());
                        if (walkable.contains(next) && reachable.add(next)) {
                            queue.add(next);
                        }
                    }
                }
                assertEquals(walkable.size(), reachable.size(), type + " has cells that nobody can reach");
                for (HallsExplorationGenerator.Cell cell : walkable) {
                    assertFalse(Math.abs(cell.x() - session.origin().x()) <= HallsElevator.ELEVATOR_OUTER_RADIUS
                            && Math.abs(cell.z() - session.origin().z()) <= HallsElevator.ELEVATOR_OUTER_RADIUS,
                            type + " has a corridor through the elevator");
                }
            }
        });
    }

    @Test
    void lockerIsSharedByEveryoneWhoOpensIt() {
        HallsSession session = start("untold_depths");
        int camp = 2;
        while (!session.floorDefinition(camp).kind().equals("camp")) {
            camp++;
        }
        session.saver().savedCampStates.put(session.saver().sharedCampStateKey(), List.of(new HallsCampRuntime.PlotState(
                2, "storage_locker", 1, 0, 0, new ItemStack[]{new ItemStack(Material.DIAMOND)})));
        assertTrue(session.forceBuildFloor(camp));
        Inventory first = openLocker(session, host);
        Inventory second = openLocker(session, friend);
        first.setItem(0, null);
        assertNull(second.getItem(0));
        second.setItem(1, new ItemStack(Material.EMERALD, 2));

        // A save while it is open has what is really in it.
        session.saver().save("test");
        ItemStack[] saved = session.saver().savedCampStates.get(session.saver().sharedCampStateKey()).stream()
                .filter(plot -> plot.plotId() == 2).findFirst().orElseThrow().storageContents();
        assertNull(saved[0]);
        assertEquals(2, saved[1].getAmount());

        // Leaving the floor closes it, so nothing can be taken out afterwards.
        assertTrue(session.forceBuildFloor(2));
        assertTrue(host.getOpenInventory().getTopInventory() != first);
        assertTrue(friend.getOpenInventory().getTopInventory() != first);
    }

    private Inventory openLocker(HallsSession session, PlayerMock player) {
        clickBuilding(session, player);
        player.simulateInventoryClick(13);
        return player.getOpenInventory().getTopInventory();
    }

    private void clickBuilding(HallsSession session, PlayerMock player) {
        HallsCampRuntime camp = field(session, "campRuntime");
        assertTrue(camp.handleInteract(player, Bukkit.getEntity(this.<UUID>field(plot(session), "interactionId"))));
    }

    private Object plot(HallsSession session) {
        return this.<Map<Integer, Object>>field(field(session, "campRuntime"), "plotsById").get(2);
    }

    @Test
    void farmHarvestNeedsRoomForEverything() {
        HallsSession session = start("untold_depths");
        buildCamp(session, "carrot_farm", 3, 3);
        ItemStack filler = new ItemStack(Material.STONE, 64);
        for (int slot = 0; slot < 8; slot++) {
            host.getInventory().setItem(slot, filler);
        }
        // Level 3 gives two carrots, and there is only one free slot.
        host.getInventory().setItem(8, null);
        harvest(session);
        assertNull(host.getInventory().getItem(8));
        assertEquals(3, this.<Integer>field(plot(session), "harvestRemaining"));

        host.getInventory().setItem(7, null);
        harvest(session);
        assertNotNull(host.getInventory().getItem(7));
        assertNotNull(host.getInventory().getItem(8));
        assertEquals(2, this.<Integer>field(plot(session), "harvestRemaining"));
    }

    private void harvest(HallsSession session) {
        clickBuilding(session, host);
    }

    private void buildCamp(HallsSession session, String building, int level, int uses) {
        int camp = 2;
        while (!session.floorDefinition(camp).kind().equals("camp")) {
            camp++;
        }
        session.saver().savedCampStates.put(session.saver().sharedCampStateKey(),
                List.of(new HallsCampRuntime.PlotState(2, building, level, uses, 0, new ItemStack[0])));
        assertTrue(session.forceBuildFloor(camp));
    }

    /** The trap damage cooldown once saved players who fell into a pit right after another trap hit them. */
    @Test
    void pitKillsRightAfterAnotherTrap() {
        HallsSession session = start("untold_depths");
        assertTrue(session.forceBuildFloor(2));
        Object traps = field(session, "trapRuntime");
        this.<Map<UUID, Long>>field(traps, "trapDamageCooldowns").put(host.getUniqueId(), System.currentTimeMillis() + 60_000);
        Location pit = new Location(world, session.origin().x(), session.origin().y() - 9, session.origin().z() + 20);
        host.teleport(pit);
        assertTrue(((HallsSessionTrapRuntime) traps).handlePlayerMove(host, true));
        // On a real server they become a ghost instead, the mock does not calculate the final damage.
        assertTrue(host.isDead());
    }

    @Test
    void homingMineGivesTimeToRun() {
        HallsSession session = start("untold_depths");
        Object traps = field(session, "trapRuntime");
        List<Object> placed = field(traps, "traps");
        int bunker = 2;
        while (!session.floorDefinition(bunker).levelType().equals("bunker")) {
            bunker++;
        }
        for (int attempt = 0; attempt < 20 && placed.stream().noneMatch(this::isHomingMine); attempt++) {
            assertTrue(session.forceBuildFloor(bunker));
        }
        Object mine = placed.stream().filter(this::isHomingMine).findFirst().orElseThrow();
        placed.removeIf(trap -> trap != mine);
        Location place = new Location(world, this.<Integer>field(mine, "x") + 0.5, session.origin().y(),
                this.<Integer>field(mine, "z") + 0.5);
        // Nothing else may hurt anyone here.
        session.monsterRuntime.clear();
        friend.teleport(session.elevator().elevatorSpawnLocation());
        host.teleport(place);
        host.setHealth(20);
        tick(35);
        assertTrue(placed.contains(mine));
        assertEquals(20, host.getHealth());
        tick(20);
        assertFalse(placed.contains(mine));
        assertTrue(host.getHealth() < 20 || session.lives().ghostPlayers.contains(host.getUniqueId()));
    }

    private boolean isHomingMine(Object trap) {
        return field(trap, "kind") == HallsSessionTrapRuntime.TrapKind.HOMING_MINE;
    }

    @Test
    void enragedBossStopsItsAttackChain() {
        HallsSession session = start("untold_depths");
        Entity hitbox = startBossFight(session);
        List<String> attacks = new ArrayList<>();
        session.bossRuntime.continueAttack(() -> attacks.add("normal"), 5);
        tick(6);
        assertEquals(List.of("normal"), attacks);

        session.bossRuntime.continueAttack(() -> attacks.add("interrupted"), 5);
        Object boss = field(session.bossRuntime, "activeBoss");
        session.bossRuntime.handleAttack(host, hitbox, this.<Double>field(boss, "maxHealth") * 0.95);
        assertTrue(this.<Boolean>field(boss, "enraged"));
        tick(6);
        assertEquals(List.of("normal"), attacks);
    }

    /** Runs whole fights and looks at the boss every tick, with every attack of both bosses in both phases. */
    @ParameterizedTest
    @CsvSource({"overdrive_spawner, 3", "archaic_guard, 7"})
    void bossFightLooksRight(String bossId, int attackCount) {
        HallsSession session = start("untold_depths");
        Entity hitbox = startBossFight(session, bossId);
        Object boss = field(session.bossRuntime, "activeBoss");
        Location base = field(boss, "location");
        double maxHealth = this.<Double>field(boss, "maxHealth");
        List<UUID> displays = field(boss, "displayIds");
        for (boolean enraged : new boolean[]{false, true}) {
            if (enraged) {
                clearMinions(boss);
                assertTrue(session.bossRuntime.handleAttack(friend, hitbox, maxHealth * 0.6).damaged());
                tick(50);
            }
            Set<Object> seen = new HashSet<>();
            double lastHeight = Bukkit.getEntity(displays.getFirst()).getLocation().getY();
            for (int i = 0; i < 12_000 && seen.size() < attackCount; i++) {
                revive(session, host);
                revive(session, friend);
                Object attack = field(boss, "lastAttack");
                if (attack != null) {
                    seen.add(attack);
                }
                for (UUID minion : Set.copyOf(this.<Map<UUID, String>>field(boss, "minions").keySet())) {
                    Entity entity = Bukkit.getEntity(minion);
                    if (entity != null && entity.getTicksLived() <= 1) {
                        double distance = Math.hypot(entity.getX() - base.getX(), entity.getZ() - base.getZ());
                        assertTrue(distance > 2.0, "minion inside of the boss at " + distance);
                    }
                }
                if (i % 100 == 0) {
                    clearMinions(boss);
                }
                tick(1);
                double height = Bukkit.getEntity(displays.getFirst()).getLocation().getY();
                assertTrue(Math.abs(height - lastHeight) < 1.6, attack + " jumps from " + lastHeight + " to " + height);
                for (int part = 0; part < Math.min(5, displays.size()); part++) {
                    Location location = Bukkit.getEntity(displays.get(part)).getLocation();
                    assertEquals(Bukkit.getEntity(displays.getFirst()).getLocation(), location, "part " + part + " came off");
                }
                for (UUID shulkerId : this.<Set<UUID>>field(field(boss, "body"), "shulkers")) {
                    Entity carrier = Bukkit.getEntity(shulkerId).getVehicle();
                    assertNotNull(carrier, "the boss lost its collision");
                    assertTrue(Math.abs(carrier.getLocation().getX() - hitbox.getLocation().getX()) < 1.5);
                }
                assertTrue(height - base.getY() < 7.5, attack + " goes through the ceiling");
                // It moves right after it was drawn, so it can be one tick behind.
                assertTrue(hitbox.getLocation().distance(base) < 6.0);
                lastHeight = height;
            }
            assertEquals(attackCount, seen.size(), "attacks seen: " + seen);
        }
        clearMinions(boss);
        session.bossRuntime.handleAttack(host, hitbox, 100_000);
        tick(100);
        assertTrue(session.bossRuntime.exitUnlocked());
        assertEquals(List.of(), world.getEntities().stream()
                .filter(entity -> entity.getScoreboardTags().contains("omgames_hoc_boss")).toList());
    }

    @Test
    void bossHealthGrowsWithThePlayersWhoAreThere() {
        HallsSession session = start("untold_depths");
        Object boss = field(session.bossRuntime, "activeBoss");
        assertNull(boss);
        startBossFight(session, "archaic_guard");
        boss = field(session.bossRuntime, "activeBoss");
        assertEquals(500 * 1.7, this.<Double>field(boss, "maxHealth"), 0.01);
        assertEquals(this.<Double>field(boss, "maxHealth"), this.<Double>field(boss, "health"), 0.01);
    }

    /** An arrow that explodes hits the boss twice at once. */
    @Test
    void explosionsHurtTheBossOnTopOfTheDirectHit() {
        HallsSession session = start("untold_depths");
        Entity hitbox = startBossFight(session, "archaic_guard");
        Object boss = field(session.bossRuntime, "activeBoss");
        double health = this.<Double>field(boss, "health");
        assertTrue(session.bossRuntime.handleAttack(host, hitbox, 10).damaged());
        assertTrue(session.bossRuntime.handleAreaDamage(host, hitbox.getLocation(), 3, 4));
        assertFalse(session.bossRuntime.handleAreaDamage(host, hitbox.getLocation(), 3, 4));
        assertEquals(health - 14, this.<Double>field(boss, "health"), 0.01);
    }

    @Test
    void proximityMineBeepsFirst() {
        HallsSession session = start("untold_depths");
        assertTrue(session.forceBuildFloor(2));
        List<Object> placed = field(session.trapRuntime, "traps");
        placed.clear();
        HallsExplorationGenerator.Cell cell = this.<Set<HallsExplorationGenerator.Cell>>field(session, "activeFloorMapCells")
                .stream().filter(candidate -> session.trapRuntime.placeBossTrap(
                        new Location(world, candidate.x() + 0.5, session.origin().y(), candidate.z() + 0.5), "proximity_mine"))
                .findFirst().orElseThrow();
        host.teleport(new Location(world, cell.x() + 0.5, session.origin().y(), cell.z() + 0.5));
        tick(15);
        assertEquals(1, placed.size());
        assertEquals(20, host.getHealth());
        tick(10);
        assertEquals(0, placed.size());
        assertTrue(host.getHealth() < 20);
    }

    /** The server goes down without a word, so nothing of the run is cleaned up. */
    @Test
    void floorOfACrashedRunIsRemoved() throws IOException {
        HallsSession session = start("untold_depths");
        Block old = world.getBlockAt(session.origin().x() + 3, session.origin().y(), session.origin().z() + 30);
        assertTrue(session.forceBuildFloor(2));
        tick(25);
        assertTrue(old.getChunk().isLoaded());
        java.nio.file.Path journals = manager.getDataFolder().toPath().resolve("unfinished-floors");
        java.nio.file.Path copy = Files.createTempDirectory("journal");
        List<java.nio.file.Path> files;
        try (var paths = Files.list(journals)) {
            files = paths.toList();
        }
        assertEquals(1, files.size());
        int blocks = countBlocks(session);
        assertTrue(blocks > 1000);

        int chunkLines = (int) Files.readAllLines(files.getFirst()).stream().filter(line -> line.startsWith("chunk")).count();
        assertTrue(chunkLines > 4);
        Files.copy(files.getFirst(), copy.resolve("floor.txt"));
        List<HallsFloorJournal.Repair> repairs = HallsFloorJournal.repairAll(readField(manager, "plugin"), manager.getDataFolder(), world);
        assertEquals(session.origin(), repairs.getFirst().origin());
        for (int i = 0; i < 2000 && !repairs.getFirst().done(); i++) {
            tick(1);
        }
        assertTrue(repairs.getFirst().done());
        assertEquals(0, countBlocks(session));
        assertFalse(Files.exists(files.getFirst()));
    }

    private int countBlocks(HallsSession session) {
        int blocks = 0;
        for (int x = -60; x <= 60; x++) {
            for (int z = -60; z <= 60; z++) {
                for (int y = -2; y <= 5; y++) {
                    if (!world.getBlockAt(session.origin().x() + x, session.origin().y() + y, session.origin().z() + z).getType().isAir()) {
                        blocks++;
                    }
                }
            }
        }
        return blocks;
    }

    private void clearMinions(Object boss) {
        for (UUID minion : Set.copyOf(this.<Map<UUID, String>>field(boss, "minions").keySet())) {
            Entity entity = Bukkit.getEntity(minion);
            if (entity != null) {
                entity.remove();
            }
        }
    }

    /** The client plays the last movement again when it gets a new start without a new transformation. */
    @Test
    void restingDisplaysAreLeftAlone() {
        HallsSession session = start("untold_depths");
        startBossFight(session, "archaic_guard");
        Object boss = field(session.bossRuntime, "activeBoss");
        tick(30);
        Display core = (Display) Bukkit.getEntity(this.<List<UUID>>field(boss, "displayIds").get(1));
        core.setInterpolationDelay(77);
        tick(20);
        assertEquals(77, core.getInterpolationDelay());
        assertEquals(host.getWorld(), core.getWorld());
    }

    @Test
    void playersDoNotBlockEachOthersBossHits() {
        HallsSession session = start("untold_depths");
        Entity hitbox = startBossFight(session, "archaic_guard");
        Object boss = field(session.bossRuntime, "activeBoss");
        double health = this.<Double>field(boss, "health");
        assertTrue(session.bossRuntime.handleAttack(host, hitbox, 10).damaged());
        assertFalse(session.bossRuntime.handleAttack(host, hitbox, 10).damaged());
        assertTrue(session.bossRuntime.handleAttack(friend, hitbox, 10).damaged());
        assertEquals(health - 20, this.<Double>field(boss, "health"), 0.01);
    }

    @Test
    void crateOfADeadCarrierStaysOnTheFloor() {
        HallsSession session = start("untold_depths");
        assertTrue(session.forceBuildFloor(2));
        HallsResearchCrates crates = session.researchCrates();
        for (int floor = 3; crates.researchCrate == null; floor++) {
            assertTrue(session.forceBuildFloor(floor));
        }
        HallsResearchCrates.CrateBlock block = crates.researchCrate.blocks().iterator().next();
        host.teleport(new Location(world, block.x() + 0.5, session.origin().y(), block.z() + 0.5));
        assertTrue(crates.handleResearchCrateBlockInteract(host, world.getBlockAt(block.x(), block.y(), block.z())));
        assertTrue(crates.isResearchCrateCarrier(host));
        assertNull(crates.researchCrate);
        kill(host);
        assertFalse(crates.isResearchCrateCarrier(host));
        assertNotNull(crates.researchCrate);
    }

    private Entity startBossFight(HallsSession session) {
        return startBossFight(session, "");
    }

    /** Without an id, the first boss of the scenario. */
    private Entity startBossFight(HallsSession session, String bossId) {
        int floor = 2;
        while (session.floorDefinition(floor).boss().isBlank() || !session.floorDefinition(floor).boss().contains(bossId)) {
            floor++;
        }
        assertTrue(session.forceBuildFloor(floor));
        Entity hitbox = Bukkit.getEntity(this.<UUID>field(field(session.bossRuntime, "activeBoss"), "hitboxId"));
        host.teleport(hitbox.getLocation().add(3, 0, 0));
        friend.teleport(session.elevator().elevatorSpawnLocation());
        assertTrue(session.breakables().handleBreakableAttack(host, hitbox));
        // The totem sinks into the ground first.
        tick(42);
        assertFalse(this.<Boolean>field(field(session.bossRuntime, "activeBoss"), "waking"));
        return hitbox;
    }

    @Test
    void nobodyIsLeftOutsideOfABossFight() {
        HallsSession session = start("untold_depths");
        Entity hitbox = startBossFight(session);
        assertTrue(friend.getLocation().distance(hitbox.getLocation()) < 30);
        assertFalse(session.elevator().isInsideElevator(friend.getLocation()));
        // The same for someone who reconnects at the elevator during the fight.
        friend.teleport(session.elevator().elevatorSpawnLocation());
        tick(30);
        assertFalse(session.elevator().isInsideElevator(friend.getLocation()));

        // The elevator only works after the arena has opened again.
        assertFalse(session.bossRuntime.exitUnlocked());
        host.setHealth(20);
        session.bossRuntime.handleAttack(host, hitbox, 100_000);
        assertFalse(session.bossRuntime.exitUnlocked());
        tick(70);
        assertTrue(session.bossRuntime.exitUnlocked());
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
        assertTrue(kind.equals("combat") ? ticks > 5 : ticks >= 100, "opened after " + ticks);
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
