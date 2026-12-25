package krispasi.omGames.hallsofcarnage;

import java.util.ArrayList;
import java.util.Comparator;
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
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;

/**
 * Blueprint distilleries, which give a blueprint once all of them are turned on.
 */
final class HallsBlueprintDistilleries {
    private final HallsSession session;
    private final HallsScenario scenario;
    private final World world;
    private final HallsConfig.BlockPoint origin;
    private final Map<String, HallsItemType> itemTypes;
    private final Set<UUID> participants;
    final Map<UUID, BlueprintDistillery> blueprintDistilleries = new HashMap<>();
    boolean blueprintDistilleryRewardClaimedThisFloor;

    HallsBlueprintDistilleries(HallsSession session) {
        this.session = session;
        this.scenario = session.scenario;
        this.world = session.world;
        this.origin = session.origin;
        this.itemTypes = session.itemTypes;
        this.participants = session.participants;
    }

    public boolean handleBlueprintDistilleryInteract(Player player, Entity entity) {
        if (player == null || entity == null || !session.running || !player.getWorld().equals(world)) {
            return false;
        }
        BlueprintDistillery distillery = blueprintDistilleries.get(entity.getUniqueId());
        if (distillery == null) {
            return false;
        }
        if (session.lives().ghostPlayers.contains(player.getUniqueId())) {
            player.sendActionBar(Component.text("Ghosts cannot activate distilleries.", NamedTextColor.GRAY));
            return true;
        }
        if (distillery.active()) {
            player.sendActionBar(Component.text("This distillery is already active.", NamedTextColor.BLUE));
            return true;
        }
        distillery.setActive(true);
        updateBlueprintDistilleryDisplay(distillery);
        world.playSound(new Location(world, distillery.x() + 0.5, distillery.y() + 0.5, distillery.z() + 0.5),
                Sound.BLOCK_BEACON_ACTIVATE, 0.8f, 1.55f);
        world.spawnParticle(Particle.ENCHANT, new Location(world, distillery.x() + 0.5, distillery.y() + 1.1, distillery.z() + 0.5),
                35, 0.35, 0.45, 0.35, 0.05);
        if (blueprintDistilleryRewardClaimedThisFloor || !allBlueprintDistilleriesActive()) {
            return true;
        }
        blueprintDistilleryRewardClaimedThisFloor = true;
        session.storage().addRunShame(1);
        giveBlueprintDistilleryReward(player);
        return true;
    }

    void announceBlueprintDistilleryRewards() {
        if (blueprintDistilleries.isEmpty()) {
            return;
        }
        List<ItemStack> rewards = currentLevelBlueprintSet();
        if (rewards.isEmpty()) {
            return;
        }
        String names = rewards.stream()
                .map(ItemStack::getItemMeta)
                .filter(java.util.Objects::nonNull)
                .map(meta -> meta.hasDisplayName() ? net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(meta.displayName()) : "Blueprint")
                .collect(java.util.stream.Collectors.joining(", "));
        Component message = Component.text("Blueprint distillery rewards on this level: " + names + ".", NamedTextColor.AQUA);
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null && player.getWorld().equals(world)) {
                player.sendMessage(message);
            }
        }
    }

    Set<HallsExplorationGenerator.Cell> placeBlueprintDistilleries(HallsSession.ExplorationBuild build,
                                                                           Set<HallsExplorationGenerator.Cell> reservedCells) {
        return placeFloorDistilleryRoom(build, reservedCells, null);
    }

    Set<HallsExplorationGenerator.Cell> placeFloorDistilleryRoom(HallsSession.ExplorationBuild build,
                                                                Set<HallsExplorationGenerator.Cell> reservedCells,
                                                                HallsExplorationGenerator.Room onlyRoom) {
        if (onlyRoom == null) {
            removeBlueprintDistilleries();
        }
        if (build == null || build.plan().rooms().size() <= 1
                || !"exploration".equalsIgnoreCase(build.floorDefinition().kind())
                || build.floorDefinition().blueprintDistilleries() <= 0) {
            return Set.of();
        }
        int targetCount = build.floorDefinition().blueprintDistilleries();
        Set<HallsExplorationGenerator.Cell> reserved = new HashSet<>();
        Set<HallsExplorationGenerator.Cell> occupied = reservedCells == null ? Set.of() : reservedCells;
        List<HallsExplorationGenerator.Room> rooms = new ArrayList<>(build.plan().rooms());
        rooms.removeFirst();
        if (onlyRoom != null) {
            rooms = new ArrayList<>(List.of(onlyRoom));
        }
        java.util.Collections.shuffle(rooms, build.random());
        int placed = 0;
        for (HallsExplorationGenerator.Room room : rooms) {
            List<HallsSession.Cell> cells = session.builder().openInteriorCells(room);
            java.util.Collections.shuffle(cells, build.random());
            for (HallsSession.Cell cell : cells) {
                int x = room.startX() + cell.x();
                int z = room.startZ() + cell.z();
                HallsExplorationGenerator.Cell footprint = new HallsExplorationGenerator.Cell(x, z);
                if (occupied.contains(footprint) || reserved.contains(footprint) || session.activeLiquidCells.contains(footprint)) {
                    continue;
                }
                if (cell.x() < 1 || cell.z() < 1
                        || cell.x() >= room.layout().width() - 1
                        || cell.z() >= room.layout().depth() - 1
                        || room.layout().at(cell.x(), cell.z()) != 'O'
                        || session.breakables().isNearRoomExit(room, cell.x(), cell.z())) {
                    continue;
                }
                spawnBlueprintDistillery(x, origin.y(), z);
                reserved.add(footprint);
                placed++;
                break;
            }
            if (placed >= targetCount) {
                break;
            }
        }
        if (onlyRoom == null && placed < targetCount) {
            session.debug("Placed " + placed + "/" + targetCount
                    + " blueprint distilleries on floor " + build.floor() + ".");
        }
        return Set.copyOf(reserved);
    }

    private void spawnBlueprintDistillery(int x, int y, int z) {
        Location displayLocation = new Location(world, x + 0.5, y, z + 0.5);
        Interaction interaction = world.spawn(displayLocation, Interaction.class, entity -> {
            entity.setInteractionWidth(1.4f);
            entity.setInteractionHeight(1.7f);
            entity.setResponsive(true);
            entity.setPersistent(false);
        });
        BlueprintDistillery distillery = new BlueprintDistillery(interaction.getUniqueId(), new ArrayList<>(), x, y, z);
        blueprintDistilleries.put(interaction.getUniqueId(),
                distillery);
        setBlueprintDistilleryDisplays(distillery);
    }

    private void updateBlueprintDistilleryDisplay(BlueprintDistillery distillery) {
        setBlueprintDistilleryDisplays(distillery);
    }

    private void setBlueprintDistilleryDisplays(BlueprintDistillery distillery) {
        for (UUID displayId : List.copyOf(distillery.displayIds())) {
            Entity entity = Bukkit.getEntity(displayId);
            if (entity != null) {
                entity.remove();
            }
        }
        distillery.displayIds().clear();
        List<HallsBuildingType.Part> parts = blueprintDistilleryParts(distillery.active());
        if (parts.isEmpty()) {
            spawnBlueprintDistilleryPart(distillery,
                    new HallsBuildingType.Part(
                            distillery.active() ? Material.EMERALD_BLOCK : Material.COPPER_BLOCK,
                            "",
                            0.0, 0.0, 0.0,
                            0.6, 1.2, 0.6,
                            0.0, 0.0, 0.0));
            return;
        }
        for (HallsBuildingType.Part part : parts) {
            spawnBlueprintDistilleryPart(distillery, part);
        }
    }

    private List<HallsBuildingType.Part> blueprintDistilleryParts(boolean active) {
        HallsBuildingType type = session.buildingTypes.get("blueprint_distillery");
        if (type == null) {
            return List.of();
        }
        HallsBuildingType.Level level = type.level(active ? 2 : 1);
        if (!level.parts().isEmpty()) {
            return level.parts();
        }
        return type.level(1).parts();
    }

    private void spawnBlueprintDistilleryPart(BlueprintDistillery distillery, HallsBuildingType.Part part) {
        Location location = new Location(world,
                distillery.x() + 0.5 + part.offsetX(),
                distillery.y() + part.offsetY() + part.scaleY() * 0.5,
                distillery.z() + 0.5 + part.offsetZ());
        BlockDisplay display = world.spawn(location, BlockDisplay.class, entity -> {
            entity.setBlock(session.drops().displayBlockData(part.material(), part.blockData()));
            entity.setBillboard(Display.Billboard.FIXED);
            entity.setTransformation(HallsDisplayTransforms.centeredBlock(
                    part.scaleX(), part.scaleY(), part.scaleZ(),
                    new Quaternionf().rotateXYZ((float) Math.toRadians(part.rotationX()),
                            (float) Math.toRadians(part.rotationY()),
                            (float) Math.toRadians(part.rotationZ()))));
            entity.setBrightness(HallsSession.FULL_BRIGHTNESS);
            entity.setPersistent(false);
        });
        distillery.displayIds().add(display.getUniqueId());
    }

    private boolean allBlueprintDistilleriesActive() {
        return !blueprintDistilleries.isEmpty()
                && blueprintDistilleries.values().stream().allMatch(BlueprintDistillery::active);
    }

    private void giveBlueprintDistilleryReward(Player player) {
        List<ItemStack> rewards = currentLevelBlueprintSet();
        if (rewards.isEmpty()) {
            rewards = List.of(session.items().blueprintPlaceholder());
        }
        int dropped = 0;
        for (ItemStack reward : rewards) {
            int slot = session.items().firstAvailableHotbarSlot(player.getInventory());
            if (slot >= 0) {
                player.getInventory().setItem(slot, reward);
            } else {
                session.drops().dropSessionItem(player.getLocation(), reward);
                dropped++;
            }
        }
        if (dropped > 0) {
            player.sendActionBar(Component.text(dropped + " blueprint reward"
                    + (dropped == 1 ? " dropped" : "s dropped") + " at your feet.", NamedTextColor.AQUA));
        }
        world.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.2f);
        for (UUID playerId : participants) {
            Player participant = Bukkit.getPlayer(playerId);
            if (participant != null && participant.getWorld().equals(world)) {
                participant.sendMessage(Component.text(player.getName() + " completed the blueprint distillery chain for "
                                + rewards.size() + " blueprint" + (rewards.size() == 1 ? "." : "s."),
                        NamedTextColor.BLUE));
            }
        }
    }

    private List<ItemStack> currentLevelBlueprintSet() {
        Set<String> ids = new java.util.LinkedHashSet<>();
        ids.addAll(scenario.blueprintPool("normal", session.activeLevelTypeId));
        ids.addAll(scenario.blueprintPool("rare", session.activeLevelTypeId));
        return ids.stream()
                .map(itemTypes::get)
                .filter(item -> item != null && item.category().equals("blueprint"))
                .sorted(Comparator.comparing(HallsItemType::id))
                .map(item -> session.items().definedItem(item, 1))
                .toList();
    }

    void tickBlueprintDistilleryBeams() {
        if (blueprintDistilleries.isEmpty() || blueprintDistilleryRewardClaimedThisFloor) {
            return;
        }
        List<BlueprintDistillery> ordered = blueprintDistilleries.values().stream()
                .sorted(Comparator.comparingInt(BlueprintDistillery::x).thenComparingInt(BlueprintDistillery::z))
                .toList();
        Optional<BlueprintDistillery> nextInactive = ordered.stream()
                .filter(distillery -> !distillery.active())
                .findFirst();
        if (nextInactive.isEmpty()) {
            return;
        }
        for (BlueprintDistillery active : ordered) {
            if (active.active()) {
                renderDistilleryBeam(active, nextInactive.get());
            }
        }
    }

    private void renderDistilleryBeam(BlueprintDistillery from, BlueprintDistillery to) {
        Location start = new Location(world, from.x() + 0.5, from.y() + 1.45, from.z() + 0.5);
        Vector delta = new Vector(to.x() - from.x(), 0.0, to.z() - from.z());
        if (delta.lengthSquared() < 0.01) {
            return;
        }
        Vector step = delta.normalize().multiply(0.45);
        Location point = start.clone();
        for (int i = 0; i < 28; i++) {
            world.spawnParticle(Particle.HAPPY_VILLAGER, point, 2, 0.04, 0.04, 0.04, 0.0);
            point.add(step);
        }
    }

    void removeBlueprintDistilleries() {
        for (BlueprintDistillery distillery : Set.copyOf(blueprintDistilleries.values())) {
            Entity interaction = Bukkit.getEntity(distillery.interactionId());
            if (interaction != null) {
                interaction.remove();
            }
            for (UUID displayId : distillery.displayIds()) {
                Entity display = Bukkit.getEntity(displayId);
                if (display != null) {
                    display.remove();
                }
            }
        }
        blueprintDistilleries.clear();
        blueprintDistilleryRewardClaimedThisFloor = false;
    }

    static final class BlueprintDistillery {
        private final UUID interactionId;
        private final List<UUID> displayIds;
        private final int x;
        private final int y;
        private final int z;
        private boolean active;

        private BlueprintDistillery(UUID interactionId, List<UUID> displayIds, int x, int y, int z) {
            this.interactionId = interactionId;
            this.displayIds = displayIds;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        private UUID interactionId() {
            return interactionId;
        }

        List<UUID> displayIds() {
            return displayIds;
        }

        int x() {
            return x;
        }

        int y() {
            return y;
        }

        int z() {
            return z;
        }

        private boolean active() {
            return active;
        }

        private void setActive(boolean active) {
            this.active = active;
        }
    }
}
