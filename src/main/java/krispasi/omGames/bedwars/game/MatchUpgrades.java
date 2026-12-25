package krispasi.omGames.bedwars.game;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.BlockPoint;
import krispasi.omGames.bedwars.model.TeamColor;
import krispasi.omGames.bedwars.upgrade.TeamUpgradeState;
import krispasi.omGames.bedwars.upgrade.TeamUpgradeType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Team;

/**
 * Team upgrades and their effects on players.
 */
public final class MatchUpgrades {
    private static final double DEFAULT_PLAYER_GRAVITY = 0.08;
    private static final Set<Material> SWORD_MATERIALS = EnumSet.of(
            Material.WOODEN_SWORD,
            Material.STONE_SWORD,
            Material.IRON_SWORD,
            Material.DIAMOND_SWORD,
            Material.MACE,
            Material.NETHERITE_SPEAR
    );
    private static final Set<Material> TOOL_EFFICIENCY_MATERIALS = EnumSet.of(
            Material.WOODEN_PICKAXE,
            Material.STONE_PICKAXE,
            Material.IRON_PICKAXE,
            Material.GOLDEN_PICKAXE,
            Material.DIAMOND_PICKAXE,
            Material.WOODEN_AXE,
            Material.STONE_AXE,
            Material.IRON_AXE,
            Material.GOLDEN_AXE,
            Material.DIAMOND_AXE,
            Material.SHEARS
    );
    private static final int HEAL_POOL_INTERVAL_TICKS = 20;
    private static final int HEAL_POOL_DURATION_TICKS = 60;
    private static final int TRAP_CHECK_INTERVAL_TICKS = 20;
    private static final long REGEN_DELAY_MILLIS = 4000L;
    private static final long REGEN_INTERVAL_MILLIS = 3000L;

    private final GameSession session;
    private final Arena arena;
    private final Map<UUID, TeamColor> assignments;
    private final List<BukkitTask> tasks;
    private final JavaPlugin plugin;
    final Map<TeamColor, TeamUpgradeState> teamUpgrades = new EnumMap<>(TeamColor.class);
    final Map<UUID, Long> lastRegenTimes = new HashMap<>();

    MatchUpgrades(GameSession session) {
        this.session = session;
        this.arena = session.arena;
        this.assignments = session.assignments;
        this.tasks = session.tasks;
        this.plugin = session.plugin;
    }

    void reset() {
        teamUpgrades.clear();
        lastRegenTimes.clear();
    }

    public void applyUpgradesTo(Player player) {
        if (player == null) {
            return;
        }
        TeamColor team = session.getTeam(player.getUniqueId());
        if (team == null) {
            return;
        }
        applyTeamUpgrades(player, team);
    }

    void initializeTeamUpgrades() {
        teamUpgrades.clear();
        for (TeamColor team : session.teamsInMatch) {
            teamUpgrades.put(team, new TeamUpgradeState());
        }
    }

    TeamUpgradeState getUpgradeState(TeamColor team) {
        if (team == null) {
            return new TeamUpgradeState();
        }
        return teamUpgrades.computeIfAbsent(team, key -> new TeamUpgradeState());
    }

    boolean hasTeamUpgrade(TeamColor team, TeamUpgradeType type) {
        return team != null && getUpgradeState(team).getTier(type) > 0;
    }

    void syncForgeTiers() {
        if (session.generatorManager == null) {
            return;
        }
        Map<TeamColor, Integer> tiers = new EnumMap<>(TeamColor.class);
        for (TeamColor team : session.teamsInMatch) {
            tiers.put(team, getUpgradeState(team).getTier(TeamUpgradeType.FORGE));
        }
        session.generatorManager.setBaseForgeTiers(tiers);
    }

    void startUpgradeTasks() {
        BukkitTask healTask = plugin.getServer().getScheduler().runTaskTimer(plugin,
                () -> session.safeRun("healPool", this::applyHealPoolTick),
                0L,
                HEAL_POOL_INTERVAL_TICKS);
        tasks.add(healTask);
        BukkitTask trapTask = plugin.getServer().getScheduler().runTaskTimer(plugin,
                () -> session.safeRun("trapCheck", session.traps()::checkTrapTriggers),
                0L,
                TRAP_CHECK_INTERVAL_TICKS);
        tasks.add(trapTask);
    }

    void startRegenTask() {
        BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin,
                () -> session.safeRun("customRegen", this::applyRegenTick),
                20L,
                20L);
        tasks.add(task);
    }

    private void applyRegenTick() {
        if (session.state != GameState.RUNNING) {
            return;
        }
        long now = System.currentTimeMillis();
        for (UUID playerId : assignments.keySet()) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.isOnline()) {
                continue;
            }
            if (!session.world().isInArenaWorld(player.getWorld()) || player.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            double maxHealth = player.getMaxHealth();
            if (player.getHealth() >= maxHealth) {
                continue;
            }
            long lastDamage = session.combat().lastDamageTimes.getOrDefault(playerId, 0L);
            if (now - lastDamage < REGEN_DELAY_MILLIS) {
                continue;
            }
            long lastRegen = lastRegenTimes.getOrDefault(playerId, 0L);
            if (now - lastRegen < REGEN_INTERVAL_MILLIS) {
                continue;
            }
            double newHealth = Math.min(maxHealth, player.getHealth() + 2.0);
            player.setHealth(newHealth);
            lastRegenTimes.put(playerId, now);
        }
    }

    private void applyHealPoolTick() {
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
            TeamUpgradeState upgrades = teamUpgrades.get(team);
            if (upgrades == null || upgrades.getTier(TeamUpgradeType.HEAL_POOL) <= 0) {
                continue;
            }
            BlockPoint base = session.bases().baseCenters.get(team);
            if (base == null) {
                continue;
            }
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
                Location location = player.getLocation();
                int dx = location.getBlockX() - base.x();
                int dz = location.getBlockZ() - base.z();
                if (dx * dx + dz * dz <= radiusSquared) {
                    player.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION,
                            HEAL_POOL_DURATION_TICKS,
                            0,
                            true,
                            false,
                            true));
                }
            }
        }
    }

    void announceTeamUpgrade(TeamColor team, Player buyer, TeamUpgradeType type, int tier) {
        if (team == null || buyer == null || type == null) {
            return;
        }
        String upgradeName = type.tierName(tier);
        Component message = Component.text(buyer.getName(), NamedTextColor.YELLOW)
                .append(Component.text(" purchased ", NamedTextColor.GRAY))
                .append(Component.text(upgradeName, NamedTextColor.GREEN));
        for (UUID playerId : assignments.keySet()) {
            if (assignments.get(playerId) != team) {
                continue;
            }
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                player.sendMessage(message);
            }
        }
    }

    void applyTeamUpgradeEffects(TeamColor team) {
        if (team == null) {
            return;
        }
        for (UUID playerId : assignments.keySet()) {
            if (assignments.get(playerId) != team) {
                continue;
            }
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                applyTeamUpgrades(player, team);
            }
        }
    }

    void applyTeamUpgrades(Player player, TeamColor team) {
        if (team == null || player == null) {
            return;
        }
        if (!session.world().isInArenaWorld(player.getWorld())) {
            return;
        }
        if (player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        TeamUpgradeState upgrades = getUpgradeState(team);
        int protectionTier = upgrades.getTier(TeamUpgradeType.PROTECTION);
        if (protectionTier > 0) {
            applyProtection(player, protectionTier);
        }
        if (upgrades.getTier(TeamUpgradeType.SHARPNESS) > 0) {
            applySharpness(player);
        }
        int hasteTier = upgrades.getTier(TeamUpgradeType.HASTE);
        if (hasteTier > 0) {
            applyHaste(player, hasteTier);
        }
        if (upgrades.getTier(TeamUpgradeType.EFFICIENCY) > 0) {
            applyEfficiency(player);
        }
        int featherTier = upgrades.getTier(TeamUpgradeType.FEATHER_FALLING);
        if (featherTier > 0) {
            applyFeatherFalling(player, featherTier);
        }
        int thornsTier = upgrades.getTier(TeamUpgradeType.THORNS);
        if (thornsTier > 0) {
            applyThorns(player, thornsTier);
        }
        if (upgrades.getTier(TeamUpgradeType.FIRE_ASPECT) > 0) {
            applyFireAspect(player);
        }
        session.attributes().applyScale(player, session.attributes().resolveEffectiveScale(upgrades.getTier(TeamUpgradeType.SCALE_DOWN)));
        session.attributes().applyMatchEventEffects(player);
    }

    private void applyProtection(Player player, int level) {
        if (level <= 0) {
            return;
        }
        ItemStack[] armor = player.getInventory().getArmorContents();
        boolean changed = false;
        for (int i = 0; i < armor.length; i++) {
            ItemStack piece = armor[i];
            if (piece == null) {
                continue;
            }
            ItemMeta meta = piece.getItemMeta();
            if (meta.getEnchantLevel(Enchantment.PROTECTION) >= level) {
                continue;
            }
            meta.addEnchant(Enchantment.PROTECTION, level, true);
            piece.setItemMeta(meta);
            armor[i] = piece;
            changed = true;
        }
        if (changed) {
            player.getInventory().setArmorContents(armor);
        }
    }

    void applySharpness(Player player) {
        applyEnchantment(player, SWORD_MATERIALS, Enchantment.SHARPNESS, 1);
    }

    private void applyHaste(Player player, int tier) {
        int amplifier = Math.max(0, tier - 1);
        player.addPotionEffect(new PotionEffect(PotionEffectType.HASTE,
                Integer.MAX_VALUE,
                amplifier,
                true,
                false,
                true));
    }

    private void applyEfficiency(Player player) {
        applyEnchantment(player, TOOL_EFFICIENCY_MATERIALS, Enchantment.EFFICIENCY, 1);
    }

    private void applyFeatherFalling(Player player, int level) {
        if (level <= 0) {
            return;
        }
        ItemStack[] armor = player.getInventory().getArmorContents();
        boolean changed = false;
        for (int i = 0; i < armor.length; i++) {
            ItemStack piece = armor[i];
            if (piece == null) {
                continue;
            }
            if (!piece.getType().name().endsWith("_BOOTS")) {
                continue;
            }
            ItemMeta meta = piece.getItemMeta();
            if (meta.getEnchantLevel(Enchantment.FEATHER_FALLING) >= level) {
                continue;
            }
            meta.addEnchant(Enchantment.FEATHER_FALLING, level, true);
            piece.setItemMeta(meta);
            armor[i] = piece;
            changed = true;
        }
        if (changed) {
            player.getInventory().setArmorContents(armor);
        }
    }

    private void applyThorns(Player player, int level) {
        if (level <= 0) {
            return;
        }
        ItemStack[] armor = player.getInventory().getArmorContents();
        boolean changed = false;
        for (int i = 0; i < armor.length; i++) {
            ItemStack piece = armor[i];
            if (piece == null) {
                continue;
            }
            ItemMeta meta = piece.getItemMeta();
            if (meta.getEnchantLevel(Enchantment.THORNS) >= level) {
                continue;
            }
            meta.addEnchant(Enchantment.THORNS, level, true);
            piece.setItemMeta(meta);
            armor[i] = piece;
            changed = true;
        }
        if (changed) {
            player.getInventory().setArmorContents(armor);
        }
    }

    void applyFireAspect(Player player) {
        applyEnchantment(player, GameSession.ATTACK_MATERIALS, Enchantment.FIRE_ASPECT, 1);
    }

    private void applyEnchantment(Player player, Set<Material> materials, Enchantment enchantment, int level) {
        ItemStack[] contents = player.getInventory().getStorageContents();
        boolean changed = false;
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (item == null || !materials.contains(item.getType())) {
                continue;
            }
            ItemMeta meta = item.getItemMeta();
            if (meta.getEnchantLevel(enchantment) >= level) {
                continue;
            }
            meta.addEnchant(enchantment, level, true);
            item.setItemMeta(meta);
            contents[i] = item;
            changed = true;
        }
        if (changed) {
            player.getInventory().setStorageContents(contents);
        }
        ItemStack offhand = player.getInventory().getItemInOffHand();
        if (offhand != null && materials.contains(offhand.getType())) {
            ItemMeta meta = offhand.getItemMeta();
            if (meta.getEnchantLevel(enchantment) < level) {
                meta.addEnchant(enchantment, level, true);
                offhand.setItemMeta(meta);
                player.getInventory().setItemInOffHand(offhand);
            }
        }
    }

    void removeHealPoolEffects(TeamColor team) {
        for (UUID playerId : assignments.keySet()) {
            if (assignments.get(playerId) != team) {
                continue;
            }
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                player.removePotionEffect(PotionEffectType.REGENERATION);
            }
        }
    }

    void clearUpgradeEffects(Player player) {
        if (player == null) {
            return;
        }
        if (session.falloutRuntime != null) {
            session.falloutRuntime.clearPlayer(player);
        }
        player.removePotionEffect(PotionEffectType.HASTE);
        player.removePotionEffect(PotionEffectType.REGENERATION);
        player.removePotionEffect(PotionEffectType.SPEED);
        player.removePotionEffect(PotionEffectType.JUMP_BOOST);
        player.removePotionEffect(PotionEffectType.BLINDNESS);
        player.removePotionEffect(PotionEffectType.SLOWNESS);
        player.removePotionEffect(PotionEffectType.MINING_FATIGUE);
        player.removePotionEffect(PotionEffectType.SLOW_FALLING);
        player.removePotionEffect(PotionEffectType.WEAKNESS);
        player.removePotionEffect(PotionEffectType.POISON);
        player.removePotionEffect(PotionEffectType.RESISTANCE);
        session.attributes().setAttributeToValue(player, GameSession.DEFAULT_PLAYER_MOVEMENT_SPEED, "MOVEMENT_SPEED");
        session.attributes().setAttributeToValue(player, GameSession.DEFAULT_PLAYER_STEP_HEIGHT, "STEP_HEIGHT");
        session.attributes().resetAttributeToDefault(player, "BLOCK_INTERACTION_RANGE");
        session.attributes().resetAttributeToDefault(player, "JUMP_STRENGTH");
        session.attributes().setAttributeToValue(player, DEFAULT_PLAYER_GRAVITY, "GRAVITY");
        session.attributes().resetAttributeToDefault(player, "KNOCKBACK_RESISTANCE");
        session.attributes().resetAttributeToDefault(player, "MAX_HEALTH");
        session.attributes().applyScale(player, GameSession.DEFAULT_PLAYER_SCALE);
        session.attributes().clampPlayerHealthToMax(player);
    }

    String toRoman(int tier) {
        return switch (tier) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            default -> String.valueOf(tier);
        };
    }
}
