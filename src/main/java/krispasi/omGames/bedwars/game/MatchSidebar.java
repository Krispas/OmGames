package krispasi.omGames.bedwars.game;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import krispasi.omGames.bedwars.event.BedwarsMatchEventType;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.BedState;
import krispasi.omGames.bedwars.model.TeamColor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

/**
 * The scoreboards of a match: sidebar, health and team colors.
 */
public final class MatchSidebar {
    private static final String SIDEBAR_OBJECTIVE_ID = "bedwars";
    private static final String HEALTH_OBJECTIVE_ID = "bedwars_hp";

    private final GameSession session;
    private final Arena arena;
    private final Map<UUID, TeamColor> assignments;
    private final List<BukkitTask> tasks;
    private final JavaPlugin plugin;
    private final Map<UUID, Scoreboard> previousScoreboards = new HashMap<>();
    private final Map<UUID, Scoreboard> activeScoreboards = new HashMap<>();
    private final Map<UUID, List<String>> sidebarLines = new HashMap<>();
    private BukkitTask sidebarTask;

    MatchSidebar(GameSession session) {
        this.session = session;
        this.arena = session.arena;
        this.assignments = session.assignments;
        this.tasks = session.tasks;
        this.plugin = session.plugin;
    }

    void reset() {
        previousScoreboards.clear();
        activeScoreboards.clear();
        sidebarLines.clear();
    }

    void startSidebarUpdates() {
        if (sidebarTask != null) {
            sidebarTask.cancel();
        }
        sidebarTask = plugin.getServer().getScheduler().runTaskTimer(plugin,
                () -> session.safeRun("sidebarUpdate", this::updateSidebars),
                0L,
                20L);
        tasks.add(sidebarTask);
    }

    void updateSidebars() {
        Set<UUID> updated = new HashSet<>();
        if (session.state == GameState.LOBBY) {
            session.lobby().applyLobbyBuffsToLobbyPlayers();
        }
        for (UUID playerId : assignments.keySet()) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                updated.add(playerId);
                updateSidebarForPlayer(player);
            }
        }
        World world = arena.getWorld();
        if (world != null) {
            for (Player player : world.getPlayers()) {
                UUID playerId = player.getUniqueId();
                if (!updated.add(playerId)) {
                    continue;
                }
                updateSidebarForPlayer(player);
            }
        }
        for (UUID playerId : new HashSet<>(activeScoreboards.keySet())) {
            if (!updated.add(playerId)) {
                continue;
            }
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                updateSidebarForPlayer(player);
            } else {
                restoreSidebar(playerId);
            }
        }
    }

    void updateSidebarForPlayer(Player player) {
        if (player == null) {
            return;
        }
        UUID playerId = player.getUniqueId();
        if (!shouldShowSidebar(player)) {
            restoreSidebar(playerId);
            return;
        }
        Scoreboard scoreboard = activeScoreboards.get(playerId);
        if (scoreboard == null) {
            previousScoreboards.putIfAbsent(playerId, player.getScoreboard());
            scoreboard = Bukkit.getScoreboardManager().getNewScoreboard();
            activeScoreboards.put(playerId, scoreboard);
        }
        ensureSidebarObjective(scoreboard);
        ensureHealthObjective(scoreboard);
        player.setScoreboard(scoreboard);
        updateTeamColors(scoreboard);
        updateSidebarLines(player, scoreboard);
        updateBelowNameHealth(scoreboard);
    }

    public void refreshSidebar(Player player) {
        updateSidebarForPlayer(player);
    }

    private boolean shouldShowSidebar(Player player) {
        if (player == null || !session.isActive() || !session.world().isInArenaWorld(player.getWorld())) {
            return false;
        }
        UUID playerId = player.getUniqueId();
        return session.isParticipant(playerId) || isSessionSpectator(player);
    }

    boolean isSessionSpectator(Player player) {
        return player != null
                && player.getGameMode() == GameMode.SPECTATOR
                && !session.spectators().isEditor(player.getUniqueId());
    }

    void restoreSidebar(UUID playerId) {
        Scoreboard previous = previousScoreboards.remove(playerId);
        Scoreboard active = activeScoreboards.remove(playerId);
        List<String> lines = sidebarLines.remove(playerId);
        if (active != null && lines != null) {
            for (String line : lines) {
                active.resetScores(line);
            }
        }
        Player player = Bukkit.getPlayer(playerId);
        if (player != null) {
            player.setScoreboard(previous != null
                    ? previous
                    : Bukkit.getScoreboardManager().getMainScoreboard());
        }
    }

    void clearSidebars() {
        sidebarTask = null;
        for (UUID playerId : new HashSet<>(activeScoreboards.keySet())) {
            restoreSidebar(playerId);
        }
    }

    private void updateSidebarLines(Player player, Scoreboard scoreboard) {
        Objective objective = ensureSidebarObjective(scoreboard);
        List<String> previous = sidebarLines.get(player.getUniqueId());
        if (previous != null) {
            for (String line : previous) {
                scoreboard.resetScores(line);
            }
        }
        List<String> lines = buildSidebarLines(player);
        int score = lines.size();
        for (String line : lines) {
            objective.getScore(line).setScore(score--);
        }
        sidebarLines.put(player.getUniqueId(), lines);
    }

    private Objective ensureSidebarObjective(Scoreboard scoreboard) {
        Objective objective = scoreboard.getObjective(SIDEBAR_OBJECTIVE_ID);
        if (objective == null) {
            objective = scoreboard.registerNewObjective(
                    SIDEBAR_OBJECTIVE_ID,
                    "dummy",
                    Component.text("BED WARS", NamedTextColor.GOLD)
            );
        }
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        return objective;
    }

    private Objective ensureHealthObjective(Scoreboard scoreboard) {
        Objective objective = scoreboard.getObjective(HEALTH_OBJECTIVE_ID);
        if (objective == null) {
            objective = scoreboard.registerNewObjective(
                    HEALTH_OBJECTIVE_ID,
                    "dummy",
                    Component.text("HP", NamedTextColor.RED)
            );
        }
        objective.setDisplaySlot(DisplaySlot.BELOW_NAME);
        return objective;
    }

    private void updateBelowNameHealth(Scoreboard scoreboard) {
        Objective objective = ensureHealthObjective(scoreboard);
        for (Map.Entry<UUID, TeamColor> entry : assignments.entrySet()) {
            Player target = Bukkit.getPlayer(entry.getKey());
            String entryName = target != null ? target.getName() : null;
            if (entryName == null || entryName.isBlank()) {
                org.bukkit.OfflinePlayer offline = Bukkit.getOfflinePlayer(entry.getKey());
                entryName = offline != null ? offline.getName() : null;
            }
            if (entryName == null || entryName.isBlank()) {
                continue;
            }
            if (target == null || !target.isOnline() || !session.world().isInArenaWorld(target.getWorld())) {
                scoreboard.resetScores(entryName);
                continue;
            }
            int health = (int) Math.ceil(Math.max(0.0, target.getHealth()));
            objective.getScore(entryName).setScore(health);
        }
    }

    private void updateTeamColors(Scoreboard scoreboard) {
        for (Team team : new ArrayList<>(scoreboard.getTeams())) {
            if (team.getName().startsWith("bw_") && !session.teamsInMatch.contains(teamFromName(team.getName()))) {
                team.unregister();
            }
        }
        for (TeamColor teamColor : session.teamsInMatch) {
            String teamName = "bw_" + teamColor.key();
            Team team = scoreboard.getTeam(teamName);
            if (team == null) {
                team = scoreboard.registerNewTeam(teamName);
            }
            team.color(teamColor.textColor());
            team.setPrefix("");
            team.setSuffix("");
            for (String entry : new HashSet<>(team.getEntries())) {
                team.removeEntry(entry);
            }
        }
        for (Map.Entry<UUID, TeamColor> entry : assignments.entrySet()) {
            TeamColor teamColor = entry.getValue();
            if (teamColor == null || !session.teamsInMatch.contains(teamColor)) {
                continue;
            }
            Player target = Bukkit.getPlayer(entry.getKey());
            if (target == null) {
                continue;
            }
            Team team = scoreboard.getTeam("bw_" + teamColor.key());
            if (team != null) {
                team.addEntry(target.getName());
            }
        }
    }

    private TeamColor teamFromName(String teamName) {
        if (teamName == null || !teamName.startsWith("bw_")) {
            return null;
        }
        return TeamColor.fromKey(teamName.substring(3));
    }

    private List<String> buildSidebarLines(Player player) {
        List<String> lines = new ArrayList<>();
        lines.add(ChatColor.DARK_GRAY + " ");
        lines.add(buildEventLine());
        lines.add(ChatColor.DARK_GRAY + "  ");

        TeamColor playerTeam = session.getTeam(player.getUniqueId());
        for (TeamColor team : session.teamsInMatch) {
            lines.add(buildTeamLine(team, playerTeam));
        }

        if (session.events().activeMatchEvent == BedwarsMatchEventType.IN_THIS_ECONOMY) {
            lines.add(ChatColor.DARK_GRAY + "    ");
            lines.add(ChatColor.YELLOW + "Bounties");
            List<Player> bountyPlayers = new ArrayList<>();
            for (UUID participantId : assignments.keySet()) {
                Player participant = Bukkit.getPlayer(participantId);
                if (participant == null || !participant.isOnline() || !session.isParticipant(participantId)) {
                    continue;
                }
                bountyPlayers.add(participant);
            }
            bountyPlayers.sort(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER));
            for (Player participant : bountyPlayers) {
                UUID participantId = participant.getUniqueId();
                int bounty = Math.max(GameSession.IN_THIS_ECONOMY_MIN_BOUNTY,
                        session.events().inThisEconomyBounties.getOrDefault(participantId, GameSession.IN_THIS_ECONOMY_MIN_BOUNTY));
                TeamColor team = session.getTeam(participantId);
                ChatColor color = team != null ? team.chatColor() : ChatColor.WHITE;
                lines.add(color + participant.getName() + ChatColor.GRAY + ": " + ChatColor.AQUA + bounty);
            }
        }

        lines.add(ChatColor.DARK_GRAY + "   ");
        lines.add(ChatColor.GOLD + "Kills: " + ChatColor.WHITE + session.combat().getKillCount(player.getUniqueId()));
        lines.add(ChatColor.AQUA + "Made by Krispasi (Codex)");
        return lines;
    }

    private String buildEventLine() {
        if (session.state == GameState.LOBBY) {
            if (session.lobby().lobbyCountdownPaused) {
                return ChatColor.YELLOW + "Countdown Paused";
            }
            return ChatColor.YELLOW + "Starting in " + session.lobby().lobbyCountdownRemaining + "s";
        }
        if (session.state == GameState.STARTING) {
            return ChatColor.YELLOW + "Starting in " + session.startCountdownRemaining + "s";
        }
        if (session.state != GameState.RUNNING) {
            return ChatColor.GRAY + "Waiting...";
        }
        GameSession.EventInfo info = session.phases().getNextEventInfo();
        return ChatColor.AQUA + info.label() + ChatColor.GRAY + " in " + session.phases().formatTime(info.secondsRemaining());
    }

    private String buildTeamLine(TeamColor team, TeamColor playerTeam) {
        String status = getTeamStatus(team);
        String you = team == playerTeam ? ChatColor.GRAY + " YOU" : "";
        return team.chatColor()
                + team.shortName()
                + " "
                + team.displayName()
                + ChatColor.WHITE
                + ": "
                + status
                + you;
    }

    private String getTeamStatus(TeamColor team) {
        if (session.beds().getBedState(team) == BedState.ALIVE) {
            return ChatColor.GREEN + "Alive";
        }
        int alive = countAlivePlayers(team);
        if (alive > 0) {
            return ChatColor.YELLOW + String.valueOf(alive);
        }
        return ChatColor.RED + "X";
    }

    private int countAlivePlayers(TeamColor team) {
        int count = 0;
        for (Map.Entry<UUID, TeamColor> entry : assignments.entrySet()) {
            if (entry.getValue() == team
                    && !session.respawns().eliminatedPlayers.contains(entry.getKey())
                    && (!session.connections().disconnectedParticipants.contains(entry.getKey())
                    || session.respawns().respawnGracePlayers.contains(entry.getKey()))) {
                count++;
            }
        }
        return count;
    }
}
