package krispasi.omGames.bedwars.game;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;

/**
 * Who hit whom last, and how many kills everyone has.
 */
public final class MatchCombat {
    private final GameSession session;
    final Map<UUID, Integer> killCounts = new HashMap<>();
    final Map<UUID, Long> lastCombatTimes = new HashMap<>();
    final Map<UUID, UUID> lastDamagers = new HashMap<>();
    final Map<UUID, Long> lastDamagerTimes = new HashMap<>();
    final Map<UUID, Long> lastDamageTimes = new HashMap<>();

    MatchCombat(GameSession session) {
        this.session = session;
    }

    void reset() {
        killCounts.clear();
        lastCombatTimes.clear();
        lastDamagers.clear();
        lastDamagerTimes.clear();
        lastDamageTimes.clear();
    }

    public int getKillCount(UUID playerId) {
        return killCounts.getOrDefault(playerId, 0);
    }

    public void addKill(UUID playerId) {
        if (playerId == null || !session.isParticipant(playerId)) {
            return;
        }
        killCounts.merge(playerId, 1, Integer::sum);
        session.partyExp().queuePartyExp(playerId, MatchPartyExp.PARTY_EXP_KILL);
        session.sidebar().updateSidebarForPlayer(Bukkit.getPlayer(playerId));
    }

    public boolean isInCombat(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        Long last = lastCombatTimes.get(playerId);
        if (last == null) {
            return false;
        }
        return System.currentTimeMillis() - last <= 15000L;
    }

    public UUID getRecentDamager(UUID victimId) {
        if (victimId == null) {
            return null;
        }
        Long last = lastDamagerTimes.get(victimId);
        if (last == null || System.currentTimeMillis() - last > 15000L) {
            return null;
        }
        return lastDamagers.get(victimId);
    }

    public void recordCombat(UUID attackerId, UUID victimId) {
        long now = System.currentTimeMillis();
        if (attackerId != null) {
            lastCombatTimes.put(attackerId, now);
        }
        if (victimId != null) {
            lastCombatTimes.put(victimId, now);
            if (attackerId != null) {
                lastDamagers.put(victimId, attackerId);
                lastDamagerTimes.put(victimId, now);
            }
        }
    }

    public void recordDamage(UUID playerId) {
        if (playerId == null) {
            return;
        }
        long now = System.currentTimeMillis();
        lastDamageTimes.put(playerId, now);
        session.upgrades().lastRegenTimes.remove(playerId);
    }

    public void clearCombat(UUID playerId) {
        if (playerId == null) {
            return;
        }
        lastCombatTimes.remove(playerId);
        lastDamagers.remove(playerId);
        lastDamagerTimes.remove(playerId);
    }
}
