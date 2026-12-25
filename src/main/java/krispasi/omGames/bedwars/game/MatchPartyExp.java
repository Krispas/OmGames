package krispasi.omGames.bedwars.game;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import krispasi.omGames.OmVeinsAPI;
import krispasi.omGames.bedwars.model.TeamColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Party EXP, queued until the OmVeins API can take it.
 */
public final class MatchPartyExp {
    static final int LONG_MATCH_PARTY_EXP_SECONDS = 8 * 60;
    static final int PARTY_EXP_LONG_MATCH = 50;
    static final int PARTY_EXP_BED_GONE_MATCH = 100;
    private static final int PARTY_EXP_WIN = 100;
    private static final int PARTY_EXP_SECOND_PLACE = 50;
    private static final int PARTY_EXP_THIRD_PLACE = 25;
    static final int PARTY_EXP_KILL = 1;
    static final int PARTY_EXP_BED_BREAK = 10;
    private static final int PARTY_EXP_FINAL_KILL = 5;

    private final GameSession session;
    private final Map<UUID, TeamColor> assignments;
    private final JavaPlugin plugin;
    final Map<UUID, Integer> pendingPartyExp = new HashMap<>();
    private int grantedMatchParticipationPartyExp;
    private boolean partyExpUnavailableLogged;

    MatchPartyExp(GameSession session) {
        this.session = session;
        this.assignments = session.assignments;
        this.plugin = session.plugin;
    }

    void reset() {
        pendingPartyExp.clear();
        grantedMatchParticipationPartyExp = 0;
        partyExpUnavailableLogged = false;
    }

    public void rewardFinalKill(UUID playerId) {
        queuePartyExp(playerId, PARTY_EXP_FINAL_KILL);
    }

    public void finalizePartyExpRewards(TeamColor winner) {
        if (!isPartyExpEnabled()) {
            return;
        }
        finalizeMatchParticipationPartyExp();
        queueFinalPlacementPartyExp(winner);
        if (winner != null) {
            queuePartyExpForTeam(winner, PARTY_EXP_WIN);
        }
        flushPendingPartyExpForOnlineParticipants();
    }

    private boolean isPartyExpEnabled() {
        return session.statsEnabled;
    }

    void queuePartyExp(UUID playerId, int amount) {
        if (!isPartyExpEnabled() || playerId == null || amount <= 0 || !session.isParticipant(playerId)) {
            return;
        }
        pendingPartyExp.merge(playerId, amount, Integer::sum);
    }

    private void queuePartyExpForTeam(TeamColor team, int amount) {
        if (team == null || amount <= 0) {
            return;
        }
        for (Map.Entry<UUID, TeamColor> entry : assignments.entrySet()) {
            if (team == entry.getValue()) {
                queuePartyExp(entry.getKey(), amount);
            }
        }
    }

    private void queuePartyExpForAllParticipants(int amount) {
        if (amount <= 0) {
            return;
        }
        for (UUID playerId : assignments.keySet()) {
            queuePartyExp(playerId, amount);
        }
    }

    void updateMatchParticipationPartyExp(int targetAmount) {
        if (!isPartyExpEnabled()) {
            return;
        }
        int normalizedTarget = Math.max(0, targetAmount);
        if (normalizedTarget <= grantedMatchParticipationPartyExp) {
            return;
        }
        int delta = normalizedTarget - grantedMatchParticipationPartyExp;
        grantedMatchParticipationPartyExp = normalizedTarget;
        queuePartyExpForAllParticipants(delta);
    }

    void finalizeMatchParticipationPartyExp() {
        if (!isPartyExpEnabled()) {
            return;
        }
        if (session.phases().bedDestructionTriggered) {
            updateMatchParticipationPartyExp(PARTY_EXP_BED_GONE_MATCH);
            return;
        }
        if (session.matchStartMillis <= 0L) {
            return;
        }
        long elapsedMillis = System.currentTimeMillis() - session.matchStartMillis;
        if (elapsedMillis >= LONG_MATCH_PARTY_EXP_SECONDS * 1000L) {
            updateMatchParticipationPartyExp(PARTY_EXP_LONG_MATCH);
        }
    }

    private void queueFinalPlacementPartyExp(TeamColor winner) {
        if (!isPartyExpEnabled()) {
            return;
        }
        int totalTeams = session.teamsInMatch.size();
        if (totalTeams < 3) {
            return;
        }
        Map<TeamColor, Integer> placements = new EnumMap<>(TeamColor.class);
        for (int i = 0; i < session.respawns().eliminationOrder.size(); i++) {
            TeamColor team = session.respawns().eliminationOrder.get(i);
            if (session.teamsInMatch.contains(team)) {
                placements.put(team, totalTeams - i);
            }
        }
        if (winner != null && session.teamsInMatch.contains(winner)) {
            placements.put(winner, 1);
        }
        for (Map.Entry<TeamColor, Integer> entry : placements.entrySet()) {
            int amount = 0;
            if (entry.getValue() == 2) {
                amount = PARTY_EXP_SECOND_PLACE;
            } else if (entry.getValue() == 3 && totalTeams >= 4) {
                amount = PARTY_EXP_THIRD_PLACE;
            }
            queuePartyExpForTeam(entry.getKey(), amount);
        }
    }

    void flushPendingPartyExpForOnlineParticipants() {
        if (!isPartyExpEnabled()) {
            return;
        }
        for (UUID playerId : assignments.keySet()) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.isOnline()) {
                flushPendingPartyExp(player);
            }
        }
    }

    private void flushPendingPartyExp(Player player) {
        if (!isPartyExpEnabled() || player == null) {
            return;
        }
        UUID playerId = player.getUniqueId();
        int amount = pendingPartyExp.getOrDefault(playerId, 0);
        if (amount <= 0) {
            return;
        }
        if (!OmVeinsAPI.isInitialized()) {
            if (!partyExpUnavailableLogged) {
                partyExpUnavailableLogged = true;
                plugin.getLogger().warning("OmVeins API is not initialized. BedWars party EXP rewards are queued until it becomes available.");
            }
            return;
        }
        OmVeinsAPI.addPartyExp(player, amount);
        pendingPartyExp.remove(playerId);
    }
}
