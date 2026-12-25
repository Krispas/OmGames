package krispasi.omGames.hallsofcarnage;

import java.io.IOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Ghosts, lives and what happens when everyone is dead.
 */
final class HallsLives {
    private static final int GAME_OVER_SHAME = 50;

    private final HallsSession session;
    private final JavaPlugin plugin;
    private final HallsScenario scenario;
    private final World world;
    private final Map<String, HallsItemType> itemTypes;
    private final Set<UUID> participants;
    final Set<UUID> ghostPlayers = new HashSet<>();
    boolean firstGhostCoinCacheDropped;
    private BukkitTask gameOverTask;
    int remainingLives;
    int lastCampFloor;
    HallsCampCheckpoint lastCampCheckpoint;

    HallsLives(HallsSession session) {
        this.session = session;
        this.plugin = session.plugin;
        this.scenario = session.scenario;
        this.world = session.world;
        this.itemTypes = session.itemTypes;
        this.participants = session.participants;
    }

    /**
     * Ends the attempt when everyone who is still online is a ghost and nobody came back to revive them.
     */
    void endRunIfOnlyGhostsRemain() {
        if (!session.running || session.transitioning || session.elevator().completingScenario) {
            return;
        }
        boolean anyoneOnline = participants.stream().anyMatch(id -> Bukkit.getPlayer(id) != null);
        if (anyoneOnline && allParticipantsGhosts()) {
            scheduleGameOver();
        }
    }

    boolean markLeftBehindPlayersAsGhosts() {
        if (participants.size() <= 1) {
            return false;
        }
        boolean leftBehind = false;
        for (UUID playerId : participants) {
            if (ghostPlayers.contains(playerId)) {
                continue;
            }
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.getWorld().equals(world) || session.elevator().isInsideElevator(player.getLocation())) {
                continue;
            }
            ghostPlayers.add(playerId);
            session.items().dropPlayerSessionInventory(player);
            applyGhostState(player);
            player.setHealth(1.0);
            session.elevator().teleportSessionPlayer(player, session.elevator().elevatorSpawnLocation());
            player.setFallDistance(0.0f);
            player.sendTitle("Left Behind", "The elevator descended without you.", 10, 70, 20);
            player.sendMessage(Component.text("You were left behind and became a ghost.", NamedTextColor.DARK_RED));
            announceGhost(player);
            world.playSound(player.getLocation(), Sound.ENTITY_WITHER_HURT, 0.7f, 0.6f);
            leftBehind = true;
        }
        return leftBehind;
    }

    boolean isAliveParticipant(UUID playerId) {
        if (playerId == null || ghostPlayers.contains(playerId)) {
            return false;
        }
        Player player = Bukkit.getPlayer(playerId);
        return player != null && player.getWorld().equals(world);
    }

    int maxAliveSculkPercent() {
        return session.sculkRuntime.maxSculkPercent(this::isAliveParticipant);
    }

    boolean reducePlayerSculk(UUID playerId, double amount) {
        if (playerId == null || amount <= 0.0) {
            return false;
        }
        int current = session.sculkRuntime.sculkPercent(playerId);
        if (current <= 0) {
            return false;
        }
        session.sculkRuntime.setSculk(playerId, Math.max(0.0, current - amount));
        Player player = Bukkit.getPlayer(playerId);
        if (player != null && player.getWorld().equals(world)) {
            player.sendActionBar(Component.text("Sculk pressure reduced to "
                    + session.sculkRuntime.sculkPercent(playerId) + "%.", NamedTextColor.AQUA));
        }
        return true;
    }

    void makeGhost(Player player) {
        ghostPlayers.add(player.getUniqueId());
        session.storage().addRunShame(5);
        session.researchCrates().leaveCarriedResearchCrate(player);
        session.items().dropPlayerSessionInventory(player);
        dropFirstGhostCoinCache(player);
        applyGhostState(player);
        player.setHealth(1.0);
        player.sendTitle("You are a ghost", "Wait for the next floor.", 10, 50, 20);
        announceGhost(player);
        world.playSound(player.getLocation(), Sound.ENTITY_WITHER_DEATH, 0.65f, 1.4f);
        if (allParticipantsGhosts()) {
            scheduleGameOver();
        }
    }

    private void announceGhost(Player ghost) {
        if (ghost == null) {
            return;
        }
        Component message = Component.empty().append(ghost.displayName())
                .append(Component.text(" succumbed to the halls.", NamedTextColor.AQUA));
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.getWorld().equals(world)) {
                player.sendMessage(message);
            }
        }
    }

    private void dropFirstGhostCoinCache(Player player) {
        int amount = session.activeFloorModifiers.firstGhostCoinCache();
        if (firstGhostCoinCacheDropped || amount <= 0 || player == null) {
            return;
        }
        firstGhostCoinCacheDropped = true;
        session.drops().dropSessionItem(player.getLocation().clone().add(0.0, 0.35, 0.0), session.items().coinItem(amount));
    }

    void applyGhostState(Player player) {
        player.setGameMode(GameMode.ADVENTURE);
        player.setInvisible(true);
        player.setAllowFlight(true);
        player.setFlying(true);
        player.getInventory().clear();
        session.items().applyInventoryLimit(player);
        player.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, PotionEffect.INFINITE_DURATION, 0, true, false, false));
        player.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, PotionEffect.INFINITE_DURATION, 0, true, false, false));
    }

    void clearGhostState(Player player) {
        if (player == null) {
            return;
        }
        ghostPlayers.remove(player.getUniqueId());
        player.setInvisible(false);
        player.setFlying(false);
        player.setAllowFlight(false);
        player.removePotionEffect(PotionEffectType.INVISIBILITY);
        player.removePotionEffect(PotionEffectType.GLOWING);
    }

    /**
     * Brings a ghost back before the next floor. They start at the elevator, because ghosts can hover above pits and traps.
     */
    boolean revive(Player player) {
        if (!session.running || session.transitioning || !ghostPlayers.contains(player.getUniqueId())) {
            return false;
        }
        if (gameOverTask != null) {
            cancelGameOverTask();
            if (!scenario.endless()) {
                session.storage().runShame = Math.max(0, session.storage().runShame - GAME_OVER_SHAME);
            }
            for (UUID playerId : participants) {
                Player participant = Bukkit.getPlayer(playerId);
                if (participant != null) {
                    // The game over title would stay for several seconds.
                    participant.clearTitle();
                }
            }
        }
        clearGhostState(player);
        healForElevatorArrival(player, true);
        session.elevator().teleportSessionPlayer(player, session.elevator().elevatorSpawnLocation());
        player.setFallDistance(0.0f);
        player.sendTitle("Revived", "You are back among the living.", 10, 50, 20);
        world.playSound(player.getLocation(), Sound.ITEM_TOTEM_USE, 0.6f, 1.2f);
        Component message = Component.empty().append(player.displayName())
                .append(Component.text(" was brought back to life.", NamedTextColor.GREEN));
        for (UUID playerId : participants) {
            Player participant = Bukkit.getPlayer(playerId);
            if (participant != null && participant.getWorld().equals(world)) {
                participant.sendMessage(message);
            }
        }
        return true;
    }

    void healForElevatorArrival(Player player, boolean wasGhost) {
        double maxHealth = player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH) == null
                ? player.getMaxHealth()
                : player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue();
        double targetHealth = wasGhost ? 10.0 : player.getHealth() + 6.0;
        player.setHealth(Math.min(maxHealth, Math.max(1.0, targetHealth)));
    }

    private boolean allParticipantsGhosts() {
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.getWorld().equals(world) && !ghostPlayers.contains(playerId)) {
                return false;
            }
        }
        return true;
    }

    private void scheduleGameOver() {
        if (gameOverTask != null) {
            return;
        }
        if (scenario.endless() && session.completionHandler != null) {
            session.completionHandler.accept(new HallsSession.CompletedRun(session.id, scenario.id(), session.difficultyId, 0,
                    Set.copyOf(participants), session.saver().saveFile(), true, session.currentFloor));
        }
        session.storage().addRunShame(GAME_OVER_SHAME);
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.getWorld().equals(world)) {
                String subtitle = lastCampFloor > 1 && remainingLives > 0
                        ? "Returning to camp. Lives left: " + (remainingLives - 1) + "."
                        : "Restarting from floor 1.";
                player.sendTitle("Game Over", subtitle, 10, 160, 20);
            }
        }
        gameOverTask = Bukkit.getScheduler().runTaskLater(plugin, this::restartFromGameOver, 200L);
    }

    private void restartFromGameOver() {
        gameOverTask = null;
        if (!session.running) {
            return;
        }
        Location protectedSpawn = session.elevator().elevatorSpawnLocation();
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.getWorld().equals(world)) {
                player.teleport(protectedSpawn);
                player.setFallDistance(0.0f);
            }
        }
        session.removeSessionEntities();
        if (lastCampFloor > 1 && remainingLives > 0) {
            restartFromLastCampLife(protectedSpawn);
            return;
        }
        resetRunState(true);
        try {
            session.elevator().buildStartArea();
        } catch (IOException ex) {
            plugin.getLogger().warning("Failed to restart Halls session " + session.id + " after game over: " + ex.getMessage());
            return;
        }
        session.elevator().openElevatorDoors();
        Location spawn = session.elevator().startRoomSpawn == null ? session.elevator().elevatorSpawnLocation() : session.elevator().startRoomSpawn;
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                player.getInventory().clear();
                player.getInventory().setArmorContents(null);
                player.getInventory().setItemInOffHand(null);
                session.totems().clearTotemBuffs(player);
                healPlayerToFull(player);
                clearGhostState(player);
                session.items().applyInventoryLimit(player);
                session.items().giveStarterItem(player);
                session.elevator().teleportSessionPlayer(player, spawn);
                player.sendTitle("Run Lost", "Back to floor 1.", 0, 45, 15);
            } else if (session.saver().offlineParticipants.containsKey(playerId)) {
                // The run restarted without them, so their old gear is gone as well.
                ItemStack[] hotbar = new ItemStack[9];
                HallsItemType starter = itemTypes.get(HallsPlayerItems.STARTER_ITEM_ID);
                hotbar[0] = starter == null ? null : HallsItemFactory.create(plugin, starter, 1);
                session.saver().replaceOfflineState(playerId, new HallsSaveData.PlayerState(
                        session.saver().offlineParticipants.get(playerId).state().name(), false, -1.0, 0.0, 0, 0,
                        hotbar, new ItemStack[4], null));
            }
        }
        session.saver().save("game-over-restart");
    }

    private void restartFromLastCampLife(Location protectedSpawn) {
        HallsCampCheckpoint checkpoint = lastCampCheckpoint;
        if (checkpoint == null) {
            remainingLives = Math.max(0, remainingLives - 1);
            resetRunState(false);
            session.saver().resetCampHarvestForNewRun();
        } else {
            restoreCampCheckpoint(checkpoint, Math.max(0, checkpoint.remainingLives() - 1));
            session.currentFloor = 0;
        }
        try {
            session.builder().buildCampFloor(lastCampFloor, false);
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("Failed to return Halls session " + session.id + " to camp after game over: " + ex.getMessage());
            if (protectedSpawn != null) {
                for (UUID playerId : participants) {
                    Player player = Bukkit.getPlayer(playerId);
                    if (player != null && player.getWorld().equals(world)) {
                        player.teleport(protectedSpawn);
                        player.setFallDistance(0.0f);
                    }
                }
            }
            return;
        }
        session.elevator().openElevatorDoors();
        Location spawn = session.elevator().elevatorSpawnLocation();
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                HallsSaveData.PlayerState state = checkpoint == null ? null : checkpoint.players().get(playerId);
                if (state == null) {
                    player.getInventory().clear();
                    player.getInventory().setArmorContents(null);
                    player.getInventory().setItemInOffHand(null);
                    session.totems().clearTotemBuffs(player);
                } else {
                    session.saver().restoreSavedPlayer(player, state);
                    session.totems().restoreSavedTotemBuffs(player, state);
                    session.saver().restoreSavedHealth(player, state);
                }
                clearGhostState(player);
                session.items().applyInventoryLimit(player);
                session.elevator().teleportSessionPlayer(player, spawn);
                player.sendTitle("Life Lost", remainingLives + " lives remain.", 0, 55, 15);
            } else if (session.saver().offlineParticipants.containsKey(playerId)) {
                HallsSaveData.PlayerState state = checkpoint == null ? null : checkpoint.players().get(playerId);
                session.saver().replaceOfflineState(playerId, state != null ? state : new HallsSaveData.PlayerState(
                        session.saver().offlineParticipants.get(playerId).state().name(), false, -1.0, 0.0, 0, 0,
                        new ItemStack[9], new ItemStack[4], null));
            }
        }
        session.saver().save("life-camp-restart");
    }

    void captureLastCampCheckpoint() {
        session.saver().captureCurrentCampState();
        session.elevator().captureElevatorChestContents(false);
        lastCampCheckpoint = new HallsCampCheckpoint(
                session.currentFloor,
                session.storage().woodScrap,
                session.storage().ironScrap,
                session.storage().diamondScrap,
                session.storage().redstoneScrap,
                session.storage().coins,
                session.storage().campBankCoins,
                session.storage().campKeys,
                session.storage().campKeysEarned,
                session.storage().researchPoints,
                Set.copyOf(session.storage().unlockedResearch),
                session.explorationFloorsSinceCamp,
                remainingLives,
                lastCampFloor,
                session.saver().cloneArray(session.elevator().elevatorChestContents, 27),
                session.saver().capturePlayerStates(),
                HallsCampCheckpoint.copyCampStates(session.saver().savedCampStates),
                HallsCampCheckpoint.copyCampDoors(session.saver().savedCampUnlockedDoors)
        );
    }

    private void restoreCampCheckpoint(HallsCampCheckpoint checkpoint, int restoredLives) {
        ghostPlayers.clear();
        session.saver().savedCampStates.clear();
        session.saver().savedCampStates.putAll(HallsCampCheckpoint.copyCampStates(checkpoint.camps()));
        session.saver().savedCampUnlockedDoors.clear();
        session.saver().savedCampUnlockedDoors.putAll(HallsCampCheckpoint.copyCampDoors(checkpoint.campUnlockedDoors()));
        session.elevator().elevatorChestContents = session.saver().cloneArray(checkpoint.elevatorChest(), 27);
        session.elevator().elevatorChestSnapshotLocked = true;
        session.storage().woodScrap = Math.max(0, checkpoint.woodScrap());
        session.storage().ironScrap = Math.max(0, checkpoint.ironScrap());
        session.storage().diamondScrap = Math.max(0, checkpoint.diamondScrap());
        session.storage().redstoneScrap = Math.max(0, checkpoint.redstoneScrap());
        session.storage().coins = Math.max(0, checkpoint.coins());
        session.storage().campBankCoins = Math.max(0, checkpoint.campBankCoins());
        session.storage().campKeys = Math.max(0, checkpoint.campKeys());
        session.storage().campKeysEarned = Math.max(0, checkpoint.campKeysEarned());
        session.storage().researchPoints = Math.max(0, checkpoint.researchPoints());
        session.storage().unlockedResearch.clear();
        session.storage().unlockedResearch.addAll(checkpoint.unlockedResearch());
        session.storage().unlockRootResearch();
        session.explorationFloorsSinceCamp = Math.max(0, checkpoint.explorationFloorsSinceCamp());
        remainingLives = restoredLives;
        lastCampFloor = Math.max(0, checkpoint.lastCampFloor());
        session.currentFloor = Math.max(1, checkpoint.floor());
        session.activeFloorModifiers = HallsFloorModifiers.none();
        firstGhostCoinCacheDropped = false;
        session.utilities().compassTrailCountdown = 0;
        session.utilities().utilityCooldowns.clear();
        session.combat().sculkMaulSplashCooldowns.clear();
        session.planner().scannedFloorModifiers.clear();
        session.totems().healthTotemLevels.clear();
        session.totems().speedTotemLevels.clear();
        session.sculkRuntime.clearAll();
        for (Map.Entry<UUID, HallsSaveData.PlayerState> entry : checkpoint.players().entrySet()) {
            HallsSaveData.PlayerState state = entry.getValue();
            session.sculkRuntime.setSculk(entry.getKey(), state.sculk());
            session.totems().restoreLegacyTotemLevel(session.totems().healthTotemLevels, entry.getKey(), state.healthTotemLevel());
            session.totems().restoreLegacyTotemLevel(session.totems().speedTotemLevels, entry.getKey(), state.speedTotemLevel());
        }
    }

    void healPlayerToFull(Player player) {
        if (player != null) {
            player.setHealth(maxHealth(player));
        }
    }

    double maxHealth(Player player) {
        AttributeInstance maxHealth = player.getAttribute(Attribute.MAX_HEALTH);
        return Math.max(1.0, maxHealth == null ? player.getMaxHealth() : maxHealth.getValue());
    }

    void resetRunState(boolean resetCampProgress) {
        ghostPlayers.clear();
        session.elevator().elevatorChestContents = new ItemStack[27];
        session.elevator().elevatorChestSnapshotLocked = false;
        session.storage().woodScrap = 0;
        session.storage().ironScrap = 0;
        session.storage().diamondScrap = 0;
        session.storage().redstoneScrap = 0;
        session.storage().coins = 0;
        if (resetCampProgress) {
            session.saver().savedCampStates.clear();
            session.saver().savedCampUnlockedDoors.clear();
            session.storage().campBankCoins = 0;
            session.storage().campKeys = 0;
            session.storage().campKeysEarned = 0;
            session.storage().runShame = 0;
            session.storage().researchPoints = 0;
            session.storage().unlockedResearch.clear();
            session.storage().unlockRootResearch();
            session.explorationFloorsSinceCamp = 0;
            remainingLives = scenario.camp().teamLives();
            lastCampFloor = 0;
        }
        session.activeFloorModifiers = HallsFloorModifiers.none();
        firstGhostCoinCacheDropped = false;
        session.utilities().compassTrailCountdown = 0;
        session.utilities().utilityCooldowns.clear();
        session.combat().sculkMaulSplashCooldowns.clear();
        session.planner().scannedFloorModifiers.clear();
        session.totems().healthTotemLevels.clear();
        session.totems().speedTotemLevels.clear();
        session.sculkRuntime.clearAll();
    }

    void cancelGameOverTask() {
        if (gameOverTask != null) {
            gameOverTask.cancel();
            gameOverTask = null;
        }
    }
}
