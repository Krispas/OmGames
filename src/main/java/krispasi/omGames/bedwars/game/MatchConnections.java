package krispasi.omGames.bedwars.game;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.BedState;
import krispasi.omGames.bedwars.model.TeamColor;
import krispasi.omGames.bedwars.recovery.MatchParticipantMarker;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/**
 * Players who join, leave or change the world while a match runs.
 */
public final class MatchConnections {
    private final GameSession session;
    private final BedwarsManager bedwarsManager;
    private final Arena arena;
    private final Map<UUID, TeamColor> assignments;
    /** Participants who are not in the match right now. Without a bed they do not keep their team alive. */
    final Set<UUID> disconnectedParticipants = new HashSet<>();
    /** The disconnected ones who are still online, but went to another world. */
    private final Set<UUID> leftArena = new HashSet<>();
    /** Participants whose game is in the stats already. */
    private final Set<UUID> countedGames = new HashSet<>();
    private boolean movingQuitter;

    MatchConnections(GameSession session) {
        this.session = session;
        this.bedwarsManager = session.bedwarsManager;
        this.arena = session.arena;
        this.assignments = session.assignments;
    }

    void reset() {
        disconnectedParticipants.clear();
        leftArena.clear();
        countedGames.clear();
    }

    /** True for a participant who is online, but went to another world. Nothing they carry belongs to the match. */
    boolean hasLeftArena(UUID playerId) {
        return leftArena.contains(playerId);
    }

    /** Counts the match in the stats, once, for a player who really takes part in it. */
    void countGame(UUID playerId) {
        if (session.statsEnabled && countedGames.add(playerId)) {
            bedwarsManager.getStatsService().addGamePlayed(playerId);
        }
    }

    void countGamesOfPresentPlayers() {
        for (UUID playerId : assignments.keySet()) {
            if (!disconnectedParticipants.contains(playerId)) {
                countGame(playerId);
            }
        }
    }

    public boolean removeParticipant(Player player) {
        if (player == null) {
            return false;
        }
        return removeParticipant(player.getUniqueId());
    }

    public boolean removeParticipant(UUID playerId) {
        if (!session.isParticipant(playerId)) {
            return false;
        }
        Player player = Bukkit.getPlayer(playerId);
        if (session.spinjitzuRuntime != null) {
            session.spinjitzuRuntime.clear(playerId);
        }
        assignments.remove(playerId);
        session.respawns().eliminatedPlayers.remove(playerId);
        session.respawns().pendingRespawns.remove(playerId);
        session.respawns().respawnGracePlayers.remove(playerId);
        session.frozenPlayers.remove(playerId);
        session.equipment().armorTiers.remove(playerId);
        session.equipment().pickaxeTiers.remove(playerId);
        session.equipment().axeTiers.remove(playerId);
        session.equipment().shearsUnlocked.remove(playerId);
        session.equipment().shieldUnlocked.remove(playerId);
        session.combat().killCounts.remove(playerId);
        session.events().inThisEconomyBounties.remove(playerId);
        session.purchases().playerPurchaseCounts.remove(playerId);
        session.respawns().pendingDeathKillCredits.remove(playerId);
        session.spectators().lockedCommandSpectators.remove(playerId);
        disconnectedParticipants.remove(playerId);
        leftArena.remove(playerId);
        session.combat().lastCombatTimes.remove(playerId);
        session.combat().lastDamagers.remove(playerId);
        session.combat().lastDamagerTimes.remove(playerId);
        session.combat().lastDamageTimes.remove(playerId);
        session.upgrades().lastRegenTimes.remove(playerId);
        session.partyExp().pendingPartyExp.remove(playerId);
        session.respawns().cancelRespawnCountdown(playerId);
        session.respawns().removeRespawnProtection(playerId);
        BukkitTask respawnTask = session.respawns().respawnTasks.remove(playerId);
        if (respawnTask != null) {
            respawnTask.cancel();
        }
        session.sidebar().restoreSidebar(playerId);
        if (player != null) {
            session.upgrades().clearUpgradeEffects(player);
            MatchParticipantMarker.remove(bedwarsManager.getPlugin(), player);
        }
        session.enderChests().fakeEnderChests.remove(playerId);
        if (session.karmaRuntime != null) {
            session.karmaRuntime.handleParticipantRemoved(playerId);
        }
        if (session.state == GameState.LOBBY) {
            session.updateTeamsInMatch();
        }
        return true;
    }

    public boolean forceJoin(Player player, TeamColor team) {
        if (player == null || team == null) {
            return false;
        }
        if (!session.isActive()) {
            return false;
        }
        if (session.state != GameState.LOBBY && !session.teamsInMatch.contains(team)) {
            return false;
        }
        Location spawn = null;
        if (session.state != GameState.LOBBY) {
            spawn = arena.getSpawn(team);
            if (spawn == null) {
                return false;
            }
        }
        UUID playerId = player.getUniqueId();
        session.spectators().removeEditor(player);
        session.spectators().removeLockedCommandSpectator(playerId);
        assignments.put(playerId, team);
        disconnectedParticipants.remove(playerId);
        leftArena.remove(playerId);
        session.respawns().eliminatedPlayers.remove(playerId);
        session.respawns().pendingRespawns.remove(playerId);
        session.respawns().respawnGracePlayers.remove(playerId);
        session.frozenPlayers.remove(playerId);
        session.respawns().cancelRespawnCountdown(playerId);
        session.respawns().removeRespawnProtection(playerId);
        BukkitTask respawnTask = session.respawns().respawnTasks.remove(playerId);
        if (respawnTask != null) {
            respawnTask.cancel();
        }
        session.lobby().applyLobbyBuffs(player);
        double maxHealth = player.getMaxHealth();
        player.setHealth(Math.max(1.0, maxHealth));

        if (session.state == GameState.LOBBY) {
            session.updateTeamsInMatch();
            Location lobby = session.lobby().resolveMapLobbyLocation();
            if (lobby != null) {
                player.teleport(lobby);
            }
            player.getInventory().clear();
            player.setGameMode(GameMode.SURVIVAL);
            player.setAllowFlight(false);
            player.setFlying(false);
            session.spectators().hideEditorsFrom(player);
            session.sidebar().updateSidebarForPlayer(player);
            return true;
        }

        player.teleport(spawn);
        player.getInventory().clear();
        session.equipment().giveStarterKit(player, team);
        session.equipment().applyPermanentItemsWithShield(player, team);
        player.setGameMode(GameMode.SURVIVAL);
        player.setAllowFlight(false);
        player.setFlying(false);
        if (session.state == GameState.STARTING) {
            session.frozenPlayers.add(playerId);
        } else if (session.state == GameState.RUNNING) {
            session.respawns().grantRespawnProtection(player);
            countGame(playerId);
            if (session.karmaRuntime != null) {
                session.karmaRuntime.handleParticipantJoined(playerId);
            }
        }
        session.spectators().hideEditorsFrom(player);
        session.sidebar().updateSidebarForPlayer(player);
        return true;
    }

    void removeDisconnectedParticipantsWithoutRespawnGrace(TeamColor team) {
        if (team == null) {
            return;
        }
        for (UUID playerId : new ArrayList<>(disconnectedParticipants)) {
            if (assignments.get(playerId) != team || session.respawns().respawnGracePlayers.contains(playerId)) {
                continue;
            }
            removeParticipant(playerId);
        }
    }

    /**
     * Takes the match gear from a participant who teleports out of the arena. This has to happen before the teleport,
     * because afterwards the inventory may belong to the other world.
     */
    public void handleTeleportOut(Player player, Location destination) {
        if (destination != null && isLeavingMatch(player) && session.world().isInArenaWorld(player.getWorld())
                && !session.world().isInArenaWorld(destination.getWorld())) {
            player.closeInventory();
            player.setItemOnCursor(null);
            player.getInventory().clear();
        }
    }

    public void handleWorldChange(Player player, World from) {
        if (session.world().isInArenaWorld(from) && !session.world().isInArenaWorld(player.getWorld())
                && isLeavingMatch(player)) {
            handleLeftArena(player);
        } else if (session.world().isInArenaWorld(player.getWorld()) && leftArena.remove(player.getUniqueId())) {
            handlePlayerJoin(player);
            return;
        }
        if (!session.world().isInArenaWorld(player.getWorld())) {
            session.clearElytraStrike(player, false, false);
            if (session.spinjitzuRuntime != null) {
                session.spinjitzuRuntime.clear(player.getUniqueId());
            }
            session.upgrades().clearUpgradeEffects(player);
        } else if (session.isParticipant(player.getUniqueId())) {
            session.upgrades().applyTeamUpgrades(player, session.getTeam(player.getUniqueId()));
        }
        session.sidebar().updateSidebarForPlayer(player);
    }

    private boolean isLeavingMatch(Player player) {
        return !movingQuitter && session.isParticipant(player.getUniqueId())
                && (session.state == GameState.STARTING || session.state == GameState.RUNNING);
    }

    /** Going to another world counts like leaving the server: only a bed allows to come back. */
    private void handleLeftArena(Player player) {
        UUID playerId = player.getUniqueId();
        TeamColor team = session.getTeam(playerId);
        boolean eliminated = session.respawns().eliminatedPlayers.contains(playerId);
        if (eliminated || session.respawns().pendingRespawns.contains(playerId)) {
            player.setGameMode(GameMode.SURVIVAL);
            player.setAllowFlight(false);
            player.setFlying(false);
        }
        Location respawn = player.getRespawnLocation();
        if (respawn != null && session.world().isInArenaWorld(respawn.getWorld())) {
            player.setRespawnLocation(bedwarsManager.getLobbyLocation(), true);
        }
        MatchParticipantMarker.remove(bedwarsManager.getPlugin(), player);
        session.frozenPlayers.remove(playerId);
        stopTimers(player);
        if (eliminated || session.state == GameState.STARTING || canRejoinRunningParticipant(playerId, team)) {
            // Eliminated players stay in the match for the result of their team.
            disconnectedParticipants.add(playerId);
            leftArena.add(playerId);
            if (!eliminated) {
                player.sendMessage(Component.text("You left the match. While your bed stands, you can come back"
                        + " by reconnecting in the BedWars lobby.", NamedTextColor.YELLOW));
            }
            return;
        }
        player.sendMessage(Component.text("You left the match.", NamedTextColor.YELLOW));
        removeParticipant(playerId);
        if (team != null) {
            session.respawns().checkTeamEliminated(team);
        }
    }

    private void stopTimers(Player player) {
        UUID playerId = player.getUniqueId();
        session.respawns().cancelRespawnCountdown(playerId);
        session.respawns().removeRespawnProtection(playerId);
        session.traps().clearTrapImmunity(playerId);
        BukkitTask task = session.respawns().respawnTasks.remove(playerId);
        if (task != null) {
            task.cancel();
        }
        session.clearElytraStrike(player, false, false);
        if (session.spinjitzuRuntime != null) {
            session.spinjitzuRuntime.clear(playerId);
        }
        session.upgrades().clearUpgradeEffects(player);
    }

    public void handlePlayerQuit(Player player) {
        if (player == null) {
            return;
        }
        UUID playerId = player.getUniqueId();
        if (leftArena.contains(playerId)) {
            // Already handled when they left, and their effects now belong to another world.
            return;
        }
        TeamColor team = session.getTeam(playerId);
        boolean participant = session.isParticipant(playerId);
        boolean sessionSpectator = session.sidebar().isSessionSpectator(player) || session.spectators().isLockedCommandSpectator(playerId);
        boolean canReturnToRunningMatch = session.state == GameState.RUNNING && participant
                && canRejoinRunningParticipant(playerId, team);
        stopTimers(player);
        if ((participant || sessionSpectator) && session.world().isInArenaWorld(player.getWorld())) {
            movingQuitter = true;
            try {
                movePlayerToQuitLobby(player);
            } finally {
                movingQuitter = false;
            }
        }
        if (session.state == GameState.RUNNING && participant) {
            if (canReturnToRunningMatch) {
                disconnectedParticipants.add(playerId);
                session.sidebar().restoreSidebar(playerId);
                return;
            }
            removeParticipant(playerId);
            if (team != null) {
                session.respawns().checkTeamEliminated(team);
            }
            return;
        }
        if (sessionSpectator) {
            session.spectators().lockedCommandSpectators.remove(playerId);
        }
        if (session.state == GameState.STARTING && participant) {
            // Without this the team would stay "alive" for the whole match if they never return.
            disconnectedParticipants.add(playerId);
        } else {
            disconnectedParticipants.remove(playerId);
        }
        session.sidebar().restoreSidebar(playerId);
    }

    public void handlePlayerJoin(Player player) {
        if (!session.isActive()) {
            return;
        }
        UUID playerId = player.getUniqueId();
        if (leftArena.contains(playerId)) {
            if (!bedwarsManager.isBedwarsWorld(player.getWorld().getName())) {
                // They play something else now, with items that are not from the match.
                return;
            }
            leftArena.remove(playerId);
        }
        boolean wasDisconnected = disconnectedParticipants.remove(playerId);
        if (session.spectators().isLockedCommandSpectator(playerId)) {
            Location spectate = session.lobby().resolveMapLobbyLocation();
            session.respawns().setSpectator(player);
            if (spectate != null) {
                player.teleport(spectate);
            }
            session.spectators().hideEditorsFrom(player);
            session.sidebar().updateSidebarForPlayer(player);
            return;
        }
        if (!session.isParticipant(playerId)) {
            return;
        }
        if (session.state == GameState.LOBBY) {
            Location lobby = session.lobby().resolveMapLobbyLocation();
            if (lobby != null) {
                player.teleport(lobby);
            }
            player.getInventory().clear();
            if (session.lobby().isLobbyInitiator(playerId)) {
                session.lobby().giveLobbyControlItems(player);
            }
            if (session.lobby().teamPickEnabled) {
                session.lobby().giveTeamSelectItem(player);
            }
            player.setGameMode(GameMode.SURVIVAL);
            player.setAllowFlight(false);
            player.setFlying(false);
            session.lobby().applyLobbyBuffs(player);
            session.equipment().syncToolTiers(player);
            session.spectators().hideEditorsFrom(player);
            session.sidebar().updateSidebarForPlayer(player);
            return;
        }

        TeamColor team = session.getTeam(playerId);
        if (team == null) {
            return;
        }
        if (session.state == GameState.STARTING) {
            Location spawn = arena.getSpawn(team);
            if (spawn != null) {
                player.teleport(spawn);
            }
            player.getInventory().clear();
            session.equipment().giveStarterKit(player, team);
            session.equipment().applyPermanentItemsWithShield(player, team);
            player.setGameMode(GameMode.SURVIVAL);
            player.setAllowFlight(false);
            player.setFlying(false);
            session.frozenPlayers.add(playerId);
            session.equipment().syncToolTiers(player);
            session.spectators().hideEditorsFrom(player);
            session.sidebar().updateSidebarForPlayer(player);
            return;
        }

        if (session.state != GameState.RUNNING) {
            return;
        }
        countGame(playerId);

        Location lobby = session.lobby().resolveMapLobbyLocation();
        if (session.respawns().eliminatedPlayers.contains(playerId)) {
            session.respawns().setSpectator(player);
            if (lobby != null) {
                player.teleport(lobby);
            }
            session.equipment().syncToolTiers(player);
            session.spectators().hideEditorsFrom(player);
            session.sidebar().updateSidebarForPlayer(player);
            return;
        }

        if (session.respawns().pendingRespawns.contains(playerId)) {
            session.respawns().setSpectator(player);
            if (lobby != null) {
                player.teleport(lobby);
            }
            boolean allowRespawnAfterBedBreak = session.respawns().respawnGracePlayers.contains(playerId);
            if (session.beds().getBedState(team) == BedState.DESTROYED && !allowRespawnAfterBedBreak) {
                session.respawns().pendingRespawns.remove(playerId);
                session.respawns().awardPendingDeathFinalStats(playerId);
                session.respawns().eliminatePlayer(player, team);
                session.equipment().syncToolTiers(player);
                session.spectators().hideEditorsFrom(player);
                session.sidebar().updateSidebarForPlayer(player);
                return;
            }
            session.respawns().scheduleRespawn(player, team, GameSession.RESPAWN_DELAY_SECONDS, allowRespawnAfterBedBreak);
            session.equipment().syncToolTiers(player);
            session.spectators().hideEditorsFrom(player);
            session.sidebar().updateSidebarForPlayer(player);
            return;
        }

        Location spawn = arena.getSpawn(team);
        if (spawn != null) {
            player.teleport(spawn);
        }
        player.setGameMode(GameMode.SURVIVAL);
        player.setAllowFlight(false);
        player.setFlying(false);
        if (wasDisconnected) {
            player.getInventory().clear();
            session.equipment().giveStarterKit(player, team);
        }
        session.respawns().grantRespawnProtection(player);
        session.equipment().applyPermanentItemsWithShield(player, team);
        session.upgrades().applyTeamUpgrades(player, team);
        player.setFireTicks(0);
        player.setFallDistance(0.0f);
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setHealth(Math.max(1.0, player.getMaxHealth()));
        session.equipment().syncToolTiers(player);
        session.spectators().hideEditorsFrom(player);
        session.sidebar().updateSidebarForPlayer(player);
    }

    private void movePlayerToQuitLobby(Player player) {
        if (player == null) {
            return;
        }
        Location lobby = bedwarsManager.getLobbyLocation();
        if (lobby != null) {
            player.teleport(lobby);
            player.setRespawnLocation(lobby, true);
        }
        if (player.getGameMode() == GameMode.SPECTATOR) {
            player.setGameMode(GameMode.SURVIVAL);
        }
        player.setAllowFlight(false);
        player.setFlying(false);
        player.setGliding(false);
    }

    private boolean canRejoinRunningParticipant(UUID playerId, TeamColor team) {
        if (playerId == null || team == null || session.respawns().eliminatedPlayers.contains(playerId)) {
            return false;
        }
        if (session.respawns().respawnGracePlayers.contains(playerId)) {
            return true;
        }
        return session.beds().getBedState(team) == BedState.ALIVE;
    }
}
