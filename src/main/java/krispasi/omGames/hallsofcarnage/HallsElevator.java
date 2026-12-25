package krispasi.omGames.hallsofcarnage;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * The elevator: its room, doors, button, chest and waypoint.
 */
final class HallsElevator {
    static final int ELEVATOR_INNER_RADIUS = 2;
    static final int ELEVATOR_OUTER_RADIUS = 3;
    static final BlockFace ELEVATOR_FRONT_FACE = BlockFace.NORTH;
    private static final long LEFT_BEHIND_MODIFIER_DELAY_TICKS = 100L;
    private static final String ELEVATOR_WAYPOINT_TAG = "omgames_hoc_elevator_waypoint";

    private final HallsSession session;
    private final JavaPlugin plugin;
    private final HallsScenario scenario;
    private final World world;
    private final HallsConfig.BlockPoint origin;
    private final File dataFolder;
    private final Map<String, HallsLevelType> levelTypes;
    private final Set<UUID> participants;
    ItemStack[] elevatorChestContents = new ItemStack[27];
    boolean elevatorChestSnapshotLocked;
    boolean completingScenario;
    Location startRoomSpawn;
    UUID elevatorWaypointId;

    HallsElevator(HallsSession session) {
        this.session = session;
        this.plugin = session.plugin;
        this.scenario = session.scenario;
        this.world = session.world;
        this.origin = session.origin;
        this.dataFolder = session.dataFolder;
        this.levelTypes = session.levelTypes;
        this.participants = session.participants;
    }

    public boolean handleElevatorButton(Player player, Block block) {
        if (!session.running || player == null || block == null || !player.getWorld().equals(world)) {
            return false;
        }
        if (session.lives().ghostPlayers.contains(player.getUniqueId())) {
            player.sendMessage(Component.text("Ghosts cannot operate the elevator.", NamedTextColor.GRAY));
            return true;
        }
        if (block.getX() != elevatorMachineInnerX()
                || block.getY() != origin.y() + 1
                || block.getZ() != origin.z()) {
            return false;
        }
        if (session.builder().isCurrentFloorBoss() && !session.bossRuntime.exitUnlocked()) {
            player.sendMessage(Component.text("The elevator will not descend until the boss is defeated.", NamedTextColor.RED));
            return true;
        }
        if (session.transitioning) {
            player.sendMessage(Component.text("The elevator is already moving.", NamedTextColor.YELLOW));
        } else if (session.currentFloor < scenario.floorCount()) {
            int quota = currentCoinQuota();
            if (player.getGameMode() != GameMode.CREATIVE) {
                if (session.storage().coins < quota) {
                    player.sendMessage(Component.text("The elevator needs " + quota + " coins. Current: " + session.storage().coins + ".",
                            NamedTextColor.YELLOW));
                    return true;
                }
                session.storage().coins = Math.max(0, session.storage().coins - quota);
            }
            if (session.isCurrentFloorCamp()) {
                session.campRuntime.closeOpenViewers(participants);
            }
            closeOpenElevatorChestViewers();
            captureElevatorChestContents();
            removeElevatorCompasses();
            elevatorChestSnapshotLocked = true;
            if (session.isCurrentFloorCamp()) {
                session.lives().captureLastCampCheckpoint();
            }
            boolean leftBehind = session.lives().markLeftBehindPlayersAsGhosts();
            session.saver().save("floor-leave");
            session.transitioning = true;
            openElevatorDoors();
            world.playSound(block.getLocation(), Sound.BLOCK_IRON_DOOR_OPEN, 0.9f, 0.7f);
            player.sendMessage(Component.text("The elevator begins its descent.", NamedTextColor.DARK_RED));
            startElevatorTransition(session.currentFloor + 1, leftBehind);
        } else {
            completeScenarioFromElevator(player, block);
        }
        return true;
    }

    private void completeScenarioFromElevator(Player player, Block block) {
        if (completingScenario) {
            player.sendMessage(Component.text("Scenario completion is already being recorded.", NamedTextColor.YELLOW));
            return;
        }
        int quota = currentCoinQuota();
        if (player.getGameMode() != GameMode.CREATIVE) {
            if (session.storage().coins < quota) {
                player.sendMessage(Component.text("The elevator needs " + quota + " coins. Current: " + session.storage().coins + ".",
                        NamedTextColor.YELLOW));
                return;
            }
            session.storage().coins = Math.max(0, session.storage().coins - quota);
        }
        completingScenario = true;
        if (session.isCurrentFloorCamp()) {
            session.campRuntime.closeOpenViewers(participants);
        }
        closeOpenElevatorChestViewers();
        captureElevatorChestContents();
        removeElevatorCompasses();
        elevatorChestSnapshotLocked = true;
        session.saver().save("scenario-complete");
        openElevatorDoors();
        world.playSound(block.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 0.9f);
        int finalShame = session.storage().adjustedCompletionShame();
        for (UUID playerId : participants) {
            Player participant = Bukkit.getPlayer(playerId);
            if (participant != null && participant.getWorld().equals(world)) {
                participant.sendTitle("Scenario Complete", scenario.name(), 10, 80, 20);
                participant.sendMessage(Component.text("Completed " + scenario.name() + " on " + session.hud().displayDifficulty(session.difficultyId) + ".",
                        NamedTextColor.GOLD));
                participant.sendMessage(Component.text("Final shame: " + finalShame + " (raw " + Math.max(0, session.storage().runShame) + ").",
                        NamedTextColor.LIGHT_PURPLE));
            }
        }
        if (session.completionHandler != null) {
            session.completionHandler.accept(new HallsSession.CompletedRun(session.id, scenario.id(), session.difficultyId, Math.max(0, session.storage().runShame),
                    Set.copyOf(participants), session.saver().saveFile(), false, session.currentFloor));
        }
    }

    public boolean handleElevatorChestInteract(Player player, Block block) {
        if (!session.running || player == null || block == null || !player.getWorld().equals(world)) {
            return false;
        }
        if (block.getX() != elevatorMachineInnerX()
                || block.getY() != origin.y()
                || block.getZ() != origin.z()) {
            return false;
        }
        if (session.transitioning) {
            player.sendActionBar(Component.text("The transfer chest is locked while the elevator is moving.", NamedTextColor.YELLOW));
            return true;
        }
        return false;
    }

    void buildStartArea() throws IOException {
        session.currentFloor = 1;
        session.researchCrates().researchCrateDepositedThisFloor = false;
        session.activeFloorModifiers = HallsFloorModifiers.none();
        session.floorStartedAtMillis = System.currentTimeMillis();
        HallsScenario.FloorDefinition floorDefinition = session.floorDefinition(1);
        HallsLevelType levelType = session.levelTypeFor(floorDefinition);
        session.activeLevelTypeId = levelType.id();
        session.activeTargetRooms = 1;
        session.activeGeneratedRooms = 1;
        session.blocks().clearBuildVolume();
        session.activeClearRadius = HallsSession.CLEAR_RADIUS;
        session.blocks().clearBuildVolume();
        buildElevator();
        ensureElevatorWaypoint();
        HallsLayout layout = HallsLayoutLoader.load(new File(dataFolder, "level/special/start_floor.txt"));
        int roomStartX = origin.x() - layout.width() / 2;
        int roomStartZ = origin.z() - ELEVATOR_OUTER_RADIUS - 6 - layout.depth();
        session.builder().buildLayoutRoom(layout, roomStartX, origin.y(), roomStartZ,
                Map.of(BlockFace.SOUTH, layout.width() / 2), levelType, new Random((((long) session.id) << 32) ^ 1));
        session.builder().buildConnector(origin.x(), origin.y(), elevatorFrontZ(1), roomStartZ + layout.depth(), levelType);
        HallsSession.Cell blueprintCell = firstOpenStartFloorCell(layout);
        session.decoration().renderLayoutVegetation(layout, roomStartX, origin.y(), roomStartZ, levelType,
                new Random((((long) session.id) << 32) ^ 0x57A27), Set.of(
                        new HallsExplorationGenerator.Cell(roomStartX + blueprintCell.x(), roomStartZ + blueprintCell.z())
                ), 1.0);
        startRoomSpawn = new Location(world, roomStartX + layout.width() / 2.0 + 0.5,
                origin.y() + 1.0, roomStartZ + layout.depth() / 2.0 + 0.5, 0.0f, 0.0f);
        session.breakables().spawnBreakableProp(roomStartX + blueprintCell.x(), origin.y(), roomStartZ + blueprintCell.z(),
                session.breakables().breakableType("barrel"), 3, List.of(new HallsBreakableType.LootEntry("rare_blueprint", 1, 1, 1)), 1);
        closeElevatorDoors();
    }

    private HallsSession.Cell firstOpenStartFloorCell(HallsLayout layout) {
        for (int z = 0; z < layout.depth(); z++) {
            for (int x = 0; x < layout.width(); x++) {
                if (layout.at(x, z) == 'O') {
                    return new HallsSession.Cell(x, z);
                }
            }
        }
        return new HallsSession.Cell(layout.width() / 2, layout.depth() / 2);
    }

    private void startElevatorTransition(int destinationFloor, boolean delayModifierReveal) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!session.running) {
                return;
            }
            closeElevatorDoors();
            world.playSound(new Location(world, origin.x() + 0.5, origin.y() + 1.0, origin.z() + 0.5),
                    Sound.BLOCK_IRON_DOOR_CLOSE, 0.9f, 0.8f);
            for (UUID playerId : participants) {
                Player player = Bukkit.getPlayer(playerId);
                if (player != null && player.getWorld().equals(world)) {
                    player.sendTitle("Descending", "The halls rearrange below.", 10, 60, 10);
                }
            }
        }, 8L);
        long buildDelay = delayModifierReveal ? 20L + LEFT_BEHIND_MODIFIER_DELAY_TICKS : 20L;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!session.running) {
                return;
            }
            session.builder().startStagedFloorBuild(destinationFloor);
        }, buildDelay);
    }

    void teleportParticipantsToElevator(String title, String subtitle) {
        Location spawn = elevatorSpawnLocation();
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                boolean wasGhost = session.lives().ghostPlayers.contains(playerId);
                setPlayerElevatorRespawn(player);
                session.lives().clearGhostState(player);
                session.lives().healForElevatorArrival(player, wasGhost);
                if (!isInsideElevator(player.getLocation())) {
                    teleportSessionPlayer(player, spawn);
                }
                player.sendTitle(title, subtitle, 10, 45, 15);
            }
        }
        session.distilleries().announceBlueprintDistilleryRewards();
    }

    void teleportSessionPlayer(Player player, Location target) {
        player.teleport(target);
        player.setGameMode(GameMode.ADVENTURE);
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        setPlayerElevatorRespawn(player);
    }

    Location elevatorSpawnLocation() {
        return new Location(world, origin.x() + 0.5, origin.y() + 1.0, origin.z() + 0.5, 180.0f, 0.0f);
    }

    int elevatorMachineInnerX() {
        return origin.x() + ELEVATOR_INNER_RADIUS;
    }

    private int elevatorMachineOuterX() {
        return origin.x() + ELEVATOR_OUTER_RADIUS;
    }

    private int elevatorDoorZ() {
        return origin.z() + ELEVATOR_FRONT_FACE.getModZ() * ELEVATOR_OUTER_RADIUS;
    }

    int elevatorFrontZ(int distanceOutside) {
        return origin.z() + ELEVATOR_FRONT_FACE.getModZ() * (ELEVATOR_OUTER_RADIUS + distanceOutside);
    }

    void setPlayerElevatorRespawn(Player player) {
        if (player != null) {
            player.setRespawnLocation(elevatorSpawnLocation(), true);
        }
    }

    boolean isInsideElevator(Location location) {
        if (location == null || !world.equals(location.getWorld())) {
            return false;
        }
        int x = location.getBlockX();
        int y = location.getBlockY();
        int z = location.getBlockZ();
        return x >= origin.x() - ELEVATOR_INNER_RADIUS
                && x <= origin.x() + ELEVATOR_INNER_RADIUS
                && z >= origin.z() - ELEVATOR_INNER_RADIUS
                && z <= origin.z() + ELEVATOR_INNER_RADIUS
                && y >= origin.y()
                && y <= origin.y() + 3;
    }

    private HallsLevelType activeLevelType() {
        return levelTypes.getOrDefault(session.activeLevelTypeId, HallsLevelType.fallback(session.activeLevelTypeId));
    }

    void buildElevator() {
        Material corner = Material.REINFORCED_DEEPSLATE;
        Material side = Material.RED_NETHER_BRICKS;
        Material back = Material.CINNABAR_BRICKS;
        Material machine = Material.CHISELED_TUFF_BRICKS;
        Material door = Material.WAXED_WEATHERED_COPPER_BARS;
        Material floor = Material.PACKED_MUD;
        Material ceiling = Material.SMITHING_TABLE;

        for (int x = -ELEVATOR_OUTER_RADIUS; x <= ELEVATOR_OUTER_RADIUS; x++) {
            for (int z = -ELEVATOR_OUTER_RADIUS; z <= ELEVATOR_OUTER_RADIUS; z++) {
                session.blocks().setBlock(origin.x() + x, origin.y() - 1, origin.z() + z, floor);
                session.blocks().setBlock(origin.x() + x, origin.y() + 4, origin.z() + z, ceiling);
            }
        }
        session.blocks().setBlock(origin.x(), origin.y() + 4, origin.z(), Material.SEA_LANTERN);
        for (int x = -2; x <= 2; x++) {
            session.blocks().setBlock(origin.x() + x, origin.y() + 4, elevatorFrontZ(1), back);
        }
        for (int y = 0; y <= 3; y++) {
            for (int x = -ELEVATOR_OUTER_RADIUS; x <= ELEVATOR_OUTER_RADIUS; x++) {
                Material backMaterial = Math.abs(x) == ELEVATOR_OUTER_RADIUS ? corner : Math.abs(x) == 2 ? side : back;
                Material frontMaterial = Math.abs(x) <= 1 && y <= 2 ? door : Math.abs(x) == ELEVATOR_OUTER_RADIUS ? corner : Math.abs(x) == 2 ? side : back;
                session.blocks().setBlock(origin.x() + x, origin.y() + y, origin.z() + ELEVATOR_OUTER_RADIUS, backMaterial);
                session.blocks().setBlock(origin.x() + x, origin.y() + y, elevatorDoorZ(), frontMaterial,
                        frontMaterial == door ? BlockFace.EAST : null);
            }
            for (int z = -ELEVATOR_INNER_RADIUS; z <= ELEVATOR_INNER_RADIUS; z++) {
                Material sideWall = Math.abs(z) == ELEVATOR_INNER_RADIUS ? side : back;
                session.blocks().setBlock(origin.x() - ELEVATOR_OUTER_RADIUS, origin.y() + y, origin.z() + z, sideWall);
                session.blocks().setBlock(origin.x() + ELEVATOR_OUTER_RADIUS, origin.y() + y, origin.z() + z, sideWall);
            }
        }
        session.blocks().setBlock(elevatorMachineInnerX(), origin.y(), origin.z(), Material.CHEST, BlockFace.WEST);
        session.blocks().setBlock(elevatorMachineInnerX(), origin.y() + 1, origin.z(), Material.STONE_BUTTON, BlockFace.WEST);
        session.blocks().setBlock(elevatorMachineInnerX(), origin.y() + 2, origin.z(), Material.HOPPER, BlockFace.EAST);
        session.blocks().setBlock(elevatorMachineOuterX(), origin.y(), origin.z(), machine);
        session.blocks().setBlock(elevatorMachineOuterX(), origin.y() + 1, origin.z(), machine);
        session.blocks().setBlock(elevatorMachineOuterX(), origin.y() + 2, origin.z(), machine);
        buildElevatorVestibule(true);
        ensureElevatorWaypoint();
    }

    void ensureElevatorWaypoint() {
        Entity existing = elevatorWaypointId == null ? null : Bukkit.getEntity(elevatorWaypointId);
        if (existing != null && existing.getWorld().equals(world)) {
            existing.teleport(elevatorSpawnLocation());
            return;
        }
        ArmorStand marker = world.spawn(elevatorSpawnLocation(), ArmorStand.class, entity -> {
            entity.setVisible(false);
            entity.setMarker(true);
            entity.setSmall(true);
            entity.setGravity(false);
            entity.setInvulnerable(true);
            entity.setPersistent(false);
            entity.setSilent(true);
            entity.customName(Component.text("Elevator", NamedTextColor.LIGHT_PURPLE));
            entity.setCustomNameVisible(false);
            entity.addScoreboardTag(ELEVATOR_WAYPOINT_TAG);
            if (!session.elevatorLocatorIconItemModel.isBlank()) {
                entity.getPersistentDataContainer().set(new org.bukkit.NamespacedKey(plugin, "hoc_locator_icon_item_model"),
                        PersistentDataType.STRING, session.elevatorLocatorIconItemModel);
            }
            AttributeInstance transmit = entity.getAttribute(Attribute.WAYPOINT_TRANSMIT_RANGE);
            if (transmit != null) {
                transmit.setBaseValue(512.0);
            }
        });
        elevatorWaypointId = marker.getUniqueId();
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null) {
                continue;
            }
            AttributeInstance receive = player.getAttribute(Attribute.WAYPOINT_RECEIVE_RANGE);
            if (receive != null) {
                receive.setBaseValue(Math.max(receive.getBaseValue(), 512.0));
            }
        }
    }

    void openElevatorDoors() {
        for (int y = 0; y <= 2; y++) {
            for (int x = -1; x <= 1; x++) {
                session.blocks().setBlock(origin.x() + x, origin.y() + y, elevatorDoorZ(), Material.AIR);
            }
        }
        for (int x = -1; x <= 1; x++) {
            session.blocks().setBlock(origin.x() + x, origin.y() + 3, elevatorDoorZ(), Material.CINNABAR_BRICKS);
        }
        buildElevatorVestibule(true);
    }

    void closeElevatorDoors() {
        Material door = Material.WAXED_WEATHERED_COPPER_BARS;
        for (int y = 0; y <= 2; y++) {
            for (int x = -1; x <= 1; x++) {
                session.blocks().setBlock(origin.x() + x, origin.y() + y, elevatorDoorZ(), door, BlockFace.EAST);
            }
        }
        for (int x = -1; x <= 1; x++) {
            session.blocks().setBlock(origin.x() + x, origin.y() + 3, elevatorDoorZ(), Material.CINNABAR_BRICKS);
        }
        buildElevatorVestibule(false);
    }

    private void buildElevatorVestibule(boolean open) {
        int z = elevatorFrontZ(1);
        HallsLevelType levelType = activeLevelType();
        for (int x = -2; x <= 2; x++) {
            int blockX = origin.x() + x;
            session.blocks().setBlock(blockX, origin.y() - 1, z, levelType.corridorFloor());
            session.blocks().setBlock(blockX, origin.y() + 3, z, levelType.corridorCeiling());
            session.blocks().setBlock(blockX, origin.y() + 4, z,
                    session.builder().wallMaterial(levelType, blockX, origin.y() + 4, z, Math.abs(x) == 2, 0xE1E7A7));
            boolean sideWall = Math.abs(x) == 2;
            for (int y = 0; y <= 2; y++) {
                session.blocks().setBlock(blockX, origin.y() + y, z,
                        sideWall
                                ? session.builder().wallMaterial(levelType, blockX, origin.y() + y, z, true, 0xE1E7A7)
                                : open ? Material.AIR : Material.BLACK_CONCRETE);
            }
        }
    }

    int currentCoinQuota() {
        HallsScenario.FloorDefinition floor = session.planner().adjustedDifficulty(session.floorDefinition(session.currentFloor));
        int quota = floor.coinQuota();
        if ("exploration".equalsIgnoreCase(floor.kind()) && !session.activeFloorModifiers.empty()) {
            quota = Math.max(0, (int) Math.round(quota * session.activeFloorModifiers.coinQuotaMultiplier())
                    + session.activeFloorModifiers.coinQuotaDelta());
        }
        if ("exploration".equalsIgnoreCase(floor.kind())) {
            quota = Math.max(0, (int) Math.round(quota * elevatorDrillQuotaMultiplier()));
        }
        return quota;
    }

    private double elevatorDrillQuotaMultiplier() {
        double multiplier = 1.0;
        for (HallsCampRuntime.PlotState state : session.saver().activeCampPlotStates()) {
            if (!"elevator_drill".equals(state.buildingId())) {
                continue;
            }
            multiplier *= switch (Math.max(1, Math.min(3, state.level()))) {
                case 1 -> 0.9;
                case 2 -> 0.8;
                default -> 0.7;
            };
        }
        return multiplier;
    }

    void captureElevatorChestContents() {
        captureElevatorChestContents(true);
    }

    void captureElevatorChestContents(boolean clearContainer) {
        if (elevatorChestSnapshotLocked) {
            return;
        }
        Container container = elevatorChestContainer();
        if (container == null) {
            return;
        }
        ItemStack[] contents = container.getInventory().getContents();
        elevatorChestContents = new ItemStack[Math.max(27, contents.length)];
        for (int i = 0; i < contents.length; i++) {
            elevatorChestContents[i] = contents[i] == null ? null : contents[i].clone();
        }
        if (clearContainer) {
            container.getInventory().clear();
        }
    }

    void closeOpenElevatorChestViewers() {
        Container container = elevatorChestContainer();
        if (container == null) {
            return;
        }
        for (org.bukkit.entity.HumanEntity viewer : new ArrayList<>(container.getInventory().getViewers())) {
            viewer.closeInventory();
        }
    }

    void restoreElevatorChestContents() {
        Container container = elevatorChestContainer();
        if (container == null) {
            return;
        }
        container.getInventory().setContents(elevatorChestContents);
        elevatorChestSnapshotLocked = false;
    }

    private void removeElevatorCompasses() {
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                removeElevatorCompasses(player.getInventory());
            }
        }
        for (int i = 0; i < elevatorChestContents.length; i++) {
            if (isElevatorCompass(elevatorChestContents[i])) {
                elevatorChestContents[i] = null;
            }
        }
        Container container = elevatorChestContainer();
        if (container != null) {
            removeElevatorCompasses(container.getInventory());
        }
    }

    private void removeElevatorCompasses(org.bukkit.inventory.Inventory inventory) {
        for (int i = 0; i < inventory.getSize(); i++) {
            if (isElevatorCompass(inventory.getItem(i))) {
                inventory.setItem(i, null);
            }
        }
    }

    private void markElevatorCompass(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        meta.getPersistentDataContainer().set(new org.bukkit.NamespacedKey(plugin, "hoc_elevator_compass"),
                PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
    }

    boolean isElevatorCompass(ItemStack item) {
        if (item == null || (item.getType() != Material.COMPASS && item.getType() != Material.FILLED_MAP)) {
            return false;
        }
        if (!item.hasItemMeta()) {
            return false;
        }
        return item.getItemMeta().getPersistentDataContainer()
                .has(new org.bukkit.NamespacedKey(plugin, "hoc_elevator_compass"), PersistentDataType.BYTE);
    }

    private Container elevatorChestContainer() {
        Block block = world.getBlockAt(elevatorMachineInnerX(), origin.y(), origin.z());
        return block.getState(false) instanceof Container container ? container : null;
    }

    void removeElevatorWaypoint() {
        Entity entity = elevatorWaypointId == null ? null : Bukkit.getEntity(elevatorWaypointId);
        if (entity != null) {
            entity.remove();
        }
        elevatorWaypointId = null;
    }
}
