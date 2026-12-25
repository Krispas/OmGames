package krispasi.omGames.bedwars.game;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.event.BedwarsMatchEventConfig;
import krispasi.omGames.bedwars.event.BedwarsMatchEventType;
import krispasi.omGames.bedwars.event.BedwarsMoonBigConfig;
import krispasi.omGames.bedwars.generator.GeneratorType;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.BlockPoint;
import krispasi.omGames.bedwars.model.TeamColor;
import krispasi.omGames.bedwars.shop.ShopCategoryType;
import krispasi.omGames.bedwars.shop.ShopConfig;
import krispasi.omGames.bedwars.shop.ShopCost;
import krispasi.omGames.bedwars.shop.ShopItemDefinition;
import krispasi.omGames.bedwars.upgrade.TeamUpgradeType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Barrel;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * The random event of a match, like Moon Big or Blood Moon, and everything it changes.
 */
public final class MatchEvents {
    private static final double BLOOD_MOON_LIFESTEAL_RATIO = 1.0;
    private static final Set<String> IN_THIS_ECONOMY_BANNED_ITEMS = Set.of();
    private static final List<TeamUpgradeType> BENEVOLENT_UPGRADE_POOL = List.of(
            TeamUpgradeType.PROTECTION,
            TeamUpgradeType.SHARPNESS,
            TeamUpgradeType.HASTE,
            TeamUpgradeType.EFFICIENCY,
            TeamUpgradeType.FEATHER_FALLING,
            TeamUpgradeType.THORNS,
            TeamUpgradeType.FIRE_ASPECT,
            TeamUpgradeType.FORGE,
            TeamUpgradeType.HEAL_POOL
    );
    private static final List<Material> MOON_BIG_DEBRIS_MATERIALS = List.of(
            Material.BASALT,
            Material.DEEPSLATE,
            Material.COBBLED_DEEPSLATE
    );
    private static final List<AsteroidLootEntry> MOON_BIG_ASTEROID_NORMAL_LOOT_POOL = List.of(
            new AsteroidLootEntry(Material.IRON_INGOT, 8, 24),
            new AsteroidLootEntry(Material.GOLD_INGOT, 4, 16),
            new AsteroidLootEntry(Material.DIAMOND, 1, 3),
            new AsteroidLootEntry(Material.EMERALD, 1, 2),
            new AsteroidLootEntry(Material.ARROW, 8, 20),
            new AsteroidLootEntry(Material.TNT, 1, 3),
            new AsteroidLootEntry(Material.GOLDEN_APPLE, 1, 2),
            new AsteroidLootEntry(Material.ENDER_PEARL, 1, 2)
    );

    private final GameSession session;
    private final BedwarsManager bedwarsManager;
    private final Arena arena;
    private final Map<UUID, TeamColor> assignments;
    private final List<BukkitTask> tasks;
    private final JavaPlugin plugin;
    final Map<BlockPoint, List<ItemStack>> moonBigAsteroidCrateLoot = new HashMap<>();
    final Map<UUID, Integer> inThisEconomyBounties = new HashMap<>();
    private final List<TeamUpgradeType> benevolentEventUpgrades = new ArrayList<>();
    private final Map<String, ShopCost> chaosShopCosts = new HashMap<>();
    private boolean matchEventRollEnabled = true;
    private boolean forcedRandomMatchEvent;
    private BedwarsMatchEventType forcedMatchEvent;
    BedwarsMatchEventType activeMatchEvent;
    private Long previousWorldTime;
    private Boolean previousDaylightCycle;

    MatchEvents(GameSession session) {
        this.session = session;
        this.bedwarsManager = session.bedwarsManager;
        this.arena = session.arena;
        this.assignments = session.assignments;
        this.tasks = session.tasks;
        this.plugin = session.plugin;
    }

    void reset() {
        moonBigAsteroidCrateLoot.clear();
        inThisEconomyBounties.clear();
        benevolentEventUpgrades.clear();
        chaosShopCosts.clear();
        activeMatchEvent = null;
        previousWorldTime = null;
        previousDaylightCycle = null;
    }

    public void handleInThisEconomyKill(UUID killerId, UUID victimId, Location dropLocation) {
        if (activeMatchEvent != BedwarsMatchEventType.IN_THIS_ECONOMY || killerId == null || victimId == null) {
            return;
        }
        if (!session.isParticipant(killerId) || !session.isParticipant(victimId) || killerId.equals(victimId)) {
            return;
        }
        int victimWorth = Math.max(GameSession.IN_THIS_ECONOMY_MIN_BOUNTY,
                inThisEconomyBounties.getOrDefault(victimId, GameSession.IN_THIS_ECONOMY_MIN_BOUNTY));
        int killerWorth = Math.max(GameSession.IN_THIS_ECONOMY_MIN_BOUNTY,
                inThisEconomyBounties.getOrDefault(killerId, GameSession.IN_THIS_ECONOMY_MIN_BOUNTY));
        inThisEconomyBounties.put(victimId, Math.max(GameSession.IN_THIS_ECONOMY_MIN_BOUNTY, victimWorth - 1));
        inThisEconomyBounties.put(killerId, Math.max(GameSession.IN_THIS_ECONOMY_MIN_BOUNTY, killerWorth + 1));

        Player killer = Bukkit.getPlayer(killerId);
        if (killer != null && killer.isOnline() && session.world().isInArenaWorld(killer.getWorld())) {
            session.inventories().giveItem(killer, new ItemStack(Material.DIAMOND, victimWorth));
            session.inventories().giveItem(killer, new ItemStack(Material.EMERALD, victimWorth));
        } else if (dropLocation != null && dropLocation.getWorld() != null) {
            dropLocation.getWorld().dropItemNaturally(dropLocation, new ItemStack(Material.DIAMOND, victimWorth));
            dropLocation.getWorld().dropItemNaturally(dropLocation, new ItemStack(Material.EMERALD, victimWorth));
        }
        session.sidebar().updateSidebars();
    }

    public void setMoonBigAsteroidCrateLoot(BlockPoint point, List<ItemStack> loot) {
        if (point == null) {
            return;
        }
        if (loot == null || loot.isEmpty()) {
            moonBigAsteroidCrateLoot.remove(point);
            return;
        }
        List<ItemStack> stored = new ArrayList<>();
        for (ItemStack item : loot) {
            if (item == null || item.getType() == Material.AIR || item.getAmount() <= 0) {
                continue;
            }
            stored.add(item.clone());
        }
        if (stored.isEmpty()) {
            moonBigAsteroidCrateLoot.remove(point);
            return;
        }
        moonBigAsteroidCrateLoot.put(point, stored);
    }

    public List<ItemStack> claimMoonBigAsteroidCrateLoot(BlockPoint point) {
        if (point == null) {
            return List.of();
        }
        List<ItemStack> stored = moonBigAsteroidCrateLoot.remove(point);
        if (stored == null || stored.isEmpty()) {
            return List.of();
        }
        List<ItemStack> claimed = new ArrayList<>(stored.size());
        for (ItemStack item : stored) {
            if (item == null || item.getType() == Material.AIR || item.getAmount() <= 0) {
                continue;
            }
            claimed.add(item.clone());
        }
        return claimed;
    }

    void rollMatchEvent() {
        activeMatchEvent = null;
        benevolentEventUpgrades.clear();
        if (!matchEventRollEnabled) {
            return;
        }
        if (forcedMatchEvent != null) {
            activeMatchEvent = forcedMatchEvent;
            return;
        }
        BedwarsMatchEventConfig config = bedwarsManager.getMatchEventConfig();
        if (config == null || !config.isEnabled() || !config.hasEligibleEvents()) {
            return;
        }
        if (forcedRandomMatchEvent) {
            activeMatchEvent = pickWeightedMatchEvent(config);
            return;
        }
        double roll = ThreadLocalRandom.current().nextDouble(100.0);
        if (roll >= config.chancePercent()) {
            return;
        }
        activeMatchEvent = pickWeightedMatchEvent(config);
    }

    private BedwarsMatchEventType pickWeightedMatchEvent(BedwarsMatchEventConfig config) {
        if (config == null) {
            return null;
        }
        int totalWeight = 0;
        for (BedwarsMatchEventType type : BedwarsMatchEventType.values()) {
            totalWeight += Math.max(0, config.weight(type));
        }
        if (totalWeight <= 0) {
            return null;
        }
        int roll = ThreadLocalRandom.current().nextInt(totalWeight);
        int current = 0;
        for (BedwarsMatchEventType type : BedwarsMatchEventType.values()) {
            current += Math.max(0, config.weight(type));
            if (roll < current) {
                return type;
            }
        }
        return null;
    }

    void applyPreMatchEventSetup() {
        if (activeMatchEvent == BedwarsMatchEventType.BENEVOLENT_UPGRADES) {
            List<TeamUpgradeType> pool = new ArrayList<>(BENEVOLENT_UPGRADE_POOL);
            Collections.shuffle(pool);
            int count = Math.min(3, pool.size());
            for (int i = 0; i < count; i++) {
                TeamUpgradeType type = pool.get(i);
                benevolentEventUpgrades.add(type);
                for (TeamColor team : session.teamsInMatch) {
                    session.upgrades().getUpgradeState(team).setTier(type, type.maxTier());
                }
            }
            return;
        }
        if (activeMatchEvent != BedwarsMatchEventType.CHAOS) {
            return;
        }
        for (TeamColor team : session.teamsInMatch) {
            session.upgrades().getUpgradeState(team).setTier(TeamUpgradeType.FORGE, TeamUpgradeType.FORGE.maxTier());
        }
        session.phases().tier2Triggered = true;
        session.phases().tier3Triggered = true;
    }

    void applyMatchEventRotatingOverrides() {
        if (activeMatchEvent != BedwarsMatchEventType.APRIL_FOOLS) {
            return;
        }
        String bedrockId = session.rotatingItems().normalizeItemId("bedrock");
        String ridingFireballId = session.rotatingItems().normalizeItemId("riding_fireball");
        java.util.List<String> forcedAprilFoolsItems = new java.util.ArrayList<>();
        if (bedrockId != null && session.rotatingItems().isRotatingItemCandidate(bedrockId)) {
            forcedAprilFoolsItems.add(bedrockId);
        }
        if (ridingFireballId != null
                && session.rotatingItems().isRotatingItemCandidate(ridingFireballId)
                && !forcedAprilFoolsItems.contains(ridingFireballId)) {
            forcedAprilFoolsItems.add(ridingFireballId);
        }
        if (forcedAprilFoolsItems.isEmpty()) {
            return;
        }
        int target = 2;
        java.util.LinkedHashSet<String> adjusted = new java.util.LinkedHashSet<>();
        for (String forcedId : forcedAprilFoolsItems) {
            if (adjusted.size() >= target) {
                break;
            }
            adjusted.add(forcedId);
        }
        for (String id : session.rotatingItems().rotatingItemIds) {
            if (adjusted.size() >= target) {
                break;
            }
            if (!adjusted.contains(id)) {
                adjusted.add(id);
            }
        }
        if (adjusted.size() < target) {
            for (String candidate : session.rotatingItems().getRotatingItemCandidateIds()) {
                if (adjusted.size() >= target) {
                    break;
                }
                if (!adjusted.contains(candidate)) {
                    adjusted.add(candidate);
                }
            }
        }
        session.rotatingItems().rotatingItemIds.clear();
        session.rotatingItems().rotatingItemIds.addAll(adjusted);
    }

    void applyPreStartGeneratorEventOverrides() {
        if (session.generatorManager == null || activeMatchEvent != BedwarsMatchEventType.CHAOS) {
            return;
        }
        session.generatorManager.setDiamondTier(3);
        session.generatorManager.setEmeraldTier(3);
    }

    void applyMatchEventToParticipants() {
        if (activeMatchEvent == null) {
            return;
        }
        for (UUID playerId : assignments.keySet()) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null) {
                continue;
            }
            session.upgrades().applyTeamUpgrades(player, assignments.get(playerId));
        }
    }

    void startMatchEventTasks() {
        if (activeMatchEvent == null || plugin == null) {
            return;
        }
        if (activeMatchEvent == BedwarsMatchEventType.MOON_BIG) {
            prepareBloodMoonWorld();
            startMoonBigAsteroidLoop();
            BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
                World world = arena.getWorld();
                if (world == null) {
                    return;
                }
                world.setTime(18000L);
            }, 0L, 40L);
            tasks.add(task);
            return;
        }
        if (activeMatchEvent == BedwarsMatchEventType.BLOOD_MOON) {
            prepareBloodMoonWorld();
            BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
                World world = arena.getWorld();
                if (world == null) {
                    return;
                }
                world.setTime(18000L);
                Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(200, 20, 20), 1.2f);
                for (UUID playerId : assignments.keySet()) {
                    Player player = Bukkit.getPlayer(playerId);
                    if (player == null || !session.world().isInArenaWorld(player.getWorld()) || player.getGameMode() == GameMode.SPECTATOR) {
                        continue;
                    }
                    Location location = player.getLocation().add(0, 1.0, 0);
                    world.spawnParticle(Particle.DUST, location, 10, 0.45, 0.7, 0.45, 0.01, dust);
                }
            }, 0L, 20L);
            tasks.add(task);
            return;
        }
        if (activeMatchEvent == BedwarsMatchEventType.FALLOUT) {
            if (session.falloutRuntime != null) {
                session.falloutRuntime.start();
            }
            return;
        }
        if (activeMatchEvent == BedwarsMatchEventType.THE_RAPTURE) {
            if (session.raptureRuntime != null) {
                session.raptureRuntime.start();
            }
            return;
        }
        if (activeMatchEvent == BedwarsMatchEventType.APRIL_FOOLS) {
            BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
                World world = arena.getWorld();
                if (world == null) {
                    return;
                }
                for (UUID playerId : assignments.keySet()) {
                    Player player = Bukkit.getPlayer(playerId);
                    if (player == null || !session.world().isInArenaWorld(player.getWorld()) || player.getGameMode() == GameMode.SPECTATOR) {
                        continue;
                    }
                    world.spawnParticle(Particle.NOTE,
                            player.getLocation().add(0, 1.0, 0),
                            6,
                            0.35,
                            0.5,
                            0.35,
                            1.0);
                }
            }, 20L, 20L);
            tasks.add(task);
        }
    }

    private void rememberWorldTime(long time, boolean advancing) {
        if (session.world().worldJournal != null) {
            session.world().worldJournal.recordTime(time, advancing);
        }
    }

    void rememberAsteroidPath(World world, Material material, BlockPoint min, BlockPoint max) {
        if (session.world().worldJournal != null) {
            session.world().worldJournal.recordSweep(world, material, min, max);
        }
    }

    private void prepareBloodMoonWorld() {
        World world = arena.getWorld();
        if (world == null) {
            return;
        }
        if (previousWorldTime == null) {
            previousWorldTime = world.getTime();
        }
        if (previousDaylightCycle == null) {
            previousDaylightCycle = world.getGameRuleValue(GameRules.ADVANCE_TIME);
            rememberWorldTime(previousWorldTime, !Boolean.FALSE.equals(previousDaylightCycle));
        }
        world.setGameRule(GameRules.ADVANCE_TIME, false);
        world.setTime(18000L);
    }

    private void startMoonBigAsteroidLoop() {
        if (session.moonBigAsteroidRuntime != null) {
            session.moonBigAsteroidRuntime.startLoop();
        }
    }

    double resolveMoonBigAsteroidIntervalSeconds(BedwarsMoonBigConfig config) {
        if (config == null) {
            return 0.0;
        }
        double elapsedSeconds = 0.0;
        if (session.matchStartMillis > 0L) {
            elapsedSeconds = Math.max(0.0, (System.currentTimeMillis() - session.matchStartMillis) / 1000.0);
        }
        int totalDuration = 0;
        if (arena != null && arena.getEventSettings() != null) {
            totalDuration = Math.max(0, arena.getEventSettings().getGameEndDelay());
        }
        double ratio = totalDuration > 0 ? Math.min(1.0, elapsedSeconds / totalDuration) : 1.0;
        double minInterval = lerp(config.startIntervalMinSeconds(), config.endIntervalMinSeconds(), ratio);
        double maxInterval = lerp(config.startIntervalMaxSeconds(), config.endIntervalMaxSeconds(), ratio);
        if (maxInterval < minInterval) {
            double swap = minInterval;
            minInterval = maxInterval;
            maxInterval = swap;
        }
        if (maxInterval <= 0.0) {
            return 0.0;
        }
        if (Math.abs(maxInterval - minInterval) < 0.0001) {
            return Math.max(0.0, maxInterval) * 0.1;
        }
        return ThreadLocalRandom.current().nextDouble(minInterval, maxInterval) * 0.1;
    }

    void spawnMoonBigAsteroidParticles(World world, Location location, int radius) {
        if (world == null || location == null) {
            return;
        }
        int tailSteps = Math.max(8, radius * 10);
        double stepDistance = 0.45;
        double tubeRadius = Math.max(0.35, radius * 0.45);
        for (int step = 0; step <= tailSteps; step++) {
            double progress = step / (double) tailSteps;
            double yOffset = step * stepDistance;
            Location tail = location.clone().add(0.0, yOffset, 0.0);
            double density = 1.0 - (progress * 0.25);
            int flameCount = Math.max(3, (int) Math.round(density * ((radius * 2) + 3)));
            int smokeCount = Math.max(2, (int) Math.round(density * ((radius * 2) + 2)));
            double spread = tubeRadius;
            world.spawnParticle(Particle.FLAME, tail, flameCount, spread, 0.06, spread, 0.01);
            world.spawnParticle(Particle.SMOKE, tail, smokeCount, spread, 0.06, spread, 0.008);
        }
    }

    void handleMoonBigAsteroidImpact(Location location, int radius, BedwarsMoonBigConfig config) {
        if (location == null || config == null) {
            return;
        }
        World world = location.getWorld();
        if (world == null) {
            return;
        }
        float power = (float) (radius * config.explosionPowerMultiplier());
        world.createExplosion(location, power, false, false);
        world.spawnParticle(Particle.EXPLOSION, location, 1);
        world.playSound(location, Sound.ENTITY_GENERIC_EXPLODE, 8.0f, 0.9f);
        damageMoonBigAsteroidImpact(world, location, radius);
        placeMoonBigAsteroidDebris(location, radius, config);
    }

    private void damageMoonBigAsteroidImpact(World world, Location location, int radius) {
        if (world == null || location == null) {
            return;
        }
        double range = Math.max(2.0, radius + 1.0);
        for (org.bukkit.entity.Entity entity : world.getNearbyEntities(location, range, range, range)) {
            if (!(entity instanceof LivingEntity living)) {
                continue;
            }
            if (living instanceof Player player && player.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            living.damage(2.0);
        }
    }

    private void placeMoonBigAsteroidDebris(Location impact,
                                              int radius,
                                              BedwarsMoonBigConfig config) {
        if (impact == null || config == null) {
            return;
        }
        World world = impact.getWorld();
        if (world == null) {
            return;
        }
        int centerX = impact.getBlockX();
        int centerY = impact.getBlockY();
        int centerZ = impact.getBlockZ();
        boolean spawnCrate = true;
        double missingChance = config.missingBlockChance();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx * dx + dy * dy + dz * dz > radius * radius) {
                        continue;
                    }
                    if (spawnCrate && dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    if (ThreadLocalRandom.current().nextDouble() < missingChance) {
                        continue;
                    }
                    int x = centerX + dx;
                    int y = centerY + dy;
                    int z = centerZ + dz;
                    Block block = world.getBlockAt(x, y, z);
                    if (!block.getType().isAir()) {
                        continue;
                    }
                    Material material = MOON_BIG_DEBRIS_MATERIALS.get(
                            ThreadLocalRandom.current().nextInt(MOON_BIG_DEBRIS_MATERIALS.size()));
                    session.world().rememberOriginalBlock(block);
                    block.setType(material, false);
                    session.world().placedBlocks.add(new BlockPoint(x, y, z));
                }
            }
        }
        if (spawnCrate) {
            placeMoonBigAsteroidCrate(world, centerX, centerY, centerZ);
        }
    }

    private Block placeMoonBigAsteroidCrate(World world, int centerX, int centerY, int centerZ) {
        if (world == null) {
            return null;
        }
        int clampedY = Math.max(world.getMinHeight(), Math.min(world.getMaxHeight() - 1, centerY));
        Block crateBlock = world.getBlockAt(centerX, clampedY, centerZ);
        if (session.world().placedBlocks.contains(new BlockPoint(crateBlock.getX(), crateBlock.getY(), crateBlock.getZ()))) {
            session.world().placedBlocks.remove(new BlockPoint(crateBlock.getX(), crateBlock.getY(), crateBlock.getZ()));
        }
        session.world().rememberOriginalBlock(crateBlock);
        crateBlock.setType(Material.BARREL, false);
        session.world().placedBlocks.add(new BlockPoint(crateBlock.getX(), crateBlock.getY(), crateBlock.getZ()));
        BlockState state = crateBlock.getState();
        if (state instanceof Barrel barrel) {
            barrel.setCustomName("Asteroid Crate");
            List<ItemStack> loot = createMoonBigAsteroidCrateLoot();
            setMoonBigAsteroidCrateLoot(
                    new BlockPoint(crateBlock.getX(), crateBlock.getY(), crateBlock.getZ()),
                    loot);
            barrel.getInventory().clear();
            barrel.update(true, false);
        }
        return crateBlock;
    }

    private List<ItemStack> createMoonBigAsteroidCrateLoot() {
        List<ItemStack> loot = new ArrayList<>();
        AsteroidLootEntry normal = pickRandomNormalAsteroidLoot();
        if (normal != null) {
            int amount = normal.rollAmount();
            if (amount > 0) {
                loot.add(new ItemStack(normal.material(), amount));
            }
        }
        ShopItemDefinition rotating = pickRandomRotatingAsteroidLoot();
        if (rotating != null) {
            ItemStack rotatingItem = rotating.createPurchaseItem(null);
            if (rotatingItem != null && rotatingItem.getType() != Material.AIR && rotatingItem.getAmount() > 0) {
                loot.add(rotatingItem);
            }
        }
        return loot;
    }

    double lerp(double start, double end, double t) {
        double clamped = Math.max(0.0, Math.min(1.0, t));
        return start + (end - start) * clamped;
    }

    private AsteroidLootEntry pickRandomNormalAsteroidLoot() {
        if (MOON_BIG_ASTEROID_NORMAL_LOOT_POOL.isEmpty()) {
            return null;
        }
        return MOON_BIG_ASTEROID_NORMAL_LOOT_POOL.get(
                ThreadLocalRandom.current().nextInt(MOON_BIG_ASTEROID_NORMAL_LOOT_POOL.size()));
    }

    private ShopItemDefinition pickRandomRotatingAsteroidLoot() {
        ShopConfig config = bedwarsManager.getShopConfig();
        if (config == null) {
            return null;
        }
        krispasi.omGames.bedwars.shop.ShopCategory category = config.getCategory(ShopCategoryType.ROTATING);
        if (category == null || category.getEntries().isEmpty()) {
            return null;
        }
        List<ShopItemDefinition> pool = new ArrayList<>();
        for (String id : category.getEntries().values()) {
            String normalized = session.rotatingItems().normalizeItemId(id);
            if (normalized == null) {
                continue;
            }
            ShopItemDefinition definition = config.getItem(normalized);
            if (definition != null) {
                pool.add(definition);
            }
        }
        if (pool.isEmpty()) {
            return null;
        }
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    void restoreMatchEventWorldState() {
        World world = arena.getWorld();
        if (world == null) {
            previousWorldTime = null;
            previousDaylightCycle = null;
            return;
        }
        if (previousDaylightCycle != null) {
            world.setGameRule(GameRules.ADVANCE_TIME, previousDaylightCycle);
        }
        if (previousWorldTime != null) {
            world.setTime(previousWorldTime);
        }
        previousWorldTime = null;
        previousDaylightCycle = null;
    }

    void announceMatchEvent() {
        if (activeMatchEvent == null || plugin == null) {
            return;
        }
        session.broadcast(Component.text("Match Event: ", NamedTextColor.AQUA)
                .append(Component.text(activeMatchEvent.displayName(), NamedTextColor.YELLOW)));
        if (activeMatchEvent == BedwarsMatchEventType.BENEVOLENT_UPGRADES && !benevolentEventUpgrades.isEmpty()) {
            List<String> upgrades = new ArrayList<>();
            for (TeamUpgradeType type : benevolentEventUpgrades) {
                upgrades.add(type.tierName(type.maxTier()));
            }
            session.broadcast(Component.text("Rolled Upgrades: ", NamedTextColor.GRAY)
                    .append(Component.text(String.join(", ", upgrades), NamedTextColor.GREEN)));
        }
        BukkitTask task = plugin.getServer().getScheduler().runTaskLater(plugin, () ->
                        session.showTitleAll(Component.text(activeMatchEvent.displayName(), NamedTextColor.GOLD),
                                Component.text(activeMatchEvent.subtitle(), NamedTextColor.GRAY)),
                10L);
        tasks.add(task);
    }

    public boolean isMatchEventRollEnabled() {
        return matchEventRollEnabled;
    }

    public void setMatchEventRollEnabled(boolean enabled) {
        matchEventRollEnabled = enabled;
    }

    public boolean toggleMatchEventRollEnabled() {
        matchEventRollEnabled = !matchEventRollEnabled;
        return matchEventRollEnabled;
    }

    public boolean isForcedRandomMatchEvent() {
        return forcedRandomMatchEvent;
    }

    public void setForcedRandomMatchEvent(boolean forcedRandomMatchEvent) {
        this.forcedRandomMatchEvent = forcedRandomMatchEvent;
        if (forcedRandomMatchEvent) {
            forcedMatchEvent = null;
            matchEventRollEnabled = true;
        }
    }

    public BedwarsMatchEventType getForcedMatchEvent() {
        return forcedMatchEvent;
    }

    public void setForcedMatchEvent(BedwarsMatchEventType forcedMatchEvent) {
        this.forcedMatchEvent = forcedMatchEvent;
        if (forcedMatchEvent != null) {
            forcedRandomMatchEvent = false;
            matchEventRollEnabled = true;
        }
    }

    public void clearForcedMatchEventSelection() {
        forcedRandomMatchEvent = false;
        forcedMatchEvent = null;
    }

    public BedwarsMatchEventType getActiveMatchEvent() {
        return activeMatchEvent;
    }

    public double getCrystalContactDamage(double configuredDamage) {
        return configuredDamage > 0.0 ? configuredDamage : 1.0;
    }

    public ShopCost getEffectiveShopCost(ShopItemDefinition item) {
        if (item == null) {
            return null;
        }
        ShopCost cost = item.getCost();
        if (cost == null || !cost.isValid()) {
            return cost;
        }
        if (activeMatchEvent == BedwarsMatchEventType.CHAOS) {
            return resolveChaosShopCost("item:" + item.getId());
        }
        return cost;
    }

    ShopCost resolveChaosShopCost(String key) {
        if (key == null || key.isBlank()) {
            return randomChaosShopCost();
        }
        return chaosShopCosts.computeIfAbsent(key, ignored -> randomChaosShopCost());
    }

    private ShopCost randomChaosShopCost() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int roll = random.nextInt(4);
        return switch (roll) {
            case 0 -> new ShopCost(Material.IRON_INGOT, random.nextInt(1, 257+64));
            case 1 -> new ShopCost(Material.GOLD_INGOT, random.nextInt(1, 33));
            case 2 -> new ShopCost(Material.EMERALD, random.nextInt(1, 25));
            default -> new ShopCost(Material.DIAMOND, random.nextInt(1, 17));
        };
    }

    public String getShopItemBlockedByMatchEventReason(ShopItemDefinition item) {
        if (item == null || activeMatchEvent == null) {
            return null;
        }
        if (activeMatchEvent == BedwarsMatchEventType.MOON_BIG && item.getMaterial() == Material.MACE) {
            return "Disabled during " + activeMatchEvent.displayName();
        }
        if (activeMatchEvent == BedwarsMatchEventType.IN_THIS_ECONOMY
                && IN_THIS_ECONOMY_BANNED_ITEMS.contains(item.getId())) {
            return "Disabled during " + activeMatchEvent.displayName();
        }
        return null;
    }

    public Material adjustGeneratedResourceMaterial(GeneratorType generatorType, Material baseMaterial) {
        if (baseMaterial == null || activeMatchEvent != BedwarsMatchEventType.IN_THIS_ECONOMY) {
            return baseMaterial;
        }
        if (generatorType == GeneratorType.DIAMOND || generatorType == GeneratorType.EMERALD) {
            return Material.GOLD_INGOT;
        }
        return baseMaterial;
    }

    public int adjustGeneratedResourceAmount(GeneratorType generatorType, Material material, int baseAmount) {
        int amount = Math.max(0, baseAmount);
        if (amount <= 0 || activeMatchEvent != BedwarsMatchEventType.IN_THIS_ECONOMY || material == null) {
            return amount;
        }
        if ((generatorType == GeneratorType.DIAMOND || generatorType == GeneratorType.EMERALD)
                && material == Material.GOLD_INGOT) {
            return amount;
        }
        return switch (material) {
            case DIAMOND, EMERALD -> 0;
            case GOLD_INGOT -> {
                int halved = amount / 2;
                if ((amount & 1) == 1 && ThreadLocalRandom.current().nextBoolean()) {
                    halved++;
                }
                yield Math.max(0, halved);
            }
            case IRON_INGOT -> Math.max(0, amount * 2);
            default -> amount;
        };
    }

    public void handleMatchEventDamage(Player attacker, Player victim, double finalDamage) {
        if (attacker == null || victim == null || finalDamage <= 0.0) {
            return;
        }
        if (activeMatchEvent != BedwarsMatchEventType.BLOOD_MOON) {
            return;
        }
        TeamColor attackerTeam = session.getTeam(attacker.getUniqueId());
        TeamColor victimTeam = session.getTeam(victim.getUniqueId());
        if (attackerTeam == null || victimTeam == null || attackerTeam == victimTeam) {
            return;
        }
        double healAmount = finalDamage * BLOOD_MOON_LIFESTEAL_RATIO;
        if (healAmount <= 0.0) {
            return;
        }
        if (plugin == null) {
            healBloodMoonAttacker(attacker, healAmount);
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> healBloodMoonAttacker(attacker, healAmount));
    }

    private void healBloodMoonAttacker(Player attacker, double healAmount) {
        if (attacker == null || healAmount <= 0.0 || !attacker.isOnline()) {
            return;
        }
        if (!session.isParticipant(attacker.getUniqueId()) || !session.world().isInArenaWorld(attacker.getWorld())) {
            return;
        }
        double currentHealth = attacker.getHealth();
        double newHealth = Math.min(attacker.getMaxHealth(), currentHealth + healAmount);
        if (newHealth <= currentHealth) {
            return;
        }
        attacker.setHealth(newHealth);
        attacker.getWorld().spawnParticle(Particle.HEART,
                attacker.getLocation().add(0.0, 1.0, 0.0),
                2,
                0.25,
                0.35,
                0.25,
                0.0);
    }

    private record AsteroidLootEntry(Material material, int minAmount, int maxAmount) {
        int rollAmount() {
            if (maxAmount <= minAmount) {
                return Math.max(0, minAmount);
            }
            return ThreadLocalRandom.current().nextInt(minAmount, maxAmount + 1);
        }
    }
}
