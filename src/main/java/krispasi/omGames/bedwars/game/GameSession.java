package krispasi.omGames.bedwars.game;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.event.BedwarsMatchEventType;
import krispasi.omGames.bedwars.generator.GeneratorManager;
import krispasi.omGames.bedwars.item.CustomItemDefinition;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.TeamColor;
import krispasi.omGames.bedwars.timecapsule.TimeCapsuleItemData;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

/**
 * A single BedWars match: who plays in which team, and the way from the lobby to the end.
 *
 * <p>Everything else is in the parts of the match, for example {@link MatchBeds} or {@link MatchRespawns}.
 */
public class GameSession {
    public static final String ITEM_SHOP_TAG = "bw_item_shop";
    public static final String UPGRADES_SHOP_TAG = "bw_upgrades_shop";
    public static final String BED_BUG_TAG = "bw_bed_bug";
    public static final String DREAM_DEFENDER_TAG = "bw_dream_defender";
    public static final String CRYSTAL_TAG = "bw_crystal";
    public static final String CRYSTAL_EXPLOSION_TAG = "bw_crystal_exploded";
    public static final String HAPPY_GHAST_TAG = "bw_happy_ghast";
    public static final String CREEPING_CREEPER_TAG = "bw_creeping_creeper";
    public static final String ABYSSAL_RIFT_TAG = "bw_abyssal_rift";
    public static final String ABYSSAL_RIFT_DISPLAY_TAG = "bw_abyssal_rift_display";
    public static final String ABYSSAL_RIFT_NAME_TAG = "bw_abyssal_rift_nameplate";
    public static final String ELYTRA_STRIKE_ACTIVE_ITEM_ID = "elytra_strike_active";
    static final double DEFAULT_PLAYER_SCALE = 1.0;
    static final double DEFAULT_PLAYER_MOVEMENT_SPEED = 0.1;
    static final double DEFAULT_PLAYER_STEP_HEIGHT = 0.6;
    private static final Duration TITLE_FADE_IN = Duration.ofMillis(300);
    private static final Duration TITLE_STAY = Duration.ofSeconds(3);
    private static final Duration TITLE_FADE_OUT = Duration.ofSeconds(1);
    static final Title.Times DEFAULT_TITLE_TIMES =
            Title.Times.times(TITLE_FADE_IN, TITLE_STAY, TITLE_FADE_OUT);
    static final Title.Times ALERT_TITLE_TIMES =
            DEFAULT_TITLE_TIMES;
    static final int IN_THIS_ECONOMY_MIN_BOUNTY = 1;
    static final Set<Material> PICKAXE_MATERIALS = EnumSet.of(
            Material.WOODEN_PICKAXE,
            Material.STONE_PICKAXE,
            Material.IRON_PICKAXE,
            Material.GOLDEN_PICKAXE,
            Material.DIAMOND_PICKAXE
    );
    static final Set<Material> AXE_MATERIALS = EnumSet.of(
            Material.WOODEN_AXE,
            Material.STONE_AXE,
            Material.IRON_AXE,
            Material.GOLDEN_AXE,
            Material.DIAMOND_AXE
    );
    static final Set<Material> ATTACK_MATERIALS = EnumSet.of(
            Material.WOODEN_SWORD,
            Material.STONE_SWORD,
            Material.IRON_SWORD,
            Material.DIAMOND_SWORD,
            Material.MACE,
            Material.NETHERITE_SPEAR,
            Material.WOODEN_AXE,
            Material.STONE_AXE,
            Material.IRON_AXE,
            Material.GOLDEN_AXE,
            Material.DIAMOND_AXE,
            Material.TRIDENT
    );
    private static final int START_COUNTDOWN_SECONDS = 5;
    static final int RESPAWN_DELAY_SECONDS = 5;

    final BedwarsManager bedwarsManager;
    final Arena arena;
    final Map<UUID, TeamColor> assignments = new HashMap<>();
    final Set<UUID> frozenPlayers = new HashSet<>();
    final Set<TeamColor> teamsInMatch = EnumSet.noneOf(TeamColor.class);
    final List<BukkitTask> tasks = new ArrayList<>();
    GeneratorManager generatorManager;
    GameState state = GameState.IDLE;
    final JavaPlugin plugin;
    long matchStartMillis;
    int startCountdownRemaining;
    int maxTeamSize = 4;
    boolean statsEnabled = true;
    boolean testMode;
    final GameSessionCustomItemRuntime customItemRuntime;
    final GameSessionProximityMineRuntime proximityMineRuntime;
    final GameSessionFalloutRuntime falloutRuntime;
    final GameSessionSpinjitzuRuntime spinjitzuRuntime;
    final GameSessionMoonBigAsteroidRuntime moonBigAsteroidRuntime;
    private final GameSessionTimeCapsuleRuntime timeCapsuleRuntime;
    final GameSessionKarmaRuntime karmaRuntime;
    final GameSessionRaptureRuntime raptureRuntime;
    final GameSessionWardenFamilyRuntime wardenFamilyRuntime;
    private final MatchLobby lobby;
    private final MatchPhases phases;
    private final MatchEvents events;
    private final MatchRotatingItems rotatingItems;
    private final MatchEquipment equipment;
    private final MatchSkins skins;
    private final MatchInventories inventories;
    private final MatchEnderChests enderChests;
    private final MatchSidebar sidebar;
    private final MatchConnections connections;
    private final MatchRespawns respawns;
    private final MatchCombat combat;
    private final MatchBeds beds;
    private final MatchWorld world;
    private final MatchShopkeepers shopkeepers;
    private final MatchPurchases purchases;
    private final MatchTraps traps;
    private final MatchUpgrades upgrades;
    private final MatchBases bases;
    private final MatchAttributes attributes;
    private final MatchSpectators spectators;
    private final MatchPartyExp partyExp;

    public GameSession(BedwarsManager bedwarsManager, Arena arena) {
        this.bedwarsManager = bedwarsManager;
        this.plugin = bedwarsManager.getPlugin();
        this.arena = arena;
        this.lobby = new MatchLobby(this);
        this.phases = new MatchPhases(this);
        this.events = new MatchEvents(this);
        this.rotatingItems = new MatchRotatingItems(this);
        this.equipment = new MatchEquipment(this);
        this.skins = new MatchSkins(this);
        this.inventories = new MatchInventories(this);
        this.enderChests = new MatchEnderChests(this);
        this.sidebar = new MatchSidebar(this);
        this.connections = new MatchConnections(this);
        this.respawns = new MatchRespawns(this);
        this.combat = new MatchCombat(this);
        this.beds = new MatchBeds(this);
        this.world = new MatchWorld(this);
        this.shopkeepers = new MatchShopkeepers(this);
        this.purchases = new MatchPurchases(this);
        this.traps = new MatchTraps(this);
        this.upgrades = new MatchUpgrades(this);
        this.bases = new MatchBases(this);
        this.attributes = new MatchAttributes(this);
        this.spectators = new MatchSpectators(this);
        this.partyExp = new MatchPartyExp(this);
        this.moonBigAsteroidRuntime = new GameSessionMoonBigAsteroidRuntime(this, tasks);
        this.proximityMineRuntime = new GameSessionProximityMineRuntime(this, assignments, tasks);
        this.falloutRuntime = new GameSessionFalloutRuntime(this, assignments, tasks);
        this.spinjitzuRuntime = new GameSessionSpinjitzuRuntime(this, assignments, tasks);
        this.customItemRuntime = new GameSessionCustomItemRuntime(
                this,
                arena,
                assignments,
                respawns.eliminatedPlayers,
                respawns.pendingRespawns,
                teamsInMatch,
                tasks);
        this.timeCapsuleRuntime = new GameSessionTimeCapsuleRuntime(this, bedwarsManager.getTimeCapsuleService());
        this.karmaRuntime = new GameSessionKarmaRuntime(this, bedwarsManager.getKarmaService());
        this.raptureRuntime = new GameSessionRaptureRuntime(this, assignments, tasks);
        this.wardenFamilyRuntime = new GameSessionWardenFamilyRuntime(this, tasks);
    }

    public MatchLobby lobby() {
        return lobby;
    }

    public MatchPhases phases() {
        return phases;
    }

    public MatchEvents events() {
        return events;
    }

    public MatchRotatingItems rotatingItems() {
        return rotatingItems;
    }

    public MatchEquipment equipment() {
        return equipment;
    }

    MatchSkins skins() {
        return skins;
    }

    public MatchInventories inventories() {
        return inventories;
    }

    public MatchEnderChests enderChests() {
        return enderChests;
    }

    public MatchSidebar sidebar() {
        return sidebar;
    }

    public MatchConnections connections() {
        return connections;
    }

    public MatchRespawns respawns() {
        return respawns;
    }

    public MatchCombat combat() {
        return combat;
    }

    public MatchBeds beds() {
        return beds;
    }

    public MatchWorld world() {
        return world;
    }

    public MatchShopkeepers shopkeepers() {
        return shopkeepers;
    }

    public MatchPurchases purchases() {
        return purchases;
    }

    public MatchTraps traps() {
        return traps;
    }

    public MatchUpgrades upgrades() {
        return upgrades;
    }

    public MatchBases bases() {
        return bases;
    }

    public MatchAttributes attributes() {
        return attributes;
    }

    public MatchSpectators spectators() {
        return spectators;
    }

    public MatchPartyExp partyExp() {
        return partyExp;
    }

    public static Title.Times sharedTitleTimes() {
        return DEFAULT_TITLE_TIMES;
    }

    public Arena getArena() {
        return arena;
    }

    public BedwarsManager getBedwarsManager() {
        return bedwarsManager;
    }

    public GameState getState() {
        return state;
    }

    public boolean isStarting() {
        return state == GameState.STARTING;
    }

    public boolean isLobby() {
        return state == GameState.LOBBY;
    }

    public boolean isRunning() {
        return state == GameState.RUNNING;
    }

    public boolean isActive() {
        return state == GameState.LOBBY || state == GameState.STARTING || state == GameState.RUNNING;
    }

    public boolean isStatsEnabled() {
        return statsEnabled;
    }

    public void setStatsEnabled(boolean statsEnabled) {
        this.statsEnabled = statsEnabled;
    }

    public boolean isTestMode() {
        return testMode;
    }

    public void setTestMode(boolean testMode) {
        this.testMode = testMode;
    }

    public void assignTeam(UUID playerId, TeamColor team) {
        if (team == null) {
            assignments.remove(playerId);
        } else {
            assignments.put(playerId, team);
        }
        if (state == GameState.LOBBY) {
            updateTeamsInMatch();
        }
    }

    public TeamColor getTeam(UUID playerId) {
        return assignments.get(playerId);
    }

    public Map<UUID, TeamColor> getAssignments() {
        return Collections.unmodifiableMap(assignments);
    }

    public int getMaxTeamSize() {
        return maxTeamSize;
    }

    public void setMaxTeamSize(int size) {
        maxTeamSize = Math.max(1, Math.min(4, size));
    }

    public int getTeamMemberCount(TeamColor team) {
        if (team == null) {
            return 0;
        }
        int count = 0;
        for (TeamColor assigned : assignments.values()) {
            if (team.equals(assigned)) {
                count++;
            }
        }
        return count;
    }

    public boolean isTeamFull(TeamColor team) {
        return team != null && getTeamMemberCount(team) >= maxTeamSize;
    }

    public int getAssignedCount() {
        return assignments.size();
    }

    public boolean isParticipant(UUID playerId) {
        return assignments.containsKey(playerId);
    }

    public boolean isFrozen(UUID playerId) {
        return frozenPlayers.contains(playerId);
    }

    public boolean beginChestLockpick(Player player, Block chestBlock) {
        return customItemRuntime.beginChestLockpick(player, bases.resolveBaseOwner(chestBlock), chestBlock, plugin);
    }

    public boolean beginEnderChestLockpick(Player player, Block chestBlock, UUID targetPlayerId) {
        return customItemRuntime.beginEnderChestLockpick(player,
                bases.resolveBaseOwner(chestBlock),
                chestBlock,
                targetPlayerId,
                plugin);
    }

    public boolean isWardenFamilyEntity(Entity entity) {
        return wardenFamilyRuntime != null && wardenFamilyRuntime.isWardenFamilyEntity(entity);
    }

    public void handleWardenFamilyDeath(Entity entity) {
        if (wardenFamilyRuntime != null) {
            wardenFamilyRuntime.handleDeath(entity);
        }
    }

    public void handleWardenFamilyDamage(EntityDamageEvent event) {
        if (wardenFamilyRuntime != null) {
            wardenFamilyRuntime.handleDamage(event);
        }
    }

    public void handleWardenFamilyTarget(org.bukkit.event.entity.EntityTargetLivingEntityEvent event) {
        if (wardenFamilyRuntime != null) {
            wardenFamilyRuntime.handleTarget(event);
        }
    }

    public boolean activateElytraStrike(Player player, CustomItemDefinition custom) {
        return customItemRuntime.activateElytraStrike(player, custom, plugin);
    }

    public boolean activateRailgunBlast(Player player, CustomItemDefinition custom) {
        return customItemRuntime.activateRailgunBlast(player, custom, plugin);
    }

    public boolean activateUnstableTeleportationDevice(Player player, CustomItemDefinition custom) {
        return customItemRuntime.activateUnstableTeleportationDevice(player, custom);
    }

    public boolean activateMiracleOfTheStars(Player player, CustomItemDefinition custom) {
        return customItemRuntime.activateMiracleOfTheStars(player, custom, plugin);
    }

    public boolean activateSpinjitzu(Player player, CustomItemDefinition custom) {
        return spinjitzuRuntime != null && spinjitzuRuntime.activate(player, custom);
    }

    public boolean activateSteelShell(Player player, CustomItemDefinition custom) {
        return customItemRuntime.activateSteelShell(player, custom, plugin);
    }

    public boolean isSpinjitzuDamageImmune(Player player, EntityDamageEvent.DamageCause cause) {
        return spinjitzuRuntime != null && spinjitzuRuntime.isDamageImmune(player, cause);
    }

    public boolean activateTimeCapsule(Player player, ItemStack item, CustomItemDefinition custom) {
        return timeCapsuleRuntime != null && timeCapsuleRuntime.activate(player, item, custom);
    }

    public boolean activateShockCell(Player player, ItemStack item, CustomItemDefinition custom, boolean firing) {
        return customItemRuntime.activateShockCell(player, item, custom, firing);
    }

    public boolean handleWoodooDollHit(Player attacker, Player victim) {
        return karmaRuntime != null && karmaRuntime.handleWoodooDollHit(attacker, victim);
    }

    public int addTemporaryKarma(UUID playerId, int amount) {
        return karmaRuntime != null ? karmaRuntime.addTemporaryKarma(playerId, amount) : 0;
    }

    public int getTemporaryKarma(UUID playerId) {
        return karmaRuntime != null ? karmaRuntime.getTemporaryKarma(playerId) : 0;
    }

    public int getTotalKarma(UUID playerId) {
        return karmaRuntime != null ? karmaRuntime.getTotalKarma(playerId) : 0;
    }

    public int triggerKarmaCause() {
        return karmaRuntime != null ? karmaRuntime.triggerEventsForEligiblePlayers() : 0;
    }

    public boolean isKarmaAnvil(Entity entity) {
        return karmaRuntime != null && karmaRuntime.isKarmaAnvil(entity);
    }

    public boolean isKarmaLightning(Entity entity) {
        return karmaRuntime != null && karmaRuntime.isKarmaLightning(entity);
    }

    public void clearTrackedKarmaAnvil(UUID entityId) {
        if (karmaRuntime != null) {
            karmaRuntime.clearTrackedAnvil(entityId);
        }
    }

    public boolean handleTimeCapsuleInventoryClose(Player player, Inventory inventory) {
        return timeCapsuleRuntime != null && timeCapsuleRuntime.handleInventoryClose(player, inventory);
    }

    public void handleElytraStrikeMovement(Player player) {
        customItemRuntime.handleElytraStrikeMovement(player);
    }

    public void handleProximityMineMovement(Player player) {
        if (proximityMineRuntime != null) {
            proximityMineRuntime.handleMovement(player);
        }
    }

    public boolean placeProximityMine(Player player, Block block, ItemStack item) {
        return proximityMineRuntime != null && proximityMineRuntime.place(player, block, item);
    }

    public Location getRailgunChargeLockedLocation(Player player) {
        return customItemRuntime.getRailgunChargeLockedLocation(player);
    }

    public boolean handleElytraStrikeFlightToggle(Player player) {
        return customItemRuntime.handleElytraStrikeFlightToggle(player);
    }

    public boolean isActiveElytraStrikeItem(ItemStack item) {
        return customItemRuntime.isActiveElytraStrikeItem(item);
    }

    private void clearAllElytraStrikes(boolean restoreChestplate) {
        customItemRuntime.clearAllElytraStrikes(restoreChestplate);
    }

    void clearElytraStrike(Player player, boolean restoreChestplate, boolean grantLandingRegen) {
        customItemRuntime.clearElytraStrike(player, restoreChestplate, grantLandingRegen);
    }

    public boolean deployAbyssalRift(Player player, CustomItemDefinition custom, Block clickedBlock) {
        return customItemRuntime.deployAbyssalRift(player, custom, clickedBlock, plugin);
    }

    public boolean deployTowerChest(Player player, Block clickedBlock, BlockFace clickedFace) {
        return customItemRuntime.deployTowerChest(player, clickedBlock, clickedFace, plugin);
    }

    public boolean isAbyssalRiftEntity(Entity entity) {
        return customItemRuntime.isAbyssalRiftEntity(entity);
    }

    public boolean damageAbyssalRift(Entity entity, Player attacker, double damage) {
        return customItemRuntime.damageAbyssalRift(entity, attacker, damage);
    }

    private void clearAbyssalRifts() {
        customItemRuntime.clearAbyssalRifts();
    }

    void safeRun(String context, Runnable action) {
        try {
            action.run();
        } catch (Exception ex) {
            if (plugin != null) {
                plugin.getLogger().log(Level.SEVERE, "BedWars error in " + context, ex);
            } else {
                Bukkit.getLogger().log(Level.SEVERE, "BedWars error in " + context, ex);
            }
        }
    }

    void updateTeamsInMatch() {
        teamsInMatch.clear();
        for (TeamColor team : assignments.values()) {
            if (team != null) {
                teamsInMatch.add(team);
            }
        }
    }

    public void startLobby(JavaPlugin plugin, Player initiator, int lobbySeconds) {
        stopInternal();
        resetState();
        state = GameState.LOBBY;
        this.lobby.lobbyInitiatorId = initiator != null ? initiator.getUniqueId() : null;
        world.prepareWorld();
        updateTeamsInMatch();
        upgrades.initializeTeamUpgrades();
        bases.initializeBaseCenters();
        beds.initializeBeds();
        beds.applyBedLayout();
        this.lobby.createTemporaryMapLobbyIsland();

        this.lobby.lobbyCountdownRemaining = Math.max(0, lobbySeconds);
        this.lobby.lobbyCountdownPaused = false;
        startCountdownRemaining = this.lobby.lobbyCountdownRemaining;

        Location lobby = this.lobby.resolveMapLobbyLocation();
        for (Map.Entry<UUID, TeamColor> entry : assignments.entrySet()) {
            if (entry.getValue() == null) {
                continue;
            }
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null) {
                continue;
            }
            if (lobby != null) {
                player.teleport(lobby);
                player.setRespawnLocation(lobby, true);
            }
            player.getInventory().clear();
            this.lobby.applyLobbyBuffs(player);
            double maxHealth = player.getMaxHealth();
            player.setHealth(Math.max(1.0, maxHealth));
            player.setGameMode(GameMode.SURVIVAL);
            player.setAllowFlight(false);
            player.setFlying(false);
            if (this.lobby.isLobbyInitiator(player.getUniqueId())) {
                this.lobby.giveLobbyControlItems(player);
            }
            if (this.lobby.teamPickEnabled) {
                this.lobby.giveTeamSelectItem(player);
            }
        }

        this.lobby.startLobbyCountdown();
        sidebar.startSidebarUpdates();
    }

    public void start(JavaPlugin plugin, Player initiator) {
        start(plugin, initiator, START_COUNTDOWN_SECONDS);
    }

    public void start(JavaPlugin plugin, Player initiator, int countdownSeconds) {
        stopInternal();
        resetState();
        state = GameState.STARTING;
        world.prepareWorld();
        updateTeamsInMatch();
        upgrades.initializeTeamUpgrades();
        events.rollMatchEvent();
        events.applyPreMatchEventSetup();
        bases.initializeBaseCenters();
        beds.initializeBeds();
        beds.applyBedLayout();
        rotatingItems.rollRotatingItems();
        events.applyMatchEventRotatingOverrides();
        shopkeepers.spawnShops();
        startCountdownRemaining = Math.max(0, countdownSeconds);
        List<UUID> startingParticipants = new ArrayList<>();
        for (Map.Entry<UUID, TeamColor> entry : assignments.entrySet()) {
            // Someone who is offline cannot receive their reward, so it stays for a later match.
            if (entry.getValue() != null && Bukkit.getPlayer(entry.getKey()) != null) {
                startingParticipants.add(entry.getKey());
            }
        }
        Map<UUID, ItemStack> startingTimeCapsules = timeCapsuleRuntime != null
                ? timeCapsuleRuntime.createMatchRewardItems(startingParticipants)
                : Map.of();

        Location respawnLobby = lobby.resolveMapLobbyLocation();
        for (Map.Entry<UUID, TeamColor> entry : assignments.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            TeamColor team = entry.getValue();
            if (player == null) {
                // Counts as disconnected, so the team can still be eliminated without them.
                connections.disconnectedParticipants.add(entry.getKey());
                continue;
            }
            if (team == null) {
                continue;
            }
            Location spawn = arena.getSpawn(team);
            if (spawn == null) {
                initiator.sendMessage(Component.text("Missing spawn for team " + team.displayName() + ".", NamedTextColor.RED));
                continue;
            }
            player.teleport(spawn);
            player.getInventory().clear();
            player.setFoodLevel(20);
            player.setSaturation(20.0f);
            double maxHealth = player.getMaxHealth();
            player.setHealth(Math.max(1.0, maxHealth));
            equipment.giveStarterKit(player, team);
            equipment.applyPermanentItemsWithShield(player, team);
            ItemStack startingTimeCapsule = startingTimeCapsules.get(player.getUniqueId());
            if (startingTimeCapsule != null) {
                inventories.giveItem(player, startingTimeCapsule);
                String sourcePlayerName = TimeCapsuleItemData.getSourcePlayerName(startingTimeCapsule);
                if (sourcePlayerName != null && !sourcePlayerName.isBlank()) {
                    player.sendMessage(Component.text("You received ", NamedTextColor.YELLOW)
                            .append(Component.text(sourcePlayerName, NamedTextColor.AQUA))
                            .append(Component.text("'s Time Capsule from a previous match.", NamedTextColor.YELLOW)));
                } else {
                    player.sendMessage(Component.text("You received a Time Capsule from a previous match.", NamedTextColor.YELLOW));
                }
            }
            player.setGameMode(GameMode.SURVIVAL);
            player.setAllowFlight(false);
            player.setFlying(false);
            frozenPlayers.add(player.getUniqueId());
            player.sendMessage(Component.text("You are on the ").append(team.displayComponent()).append(Component.text(" team.")));
            if (respawnLobby != null) {
                player.setRespawnLocation(respawnLobby, true);
            }
        }

        startCountdown(countdownSeconds);
        sidebar.startSidebarUpdates();
    }

    public void stop() {
        stopInternal();
        world.cleanupWorld();
        if (world.worldJournal != null && arena.getWorld() != null) {
            world.worldJournal.finish(arena.getWorld());
            world.worldJournal = null;
        }
        resetState();
        state = GameState.IDLE;
    }

    void playSoundToParticipants(Sound sound, float volume, float pitch) {
        for (UUID playerId : assignments.keySet()) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                player.playSound(player.getLocation(), sound, volume, pitch);
            }
        }
    }

    private void startCountdown(int seconds) {
        if (seconds <= 0) {
            beginRunning();
            return;
        }
        BukkitTask task = new BukkitRunnable() {
            private int remaining = seconds;

            @Override
            public void run() {
                safeRun("startCountdown", () -> {
                    if (state != GameState.STARTING) {
                        cancel();
                        return;
                    }
                    if (remaining <= 0) {
                        showTitleAll(Component.text("GO!", NamedTextColor.GREEN), Component.empty());
                        beginRunning();
                        cancel();
                        return;
                    }
                    startCountdownRemaining = remaining;
                    showTitleAll(Component.text("Starting in " + remaining, NamedTextColor.YELLOW), Component.empty());
                    remaining--;
                });
            }
        }.runTaskTimer(plugin, 0L, 20L);
        tasks.add(task);
    }

    void beginMatchFromLobby() {
        if (lobby.lobbyCountdownTask != null) {
            lobby.lobbyCountdownTask.cancel();
            lobby.lobbyCountdownTask = null;
        }
        Player initiator = lobby.lobbyInitiatorId != null ? Bukkit.getPlayer(lobby.lobbyInitiatorId) : null;
        if (initiator == null) {
            initiator = Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
        }
        if (initiator == null) {
            stop();
            return;
        }
        start(plugin, initiator, 0);
    }

    private void beginRunning() {
        state = GameState.RUNNING;
        frozenPlayers.clear();
        matchStartMillis = System.currentTimeMillis();
        startCountdownRemaining = 0;
        events.inThisEconomyBounties.clear();
        if (events.activeMatchEvent == BedwarsMatchEventType.IN_THIS_ECONOMY) {
            for (UUID playerId : assignments.keySet()) {
                if (isParticipant(playerId)) {
                    events.inThisEconomyBounties.put(playerId, IN_THIS_ECONOMY_MIN_BOUNTY);
                }
            }
        }
        connections.countGamesOfPresentPlayers();
        generatorManager = new GeneratorManager(plugin, arena, (GameSession) this);
        upgrades.syncForgeTiers();
        events.applyPreStartGeneratorEventOverrides();
        generatorManager.start();
        upgrades.startUpgradeTasks();
        upgrades.startRegenTask();
        phases.scheduleGameEvents();
        events.applyMatchEventToParticipants();
        events.startMatchEventTasks();
        events.announceMatchEvent();
        rotatingItems.announceCurrentRotatingItems();
        if (karmaRuntime != null) {
            karmaRuntime.start(plugin);
        }
    }

    boolean hasPlayers(TeamColor team) {
        for (TeamColor value : assignments.values()) {
            if (value == team) {
                return true;
            }
        }
        return false;
    }

    private void stopInternal() {
        partyExp.finalizeMatchParticipationPartyExp();
        partyExp.flushPendingPartyExpForOnlineParticipants();
        state = GameState.ENDING;
        lobby.removeTemporaryMapLobbyIsland();
        clearAllElytraStrikes(false);
        spinjitzuRuntime.reset();
        wardenFamilyRuntime.clear();
        clearAbyssalRifts();
        spectators.clearEditors();
        world.releaseForcedChunks();
        phases.restoreWorldBorder();
        events.restoreMatchEventWorldState();
        shopkeepers.despawnShops();
        world.despawnSummons();
        enderChests.closeFakeEnderChests();
        timeCapsuleRuntime.closeOpenInventories();
        karmaRuntime.stop();
        sidebar.clearSidebars();
        for (BukkitTask task : tasks) {
            task.cancel();
        }
        tasks.clear();
        moonBigAsteroidRuntime.reset();
        respawns.cancelAll();
        traps.cancelImmunities();
        if (generatorManager != null) {
            generatorManager.stop();
            generatorManager = null;
        }
        frozenPlayers.clear();
        lobby.cancelCountdown();
        matchStartMillis = 0L;
        startCountdownRemaining = 0;
    }

    private void resetState() {
        spectators.reset();
        respawns.reset();
        world.reset();
        events.reset();
        lobby.reset();
        beds.reset();
        enderChests.reset();
        sidebar.reset();
        rotatingItems.reset();
        connections.reset();
        combat.reset();
        partyExp.reset();
        purchases.reset();
        shopkeepers.reset();
        upgrades.reset();
        bases.reset();
        traps.reset();
        equipment.reset();
        phases.reset();
        timeCapsuleRuntime.reset();
        proximityMineRuntime.reset();
        falloutRuntime.reset();
        raptureRuntime.reset();
        spinjitzuRuntime.reset();
        moonBigAsteroidRuntime.reset();
        wardenFamilyRuntime.clear();
        karmaRuntime.reset();
        customItemRuntime.reset();
        teamsInMatch.clear();
    }

    void showTitleAll(Component title, Component subtitle) {
        Title message = Title.title(title, subtitle, DEFAULT_TITLE_TIMES);
        for (UUID playerId : assignments.keySet()) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                player.showTitle(message);
            }
        }
    }

    void showTitle(Player player, Component title, Component subtitle) {
        Title message = Title.title(title, subtitle, DEFAULT_TITLE_TIMES);
        player.showTitle(message);
    }

    void broadcast(Component message) {
        for (UUID playerId : assignments.keySet()) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                player.sendMessage(message);
            }
        }
    }

    record EventInfo(String label, int secondsRemaining) {
    }
}
