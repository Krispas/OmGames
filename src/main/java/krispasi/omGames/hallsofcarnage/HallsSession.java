package krispasi.omGames.hallsofcarnage;

import java.io.File;
import java.io.IOException;
import java.util.HashSet;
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
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

public final class HallsSession {
    static final int CLEAR_RADIUS = 72;
    private static final String IN_SESSION_KEY = "hoc_in_session";
    static final Display.Brightness FULL_BRIGHTNESS = new Display.Brightness(15, 15);

    final JavaPlugin plugin;
    final int id;
    final HallsScenario scenario;
    final World world;
    final HallsConfig.BlockPoint origin;
    final File dataFolder;
    final Map<String, HallsLevelType> levelTypes;
    final Map<String, HallsBreakableType> breakableTypes;
    final Map<String, HallsVegetationType> vegetationTypes;
    final Map<String, HallsItemType> itemTypes;
    private final Map<String, HallsTrapType> trapTypes;
    final Map<String, HallsBossType> bossTypes;
    private final Map<String, HallsMonsterType> monsterTypes;
    final Map<String, HallsModifierType> modifierTypes;
    final Map<String, HallsBuildingType> buildingTypes;
    final Set<UUID> participants;
    final UUID hostId;
    final String difficultyId;
    final double difficultyMultiplier;
    private final HallsSaveData initialSave;
    Set<HallsExplorationGenerator.Cell> activeLiquidCells = Set.of();
    volatile Set<HallsExplorationGenerator.Cell> activeVentGateCells = Set.of();
    final HallsSessionTrapRuntime trapRuntime;
    final HallsSessionBossRuntime bossRuntime;
    final HallsSessionMonsterRuntime monsterRuntime;
    final HallsSessionSculkRuntime sculkRuntime;
    final HallsCampRuntime campRuntime;
    private final java.util.function.Predicate<UUID> debugEnabled;
    final java.util.function.Consumer<CompletedRun> completionHandler;
    final String elevatorLocatorIconItemModel;
    long endlessRunSeed;
    final HallsSessionFloorBuildJob.LoadingProgress floorBuildProgress;
    long startedAtMillis;
    int currentFloor = 1;
    int explorationFloorsSinceCamp;
    volatile int activeClearRadius = CLEAR_RADIUS;
    volatile String activeLevelTypeId = "howling_corridors";
    volatile int activeTargetRooms;
    volatile int activeGeneratedRooms;
    boolean transitioning;
    boolean running;
    long floorStartedAtMillis;
    volatile HallsFloorModifiers activeFloorModifiers = HallsFloorModifiers.none();
    volatile Set<HallsExplorationGenerator.Cell> activeFloorMapCells = Set.of();
    private final HallsBlocks blocks;
    private final HallsFloorPlanner planner;
    private final HallsFloorBuilder builder;
    private final HallsElevator elevator;
    private final HallsFloorDecoration decoration;
    private final HallsResearchCrates researchCrates;
    private final HallsBlueprintDistilleries distilleries;
    private final HallsVents vents;
    private final HallsBreakables breakables;
    private final HallsCombat combat;
    private final HallsUtilities utilities;
    private final HallsStorage storage;
    private final HallsDrops drops;
    private final HallsPlayerItems items;
    private final HallsTotems totems;
    private final HallsLives lives;
    private final HallsRunSaver saver;
    private final HallsHud hud;

    public HallsSession(JavaPlugin plugin,
                        int id,
                        HallsScenario scenario,
                        World world,
                        HallsConfig.BlockPoint origin,
                        File dataFolder,
                        Map<String, HallsLevelType> levelTypes,
                        Map<String, HallsBreakableType> breakableTypes,
                        Map<String, HallsVegetationType> vegetationTypes,
                        Map<String, HallsItemType> itemTypes,
                        Map<String, HallsTrapType> trapTypes,
                        Map<String, HallsBossType> bossTypes,
                        Map<String, HallsMonsterType> monsterTypes,
                        Map<String, HallsModifierType> modifierTypes,
                        Map<String, HallsBuildingType> buildingTypes,
                        UUID hostId,
                        String difficultyId,
                        double difficultyMultiplier,
                        String elevatorLocatorIconItemModel,
                        HallsSaveData initialSave,
                        List<Player> players,
                        java.util.function.Consumer<CompletedRun> completionHandler,
                        java.util.function.Predicate<UUID> debugEnabled) {
        this.plugin = plugin;
        this.id = id;
        this.scenario = scenario;
        this.world = world;
        this.origin = origin;
        this.dataFolder = dataFolder;
        this.levelTypes = levelTypes == null ? Map.of() : Map.copyOf(levelTypes);
        this.breakableTypes = breakableTypes == null ? Map.of() : Map.copyOf(breakableTypes);
        this.vegetationTypes = vegetationTypes == null ? Map.of() : Map.copyOf(vegetationTypes);
        this.itemTypes = itemTypes == null ? Map.of() : Map.copyOf(itemTypes);
        this.trapTypes = trapTypes == null ? Map.of() : Map.copyOf(trapTypes);
        this.bossTypes = bossTypes == null ? Map.of() : Map.copyOf(bossTypes);
        this.monsterTypes = monsterTypes == null ? Map.of() : Map.copyOf(monsterTypes);
        this.modifierTypes = modifierTypes == null ? Map.of() : Map.copyOf(modifierTypes);
        this.buildingTypes = buildingTypes == null ? Map.of() : Map.copyOf(buildingTypes);
        this.hostId = hostId;
        this.difficultyId = normalizeId(difficultyId == null || difficultyId.isBlank() ? "normal" : difficultyId);
        this.difficultyMultiplier = Math.max(0.1, difficultyMultiplier);
        this.elevatorLocatorIconItemModel = elevatorLocatorIconItemModel == null ? "" : elevatorLocatorIconItemModel.trim();
        this.initialSave = initialSave;
        this.completionHandler = completionHandler;
        this.participants = new HashSet<>();
        this.floorBuildProgress = new HallsSessionFloorBuildJob.LoadingProgress(world, participants);
        for (Player player : players) {
            participants.add(player.getUniqueId());
        }
        this.endlessRunSeed = initialSave != null && initialSave.endlessRunSeed() != 0L
                ? initialSave.endlessRunSeed() : java.util.concurrent.ThreadLocalRandom.current().nextLong();
        this.blocks = new HallsBlocks(this);
        this.planner = new HallsFloorPlanner(this);
        this.builder = new HallsFloorBuilder(this);
        this.elevator = new HallsElevator(this);
        this.decoration = new HallsFloorDecoration(this);
        this.researchCrates = new HallsResearchCrates(this);
        this.distilleries = new HallsBlueprintDistilleries(this);
        this.vents = new HallsVents(this);
        this.breakables = new HallsBreakables(this);
        this.combat = new HallsCombat(this);
        this.utilities = new HallsUtilities(this);
        this.storage = new HallsStorage(this);
        this.drops = new HallsDrops(this);
        this.items = new HallsPlayerItems(this);
        this.totems = new HallsTotems(this);
        this.lives = new HallsLives(this);
        this.saver = new HallsRunSaver(this);
        this.hud = new HallsHud(this);
        this.sculkRuntime = new HallsSessionSculkRuntime(plugin, world, origin, participants, blocks::setBlock,
                playerId -> !transitioning && lives.isAliveParticipant(playerId),
                this.difficultyId.equals("easy") ? 0.5 : 1.0);
        this.monsterRuntime = new HallsSessionMonsterRuntime(plugin, world, origin, participants, this.monsterTypes,
                lives::maxAliveSculkPercent, lives::isAliveParticipant,
                location -> drops.dropSessionItem(location, items.coinItem(1)), this::debug);
        this.trapRuntime = new HallsSessionTrapRuntime(plugin, world, origin, participants,
                playerId -> !transitioning && lives.isAliveParticipant(playerId),
                blocks::setBlock, this.trapTypes,
                () -> activeFloorModifiers.trapDamageMultiplier(),
                location -> drops.dropSessionItem(location, items.coinItem(1)), monsterRuntime::spawnConfiguredMonster,
                combat::damagePlayerWithHallsArmor);
        this.bossRuntime = new HallsSessionBossRuntime(plugin, world, participants, this.bossTypes,
                lives::isAliveParticipant, monsterRuntime::spawnBossMinion,
                drops::dropBossRandomScrap,
                blocks::setBlock, trapRuntime::placeBossTrap, trapRuntime::hasBossTrapAt,
                monsterRuntime::removeAllForBossDefeat, builder::unlockBossFloorExit,
                combat::damagePlayerWithHallsArmor);
        this.campRuntime = new HallsCampRuntime(plugin, world, scenario, this.buildingTypes, this.itemTypes,
                type -> HallsItemFactory.create(plugin, type, 1), new HallsCampRuntime.ScrapAccount() {
            @Override
            public boolean canSpend(Map<String, Integer> cost) {
                return storage.hasStoredScrap(cost);
            }

            @Override
            public boolean spend(Map<String, Integer> cost) {
                return storage.spendStoredScrap(cost);
            }

            @Override
            public void add(String scrapId, int amount) {
                storage.addStoredScrapNoCoins(scrapId, amount);
            }

            @Override
            public int amount(String scrapId) {
                return storage.storedScrapAmount(scrapId);
            }
        }, lives::reducePlayerSculk, new HallsCampRuntime.TotemAccount() {
            @Override
            public boolean applyHealthTotem(Player player, int plotId, int level) {
                return totems.applyHealthTotem(player, plotId, level);
            }

            @Override
            public boolean applySpeedTotem(Player player, int plotId, int level) {
                return totems.applySpeedTotem(player, plotId, level);
            }
        }, planner::scanUpcomingFloors, new HallsCampRuntime.ResearchAccount() {
            @Override
            public int points() {
                return storage.researchPoints;
            }

            @Override
            public boolean isUnlocked(String nodeId) {
                return storage.unlockedResearch.contains(normalizeId(nodeId));
            }

            @Override
            public boolean isItemResearched(String itemId) {
                return storage.isItemResearched(itemId);
            }

            @Override
            public boolean canUnlock(String nodeId) {
                return storage.canUnlockResearch(nodeId);
            }

            @Override
            public boolean unlock(String nodeId) {
                return storage.unlockResearch(nodeId);
            }
        }, new HallsCampRuntime.KeyAccount() {
            @Override
            public int keys() {
                return storage.campKeys;
            }

            @Override
            public boolean spendKey() {
                if (storage.campKeys <= 0) {
                    return false;
                }
                storage.campKeys--;
                return true;
            }
        }, storage::addRunShame);
        this.debugEnabled = debugEnabled == null ? ignored -> false : debugEnabled;
        lives.remainingLives = scenario.camp().teamLives();
        storage.unlockRootResearch();
    }

    HallsBlocks blocks() {
        return blocks;
    }

    HallsFloorPlanner planner() {
        return planner;
    }

    HallsFloorBuilder builder() {
        return builder;
    }

    HallsElevator elevator() {
        return elevator;
    }

    HallsFloorDecoration decoration() {
        return decoration;
    }

    HallsResearchCrates researchCrates() {
        return researchCrates;
    }

    HallsBlueprintDistilleries distilleries() {
        return distilleries;
    }

    HallsVents vents() {
        return vents;
    }

    HallsBreakables breakables() {
        return breakables;
    }

    HallsCombat combat() {
        return combat;
    }

    HallsUtilities utilities() {
        return utilities;
    }

    HallsStorage storage() {
        return storage;
    }

    HallsDrops drops() {
        return drops;
    }

    HallsPlayerItems items() {
        return items;
    }

    HallsTotems totems() {
        return totems;
    }

    HallsLives lives() {
        return lives;
    }

    HallsRunSaver saver() {
        return saver;
    }

    HallsHud hud() {
        return hud;
    }

    public int id() {
        return id;
    }

    public HallsScenario scenario() {
        return scenario;
    }

    public HallsConfig.BlockPoint origin() {
        return origin;
    }

    public int currentFloor() {
        return currentFloor;
    }

    public String activeLevelTypeId() {
        return activeLevelTypeId;
    }

    public int activeTargetRooms() {
        return activeTargetRooms;
    }

    public int activeGeneratedRooms() {
        return activeGeneratedRooms;
    }

    public String monsterDebugStatus() {
        return monsterRuntime.debugStatus();
    }

    public String debugSummary() {
        return "Session " + id + " floor " + currentFloor + ", rooms " + activeGeneratedRooms + "/" + activeTargetRooms
                + ", breakables " + breakables.breakableProps.size() + ", traps " + trapRuntime.activeTrapCount()
                + ", vegetation " + decoration.vegetationDisplays.size() + ", monsters " + monsterRuntime.debugStatus() + ".";
    }

    public boolean isTransitioning() {
        return transitioning;
    }

    public boolean canSaveAndLeave() {
        return running && !transitioning && (currentFloor == 1 || isCurrentFloorCamp());
    }

    public void saveAndLeave(String reason) {
        if (campRuntime != null) {
            campRuntime.closeOpenViewers(participants);
        }
        elevator.closeOpenElevatorChestViewers();
        elevator.captureElevatorChestContents(false);
        saver.save(reason);
    }

    public boolean isParticipant(UUID playerId) {
        return participants.contains(playerId);
    }

    public Set<UUID> participants() {
        return Set.copyOf(participants);
    }

    public UUID hostId() {
        return hostId;
    }

    public boolean isHost(Player player) {
        return player != null && player.getUniqueId().equals(hostId);
    }

    public boolean isSessionEntity(Entity entity) {
        return entity != null && (breakables.breakableProps.containsKey(entity.getUniqueId())
                || drops.physicsDrops.containsKey(entity.getUniqueId())
                || campRuntime.isCampEntity(entity)
                || (researchCrates.researchCrate != null && researchCrates.researchCrate.entityIds().contains(entity.getUniqueId()))
                || researchCrates.carriedResearchCrates.values().stream().anyMatch(crate -> crate.displayIds().contains(entity.getUniqueId()))
                || distilleries.blueprintDistilleries.containsKey(entity.getUniqueId())
                || distilleries.blueprintDistilleries.values().stream().anyMatch(distillery -> distillery.displayIds().contains(entity.getUniqueId()))
                || vents.libraryVents.containsKey(entity.getUniqueId())
                || vents.libraryVents.values().stream().anyMatch(vent -> vent.displayIds().contains(entity.getUniqueId()))
                || bossRuntime.isBossEntity(entity)
                || entity.getUniqueId().equals(elevator.elevatorWaypointId));
    }

    public boolean handleCampInteract(Player player, Entity entity) {
        if (player == null || entity == null || !running || !player.getWorld().equals(world)) {
            return false;
        }
        if (lives.ghostPlayers.contains(player.getUniqueId())) {
            player.sendActionBar(Component.text("Ghosts cannot use camp plots.", NamedTextColor.GRAY));
            return campRuntime.isCampEntity(entity);
        }
        return campRuntime.handleInteract(player, entity);
    }

    public boolean handleCampInventoryClick(org.bukkit.event.inventory.InventoryClickEvent event) {
        return campRuntime.handleInventoryClick(event);
    }

    public boolean handleCampInventoryClose(org.bukkit.event.inventory.InventoryCloseEvent event) {
        return campRuntime.handleInventoryClose(event);
    }

    public boolean isSessionMonster(Entity entity) {
        return monsterRuntime.isSessionMonster(entity);
    }

    public boolean registerSplitMonster(Entity entity) {
        return monsterRuntime.registerSplitMonster(entity);
    }

    public boolean registerTransformedMonster(Entity original, Entity transformed) {
        return monsterRuntime.registerTransformedMonster(original, transformed);
    }

    public void handleMonsterDeath(org.bukkit.entity.LivingEntity entity, Player killer) {
        monsterRuntime.handleMonsterDeath(entity, killer);
    }

    public boolean forceBuildFloor(int floor) {
        if (!running || transitioning || floor < 1 || floor > scenario.floorCount()) {
            return false;
        }
        if (floor == 1) {
            elevator.captureElevatorChestContents();
            removeSessionEntities();
            try {
                elevator.buildStartArea();
            } catch (IOException ex) {
                plugin.getLogger().warning("Failed to force rebuild Halls start floor for session " + id + ": " + ex.getMessage());
                return false;
            }
            elevator.restoreElevatorChestContents();
            elevator.openElevatorDoors();
            elevator.teleportParticipantsToElevator("Floor 1", "Reset to the start floor.");
            return true;
        }
        builder.buildFloor(floor);
        elevator.openElevatorDoors();
        return true;
    }

    public void handlePlayerJoin(Player player) {
        if (player == null || !running || !participants.contains(player.getUniqueId())) {
            return;
        }
        HallsRunSaver.OfflineParticipant offline = saver.offlineParticipants.remove(player.getUniqueId());
        boolean floorChanged = offline != null
                && (transitioning || offline.floorStartedAtMillis() != floorStartedAtMillis);
        elevator.setPlayerElevatorRespawn(player);
        if (offline != null) {
            saver.restoreSavedPlayer(player, offline.state());
        } else {
            items.applyInventoryLimit(player);
        }
        totems.reapplyActiveTotemBuffs(player);
        if (floorChanged) {
            // The floor they left is gone, and ghosts are revived on a new floor.
            lives.clearGhostState(player);
            elevator.teleportSessionPlayer(player, elevator.elevatorSpawnLocation());
        }
        if (lives.ghostPlayers.contains(player.getUniqueId())) {
            lives.applyGhostState(player);
        }
        if (offline != null) {
            saver.restoreSavedHealth(player, offline.state());
        }
    }

    public void handlePlayerQuit(Player player) {
        if (player == null || !participants.contains(player.getUniqueId())) {
            return;
        }
        researchCrates.removeCarriedResearchCrate(player.getUniqueId());
        saver.offlineParticipants.put(player.getUniqueId(), new HallsRunSaver.OfflineParticipant(
                saver.capturePlayerState(player.getUniqueId(), player), floorStartedAtMillis));
        // Only the modifiers go; the levels stay, so the totems still work after a reconnect.
        totems.clearTotemAttributeModifiers(player);
        player.setInvisible(false);
        player.setFlying(false);
        player.setAllowFlight(false);
        player.removePotionEffect(PotionEffectType.INVISIBILITY);
        player.removePotionEffect(PotionEffectType.GLOWING);
        player.setGameMode(GameMode.ADVENTURE);
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        hud.sidebar.restore(player.getUniqueId());
    }

    /**
     * Cleans up a player whose session ended while they were offline or when the server went down.
     */
    static void cleanUpEndedSession(JavaPlugin plugin, Player player, boolean inHallsWorld, Location lobbySpawn) {
        NamespacedKey marker = new NamespacedKey(plugin, IN_SESSION_KEY);
        if (!player.getPersistentDataContainer().has(marker, PersistentDataType.BYTE)) {
            return;
        }
        player.getPersistentDataContainer().remove(marker);
        removeSessionModifiers(plugin, player.getAttribute(Attribute.MAX_HEALTH));
        removeSessionModifiers(plugin, player.getAttribute(Attribute.MOVEMENT_SPEED));
        player.removePotionEffect(PotionEffectType.INVISIBILITY);
        player.removePotionEffect(PotionEffectType.GLOWING);
        player.setInvisible(false);
        if (!inHallsWorld) {
            // Already playing elsewhere; that inventory is not ours to touch.
            return;
        }
        player.getInventory().clear();
        if (lobbySpawn != null) {
            player.teleport(lobbySpawn);
            player.setFallDistance(0.0f);
        }
    }

    private static void removeSessionModifiers(JavaPlugin plugin, AttributeInstance attribute) {
        if (attribute == null) {
            return;
        }
        String namespace = new NamespacedKey(plugin, IN_SESSION_KEY).getNamespace();
        for (AttributeModifier modifier : List.copyOf(attribute.getModifiers())) {
            NamespacedKey key = modifier.getKey();
            if (key.getNamespace().equals(namespace)
                    && (key.getKey().startsWith("hoc_health_totem") || key.getKey().startsWith("hoc_speed_totem"))) {
                attribute.removeModifier(modifier);
            }
        }
    }

    public void pushOutOfSessionProps(Player player) {
        if (player == null || !player.getWorld().equals(world)) {
            return;
        }
        Location playerLocation = player.getLocation();
        for (HallsBreakables.BreakableProp prop : Set.copyOf(breakables.breakableProps.values())) {
            Entity interaction = Bukkit.getEntity(prop.interactionId());
            if (interaction == null) {
                continue;
            }
            Location center = interaction.getLocation();
            double vertical = playerLocation.getY() - center.getY();
            if (vertical < -0.25 || vertical > 1.35) {
                continue;
            }
            double dx = playerLocation.getX() - center.getX();
            double dz = playerLocation.getZ() - center.getZ();
            double distanceSquared = dx * dx + dz * dz;
            if (distanceSquared <= 0.0001 || distanceSquared > 0.64) {
                continue;
            }
            double distance = Math.sqrt(distanceSquared);
            Vector velocity = player.getVelocity();
            velocity.setX((dx / distance) * 0.28);
            velocity.setZ((dz / distance) * 0.28);
            player.setVelocity(velocity);
        }
    }

    public boolean handlePlayerMove(Player player) {
        return trapRuntime.handlePlayerMove(player, running);
    }

    public void start() throws IOException {
        if (running) {
            return;
        }
        if (initialSave == null) {
            lives.resetRunState(true);
            elevator.buildStartArea();
        } else {
            saver.restoreSavedSessionState(initialSave);
            int floor = Math.max(1, Math.min(scenario.floorCount(), initialSave.currentFloor()));
            if (floor == 1) {
                elevator.buildStartArea();
                elevator.restoreElevatorChestContents();
            } else {
                builder.buildFloor(floor);
            }
        }
        elevator.openElevatorDoors();
        running = true;
        startedAtMillis = System.currentTimeMillis();
        floorStartedAtMillis = startedAtMillis;
        hud.startHudTask();
        Location spawn = elevator.startRoomSpawn == null ? elevator.elevatorSpawnLocation() : elevator.startRoomSpawn;
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null) {
                continue;
            }
            player.setGameMode(GameMode.ADVENTURE);
            player.setFoodLevel(20);
            player.setSaturation(20.0f);
            elevator.setPlayerElevatorRespawn(player);
            player.getInventory().clear();
            player.getPersistentDataContainer().set(new NamespacedKey(plugin, IN_SESSION_KEY),
                    PersistentDataType.BYTE, (byte) 1);
            items.applyInventoryLimit(player);
            if (initialSave == null) {
                items.giveStarterItem(player);
                lives.healPlayerToFull(player);
            } else {
                HallsSaveData.PlayerState state = initialSave.players().get(playerId);
                saver.restoreSavedPlayer(player, state);
                totems.restoreSavedTotemBuffs(player, state);
                saver.restoreSavedHealth(player, state);
                if (state != null && state.ghost()) {
                    lives.ghostPlayers.add(playerId);
                    lives.applyGhostState(player);
                }
            }
            elevator.teleportSessionPlayer(player, spawn);
            player.sendTitle("Entering " + scenario.name(), "Floor " + currentFloor, 0, 45, 15);
            player.sendMessage(Component.text("Entering " + scenario.name() + " floor " + currentFloor + ".", NamedTextColor.DARK_RED));
        }
        if (isCurrentFloorCamp()) {
            lives.captureLastCampCheckpoint();
        }
        saver.save("campaign-start");
    }

    public void stop(Location fallback) {
        if (!running && blocks.originalBlocks.isEmpty()) {
            return;
        }
        builder.cancelFloorBuildTask();
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && fallback != null) {
                // Without a fallback the player stays in the removed floor and is moved out on the next join.
                player.getPersistentDataContainer().remove(new NamespacedKey(plugin, IN_SESSION_KEY));
            }
            if (player != null && fallback != null && player.getWorld().equals(world)) {
                items.restoreInventoryLimit(player);
                player.getInventory().clear();
                player.setRespawnLocation(fallback, true);
                player.setInvisible(false);
                player.setFlying(false);
                player.setAllowFlight(false);
                player.removePotionEffect(PotionEffectType.INVISIBILITY);
                player.removePotionEffect(PotionEffectType.GLOWING);
                totems.clearTotemBuffs(player);
                hud.sidebar.restore(playerId);
                player.teleport(fallback);
                player.setFallDistance(0.0f);
                lives.healPlayerToFull(player);
                player.sendTitle("Leaving the Halls", "", 0, 35, 10);
            } else if (player != null) {
                items.restoreInventoryLimit(player);
                player.getInventory().clear();
                player.setInvisible(false);
                player.setFlying(false);
                player.setAllowFlight(false);
                player.removePotionEffect(PotionEffectType.INVISIBILITY);
                player.removePotionEffect(PotionEffectType.GLOWING);
                totems.clearTotemBuffs(player);
                hud.sidebar.restore(playerId);
                lives.healPlayerToFull(player);
                if (fallback != null) {
                    player.setRespawnLocation(fallback, true);
                }
            }
        }
        removeSessionEntities();
        elevator.removeElevatorWaypoint();
        hud.stopHudTask();
        hud.sidebar.clear();
        lives.cancelGameOverTask();
        running = false;
        // Last, because the cleanup above can still change blocks.
        blocks.restoreBlocks();
    }

    HallsScenario.FloorDefinition floorDefinition(int floor) {
        return scenario.endless() ? scenario.endlessFloor(floor, endlessRunSeed) : scenario.floor(floor);
    }

    void debug(String message) {
        if (message == null || message.isBlank()) {
            return;
        }
        Component component = Component.text("[HoC Debug] " + message, NamedTextColor.GRAY);
        for (UUID playerId : participants) {
            if (!debugEnabled.test(playerId)) {
                continue;
            }
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.getWorld().equals(world)) {
                player.sendMessage(component);
            }
        }
    }

    public boolean handleTrapInteract(Player player, Entity entity) {
        return trapRuntime.handleTrapInteract(player, entity);
    }

    String normalizeId(String value) {
        return value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT).replace('-', '_').replace(' ', '_');
    }

    HallsLevelType levelTypeFor(HallsScenario.FloorDefinition floorDefinition) {
        if (floorDefinition == null) {
            return levelTypes.getOrDefault("howling_corridors", HallsLevelType.fallback("howling_corridors"));
        }
        return levelTypes.getOrDefault(floorDefinition.levelType(), HallsLevelType.fallback(floorDefinition.levelType()));
    }

    void removeSessionEntities() {
        sculkRuntime.clearFloor();
        bossRuntime.clear();
        monsterRuntime.clear();
        trapRuntime.clear();
        campRuntime.clear();
        activeLiquidCells = Set.of();
        activeVentGateCells = Set.of();
        researchCrates.removeResearchCrate();
        researchCrates.removeAllCarriedResearchCrates();
        distilleries.removeBlueprintDistilleries();
        vents.removeLibraryVents();
        for (HallsBreakables.BreakableProp prop : Set.copyOf(breakables.breakableProps.values())) {
            breakables.removeBreakableProp(prop);
        }
        breakables.breakableProps.clear();
        for (UUID displayId : Set.copyOf(decoration.vegetationDisplays)) {
            Entity display = Bukkit.getEntity(displayId);
            if (display != null) {
                display.remove();
            }
        }
        decoration.vegetationDisplays.clear();
        for (HallsDrops.PhysicsDrop drop : Set.copyOf(drops.physicsDrops.values())) {
            drops.removePhysicsDrop(drop);
        }
        drops.physicsDrops.clear();
        drops.stopPhysicsDropTask();
    }

    boolean isCurrentFloorCamp() {
        if (currentFloor < 1 || currentFloor > scenario.floorCount()) {
            return false;
        }
        return "camp".equalsIgnoreCase(floorDefinition(currentFloor).kind());
    }

    record ExplorationBuild(int floor,
                                    HallsScenario.FloorDefinition floorDefinition,
                                    HallsLevelType levelType,
                                    Random random,
                                    HallsExplorationGenerator.Plan plan) {
    }

    public record CompletedRun(int sessionId,
                               String scenarioId,
                               String difficultyId,
                               int rawShame,
                               Set<UUID> participants,
                               File saveFile,
                               boolean endless,
                               int floorReached) {
        public CompletedRun {
            participants = participants == null ? Set.of() : Set.copyOf(participants);
        }
    }

    record Cell(int x, int z) {
    }
}
