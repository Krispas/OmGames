package krispasi.omGames.hallsofcarnage;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerItemDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/**
 * Damage between players and monsters: weapons, projectiles and armor.
 */
final class HallsCombat {
    private static final long SCULK_MAUL_SPLASH_COOLDOWN_MILLIS = 350L;
    private static final String PROJECTILE_DAMAGE_KEY = "hoc_projectile_damage";
    private static final String PROJECTILE_AOE_DAMAGE_KEY = "hoc_projectile_aoe_damage";
    private static final String PROJECTILE_AOE_RADIUS_KEY = "hoc_projectile_aoe_radius";
    private static final String PROJECTILE_POISON_TICKS_KEY = "hoc_projectile_poison_ticks";
    private static final String PROJECTILE_POISON_AMPLIFIER_KEY = "hoc_projectile_poison_amplifier";
    private static final String PROJECTILE_IMPACT_PROCESSED_KEY = "hoc_projectile_impact_processed";

    private final HallsSession session;
    private final JavaPlugin plugin;
    private final World world;
    private final Set<UUID> participants;
    final Map<String, Long> sculkMaulSplashCooldowns = new HashMap<>();
    private final Set<UUID> weaponChaining = new HashSet<>();
    private final Set<UUID> weaponSplashing = new HashSet<>();
    private final Set<UUID> trackedBossProjectiles = new HashSet<>();

    HallsCombat(HallsSession session) {
        this.session = session;
        this.plugin = session.plugin;
        this.world = session.world;
        this.participants = session.participants;
    }

    public boolean handlePlayerDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || !session.running
                || !participants.contains(player.getUniqueId())
                || !player.getWorld().equals(world)) {
            return false;
        }
        if (session.lives().ghostPlayers.contains(player.getUniqueId())) {
            event.setCancelled(true);
            return true;
        }
        applyArmorHitEffects(player);
        if (session.activeFloorModifiers.armorDamageMultiplier() != 1.0 && hasHallsArmor(player)) {
            event.setDamage(event.getDamage() * Math.max(0.0, session.activeFloorModifiers.armorDamageMultiplier()));
        }
        if (player.getHealth() - event.getFinalDamage() > 0.0) {
            return false;
        }
        event.setCancelled(true);
        session.lives().makeGhost(player);
        return true;
    }

    void damagePlayerWithHallsArmor(Player player, double damage) {
        if (player == null || damage <= 0.0) {
            return;
        }
        player.damage(HallsDamageSupport.applyArmor(player, damage));
    }

    public boolean handleFriendlyFire(EntityDamageByEntityEvent event) {
        if (event == null || !(event.getEntity() instanceof Player target) || !participants.contains(target.getUniqueId())) {
            return false;
        }
        Player attacker = attackingPlayer(event.getDamager());
        if (attacker == null || !participants.contains(attacker.getUniqueId()) || !attacker.getWorld().equals(world)) {
            return false;
        }
        event.setCancelled(true);
        attacker.sendActionBar(Component.text("Friendly fire is disabled in Halls.", NamedTextColor.GRAY));
        return true;
    }

    public boolean handleWeaponHit(Player player, Entity target, EntityDamageByEntityEvent event) {
        if (player != null && weaponChaining.contains(player.getUniqueId())) {
            return false;
        }
        if (event != null) {
            HallsSessionBossRuntime.AttackResult bossProjectileAttack =
                    session.bossRuntime.handleProjectileHit(player, target, eventDamageWithProjectileMetadata(event));
            if (bossProjectileAttack.damaged()) {
                applyBossProjectileEffects(player, event.getDamager());
            }
            if (bossProjectileAttack.handled()) {
                event.setCancelled(true);
                return true;
            }
        }
        if (player == null || target == null || !session.running || !participants.contains(player.getUniqueId())
                || !player.getWorld().equals(world) || session.lives().ghostPlayers.contains(player.getUniqueId())
                || !(target instanceof LivingEntity living) || !session.monsterRuntime.isSessionMonster(living)) {
            return false;
        }
        if (event != null && session.activeFloorModifiers.meleeDamageMultiplier() != 1.0) {
            event.setDamage(event.getDamage() * Math.max(0.0, session.activeFloorModifiers.meleeDamageMultiplier()));
        }
        if (event != null && event.getDamager() instanceof org.bukkit.entity.Projectile projectile) {
            Double projectileDamage = projectile.getPersistentDataContainer().get(
                    new org.bukkit.NamespacedKey(plugin, PROJECTILE_DAMAGE_KEY),
                    PersistentDataType.DOUBLE
            );
            if (projectileDamage != null && projectileDamage > 0.0) {
                event.setDamage(projectileDamage);
            }
        }
        HallsItemType type = session.items().itemType(player.getInventory().getItemInMainHand());
        if (type == null || !type.category().equals("weapon")) {
            return false;
        }
        applyWeaponStatusEffects(type, living);
        applyWeaponChainEffect(player, type, living, event == null ? type.stats().getOrDefault("melee_damage", 1.0) : event.getDamage());
        applyWeaponSplashEffect(player, type, living);
        applyWeaponKnockbackEffect(type, living.getLocation(), living, player);
        return false;
    }

    private double eventDamageWithProjectileMetadata(EntityDamageByEntityEvent event) {
        double damage = event == null ? 1.0 : event.getDamage();
        if (event != null && event.getDamager() instanceof org.bukkit.entity.Projectile projectile) {
            Double projectileDamage = projectile.getPersistentDataContainer().get(
                    new org.bukkit.NamespacedKey(plugin, PROJECTILE_DAMAGE_KEY),
                    PersistentDataType.DOUBLE
            );
            if (projectileDamage != null && projectileDamage > 0.0) {
                return projectileDamage;
            }
        }
        return damage;
    }

    private double meleeDamage(Player player) {
        if (player == null) {
            return 1.0;
        }
        HallsItemType type = session.items().itemType(player.getInventory().getItemInMainHand());
        if (type != null) {
            ItemStack weapon = player.getInventory().getItemInMainHand();
            ItemMeta meta = weapon.getItemMeta();
            Double itemDamage = meta == null ? null : meta.getPersistentDataContainer().get(
                    new NamespacedKey(plugin, "hoc_stat_melee_damage"), PersistentDataType.DOUBLE);
            double damage = itemDamage == null
                    ? type.stats().getOrDefault("melee_damage", 1.0)
                    : itemDamage;
            return Math.max(1.0, damage);
        }
        return 1.0;
    }

    double chargedMeleeDamage(Player player) {
        double damage = meleeDamage(player) * Math.max(0.0, session.activeFloorModifiers.meleeDamageMultiplier());
        if (player == null) {
            return damage;
        }
        double charge = Math.max(0.0, Math.min(1.0, player.getCooledAttackStrength(0.5f)));
        return damage * (0.2 + charge * charge * 0.8);
    }

    private void applyWeaponStatusEffects(HallsItemType type, LivingEntity target) {
        int poisonTicks = (int) Math.round(type.stats().getOrDefault("poison_seconds", 0.0) * 20.0);
        if (poisonTicks > 0) {
            int amplifier = Math.max(0, (int) Math.round(type.stats().getOrDefault("poison_amplifier", 1.0)) - 1);
            target.addPotionEffect(new PotionEffect(PotionEffectType.POISON, poisonTicks, amplifier, true, true, true));
        }
        int stunTicks = (int) Math.round(type.stats().getOrDefault("stun_seconds", 0.0) * 20.0);
        if (stunTicks > 0) {
            target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, stunTicks, 9, true, true, true));
        }
        int slownessTicks = (int) Math.round(type.stats().getOrDefault("slowness_seconds", 0.0) * 20.0);
        if (slownessTicks > 0) {
            int amplifier = Math.max(0, (int) Math.round(type.stats().getOrDefault("slowness_amplifier", 1.0)) - 1);
            target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, slownessTicks, amplifier, true, true, true));
        }
    }

    private void applyWeaponChainEffect(Player player, HallsItemType type, LivingEntity primaryTarget, double sourceDamage) {
        int targets = Math.max(0, (int) Math.round(type.stats().getOrDefault("chain_targets", 0.0)));
        if (player == null || targets <= 0 || weaponChaining.contains(player.getUniqueId())) {
            return;
        }
        double radius = Math.max(2.0, type.stats().getOrDefault("chain_radius", 7.0));
        double damage = Math.max(0.5, type.stats().getOrDefault("chain_damage", sourceDamage));
        int hits = 0;
        weaponChaining.add(player.getUniqueId());
        try {
            for (Entity nearby : world.getNearbyEntities(primaryTarget.getLocation(), radius, radius, radius)) {
                if (!(nearby instanceof LivingEntity living)
                        || living.getUniqueId().equals(primaryTarget.getUniqueId())
                        || !session.monsterRuntime.isSessionMonster(living)
                        || living.getLocation().distanceSquared(primaryTarget.getLocation()) > radius * radius) {
                    continue;
                }
                living.damage(damage, player);
                world.spawnParticle(Particle.ELECTRIC_SPARK, living.getLocation().add(0.0, 1.0, 0.0), 12, 0.25, 0.35, 0.25, 0.05);
                hits++;
                if (hits >= targets) {
                    break;
                }
            }
        } finally {
            weaponChaining.remove(player.getUniqueId());
        }
        if (hits > 0) {
            world.playSound(primaryTarget.getLocation(), Sound.BLOCK_COPPER_BULB_TURN_ON, 0.55f, 1.55f);
        }
    }

    private void applyWeaponSplashEffect(Player player, HallsItemType type, LivingEntity target) {
        if (weaponSplashing.contains(player.getUniqueId()) || !canTriggerWeaponSplash(player, target)) {
            return;
        }
        double radius = Math.max(0.0, type.stats().getOrDefault("aoe_radius", 0.0));
        double damage = Math.max(0.0, type.stats().getOrDefault("aoe_damage", 0.0));
        if (radius <= 0.0 || damage <= 0.0) {
            return;
        }
        Location center = target.getLocation();
        int hits = 0;
        weaponSplashing.add(player.getUniqueId());
        try {
            if (session.bossRuntime.handleAreaDamage(player, center, radius, damage)) {
                hits++;
            }
            for (Entity nearby : world.getNearbyEntities(center, radius, radius, radius)) {
                if (!(nearby instanceof LivingEntity nearbyLiving)
                        || nearbyLiving.getUniqueId().equals(target.getUniqueId())
                        || !session.monsterRuntime.isSessionMonster(nearbyLiving)
                        || nearbyLiving.getLocation().distanceSquared(center) > radius * radius) {
                    continue;
                }
                nearbyLiving.damage(damage, player);
                applyWeaponKnockbackEffect(type, center, nearbyLiving, player);
                hits++;
            }
        } finally {
            weaponSplashing.remove(player.getUniqueId());
        }
        if (hits > 0) {
            world.spawnParticle(Particle.SCULK_SOUL, center.clone().add(0.0, 0.8, 0.0),
                    8, radius * 0.16, 0.25, radius * 0.16, 0.01);
            world.playSound(center, Sound.BLOCK_SCULK_SENSOR_CLICKING, 0.18f, 0.75f);
        }
    }

    private void applyWeaponKnockbackEffect(HallsItemType type, Location center, LivingEntity target, Player attacker) {
        double strength = Math.max(0.0, type.stats().getOrDefault("pushback_strength", 0.0));
        if (strength <= 0.0 || target == null || center == null) {
            return;
        }
        Vector delta = target.getLocation().toVector().subtract(center.toVector());
        if (delta.lengthSquared() < 0.01) {
            delta = attacker == null ? new Vector(0.0, 0.0, 1.0) : attacker.getLocation().getDirection();
        }
        Vector velocity = delta.normalize().multiply(strength);
        velocity.setY(Math.max(0.35, strength * 0.55));
        target.setVelocity(velocity);
    }

    public boolean handleItemDamage(PlayerItemDamageEvent event) {
        if (event == null || !session.running || !participants.contains(event.getPlayer().getUniqueId())
                || !event.getPlayer().getWorld().equals(world)) {
            return false;
        }
        HallsItemType type = session.items().itemType(event.getItem());
        if (type == null || !type.category().equals("weapon")) {
            return false;
        }
        double multiplier = session.activeFloorModifiers.weaponDurabilityLossMultiplier();
        if (multiplier <= 1.0) {
            return false;
        }
        event.setDamage(Math.max(1, (int) Math.ceil(event.getDamage() * multiplier)));
        return true;
    }

    private Player attackingPlayer(Entity damager) {
        if (damager instanceof Player player) {
            return player;
        }
        if (damager instanceof org.bukkit.projectiles.ProjectileSource sourceHolder
                && sourceHolder instanceof Player player) {
            return player;
        }
        if (damager instanceof org.bukkit.entity.Projectile projectile
                && projectile.getShooter() instanceof Player player) {
            return player;
        }
        return null;
    }

    private boolean hasHallsArmor(Player player) {
        for (ItemStack armor : player.getInventory().getArmorContents()) {
            HallsItemType type = session.items().itemType(armor);
            if (type != null && type.category().equals("armor")) {
                return true;
            }
        }
        return false;
    }

    private boolean canTriggerWeaponSplash(Player player, LivingEntity target) {
        String key = player.getUniqueId() + ":" + target.getUniqueId();
        long now = System.currentTimeMillis();
        long nextAllowed = sculkMaulSplashCooldowns.getOrDefault(key, 0L);
        if (nextAllowed > now) {
            return false;
        }
        sculkMaulSplashCooldowns.put(key, now + SCULK_MAUL_SPLASH_COOLDOWN_MILLIS);
        if (sculkMaulSplashCooldowns.size() > 256) {
            sculkMaulSplashCooldowns.entrySet().removeIf(entry -> entry.getValue() <= now);
        }
        return true;
    }

    private void applyArmorHitEffects(Player player) {
        ItemStack chestplate = player.getInventory().getChestplate();
        HallsItemType type = session.items().itemType(chestplate);
        if (type == null || !type.id().equals("cinderplate")) {
            return;
        }
        int durationTicks = (int) Math.round(type.stats().getOrDefault("resistance_seconds", 0.0) * 20.0);
        if (durationTicks <= 0) {
            return;
        }
        int amplifier = Math.max(0, (int) Math.round(type.stats().getOrDefault("resistance_amplifier", 1.0)) - 1);
        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, durationTicks, amplifier, true, true, true));
    }

    public void handleMonsterAttack(EntityDamageByEntityEvent event) {
        if (event == null || !(event.getEntity() instanceof Player player) || !participants.contains(player.getUniqueId())) {
            return;
        }
        session.monsterRuntime.handleMonsterAttack(event.getDamager(), player);
    }

    public void ensureRangedAmmo(Player player, ItemStack item) {
        if (player == null || item == null || !session.running || !participants.contains(player.getUniqueId())
                || !player.getWorld().equals(world) || session.lives().ghostPlayers.contains(player.getUniqueId())) {
            return;
        }
        HallsItemType type = session.items().itemType(item);
        if (type == null || type.stats().getOrDefault("ranged", 0.0) <= 0.0) {
            return;
        }
        ItemStack current = player.getInventory().getItem(9);
        if (HallsPlayerItems.isSessionRangedAmmo(plugin, current) && current.getAmount() >= 32) {
            return;
        }
        ItemStack arrows = new ItemStack(Material.ARROW, 64);
        ItemMeta meta = arrows.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text("Halls Quiver", NamedTextColor.GRAY));
            meta.getPersistentDataContainer().set(new org.bukkit.NamespacedKey(plugin, "hoc_ranged_ammo"), PersistentDataType.BYTE, (byte) 1);
            arrows.setItemMeta(meta);
        }
        player.getInventory().setItem(9, arrows);
    }

    public void handleRangedShot(Player player, EntityShootBowEvent event) {
        if (player == null || event == null || !session.running || !participants.contains(player.getUniqueId())) {
            return;
        }
        HallsItemType type = session.items().itemType(event.getBow());
        if (type == null || type.stats().getOrDefault("ranged", 0.0) <= 0.0) {
            return;
        }
        event.setConsumeItem(false);
        ensureRangedAmmo(player, event.getBow());
        double damage = type.stats().getOrDefault("ranged_damage", 0.0);
        if (damage > 0.0 && event.getProjectile() != null) {
            event.getProjectile().getPersistentDataContainer().set(
                    new org.bukkit.NamespacedKey(plugin, PROJECTILE_DAMAGE_KEY),
                    PersistentDataType.DOUBLE,
                    damage
            );
        }
        if (event.getProjectile() != null) {
            setProjectileDouble(event.getProjectile(), PROJECTILE_AOE_DAMAGE_KEY, type.stats().getOrDefault("aoe_damage", 0.0));
            setProjectileDouble(event.getProjectile(), PROJECTILE_AOE_RADIUS_KEY, type.stats().getOrDefault("aoe_radius", 0.0));
            int poisonTicks = (int) Math.round(type.stats().getOrDefault("poison_seconds", 0.0) * 20.0);
            if (poisonTicks > 0) {
                event.getProjectile().getPersistentDataContainer().set(
                        new org.bukkit.NamespacedKey(plugin, PROJECTILE_POISON_TICKS_KEY),
                        PersistentDataType.INTEGER,
                        poisonTicks
                );
                int amplifier = Math.max(0, (int) Math.round(type.stats().getOrDefault("poison_amplifier", 1.0)) - 1);
                event.getProjectile().getPersistentDataContainer().set(
                        new org.bukkit.NamespacedKey(plugin, PROJECTILE_POISON_AMPLIFIER_KEY),
                        PersistentDataType.INTEGER,
                        amplifier
                );
            }
        }
    }

    public void handleProjectileLaunch(Player player, org.bukkit.entity.Projectile projectile) {
        if (player == null || projectile == null || !session.running || !participants.contains(player.getUniqueId())
                || !player.getWorld().equals(world) || session.lives().ghostPlayers.contains(player.getUniqueId())) {
            return;
        }
        ItemStack weapon = player.getInventory().getItemInMainHand();
        HallsItemType type = session.items().itemType(weapon);
        if (type == null || !type.category().equals("weapon") || type.stats().getOrDefault("ranged", 0.0) <= 0.0) {
            return;
        }
        applyProjectileWeaponMetadata(projectile, type);
        trackBossProjectile(player, projectile);
    }

    private void trackBossProjectile(Player player, org.bukkit.entity.Projectile projectile) {
        if (player == null || projectile == null || projectile.isDead()) {
            return;
        }
        UUID projectileId = projectile.getUniqueId();
        if (!trackedBossProjectiles.add(projectileId)) {
            return;
        }
        Bukkit.getScheduler().runTaskTimer(plugin, task -> {
            Entity entity = Bukkit.getEntity(projectileId);
            if (!(entity instanceof org.bukkit.entity.Projectile tracked)
                    || !session.running
                    || tracked.isDead()
                    || tracked.isOnGround()
                    || !tracked.getWorld().equals(world)
                    || markProjectileImpactProcessedIfBossHit(player, tracked)) {
                trackedBossProjectiles.remove(projectileId);
                task.cancel();
            }
        }, 1L, 1L);
    }

    private boolean markProjectileImpactProcessedIfBossHit(Player player, org.bukkit.entity.Projectile projectile) {
        double damage = projectileDirectDamage(projectile);
        if (damage <= 0.0) {
            return false;
        }
        HallsSessionBossRuntime.AttackResult bossProjectileAttack =
                session.bossRuntime.handleProjectileImpact(player, projectile.getLocation(), projectile.getVelocity(), damage);
        if (!bossProjectileAttack.handled()) {
            return false;
        }
        projectile.getPersistentDataContainer().set(
                new org.bukkit.NamespacedKey(plugin, PROJECTILE_IMPACT_PROCESSED_KEY),
                PersistentDataType.BYTE,
                (byte) 1
        );
        if (bossProjectileAttack.damaged()) {
            applyBossProjectileEffects(player, projectile);
            applyProjectileAreaEffect(player, projectile.getLocation(), projectile);
        }
        if (shouldRemoveAfterBossFlightHit(projectile)) {
            projectile.remove();
        }
        return true;
    }

    private boolean shouldRemoveAfterBossFlightHit(org.bukkit.entity.Projectile projectile) {
        return !(projectile instanceof org.bukkit.entity.Trident);
    }

    private void applyProjectileWeaponMetadata(org.bukkit.entity.Projectile projectile, HallsItemType type) {
        double damage = type.stats().getOrDefault("ranged_damage", 0.0);
        if (damage > 0.0) {
            projectile.getPersistentDataContainer().set(
                    new org.bukkit.NamespacedKey(plugin, PROJECTILE_DAMAGE_KEY),
                    PersistentDataType.DOUBLE,
                    damage
            );
        }
        setProjectileDouble(projectile, PROJECTILE_AOE_DAMAGE_KEY, type.stats().getOrDefault("aoe_damage", 0.0));
        setProjectileDouble(projectile, PROJECTILE_AOE_RADIUS_KEY, type.stats().getOrDefault("aoe_radius", 0.0));
        int poisonTicks = (int) Math.round(type.stats().getOrDefault("poison_seconds", 0.0) * 20.0);
        if (poisonTicks > 0) {
            projectile.getPersistentDataContainer().set(
                    new org.bukkit.NamespacedKey(plugin, PROJECTILE_POISON_TICKS_KEY),
                    PersistentDataType.INTEGER,
                    poisonTicks
            );
            int amplifier = Math.max(0, (int) Math.round(type.stats().getOrDefault("poison_amplifier", 1.0)) - 1);
            projectile.getPersistentDataContainer().set(
                    new org.bukkit.NamespacedKey(plugin, PROJECTILE_POISON_AMPLIFIER_KEY),
                    PersistentDataType.INTEGER,
                    amplifier
            );
        }
    }

    void applyBossDirectWeaponEffects(Player player) {
        if (player == null) {
            return;
        }
        HallsItemType type = session.items().itemType(player.getInventory().getItemInMainHand());
        if (type == null || !type.category().equals("weapon")) {
            return;
        }
        int poisonTicks = (int) Math.round(type.stats().getOrDefault("poison_seconds", 0.0) * 20.0);
        if (poisonTicks > 0) {
            int amplifier = Math.max(0, (int) Math.round(type.stats().getOrDefault("poison_amplifier", 1.0)) - 1);
            session.bossRuntime.applyPoison(player, poisonTicks, amplifier);
        }
        session.bossRuntime.handleAreaDamage(player, player.getLocation(), type.stats().getOrDefault("aoe_radius", 0.0),
                type.stats().getOrDefault("aoe_damage", 0.0));
        session.utilities().damageUtilityItem(player, player.getInventory().getItemInMainHand(), type);
    }

    public void handleProjectileHit(Player player, ProjectileHitEvent event) {
        if (player == null || event == null || event.getEntity() == null || !session.running
                || !participants.contains(player.getUniqueId()) || !player.getWorld().equals(world)
                || session.lives().ghostPlayers.contains(player.getUniqueId())) {
            return;
        }
        org.bukkit.entity.Projectile projectile = event.getEntity();
        if (markProjectileImpactProcessed(projectile)) {
            return;
        }
        double damage = projectileDirectDamage(projectile);
        Entity hitEntity = event.getHitEntity();
        if (damage > 0.0) {
            HallsSessionBossRuntime.AttackResult bossProjectileAttack = hitEntity == null
                    ? session.bossRuntime.handleProjectileImpact(player, projectile.getLocation(), projectile.getVelocity(), damage)
                    : session.bossRuntime.handleProjectileHit(player, hitEntity, damage);
            if (bossProjectileAttack.damaged()) {
                applyBossProjectileEffects(player, projectile);
            }
        }
        applyProjectileAreaEffect(player, projectile.getLocation(), projectile);
    }

    private void applyBossProjectileEffects(Player player, Entity projectile) {
        if (!(projectile instanceof org.bukkit.entity.Projectile)) {
            return;
        }
        Integer poisonTicks = projectile.getPersistentDataContainer().get(
                new org.bukkit.NamespacedKey(plugin, PROJECTILE_POISON_TICKS_KEY),
                PersistentDataType.INTEGER
        );
        if (poisonTicks == null || poisonTicks <= 0) {
            return;
        }
        Integer amplifier = projectile.getPersistentDataContainer().get(
                new org.bukkit.NamespacedKey(plugin, PROJECTILE_POISON_AMPLIFIER_KEY),
                PersistentDataType.INTEGER
        );
        session.bossRuntime.applyPoison(player, poisonTicks, amplifier == null ? 0 : amplifier);
    }

    private void applyProjectileAreaEffect(Player player, Location center, org.bukkit.entity.Projectile projectile) {
        double radius = projectileDouble(projectile, PROJECTILE_AOE_RADIUS_KEY, 0.0);
        double damage = projectileDouble(projectile, PROJECTILE_AOE_DAMAGE_KEY, 0.0);
        if (center == null || radius <= 0.0 || damage <= 0.0) {
            return;
        }
        renderProjectileExplosion(center, radius);
        boolean hitBoss = session.bossRuntime.handleAreaDamage(player, center, radius, damage);
        int hits = hitBoss ? 1 : 0;
        for (Entity nearby : world.getNearbyEntities(center, radius, radius, radius)) {
            if (!(nearby instanceof LivingEntity living)
                    || !session.monsterRuntime.isSessionMonster(living)
                    || living.getLocation().distanceSquared(center) > radius * radius) {
                continue;
            }
            living.damage(damage, player);
            hits++;
        }
        if (hits > 0) {
            world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 0.75f, 1.35f);
        }
    }

    private void renderProjectileExplosion(Location center, double radius) {
        world.spawnParticle(Particle.EXPLOSION, center, 1, 0.0, 0.0, 0.0, 0.0);
        world.spawnParticle(Particle.ELECTRIC_SPARK, center, 45, radius * 0.35, radius * 0.20, radius * 0.35, 0.08);
        world.spawnParticle(Particle.CLOUD, center, 28, radius * 0.25, radius * 0.12, radius * 0.25, 0.03);
    }

    private boolean markProjectileImpactProcessed(org.bukkit.entity.Projectile projectile) {
        org.bukkit.NamespacedKey key = new org.bukkit.NamespacedKey(plugin, PROJECTILE_IMPACT_PROCESSED_KEY);
        Byte processed = projectile.getPersistentDataContainer().get(key, PersistentDataType.BYTE);
        if (processed != null && processed == (byte) 1) {
            return true;
        }
        projectile.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        return false;
    }

    private void setProjectileDouble(Entity projectile, String key, double value) {
        if (projectile == null || value <= 0.0) {
            return;
        }
        projectile.getPersistentDataContainer().set(new org.bukkit.NamespacedKey(plugin, key),
                PersistentDataType.DOUBLE, value);
    }

    private double projectileDouble(Entity projectile, String key, double fallback) {
        if (projectile == null) {
            return fallback;
        }
        Double value = projectile.getPersistentDataContainer().get(new org.bukkit.NamespacedKey(plugin, key),
                PersistentDataType.DOUBLE);
        return value == null ? fallback : value;
    }

    private double projectileDirectDamage(org.bukkit.entity.Projectile projectile) {
        double configured = projectileDouble(projectile, PROJECTILE_DAMAGE_KEY, 0.0);
        if (configured > 0.0) {
            return configured;
        }
        if (projectile instanceof org.bukkit.entity.Trident) {
            return 8.0;
        }
        if (projectile instanceof org.bukkit.entity.AbstractArrow) {
            return 6.0;
        }
        return 0.0;
    }
}
