package krispasi.omGames.hallsofcarnage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The research crate of a floor, which players carry to the elevator.
 */
final class HallsResearchCrates {
    private static final String RESEARCH_CRATE_TAG = "omgames_hoc_research_crate";

    private final HallsSession session;
    private final JavaPlugin plugin;
    private final World world;
    private final HallsConfig.BlockPoint origin;
    private final Set<UUID> participants;
    final Map<UUID, CarriedResearchCrate> carriedResearchCrates = new HashMap<>();
    private BukkitTask researchCrateTask;
    ResearchCrate researchCrate;
    boolean researchCrateDepositedThisFloor;

    HallsResearchCrates(HallsSession session) {
        this.session = session;
        this.plugin = session.plugin;
        this.world = session.world;
        this.origin = session.origin;
        this.participants = session.participants;
    }

    public boolean isResearchCrateCarrier(Player player) {
        return player != null && carriedResearchCrates.containsKey(player.getUniqueId());
    }

    public boolean handleResearchCrateInteract(Player player, Entity entity) {
        if (player == null || entity == null || !session.running || !player.getWorld().equals(world)) {
            return false;
        }
        if (researchCrate == null || !researchCrate.entityIds().contains(entity.getUniqueId())) {
            return false;
        }
        pickupResearchCrate(player);
        return true;
    }

    public boolean handleResearchCrateBlockInteract(Player player, Block block) {
        if (player == null || block == null || !session.running || !player.getWorld().equals(world)) {
            return false;
        }
        if (researchCrate == null || !researchCrate.contains(block.getX(), block.getY(), block.getZ())) {
            return false;
        }
        pickupResearchCrate(player);
        return true;
    }

    public boolean handleResearchCrateDeposit(Player player, Block block) {
        if (player == null || block == null || !session.running || !player.getWorld().equals(world)) {
            return false;
        }
        if (!carriedResearchCrates.containsKey(player.getUniqueId())) {
            return false;
        }
        if (block.getX() != session.elevator().elevatorMachineInnerX()
                || block.getY() != origin.y() + 2
                || block.getZ() != origin.z()) {
            player.sendActionBar(Component.text("Carry the research crate to the elevator chute.", NamedTextColor.LIGHT_PURPLE));
            return true;
        }
        removeCarriedResearchCrate(player.getUniqueId());
        session.storage().researchPoints++;
        session.storage().addRunShame(1);
        researchCrateDepositedThisFloor = true;
        session.saver().save("research-crate");
        world.playSound(block.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, 0.9f, 1.35f);
        world.spawnParticle(Particle.ENCHANT, block.getLocation().add(0.5, 0.7, 0.5), 40, 0.35, 0.35, 0.35, 0.06);
        for (UUID playerId : participants) {
            Player participant = Bukkit.getPlayer(playerId);
            if (participant != null && participant.getWorld().equals(world)) {
                participant.sendMessage(Component.text(player.getName() + " deposited a research crate. Research +1.",
                        NamedTextColor.LIGHT_PURPLE));
            }
        }
        return true;
    }

    public boolean handleResearchCrateSneak(Player player) {
        if (!isResearchCrateCarrier(player)) {
            return false;
        }
        return dropCarriedResearchCrate(player);
    }

    Set<HallsExplorationGenerator.Cell> placeResearchCrate(HallsSession.ExplorationBuild build,
                                                                   Set<HallsExplorationGenerator.Cell> reservedCells) {
        if (build == null || build.plan().rooms().isEmpty() || !"exploration".equalsIgnoreCase(build.floorDefinition().kind())) {
            return Set.of();
        }
        List<HallsExplorationGenerator.Room> rooms = new ArrayList<>(build.plan().rooms());
        if (rooms.size() > 1) {
            rooms.removeFirst();
        }
        java.util.Collections.shuffle(rooms, build.random());
        for (HallsExplorationGenerator.Room room : rooms) {
            if (room.ventOnly()) {
                continue;
            }
            List<HallsSession.Cell> cells = session.builder().openInteriorCells(room);
            java.util.Collections.shuffle(cells, build.random());
            for (HallsSession.Cell cell : cells) {
                int x = room.startX() + cell.x();
                int z = room.startZ() + cell.z();
                Set<HallsExplorationGenerator.Cell> footprint = researchCrateFootprint(x, z);
                if (canPlaceResearchCrate(footprint, reservedCells, room)) {
                    spawnResearchCrate(x, origin.y(), z, footprint);
                    return footprint;
                }
            }
        }
        session.debug("No valid research crate position found on floor " + build.floor() + ".");
        return Set.of();
    }

    private Set<HallsExplorationGenerator.Cell> placeResearchCrate(HallsLayout layout,
                                                                   int startX,
                                                                   int startZ,
                                                                   Set<HallsExplorationGenerator.Cell> reservedCells) {
        if (layout == null) {
            return Set.of();
        }
        List<HallsSession.Cell> cells = session.builder().openInteriorCells(layout);
        java.util.Collections.shuffle(cells, session.planner().floorRandom());
        for (HallsSession.Cell cell : cells) {
            int x = startX + cell.x();
            int z = startZ + cell.z();
            Set<HallsExplorationGenerator.Cell> footprint = researchCrateFootprint(x, z);
            if (canPlaceLayoutResearchCrate(footprint, reservedCells, localCell -> layout.at(localCell.x(), localCell.z()) == 'O',
                    startX, startZ, layout.width(), layout.depth())) {
                spawnResearchCrate(x, origin.y(), z, footprint);
                return footprint;
            }
        }
        return Set.of();
    }

    private Set<HallsExplorationGenerator.Cell> placeResearchCrate(HallsCampLayout layout,
                                                                   int startX,
                                                                   int startZ,
                                                                   Set<HallsExplorationGenerator.Cell> reservedCells) {
        if (layout == null) {
            return Set.of();
        }
        List<HallsExplorationGenerator.Cell> cells = session.decoration().campLayoutVegetationCells(layout, startX, startZ);
        java.util.Collections.shuffle(cells, session.planner().floorRandom());
        for (HallsExplorationGenerator.Cell cell : cells) {
            Set<HallsExplorationGenerator.Cell> footprint = researchCrateFootprint(cell.x(), cell.z());
            if (canPlaceLayoutResearchCrate(footprint, reservedCells, localCell -> layout.openAt(localCell.x(), localCell.z()),
                    startX, startZ, layout.width(), layout.depth())) {
                spawnResearchCrate(cell.x(), origin.y(), cell.z(), footprint);
                return footprint;
            }
        }
        return Set.of();
    }

    private boolean canPlaceLayoutResearchCrate(Set<HallsExplorationGenerator.Cell> footprint,
                                                Set<HallsExplorationGenerator.Cell> reservedCells,
                                                java.util.function.Predicate<HallsSession.Cell> openPredicate,
                                                int startX,
                                                int startZ,
                                                int width,
                                                int depth) {
        for (HallsExplorationGenerator.Cell cell : footprint) {
            if ((reservedCells != null && reservedCells.contains(cell)) || session.activeLiquidCells.contains(cell)) {
                return false;
            }
            int localX = cell.x() - startX;
            int localZ = cell.z() - startZ;
            if (localX < 1 || localZ < 1 || localX >= width - 1 || localZ >= depth - 1
                    || !openPredicate.test(new HallsSession.Cell(localX, localZ))) {
                return false;
            }
        }
        return true;
    }

    private Set<HallsExplorationGenerator.Cell> researchCrateFootprint(int x, int z) {
        Set<HallsExplorationGenerator.Cell> cells = new HashSet<>();
        for (int dx = 0; dx <= 1; dx++) {
            for (int dz = 0; dz <= 1; dz++) {
                cells.add(new HallsExplorationGenerator.Cell(x + dx, z + dz));
            }
        }
        return Set.copyOf(cells);
    }

    private boolean canPlaceResearchCrate(Set<HallsExplorationGenerator.Cell> footprint,
                                          Set<HallsExplorationGenerator.Cell> reservedCells,
                                          HallsExplorationGenerator.Room room) {
        for (HallsExplorationGenerator.Cell cell : footprint) {
            if ((reservedCells != null && reservedCells.contains(cell)) || session.activeLiquidCells.contains(cell)) {
                return false;
            }
            int localX = cell.x() - room.startX();
            int localZ = cell.z() - room.startZ();
            if (localX < 1 || localZ < 1 || localX >= room.layout().width() - 1 || localZ >= room.layout().depth() - 1
                    || room.layout().at(localX, localZ) != 'O'
                    || session.breakables().isNearRoomExit(room, localX, localZ)) {
                return false;
            }
        }
        return true;
    }

    private void spawnResearchCrate(int x, int y, int z, Set<HallsExplorationGenerator.Cell> footprint) {
        removeResearchCrate();
        Set<CrateBlock> blocks = new HashSet<>();
        for (int dx = 0; dx <= 1; dx++) {
            for (int dz = 0; dz <= 1; dz++) {
                for (int dy = 0; dy <= 1; dy++) {
                    session.blocks().setBlock(x + dx, y + dy, z + dz, Material.MAGENTA_CONCRETE);
                    blocks.add(new CrateBlock(x + dx, y + dy, z + dz));
                }
            }
        }
        Location hitboxLocation = new Location(world, x + 1.0, y, z + 1.0);
        Interaction interaction = world.spawn(hitboxLocation, Interaction.class, entity -> {
            entity.setInteractionWidth(2.0f);
            entity.setInteractionHeight(2.0f);
            entity.setResponsive(true);
            entity.setPersistent(false);
            entity.addScoreboardTag(RESEARCH_CRATE_TAG);
        });
        researchCrate = new ResearchCrate(blocks, footprint, Set.of(interaction.getUniqueId()));
        session.debug("Placed research crate at " + x + "," + y + "," + z + ".");
    }

    private void pickupResearchCrate(Player player) {
        if (session.lives().ghostPlayers.contains(player.getUniqueId())) {
            player.sendActionBar(Component.text("Ghosts cannot carry research crates.", NamedTextColor.GRAY));
            return;
        }
        if (carriedResearchCrates.containsKey(player.getUniqueId())) {
            player.sendActionBar(Component.text("You are already carrying a research crate.", NamedTextColor.GRAY));
            return;
        }
        if (researchCrate == null) {
            return;
        }
        for (CrateBlock block : researchCrate.blocks()) {
            session.blocks().setBlock(block.x(), block.y(), block.z(), Material.AIR);
        }
        for (UUID entityId : researchCrate.entityIds()) {
            Entity entity = Bukkit.getEntity(entityId);
            if (entity != null) {
                entity.remove();
            }
        }
        researchCrate = null;
        List<UUID> displays = new ArrayList<>();
        BlockDisplay display = world.spawn(carriedCrateBlockLocation(player), BlockDisplay.class, entity -> {
            entity.setBlock(Material.MAGENTA_CONCRETE.createBlockData());
            entity.setBrightness(HallsSession.FULL_BRIGHTNESS);
            entity.setInterpolationDelay(0);
            entity.setTeleportDuration(1);
            entity.setTransformation(new Transformation(
                    new Vector3f(),
                    new Quaternionf(),
                    new Vector3f(2.0f, 2.0f, 2.0f),
                    new Quaternionf()));
            entity.setPersistent(false);
            entity.addScoreboardTag(RESEARCH_CRATE_TAG);
        });
        displays.add(display.getUniqueId());
        carriedResearchCrates.put(player.getUniqueId(), new CarriedResearchCrate(displays));
        startResearchCrateTask();
        player.sendActionBar(Component.text("Research crate lifted. Sneak to drop it.", NamedTextColor.LIGHT_PURPLE));
        world.playSound(player.getLocation(), Sound.BLOCK_WOOL_BREAK, 0.7f, 0.8f);
    }

    private Location carriedCrateBlockLocation(Player player) {
        Location base = player.getLocation();
        return new Location(world,
                base.getX() - 1.0,
                base.getY() + 1.9,
                base.getZ() - 1.0,
                0.0f,
                0.0f);
    }

    private void startResearchCrateTask() {
        if (researchCrateTask != null) {
            return;
        }
        researchCrateTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickCarriedResearchCrates, 1L, 1L);
    }

    private void stopResearchCrateTask() {
        if (researchCrateTask != null) {
            researchCrateTask.cancel();
            researchCrateTask = null;
        }
    }

    private void tickCarriedResearchCrates() {
        if (!session.running || carriedResearchCrates.isEmpty()) {
            stopResearchCrateTask();
            return;
        }
        for (Map.Entry<UUID, CarriedResearchCrate> entry : new ArrayList<>(carriedResearchCrates.entrySet())) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null || !player.getWorld().equals(world) || session.lives().ghostPlayers.contains(entry.getKey())) {
                removeCarriedResearchCrate(entry.getKey());
                continue;
            }
            player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 1, true, true, true));
            PotionEffect resistance = player.getPotionEffect(PotionEffectType.RESISTANCE);
            if (resistance == null || resistance.getAmplifier() < 2 || resistance.getDuration() < 25) {
                player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 40, 2, true, true, true));
            }
            for (UUID displayId : entry.getValue().displayIds()) {
                Entity display = Bukkit.getEntity(displayId);
                if (display != null) {
                    display.teleport(carriedCrateBlockLocation(player));
                }
            }
        }
        if (carriedResearchCrates.isEmpty()) {
            stopResearchCrateTask();
        }
    }

    /** For a carrier who dies or leaves: the others can still get the crate if there is room for it. */
    void leaveCarriedResearchCrate(Player player) {
        if (!dropCarriedResearchCrate(player)) {
            removeCarriedResearchCrate(player.getUniqueId());
        }
    }

    private boolean dropCarriedResearchCrate(Player player) {
        if (player == null || !carriedResearchCrates.containsKey(player.getUniqueId()) || !player.getWorld().equals(world)) {
            return false;
        }
        Optional<CratePlacement> placement = findResearchCrateDropPlacement(player.getLocation());
        if (placement.isEmpty()) {
            player.sendActionBar(Component.text("No room to drop the research crate here.", NamedTextColor.RED));
            return false;
        }
        removeCarriedResearchCrate(player.getUniqueId());
        spawnResearchCrate(placement.get().x(), placement.get().y(), placement.get().z(), placement.get().footprint());
        world.playSound(player.getLocation(), Sound.BLOCK_WOOL_PLACE, 0.7f, 0.75f);
        player.sendActionBar(Component.text("Research crate dropped.", NamedTextColor.LIGHT_PURPLE));
        return true;
    }

    private Optional<CratePlacement> findResearchCrateDropPlacement(Location location) {
        int baseY = Math.max(origin.y(), location.getBlockY());
        for (int radius = 0; radius <= 2; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    int x = location.getBlockX() + dx;
                    int z = location.getBlockZ() + dz;
                    Set<HallsExplorationGenerator.Cell> footprint = researchCrateFootprint(x, z);
                    if (canDropResearchCrateAt(x, baseY, z, footprint)) {
                        return Optional.of(new CratePlacement(x, baseY, z, footprint));
                    }
                }
            }
        }
        return Optional.empty();
    }

    private boolean canDropResearchCrateAt(int x, int y, int z, Set<HallsExplorationGenerator.Cell> footprint) {
        for (CrateBlock block : researchCrateBlocks(x, y, z)) {
            Material material = world.getBlockAt(block.x(), block.y(), block.z()).getType();
            if (!material.isAir()) {
                return false;
            }
        }
        for (HallsExplorationGenerator.Cell cell : footprint) {
            if (session.activeLiquidCells.contains(cell) || session.builder().isProtectedElevatorTransferCell(cell.x(), cell.z())) {
                return false;
            }
            if (!world.getBlockAt(cell.x(), y - 1, cell.z()).getType().isSolid()) {
                return false;
            }
        }
        return true;
    }

    private Set<CrateBlock> researchCrateBlocks(int x, int y, int z) {
        Set<CrateBlock> blocks = new HashSet<>();
        for (int dx = 0; dx <= 1; dx++) {
            for (int dz = 0; dz <= 1; dz++) {
                for (int dy = 0; dy <= 1; dy++) {
                    blocks.add(new CrateBlock(x + dx, y + dy, z + dz));
                }
            }
        }
        return Set.copyOf(blocks);
    }

    void removeResearchCrate() {
        if (researchCrate == null) {
            return;
        }
        for (UUID entityId : researchCrate.entityIds()) {
            Entity entity = Bukkit.getEntity(entityId);
            if (entity != null) {
                entity.remove();
            }
        }
        researchCrate = null;
    }

    void removeCarriedResearchCrate(UUID playerId) {
        CarriedResearchCrate carried = carriedResearchCrates.remove(playerId);
        if (carried == null) {
            return;
        }
        for (UUID displayId : carried.displayIds()) {
            Entity display = Bukkit.getEntity(displayId);
            if (display != null) {
                display.remove();
            }
        }
        if (carriedResearchCrates.isEmpty()) {
            stopResearchCrateTask();
        }
    }

    void removeAllCarriedResearchCrates() {
        for (UUID playerId : new HashSet<>(carriedResearchCrates.keySet())) {
            removeCarriedResearchCrate(playerId);
        }
    }

    record CrateBlock(int x, int y, int z) {
    }

    record ResearchCrate(Set<CrateBlock> blocks,
                                 Set<HallsExplorationGenerator.Cell> footprint,
                                 Set<UUID> entityIds) {
        private boolean contains(int x, int y, int z) {
            return blocks.contains(new CrateBlock(x, y, z));
        }
    }

    record CarriedResearchCrate(List<UUID> displayIds) {
    }

    private record CratePlacement(int x, int y, int z, Set<HallsExplorationGenerator.Cell> footprint) {
    }
}
