package krispasi.omGames.hallsofcarnage;

import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

/**
 * The sidebar and the death fog, updated all the time while a run is going.
 */
final class HallsHud {
    private final HallsSession session;
    private final JavaPlugin plugin;
    private final World world;
    private final Set<UUID> participants;
    final HallsSidebar sidebar = new HallsSidebar();
    private BukkitTask hudTask;

    HallsHud(HallsSession session) {
        this.session = session;
        this.plugin = session.plugin;
        this.world = session.world;
        this.participants = session.participants;
    }

    void startHudTask() {
        stopHudTask();
        hudTask = Bukkit.getScheduler().runTaskTimer(plugin, this::sendHud, 0L, 20L);
    }

    void stopHudTask() {
        if (hudTask != null) {
            hudTask.cancel();
            hudTask = null;
        }
    }

    private void sendHud() {
        if (!session.running) {
            return;
        }
        if (!session.transitioning) {
            tickDeathFog();
            session.distilleries().tickBlueprintDistilleryBeams();
            session.vents().tickLibraryVentSmoke();
        }
        session.floorBuildProgress.send();
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.getWorld().equals(world)) {
                sidebar.update(player, sidebarState(player));
                if (session.lives().ghostPlayers.contains(playerId)) {
                    world.spawnParticle(Particle.SOUL_FIRE_FLAME, player.getLocation().add(0.0, 0.9, 0.0),
                            8, 0.35, 0.45, 0.35, 0.01);
                }
            } else {
                sidebar.restore(playerId);
            }
        }
    }

    private SidebarState sidebarState(Player player) {
        return new SidebarState(
                session.currentFloor,
                formatFloorElapsedSeconds(),
                session.storage().woodScrap,
                session.storage().ironScrap,
                session.storage().diamondScrap,
                session.storage().redstoneScrap,
                session.storage().coins,
                session.elevator().currentCoinQuota(),
                session.isCurrentFloorCamp(),
                session.storage().campKeys,
                session.storage().campHudBankProgress(),
                session.storage().researchPoints,
                session.storage().runShame,
                session.lives().remainingLives,
                session.sculkRuntime.sculkPercent(player),
                session.researchCrates().researchCrateDepositedThisFloor,
                !session.distilleries().blueprintDistilleries.isEmpty(),
                session.distilleries().blueprintDistilleryRewardClaimedThisFloor,
                session.activeFloorModifiers.iconSummary()
        );
    }

    private void tickDeathFog() {
        int witherAfterSeconds = session.activeFloorModifiers.witherAfterSeconds();
        if (witherAfterSeconds <= 0 || session.currentFloor <= 1) {
            return;
        }
        long floorSeconds = Math.max(0L, (System.currentTimeMillis() - session.floorStartedAtMillis) / 1000L);
        if (floorSeconds == witherAfterSeconds - 180
                || floorSeconds == witherAfterSeconds - 60
                || floorSeconds == witherAfterSeconds - 30) {
            for (UUID playerId : participants) {
                Player player = Bukkit.getPlayer(playerId);
                if (player != null && player.getWorld().equals(world)) {
                    player.sendTitle("Death Fog", "The air is turning poisonous.", 5, 35, 10);
                    player.playSound(player.getLocation(), Sound.ENTITY_WITHER_AMBIENT, 0.65f, 0.7f);
                }
            }
        }
        if (floorSeconds >= witherAfterSeconds) {
            for (UUID playerId : participants) {
                Player player = Bukkit.getPlayer(playerId);
                if (player != null && player.getWorld().equals(world) && !session.lives().ghostPlayers.contains(playerId)) {
                    player.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 45, 0, true, false, true));
                }
            }
        }
    }

    String displayDifficulty(String difficultyId) {
        return switch (difficultyId) {
            case "easy" -> "Easy";
            case "hard" -> "Hard";
            case "extreme" -> "Extreme";
            default -> "Normal";
        };
    }

    private String formatFloorElapsedSeconds() {
        long base = session.floorStartedAtMillis <= 0L ? session.startedAtMillis : session.floorStartedAtMillis;
        long elapsedSeconds = Math.max(0L, (System.currentTimeMillis() - base) / 1000L);
        long minutes = elapsedSeconds / 60L;
        long seconds = elapsedSeconds % 60L;
        return String.format("%02d:%02d", minutes, seconds);
    }

    record SidebarState(int floor,
                        String elapsed,
                        int woodScrap,
                        int ironScrap,
                        int diamondScrap,
                        int redstoneScrap,
                        int coins,
                        int coinQuota,
                        boolean campFloor,
                        int keys,
                        String campBank,
                        int researchPoints,
                        int shame,
                        int lives,
                        int sculkPercent,
                        boolean researchCrateDeposited,
                        boolean blueprintDistillerPresent,
                        boolean blueprintDistillerCollected,
                        String modifiers) {
    }
}
