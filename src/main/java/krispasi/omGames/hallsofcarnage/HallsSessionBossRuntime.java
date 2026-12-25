package krispasi.omGames.hallsofcarnage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.ObjDoubleConsumer;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class HallsSessionBossRuntime {
    private static final String BOSS_TAG = "omgames_hoc_boss";
    private static final double HIT_FLASH_RADIUS = 1.8;
    private static final int DISPLAY_SMOOTHING_TICKS = 2;
    private static final int HIT_FLASH_TICKS = 4;
    private static final int RETRACT_TICKS = 24;
    private static final int TOTEM_SINK_TICKS = 40;
    private static final float TOTEM_WIDTH = 1.7f;
    private static final float TOTEM_HEIGHT = 3.7f;
    // The attack box is a little larger than the solid body, so that hits reach it first.
    private static final float HITBOX_MARGIN = 0.12f;
    private static final int SLAM_HANG_TICKS = 4;
    private static final int SLAM_RECOVERY_TICKS = 12;
    private static final double SLAM_HEIGHT = 4.0;
    private static final double HOVER_HEIGHT = 0.4;
    private static final double MAX_IDLE_FALL = 0.5;
    private static final double MAX_TURN_DEGREES = 20.0;
    private static final double WAVE_HIT_DISTANCE = 0.5;
    private static final double WAVE_JUMP_HEIGHT = 0.15;
    static final double X_BLAST_HALF_WIDTH = 1.25;

    private final JavaPlugin plugin;
    private final World world;
    private final Set<UUID> participants;
    private final Map<String, HallsBossType> bossTypes;
    private final Predicate<UUID> aliveParticipantPredicate;
    private final MinionSpawner monsterSpawner;
    private final BossDropper bossDropper;
    private final BlockSetter blockSetter;
    private final TrapPlacer trapPlacer;
    private final Predicate<Location> bossTrapPredicate;
    private final Runnable bossMinionClearCallback;
    private final Runnable defeatedCallback;
    private final ObjDoubleConsumer<Player> playerDamageSink;
    private final NamespacedKey bossIdKey;
    private final Random random = new Random();

    private ActiveBoss activeBoss;
    private BossBar bossBar;
    private BukkitTask tickTask;
    private BukkitTask attackTask;
    private BukkitTask defeatedOpenTask;
    private int activeFloorDifficulty = 40;
    // Missiles in flight; they have to go when the fight or the attack ends early.
    private final Set<UUID> attackDisplays = new java.util.HashSet<>();

    HallsSessionBossRuntime(JavaPlugin plugin,
                            World world,
                            Set<UUID> participants,
                            Map<String, HallsBossType> bossTypes,
                            Predicate<UUID> aliveParticipantPredicate,
                            MinionSpawner monsterSpawner,
                            BossDropper bossDropper,
                            BlockSetter blockSetter,
                            TrapPlacer trapPlacer,
                            Predicate<Location> bossTrapPredicate,
                            Runnable bossMinionClearCallback,
                            Runnable defeatedCallback,
                            ObjDoubleConsumer<Player> playerDamageSink) {
        this.plugin = plugin;
        this.world = world;
        this.participants = participants;
        this.bossTypes = bossTypes == null ? Map.of() : Map.copyOf(bossTypes);
        this.aliveParticipantPredicate = aliveParticipantPredicate == null ? id -> true : aliveParticipantPredicate;
        this.monsterSpawner = monsterSpawner == null ? (id, location) -> null : monsterSpawner;
        this.bossDropper = bossDropper == null ? (location, randomScrap) -> { } : bossDropper;
        this.blockSetter = blockSetter == null ? (x, y, z, material, face) -> { } : blockSetter;
        this.trapPlacer = trapPlacer == null ? (location, trapId) -> false : trapPlacer;
        this.bossTrapPredicate = bossTrapPredicate == null ? location -> false : bossTrapPredicate;
        this.bossMinionClearCallback = bossMinionClearCallback == null ? () -> { } : bossMinionClearCallback;
        this.defeatedCallback = defeatedCallback == null ? () -> { } : defeatedCallback;
        this.playerDamageSink = playerDamageSink == null ? Player::damage : playerDamageSink;
        this.bossIdKey = new NamespacedKey(plugin, "hoc_boss_id");
    }

    void prepare(String bossId,
                 Location location,
                 DoorSeal seal,
                 Set<HallsExplorationGenerator.Cell> arenaCells,
                 int floorDifficulty) {
        clear();
        HallsBossType type = bossTypes.get(normalizeId(bossId));
        if (type == null || location == null || !world.equals(location.getWorld())) {
            return;
        }
        activeFloorDifficulty = Math.max(0, floorDifficulty);
        List<UUID> totemIds = spawnTotem(type, location);
        Interaction hitbox = world.spawn(location.clone(), Interaction.class, entity -> {
            entity.setInteractionWidth(TOTEM_WIDTH);
            entity.setInteractionHeight(TOTEM_HEIGHT);
            entity.setResponsive(true);
            entity.setPersistent(false);
            entity.addScoreboardTag(BOSS_TAG);
            entity.getPersistentDataContainer().set(bossIdKey, PersistentDataType.STRING, type.id());
        });
        activeBoss = new ActiveBoss(type, location.clone(), totemIds, hitbox.getUniqueId(), seal, arenaCells);
        activeBoss.setScaleMultiplier(type.overdrive().initialScaleMultiplier());
        bossBar = Bukkit.createBossBar(type.name(), BarColor.RED, BarStyle.SEGMENTED_10);
        bossBar.setProgress(1.0);
        bossBar.setVisible(false);
        refreshBossBarPlayers();
    }

    boolean isBossEntity(Entity entity) {
        return entity != null && activeBoss != null
                && (entity.getUniqueId().equals(activeBoss.hitboxId())
                || activeBoss.displayIds().contains(entity.getUniqueId())
                || activeBoss.totemIds().contains(entity.getUniqueId())
                || activeBoss.body() != null && activeBoss.body().contains(entity.getUniqueId()));
    }

    boolean exitUnlocked() {
        return activeBoss == null && defeatedOpenTask == null;
    }

    AttackResult handleAttack(Player player, Entity entity, double damage) {
        if (player == null || entity == null || activeBoss == null || !isBossEntity(entity)) {
            return AttackResult.unhandledResult();
        }
        if (!participants.contains(player.getUniqueId()) || !aliveParticipantPredicate.test(player.getUniqueId())) {
            player.sendActionBar(Component.text("Ghosts cannot harm the boss.", NamedTextColor.GRAY));
            return AttackResult.handledResult();
        }
        if (!activeBoss.active()) {
            activate(player);
            return AttackResult.handledResult();
        }
        return damage(player, Math.max(1.0, damage), player.getLocation(), HitKind.DIRECT)
                ? AttackResult.damagedResult()
                : AttackResult.handledResult();
    }

    AttackResult handleProjectileHit(Player shooter, Entity entity, double damage) {
        if (shooter == null || entity == null || activeBoss == null || !isBossEntity(entity)) {
            return AttackResult.unhandledResult();
        }
        if (!participants.contains(shooter.getUniqueId()) || !aliveParticipantPredicate.test(shooter.getUniqueId())) {
            return AttackResult.handledResult();
        }
        if (!activeBoss.active()) {
            activate(shooter);
            return AttackResult.handledResult();
        }
        return damage(shooter, Math.max(1.0, damage), shooter.getLocation(), HitKind.DIRECT)
                ? AttackResult.damagedResult()
                : AttackResult.handledResult();
    }

    AttackResult handleProjectileImpact(Player shooter, Location impactLocation, Vector velocity, double damage) {
        if (shooter == null || impactLocation == null || activeBoss == null || !projectileIntersectsBoss(impactLocation, velocity)) {
            return AttackResult.unhandledResult();
        }
        if (!participants.contains(shooter.getUniqueId()) || !aliveParticipantPredicate.test(shooter.getUniqueId())) {
            return AttackResult.handledResult();
        }
        if (!activeBoss.active()) {
            activate(shooter);
            return AttackResult.handledResult();
        }
        return damage(shooter, Math.max(1.0, damage), impactLocation, HitKind.DIRECT)
                ? AttackResult.damagedResult()
                : AttackResult.handledResult();
    }

    boolean handleAreaDamage(Player source, Location center, double radius, double damage) {
        if (source == null || center == null || activeBoss == null || !activeBoss.active()
                || !participants.contains(source.getUniqueId()) || !aliveParticipantPredicate.test(source.getUniqueId())
                || radius <= 0.0 || damage <= 0.0) {
            return false;
        }
        Location bossCenter = activeBoss.location().clone().add(0.0, 2.5, 0.0);
        double effectiveRadius = radius + 2.5;
        if (bossCenter.distanceSquared(center) > effectiveRadius * effectiveRadius) {
            return false;
        }
        return damage(source, damage, center, HitKind.AREA);
    }

    void applyPoison(Player source, int durationTicks, int amplifier) {
        if (source == null || activeBoss == null || !activeBoss.active()
                || !participants.contains(source.getUniqueId()) || !aliveParticipantPredicate.test(source.getUniqueId())
                || durationTicks <= 0) {
            return;
        }
        int pulses = Math.max(1, durationTicks / 20);
        double pulseDamage = Math.max(1.0, 1.0 + amplifier);
        new org.bukkit.scheduler.BukkitRunnable() {
            private int remaining = pulses;

            @Override
            public void run() {
                if (activeBoss == null || !activeBoss.active() || remaining-- <= 0) {
                    cancel();
                    return;
                }
                Location center = activeBoss.location().clone().add(0.0, 2.4, 0.0);
                world.spawnParticle(Particle.SPORE_BLOSSOM_AIR, center, 35, 1.7, 1.1, 1.7, 0.03);
                damage(source, pulseDamage, null, HitKind.POISON);
            }
        }.runTaskTimer(plugin, 20L, 20L);
    }

    String debugStatus() {
        if (activeBoss == null) {
            return "none";
        }
        return activeBoss.type().id() + " " + Math.max(0, (int) Math.ceil(activeBoss.health()))
                + "/" + (int) Math.ceil(activeBoss.maxHealth())
                + (activeBoss.active() ? " active" : " dormant");
    }

    void clear() {
        cancelTasks();
        removeAttackDisplays();
        if (bossBar != null) {
            bossBar.removeAll();
            bossBar = null;
        }
        if (activeBoss != null) {
            removeBossEntities();
            activeBoss = null;
        }
    }

    private void removeBossEntities() {
        List<UUID> ids = new ArrayList<>(activeBoss.displayIds());
        ids.addAll(activeBoss.totemIds());
        ids.add(activeBoss.hitboxId());
        for (UUID entityId : ids) {
            Entity entity = Bukkit.getEntity(entityId);
            if (entity != null) {
                entity.remove();
            }
        }
        if (activeBoss.body() != null) {
            activeBoss.body().remove();
        }
    }

    private void activate(Player player) {
        if (activeBoss == null || activeBoss.active()) {
            return;
        }
        activeBoss.setActive(true);
        activeBoss.setWaking(true);
        activeBoss.setFighters(Math.max(1, alivePlayers().size()));
        sealEntrance();
        bringParticipantsIntoArena();
        world.playSound(activeBoss.location(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.2f, 0.7f);
        for (UUID playerId : participants) {
            Player participant = Bukkit.getPlayer(playerId);
            if (participant != null && participant.getWorld().equals(world)) {
                participant.sendTitle(activeBoss.type().name(), "The entrance seals behind you.", 10, 60, 10);
            }
        }
        new TotemSinking().runTaskTimer(plugin, 1L, 1L);
    }

    /** Replaces the totem with the boss. An explosion hides the change. */
    private void appear() {
        HallsBossType type = activeBoss.type();
        Location center = activeBoss.location().clone().add(0.0, 2.0, 0.0);
        world.spawnParticle(Particle.EXPLOSION, center, 12, 1.8, 1.5, 1.8, 0.0);
        world.spawnParticle(Particle.LARGE_SMOKE, center, 80, 1.8, 1.5, 1.8, 0.05);
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.4f, 0.6f);
        activeBoss.totemIds().stream().map(Bukkit::getEntity).filter(java.util.Objects::nonNull).forEach(Entity::remove);
        activeBoss.totemIds().clear();
        activeBoss.displayIds().addAll(spawnDisplays(type, activeBoss.location()));
        if (type.solid()) {
            activeBoss.setBody(new HallsBossBody(world, activeBoss.location(), type.hitboxWidth(), activeBoss.scaleMultiplier(),
                    BOSS_TAG, DISPLAY_SMOOTHING_TICKS));
        }
        updateHitboxSize();
        renderPose(new Pose("", 0, 0.0));
        activeBoss.setWaking(false);
        if (bossBar != null) {
            bossBar.setVisible(true);
        }
        new RetractAnimation().runTaskTimer(plugin, 1L, 1L);
        startTicking();
    }

    /**
     * Nobody can pass the sealed entrance. A living player left in the corridor, or one who reconnects there, could not
     * fight, and the run could not end when everyone else dies.
     */
    private void bringParticipantsIntoArena() {
        if (activeBoss.arenaCells().isEmpty() || activeBoss.seal() == null) {
            return;
        }
        int minX = activeBoss.arenaCells().stream().mapToInt(HallsExplorationGenerator.Cell::x).min().orElseThrow() - 2;
        int maxX = activeBoss.arenaCells().stream().mapToInt(HallsExplorationGenerator.Cell::x).max().orElseThrow() + 2;
        int minZ = activeBoss.arenaCells().stream().mapToInt(HallsExplorationGenerator.Cell::z).min().orElseThrow() - 2;
        int maxZ = activeBoss.arenaCells().stream().mapToInt(HallsExplorationGenerator.Cell::z).max().orElseThrow() + 2;
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.getWorld().equals(world)) {
                continue;
            }
            Location location = player.getLocation();
            if (location.getBlockX() >= minX && location.getBlockX() <= maxX
                    && location.getBlockZ() >= minZ && location.getBlockZ() <= maxZ
                    && !activeBoss.seal().contains(location)) {
                continue;
            }
            Location inside = nearestSafeArenaLocation(activeBoss.seal().center(world), Double.MAX_VALUE);
            inside.setYaw(yawToward(inside, activeBoss.location()) + 180.0f);
            player.teleport(inside);
            player.setFallDistance(0.0f);
        }
    }

    /**
     * Every player has their own hit cooldown, so that friends do not cancel each other's hits. Explosions have one of
     * their own as well. Otherwise the arrow that causes an explosion would always cancel it.
     */
    private boolean damage(Player attacker, double amount, Location source, HitKind kind) {
        if (activeBoss == null || !activeBoss.active() || activeBoss.waking()) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (kind != HitKind.POISON && now < activeBoss.nextHitMillis(attacker.getUniqueId(), kind)) {
            return false;
        }
        pruneBossMinions();
        Location center = activeBoss.location().clone().add(0.0, 2.5, 0.0);
        if (bossIsShielded()) {
            if (kind != HitKind.POISON) {
                activeBoss.setNextHitMillis(attacker.getUniqueId(), kind, now + activeBoss.type().directHitInvulnerabilityMillis());
                world.spawnParticle(Particle.ENCHANT, center, 35, 2.1, 1.5, 2.1, 0.05);
                world.playSound(center, Sound.BLOCK_BEACON_POWER_SELECT, 0.55f, 0.45f);
                int left = activeBoss.minions().size();
                attacker.sendActionBar(Component.text("Shielded! Kill its " + left + (left == 1 ? " minion" : " minions") + " first.",
                        NamedTextColor.AQUA));
            }
            return false;
        }
        if (kind != HitKind.POISON) {
            activeBoss.setNextHitMillis(attacker.getUniqueId(), kind, now + activeBoss.type().directHitInvulnerabilityMillis());
            activeBoss.setHitFlashTicks(HIT_FLASH_TICKS);
        }
        activeBoss.setHealth(activeBoss.health() - amount);
        checkEnrage();
        updateBossBar();
        world.spawnParticle(Particle.CRIT, center, 18, HIT_FLASH_RADIUS, 1.4, HIT_FLASH_RADIUS, 0.05);
        world.playSound(center, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.9f, 0.9f);
        if (source != null) {
            Vector knock = center.toVector().subtract(source.toVector()).setY(0.0);
            if (knock.lengthSquared() > 0.01) {
                activeBoss.setJolt(knock.normalize().multiply(0.15));
            }
        }
        if (activeBoss.health() <= 0.0) {
            defeat();
        }
        return true;
    }

    private boolean projectileIntersectsBoss(Location impactLocation, Vector velocity) {
        Entity hitbox = Bukkit.getEntity(activeBoss.hitboxId());
        if (!(hitbox instanceof Interaction interaction) || !hitbox.getWorld().equals(impactLocation.getWorld())) {
            return false;
        }
        double halfWidth = Math.max(0.25, interaction.getInteractionWidth() * 0.5) + 0.45;
        double minY = hitbox.getLocation().getY() - 0.45;
        double maxY = hitbox.getLocation().getY() + interaction.getInteractionHeight() + 0.45;
        if (pointInsideBossHitbox(impactLocation, hitbox.getLocation(), halfWidth, minY, maxY)) {
            return true;
        }
        if (velocity == null || velocity.lengthSquared() < 0.0001) {
            return false;
        }
        Vector backwards = velocity.clone().normalize().multiply(-0.35);
        Location sample = impactLocation.clone();
        for (int i = 0; i < 32; i++) {
            sample.add(backwards);
            if (pointInsideBossHitbox(sample, hitbox.getLocation(), halfWidth, minY, maxY)) {
                return true;
            }
        }
        return false;
    }

    private boolean pointInsideBossHitbox(Location point, Location hitboxLocation, double halfWidth, double minY, double maxY) {
        if (point.getY() < minY || point.getY() > maxY) {
            return false;
        }
        double dx = point.getX() - hitboxLocation.getX();
        double dz = point.getZ() - hitboxLocation.getZ();
        return dx * dx + dz * dz <= halfWidth * halfWidth;
    }

    private enum HitKind {
        DIRECT, AREA, POISON
    }

    record AttackResult(boolean handled, boolean damaged) {
        private static AttackResult unhandledResult() {
            return new AttackResult(false, false);
        }

        private static AttackResult handledResult() {
            return new AttackResult(true, false);
        }

        private static AttackResult damagedResult() {
            return new AttackResult(true, true);
        }
    }

    private void defeat() {
        if (activeBoss == null) {
            return;
        }
        cancelTasks();
        removeAttackDisplays();
        bossMinionClearCallback.run();
        Location center = activeBoss.location().clone().add(0.0, 2.2, 0.0);
        bossDropper.drop(center, activeBoss.type().drops().randomScrap());
        world.spawnParticle(Particle.EXPLOSION, center, 2, 0.4, 0.4, 0.4, 0.0);
        world.spawnParticle(Particle.ELECTRIC_SPARK, center, 100, 2.4, 1.8, 2.4, 0.08);
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 0.75f);
        removeBossEntities();
        if (bossBar != null) {
            bossBar.removeAll();
            bossBar = null;
        }
        DoorSeal seal = activeBoss.seal();
        activeBoss = null;
        defeatedOpenTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            defeatedOpenTask = null;
            openEntrance(seal);
            defeatedCallback.run();
        }, 60L);
    }

    private void startTicking() {
        if (tickTask == null) {
            tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        }
        scheduleNextAttackUnscaled(30L);
    }

    private void tick() {
        if (activeBoss == null || !activeBoss.active()) {
            return;
        }
        pruneBossMinions();
        tickBossMinionCooldowns();
        tickSummonReadiness();
        tickArchaicSpawnLockout();
        if (activeBoss.idleTicks() % 20 == 0) {
            bringParticipantsIntoArena();
            activeBoss.setFighters(alivePlayers().size());
        }
        if (activeBoss.idleTicks() % 5 == 0) {
            leadMinionsAround();
        }
        refreshBossBarPlayers();
        updateBossBar();
        updateHitFlash();
        tickShield();
        activeBoss.setIdleTicks(activeBoss.idleTicks() + 1);
        double bob = isArchaicGuard() ? 0.0 : Math.sin(activeBoss.idleTicks() / 8.0) * 0.04;
        Pose pose = activeBoss.takeAttackPose();
        if (pose == null) {
            // An attack that was interrupted in the air must not end with the boss snapping back to the ground.
            double fall = Math.max(-MAX_IDLE_FALL, Math.min(MAX_IDLE_FALL, bob - activeBoss.drawnHeight()));
            pose = new Pose("idle", activeBoss.idleTicks(), activeBoss.drawnHeight() + fall);
            playAnimationSounds(activeBoss.type(), "idle", activeBoss.idleTicks());
        }
        renderPose(pose);
        pushPlayersOut(pose.height());
        double particleBob = isArchaicGuard() ? archaicGuardVisualBob(activeBoss.idleTicks()) : bob;
        Location core = activeBoss.location().clone().add(0.0, 2.45 + particleBob, 0.0);
        world.spawnParticle(Particle.TRIAL_SPAWNER_DETECTION, core, 2, 1.9, 1.5, 1.9, 0.0);
        if (activeBoss.idleTicks() % 8 == 0) {
            world.spawnParticle(Particle.ELECTRIC_SPARK, core, 8, 2.0, 1.4, 2.0, 0.04);
        }
    }

    /** Players see that the boss is shielded and hear when the shield breaks. */
    private void tickShield() {
        boolean shielded = bossIsShielded();
        Location center = activeBoss.location().clone().add(0.0, 2.5, 0.0);
        if (shielded && activeBoss.idleTicks() % 10 == 0) {
            world.spawnParticle(Particle.ENCHANT, center, 20, 2.3, 1.7, 2.3, 0.02);
        }
        if (shielded == activeBoss.shieldShown()) {
            return;
        }
        activeBoss.setShieldShown(shielded);
        if (!shielded) {
            world.playSound(center, Sound.BLOCK_GLASS_BREAK, 1.3f, 0.6f);
            world.spawnParticle(Particle.ELECTRIC_SPARK, center, 50, 2.3, 1.8, 2.3, 0.1);
            for (Player player : alivePlayers()) {
                player.sendActionBar(Component.text("The shield is down!", NamedTextColor.GREEN));
            }
        }
    }

    /** Displays have no collision, so players inside of the boss are pushed out. Not while it is up in the air. */
    private void pushPlayersOut(double height) {
        if (height > 1.2) {
            return;
        }
        double half = bodyHalfWidth() + 0.1;
        Location center = activeBoss.location();
        for (Player player : alivePlayers()) {
            Location location = player.getLocation();
            double dx = location.getX() - center.getX();
            double dz = location.getZ() - center.getZ();
            double depth = half - Math.max(Math.abs(dx), Math.abs(dz));
            // Pushing someone in the air would end their jump, and with it their way over a shockwave.
            if (depth <= 0.0 || location.getY() > center.getY() + 0.1) {
                continue;
            }
            Vector out = new Vector(dx, 0.0, dz);
            if (out.lengthSquared() < 0.0001) {
                out = new Vector(1.0, 0.0, 0.0);
            }
            out.normalize().multiply(Math.min(0.6, 0.2 + depth * 0.25));
            player.setVelocity(out);
        }
    }

    /** Monsters do not see that the boss is in their way. They get pushed along its side instead of running into it. */
    private void leadMinionsAround() {
        double reach = bodyHalfWidth() + 0.9;
        Location center = activeBoss.location();
        for (UUID minionId : activeBoss.minions().keySet()) {
            if (!(Bukkit.getEntity(minionId) instanceof org.bukkit.entity.Mob mob) || mob.getTarget() == null) {
                continue;
            }
            Vector out = mob.getLocation().toVector().subtract(center.toVector()).setY(0.0);
            Vector goal = mob.getTarget().getLocation().toVector().subtract(center.toVector()).setY(0.0);
            if (Math.max(Math.abs(out.getX()), Math.abs(out.getZ())) > reach || out.dot(goal) > 0.0 || out.lengthSquared() < 0.01) {
                continue;
            }
            Vector along = new Vector(-out.getZ(), 0.0, out.getX()).normalize();
            if (along.dot(goal) < 0.0) {
                along.multiply(-1.0);
            }
            mob.setVelocity(along.multiply(0.35).setY(mob.getVelocity().getY()));
        }
    }

    private double bodyHalfWidth() {
        return activeBoss.type().hitboxWidth() * activeBoss.scaleMultiplier() * 0.5;
    }

    /** Runs the next part of an attack, unless the boss got enraged or died in the meantime. */
    void continueAttack(Runnable nextPart, long delayTicks) {
        ActiveBoss boss = activeBoss;
        int generation = boss.attackGeneration();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (activeBoss == boss && boss.attackGeneration() == generation) {
                nextPart.run();
            }
        }, delayTicks);
    }

    private void scheduleNextAttack(long delayTicks) {
        scheduleNextAttackUnscaled(scaledAttackCooldownTicks(delayTicks));
    }

    private void scheduleNextAttackUnscaled(long delayTicks) {
        if (attackTask != null) {
            attackTask.cancel();
        }
        attackTask = Bukkit.getScheduler().runTaskLater(plugin, this::runNextAttack, Math.max(1L, delayTicks));
    }

    private long scaledAttackCooldownTicks(long baseTicks) {
        return Math.max(1L, Math.round(baseTicks * attackCooldownMultiplier(activeFloorDifficulty)));
    }

    static double attackCooldownMultiplier(int difficulty) {
        if (difficulty <= 20) {
            return Math.max(0.1, 0.7 + (difficulty - 20) * 0.015);
        }
        if (difficulty <= 40) {
            return 0.7 + (difficulty - 20) * 0.015;
        }
        return 1.0 + (difficulty - 40) * 0.0075;
    }

    private void runNextAttack() {
        if (activeBoss == null || !activeBoss.active()) {
            return;
        }
        Attack attack = chooseAttack();
        switch (attack) {
            case SPAWN -> {
                if (isArchaicGuard()) {
                    runArchaicSpawnAttack();
                } else {
                    runSpawnAttack();
                }
            }
            case JUMP -> {
                if (isArchaicGuard()) {
                    runArchaicShockwaveAttack();
                } else {
                    runJumpAttack();
                }
            }
            case X_BLAST -> runXBlastAttack();
            case MISSILE -> runMissileAttack();
            case WALLS -> runWallAttack();
            case REPOSITION -> runRepositionAttack();
            case CIRCLE_DASH -> runCircleDashAttack();
            case TRAP -> runTrapAttack();
        }
    }

    private Attack chooseAttack() {
        if (isArchaicGuard()) {
            List<Attack> attacks = new ArrayList<>(List.of(Attack.MISSILE, Attack.JUMP, Attack.WALLS, Attack.SPAWN,
                    Attack.REPOSITION, Attack.CIRCLE_DASH, Attack.TRAP));
            if (activeBoss.archaicSpawnLockoutTicks() > 0) {
                attacks.remove(Attack.SPAWN);
            }
            if (bossTrapPredicate.test(activeBoss.location())) {
                attacks.remove(Attack.TRAP);
            }
            if (activeBoss.lastAttack() != null && attacks.size() > 1) {
                attacks.remove(activeBoss.lastAttack());
            }
            return attacks.get(random.nextInt(attacks.size()));
        }
        List<Attack> attacks = new ArrayList<>(List.of(Attack.SPAWN, Attack.JUMP, Attack.X_BLAST));
        if (activeBoss.lastAttack() != null && attacks.size() > 1) {
            attacks.remove(activeBoss.lastAttack());
        }
        if (attacks.contains(Attack.SPAWN)
                && activeBoss.summonReadyTicks() >= 100
                && canSpawnMinions(activeBoss.type().overdrive())) {
            attacks.add(Attack.SPAWN);
            attacks.add(Attack.SPAWN);
        }
        return attacks.get(random.nextInt(attacks.size()));
    }

    private boolean isArchaicGuard() {
        return activeBoss != null && normalizeId(activeBoss.type().ai()).equals("archaic_guard");
    }

    private void runSpawnAttack() {
        HallsBossType.Overdrive config = activeBoss.type().overdrive();
        pruneBossMinions();
        if (!canSpawnMinions(config)) {
            scheduleNextAttack(config.spawnCooldownTicks());
            return;
        }
        activeBoss.setLastAttack(Attack.SPAWN);
        activeBoss.setSummonReadyTicks(0);
        activeBoss.setAttackAnimationTicks(0);
        new TimedAttack(config.spawnChargeTicks(), () -> {
            activeBoss.setYaw(activeBoss.yaw() + 18.0f);
            Location center = activeBoss.location().clone().add(0.0, 2.7, 0.0);
            world.spawnParticle(Particle.ELECTRIC_SPARK, center, 5, 1.9, 1.4, 1.9, 0.04);
            setPose("spawn_charge", activeBoss.attackAnimationTicks(), 0.1);
        }, () -> {
            int count = spawnCount(config);
            for (int i = 0; i < count; i++) {
                String monsterId = weightedMonster(activeBoss.type().weightedSpawnPool());
                if (!canSpawnMonsterType(config, monsterId)) {
                    continue;
                }
                Location spawn = minionSpawnLocation();
                UUID minionId = monsterSpawner.spawn(monsterId, spawn);
                if (minionId != null) {
                    activeBoss.registerMinion(minionId, monsterId);
                    Entity minion = Bukkit.getEntity(minionId);
                    if (minion != null) {
                        minion.setGlowing(true);
                    }
                    world.spawnParticle(Particle.ELECTRIC_SPARK, spawn.clone().add(0.0, 0.8, 0.0), 16, 0.4, 0.5, 0.4, 0.02);
                }
            }
            world.playSound(activeBoss.location(), Sound.ENTITY_ENDERMAN_TELEPORT, 1.3f, activeBoss.enraged() ? 0.75f : 1.05f);
            scheduleNextAttack(config.spawnCooldownTicks());
        });
    }

    /** Next to the boss, not inside of it. */
    private Location minionSpawnLocation() {
        return randomSafeArenaLocationNear(activeBoss.location(), bodyHalfWidth() + 1.2, bodyHalfWidth() + 5.0).add(0.0, 0.2, 0.0);
    }

    private void runJumpAttack() {
        HallsBossType.Overdrive config = activeBoss.type().overdrive();
        activeBoss.setLastAttack(Attack.JUMP);
        runJumpChain(config, jumpChainCount(config));
    }

    private void runJumpChain(HallsBossType.Overdrive config, int remaining) {
        if (activeBoss == null || !activeBoss.active()) {
            return;
        }
        activeBoss.setAttackAnimationTicks(0);
        new TimedAttack(config.jumpReadyTicks(), () -> {
            world.spawnParticle(Particle.DUST_PLUME, activeBoss.location().clone().add(0.0, 0.15, 0.0),
                    10, 1.7, 0.05, 1.7, 0.03);
            setPose("jump_ready", activeBoss.attackAnimationTicks(), -0.12);
        }, () -> new JumpSlam(config, remaining).runTaskTimer(plugin, 1L, 1L));
    }

    private void runXBlastAttack() {
        HallsBossType.Overdrive config = activeBoss.type().overdrive();
        activeBoss.setLastAttack(Attack.X_BLAST);
        runXBlastChain(config, activeBoss.enraged() ? config.enragedXBlastChains() : 1);
    }

    private void runXBlastChain(HallsBossType.Overdrive config, int remaining) {
        if (activeBoss == null || !activeBoss.active()) {
            return;
        }
        activeBoss.setAttackAnimationTicks(0);
        // The beams leave from the sides, so the boss turns to where it is going to shoot before the warning starts.
        float from = activeBoss.yaw();
        float turn = 180.0f + random.nextFloat() * 180.0f;
        activeBoss.setXBlastYaw(from + turn);
        new TimedAttack(config.xBlastMoveTicks(), () -> {
            double progress = Math.min(1.0, activeBoss.attackAnimationTicks() / (double) config.xBlastMoveTicks());
            activeBoss.setYaw(from + turn * (float) smooth(progress));
            setPose("x_blast_move", activeBoss.attackAnimationTicks(), Math.sin(progress * Math.PI) * 0.4);
        }, () -> new TimedAttack(config.xBlastChargeTicks(), () -> {
            activeBoss.setYaw(activeBoss.xBlastYaw());
            renderXBlastWarning(false);
        }, () -> {
            fireXBlast(config.xBlastDamage());
            if (remaining > 1) {
                runXBlastChain(config, remaining - 1);
            } else {
                scheduleNextAttack(config.xBlastCooldownTicks());
            }
        }));
    }

    private void runMissileAttack() {
        HallsBossType.ArchaicGuard config = activeBoss.type().archaicGuard();
        activeBoss.setLastAttack(Attack.MISSILE);
        runMissileChain(config, activeBoss.enraged() ? 2 : 1);
    }

    private void runMissileChain(HallsBossType.ArchaicGuard config, int remaining) {
        if (activeBoss == null || !activeBoss.active()) {
            return;
        }
        activeBoss.setAttackAnimationTicks(0);
        final Player[] victim = {null};
        final Location[] target = {null};
        new TimedAttack(config.missileAimTicks(), () -> {
            if (victim[0] == null || !isFighting(victim[0])) {
                victim[0] = missileVictim();
            }
            if (victim[0] != null) {
                target[0] = groundBelow(victim[0].getLocation());
                turnToward(target[0]);
                if (activeBoss.attackAnimationTicks() % 10 == 1) {
                    victim[0].sendActionBar(Component.text("The missile is aimed at you!", NamedTextColor.RED));
                }
            }
            renderMissileTelegraph(target[0], config.missileRadius(), false);
            setPose("missile_aim", activeBoss.attackAnimationTicks(), 0.05);
        }, () -> {
            Location locked = target[0] == null ? activeBoss.location().clone() : target[0].clone();
            activeBoss.setAttackAnimationTicks(0);
            BlockDisplay missile = launchMissile();
            Location start = missile.getLocation();
            new TimedAttack(config.missileLockTicks(), () -> {
                turnToward(locked);
                renderMissileTelegraph(locked, config.missileRadius(), true);
                flyMissile(missile, start, locked, activeBoss.attackAnimationTicks() / (double) config.missileLockTicks());
                setPose("missile_lock", activeBoss.attackAnimationTicks(), 0.08);
            }, () -> {
                attackDisplays.remove(missile.getUniqueId());
                missile.remove();
                fireMissile(locked, config.missileRadius(), config.missileDamage());
                if (remaining > 1) {
                    continueAttack(() -> runMissileChain(config, remaining - 1), Math.max(1L, config.missileLockTicks() / 2L));
                } else {
                    scheduleNextAttack(config.missileCooldownTicks());
                }
            });
        });
    }

    private BlockDisplay launchMissile() {
        double radians = Math.toRadians(activeBoss.yaw());
        Location start = activeBoss.location().clone().add(Math.sin(radians) * 1.5, 2.5, -Math.cos(radians) * 1.5);
        world.playSound(start, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1.4f, 0.6f);
        BlockDisplay missile = world.spawn(start, BlockDisplay.class, entity -> {
            entity.setBlock(Material.MAGMA_BLOCK.createBlockData());
            entity.setPersistent(false);
            entity.setTeleportDuration(DISPLAY_SMOOTHING_TICKS);
            entity.setTransformation(HallsDisplayTransforms.centeredBlock(0.55f, 0.55f, 0.55f, new Quaternionf()));
            entity.addScoreboardTag(BOSS_TAG);
        });
        attackDisplays.add(missile.getUniqueId());
        return missile;
    }

    /** Flies in an arc that ends on the marked spot in the moment of the explosion. */
    private void flyMissile(BlockDisplay missile, Location start, Location target, double progress) {
        double clamped = Math.max(0.0, Math.min(1.0, progress));
        Vector path = target.toVector().subtract(start.toVector()).multiply(clamped);
        Location next = start.clone().add(path).add(0.0, Math.sin(clamped * Math.PI) * 4.0, 0.0);
        missile.teleport(next);
        world.spawnParticle(Particle.FLAME, next, 3, 0.08, 0.08, 0.08, 0.01);
        world.spawnParticle(Particle.SMOKE, next, 3, 0.1, 0.1, 0.1, 0.01);
    }

    private void removeAttackDisplays() {
        for (UUID displayId : attackDisplays) {
            Entity display = Bukkit.getEntity(displayId);
            if (display != null) {
                display.remove();
            }
        }
        attackDisplays.clear();
    }

    /** The ring on the ground is as large as the explosion will be. */
    private void renderMissileTelegraph(Location target, double radius, boolean locked) {
        if (target == null || activeBoss.attackAnimationTicks() % 2 != 0) {
            return;
        }
        Particle particle = locked ? Particle.FLAME : Particle.CRIT;
        renderRing(target.clone().add(0.0, 0.15, 0.0), radius, particle);
        world.spawnParticle(particle, target.clone().add(0.0, 0.15, 0.0), locked ? 14 : 5, radius * 0.3, 0.04, radius * 0.3, 0.0);
    }

    private void renderRing(Location center, double radius, Particle particle) {
        int points = Math.max(12, (int) Math.ceil(Math.PI * 2.0 * radius / 0.6));
        for (int i = 0; i < points; i++) {
            double angle = Math.PI * 2.0 * i / points;
            world.spawnParticle(particle, center.clone().add(Math.cos(angle) * radius, 0.0, Math.sin(angle) * radius),
                    1, 0.0, 0.0, 0.0, 0.0);
        }
    }

    private void fireMissile(Location target, double radius, double damage) {
        world.spawnParticle(Particle.EXPLOSION, target, 2, 0.2, 0.2, 0.2, 0.0);
        world.spawnParticle(Particle.FLAME, target, 70, radius * 0.35, 0.25, radius * 0.35, 0.04);
        world.playSound(target, Sound.ENTITY_GENERIC_EXPLODE, 1.1f, 1.0f);
        for (Player player : alivePlayers()) {
            if (horizontalDistanceSquared(player.getLocation(), target) <= radius * radius
                    && Math.abs(player.getLocation().getY() - target.getY()) <= 3.0) {
                damagePlayer(player, damage);
            }
        }
    }

    private void runArchaicShockwaveAttack() {
        HallsBossType.ArchaicGuard config = activeBoss.type().archaicGuard();
        activeBoss.setLastAttack(Attack.JUMP);
        runArchaicShockwaveChain(config, archaicShockwaveCount(config), config.shockwaveChargeTicks());
    }

    private void runArchaicShockwaveChain(HallsBossType.ArchaicGuard config, int remaining, int chargeTicks) {
        if (activeBoss == null || !activeBoss.active()) {
            return;
        }
        activeBoss.setAttackAnimationTicks(0);
        new TimedAttack(chargeTicks, () -> {
            Location ground = activeBoss.location().clone().add(0.0, 0.15, 0.0);
            world.spawnParticle(Particle.ELECTRIC_SPARK, ground, 12, 0.6, 0.08, 0.6, 0.05);
            setPose("shockwave_charge", activeBoss.attackAnimationTicks(), -0.05);
        }, () -> {
            world.playSound(activeBoss.location(), Sound.ENTITY_GENERIC_EXPLODE, 1.0f, 0.65f);
            Location origin = activeBoss.location().clone().add(0.0, 0.08, 0.0);
            new Shockwave(origin, config.shockwaveDamage(), config.shockwaveSpeedBlocksPerSecond(),
                    config.shockwaveMaxRadius(), Particle.ELECTRIC_SPARK).runTaskTimer(plugin, 1L, 1L);
            if (remaining > 1) {
                continueAttack(() -> runArchaicShockwaveChain(config, remaining - 1,
                        Math.max(1, (int) Math.round(config.shockwaveChargeTicks() * 0.4))), 1L);
            } else {
                scheduleNextAttack(config.shockwaveCooldownTicks());
            }
        });
    }

    private void runWallAttack() {
        HallsBossType.ArchaicGuard config = activeBoss.type().archaicGuard();
        activeBoss.setLastAttack(Attack.WALLS);
        runWallChain(config, archaicWallCount(config));
    }

    private void runWallChain(HallsBossType.ArchaicGuard config, int remaining) {
        if (activeBoss == null || !activeBoss.active()) {
            return;
        }
        activeBoss.setAttackAnimationTicks(0);
        double rotation = random.nextDouble() * 360.0;
        double safeDegrees = activeBoss.enraged() ? config.enragedWallSafeDegrees() : config.normalWallSafeDegrees();
        new TimedAttack(config.wallChargeTicks(), () -> {
            if (activeBoss.attackAnimationTicks() % 4 == 1) {
                world.spawnParticle(Particle.EXPLOSION, activeBoss.location().clone().add(0.0, 2.2, 0.0),
                        2, 1.8, 1.1, 1.8, 0.0);
                renderWallWarning(rotation, safeDegrees, config.wallMaxRadius());
            }
            setPose("wall_charge", activeBoss.attackAnimationTicks(), 0.04);
        }, () -> {
            Location origin = activeBoss.location().clone().add(0.0, 0.12, 0.0);
            new WallWave(origin, config.wallDamage(), config.wallSpeedBlocksPerSecond(), config.wallMaxRadius(), rotation, safeDegrees)
                    .runTaskTimer(plugin, 1L, 1L);
            if (remaining > 1) {
                continueAttack(() -> runWallChain(config, remaining - 1), config.wallGapTicks());
            } else {
                scheduleNextAttack(config.wallCooldownTicks());
            }
        });
    }

    /** Marks the ground that the wall will cross, and shows the gaps in green. */
    private void renderWallWarning(double rotationDegrees, double safeDegrees, double maxRadius) {
        Location center = activeBoss.location().clone().add(0.0, 0.12, 0.0);
        for (double radius = 2.0; radius <= maxRadius; radius += 1.5) {
            for (double degrees : arcDegrees(radius, 1.1)) {
                Location point = pointAround(center, radius, degrees);
                if (isInsideArena(point) && !isSafeWallAngle(degrees, rotationDegrees, safeDegrees)) {
                    world.spawnParticle(Particle.DUST_PLUME, point, 1, 0.02, 0.02, 0.02, 0.0);
                }
            }
            for (double gap = 0.0; gap < 360.0; gap += 60.0) {
                Location point = pointAround(center, radius, rotationDegrees + gap);
                if (isInsideArena(point)) {
                    world.spawnParticle(Particle.HAPPY_VILLAGER, point, 1, 0.1, 0.05, 0.1, 0.0);
                }
            }
        }
    }

    /** Evenly spread angles for a circle; larger circles get more of them, so they have no holes. */
    private static double[] arcDegrees(double radius, double spacing) {
        int points = Math.max(16, (int) Math.ceil(Math.PI * 2.0 * radius / spacing));
        double[] degrees = new double[points];
        for (int i = 0; i < points; i++) {
            degrees[i] = 360.0 * i / points;
        }
        return degrees;
    }

    private static Location pointAround(Location center, double radius, double degrees) {
        double radians = Math.toRadians(degrees);
        return center.clone().add(Math.cos(radians) * radius, 0.0, Math.sin(radians) * radius);
    }

    private boolean isInsideArena(Location location) {
        // The cells leave out the outer rim of the room, where players can still stand.
        Set<HallsExplorationGenerator.Cell> cells = activeBoss.arenaCells();
        int x = location.getBlockX();
        int z = location.getBlockZ();
        return cells.isEmpty() || cells.contains(new HallsExplorationGenerator.Cell(x, z))
                || cells.contains(new HallsExplorationGenerator.Cell(x + 1, z))
                || cells.contains(new HallsExplorationGenerator.Cell(x - 1, z))
                || cells.contains(new HallsExplorationGenerator.Cell(x, z + 1))
                || cells.contains(new HallsExplorationGenerator.Cell(x, z - 1));
    }

    private void runArchaicSpawnAttack() {
        HallsBossType.ArchaicGuard config = activeBoss.type().archaicGuard();
        activeBoss.setLastAttack(Attack.SPAWN);
        activeBoss.setArchaicSpawnLockoutTicks(config.spawnLockoutTicks());
        activeBoss.setAttackAnimationTicks(0);
        new ArchaicSpawnSlam(config).runTaskTimer(plugin, 1L, 1L);
    }

    private void runRepositionAttack() {
        HallsBossType.ArchaicGuard config = activeBoss.type().archaicGuard();
        activeBoss.setLastAttack(Attack.REPOSITION);
        Location from = activeBoss.location().clone();
        Location target = randomBossArenaLocation(config.repositionRadius());
        PotionEffectType effect = activeBoss.enraged() ? PotionEffectType.WITHER : PotionEffectType.POISON;
        new RepositionMove(from, target, config, effect).runTaskTimer(plugin, 1L, 1L);
    }

    private void runCircleDashAttack() {
        HallsBossType.ArchaicGuard config = activeBoss.type().archaicGuard();
        activeBoss.setLastAttack(Attack.CIRCLE_DASH);
        Location from = activeBoss.location().clone();
        Location target = randomBossArenaLocation(config.circleDashRadius());
        if (target == null) {
            scheduleNextAttack(config.circleDashCooldownTicks());
            return;
        }
        Location control = circleDashControlPoint(from, target, config.circleDashRadius());
        PotionEffectType effect = activeBoss.enraged() ? PotionEffectType.WITHER : PotionEffectType.POISON;
        activeBoss.setAttackAnimationTicks(0);
        new TimedAttack(config.circleDashTelegraphTicks(), () -> {
            renderCircleDashPath(from, control, target, false);
            setPose("circle_dash", activeBoss.attackAnimationTicks(), 0.16);
        }, () -> new CircleDashMove(from, control, target, config, effect).runTaskTimer(plugin, 1L, 1L));
    }

    private void runTrapAttack() {
        HallsBossType.ArchaicGuard config = activeBoss.type().archaicGuard();
        if (bossTrapPredicate.test(activeBoss.location())) {
            scheduleNextAttack(config.trapCooldownTicks());
            return;
        }
        activeBoss.setLastAttack(Attack.TRAP);
        activeBoss.setAttackAnimationTicks(0);
        new TimedAttack(config.trapChargeTicks(), () -> {
            Location center = activeBoss.location().clone().add(0.0, 0.15, 0.0);
            world.spawnParticle(activeBoss.enraged() ? Particle.FLAME : Particle.DUST_PLUME,
                    center, 10, 0.75, 0.08, 0.75, 0.03);
            world.spawnParticle(Particle.CRIT, center, 4, 0.45, 0.06, 0.45, 0.01);
            setPose("trap", activeBoss.attackAnimationTicks(), -0.04);
        }, () -> {
            String trapId = activeBoss.enraged() ? config.enragedTrapId() : config.normalTrapId();
            boolean placed = trapPlacer.place(activeBoss.location(), trapId);
            Location center = activeBoss.location().clone().add(0.0, 0.15, 0.0);
            if (placed) {
                world.spawnParticle(Particle.BLOCK, center, 28, 0.45, 0.12, 0.45, Material.IRON_BLOCK.createBlockData());
                world.playSound(center, Sound.BLOCK_CHAIN_PLACE, 0.9f, activeBoss.enraged() ? 0.65f : 0.9f);
            }
            scheduleNextAttack(config.trapCooldownTicks());
        });
    }

    private void renderXBlastWarning(boolean damaging) {
        if (activeBoss == null) {
            return;
        }
        Location center = activeBoss.location().clone().add(0.0, 1.0, 0.0);
        if (!damaging && activeBoss.idleTicks() % 3 == 0) {
            renderXBlastEdges();
        }
        for (Vector axis : xBlastAxes()) {
            for (double distance = 1.0; distance <= 12.0; distance += 0.75) {
                Location positive = center.clone().add(axis.clone().multiply(distance));
                Location negative = center.clone().add(axis.clone().multiply(-distance));
                world.spawnParticle(damaging ? Particle.FLAME : Particle.DUST_PLUME, positive, 1, 0.08, 0.08, 0.08, 0.0);
                world.spawnParticle(damaging ? Particle.FLAME : Particle.DUST_PLUME, negative, 1, 0.08, 0.08, 0.08, 0.0);
            }
        }
    }

    /** Draws the borders of the beams on the ground. */
    private void renderXBlastEdges() {
        Location ground = activeBoss.location().clone().add(0.0, 0.12, 0.0);
        List<Vector> axes = xBlastAxes();
        for (int i = 0; i < 2; i++) {
            Vector side = axes.get(1 - i).clone().multiply(X_BLAST_HALF_WIDTH);
            for (double distance = -12.0; distance <= 12.0; distance += 0.8) {
                Location middle = ground.clone().add(axes.get(i).clone().multiply(distance));
                for (Location point : List.of(middle.clone().add(side), middle.clone().subtract(side))) {
                    if (Math.abs(distance) > bodyHalfWidth() && isInsideArena(point)) {
                        world.spawnParticle(Particle.CRIT, point, 1, 0.0, 0.0, 0.0, 0.0);
                    }
                }
            }
        }
    }

    private List<Vector> xBlastAxes() {
        if (activeBoss == null) {
            return List.of(new Vector(1.0, 0.0, 0.0), new Vector(0.0, 0.0, 1.0));
        }
        double radians = Math.toRadians(activeBoss.xBlastYaw());
        Vector first = new Vector(Math.cos(radians), 0.0, Math.sin(radians));
        Vector second = new Vector(-first.getZ(), 0.0, first.getX());
        return List.of(first, second);
    }

    private boolean isInsideXBlastBeam(Location playerLocation, Location center) {
        // Height is checked on its own; here it would make the beams narrower than they are drawn.
        Vector relative = playerLocation.toVector().subtract(center.toVector()).setY(0.0);
        for (Vector axis : xBlastAxes()) {
            double along = relative.dot(axis);
            if (Math.abs(along) <= 12.5
                    && relative.clone().subtract(axis.clone().multiply(along)).length() <= X_BLAST_HALF_WIDTH) {
                return true;
            }
        }
        return false;
    }

    private void fireXBlast(double damage) {
        renderXBlastWarning(true);
        world.playSound(activeBoss.location(), Sound.ENTITY_BLAZE_SHOOT, 1.2f, 0.7f);
        Location center = activeBoss.location().clone().add(0.0, 1.0, 0.0);
        for (Player player : alivePlayers()) {
            Location playerLocation = player.getLocation();
            if (Math.abs(playerLocation.getY() - center.getY()) <= 2.8 && isInsideXBlastBeam(playerLocation, center)) {
                damagePlayer(player, damage);
            }
        }
    }

    private void damagePlayer(Player player, double damage) {
        if (player == null || damage <= 0.0) {
            return;
        }
        playerDamageSink.accept(player, damage);
    }

    private void checkEnrage() {
        if (activeBoss == null || activeBoss.enraged() || activeBoss.health() > activeBoss.maxHealth() * enrageThreshold()) {
            return;
        }
        activeBoss.setEnraged(true);
        activeBoss.setAttackGeneration(activeBoss.attackGeneration() + 1);
        if (attackTask != null) {
            attackTask.cancel();
            attackTask = null;
        }
        removeAttackDisplays();
        updateHitboxSize();
        world.playSound(activeBoss.location(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1.3f, isArchaicGuard() ? 0.45f : 0.7f);
        for (UUID playerId : participants) {
            Player participant = Bukkit.getPlayer(playerId);
            if (participant != null && participant.getWorld().equals(world)) {
                participant.sendTitle(isArchaicGuard() ? "Ancient Protocol" : "Overdrive",
                        isArchaicGuard() ? "The guard vents corrupted fumes." : "The spawner overclocks.",
                        5, 45, 10);
            }
        }
        world.spawnParticle(isArchaicGuard() ? Particle.SCULK_SOUL : Particle.ELECTRIC_SPARK,
                activeBoss.location().clone().add(0.0, 2.3, 0.0), 100, 2.3, 1.7, 2.3, 0.08);
        new EnrageAnimation(activeBoss.type().overdrive()).runTaskTimer(plugin, 1L, 1L);
        scheduleNextAttackUnscaled(50L);
    }

    private double enrageThreshold() {
        if (isArchaicGuard()) {
            return activeBoss.type().archaicGuard().phaseThreshold();
        }
        return 0.5;
    }

    private void pruneBossMinions() {
        if (activeBoss == null) {
            return;
        }
        for (Map.Entry<UUID, String> entry : Map.copyOf(activeBoss.minions()).entrySet()) {
            Entity entity = Bukkit.getEntity(entry.getKey());
            if (entity != null && entity.isValid() && !entity.isDead()) {
                continue;
            }
            activeBoss.removeMinion(entry.getKey());
            activeBoss.startMinionCooldown(entry.getValue(), minionCooldownTicks(activeBoss.type().overdrive()));
        }
        if (activeBoss.enraged() && activeBoss.awaitingGroupClear() && !activeBoss.hasLivingMinions()) {
            activeBoss.setAwaitingGroupClear(false);
            activeBoss.setGroupCooldownTicks(minionCooldownTicks(activeBoss.type().overdrive()));
        }
    }

    private void tickBossMinionCooldowns() {
        if (activeBoss == null) {
            return;
        }
        activeBoss.tickMinionCooldowns();
        activeBoss.setGroupCooldownTicks(Math.max(0, activeBoss.groupCooldownTicks() - 1));
    }

    private void tickArchaicSpawnLockout() {
        if (activeBoss != null) {
            activeBoss.setArchaicSpawnLockoutTicks(Math.max(0, activeBoss.archaicSpawnLockoutTicks() - 1));
        }
    }

    private void tickSummonReadiness() {
        if (activeBoss == null) {
            return;
        }
        if (canSpawnMinions(activeBoss.type().overdrive())) {
            activeBoss.setSummonReadyTicks(activeBoss.summonReadyTicks() + 1);
        } else {
            activeBoss.setSummonReadyTicks(0);
        }
    }

    private boolean canSpawnMinions(HallsBossType.Overdrive config) {
        if (activeBoss == null || config.maxAliveMinions() <= 0) {
            return false;
        }
        if (activeBoss.hasLivingMinions() && activeBoss.minions().size() >= config.maxAliveMinions()) {
            return false;
        }
        if (activeBoss.enraged()) {
            return !activeBoss.awaitingGroupClear() && activeBoss.groupCooldownTicks() <= 0 && !activeBoss.hasLivingMinions();
        }
        return true;
    }

    private boolean canSpawnMonsterType(HallsBossType.Overdrive config, String monsterId) {
        if (activeBoss == null || activeBoss.minions().size() >= config.maxAliveMinions()) {
            return false;
        }
        return activeBoss.enraged() || activeBoss.minionCooldownTicks(normalizeId(monsterId)) <= 0;
    }

    private boolean bossIsShielded() {
        return activeBoss != null && !isArchaicGuard() && activeBoss.hasLivingMinions();
    }

    private int spawnCount(HallsBossType.Overdrive config) {
        int room = Math.max(0, config.maxAliveMinions() - activeBoss.minions().size());
        if (room <= 0) {
            return 0;
        }
        if (activeBoss.enraged()) {
            activeBoss.setAwaitingGroupClear(true);
            return room;
        }
        int rolled = config.minSpawnCount() + random.nextInt(config.maxSpawnCount() - config.minSpawnCount() + 1);
        return Math.min(room, rolled);
    }

    private int minionCooldownTicks(HallsBossType.Overdrive config) {
        int cooldown = config.minionRespawnCooldownTicks();
        if (activeBoss != null && activeBoss.enraged()) {
            cooldown = (int) Math.round(cooldown * config.lowHealthMinionCooldownMultiplier());
        }
        return Math.max(1, cooldown);
    }

    private int jumpChainCount(HallsBossType.Overdrive config) {
        int min = activeBoss != null && activeBoss.enraged() ? config.enragedShockwaveChainMin() : config.normalShockwaveChainMin();
        int max = activeBoss != null && activeBoss.enraged() ? config.enragedShockwaveChainMax() : config.normalShockwaveChainMax();
        return min + random.nextInt(max - min + 1);
    }

    private int archaicShockwaveCount(HallsBossType.ArchaicGuard config) {
        int min = activeBoss != null && activeBoss.enraged() ? config.enragedShockwaveMin() : config.normalShockwaveMin();
        int max = activeBoss != null && activeBoss.enraged() ? config.enragedShockwaveMax() : config.normalShockwaveMax();
        return min + random.nextInt(max - min + 1);
    }

    private int archaicWallCount(HallsBossType.ArchaicGuard config) {
        int min = activeBoss != null && activeBoss.enraged() ? config.enragedWallMin() : config.normalWallMin();
        int max = activeBoss != null && activeBoss.enraged() ? config.enragedWallMax() : config.normalWallMax();
        return min + random.nextInt(max - min + 1);
    }

    private Player missileVictim() {
        List<Player> players = alivePlayers();
        return players.isEmpty() ? null : players.get(random.nextInt(players.size()));
    }

    private boolean isFighting(Player player) {
        return player.isOnline() && player.getWorld().equals(world) && aliveParticipantPredicate.test(player.getUniqueId());
    }

    private Location groundBelow(Location location) {
        Location ground = location.clone();
        ground.setY(activeBoss.location().getY());
        return ground;
    }

    private Location randomBossArenaLocation(double radius) {
        if (activeBoss == null) {
            return null;
        }
        List<HallsExplorationGenerator.Cell> candidates = new ArrayList<>();
        double maxDistanceSquared = radius * radius;
        for (HallsExplorationGenerator.Cell cell : activeBoss.arenaCells()) {
            Location center = arenaCellLocation(cell);
            double distanceSquared = horizontalDistanceSquared(center, activeBoss.location());
            if (distanceSquared >= 4.0 && distanceSquared <= maxDistanceSquared && isBossArenaCellClear(cell)) {
                candidates.add(cell);
            }
        }
        if (!candidates.isEmpty()) {
            return arenaCellLocation(candidates.get(random.nextInt(candidates.size())));
        }
        return nearestSafeArenaLocation(activeBoss.location(), radius);
    }

    private Location nearestSafeArenaLocation(Location around, double radius) {
        if (activeBoss == null || around == null) {
            return null;
        }
        HallsExplorationGenerator.Cell best = null;
        double bestDistance = Double.MAX_VALUE;
        double maxDistanceSquared = radius * radius;
        for (HallsExplorationGenerator.Cell cell : activeBoss.arenaCells()) {
            if (!isBossArenaCellClear(cell)) {
                continue;
            }
            Location center = arenaCellLocation(cell);
            double distanceSquared = horizontalDistanceSquared(center, around);
            if (distanceSquared <= maxDistanceSquared && distanceSquared < bestDistance) {
                bestDistance = distanceSquared;
                best = cell;
            }
        }
        return best == null ? activeBoss.location().clone() : arenaCellLocation(best);
    }

    private Location randomSafeArenaLocationNear(Location around, double minRadius, double maxRadius) {
        List<HallsExplorationGenerator.Cell> candidates = new ArrayList<>();
        for (HallsExplorationGenerator.Cell cell : activeBoss.arenaCells()) {
            if (!isBossArenaCellClear(cell)) {
                continue;
            }
            double distance = Math.sqrt(horizontalDistanceSquared(arenaCellLocation(cell), around));
            if (distance >= minRadius && distance <= maxRadius) {
                candidates.add(cell);
            }
        }
        if (!candidates.isEmpty()) {
            return arenaCellLocation(candidates.get(random.nextInt(candidates.size())));
        }
        return nearestSafeArenaLocation(around, maxRadius);
    }

    private boolean isBossArenaCellClear(HallsExplorationGenerator.Cell cell) {
        if (activeBoss == null || activeBoss.arenaCells().isEmpty()) {
            return true;
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (!activeBoss.arenaCells().contains(new HallsExplorationGenerator.Cell(cell.x() + dx, cell.z() + dz))) {
                    return false;
                }
            }
        }
        return true;
    }

    private Location arenaCellLocation(HallsExplorationGenerator.Cell cell) {
        return new Location(world, cell.x() + 0.5, activeBoss.location().getY(), cell.z() + 0.5);
    }

    private double horizontalDistanceSquared(Location first, Location second) {
        double dx = first.getX() - second.getX();
        double dz = first.getZ() - second.getZ();
        return dx * dx + dz * dz;
    }

    private float yawToward(Location from, Location to) {
        if (from == null || to == null) {
            return activeBoss == null ? 0.0f : activeBoss.yaw();
        }
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        if (dx * dx + dz * dz < 0.0001) {
            return activeBoss == null ? 0.0f : activeBoss.yaw();
        }
        return (float) Math.toDegrees(Math.atan2(dx, -dz));
    }

    /** Turns by a limited step per tick instead of snapping to the new direction. */
    private void turnToward(Location target) {
        double difference = Math.IEEEremainder(yawToward(activeBoss.location(), target) - activeBoss.yaw(), 360.0);
        activeBoss.setYaw(activeBoss.yaw() + (float) Math.max(-MAX_TURN_DEGREES, Math.min(MAX_TURN_DEGREES, difference)));
    }

    static double smooth(double progress) {
        double clamped = Math.max(0.0, Math.min(1.0, progress));
        return clamped * clamped * (3.0 - 2.0 * clamped);
    }

    private Location circleDashControlPoint(Location from, Location target, double radius) {
        Vector chord = target.toVector().subtract(from.toVector());
        if (chord.lengthSquared() < 0.01) {
            return from.clone().add(radius, 0.0, 0.0);
        }
        Vector perpendicular = new Vector(-chord.getZ(), 0.0, chord.getX()).normalize();
        if (random.nextBoolean()) {
            perpendicular.multiply(-1.0);
        }
        double arc = Math.max(2.0, Math.min(radius, chord.length() * 0.65));
        Location control = from.clone().add(chord.multiply(0.5)).add(perpendicular.multiply(arc));
        return nearestSafeArenaLocation(control, Math.max(2.0, radius));
    }

    private Location bezier(Location from, Location control, Location target, double progress) {
        double inverse = 1.0 - progress;
        double x = inverse * inverse * from.getX() + 2.0 * inverse * progress * control.getX() + progress * progress * target.getX();
        double y = inverse * inverse * from.getY() + 2.0 * inverse * progress * control.getY() + progress * progress * target.getY();
        double z = inverse * inverse * from.getZ() + 2.0 * inverse * progress * control.getZ() + progress * progress * target.getZ();
        return new Location(world, x, y, z);
    }

    private void renderCircleDashPath(Location from, Location control, Location target, boolean moving) {
        Particle particle = moving ? Particle.FLAME : Particle.DUST_PLUME;
        for (double progress = 0.0; progress <= 1.0; progress += 0.055) {
            Location point = bezier(from, control, target, progress).add(0.0, 0.16, 0.0);
            world.spawnParticle(particle, point, moving ? 2 : 1, 0.05, 0.04, 0.05, 0.0);
        }
    }

    private void halveMonsterHealth(UUID minionId) {
        Entity entity = Bukkit.getEntity(minionId);
        if (entity instanceof org.bukkit.entity.LivingEntity living) {
            org.bukkit.attribute.AttributeInstance maxHealth = living.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
            if (maxHealth != null) {
                double next = Math.max(1.0, maxHealth.getBaseValue() * 0.5);
                maxHealth.setBaseValue(next);
                living.setHealth(Math.min(living.getHealth(), next));
            }
        }
    }

    private boolean isSafeWallAngle(double angleDegrees, double rotationDegrees, double safeDegrees) {
        double normalized = Math.floorMod((int) Math.round(angleDegrees - rotationDegrees), 360);
        double segment = normalized % 60.0;
        double distance = Math.min(segment, 60.0 - segment);
        return distance <= safeDegrees * 0.5;
    }

    private List<Player> alivePlayers() {
        List<Player> players = new ArrayList<>();
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.getWorld().equals(world) && aliveParticipantPredicate.test(playerId)) {
                players.add(player);
            }
        }
        return players;
    }

    private void sealEntrance() {
        if (activeBoss == null || activeBoss.seal() == null) {
            return;
        }
        DoorSeal seal = activeBoss.seal();
        for (int x = seal.minX(); x <= seal.maxX(); x++) {
            for (int y = seal.y(); y <= seal.y() + 3; y++) {
                for (int z = seal.minZ(); z <= seal.maxZ(); z++) {
                    blockSetter.setBlock(x, y, z, seal.material(), null);
                }
            }
        }
        world.spawnParticle(Particle.SMOKE, seal.center(world), 60, 1.5, 1.2, 0.3, 0.04);
        world.playSound(seal.center(world), Sound.BLOCK_IRON_DOOR_CLOSE, 1.0f, 0.55f);
    }

    private void openEntrance(DoorSeal seal) {
        if (seal == null) {
            return;
        }
        for (int x = seal.minX(); x <= seal.maxX(); x++) {
            for (int y = seal.y(); y <= seal.y() + 3; y++) {
                for (int z = seal.minZ(); z <= seal.maxZ(); z++) {
                    blockSetter.setBlock(x, y, z, Material.AIR, null);
                }
            }
        }
        world.spawnParticle(Particle.ELECTRIC_SPARK, seal.center(world), 70, 1.5, 1.0, 0.35, 0.05);
        world.playSound(seal.center(world), Sound.BLOCK_IRON_DOOR_OPEN, 1.0f, 0.8f);
    }

    private List<HallsBossType.DisplayPart> displayParts(HallsBossType type) {
        return !type.itemModel().isBlank() || type.displayParts().isEmpty()
                ? List.of(new HallsBossType.DisplayPart("core", HallsModelPart.block(type.displayMaterial(), 5.0), 0.0))
                : type.displayParts();
    }

    private List<UUID> spawnDisplays(HallsBossType type, Location location) {
        List<UUID> ids = new ArrayList<>();
        for (HallsBossType.DisplayPart part : displayParts(type)) {
            ids.add(spawnPart(type, location, part.model(), !type.itemModel().isBlank(), activeBoss.scaleMultiplier()));
        }
        return ids;
    }

    private List<UUID> spawnTotem(HallsBossType type, Location location) {
        List<UUID> ids = new ArrayList<>();
        for (HallsModelPart part : type.totemParts()) {
            ids.add(spawnPart(type, location, part, false, 1.0));
        }
        return ids;
    }

    private UUID spawnPart(HallsBossType type, Location location, HallsModelPart part, boolean itemModel, double scale) {
        Display display = itemModel
                ? world.spawn(location, ItemDisplay.class, entity -> entity.setItemStack(bossItem(type)))
                : world.spawn(location, BlockDisplay.class, entity -> entity.setBlock(blockData(part)));
        display.setBillboard(Display.Billboard.FIXED);
        display.setPersistent(false);
        display.setTeleportDuration(DISPLAY_SMOOTHING_TICKS);
        display.setTransformation(partTransformation(part, itemModel, AnimationPose.IDENTITY, scale, 0.0));
        display.addScoreboardTag(BOSS_TAG);
        return display.getUniqueId();
    }

    private static org.bukkit.block.data.BlockData blockData(HallsModelPart part) {
        try {
            return part.material().createBlockData(part.blockData().isBlank() ? "" : "[" + part.blockData() + "]");
        } catch (IllegalArgumentException ex) {
            return part.material().createBlockData();
        }
    }

    private static ItemStack bossItem(HallsBossType type) {
        ItemStack stack = new ItemStack(type.displayMaterial());
        ItemMeta meta = stack.getItemMeta();
        NamespacedKey model = NamespacedKey.fromString(type.itemModel());
        if (meta != null && model != null) {
            meta.setItemModel(model);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    /**
     * Where a part sits in the boss. All parts are at the same place in the world, the middle of the boss, and turn
     * with the yaw of their entity. That way the client turns them all around the same axis, and they cannot come apart
     * while it moves them.
     */
    private static Transformation partTransformation(HallsModelPart part, boolean itemModel, AnimationPose pose, double scale, double lift) {
        double width = part.scaleX() * pose.scaleX() * scale;
        double height = part.scaleY() * pose.scaleY() * scale;
        double depth = part.scaleZ() * pose.scaleZ() * scale;
        Vector3f middle = new Vector3f((float) (part.offsetX() * scale),
                (float) ((part.offsetY() + part.scaleY() * 0.5) * scale + lift), (float) (part.offsetZ() * scale));
        Quaternionf rotation = HallsDisplayTransforms.partRotation(part);
        if (itemModel) {
            return new Transformation(middle, rotation, new Vector3f((float) width, (float) height, (float) depth), new Quaternionf());
        }
        // Blocks start in their corner, items are already centered.
        Transformation centered = HallsDisplayTransforms.centeredBlock(width, height, depth, rotation);
        return new Transformation(middle.add(centered.getTranslation()), rotation, centered.getScale(), new Quaternionf());
    }

    /** Sets what the boss does this tick. It is drawn once per tick by {@link #tick()}; without a pose it idles. */
    private void setPose(String animationId, int tick, double height) {
        if (activeBoss == null) {
            return;
        }
        activeBoss.setAttackPose(new Pose(animationId, tick, height));
        playAnimationSounds(activeBoss.type(), animationId, tick);
    }

    private void renderPose(Pose requested) {
        activeBoss.setDrawnHeight(requested.height());
        float yaw = activeBoss.yaw();
        Vector jolt = activeBoss.takeJolt();
        double visualHeight = isArchaicGuard() ? requested.height() + archaicGuardVisualBob(activeBoss.idleTicks()) : requested.height();
        updateHitboxPosition(requested.height());
        List<HallsBossType.DisplayPart> parts = displayParts(activeBoss.type());
        boolean itemModel = !activeBoss.type().itemModel().isBlank();
        HallsBossType.Animation animation = activeBoss.type().animations().get(requested.animationId());
        float baseYaw = isArchaicGuard() || animation == null || animation.applyBaseYaw() ? yaw : 0.0f;
        double scale = activeBoss.scaleMultiplier();
        // The lowest part never goes into the floor.
        double lowest = 0.02 - parts.stream().mapToDouble(part -> part.model().offsetY()).min().orElse(0.0) * scale;
        int index = 0;
        for (UUID displayId : activeBoss.displayIds()) {
            HallsBossType.DisplayPart part = parts.get(Math.min(index++, parts.size() - 1));
            if (!(Bukkit.getEntity(displayId) instanceof Display display)) {
                continue;
            }
            AnimationPose pose = animationPose(activeBoss.type(), requested.animationId(), part.id(), requested.tick());
            double yawOffset = pose.yawOffset() + part.spin() * activeBoss.idleTicks();
            Vector offset = new Vector(pose.offsetX(), 0.0, pose.offsetZ()).rotateAroundY(Math.toRadians(-baseYaw)).add(jolt);
            Location location = activeBoss.location().clone().add(offset);
            location.setY(activeBoss.location().getY() + Math.max(lowest, visualHeight + pose.offsetY()));
            location.setYaw((float) ((baseYaw - yawOffset) % 360.0));
            location.setPitch(0.0f);
            display.teleport(location);
            HallsDisplayTransforms.transformSmoothly(display, partTransformation(part.model(), itemModel, pose, scale, 0.0), DISPLAY_SMOOTHING_TICKS);
        }
    }

    private double archaicGuardVisualBob(int tick) {
        return Math.sin(tick / 7.0) * 0.08;
    }

    private AnimationPose animationPose(HallsBossType type, String animationId, String partId, int tick) {
        HallsBossType.Animation animation = type.animations().get(animationId);
        if (animation == null) {
            return AnimationPose.IDENTITY;
        }
        AnimationPose global = interpolate(animation.frames(), animation.loop(), tick);
        List<HallsBossType.Keyframe> partFrames = animation.partFrames().get(normalizeId(partId));
        if (partFrames == null || partFrames.isEmpty()) {
            return global;
        }
        return global.plus(interpolate(partFrames, animation.loop(), tick));
    }

    private AnimationPose interpolate(List<HallsBossType.Keyframe> frames, boolean loop, int tick) {
        if (frames == null || frames.isEmpty()) {
            return AnimationPose.IDENTITY;
        }
        int adjustedTick = Math.max(0, tick);
        HallsBossType.Keyframe lastFrame = frames.getLast();
        if (loop && lastFrame.tick() > 0) {
            adjustedTick %= lastFrame.tick();
        }
        HallsBossType.Keyframe previous = frames.getFirst();
        HallsBossType.Keyframe next = frames.getLast();
        for (HallsBossType.Keyframe frame : frames) {
            if (frame.tick() <= adjustedTick) {
                previous = frame;
            }
            if (frame.tick() >= adjustedTick) {
                next = frame;
                break;
            }
        }
        if (previous == next || next.tick() <= previous.tick()) {
            return AnimationPose.from(previous);
        }
        double progress = (adjustedTick - previous.tick()) / (double) (next.tick() - previous.tick());
        return AnimationPose.lerp(previous, next, progress);
    }

    private void playAnimationSounds(HallsBossType type, String animationId, int tick) {
        if (type == null || activeBoss == null || animationId.isBlank()) {
            return;
        }
        HallsBossType.Animation animation = type.animations().get(animationId);
        if (animation == null) {
            return;
        }
        playFrameSounds(animation.frames(), animation.loop(), tick);
    }

    private void playFrameSounds(List<HallsBossType.Keyframe> frames, boolean loop, int tick) {
        if (frames == null || frames.isEmpty()) {
            return;
        }
        int adjustedTick = tick <= 1 ? 0 : tick;
        HallsBossType.Keyframe lastFrame = frames.getLast();
        if (loop && lastFrame.tick() > 0) {
            adjustedTick %= lastFrame.tick();
        }
        for (HallsBossType.Keyframe frame : frames) {
            if (frame.tick() == adjustedTick && !frame.sounds().isEmpty()) {
                Location location = activeBoss.location().clone().add(0.0, 2.5, 0.0);
                for (HallsBossType.SoundCue sound : frame.sounds()) {
                    world.playSound(location, sound.sound(), sound.volume(), sound.pitch());
                }
                return;
            }
        }
    }

    private void refreshBossBarPlayers() {
        if (bossBar == null) {
            return;
        }
        for (Player player : bossBar.getPlayers()) {
            if (!participants.contains(player.getUniqueId()) || !player.getWorld().equals(world)) {
                bossBar.removePlayer(player);
            }
        }
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.getWorld().equals(world) && !bossBar.getPlayers().contains(player)) {
                bossBar.addPlayer(player);
            }
        }
    }

    private void updateBossBar() {
        if (activeBoss == null || bossBar == null) {
            return;
        }
        boolean shielded = bossIsShielded();
        bossBar.setProgress(Math.max(0.0, Math.min(1.0, activeBoss.health() / activeBoss.maxHealth())));
        bossBar.setColor(shielded ? BarColor.WHITE : BarColor.RED);
        String shield = shielded ? " - Shielded (" + activeBoss.minions().size() + " left)" : "";
        bossBar.setTitle(activeBoss.type().name() + " " + Math.max(0, (int) Math.ceil(activeBoss.health())) + " HP" + shield);
    }

    private void updateHitboxSize() {
        if (activeBoss == null) {
            return;
        }
        Entity hitbox = Bukkit.getEntity(activeBoss.hitboxId());
        if (hitbox instanceof Interaction interaction) {
            setHitboxSize(interaction, activeBoss.type(), activeBoss.scaleMultiplier());
        }
    }

    private void updateHitboxPosition(double height) {
        Entity hitbox = Bukkit.getEntity(activeBoss.hitboxId());
        if (hitbox != null) {
            hitbox.teleport(activeBoss.location().clone().add(
                    0.0, activeBoss.type().hitboxYOffset() * activeBoss.scaleMultiplier() + height, 0.0));
        }
        if (activeBoss.body() != null) {
            activeBoss.body().setScale(activeBoss.scaleMultiplier());
            activeBoss.body().moveTo(activeBoss.location().clone().add(0.0, Math.max(0.0, height), 0.0));
        }
    }

    private void setHitboxSize(Interaction entity, HallsBossType type, double scaleMultiplier) {
        entity.setInteractionWidth((float) Math.max(0.5, type.hitboxWidth() * scaleMultiplier + HITBOX_MARGIN));
        entity.setInteractionHeight((float) Math.max(0.5, type.hitboxHeight() * scaleMultiplier));
    }

    /** A short glow confirms every hit that counted. */
    private void updateHitFlash() {
        int ticks = activeBoss.hitFlashTicks();
        boolean glowing = ticks > 0;
        activeBoss.setHitFlashTicks(Math.max(0, ticks - 1));
        for (UUID displayId : activeBoss.displayIds()) {
            Entity display = Bukkit.getEntity(displayId);
            if (display != null && display.isGlowing() != glowing) {
                display.setGlowing(glowing);
            }
        }
    }

    private String weightedMonster(Map<String, Integer> pool) {
        if (pool.isEmpty()) {
            return "zombie";
        }
        int total = pool.values().stream().mapToInt(Integer::intValue).sum();
        int roll = random.nextInt(Math.max(1, total));
        for (Map.Entry<String, Integer> entry : pool.entrySet()) {
            roll -= entry.getValue();
            if (roll < 0) {
                return entry.getKey();
            }
        }
        return pool.keySet().iterator().next();
    }

    private void cancelTasks() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        if (attackTask != null) {
            attackTask.cancel();
            attackTask = null;
        }
        if (defeatedOpenTask != null) {
            defeatedOpenTask.cancel();
            defeatedOpenTask = null;
        }
    }

    private static String normalizeId(String value) {
        return value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT).replace('-', '_').replace(' ', '_');
    }

    interface BlockSetter {
        void setBlock(int x, int y, int z, Material material, BlockFace facing);
    }

    interface MinionSpawner {
        UUID spawn(String monsterId, Location location);
    }

    interface BossDropper {
        void drop(Location location, int randomScrap);
    }

    interface TrapPlacer {
        boolean place(Location location, String trapId);
    }

    record DoorSeal(int minX, int maxX, int y, int minZ, int maxZ, Material material) {
        private boolean contains(Location location) {
            return location.getBlockX() >= minX && location.getBlockX() <= maxX
                    && location.getBlockZ() >= minZ && location.getBlockZ() <= maxZ;
        }

        Location center(World world) {
            return new Location(world, (minX + maxX) / 2.0 + 0.5, y + 1.5, (minZ + maxZ) / 2.0 + 0.5);
        }
    }

    private enum Attack {
        SPAWN,
        JUMP,
        X_BLAST,
        MISSILE,
        WALLS,
        REPOSITION,
        CIRCLE_DASH,
        TRAP
    }

    private final class TimedAttack implements Runnable {
        private final int durationTicks;
        private final Runnable tickAction;
        private final Runnable finishedAction;
        private final int generation;
        private int ticks;
        private BukkitTask task;

        private TimedAttack(int durationTicks, Runnable tickAction, Runnable finishedAction) {
            this.durationTicks = Math.max(1, durationTicks);
            this.tickAction = tickAction;
            this.finishedAction = finishedAction;
            this.generation = activeBoss == null ? 0 : activeBoss.attackGeneration();
            this.task = Bukkit.getScheduler().runTaskTimer(plugin, this, 1L, 1L);
        }

        @Override
        public void run() {
            if (activeBoss == null || !activeBoss.active() || activeBoss.attackGeneration() != generation) {
                task.cancel();
                return;
            }
            if (ticks++ < durationTicks) {
                activeBoss.setAttackAnimationTicks(activeBoss.attackAnimationTicks() + 1);
                tickAction.run();
                return;
            }
            task.cancel();
            finishedAction.run();
        }
    }

    private final class JumpSlam extends org.bukkit.scheduler.BukkitRunnable {
        private final HallsBossType.Overdrive config;
        private final int remaining;
        private final int generation;
        private int ticks;

        private JumpSlam(HallsBossType.Overdrive config, int remaining) {
            this.config = config;
            this.remaining = remaining;
            this.generation = activeBoss.attackGeneration();
        }

        @Override
        public void run() {
            if (activeBoss == null || !activeBoss.active() || activeBoss.attackGeneration() != generation) {
                cancel();
                return;
            }
            ticks++;
            if (ticks <= 10) {
                setPose("jump_rise", ticks, 3.0 * (1.0 - Math.pow(1.0 - ticks / 10.0, 2.0)));
                return;
            }
            if (ticks <= 18) {
                setPose("jump_fall", ticks - 10, 3.0 * (1.0 - Math.pow((ticks - 10) / 8.0, 2.0)));
                return;
            }
            world.playSound(activeBoss.location(), Sound.ENTITY_GENERIC_EXPLODE, 1.0f, activeBoss.enraged() ? 0.45f : 0.55f);
            Location origin = activeBoss.location().clone().add(0.0, 0.08, 0.0);
            world.spawnParticle(Particle.BLOCK, origin, 50, 1.6, 0.1, 1.6, Material.DEEPSLATE_BRICKS.createBlockData());
            new Shockwave(origin, config.shockwaveDamage(), config.shockwaveSpeedBlocksPerSecond(), 13.0, Particle.DUST_PLUME)
                    .runTaskTimer(plugin, 1L, 1L);
            if (remaining > 1) {
                continueAttack(() -> runJumpChain(config, remaining - 1), 12L);
            } else {
                scheduleNextAttack(config.jumpCooldownTicks());
            }
            cancel();
        }
    }

    /**
     * A circle that runs outward through the arena. It moves every tick, is drawn every second one and ends at the walls
     * or when the boss gets enraged.
     */
    private abstract class GroundWave extends org.bukkit.scheduler.BukkitRunnable {
        final Location center;
        private final double damage;
        private final double step;
        private final double maxRadius;
        private final ActiveBoss boss = activeBoss;
        private final int generation = activeBoss.attackGeneration();
        private final Set<UUID> hit = new java.util.HashSet<>();
        private double radius = 1.0;
        private int ticks;

        private GroundWave(Location center, double damage, double speedBlocksPerSecond, double maxRadius) {
            this.center = center;
            this.damage = damage;
            this.step = Math.max(0.025, speedBlocksPerSecond / 20.0);
            this.maxRadius = Math.max(1.0, maxRadius);
        }

        /** Draws one point of the wave. */
        abstract void draw(Location point);

        /** Whether the wave has no wall in this direction. */
        abstract boolean isGap(double degrees);

        abstract boolean avoids(Player player);

        @Override
        public void run() {
            if (activeBoss != boss || boss.attackGeneration() != generation) {
                cancel();
                return;
            }
            if (ticks++ % 2 == 0 && !drawCircle()) {
                cancel();
                return;
            }
            for (Player player : alivePlayers()) {
                double dx = player.getLocation().getX() - center.getX();
                double dz = player.getLocation().getZ() - center.getZ();
                if (Math.abs(Math.hypot(dx, dz) - radius) <= WAVE_HIT_DISTANCE
                        && !hit.contains(player.getUniqueId())
                        && !isGap(Math.toDegrees(Math.atan2(dz, dx)))
                        && !avoids(player)) {
                    hit.add(player.getUniqueId());
                    damagePlayer(player, damage);
                }
            }
            radius += step;
            if (radius > maxRadius) {
                cancel();
            }
        }

        private boolean drawCircle() {
            boolean anyInside = false;
            for (double degrees : arcDegrees(radius, 0.5)) {
                Location point = pointAround(center, radius, degrees);
                if (!isInsideArena(point)) {
                    continue;
                }
                anyInside = true;
                if (!isGap(degrees)) {
                    draw(point);
                }
            }
            return anyInside;
        }
    }

    /** Low; players jump over it. */
    private final class Shockwave extends GroundWave {
        private final Particle particle;

        private Shockwave(Location center, double damage, double speedBlocksPerSecond, double maxRadius, Particle particle) {
            super(center, damage, speedBlocksPerSecond, maxRadius);
            this.particle = particle;
        }

        @Override
        void draw(Location point) {
            world.spawnParticle(particle, point, 1, 0.015, 0.015, 0.015, 0.0);
        }

        @Override
        boolean isGap(double degrees) {
            return false;
        }

        @Override
        boolean avoids(Player player) {
            return player.getLocation().getY() - center.getY() > WAVE_JUMP_HEIGHT;
        }
    }

    /** As tall as a player, so that it does not look like something to jump over; the way through is a gap. */
    private final class WallWave extends GroundWave {
        private final double rotationDegrees;
        private final double safeDegrees;

        private WallWave(Location center, double damage, double speedBlocksPerSecond, double maxRadius, double rotationDegrees, double safeDegrees) {
            super(center, damage, speedBlocksPerSecond, maxRadius);
            this.rotationDegrees = rotationDegrees;
            this.safeDegrees = safeDegrees;
        }

        @Override
        void draw(Location point) {
            for (double height = 0.1; height < 2.6; height += 0.8) {
                world.spawnParticle(Particle.FLAME, point.clone().add(0.0, height, 0.0), 1, 0.02, 0.05, 0.02, 0.0);
            }
        }

        @Override
        boolean isGap(double degrees) {
            return isSafeWallAngle(degrees, rotationDegrees, safeDegrees);
        }

        @Override
        boolean avoids(Player player) {
            return false;
        }
    }

    private final class RepositionMove extends org.bukkit.scheduler.BukkitRunnable {
        private final Location from;
        private final Location target;
        private final HallsBossType.ArchaicGuard config;
        private final PotionEffectType effect;
        private final int generation;
        private int ticks;

        private RepositionMove(Location from, Location target, HallsBossType.ArchaicGuard config, PotionEffectType effect) {
            this.from = from == null ? activeBoss.location().clone() : from;
            this.target = target == null ? activeBoss.location().clone() : target;
            this.config = config;
            this.effect = effect;
            this.generation = activeBoss == null ? 0 : activeBoss.attackGeneration();
        }

        @Override
        public void run() {
            if (activeBoss == null || !activeBoss.active() || activeBoss.attackGeneration() != generation) {
                cancel();
                return;
            }
            ticks++;
            double progress = Math.min(1.0, ticks / (double) config.repositionTicks());
            double eased = smooth(progress);
            if (ticks % 3 == 1) {
                // Shows where it is going to land.
                renderRing(target.clone().add(0.0, 0.15, 0.0), bodyHalfWidth(), Particle.ELECTRIC_SPARK);
            }
            activeBoss.location().setX(from.getX() + (target.getX() - from.getX()) * eased);
            activeBoss.location().setY(from.getY() + (target.getY() - from.getY()) * eased);
            activeBoss.location().setZ(from.getZ() + (target.getZ() - from.getZ()) * eased);
            turnToward(target);
            setPose("reposition", ticks, 0.18);
            Location cloud = activeBoss.location().clone().add(0.0, 0.1, 0.0);
            if (ticks == 1 || ticks % 10 == 0) {
                HallsPoisonClouds.spawn(plugin, world, null, cloud, config.cloudRadius(), config.cloudDurationTicks(), 10,
                        effect, config.cloudEffectTicks(), 0, 0.0,
                        living -> living instanceof Player player
                                && participants.contains(player.getUniqueId())
                                && aliveParticipantPredicate.test(player.getUniqueId()));
            }
            if (ticks >= config.repositionTicks()) {
                world.playSound(activeBoss.location(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 0.75f);
                scheduleNextAttack(config.repositionCooldownTicks());
                cancel();
            }
        }
    }

    private final class CircleDashMove extends org.bukkit.scheduler.BukkitRunnable {
        private final Location from;
        private final Location control;
        private final Location target;
        private final HallsBossType.ArchaicGuard config;
        private final PotionEffectType effect;
        private final int generation;
        private int ticks;

        private CircleDashMove(Location from,
                               Location control,
                               Location target,
                               HallsBossType.ArchaicGuard config,
                               PotionEffectType effect) {
            this.from = from == null ? activeBoss.location().clone() : from;
            this.control = control == null ? this.from.clone() : control;
            this.target = target == null ? this.from.clone() : target;
            this.config = config;
            this.effect = effect;
            this.generation = activeBoss == null ? 0 : activeBoss.attackGeneration();
        }

        @Override
        public void run() {
            if (activeBoss == null || !activeBoss.active() || activeBoss.attackGeneration() != generation) {
                cancel();
                return;
            }
            ticks++;
            double progress = Math.min(1.0, ticks / (double) config.circleDashTicks());
            Location next = bezier(from, control, target, progress);
            turnToward(next);
            activeBoss.location().setX(next.getX());
            activeBoss.location().setY(next.getY());
            activeBoss.location().setZ(next.getZ());
            if (ticks % 3 == 1) {
                renderCircleDashPath(from, control, target, true);
            }
            setPose("circle_dash", ticks, 0.2);
            if (ticks == 1 || ticks % 8 == 0) {
                HallsPoisonClouds.spawn(plugin, world, null, activeBoss.location().clone().add(0.0, 0.1, 0.0),
                        config.cloudRadius(), config.cloudDurationTicks(), 10,
                        effect, config.cloudEffectTicks(), 0, 0.0,
                        living -> living instanceof Player player
                                && participants.contains(player.getUniqueId())
                                && aliveParticipantPredicate.test(player.getUniqueId()));
            }
            if (ticks >= config.circleDashTicks()) {
                world.playSound(activeBoss.location(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.95f, 0.65f);
                scheduleNextAttack(config.circleDashCooldownTicks());
                cancel();
            }
        }
    }

    private final class ArchaicSpawnSlam extends org.bukkit.scheduler.BukkitRunnable {
        private final HallsBossType.ArchaicGuard config;
        private final int generation;
        private int ticks;

        private ArchaicSpawnSlam(HallsBossType.ArchaicGuard config) {
            this.config = config;
            this.generation = activeBoss == null ? 0 : activeBoss.attackGeneration();
        }

        @Override
        public void run() {
            if (activeBoss == null || !activeBoss.active() || activeBoss.attackGeneration() != generation) {
                cancel();
                return;
            }
            ticks++;
            int riseTicks = config.spawnRiseTicks();
            int fallTicks = Math.max(4, riseTicks / 2);
            int impactTick = riseTicks + SLAM_HANG_TICKS + fallTicks;
            double height;
            if (ticks <= riseTicks) {
                height = SLAM_HEIGHT * smooth(ticks / (double) riseTicks);
                world.spawnParticle(Particle.CLOUD, activeBoss.location().clone().add(0.0, 0.2, 0.0),
                        8, 1.3, 0.08, 1.3, 0.03);
            } else if (ticks <= riseTicks + SLAM_HANG_TICKS) {
                height = SLAM_HEIGHT;
            } else if (ticks <= impactTick) {
                // It usually hovers; for the impact it goes down to the floor.
                double progress = (ticks - riseTicks - SLAM_HANG_TICKS) / (double) fallTicks;
                height = SLAM_HEIGHT - (SLAM_HEIGHT + HOVER_HEIGHT) * progress * progress;
            } else {
                height = -HOVER_HEIGHT * (1.0 - smooth((ticks - impactTick) / (double) SLAM_RECOVERY_TICKS));
            }
            setPose("spawn_slam", ticks, height);
            if (ticks == impactTick) {
                spawnArchaicGuardAdds();
            }
            if (ticks >= impactTick + SLAM_RECOVERY_TICKS) {
                scheduleNextAttack(config.spawnCooldownTicks());
                cancel();
            }
        }

        private void spawnArchaicGuardAdds() {
            Location crash = activeBoss.location().clone().add(0.0, 0.2, 0.0);
            world.spawnParticle(Particle.EXPLOSION, crash, 3, 1.7, 0.35, 1.7, 0.0);
            world.spawnParticle(Particle.BLOCK, crash, 80, 2.0, 0.25, 2.0, Material.DEEPSLATE_BRICKS.createBlockData());
            world.playSound(crash, Sound.ENTITY_IRON_GOLEM_ATTACK, 1.25f, 0.5f);
            world.playSound(crash, Sound.ENTITY_GENERIC_EXPLODE, 0.9f, 0.7f);
            int count = config.minSpawnCount() + random.nextInt(config.maxSpawnCount() - config.minSpawnCount() + 1);
            for (int i = 0; i < count; i++) {
                String monsterId = weightedMonster(activeBoss.type().archaicSpawnPool(activeBoss.enraged()));
                Location spawn = minionSpawnLocation();
                world.spawnParticle(Particle.EXPLOSION, spawn.clone().add(0.0, 0.8, 0.0), 1);
                world.spawnParticle(Particle.SCULK_SOUL, spawn.clone().add(0.0, 0.8, 0.0),
                        20, 0.35, 0.35, 0.35, 0.03);
                UUID minionId = monsterSpawner.spawn(monsterId, spawn);
                if (minionId != null) {
                    activeBoss.registerMinion(minionId, monsterId);
                    if (!activeBoss.enraged() && normalizeId(monsterId).equals("bedrock_walker")) {
                        halveMonsterHealth(minionId);
                    }
                }
            }
        }
    }

    private final class TotemSinking extends org.bukkit.scheduler.BukkitRunnable {
        private final ActiveBoss boss = activeBoss;
        private int ticks;

        @Override
        public void run() {
            if (activeBoss != boss) {
                cancel();
                return;
            }
            ticks++;
            double progress = ticks / (double) TOTEM_SINK_TICKS;
            Location ground = boss.location().clone().add(0.0, 0.1, 0.0);
            List<HallsModelPart> parts = boss.type().totemParts();
            for (int i = 0; i < parts.size(); i++) {
                // The displays stay above the floor and only their models go down. Inside of blocks they would be black.
                if (Bukkit.getEntity(boss.totemIds().get(i)) instanceof Display display) {
                    HallsDisplayTransforms.transformSmoothly(display, partTransformation(parts.get(i), false,
                            AnimationPose.IDENTITY, 1.0, -TOTEM_HEIGHT * progress * progress), DISPLAY_SMOOTHING_TICKS);
                }
            }
            world.spawnParticle(Particle.BLOCK, ground, 14, 0.8, 0.1, 0.8, Material.DEEPSLATE_BRICKS.createBlockData());
            if (ticks % 5 == 1) {
                world.playSound(ground, Sound.BLOCK_GRINDSTONE_USE, 1.0f, 0.5f);
            }
            if (ticks >= TOTEM_SINK_TICKS) {
                cancel();
                appear();
            }
        }
    }

    private final class RetractAnimation extends org.bukkit.scheduler.BukkitRunnable {
        private int ticks;

        @Override
        public void run() {
            if (activeBoss == null || activeBoss.waking() || ++ticks > RETRACT_TICKS) {
                cancel();
                return;
            }
            // Spins and hops awake.
            activeBoss.setYaw(activeBoss.yaw() + 8.0f);
            setPose("retract", ticks, 0.7 * Math.sin(Math.PI * ticks / RETRACT_TICKS));
            world.spawnParticle(Particle.SMOKE, activeBoss.location().clone().add(0.0, 0.5, 0.0),
                    8, 1.4, 0.2, 1.4, 0.03);
        }
    }

    private final class EnrageAnimation extends org.bukkit.scheduler.BukkitRunnable {
        private final HallsBossType.Overdrive config;
        private int ticks;

        private EnrageAnimation(HallsBossType.Overdrive config) {
            this.config = config;
        }

        @Override
        public void run() {
            if (activeBoss == null || !activeBoss.active()) {
                cancel();
                return;
            }
            ticks++;
            double progress = Math.min(1.0, ticks / 40.0);
            double scale = config.initialScaleMultiplier()
                    + (config.enragedScaleMultiplier() - config.initialScaleMultiplier()) * progress;
            activeBoss.setScaleMultiplier(scale);
            updateHitboxSize();
            activeBoss.setYaw(activeBoss.yaw() + 16.0f);
            Location center = activeBoss.location().clone().add(0.0, 2.5, 0.0);
            world.spawnParticle(Particle.ELECTRIC_SPARK, center, 16, 2.2, 1.8, 2.2, 0.08);
            world.spawnParticle(Particle.TRIAL_SPAWNER_DETECTION, center, 5, 2.3, 1.8, 2.3, 0.0);
            if (ticks % 10 == 0) {
                world.playSound(center, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.0f, 0.55f + ticks / 100.0f);
            }
            if (ticks >= 40) {
                activeBoss.setScaleMultiplier(config.enragedScaleMultiplier());
                updateHitboxSize();
                world.playSound(center, Sound.ENTITY_WITHER_SPAWN, 0.8f, 1.25f);
                cancel();
            }
        }
    }

    private record Pose(String animationId, int tick, double height) {
    }

    private record AnimationPose(double offsetX,
                                 double offsetY,
                                 double offsetZ,
                                 double yawOffset,
                                 double scaleX,
                                 double scaleY,
                                 double scaleZ) {
        private static final AnimationPose IDENTITY = new AnimationPose(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0);

        private AnimationPose plus(AnimationPose other) {
            if (other == null) {
                return this;
            }
            return new AnimationPose(
                    offsetX + other.offsetX,
                    offsetY + other.offsetY,
                    offsetZ + other.offsetZ,
                    yawOffset + other.yawOffset,
                    scaleX * other.scaleX,
                    scaleY * other.scaleY,
                    scaleZ * other.scaleZ
            );
        }

        private static AnimationPose from(HallsBossType.Keyframe frame) {
            return new AnimationPose(frame.offsetX(), frame.offsetY(), frame.offsetZ(), frame.yawOffset(),
                    frame.scaleX(), frame.scaleY(), frame.scaleZ());
        }

        private static AnimationPose lerp(HallsBossType.Keyframe from, HallsBossType.Keyframe to, double progress) {
            double clamped = Math.max(0.0, Math.min(1.0, progress));
            return new AnimationPose(
                    lerp(from.offsetX(), to.offsetX(), clamped),
                    lerp(from.offsetY(), to.offsetY(), clamped),
                    lerp(from.offsetZ(), to.offsetZ(), clamped),
                    lerp(from.yawOffset(), to.yawOffset(), clamped),
                    lerp(from.scaleX(), to.scaleX(), clamped),
                    lerp(from.scaleY(), to.scaleY(), clamped),
                    lerp(from.scaleZ(), to.scaleZ(), clamped)
            );
        }

        private static double lerp(double from, double to, double progress) {
            return from + (to - from) * progress;
        }
    }

    private static final class ActiveBoss {
        private final HallsBossType type;
        private final Location location;
        private final List<UUID> displayIds = new ArrayList<>();
        private final List<UUID> totemIds;
        private final UUID hitboxId;
        private final DoorSeal seal;
        private final Set<HallsExplorationGenerator.Cell> arenaCells;
        private double maxHealth;
        private int fighters = 1;
        private boolean waking;
        private HallsBossBody body;
        private double health;
        private boolean active;
        private float yaw;
        private int idleTicks;
        private int attackAnimationTicks;
        private final Map<HitKind, Map<UUID, Long>> nextHitMillis = new java.util.EnumMap<>(HitKind.class);
        private int hitFlashTicks;
        private boolean shieldShown;
        private Vector jolt = new Vector();
        private Pose attackPose;
        private boolean attackPoseDrawn;
        private double drawnHeight;
        private Attack lastAttack;
        private final Map<UUID, String> minions = new HashMap<>();
        private final Map<String, Integer> minionCooldownTicks = new HashMap<>();
        private boolean enraged;
        private boolean awaitingGroupClear;
        private int groupCooldownTicks;
        private int summonReadyTicks;
        private int archaicSpawnLockoutTicks;
        private double scaleMultiplier = 1.0;
        private float xBlastYaw;
        private int attackGeneration;

        private ActiveBoss(HallsBossType type,
                           Location location,
                           List<UUID> totemIds,
                           UUID hitboxId,
                           DoorSeal seal,
                           Set<HallsExplorationGenerator.Cell> arenaCells) {
            this.type = type;
            this.location = location;
            this.totemIds = new ArrayList<>(totemIds);
            this.hitboxId = hitboxId;
            this.seal = seal;
            this.arenaCells = arenaCells == null ? Set.of() : Set.copyOf(arenaCells);
            this.health = type.health();
            this.maxHealth = type.health();
        }

        private HallsBossType type() {
            return type;
        }

        private Location location() {
            return location;
        }

        private List<UUID> displayIds() {
            return displayIds;
        }

        private UUID hitboxId() {
            return hitboxId;
        }

        private DoorSeal seal() {
            return seal;
        }

        private Set<HallsExplorationGenerator.Cell> arenaCells() {
            return arenaCells;
        }

        private double health() {
            return health;
        }

        private void setHealth(double health) {
            this.health = health;
        }

        private double maxHealth() {
            return maxHealth;
        }

        private boolean active() {
            return active;
        }

        private void setActive(boolean active) {
            this.active = active;
        }

        private float yaw() {
            return yaw;
        }

        private void setYaw(float yaw) {
            this.yaw = yaw;
        }

        private int idleTicks() {
            return idleTicks;
        }

        private void setIdleTicks(int idleTicks) {
            this.idleTicks = idleTicks;
        }

        private int attackAnimationTicks() {
            return attackAnimationTicks;
        }

        private void setAttackAnimationTicks(int attackAnimationTicks) {
            this.attackAnimationTicks = attackAnimationTicks;
        }

        private long nextHitMillis(UUID playerId, HitKind kind) {
            return nextHitMillis.getOrDefault(kind, Map.of()).getOrDefault(playerId, 0L);
        }

        private void setNextHitMillis(UUID playerId, HitKind kind, long millis) {
            nextHitMillis.computeIfAbsent(kind, ignored -> new HashMap<>()).put(playerId, millis);
        }

        private List<UUID> totemIds() {
            return totemIds;
        }

        private boolean waking() {
            return waking;
        }

        private void setWaking(boolean waking) {
            this.waking = waking;
        }

        private HallsBossBody body() {
            return body;
        }

        private void setBody(HallsBossBody body) {
            this.body = body;
        }

        /**
         * The health is for the players who are really there. When somebody joins the fight later, it grows by their
         * share, and the boss stays as wounded as it was. It does not shrink when somebody dies or leaves.
         */
        private void setFighters(int count) {
            if (count <= fighters) {
                return;
            }
            double growth = (1.0 + type.healthPerExtraPlayer() * (count - 1)) / (1.0 + type.healthPerExtraPlayer() * (fighters - 1));
            fighters = count;
            health *= growth;
            maxHealth *= growth;
        }

        private int hitFlashTicks() {
            return hitFlashTicks;
        }

        private void setHitFlashTicks(int hitFlashTicks) {
            this.hitFlashTicks = hitFlashTicks;
        }

        private boolean shieldShown() {
            return shieldShown;
        }

        private void setShieldShown(boolean shieldShown) {
            this.shieldShown = shieldShown;
        }

        private void setJolt(Vector jolt) {
            this.jolt = jolt;
        }

        private Vector takeJolt() {
            Vector current = jolt.clone();
            jolt.multiply(0.6);
            return current;
        }

        private double drawnHeight() {
            return drawnHeight;
        }

        private void setDrawnHeight(double drawnHeight) {
            this.drawnHeight = drawnHeight;
        }

        private void setAttackPose(Pose pose) {
            attackPose = pose;
            attackPoseDrawn = false;
        }

        /**
         * The pose of the running attack or null. Attack tasks may run before or after the boss tick, so a pose is
         * good for one tick more than it was set for.
         */
        private Pose takeAttackPose() {
            Pose pose = attackPose;
            if (attackPoseDrawn) {
                attackPose = null;
            }
            attackPoseDrawn = true;
            return pose;
        }

        private Attack lastAttack() {
            return lastAttack;
        }

        private void setLastAttack(Attack lastAttack) {
            this.lastAttack = lastAttack;
        }

        private Map<UUID, String> minions() {
            return minions;
        }

        private void registerMinion(UUID entityId, String monsterId) {
            if (entityId != null) {
                minions.put(entityId, normalizeId(monsterId));
            }
        }

        private void removeMinion(UUID entityId) {
            minions.remove(entityId);
        }

        private boolean hasLivingMinions() {
            return !minions.isEmpty();
        }

        private void startMinionCooldown(String monsterId, int ticks) {
            String normalized = normalizeId(monsterId);
            if (!normalized.isBlank()) {
                minionCooldownTicks.put(normalized, Math.max(1, ticks));
            }
        }

        private int minionCooldownTicks(String monsterId) {
            return minionCooldownTicks.getOrDefault(normalizeId(monsterId), 0);
        }

        private void tickMinionCooldowns() {
            for (Map.Entry<String, Integer> entry : Map.copyOf(minionCooldownTicks).entrySet()) {
                int next = entry.getValue() - 1;
                if (next <= 0) {
                    minionCooldownTicks.remove(entry.getKey());
                } else {
                    minionCooldownTicks.put(entry.getKey(), next);
                }
            }
        }

        private boolean enraged() {
            return enraged;
        }

        private void setEnraged(boolean enraged) {
            this.enraged = enraged;
        }

        private boolean awaitingGroupClear() {
            return awaitingGroupClear;
        }

        private void setAwaitingGroupClear(boolean awaitingGroupClear) {
            this.awaitingGroupClear = awaitingGroupClear;
        }

        private int groupCooldownTicks() {
            return groupCooldownTicks;
        }

        private void setGroupCooldownTicks(int groupCooldownTicks) {
            this.groupCooldownTicks = Math.max(0, groupCooldownTicks);
        }

        private int summonReadyTicks() {
            return summonReadyTicks;
        }

        private void setSummonReadyTicks(int summonReadyTicks) {
            this.summonReadyTicks = Math.max(0, summonReadyTicks);
        }

        private int archaicSpawnLockoutTicks() {
            return archaicSpawnLockoutTicks;
        }

        private void setArchaicSpawnLockoutTicks(int archaicSpawnLockoutTicks) {
            this.archaicSpawnLockoutTicks = Math.max(0, archaicSpawnLockoutTicks);
        }

        private double scaleMultiplier() {
            return scaleMultiplier;
        }

        private void setScaleMultiplier(double scaleMultiplier) {
            this.scaleMultiplier = Math.max(0.05, scaleMultiplier);
        }

        private float xBlastYaw() {
            return xBlastYaw;
        }

        private void setXBlastYaw(float xBlastYaw) {
            this.xBlastYaw = xBlastYaw;
        }

        private int attackGeneration() {
            return attackGeneration;
        }

        private void setAttackGeneration(int attackGeneration) {
            this.attackGeneration = Math.max(0, attackGeneration);
        }
    }
}
