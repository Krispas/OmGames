package krispasi.omGames.bedwars.game;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import krispasi.omGames.bedwars.generator.GeneratorInfo;
import krispasi.omGames.bedwars.generator.GeneratorType;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.BlockPoint;
import krispasi.omGames.bedwars.model.TeamColor;
import org.bukkit.block.Block;

/**
 * Where the bases are and whom they belong to.
 */
public final class MatchBases {
    private static final int DEFAULT_BASE_RADIUS = 8;

    private final GameSession session;
    private final Arena arena;
    final Map<TeamColor, BlockPoint> baseCenters = new EnumMap<>(TeamColor.class);

    MatchBases(GameSession session) {
        this.session = session;
        this.arena = session.arena;
    }

    void reset() {
        baseCenters.clear();
    }

    public TeamColor resolveBaseOwner(Block block) {
        if (block == null) {
            return null;
        }
        return resolveBaseOwner(new BlockPoint(block.getX(), block.getY(), block.getZ()));
    }

    public TeamColor resolveBaseOwner(BlockPoint point) {
        if (point == null) {
            return null;
        }
        int baseRadius = arena.getBaseRadius();
        if (baseRadius <= 0) {
            return null;
        }
        TeamColor owner = null;
        int bestDistanceSquared = Integer.MAX_VALUE;
        for (Map.Entry<TeamColor, BlockPoint> entry : baseCenters.entrySet()) {
            TeamColor team = entry.getKey();
            BlockPoint center = entry.getValue();
            if (team == null || center == null || !session.teamsInMatch.contains(team)) {
                continue;
            }
            int dx = point.x() - center.x();
            int dz = point.z() - center.z();
            int distanceSquared = dx * dx + dz * dz;
            if (distanceSquared > baseRadius * baseRadius || distanceSquared >= bestDistanceSquared) {
                continue;
            }
            owner = team;
            bestDistanceSquared = distanceSquared;
        }
        return owner;
    }

    void initializeBaseCenters() {
        baseCenters.clear();
        session.traps().baseOccupants.clear();
        Map<TeamColor, BlockPoint> spawns = arena.getSpawns();
        for (TeamColor team : session.teamsInMatch) {
            BlockPoint spawn = spawns.get(team);
            if (spawn != null) {
                baseCenters.put(team, spawn);
                session.traps().baseOccupants.put(team, new HashSet<>());
            }
        }
        for (GeneratorInfo generator : arena.getGenerators()) {
            if (generator.type() != GeneratorType.BASE || generator.team() == null) {
                continue;
            }
            if (!session.teamsInMatch.contains(generator.team())) {
                continue;
            }
            if (baseCenters.containsKey(generator.team())) {
                continue;
            }
            baseCenters.put(generator.team(), generator.location());
            session.traps().baseOccupants.put(generator.team(), new HashSet<>());
        }
    }

    int getBaseEffectRadius() {
        int radius = arena.getBaseRadius();
        if (radius > 0) {
            return radius;
        }
        int fallback = arena.getBaseGeneratorRadius();
        return fallback > 0 ? fallback : DEFAULT_BASE_RADIUS;
    }
}
