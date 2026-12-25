package krispasi.omGames.bedwars.game;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.BedState;
import krispasi.omGames.bedwars.model.TeamColor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Team;

/**
 * Deaths, respawns and which teams are still in the match.
 */
public final class MatchRespawns {
    private static final int RESPAWN_PROTECTION_SECONDS = 5;

    private final GameSession session;
    private final BedwarsManager bedwarsManager;
    private final Arena arena;
    private final Map<UUID, TeamColor> assignments;
    private final JavaPlugin plugin;
    final Set<UUID> eliminatedPlayers = new HashSet<>();
    final Set<TeamColor> eliminatedTeams = new HashSet<>();
    final List<TeamColor> eliminationOrder = new ArrayList<>();
    final Set<UUID> pendingRespawns = new HashSet<>();
    final Set<UUID> respawnGracePlayers = new HashSet<>();
    final Map<UUID, BukkitTask> respawnTasks = new HashMap<>();
    private final Map<UUID, BukkitTask> respawnCountdownTasks = new HashMap<>();
    private final Map<UUID, Long> respawnProtectionEnds = new HashMap<>();
    private final Map<UUID, BukkitTask> respawnProtectionTasks = new HashMap<>();
    final Map<UUID, UUID> pendingDeathKillCredits = new HashMap<>();

    MatchRespawns(GameSession session) {
        this.session = session;
        this.bedwarsManager = session.bedwarsManager;
        this.arena = session.arena;
        this.assignments = session.assignments;
        this.plugin = session.plugin;
    }

    void cancelAll() {
        cancelTasks(respawnTasks);
        cancelTasks(respawnCountdownTasks);
        cancelTasks(respawnProtectionTasks);
        respawnProtectionEnds.clear();
        pendingRespawns.clear();
        respawnGracePlayers.clear();
    }

    private static void cancelTasks(Map<UUID, BukkitTask> tasks) {
        tasks.values().forEach(BukkitTask::cancel);
        tasks.clear();
    }

    void reset() {
        eliminatedPlayers.clear();
        eliminatedTeams.clear();
        eliminationOrder.clear();
        respawnProtectionEnds.clear();
        respawnProtectionTasks.clear();
        pendingDeathKillCredits.clear();
    }

    public void recordPendingDeathCredit(UUID victimId, UUID killerId) {
        if (victimId == null) {
            return;
        }
        if (!pendingRespawns.contains(victimId)) {
            pendingDeathKillCredits.remove(victimId);
            return;
        }
        pendingDeathKillCredits.put(victimId, victimId.equals(killerId) ? null : killerId);
    }

    public boolean isPendingRespawn(UUID playerId) {
        return pendingRespawns.contains(playerId);
    }

    public boolean isEliminated(UUID playerId) {
        return eliminatedPlayers.contains(playerId);
    }

    private void startRespawnCountdown(Player player, int delaySeconds) {
        startRespawnCountdown(player, delaySeconds, null, null);
    }

    private void startRespawnCountdown(Player player,
                                       int delaySeconds,
                                       TeamColor beaconTeam,
                                       String revivedName) {
        BukkitTask task = new BukkitRunnable() {
            private int remaining = Math.max(0, delaySeconds);

            @Override
            public void run() {
                session.safeRun("respawnCountdown", () -> {
                    if (session.state != GameState.RUNNING || !player.isOnline()) {
                        cancelRespawnCountdown(player.getUniqueId());
                        return;
                    }
                    if (remaining <= 0) {
                        cancelRespawnCountdown(player.getUniqueId());
                        return;
                    }
                    player.sendActionBar(Component.text("Respawning in " + remaining + "s", NamedTextColor.YELLOW));
                    if (beaconTeam != null && revivedName != null && !revivedName.isBlank()) {
                        sendBeaconRespawnTimerToTeam(player.getUniqueId(), beaconTeam, revivedName, remaining);
                    }
                    remaining--;
                });
            }
        }.runTaskTimer(plugin, 0L, 20L);
        respawnCountdownTasks.put(player.getUniqueId(), task);
    }

    private void sendBeaconRespawnTimerToTeam(UUID revivedPlayerId,
                                              TeamColor team,
                                              String revivedName,
                                              int remainingSeconds) {
        if (team == null || revivedName == null || revivedName.isBlank()) {
            return;
        }
        Component timer = Component.text(revivedName + " respawns in " + remainingSeconds + "s", NamedTextColor.YELLOW);
        for (Map.Entry<UUID, TeamColor> entry : assignments.entrySet()) {
            if (entry.getValue() != team || entry.getKey().equals(revivedPlayerId)) {
                continue;
            }
            Player teammate = Bukkit.getPlayer(entry.getKey());
            if (teammate != null && teammate.isOnline()) {
                teammate.sendActionBar(timer);
            }
        }
    }

    void cancelRespawnCountdown(UUID playerId) {
        BukkitTask task = respawnCountdownTasks.remove(playerId);
        if (task != null) {
            task.cancel();
        }
    }

    /**
     * True when dying now would eliminate the player instead of starting a respawn.
     */
    public boolean isFinalDeath(UUID playerId) {
        if (playerId == null || !session.isRunning() || !session.isParticipant(playerId)) {
            return false;
        }
        TeamColor team = session.getTeam(playerId);
        return team != null && session.beds().getBedState(team) != BedState.ALIVE && !respawnGracePlayers.contains(playerId);
    }

    public boolean handlePlayerDeath(Player player) {
        if (player == null) {
            return false;
        }
        UUID playerId = player.getUniqueId();
        clearPendingDeathCredit(playerId);
        if (!session.isRunning() || !session.isParticipant(playerId)) {
            return false;
        }
        session.clearElytraStrike(player, false, false);
        if (session.spinjitzuRuntime != null) {
            session.spinjitzuRuntime.clear(playerId);
        }
        session.upgrades().clearUpgradeEffects(player);
        session.combat().clearCombat(playerId);
        session.traps().clearTrapImmunity(playerId);
        removeRespawnProtection(playerId);
        session.equipment().downgradeTools(playerId);
        session.inventories().removeItems(player, GameSession.PICKAXE_MATERIALS);
        session.inventories().removeItems(player, GameSession.AXE_MATERIALS);
        TeamColor team = session.getTeam(playerId);
        if (team == null) {
            return false;
        }
        if (session.beds().getBedState(team) == BedState.ALIVE || respawnGracePlayers.contains(playerId)) {
            pendingRespawns.add(playerId);
            return false;
        }
        eliminatePlayer(player, team);
        return true;
    }

    public void handleRespawn(Player player) {
        UUID playerId = player.getUniqueId();
        if (!session.isActive() || !session.isParticipant(playerId)) {
            return;
        }
        TeamColor team = session.getTeam(playerId);
        if (team == null) {
            return;
        }
        Location lobby = session.lobby().resolveMapLobbyLocation();
        if (session.beds().getBedState(team) == BedState.DESTROYED && eliminatedPlayers.contains(playerId)) {
            session.upgrades().clearUpgradeEffects(player);
            setSpectator(player);
            if (lobby != null) {
                player.teleport(lobby);
            }
            return;
        }
        if (!pendingRespawns.contains(playerId)) {
            return;
        }
        session.upgrades().clearUpgradeEffects(player);
        setSpectator(player);
        if (lobby != null) {
            player.teleport(lobby);
        }
        boolean allowRespawnAfterBedBreak = respawnGracePlayers.contains(playerId);
        if (session.beds().getBedState(team) == BedState.DESTROYED && !allowRespawnAfterBedBreak) {
            pendingRespawns.remove(playerId);
            awardPendingDeathFinalStats(playerId);
            eliminatePlayer(player, team);
            return;
        }
        scheduleRespawn(player, team, GameSession.RESPAWN_DELAY_SECONDS, allowRespawnAfterBedBreak);
    }

    public boolean triggerRespawnBeacon(Player activator, int delaySeconds) {
        if (activator == null || !session.isRunning()) {
            return false;
        }
        UUID activatorId = activator.getUniqueId();
        if (!session.isParticipant(activatorId)) {
            return false;
        }
        TeamColor team = session.getTeam(activatorId);
        if (team == null) {
            return false;
        }
        if (session.beds().getBedState(team) != BedState.DESTROYED) {
            activator.sendMessage(Component.text("Your bed is still alive.", NamedTextColor.RED));
            return false;
        }
        if (session.getTeamMemberCount(team) <= 1) {
            activator.sendMessage(Component.text("Respawn Beacon cannot manually revive a solo team.", NamedTextColor.RED));
            return false;
        }
        List<Player> targets = new ArrayList<>();
        for (Map.Entry<UUID, TeamColor> entry : assignments.entrySet()) {
            if (entry.getValue() != team) {
                continue;
            }
            UUID playerId = entry.getKey();
            if (playerId.equals(activatorId)) {
                continue;
            }
            if (!eliminatedPlayers.contains(playerId)) {
                continue;
            }
            Player target = Bukkit.getPlayer(playerId);
            if (target == null || !target.isOnline() || session.connections().hasLeftArena(playerId)) {
                continue;
            }
            targets.add(target);
        }
        if (targets.isEmpty()) {
            activator.sendMessage(Component.text("No eliminated teammates to respawn.", NamedTextColor.RED));
            return false;
        }
        session.showTitleAll(
                Component.empty()
                        .append(team.displayComponent())
                        .append(Component.text(" Used the Respawn Beacon.", NamedTextColor.WHITE)),
                Component.empty()
        );
        for (Player target : targets) {
            UUID targetId = target.getUniqueId();
            eliminatedPlayers.remove(targetId);
            respawnGracePlayers.add(targetId);
            setSpectator(target);
            scheduleRespawn(target, team, delaySeconds, true, true);
        }
        return true;
    }

    public boolean triggerSoloRespawnBeacon(Player player, int delaySeconds) {
        if (player == null || !session.isRunning()) {
            return false;
        }
        UUID playerId = player.getUniqueId();
        if (!session.isParticipant(playerId)) {
            return false;
        }
        TeamColor team = session.getTeam(playerId);
        if (team == null || session.beds().getBedState(team) != BedState.DESTROYED) {
            return false;
        }
        if (session.getTeamMemberCount(team) != 1) {
            return false;
        }
        pendingRespawns.add(playerId);
        respawnGracePlayers.add(playerId);
        session.showTitleAll(
                Component.empty()
                        .append(team.displayComponent())
                        .append(Component.text(" Respawn Beacon activated!", NamedTextColor.WHITE)),
                Component.text(player.getName() + " will respawn in " + delaySeconds + "s.", NamedTextColor.GRAY));
        return true;
    }

    public int getDefaultRespawnDelaySeconds() {
        return GameSession.RESPAWN_DELAY_SECONDS;
    }

    void scheduleRespawn(Player player, TeamColor team, int delaySeconds, boolean allowRespawnAfterBedBreak) {
        scheduleRespawn(player, team, delaySeconds, allowRespawnAfterBedBreak, false);
    }

    void scheduleRespawn(Player player,
                                 TeamColor team,
                                 int delaySeconds,
                                 boolean allowRespawnAfterBedBreak,
                                 boolean beaconRevive) {
        Location spawn = arena.getSpawn(team);
        if (spawn == null) {
            return;
        }
        UUID playerId = player.getUniqueId();
        BukkitTask existing = respawnTasks.remove(player.getUniqueId());
        if (existing != null) {
            existing.cancel();
        }
        BukkitTask existingCountdown = respawnCountdownTasks.remove(player.getUniqueId());
        if (existingCountdown != null) {
            existingCountdown.cancel();
        }
        if (beaconRevive) {
            startRespawnCountdown(player, delaySeconds, team, player.getName());
        } else {
            startRespawnCountdown(player, delaySeconds);
        }
        BukkitTask task = plugin.getServer().getScheduler().runTaskLater(plugin, () -> session.safeRun("respawn", () -> {
            boolean allowRespawn = allowRespawnAfterBedBreak || respawnGracePlayers.contains(playerId);
            boolean finalElimination = session.beds().getBedState(team) == BedState.DESTROYED && !allowRespawn;
            if (session.state != GameState.RUNNING || (session.beds().getBedState(team) == BedState.DESTROYED && !allowRespawn)) {
                if (finalElimination) {
                    awardPendingDeathFinalStats(playerId);
                } else {
                    clearPendingDeathCredit(playerId);
                }
                eliminatedPlayers.add(playerId);
                pendingRespawns.remove(playerId);
                session.upgrades().clearUpgradeEffects(player);
                setSpectator(player);
                removeRespawnProtection(playerId);
                cancelRespawnCountdown(playerId);
                respawnGracePlayers.remove(playerId);
                respawnTasks.remove(player.getUniqueId());
                checkTeamEliminated(team);
                return;
            }
            pendingRespawns.remove(playerId);
            player.teleport(spawn);
            player.setGameMode(GameMode.SURVIVAL);
            player.setAllowFlight(false);
            player.setFlying(false);
            player.getInventory().clear();
            session.upgrades().clearUpgradeEffects(player);
            session.attributes().setAttributeToValue(player, GameSession.DEFAULT_PLAYER_MOVEMENT_SPEED, "MOVEMENT_SPEED");
            session.attributes().setAttributeToValue(player, GameSession.DEFAULT_PLAYER_STEP_HEIGHT, "STEP_HEIGHT");
            session.equipment().giveStarterKit(player, team);
            session.equipment().applyPermanentItemsWithShield(player, team);
            grantRespawnProtection(player);
            cancelRespawnCountdown(playerId);
            respawnGracePlayers.remove(playerId);
            respawnTasks.remove(player.getUniqueId());
            clearPendingDeathCredit(playerId);
            plugin.getServer().getScheduler().runTaskLater(plugin,
                    () -> {
                        session.equipment().applyPermanentItemsWithShield(player, team);
                        session.attributes().setAttributeToValue(player, GameSession.DEFAULT_PLAYER_MOVEMENT_SPEED,
                                "MOVEMENT_SPEED");
                        session.attributes().setAttributeToValue(player, GameSession.DEFAULT_PLAYER_STEP_HEIGHT,
                                "STEP_HEIGHT");
                    },
                    1L);
            if (beaconRevive) {
                session.broadcast(Component.text(player.getName(), NamedTextColor.AQUA)
                        .append(Component.text(" has been revived.", NamedTextColor.GREEN)));
            }
        }), Math.max(0, delaySeconds) * 20L);
        respawnTasks.put(player.getUniqueId(), task);
        session.showTitle(player, Component.text("Respawning in " + delaySeconds, NamedTextColor.YELLOW), Component.empty());
    }

    void grantPendingRespawnGrace(TeamColor team) {
        if (team == null) {
            return;
        }
        for (Map.Entry<UUID, TeamColor> entry : assignments.entrySet()) {
            if (entry.getValue() != team) {
                continue;
            }
            UUID playerId = entry.getKey();
            if (pendingRespawns.contains(playerId)) {
                respawnGracePlayers.add(playerId);
            }
        }
    }

    private void clearPendingDeathCredit(UUID playerId) {
        if (playerId == null) {
            return;
        }
        pendingDeathKillCredits.remove(playerId);
    }

    void awardPendingDeathFinalStats(UUID playerId) {
        if (playerId == null || !pendingDeathKillCredits.containsKey(playerId)) {
            return;
        }
        UUID killerId = pendingDeathKillCredits.remove(playerId);
        if (session.statsEnabled) {
            bedwarsManager.getStatsService().addFinalDeath(playerId);
        }
        if (killerId == null) {
            return;
        }
        session.partyExp().rewardFinalKill(killerId);
        if (session.statsEnabled) {
            bedwarsManager.getStatsService().addFinalKill(killerId);
        }
    }

    void eliminatePlayer(Player player, TeamColor team) {
        UUID playerId = player.getUniqueId();
        eliminatedPlayers.add(playerId);
        pendingRespawns.remove(playerId);
        respawnGracePlayers.remove(playerId);
        clearPendingDeathCredit(playerId);
        setSpectator(player);
        checkTeamEliminated(team);
    }

    void checkTeamEliminated(TeamColor team) {
        if (eliminatedTeams.contains(team)) {
            return;
        }
        if (!isTeamAlive(team)) {
            eliminatedTeams.add(team);
            eliminationOrder.remove(team);
            eliminationOrder.add(team);
            session.broadcast(Component.text("Team ", NamedTextColor.RED)
                    .append(team.displayComponent())
                    .append(Component.text(" has been eliminated!", NamedTextColor.RED)));
            checkForWin();
        }
    }

    private void checkForWin() {
        List<TeamColor> aliveTeams = getAliveTeams();
        if (aliveTeams.size() == 1) {
            bedwarsManager.endSession(session, aliveTeams.get(0));
        } else if (aliveTeams.isEmpty()) {
            bedwarsManager.endSession(session, null);
        }
    }

    List<TeamColor> getAliveTeams() {
        List<TeamColor> aliveTeams = new ArrayList<>();
        for (TeamColor team : session.teamsInMatch) {
            if (isTeamAlive(team)) {
                aliveTeams.add(team);
            }
        }
        return aliveTeams;
    }

    private boolean isTeamAlive(TeamColor team) {
        if (!session.hasPlayers(team)) {
            return false;
        }
        if (session.beds().getBedState(team) == BedState.ALIVE) {
            return true;
        }
        for (Map.Entry<UUID, TeamColor> entry : assignments.entrySet()) {
            UUID playerId = entry.getKey();
            if (entry.getValue() == team
                    && !eliminatedPlayers.contains(playerId)
                    && (!session.connections().disconnectedParticipants.contains(playerId)
                    || respawnGracePlayers.contains(playerId))) {
                return true;
            }
        }
        return false;
    }

    void reviveEliminatedTeammates(TeamColor team) {
        if (team == null) {
            return;
        }
        Location spawn = arena.getSpawn(team);
        for (Map.Entry<UUID, TeamColor> entry : assignments.entrySet()) {
            if (entry.getValue() != team) {
                continue;
            }
            UUID playerId = entry.getKey();
            if (!eliminatedPlayers.remove(playerId)) {
                continue;
            }
            pendingRespawns.remove(playerId);
            respawnGracePlayers.remove(playerId);
            cancelRespawnCountdown(playerId);
            BukkitTask respawnTask = respawnTasks.remove(playerId);
            if (respawnTask != null) {
                respawnTask.cancel();
            }
            Player teammate = Bukkit.getPlayer(playerId);
            if (teammate != null && teammate.isOnline() && !session.connections().hasLeftArena(playerId)) {
                restoreRevivedTeammate(teammate, team, spawn);
            }
        }
    }

    private void restoreRevivedTeammate(Player player, TeamColor team, Location spawn) {
        if (player == null || team == null) {
            return;
        }
        UUID playerId = player.getUniqueId();
        session.combat().clearCombat(playerId);
        session.traps().clearTrapImmunity(playerId);
        removeRespawnProtection(playerId);
        if (spawn != null) {
            player.teleport(spawn);
        }
        player.setGameMode(GameMode.SURVIVAL);
        player.setAllowFlight(false);
        player.setFlying(false);
        player.getInventory().clear();
        session.equipment().giveStarterKit(player, team);
        session.equipment().applyPermanentItemsWithShield(player, team);
        player.setFireTicks(0);
        player.setFallDistance(0.0f);
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setHealth(Math.max(1.0, player.getMaxHealth()));
        grantRespawnProtection(player);
        session.spectators().hideEditorsFrom(player);
        session.sidebar().updateSidebarForPlayer(player);
    }

    void setSpectator(Player player) {
        player.getInventory().clear();
        player.setGameMode(GameMode.SPECTATOR);
        player.setAllowFlight(true);
        player.setFlying(true);
        session.upgrades().clearUpgradeEffects(player);
        session.sidebar().updateSidebarForPlayer(player);
    }

    public boolean hasRespawnProtection(UUID playerId) {
        Long end = respawnProtectionEnds.get(playerId);
        if (end == null) {
            return false;
        }
        if (System.currentTimeMillis() >= end) {
            removeRespawnProtection(playerId);
            return false;
        }
        return true;
    }

    public void removeRespawnProtection(UUID playerId) {
        respawnProtectionEnds.remove(playerId);
        BukkitTask task = respawnProtectionTasks.remove(playerId);
        if (task != null) {
            task.cancel();
        }
    }

    void grantRespawnProtection(Player player) {
        UUID playerId = player.getUniqueId();
        removeRespawnProtection(playerId);
        respawnProtectionEnds.put(playerId,
                System.currentTimeMillis() + RESPAWN_PROTECTION_SECONDS * 1000L);
        BukkitTask task = plugin.getServer().getScheduler().runTaskLater(plugin,
                () -> removeRespawnProtection(playerId),
                RESPAWN_PROTECTION_SECONDS * 20L);
        respawnProtectionTasks.put(playerId, task);
    }
}
