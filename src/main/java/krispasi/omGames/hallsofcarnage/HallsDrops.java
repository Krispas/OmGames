package krispasi.omGames.hallsofcarnage;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Items that lie on the floor, with their own simple physics.
 */
final class HallsDrops {
    private static final int DISPLAY_INTERPOLATION_DELAY_TICKS = 1;
    private static final int DISPLAY_TELEPORT_DURATION_TICKS = 2;
    private static final double DROP_DISPLAY_SUPPORT_OFFSET = 0.08;
    private static final double DROP_SETTLE_VELOCITY_SQUARED = 0.0016;

    private final HallsSession session;
    private final JavaPlugin plugin;
    private final World world;
    private final HallsConfig.BlockPoint origin;
    private final Map<String, HallsItemType> itemTypes;
    final Map<UUID, PhysicsDrop> physicsDrops = new HashMap<>();
    private BukkitTask physicsDropTask;

    HallsDrops(HallsSession session) {
        this.session = session;
        this.plugin = session.plugin;
        this.world = session.world;
        this.origin = session.origin;
        this.itemTypes = session.itemTypes;
    }

    public boolean handleTrapPufferfishDeath(org.bukkit.entity.LivingEntity entity) {
        if (entity == null || !entity.getScoreboardTags().contains("omgames_hoc_trap")
                || entity.getType() != org.bukkit.entity.EntityType.PUFFERFISH) {
            return false;
        }
        HallsItemType type = itemTypes.get("raw_pufferfish");
        ItemStack drop = type == null
                ? new ItemStack(Material.PUFFERFISH)
                : HallsItemFactory.create(plugin, type, 1);
        dropSessionItem(entity.getLocation(), drop);
        return true;
    }

    public boolean handlePhysicsDropPickup(Player player, Entity entity) {
        if (player == null || entity == null || !session.running || !player.getWorld().equals(world)) {
            return false;
        }
        if (session.lives().ghostPlayers.contains(player.getUniqueId())) {
            player.sendActionBar(Component.text("Ghosts cannot pick up items.", NamedTextColor.GRAY));
            return true;
        }
        PhysicsDrop drop = physicsDrops.get(entity.getUniqueId());
        if (drop == null) {
            return false;
        }
        if (session.items().isCoinItem(drop.stack())) {
            int gained = session.storage().multipliedCoins(Math.max(1, drop.stack().getAmount()));
            session.storage().coins += gained;
            session.storage().addRunShame(gained);
            removePhysicsDrop(drop);
            world.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.7f, 1.8f);
            return true;
        }
        if (!player.getInventory().getItemInMainHand().getType().isAir()) {
            player.sendActionBar(Component.text("Use an empty hand to pick up Halls items.", NamedTextColor.RED));
            return true;
        }
        int slot = player.getInventory().getHeldItemSlot();
        ItemStack held = player.getInventory().getItem(slot);
        if (held != null && !held.getType().isAir()) {
            player.sendActionBar(Component.text("Your hotbar is full.", NamedTextColor.RED));
            return true;
        }
        player.getInventory().setItem(slot, drop.stack().clone());
        removePhysicsDrop(drop);
        world.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.7f, 1.4f);
        return true;
    }

    public boolean handlePlayerDroppedItem(Player player, org.bukkit.entity.Item itemDrop) {
        if (player == null || itemDrop == null || !session.running || !player.getWorld().equals(world)) {
            return false;
        }
        if (session.lives().ghostPlayers.contains(player.getUniqueId())) {
            itemDrop.remove();
            return true;
        }
        ItemStack stack = itemDrop.getItemStack();
        if (stack == null || stack.getType().isAir() || HallsPlayerItems.isLockedSlotItem(plugin, stack)) {
            return false;
        }
        Location location = itemDrop.getLocation();
        Vector velocity = itemDrop.getVelocity();
        itemDrop.remove();
        dropSessionItem(location, stack, velocity);
        return true;
    }

    void dropBossRandomScrap(Location dropLocation, int amount) {
        if (dropLocation == null || amount <= 0) {
            return;
        }
        HallsBreakables.PropReward[] scraps = {HallsBreakables.PropReward.WOOD_SCRAP, HallsBreakables.PropReward.IRON_SCRAP, HallsBreakables.PropReward.DIAMOND_SCRAP, HallsBreakables.PropReward.REDSTONE_SCRAP};
        Random random = new Random();
        for (int i = 0; i < amount; i++) {
            HallsBreakables.PropReward selected = scraps[random.nextInt(scraps.length)];
            switch (selected) {
                case WOOD_SCRAP -> dropSessionItem(dropLocation,
                        session.items().scrapItem(Material.STICK, "Wood Scrap", NamedTextColor.GOLD, HallsBreakables.PropReward.WOOD_SCRAP, 1));
                case IRON_SCRAP -> dropSessionItem(dropLocation,
                        session.items().scrapItem(Material.RAW_IRON, "Iron Scrap", NamedTextColor.GRAY, HallsBreakables.PropReward.IRON_SCRAP, 1));
                case DIAMOND_SCRAP -> dropSessionItem(dropLocation,
                        session.items().scrapItem(Material.DIAMOND, "Diamond Scrap", NamedTextColor.AQUA, HallsBreakables.PropReward.DIAMOND_SCRAP, 1));
                case REDSTONE_SCRAP -> dropSessionItem(dropLocation,
                        session.items().scrapItem(Material.REDSTONE, "Redstone Scrap", NamedTextColor.RED, HallsBreakables.PropReward.REDSTONE_SCRAP, 1));
            }
        }
    }

    void dropSessionItem(Location location, ItemStack stack) {
        Vector velocity = new Vector((Math.random() - 0.5) * 0.18, 0.22, (Math.random() - 0.5) * 0.18);
        dropSessionItem(location, stack, velocity);
    }

    void dropSessionItem(Location location, ItemStack stack, Vector velocity) {
        if (location == null || stack == null || stack.getType().isAir()) {
            return;
        }
        int amount = shouldSplitSessionDrop(stack) ? Math.max(1, stack.getAmount()) : 1;
        for (int i = 0; i < amount; i++) {
            ItemStack singleStack = stack.clone();
            singleStack.setAmount(shouldSplitSessionDrop(stack) ? 1 : stack.getAmount());
            if (session.items().isScrapItem(singleStack)) {
                session.items().markUniqueScrapItem(singleStack);
            }
            Vector splitVelocity = velocity == null ? new Vector() : velocity.clone();
            if (amount > 1) {
                splitVelocity.add(new Vector((Math.random() - 0.5) * 0.12, 0.03 * (i % 3), (Math.random() - 0.5) * 0.12));
            }
            dropSingleSessionItem(location, singleStack, splitVelocity);
        }
    }

    private boolean shouldSplitSessionDrop(ItemStack stack) {
        return stack.getType() != Material.ARROW && stack.getType() != Material.FIREWORK_ROCKET;
    }

    private void dropSingleSessionItem(Location location, ItemStack stack, Vector velocity) {
        Location spawnLocation = location.clone().add(0.0, 0.2, 0.0);
        ItemDisplay display = world.spawn(spawnLocation, ItemDisplay.class, entity -> {
            entity.setItemStack(stack.clone());
            entity.setInterpolationDelay(DISPLAY_INTERPOLATION_DELAY_TICKS);
            entity.setTeleportDuration(DISPLAY_TELEPORT_DURATION_TICKS);
            entity.setBillboard(Display.Billboard.FIXED);
            entity.setItemDisplayTransform(sessionDropDisplayTransform(stack));
            entity.setTransformation(sessionDropTransformation(stack));
            entity.setPersistent(false);
            entity.addScoreboardTag("omgames_hoc_physics_drop");
        });
        Interaction interaction = world.spawn(spawnLocation.clone().add(0.0, -0.15, 0.0), Interaction.class, entity -> {
            entity.setInteractionWidth(0.8f);
            entity.setInteractionHeight(0.8f);
            entity.setResponsive(true);
            entity.setPersistent(false);
            entity.addScoreboardTag("omgames_hoc_physics_drop");
        });
        PhysicsDrop drop = new PhysicsDrop(interaction.getUniqueId(), display.getUniqueId(), stack.clone(), spawnLocation,
                velocity == null ? new Vector() : velocity.clone().multiply(0.65));
        physicsDrops.put(interaction.getUniqueId(), drop);
        physicsDrops.put(display.getUniqueId(), drop);
        startPhysicsDropTask();
    }

    private Transformation sessionDropTransformation(ItemStack stack) {
        float yaw = (float) (Math.random() * Math.PI * 2.0);
        Quaternionf rotation = new Quaternionf().rotateY(yaw);
        if (!usesGuiDropDisplay(stack)) {
            rotation.rotateX((float) Math.toRadians(90.0));
        }
        return new Transformation(
                new Vector3f(),
                rotation,
                new Vector3f(randomDisplayScale(0.75f), randomDisplayScale(0.75f), randomDisplayScale(0.75f)),
                new Quaternionf());
    }

    private ItemDisplay.ItemDisplayTransform sessionDropDisplayTransform(ItemStack stack) {
        return usesGuiDropDisplay(stack) ? ItemDisplay.ItemDisplayTransform.GUI : ItemDisplay.ItemDisplayTransform.NONE;
    }

    private boolean usesGuiDropDisplay(ItemStack stack) {
        return stack != null && stack.getType() == Material.TRIDENT;
    }

    BlockData displayBlockData(Material material, String configured) {
        if (configured == null || configured.isBlank()) {
            return material.createBlockData();
        }
        try {
            if (configured.startsWith("minecraft:") || configured.startsWith(material.getKey().asString())) {
                return Bukkit.createBlockData(configured);
            }
            String suffix = configured.startsWith("[") ? configured : "[" + configured + "]";
            return material.createBlockData(suffix);
        } catch (IllegalArgumentException ex) {
            return material.createBlockData();
        }
    }

    float randomDisplayScale(float base) {
        return (float) (base * (0.98 + Math.random() * 0.04));
    }

    void removePhysicsDrop(PhysicsDrop drop) {
        physicsDrops.remove(drop.interactionId());
        physicsDrops.remove(drop.displayId());
        Entity interaction = Bukkit.getEntity(drop.interactionId());
        if (interaction != null) {
            interaction.remove();
        }
        Entity display = Bukkit.getEntity(drop.displayId());
        if (display != null) {
            display.remove();
        }
        if (physicsDrops.isEmpty()) {
            stopPhysicsDropTask();
        }
    }

    private void startPhysicsDropTask() {
        if (physicsDropTask != null) {
            return;
        }
        physicsDropTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickPhysicsDrops, 1L, 1L);
    }

    void stopPhysicsDropTask() {
        if (physicsDropTask != null) {
            physicsDropTask.cancel();
            physicsDropTask = null;
        }
    }

    private void tickPhysicsDrops() {
        if (!session.running || physicsDrops.isEmpty()) {
            stopPhysicsDropTask();
            return;
        }
        Set<UUID> seen = new HashSet<>();
        for (PhysicsDrop drop : Set.copyOf(physicsDrops.values())) {
            if (!seen.add(drop.interactionId())) {
                continue;
            }
            if (!drop.settled()) {
                tickPhysicsDrop(drop);
            }
        }
        if (physicsDrops.values().stream().allMatch(PhysicsDrop::settled)) {
            stopPhysicsDropTask();
        }
    }

    private void tickPhysicsDrop(PhysicsDrop drop) {
        Entity interaction = Bukkit.getEntity(drop.interactionId());
        Entity display = Bukkit.getEntity(drop.displayId());
        if (interaction == null || display == null) {
            removePhysicsDrop(drop);
            return;
        }
        Location next = drop.location().clone().add(drop.velocity());
        if (next.getY() < minimumDropY(next)) {
            removePhysicsDrop(drop);
            return;
        }
        if (isDropInsideSolid(next)) {
            next.setX(drop.location().getX());
            next.setZ(drop.location().getZ());
            drop.velocity().setX(0.0);
            drop.velocity().setZ(0.0);
        }
        Optional<Double> supportY = supportYBelow(next);
        if (supportY.isPresent()) {
            next.setY(supportY.get() + DROP_DISPLAY_SUPPORT_OFFSET);
            if (drop.velocity().lengthSquared() <= DROP_SETTLE_VELOCITY_SQUARED) {
                drop.velocity().zero();
                drop.setSettled(true);
            } else {
                drop.velocity().setY(Math.max(0.0, -drop.velocity().getY() * 0.2));
                drop.velocity().multiply(0.66);
                if (drop.velocity().lengthSquared() <= DROP_SETTLE_VELOCITY_SQUARED) {
                    drop.velocity().zero();
                    drop.setSettled(true);
                }
            }
        } else {
            drop.velocity().setY(Math.max(-0.55, drop.velocity().getY() - 0.04));
            drop.velocity().multiply(new Vector(0.96, 0.98, 0.96));
        }
        drop.location().setX(next.getX());
        drop.location().setY(next.getY());
        drop.location().setZ(next.getZ());
        session.trapRuntime.disarmProximityMineNear(next);
        Location ejected = session.campRuntime.ejectDropFromBuildingHitbox(next);
        if (ejected != null) {
            drop.location().setX(ejected.getX());
            drop.location().setY(ejected.getY());
            drop.location().setZ(ejected.getZ());
            drop.velocity().setX((ejected.getX() - next.getX()) * 0.25);
            drop.velocity().setY(Math.max(0.04, drop.velocity().getY()));
            drop.velocity().setZ((ejected.getZ() - next.getZ()) * 0.25);
            drop.setSettled(false);
            next = ejected;
        }
        display.teleport(next);
        interaction.teleport(next.clone().add(0.0, -0.15, 0.0));
    }

    private boolean isDropInsideSolid(Location location) {
        int blockY = (int) Math.floor(location.getY() - 0.08);
        Block block = world.getBlockAt(location.getBlockX(), blockY, location.getBlockZ());
        return block.getType().isSolid();
    }

    private double minimumDropY(Location location) {
        HallsExplorationGenerator.Cell cell = new HallsExplorationGenerator.Cell(location.getBlockX(), location.getBlockZ());
        return session.activeLiquidCells.contains(cell) ? origin.y() - 3.5 : origin.y() - 0.5;
    }

    private Optional<Double> supportYBelow(Location location) {
        Block block = world.getBlockAt(location.getBlockX(), (int) Math.floor(location.getY() - 0.08), location.getBlockZ());
        if (block.getType().isSolid()) {
            return Optional.of(block.getY() + 1.0);
        }
        return breakableSupportYBelow(location);
    }

    private Optional<Double> breakableSupportYBelow(Location location) {
        double bestY = Double.NEGATIVE_INFINITY;
        for (HallsBreakables.BreakableProp prop : Set.copyOf(session.breakables().breakableProps.values())) {
            if (location.getX() < prop.x() || location.getX() > prop.x() + 1.0
                    || location.getZ() < prop.z() || location.getZ() > prop.z() + 1.0) {
                continue;
            }
            double topY = prop.y() + 1.0;
            if (location.getY() >= topY - 0.18 && location.getY() <= topY + 0.7 && topY > bestY) {
                bestY = topY;
            }
        }
        return bestY == Double.NEGATIVE_INFINITY ? Optional.empty() : Optional.of(bestY);
    }

    void wakePhysicsDropsNear(Location location) {
        if (location == null) {
            return;
        }
        boolean wokeAny = false;
        Set<UUID> seen = new HashSet<>();
        for (PhysicsDrop drop : Set.copyOf(physicsDrops.values())) {
            if (!seen.add(drop.interactionId()) || !drop.settled()
                    || !drop.location().getWorld().equals(location.getWorld())
                    || drop.location().distanceSquared(location) > 4.0) {
                continue;
            }
            drop.setSettled(false);
            drop.velocity().setY(0.04);
            wokeAny = true;
        }
        if (wokeAny) {
            startPhysicsDropTask();
        }
    }

    static final class PhysicsDrop {
        private final UUID interactionId;
        private final UUID displayId;
        private final ItemStack stack;
        private final Location location;
        private final Vector velocity;
        private boolean settled;

        private PhysicsDrop(UUID interactionId, UUID displayId, ItemStack stack, Location location, Vector velocity) {
            this.interactionId = interactionId;
            this.displayId = displayId;
            this.stack = stack;
            this.location = location;
            this.velocity = velocity;
        }

        private UUID interactionId() {
            return interactionId;
        }

        private UUID displayId() {
            return displayId;
        }

        private ItemStack stack() {
            return stack;
        }

        private Location location() {
            return location;
        }

        private Vector velocity() {
            return velocity;
        }

        private boolean settled() {
            return settled;
        }

        private void setSettled(boolean settled) {
            this.settled = settled;
        }
    }
}
