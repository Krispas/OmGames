package krispasi.omGames.bedwars.game;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.BlockPoint;
import krispasi.omGames.bedwars.model.TeamColor;
import krispasi.omGames.bedwars.upgrade.TeamUpgradeState;
import krispasi.omGames.bedwars.upgrade.TrapType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Traps that protect a base.
 */
public final class MatchTraps {
    private static final int TRAP_BLINDNESS_SECONDS = 8;
    private static final int TRAP_SLOW_SECONDS = 8;
    private static final int TRAP_COUNTER_SECONDS = 15;
    private static final int TRAP_FATIGUE_SECONDS = 10;

    private final GameSession session;
    private final Arena arena;
    private final Map<UUID, TeamColor> assignments;
    private final JavaPlugin plugin;
    final Map<TeamColor, Set<UUID>> baseOccupants = new EnumMap<>(TeamColor.class);
    private final Map<UUID, Long> trapImmunityEnds = new HashMap<>();
    private final Map<UUID, BukkitTask> trapImmunityTasks = new HashMap<>();

    MatchTraps(GameSession session) {
        this.session = session;
        this.arena = session.arena;
        this.assignments = session.assignments;
        this.plugin = session.plugin;
    }

    void cancelImmunities() {
        trapImmunityTasks.values().forEach(BukkitTask::cancel);
        trapImmunityTasks.clear();
        trapImmunityEnds.clear();
    }

    void reset() {
        baseOccupants.clear();
        trapImmunityEnds.clear();
        trapImmunityTasks.clear();
    }

    public List<TrapType> getActiveTraps(TeamColor team) {
        if (team == null) {
            return List.of();
        }
        return session.upgrades().getUpgradeState(team).getTraps();
    }

    public boolean hasPurchasedTrap(TeamColor team, TrapType trap) {
        if (team == null || trap == null) {
            return false;
        }
        return session.upgrades().getUpgradeState(team).hasPurchasedTrap(trap);
    }

    public void grantTrapImmunity(UUID playerId, int seconds) {
        if (playerId == null) {
            return;
        }
        clearTrapImmunity(playerId);
        if (seconds <= 0) {
            return;
        }
        long expiresAt = System.currentTimeMillis() + seconds * 1000L;
        trapImmunityEnds.put(playerId, expiresAt);
        if (plugin == null) {
            return;
        }
        long delayTicks = Math.max(1L, seconds * 20L);
        BukkitTask task = plugin.getServer().getScheduler().runTaskLater(plugin, () ->
                session.safeRun("trapImmunityExpire", () -> {
                    Long end = trapImmunityEnds.get(playerId);
                    if (end == null || end > System.currentTimeMillis()) {
                        return;
                    }
                    trapImmunityEnds.remove(playerId);
                    trapImmunityTasks.remove(playerId);
                    Player player = Bukkit.getPlayer(playerId);
                    if (player != null && player.isOnline()) {
                        player.sendMessage(Component.text("Magic Milk expired. Traps can trigger again.", NamedTextColor.RED));
                    }
                }), delayTicks);
        trapImmunityTasks.put(playerId, task);
    }

    public void clearTrapImmunity(UUID playerId) {
        if (playerId == null) {
            return;
        }
        trapImmunityEnds.remove(playerId);
        BukkitTask task = trapImmunityTasks.remove(playerId);
        if (task != null) {
            task.cancel();
        }
    }

    public boolean hasTrapImmunity(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        Long expiresAt = trapImmunityEnds.get(playerId);
        if (expiresAt == null) {
            return false;
        }
        if (expiresAt <= System.currentTimeMillis()) {
            trapImmunityEnds.remove(playerId);
            return false;
        }
        return true;
    }

    void checkTrapTriggers() {
        if (session.state != GameState.RUNNING) {
            return;
        }
        World world = arena.getWorld();
        if (world == null) {
            return;
        }
        int radius = session.bases().getBaseEffectRadius();
        int radiusSquared = radius * radius;
        for (TeamColor team : session.teamsInMatch) {
            TeamUpgradeState upgrades = session.upgrades().teamUpgrades.get(team);
            if (upgrades == null) {
                continue;
            }
            BlockPoint base = session.bases().baseCenters.get(team);
            if (base == null) {
                continue;
            }
            Set<UUID> previous = baseOccupants.computeIfAbsent(team, key -> new HashSet<>());
            Set<UUID> current = new HashSet<>();
            for (Map.Entry<UUID, TeamColor> entry : assignments.entrySet()) {
                if (entry.getValue() == null || entry.getValue() == team) {
                    continue;
                }
                Player player = Bukkit.getPlayer(entry.getKey());
                if (player == null || !player.isOnline()) {
                    continue;
                }
                if (!session.world().isInArenaWorld(player.getWorld()) || player.getGameMode() == GameMode.SPECTATOR) {
                    continue;
                }
                if (hasTrapImmunity(entry.getKey())) {
                    continue;
                }
                Location location = player.getLocation();
                int dx = location.getBlockX() - base.x();
                int dz = location.getBlockZ() - base.z();
                if (dx * dx + dz * dz <= radiusSquared) {
                    current.add(entry.getKey());
                }
            }
            TrapType triggeredTrap = null;
            Player intruder = null;
            if (!current.isEmpty() && upgrades.getTrapCount() > 0) {
                for (UUID playerId : current) {
                    if (!previous.contains(playerId)) {
                        intruder = Bukkit.getPlayer(playerId);
                        triggeredTrap = upgrades.pollTrap();
                        break;
                    }
                }
            }
            if (triggeredTrap != null && intruder != null) {
                triggerTrap(team, triggeredTrap, intruder, current);
            }
            previous.clear();
            previous.addAll(current);
        }
    }

    private void triggerTrap(TeamColor team, TrapType trap, Player intruder, Set<UUID> currentIntruders) {
        intruder.removePotionEffect(PotionEffectType.INVISIBILITY);
        switch (trap) {
            case ITS_A_TRAP -> {
                intruder.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS,
                        TRAP_BLINDNESS_SECONDS * 20,
                        0,
                        true,
                        false,
                        true));
                intruder.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS,
                        TRAP_SLOW_SECONDS * 20,
                        1,
                        true,
                        false,
                        true));
            }
            case COUNTER_OFFENSIVE -> applyCounterOffensive(team);
            case ALARM -> showTrapTitle(team, "Alarm Trap!");
            case ILLUSION -> triggerIllusionTrap(team, currentIntruders);
            case MINER_FATIGUE -> intruder.addPotionEffect(new PotionEffect(PotionEffectType.MINING_FATIGUE,
                    TRAP_FATIGUE_SECONDS * 20,
                    0,
                    true,
                    false,
                    true));
            default -> {
            }
        }
        announceTrap(team, trap.displayName());
    }

    private void triggerIllusionTrap(TeamColor defendingTeam, Set<UUID> intruders) {
        if (intruders == null || intruders.isEmpty()) {
            return;
        }
        showTrapTitle(defendingTeam, "Illusion Trap!");
        for (UUID playerId : new HashSet<>(intruders)) {
            TeamColor enemyTeam = assignments.get(playerId);
            if (enemyTeam == null || enemyTeam == defendingTeam) {
                continue;
            }
            Player enemy = Bukkit.getPlayer(playerId);
            if (enemy == null || !enemy.isOnline()) {
                continue;
            }
            if (!session.world().isInArenaWorld(enemy.getWorld()) || enemy.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            Location destination = arena.getSpawn(enemyTeam);
            if (destination == null) {
                continue;
            }
            Location source = enemy.getLocation().clone();
            enemy.removePotionEffect(PotionEffectType.INVISIBILITY);
            World sourceWorld = source.getWorld();
            if (sourceWorld != null) {
                sourceWorld.spawnParticle(Particle.PORTAL, source.clone().add(0.0, 1.0, 0.0),
                        30, 0.45, 0.7, 0.45, 0.0);
                sourceWorld.playSound(source, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 1.0f);
            }
            enemy.teleport(destination);
            World destinationWorld = destination.getWorld();
            if (destinationWorld != null) {
                destinationWorld.spawnParticle(Particle.PORTAL, destination.clone().add(0.0, 1.0, 0.0),
                        30, 0.45, 0.7, 0.45, 0.0);
                destinationWorld.playSound(destination, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 1.1f);
            }
            enemy.sendMessage(Component.text("An Illusion Trap warped you back to base.", NamedTextColor.RED));
        }
    }

    private void applyCounterOffensive(TeamColor team) {
        for (UUID playerId : assignments.keySet()) {
            if (assignments.get(playerId) != team) {
                continue;
            }
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.isOnline()) {
                continue;
            }
            if (!session.world().isInArenaWorld(player.getWorld()) || player.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED,
                    TRAP_COUNTER_SECONDS * 20,
                    0,
                    true,
                    false,
                    true));
            player.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST,
                    TRAP_COUNTER_SECONDS * 20,
                    0,
                    true,
                    false,
                    true));
        }
    }

    private void announceTrap(TeamColor team, String name) {
        Component message = Component.text("Trap triggered: " + name, NamedTextColor.RED);
        for (UUID playerId : assignments.keySet()) {
            if (assignments.get(playerId) != team) {
                continue;
            }
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.isOnline()) {
                continue;
            }
            player.sendMessage(message);
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.2f);
        }
    }

    private void showTrapTitle(TeamColor team, String name) {
        Title title = Title.title(
                Component.text(name, NamedTextColor.RED),
                Component.text("Enemy detected", NamedTextColor.GRAY),
                GameSession.ALERT_TITLE_TIMES
        );
        for (UUID playerId : assignments.keySet()) {
            if (assignments.get(playerId) != team) {
                continue;
            }
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                player.showTitle(title);
            }
        }
    }
}
