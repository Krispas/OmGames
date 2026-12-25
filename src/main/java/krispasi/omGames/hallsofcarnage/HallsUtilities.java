package krispasi.omGames.hallsofcarnage;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

/**
 * Food, bombs, scanners and the other items that players use.
 */
final class HallsUtilities {
    private static final String ITEM_USES_REMAINING_KEY = "hoc_uses_remaining";

    private static final int TRAIL_CELLS = 48;

    private final HallsSession session;
    private final JavaPlugin plugin;
    private final World world;
    private final HallsConfig.BlockPoint origin;
    private final File dataFolder;
    private final Set<UUID> participants;
    final Map<String, Long> utilityCooldowns = new HashMap<>();
    int compassTrailCountdown;

    HallsUtilities(HallsSession session) {
        this.session = session;
        this.plugin = session.plugin;
        this.world = session.world;
        this.origin = session.origin;
        this.dataFolder = session.dataFolder;
        this.participants = session.participants;
    }

    public boolean blocksEating(Player player) {
        return player != null && (session.lives().ghostPlayers.contains(player.getUniqueId()) || session.sculkRuntime.blocksEating(player));
    }

    public int forcedFoodLevel(Player player) {
        return 20;
    }

    public boolean handleItemConsume(Player player, ItemStack item) {
        return eatHallsFood(player, item, false);
    }

    public boolean handleFoodUse(Player player, ItemStack item) {
        return eatHallsFood(player, item, true);
    }

    private boolean eatHallsFood(Player player, ItemStack item, boolean consumeHeld) {
        if (player == null || item == null || !session.running || !participants.contains(player.getUniqueId())
                || !player.getWorld().equals(world)) {
            return false;
        }
        if (session.lives().ghostPlayers.contains(player.getUniqueId())) {
            return false;
        }
        HallsItemType type = session.items().itemType(item);
        if (type == null || !type.category().equals("food")) {
            return false;
        }
        double heal = Math.max(0.0, type.stats().getOrDefault("heal", 0.0)
                * session.activeFloorModifiers.foodHealMultiplier());
        double sculkReduction = Math.max(0.0, type.stats().getOrDefault("sculk_reduction_percent", 0.0));
        if (heal <= 0.0 && sculkReduction <= 0.0) {
            return true;
        }
        if (consumeHeld && player.getHealth() >= maxHealth(player) && !hasFoodBuff(type)
                && (sculkReduction <= 0.0 || session.sculkRuntime.sculkPercent(player) <= 0)) {
            player.sendActionBar(Component.text("You do not need to eat right now.", NamedTextColor.GRAY));
            return true;
        }
        if (heal > 0.0) {
            double maxHealth = player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH) == null
                    ? player.getMaxHealth()
                    : player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue();
            double nextHealth = Math.min(maxHealth, player.getHealth() + heal);
            player.setHealth(nextHealth);
        }
        boolean reducedSculk = session.sculkRuntime.reduce(player.getUniqueId(), sculkReduction);
        applyFoodBuffs(player, type);
        if (consumeHeld) {
            consumeOneHeldItem(player);
        }
        world.playSound(player.getLocation(), Sound.ENTITY_PLAYER_BURP, 0.6f, 1.25f);
        String message = heal > 0.0 ? "Restored " + session.items().formatStatAmount(heal) + " health." : "";
        if (reducedSculk) {
            message = message.isBlank()
                    ? "Reduced sculk pressure by " + session.items().formatStatAmount(sculkReduction) + "%."
                    : message + " Sculk -" + session.items().formatStatAmount(sculkReduction) + "%.";
        }
        player.sendActionBar(Component.text(message.isBlank() ? "Consumed " + type.name() + "." : message,
                NamedTextColor.GREEN));
        return true;
    }

    private static double maxHealth(Player player) {
        org.bukkit.attribute.AttributeInstance attribute = player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        return attribute == null ? player.getMaxHealth() : attribute.getValue();
    }

    private static boolean hasFoodBuff(HallsItemType type) {
        return java.util.stream.Stream.of("speed", "resistance", "regeneration", "absorption")
                .anyMatch(key -> type.stats().getOrDefault(key + "_seconds", 0.0) > 0.0);
    }

    private void applyFoodBuffs(Player player, HallsItemType type) {
        applyFoodBuff(player, type, "speed", PotionEffectType.SPEED);
        applyFoodBuff(player, type, "resistance", PotionEffectType.RESISTANCE);
        applyFoodBuff(player, type, "regeneration", PotionEffectType.REGENERATION);
        applyFoodBuff(player, type, "absorption", PotionEffectType.ABSORPTION);
        applyFoodBuff(player, type, "poison", PotionEffectType.POISON);
    }

    private void applyFoodBuff(Player player, HallsItemType type, String key, PotionEffectType effectType) {
        int durationTicks = (int) Math.round(type.stats().getOrDefault(key + "_seconds", 0.0) * 20.0);
        if (durationTicks <= 0) {
            return;
        }
        int amplifier = Math.max(0, (int) Math.round(type.stats().getOrDefault(key + "_amplifier", 1.0)) - 1);
        player.addPotionEffect(new PotionEffect(effectType, durationTicks, amplifier, true, true, true));
    }

    public boolean handleUtilityUse(Player player, ItemStack item) {
        if (player == null || item == null || !session.running || !participants.contains(player.getUniqueId())
                || !player.getWorld().equals(world) || session.lives().ghostPlayers.contains(player.getUniqueId())) {
            return false;
        }
        HallsItemType type = session.items().itemType(item);
        if (type == null || !type.category().equals("utility")) {
            return false;
        }
        ensureUseCooldownMetadata(item, type);
        return switch (type.id()) {
            case "smoke_bomb" -> activateUtility(player, item, type, () -> activateSmokeBomb(player, type));
            case "warding_totem" -> activateUtility(player, item, type, () -> activateWardingTotem(player, type));
            case "mending_salve" -> activateUtility(player, item, type, () -> activateHealingUtility(player, type));
            case "adrenaline_shot" -> activateUtility(player, item, type,
                    () -> activateSelfBuffUtility(player, type, PotionEffectType.SPEED, "speed", "Adrenaline floods your legs.", Sound.ENTITY_RABBIT_JUMP));
            case "ironhide_salve" -> activateUtility(player, item, type,
                    () -> activateSelfBuffUtility(player, type, PotionEffectType.RESISTANCE, "resistance", "Ironhide seals your skin.", Sound.BLOCK_ANVIL_USE));
            case "storm_vial" -> activateUtility(player, item, type,
                    () -> activateMonsterPulseUtility(player, type, Particle.ELECTRIC_SPARK, Sound.ENTITY_LIGHTNING_BOLT_THUNDER,
                            "The vial bursts into chained sparks."));
            case "poison_bomb" -> activateUtility(player, item, type, () -> activatePoisonBomb(player, type));
            case "lodestone" -> activateUtility(player, item, type, () -> activateLodestone(player, type));
            case "handheld_scanner" -> activateUtility(player, item, type, () -> activateHandheldScanner(player, type));
            case "absorption_tonic" -> activateUtility(player, item, type,
                    () -> activateSelfBuffUtility(player, type, PotionEffectType.ABSORPTION, "absorption",
                            "Absorption steadies your body.", Sound.ITEM_HONEY_BOTTLE_DRINK));
            default -> false;
        };
    }

    private void tickCompassTrail() {
        compassTrailCountdown = 0;
    }

    void applyCompassModifier() {
        if (session.activeFloorModifiers.compassLevel() <= 0 || session.currentFloor <= 1) {
            return;
        }
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.getWorld().equals(world) || session.lives().ghostPlayers.contains(playerId)) {
                continue;
            }
            player.setCompassTarget(session.elevator().elevatorSpawnLocation());
            if (!hasCompass(player.getInventory())) {
                int slot = session.items().firstAvailableHotbarSlot(player.getInventory());
                if (slot >= 0) {
                    player.getInventory().setItem(slot, HallsFloorMapRenderer.create(plugin, dataFolder,
                            "origin_" + origin.x() + "_" + origin.z() + "_floor_" + session.currentFloor
                                    + "_compass_" + session.activeFloorModifiers.compassLevel(),
                            player, world,
                            origin.x(), origin.z(), session.activeFloorMapCells, participants, session.activeFloorModifiers.compassLevel() >= 2));
                }
            }
        }
    }

    private boolean hasCompass(PlayerInventory inventory) {
        for (int slot = 0; slot <= 8; slot++) {
            ItemStack item = inventory.getItem(slot);
            if (session.elevator().isElevatorCompass(item)) {
                return true;
            }
        }
        return false;
    }

    private boolean activateUtility(Player player, ItemStack item, HallsItemType type, UtilityActivation activation) {
        if (isUtilityOnCooldown(player, type)) {
            return true;
        }
        if (!activation.activate()) {
            return true;
        }
        applyUtilityCooldown(player, item, type);
        damageUtilityItem(player, item, type);
        return true;
    }

    private boolean activateSmokeBomb(Player player, HallsItemType type) {
        double radius = Math.max(6.0, type.stats().getOrDefault("radius", 10.0));
        int durationTicks = Math.max(20, (int) Math.round(type.stats().getOrDefault("duration_seconds", 6.0) * 20.0));
        session.monsterRuntime.concealParticipant(player.getUniqueId(), durationTicks * 50L);
        session.monsterRuntime.clearTargetsNear(player.getLocation(), radius);
        player.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, durationTicks, 0, true, false, true));
        world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, player.getLocation().add(0.0, 1.0, 0.0),
                70, radius * 0.25, 0.8, radius * 0.25, 0.03);
        world.spawnParticle(Particle.SMOKE, player.getLocation().add(0.0, 0.8, 0.0),
                100, radius * 0.28, 0.45, radius * 0.28, 0.02);
        world.playSound(player.getLocation(), Sound.ENTITY_BREEZE_WIND_BURST, 0.9f, 0.65f);
        player.sendActionBar(Component.text("Smoke covers your escape.", NamedTextColor.GRAY));
        return true;
    }

    private boolean activateWardingTotem(Player player, HallsItemType type) {
        double radius = Math.max(4.0, type.stats().getOrDefault("radius", 8.0));
        int durationTicks = Math.max(20, (int) Math.round(type.stats().getOrDefault("duration_seconds", 10.0) * 20.0));
        for (UUID playerId : participants) {
            Player target = Bukkit.getPlayer(playerId);
            if (target == null || !target.getWorld().equals(world) || session.lives().ghostPlayers.contains(playerId)
                    || target.getLocation().distanceSquared(player.getLocation()) > radius * radius) {
                continue;
            }
            target.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, durationTicks, 1, true, true, true));
            target.sendActionBar(Component.text("Warding magic hardens your skin.", NamedTextColor.GOLD));
        }
        world.spawnParticle(Particle.TOTEM_OF_UNDYING, player.getLocation().add(0.0, 1.0, 0.0),
                80, radius * 0.22, 0.9, radius * 0.22, 0.08);
        world.playSound(player.getLocation(), Sound.ITEM_TOTEM_USE, 0.85f, 1.15f);
        return true;
    }

    private boolean activateHealingUtility(Player player, HallsItemType type) {
        double heal = Math.max(0.0, type.stats().getOrDefault("heal", 4.0));
        double maxHealth = player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH) == null
                ? player.getMaxHealth()
                : player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue();
        if (player.getHealth() >= maxHealth) {
            player.sendActionBar(Component.text("You are already at full health.", NamedTextColor.GRAY));
            return false;
        }
        player.setHealth(Math.min(maxHealth, player.getHealth() + heal));
        world.spawnParticle(Particle.HEART, player.getLocation().add(0.0, 1.2, 0.0), 6, 0.35, 0.35, 0.35, 0.02);
        world.playSound(player.getLocation(), Sound.ITEM_HONEY_BOTTLE_DRINK, 0.7f, 1.35f);
        player.sendActionBar(Component.text("Restored " + session.items().formatStatAmount(heal) + " health.", NamedTextColor.GREEN));
        return true;
    }

    private boolean activateSelfBuffUtility(Player player,
                                            HallsItemType type,
                                            PotionEffectType effectType,
                                            String statPrefix,
                                            String message,
                                            Sound sound) {
        int durationTicks = Math.max(20, (int) Math.round(type.stats().getOrDefault(statPrefix + "_seconds", 8.0) * 20.0));
        int amplifier = Math.max(0, (int) Math.round(type.stats().getOrDefault(statPrefix + "_amplifier", 1.0)) - 1);
        player.addPotionEffect(new PotionEffect(effectType, durationTicks, amplifier, true, true, true));
        world.spawnParticle(Particle.WITCH, player.getLocation().add(0.0, 1.0, 0.0),
                32, 0.35, 0.6, 0.35, 0.05);
        world.playSound(player.getLocation(), sound, 0.75f, 1.2f);
        player.sendActionBar(Component.text(message, NamedTextColor.GREEN));
        return true;
    }

    private boolean activateMonsterPulseUtility(Player player,
                                                HallsItemType type,
                                                Particle particle,
                                                Sound sound,
                                                String message) {
        double radius = Math.max(1.0, type.stats().getOrDefault("radius", 5.0));
        double damage = Math.max(0.0, type.stats().getOrDefault("monster_damage", 5.0));
        Location center = player.getLocation();
        for (Entity nearby : world.getNearbyEntities(center, radius, radius, radius)) {
            if (nearby instanceof LivingEntity living
                    && session.monsterRuntime.isSessionMonster(living)
                    && living.getLocation().distanceSquared(center) <= radius * radius) {
                living.damage(damage, player);
            }
        }
        world.spawnParticle(particle, center.clone().add(0.0, 1.0, 0.0),
                80, radius * 0.35, 0.7, radius * 0.35, 0.08);
        world.playSound(center, sound, 0.7f, 1.45f);
        player.sendActionBar(Component.text(message, NamedTextColor.AQUA));
        return true;
    }

    private boolean activatePoisonBomb(Player player, HallsItemType type) {
        double radius = Math.max(1.0, type.stats().getOrDefault("radius", 4.0));
        double damage = Math.max(0.0, type.stats().getOrDefault("monster_damage", 3.0));
        int cloudTicks = Math.max(20, (int) Math.round(type.stats().getOrDefault("poison_seconds", 5.0) * 20.0));
        int poisonTicks = Math.min(80, Math.max(40, cloudTicks / 2));
        int amplifier = Math.max(0, (int) Math.round(type.stats().getOrDefault("poison_amplifier", 1.0)) - 1);
        Location center = player.getLocation().clone();
        HallsPoisonClouds.spawn(plugin, world, player, center, radius, Math.min(cloudTicks, 200), 5,
                PotionEffectType.POISON, poisonTicks, amplifier, damage, session.monsterRuntime::isSessionMonster);
        player.sendActionBar(Component.text("Poison vapor blooms from the bomb.", NamedTextColor.DARK_GREEN));
        return true;
    }

    private boolean activateLodestone(Player player, HallsItemType type) {
        int durationTicks = Math.max(20, (int) Math.round(type.stats().getOrDefault("duration_seconds", 20.0) * 20.0));
        if (pathToElevator(player.getLocation()).isEmpty()) {
            player.sendActionBar(Component.text("The lodestone cannot find a route to the elevator.", NamedTextColor.RED));
            return false;
        }
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!session.running || !player.isOnline() || !player.getWorld().equals(world) || session.lives().ghostPlayers.contains(player.getUniqueId())) {
                return;
            }
            // From where the player is now, so that the trail stays with them, also after a wrong turn.
            renderCellPathParticles(pathToElevator(player.getLocation()), Particle.ELECTRIC_SPARK);
        }, 1L, 10L);
        Bukkit.getScheduler().runTaskLater(plugin, task::cancel, durationTicks);
        world.playSound(player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.8f, 1.2f);
        player.sendActionBar(Component.text("The lodestone traces the way back to the elevator.", NamedTextColor.AQUA));
        return true;
    }

    private List<HallsExplorationGenerator.Cell> pathToElevator(Location from) {
        if (from == null || session.activeFloorMapCells.isEmpty()) {
            return List.of();
        }
        HallsExplorationGenerator.Cell start = new HallsExplorationGenerator.Cell(from.getBlockX(), from.getBlockZ());
        if (!session.activeFloorMapCells.contains(start)) {
            return List.of();
        }
        HallsExplorationGenerator.Cell goal = nearestFloorCell(origin.x(), session.elevator().elevatorFrontZ(1));
        if (start == null || goal == null) {
            return List.of();
        }
        ArrayDeque<HallsExplorationGenerator.Cell> queue = new ArrayDeque<>();
        Map<HallsExplorationGenerator.Cell, HallsExplorationGenerator.Cell> previous = new HashMap<>();
        queue.add(start);
        previous.put(start, start);
        while (!queue.isEmpty()) {
            HallsExplorationGenerator.Cell cell = queue.removeFirst();
            if (cell.equals(goal)) {
                return reconstructCellPath(previous, start, goal);
            }
            for (HallsExplorationGenerator.Cell next : List.of(
                    new HallsExplorationGenerator.Cell(cell.x() + 1, cell.z()),
                    new HallsExplorationGenerator.Cell(cell.x() - 1, cell.z()),
                    new HallsExplorationGenerator.Cell(cell.x(), cell.z() + 1),
                    new HallsExplorationGenerator.Cell(cell.x(), cell.z() - 1))) {
                if (!session.activeFloorMapCells.contains(next) || previous.containsKey(next)) {
                    continue;
                }
                previous.put(next, cell);
                queue.addLast(next);
            }
        }
        return List.of();
    }

    private HallsExplorationGenerator.Cell nearestFloorCell(int x, int z) {
        HallsExplorationGenerator.Cell exact = new HallsExplorationGenerator.Cell(x, z);
        if (session.activeFloorMapCells.contains(exact)) {
            return exact;
        }
        HallsExplorationGenerator.Cell best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (HallsExplorationGenerator.Cell cell : session.activeFloorMapCells) {
            int distance = Math.abs(cell.x() - x) + Math.abs(cell.z() - z);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = cell;
            }
        }
        return best;
    }

    private List<HallsExplorationGenerator.Cell> reconstructCellPath(Map<HallsExplorationGenerator.Cell, HallsExplorationGenerator.Cell> previous,
                                                                     HallsExplorationGenerator.Cell start,
                                                                     HallsExplorationGenerator.Cell goal) {
        ArrayList<HallsExplorationGenerator.Cell> reversed = new ArrayList<>();
        HallsExplorationGenerator.Cell cursor = goal;
        while (cursor != null) {
            reversed.add(cursor);
            if (cursor.equals(start)) {
                break;
            }
            cursor = previous.get(cursor);
        }
        java.util.Collections.reverse(reversed);
        return reversed;
    }

    private void renderCellPathParticles(List<HallsExplorationGenerator.Cell> path, Particle particle) {
        for (HallsExplorationGenerator.Cell cell : path.subList(0, Math.min(path.size(), TRAIL_CELLS))) {
            world.spawnParticle(particle, new Location(world, cell.x() + 0.5, origin.y() + 0.35, cell.z() + 0.5),
                    1, 0.03, 0.03, 0.03, 0.0);
        }
    }

    private void renderPathParticles(Location from, Location to, Particle particle) {
        Vector delta = to.toVector().subtract(from.toVector());
        double length = delta.length();
        if (length < 0.1) {
            return;
        }
        Vector step = delta.normalize().multiply(0.75);
        Location point = from.clone();
        int count = Math.min(48, Math.max(4, (int) Math.round(length / 0.75)));
        for (int i = 0; i < count; i++) {
            world.spawnParticle(particle, point, 1, 0.03, 0.03, 0.03, 0.0);
            point.add(step);
        }
    }

    private boolean activateHandheldScanner(Player player, HallsItemType type) {
        double radius = Math.max(1.0, type.stats().getOrDefault("radius", 20.0));
        Location location = player.getLocation();
        boolean nearbyResearchCrate = session.researchCrates().researchCrate != null && session.researchCrates().researchCrate.blocks().stream()
                .anyMatch(block -> distanceSquared(location, block.x() + 0.5, block.y() + 0.5, block.z() + 0.5) <= radius * radius);
        boolean nearbyDistillery = session.distilleries().blueprintDistilleries.values().stream()
                .anyMatch(distillery -> distanceSquared(location, distillery.x() + 0.5, distillery.y() + 0.5, distillery.z() + 0.5) <= radius * radius);
        int witherAfterSeconds = session.activeFloorModifiers.witherAfterSeconds();
        String fog = "none";
        if (witherAfterSeconds > 0) {
            long elapsed = Math.max(0L, (System.currentTimeMillis() - session.floorStartedAtMillis) / 1000L);
            fog = Math.max(0L, witherAfterSeconds - elapsed) + "s";
        }
        player.sendMessage(Component.text("Scanner", NamedTextColor.AQUA)
                .append(Component.text(" | Active monsters: " + session.monsterRuntime.activeMonsterCount(), NamedTextColor.GRAY)));
        player.sendMessage(Component.text("Nearby research crate: " + yesNo(nearbyResearchCrate)
                + " | Nearby distillery: " + yesNo(nearbyDistillery), NamedTextColor.GRAY));
        player.sendMessage(Component.text("Death fog: " + fog + " | Unbroken breakables: "
                + new HashSet<>(session.breakables().breakableProps.values()).size(), NamedTextColor.GRAY));
        world.spawnParticle(Particle.ELECTRIC_SPARK, location.clone().add(0.0, 1.0, 0.0), 48, radius * 0.08, 0.55, radius * 0.08, 0.03);
        world.playSound(location, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.75f, 1.7f);
        return true;
    }

    private double distanceSquared(Location location, double x, double y, double z) {
        double dx = location.getX() - x;
        double dy = location.getY() - y;
        double dz = location.getZ() - z;
        return dx * dx + dy * dy + dz * dz;
    }

    private String yesNo(boolean value) {
        return value ? "yes" : "no";
    }

    private boolean isUtilityOnCooldown(Player player, HallsItemType type) {
        long remainingMillis = utilityCooldowns.getOrDefault(utilityCooldownKey(player, type), 0L) - System.currentTimeMillis();
        if (remainingMillis <= 0L) {
            return false;
        }
        player.sendActionBar(Component.text(type.name() + " is cooling down: "
                + Math.max(1L, (remainingMillis + 999L) / 1000L) + "s.", NamedTextColor.YELLOW));
        return true;
    }

    private void applyUtilityCooldown(Player player, ItemStack usedItem, HallsItemType type) {
        int cooldownTicks = Math.max(0, (int) Math.round(type.stats().getOrDefault("cooldown_seconds", 0.0) * 20.0));
        if (cooldownTicks <= 0) {
            return;
        }
        ensureUseCooldownMetadata(usedItem, type);
        utilityCooldowns.put(utilityCooldownKey(player, type), System.currentTimeMillis() + cooldownTicks * 50L);
        org.bukkit.NamespacedKey cooldownKey = new org.bukkit.NamespacedKey(plugin, "hoc_" + type.id());
        player.setCooldown(cooldownKey, cooldownTicks);
        ItemStack cooldownItem = usedItem == null || usedItem.getType().isAir()
                ? player.getInventory().getItemInMainHand()
                : usedItem;
        player.setCooldown(cooldownItem, cooldownTicks);
        player.setCooldown(cooldownItem.getType(), cooldownTicks);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!session.running || !player.isOnline()) {
                return;
            }
            player.setCooldown(cooldownKey, cooldownTicks);
            player.setCooldown(cooldownItem, cooldownTicks);
            player.setCooldown(cooldownItem.getType(), cooldownTicks);
        });
    }

    private void ensureUseCooldownMetadata(ItemStack item, HallsItemType type) {
        if (item == null || item.getType().isAir()) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        org.bukkit.NamespacedKey cooldownKey = new org.bukkit.NamespacedKey(plugin, "hoc_" + type.id());
        org.bukkit.inventory.meta.components.UseCooldownComponent cooldown = meta.getUseCooldown();
        if (cooldown.getCooldownSeconds() <= 0.0f
                || cooldown.getCooldownGroup() == null
                || !cooldown.getCooldownGroup().equals(cooldownKey)) {
            cooldown.setCooldownSeconds((float) Math.max(0.0, type.stats().getOrDefault("cooldown_seconds", 0.0)));
            cooldown.setCooldownGroup(cooldownKey);
            meta.setUseCooldown(cooldown);
            item.setItemMeta(meta);
        }
    }

    void damageUtilityItem(Player player, ItemStack item, HallsItemType type) {
        if (player == null || item == null || item.getType().isAir()) {
            return;
        }
        double configuredDurability = type.stats().getOrDefault("durability", 0.0);
        int maxUses = Math.max(0, (int) Math.round(configuredDurability));
        if (maxUses <= 0) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        if (meta instanceof Damageable damageable) {
            int maxDamage = damageable.getMaxDamage();
            if (maxDamage <= 0) {
                maxDamage = maxUses;
                damageable.setMaxDamage(maxDamage);
            }
            int nextDamage = damageable.getDamage() + 1;
            if (nextDamage >= maxDamage) {
                breakHeldUtilityItem(player, item, type);
                return;
            }
            damageable.setDamage(nextDamage);
            item.setItemMeta((ItemMeta) damageable);
            syncHeldItem(player, item, type);
            return;
        }

        org.bukkit.NamespacedKey key = new org.bukkit.NamespacedKey(plugin, ITEM_USES_REMAINING_KEY);
        Integer remaining = meta.getPersistentDataContainer().get(key, PersistentDataType.INTEGER);
        int nextRemaining = (remaining == null ? maxUses : remaining) - 1;
        if (nextRemaining <= 0) {
            breakHeldUtilityItem(player, item, type);
            return;
        }
        meta.getPersistentDataContainer().set(key, PersistentDataType.INTEGER, nextRemaining);
        item.setItemMeta(meta);
        syncHeldItem(player, item, type);
    }

    private void breakHeldUtilityItem(Player player, ItemStack usedItem, HallsItemType type) {
        if (sameHeldItem(player.getInventory().getItemInMainHand(), usedItem, type)) {
            player.getInventory().setItemInMainHand(null);
        } else if (sameHeldItem(player.getInventory().getItemInOffHand(), usedItem, type)) {
            player.getInventory().setItemInOffHand(null);
        } else {
            player.getInventory().setItemInMainHand(null);
        }
        world.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.8f, 1.0f);
        player.sendActionBar(Component.text(type.name() + " broke.", NamedTextColor.RED));
    }

    private void syncHeldItem(Player player, ItemStack item, HallsItemType type) {
        if (sameHeldItem(player.getInventory().getItemInMainHand(), item, type)) {
            player.getInventory().setItemInMainHand(item);
        } else if (sameHeldItem(player.getInventory().getItemInOffHand(), item, type)) {
            player.getInventory().setItemInOffHand(item);
        } else {
            player.getInventory().setItemInMainHand(item);
        }
    }

    private boolean sameHeldItem(ItemStack candidate, ItemStack item, HallsItemType type) {
        if (candidate == item || (candidate != null && item != null && candidate.equals(item))) {
            return true;
        }
        HallsItemType candidateType = session.items().itemType(candidate);
        return candidateType != null && candidateType.id().equals(type.id());
    }

    private String utilityCooldownKey(Player player, HallsItemType type) {
        return player.getUniqueId() + ":" + type.id();
    }

    private void consumeOneHeldItem(Player player) {
        ItemStack held = player.getInventory().getItemInMainHand();
        if (held.getAmount() <= 1) {
            player.getInventory().setItemInMainHand(null);
            return;
        }
        held.setAmount(held.getAmount() - 1);
        player.getInventory().setItemInMainHand(held);
    }

    @FunctionalInterface
    private interface UtilityActivation {
        boolean activate();
    }
}
