package krispasi.omGames.bedwars.game;

import java.util.List;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.event.BedwarsMatchEventType;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.BedState;
import krispasi.omGames.bedwars.model.BlockPoint;
import krispasi.omGames.bedwars.model.EventSettings;
import krispasi.omGames.bedwars.model.TeamColor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * The timeline of a match, from tier 2 generators to sudden death and the end.
 */
public final class MatchPhases {
    private static final double SUDDEN_DEATH_BORDER_TARGET_SIZE = 6.0;
    private static final double WORLD_BORDER_DAMAGE_BUFFER = 0.0;
    private static final double WORLD_BORDER_DAMAGE_AMOUNT = 2.0;
    private static final int WORLD_BORDER_WARNING_DISTANCE = 1;
    private static final int SPEEDRUN_ANY_POST_BORDER_GAME_END_BUFFER_SECONDS = 5 * 60;

    private final GameSession session;
    private final BedwarsManager bedwarsManager;
    private final Arena arena;
    private final List<BukkitTask> tasks;
    private final JavaPlugin plugin;
    boolean suddenDeathActive;
    boolean tier2Triggered;
    boolean tier3Triggered;
    boolean bedDestructionTriggered;
    private boolean gameEndTriggered;
    private Double previousBorderSize;
    private Location previousBorderCenter;
    private Double previousBorderDamageAmount;
    private Double previousBorderDamageBuffer;
    private Integer previousBorderWarningDistance;

    MatchPhases(GameSession session) {
        this.session = session;
        this.bedwarsManager = session.bedwarsManager;
        this.arena = session.arena;
        this.tasks = session.tasks;
        this.plugin = session.plugin;
    }

    void reset() {
        suddenDeathActive = false;
        tier2Triggered = false;
        tier3Triggered = false;
        bedDestructionTriggered = false;
        gameEndTriggered = false;
    }

    public boolean isSuddenDeathActive() {
        return suddenDeathActive;
    }

    public String skipNextPhase() {
        if (session.state != GameState.RUNNING) {
            return null;
        }
        if (!tier2Triggered) {
            triggerTierUpgrade(2);
            return "Generators II";
        }
        if (!tier3Triggered) {
            triggerTierUpgrade(3);
            return "Generators III";
        }
        if (!bedDestructionTriggered) {
            triggerBedDestructionEvent();
            return "Beds Destroyed";
        }
        if (!suddenDeathActive) {
            triggerSuddenDeath();
            return "Sudden Death";
        }
        if (!gameEndTriggered) {
            triggerGameEnd();
            return "Game End";
        }
        return null;
    }

    void scheduleGameEvents() {
        krispasi.omGames.bedwars.model.EventSettings events = arena.getEventSettings();
        scheduleLongMatchPartyExp(MatchPartyExp.LONG_MATCH_PARTY_EXP_SECONDS);
        scheduleTierUpgrade(2, resolveMatchPhaseDelaySeconds(events.getTier2Delay()));
        scheduleTierUpgrade(3, resolveMatchPhaseDelaySeconds(events.getTier3Delay()));
        scheduleBedDestruction(resolveMatchPhaseDelaySeconds(events.getBedDestructionDelay()));
        scheduleSuddenDeath(resolveMatchPhaseDelaySeconds(events.getSuddenDeathDelay()));
        scheduleGameEnd(resolveGameEndDelaySeconds(events.getGameEndDelay()));
    }

    private void triggerTierUpgrade(int tier) {
        if (session.state != GameState.RUNNING || session.generatorManager == null) {
            return;
        }
        int clamped = Math.max(1, Math.min(3, tier));
        if (clamped <= 1) {
            return;
        }
        if (clamped == 2 && tier2Triggered) {
            return;
        }
        if (clamped == 3 && tier3Triggered) {
            return;
        }
        if (clamped >= 2) {
            tier2Triggered = true;
        }
        if (clamped >= 3) {
            tier3Triggered = true;
        }
        session.generatorManager.setDiamondTier(clamped);
        session.generatorManager.setEmeraldTier(clamped);
        session.generatorManager.refresh();
        session.broadcast(Component.text("Generators " + session.upgrades().toRoman(clamped) + "!", NamedTextColor.GOLD));
    }

    private void scheduleTierUpgrade(int tier, int delaySeconds) {
        BukkitTask task = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            session.safeRun("tierUpgrade", () -> {
                triggerTierUpgrade(tier);
            });
        }, delaySeconds * 20L);
        tasks.add(task);
    }

    private void scheduleBedDestruction(int delaySeconds) {
        BukkitTask task = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            session.safeRun("bedDestruction", () -> {
                triggerBedDestructionEvent();
            });
        }, delaySeconds * 20L);
        tasks.add(task);
    }

    private void scheduleLongMatchPartyExp(int delaySeconds) {
        if (delaySeconds <= 0) {
            session.partyExp().updateMatchParticipationPartyExp(MatchPartyExp.PARTY_EXP_LONG_MATCH);
            return;
        }
        BukkitTask task = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            session.safeRun("longMatchPartyExp", () -> {
                if (session.state != GameState.RUNNING) {
                    return;
                }
                session.partyExp().updateMatchParticipationPartyExp(MatchPartyExp.PARTY_EXP_LONG_MATCH);
            });
        }, delaySeconds * 20L);
        tasks.add(task);
    }

    private void scheduleSuddenDeath(int delaySeconds) {
        BukkitTask task = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            session.safeRun("suddenDeath", () -> {
                triggerSuddenDeath();
            });
        }, delaySeconds * 20L);
        tasks.add(task);
    }

    private void scheduleGameEnd(int delaySeconds) {
        BukkitTask task = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            session.safeRun("gameEnd", () -> {
                triggerGameEnd();
            });
        }, delaySeconds * 20L);
        tasks.add(task);
    }

    private void triggerBedDestructionEvent() {
        if (session.state != GameState.RUNNING || bedDestructionTriggered) {
            return;
        }
        bedDestructionTriggered = true;
        session.partyExp().updateMatchParticipationPartyExp(MatchPartyExp.PARTY_EXP_BED_GONE_MATCH);
        triggerBedDestruction();
    }

    private void triggerSuddenDeath() {
        if (session.state != GameState.RUNNING || suddenDeathActive) {
            return;
        }
        suddenDeathActive = true;
        boolean destroyedBeds = false;
        for (TeamColor team : session.teamsInMatch) {
            if (session.beds().getBedState(team) == BedState.ALIVE) {
                session.beds().destroyBed(team);
                destroyedBeds = true;
            }
        }
        if (destroyedBeds) {
            session.sidebar().updateSidebars();
        }
        Component subtitle = destroyedBeds
                ? Component.text("Remaining beds were destroyed.", NamedTextColor.GRAY)
                : Component.text("Final battle begins.", NamedTextColor.GRAY);
        session.showTitleAll(Component.text("Sudden Death!", NamedTextColor.RED), subtitle);
        if (destroyedBeds) {
            session.broadcast(Component.text("Sudden Death has begun! Any remaining beds were destroyed.", NamedTextColor.RED));
        } else {
            session.broadcast(Component.text("Sudden Death has begun!", NamedTextColor.RED));
        }
        startSuddenDeathBorderShrink();
        if (destroyedBeds) {
            for (TeamColor team : session.teamsInMatch) {
                session.respawns().checkTeamEliminated(team);
            }
        }
    }

    private void triggerGameEnd() {
        if (session.state != GameState.RUNNING || gameEndTriggered) {
            return;
        }
        gameEndTriggered = true;
        List<TeamColor> aliveTeams = session.respawns().getAliveTeams();
        if (aliveTeams.size() == 1) {
            bedwarsManager.endSession(session, aliveTeams.get(0));
            return;
        }
        bedwarsManager.endSession(session, null);
    }

    private void startSuddenDeathBorderShrink() {
        World world = arena.getWorld();
        BlockPoint corner1 = arena.getCorner1();
        BlockPoint corner2 = arena.getCorner2();
        BlockPoint center = arena.getCenter();
        if (world == null || corner1 == null || corner2 == null || center == null) {
            return;
        }
        EventSettings events = arena.getEventSettings();
        int remainingSeconds = Math.max(1,
                resolveMatchPhaseDelaySeconds(events.getGameEndDelay())
                        - resolveMatchPhaseDelaySeconds(events.getSuddenDeathDelay()));
        WorldBorder border = world.getWorldBorder();
        double targetSize = SUDDEN_DEATH_BORDER_TARGET_SIZE;
        border.setCenter(center.x() + 0.5, center.z() + 0.5);
        border.changeSize(Math.max(targetSize, 1.0), Math.min(Integer.MAX_VALUE, remainingSeconds * 20L));
        border.setDamageBuffer(WORLD_BORDER_DAMAGE_BUFFER);
        border.setDamageAmount(WORLD_BORDER_DAMAGE_AMOUNT);
        border.setWarningDistance(WORLD_BORDER_WARNING_DISTANCE);
    }

    private void triggerBedDestruction() {
        boolean changed = false;
        for (TeamColor team : session.teamsInMatch) {
            if (session.beds().getBedState(team) == BedState.ALIVE) {
                session.beds().destroyBed(team);
                session.connections().removeDisconnectedParticipantsWithoutRespawnGrace(team);
                changed = true;
            }
        }
        if (!changed) {
            return;
        }
        session.showTitleAll(Component.text("Beds Destroyed!", NamedTextColor.RED),
                Component.text("No more respawns.", NamedTextColor.GRAY));
        session.broadcast(Component.text("All beds have been destroyed!", NamedTextColor.RED));
        for (TeamColor team : session.teamsInMatch) {
            session.respawns().checkTeamEliminated(team);
        }
    }

    void applyWorldBorder(World world) {
        BlockPoint corner1 = arena.getCorner1();
        BlockPoint corner2 = arena.getCorner2();
        if (world == null || corner1 == null || corner2 == null) {
            return;
        }
        WorldBorder border = world.getWorldBorder();
        if (previousBorderSize == null) {
            previousBorderSize = border.getSize();
            previousBorderCenter = border.getCenter();
            previousBorderDamageAmount = border.getDamageAmount();
            previousBorderDamageBuffer = border.getDamageBuffer();
            previousBorderWarningDistance = border.getWarningDistance();
            session.world().worldJournal.recordBorder(border);
        }
        int minX = Math.min(corner1.x(), corner2.x());
        int maxX = Math.max(corner1.x(), corner2.x());
        int minZ = Math.min(corner1.z(), corner2.z());
        int maxZ = Math.max(corner1.z(), corner2.z());
        double centerX = (minX + maxX) / 2.0 + 0.5;
        double centerZ = (minZ + maxZ) / 2.0 + 0.5;
        double sizeX = (maxX - minX) + 1.0;
        double sizeZ = (maxZ - minZ) + 1.0;
        double size = Math.max(sizeX, sizeZ) + 2.0;
        border.setCenter(centerX, centerZ);
        border.setSize(size);
        border.setDamageBuffer(WORLD_BORDER_DAMAGE_BUFFER);
        border.setDamageAmount(WORLD_BORDER_DAMAGE_AMOUNT);
        border.setWarningDistance(WORLD_BORDER_WARNING_DISTANCE);
    }

    void restoreWorldBorder() {
        World world = arena.getWorld();
        if (world == null || previousBorderSize == null || previousBorderCenter == null) {
            return;
        }
        WorldBorder border = world.getWorldBorder();
        border.setCenter(previousBorderCenter);
        border.setSize(previousBorderSize);
        if (previousBorderDamageAmount != null) {
            border.setDamageAmount(previousBorderDamageAmount);
        }
        if (previousBorderDamageBuffer != null) {
            border.setDamageBuffer(previousBorderDamageBuffer);
        }
        if (previousBorderWarningDistance != null) {
            border.setWarningDistance(previousBorderWarningDistance);
        }
        previousBorderSize = null;
        previousBorderCenter = null;
        previousBorderDamageAmount = null;
        previousBorderDamageBuffer = null;
        previousBorderWarningDistance = null;
    }

    GameSession.EventInfo getNextEventInfo() {
        long elapsedSeconds = session.matchStartMillis > 0
                ? (System.currentTimeMillis() - session.matchStartMillis) / 1000L
                : 0L;
        krispasi.omGames.bedwars.model.EventSettings events = arena.getEventSettings();
        if (!tier2Triggered) {
            return new GameSession.EventInfo("Generators II",
                    remainingSeconds(resolveMatchPhaseDelaySeconds(events.getTier2Delay()), elapsedSeconds));
        }
        if (!tier3Triggered) {
            return new GameSession.EventInfo("Generators III",
                    remainingSeconds(resolveMatchPhaseDelaySeconds(events.getTier3Delay()), elapsedSeconds));
        }
        if (!bedDestructionTriggered) {
            return new GameSession.EventInfo("Beds Destroyed",
                    remainingSeconds(resolveMatchPhaseDelaySeconds(events.getBedDestructionDelay()), elapsedSeconds));
        }
        if (!suddenDeathActive) {
            return new GameSession.EventInfo("Sudden Death",
                    remainingSeconds(resolveMatchPhaseDelaySeconds(events.getSuddenDeathDelay()), elapsedSeconds));
        }
        if (!gameEndTriggered) {
            return new GameSession.EventInfo("Game End",
                    remainingSeconds(resolveGameEndDelaySeconds(events.getGameEndDelay()), elapsedSeconds));
        }
        return new GameSession.EventInfo("Game End", 0);
    }

    int resolveMatchPhaseDelaySeconds(int baseDelaySeconds) {
        int safe = Math.max(0, baseDelaySeconds);
        if (session.events().activeMatchEvent != BedwarsMatchEventType.SPEEDRUN_ANY) {
            return safe;
        }
        return Math.max(1, (int) Math.ceil(safe / 5.0d));
    }

    private int resolveGameEndDelaySeconds(int baseGameEndDelaySeconds) {
        int resolved = resolveMatchPhaseDelaySeconds(baseGameEndDelaySeconds);
        if (session.events().activeMatchEvent == BedwarsMatchEventType.SPEEDRUN_ANY) {
            return resolved + SPEEDRUN_ANY_POST_BORDER_GAME_END_BUFFER_SECONDS;
        }
        return resolved;
    }

    private int remainingSeconds(int targetSeconds, long elapsedSeconds) {
        return (int) Math.max(0L, (long) targetSeconds - elapsedSeconds);
    }

    String formatTime(int totalSeconds) {
        int minutes = Math.max(0, totalSeconds) / 60;
        int seconds = Math.max(0, totalSeconds) % 60;
        return String.format("%d:%02d", minutes, seconds);
    }
}
