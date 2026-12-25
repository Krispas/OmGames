package krispasi.omGames.hallsofcarnage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Library vents and vent gates, the shortcuts of a floor.
 */
final class HallsVents {
    private final HallsSession session;
    private final World world;
    private final HallsConfig.BlockPoint origin;
    final Map<UUID, LibraryVent> libraryVents = new HashMap<>();

    HallsVents(HallsSession session) {
        this.session = session;
        this.world = session.world;
        this.origin = session.origin;
    }

    public boolean handleVentGateInteract(Player player, Block block) {
        if (player == null || block == null || !session.running || !player.getWorld().equals(world)
                || block.getType() != Material.IRON_BARS) {
            return false;
        }
        HallsExplorationGenerator.Cell gate = new HallsExplorationGenerator.Cell(block.getX(), block.getZ());
        if (!session.activeVentGateCells.contains(gate)) {
            return false;
        }
        Location destination = ventGateDestination(player.getLocation(), gate);
        if (destination == null) {
            return true;
        }
        destination.setYaw(player.getLocation().getYaw());
        destination.setPitch(player.getLocation().getPitch());
        player.teleport(destination);
        player.setFallDistance(0.0f);
        world.playSound(destination, Sound.BLOCK_IRON_TRAPDOOR_OPEN, 0.7f, 1.45f);
        return true;
    }

    Set<HallsExplorationGenerator.Cell> placeLibraryVents(HallsSession.ExplorationBuild build,
                                                                  Set<HallsExplorationGenerator.Cell> reservedCells) {
        return placeFloorLibraryVent(build, reservedCells, -1);
    }

    Set<HallsExplorationGenerator.Cell> placeFloorLibraryVent(HallsSession.ExplorationBuild build,
                                                             Set<HallsExplorationGenerator.Cell> reservedCells,
                                                             int onlyRoomIndex) {
        if (onlyRoomIndex < 0) {
            removeLibraryVents();
        }
        if (build == null || build.plan().rooms().size() <= 1
                || !"exploration".equalsIgnoreCase(build.floorDefinition().kind())
                || !"library".equalsIgnoreCase(build.levelType().id())) {
            return Set.of();
        }
        Set<HallsExplorationGenerator.Cell> reserved = new HashSet<>();
        if (onlyRoomIndex >= 0) {
            for (LibraryVent vent : libraryVents.values()) {
                reserved.add(new HallsExplorationGenerator.Cell(vent.x(), vent.z()));
            }
        }
        List<Integer> ventOnlyRooms = new ArrayList<>();
        for (int roomIndex = 0; roomIndex < build.plan().rooms().size(); roomIndex++) {
            if (build.plan().rooms().get(roomIndex).ventOnly()) {
                ventOnlyRooms.add(roomIndex);
            }
        }
        java.util.Collections.shuffle(ventOnlyRooms, build.random());
        List<LibraryVentCandidate> connectedCandidates = libraryVentCandidates(build, reservedCells).stream()
                .filter(candidate -> !build.plan().rooms().get(candidate.roomIndex()).ventOnly())
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        java.util.Collections.shuffle(connectedCandidates, build.random());
        Map<Integer, Integer> ventsByRoom = new HashMap<>();
        if (onlyRoomIndex >= 0) {
            for (int i = 0; i < build.plan().rooms().size(); i++) {
                HallsExplorationGenerator.Room room = build.plan().rooms().get(i);
                int count = (int) reserved.stream().filter(cell -> cell.x() >= room.startX()
                        && cell.x() < room.startX() + room.layout().width()
                        && cell.z() >= room.startZ() && cell.z() < room.startZ() + room.layout().depth()).count();
                if (count > 0) ventsByRoom.put(i, count);
            }
        }
        int pairs = 0;
        for (int roomIndex : ventOnlyRooms) {
            if (onlyRoomIndex >= 0 && roomIndex != onlyRoomIndex) {
                continue;
            }
            LibraryVentCandidate first = firstLibraryVentCandidateForRoom(build, roomIndex, reservedCells, reserved, true);
            if (first == null) {
                first = firstLibraryVentCandidateForRoom(build, roomIndex, null, reserved, false);
            }
            if (first == null) {
                session.debug("Library vent-only room " + roomIndex + " has no valid wall vent cell on floor " + build.floor() + ".");
                continue;
            }
            int partnerIndex = bestLibraryVentPartnerIndex(first, connectedCandidates, reserved, ventsByRoom);
            LibraryVentCandidate second = partnerIndex >= 0
                    ? connectedCandidates.remove(partnerIndex)
                    : fallbackConnectedLibraryVentCandidate(build, reserved);
            if (second == null) {
                session.debug("Library vent-only room " + roomIndex + " has no connected vent partner on floor " + build.floor() + ".");
                continue;
            }
            LibraryVent firstVent = spawnLibraryVent(first);
            LibraryVent secondVent = spawnLibraryVent(second);
            firstVent.setLinkedInteractionId(secondVent.interactionId());
            secondVent.setLinkedInteractionId(firstVent.interactionId());
            reserved.add(first.cell());
            reserved.add(second.cell());
            ventsByRoom.merge(first.roomIndex(), 1, Integer::sum);
            ventsByRoom.merge(second.roomIndex(), 1, Integer::sum);
            pairs++;
        }
        if (onlyRoomIndex < 0 && pairs < ventOnlyRooms.size()) {
            session.debug("Placed " + pairs + "/" + ventOnlyRooms.size() + " library vent pairs on floor " + build.floor() + ".");
        }
        return Set.copyOf(reserved);
    }

    private LibraryVentCandidate firstLibraryVentCandidateForRoom(HallsSession.ExplorationBuild build,
                                                                  int roomIndex,
                                                                  Set<HallsExplorationGenerator.Cell> reservedCells,
                                                                  Set<HallsExplorationGenerator.Cell> usedCells,
                                                                  boolean avoidOpenings) {
        List<LibraryVentCandidate> candidates = libraryVentCandidatesForRoom(build, roomIndex, reservedCells, avoidOpenings);
        java.util.Collections.shuffle(candidates, build.random());
        for (LibraryVentCandidate candidate : candidates) {
            if (!usedCells.contains(candidate.cell())) {
                return candidate;
            }
        }
        return null;
    }

    private LibraryVentCandidate fallbackConnectedLibraryVentCandidate(HallsSession.ExplorationBuild build,
                                                                       Set<HallsExplorationGenerator.Cell> usedCells) {
        List<Integer> connectedRooms = new ArrayList<>();
        for (int roomIndex = 0; roomIndex < build.plan().rooms().size(); roomIndex++) {
            if (!build.plan().rooms().get(roomIndex).ventOnly()) {
                connectedRooms.add(roomIndex);
            }
        }
        java.util.Collections.shuffle(connectedRooms, build.random());
        for (int roomIndex : connectedRooms) {
            LibraryVentCandidate candidate = firstLibraryVentCandidateForRoom(build, roomIndex, null, usedCells, false);
            if (candidate != null) {
                return candidate;
            }
        }
        return null;
    }

    private List<LibraryVentCandidate> libraryVentCandidates(HallsSession.ExplorationBuild build,
                                                            Set<HallsExplorationGenerator.Cell> reservedCells) {
        List<LibraryVentCandidate> candidates = new ArrayList<>();
        for (int roomIndex = 0; roomIndex < build.plan().rooms().size(); roomIndex++) {
            candidates.addAll(libraryVentCandidatesForRoom(build, roomIndex, reservedCells, true));
        }
        return candidates;
    }

    private List<LibraryVentCandidate> libraryVentCandidatesForRoom(HallsSession.ExplorationBuild build,
                                                                    int roomIndex,
                                                                    Set<HallsExplorationGenerator.Cell> reservedCells,
                                                                    boolean avoidOpenings) {
        List<LibraryVentCandidate> candidates = new ArrayList<>();
        HallsExplorationGenerator.Room room = build.plan().rooms().get(roomIndex);
        for (HallsSession.Cell local : libraryVentCandidateCells(room)) {
            HallsExplorationGenerator.Cell absolute = new HallsExplorationGenerator.Cell(
                    room.startX() + local.x(), room.startZ() + local.z());
            if ((reservedCells != null && reservedCells.contains(absolute))
                    || build.plan().liquidCells().contains(absolute)
                    || avoidOpenings && libraryVentNearRoomOpening(room, absolute)) {
                continue;
            }
            List<BlockFace> faces = new ArrayList<>();
            for (BlockFace face : List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)) {
                if (isLibraryVentWall(room, local, face)) {
                    faces.add(face);
                }
            }
            java.util.Collections.shuffle(faces, build.random());
            for (BlockFace face : faces) {
                candidates.add(new LibraryVentCandidate(roomIndex, absolute, face));
                break;
            }
        }
        return candidates;
    }

    private boolean libraryVentNearRoomOpening(HallsExplorationGenerator.Room room, HallsExplorationGenerator.Cell cell) {
        for (Map.Entry<BlockFace, Integer> opening : room.openings().entrySet()) {
            HallsExplorationGenerator.Cell interior = switch (opening.getKey()) {
                case NORTH -> new HallsExplorationGenerator.Cell(room.startX() + opening.getValue(), room.startZ());
                case SOUTH -> new HallsExplorationGenerator.Cell(room.startX() + opening.getValue(), room.startZ() + room.layout().depth() - 1);
                case EAST -> new HallsExplorationGenerator.Cell(room.startX() + room.layout().width() - 1, room.startZ() + opening.getValue());
                case WEST -> new HallsExplorationGenerator.Cell(room.startX(), room.startZ() + opening.getValue());
                default -> cell;
            };
            if (Math.abs(cell.x() - interior.x()) + Math.abs(cell.z() - interior.z()) <= 2) {
                return true;
            }
        }
        return false;
    }

    private boolean isLibraryVentWall(HallsExplorationGenerator.Room room, HallsSession.Cell local, BlockFace face) {
        int x = local.x() + face.getModX();
        int z = local.z() + face.getModZ();
        if (x < 0 || z < 0 || x >= room.layout().width() || z >= room.layout().depth()) {
            return true;
        }
        return room.layout().at(x, z) != 'O';
    }

    private int bestDistributedLibraryVentIndex(List<LibraryVentCandidate> candidates,
                                                Set<HallsExplorationGenerator.Cell> reserved,
                                                Map<Integer, Integer> ventsByRoom) {
        int bestIndex = -1;
        int bestScore = Integer.MIN_VALUE;
        for (int i = 0; i < candidates.size(); i++) {
            LibraryVentCandidate candidate = candidates.get(i);
            if (reserved.contains(candidate.cell()) || ventsByRoom.getOrDefault(candidate.roomIndex(), 0) >= 2) {
                continue;
            }
            int nearestExisting = reserved.stream()
                    .mapToInt(cell -> Math.abs(cell.x() - candidate.cell().x()) + Math.abs(cell.z() - candidate.cell().z()))
                    .min()
                    .orElse(64);
            int score = nearestExisting - ventsByRoom.getOrDefault(candidate.roomIndex(), 0) * 20;
            if (score > bestScore) {
                bestScore = score;
                bestIndex = i;
            }
        }
        return bestIndex;
    }

    private int bestLibraryVentPartnerIndex(LibraryVentCandidate first,
                                            List<LibraryVentCandidate> candidates,
                                            Set<HallsExplorationGenerator.Cell> reserved,
                                            Map<Integer, Integer> ventsByRoom) {
        int bestIndex = -1;
        int bestDistance = -1;
        for (int i = 0; i < candidates.size(); i++) {
            LibraryVentCandidate candidate = candidates.get(i);
            if (reserved.contains(candidate.cell())
                    || candidate.roomIndex() == first.roomIndex()
                    || ventsByRoom.getOrDefault(candidate.roomIndex(), 0) >= 2) {
                continue;
            }
            int distance = Math.abs(candidate.cell().x() - first.cell().x())
                    + Math.abs(candidate.cell().z() - first.cell().z());
            if (distance > bestDistance) {
                bestDistance = distance;
                bestIndex = i;
            }
        }
        return bestIndex;
    }

    private LibraryVent spawnLibraryVent(LibraryVentCandidate candidate) {
        Location interactionLocation = new Location(world, candidate.cell().x() + 0.5, origin.y(), candidate.cell().z() + 0.5);
        Interaction interaction = world.spawn(interactionLocation, Interaction.class, entity -> {
            entity.setInteractionWidth(1.1f);
            entity.setInteractionHeight(1.8f);
            entity.setResponsive(true);
            entity.setPersistent(false);
        });
        LibraryVent vent = new LibraryVent(interaction.getUniqueId(), new ArrayList<>(),
                candidate.cell().x(), origin.y(), candidate.cell().z(), candidate.face());
        libraryVents.put(interaction.getUniqueId(), vent);
        setLibraryVentDisplays(vent);
        return vent;
    }

    private void setLibraryVentDisplays(LibraryVent vent) {
        List<HallsBuildingType.Part> parts = libraryVentParts();
        if (parts.isEmpty()) {
            parts = List.of(new HallsBuildingType.Part(
                    Material.IRON_TRAPDOOR,
                    "",
                    0.0, 1.05, -0.49,
                    0.9, 0.9, 0.08,
                    0.0, 0.0, 0.0));
        }
        for (HallsBuildingType.Part part : parts) {
            spawnLibraryVentPart(vent, part);
        }
    }

    private List<HallsBuildingType.Part> libraryVentParts() {
        HallsBuildingType type = session.buildingTypes.get("library_vent");
        if (type == null) {
            return List.of();
        }
        return type.level(1).parts();
    }

    private void spawnLibraryVentPart(LibraryVent vent, HallsBuildingType.Part part) {
        double lateralX = vent.face().getModZ();
        double lateralZ = -vent.face().getModX();
        double depth = Math.max(0.01, Math.abs(part.offsetZ()));
        double width = Math.max(0.01, part.scaleX());
        double height = Math.max(0.01, part.scaleY());
        Location location = new Location(world,
                vent.x() + 0.5 + lateralX * part.offsetX() + vent.face().getModX() * (0.75 - depth),
                vent.y() + part.offsetY() + height * 0.5,
                vent.z() + 0.5 + lateralZ * part.offsetX() + vent.face().getModZ() * (0.75 - depth));
        BlockDisplay display = world.spawn(location, BlockDisplay.class, entity -> {
            entity.setBlock(wallVentBlockData(part, vent.face()));
            entity.setBillboard(Display.Billboard.FIXED);
            entity.setTransformation(new Transformation(
                    wallVentDisplayTranslation(vent.face(), depth, width, height),
                    new Quaternionf(),
                    wallVentDisplayScale(vent.face(), depth, width, height),
                    new Quaternionf()));
            entity.setPersistent(false);
        });
        vent.displayIds().add(display.getUniqueId());
    }

    private BlockData wallVentBlockData(HallsBuildingType.Part part, BlockFace wallFace) {
        BlockData data = session.drops().displayBlockData(part.material(), part.blockData());
        if (data instanceof Directional directional) {
            directional.setFacing(wallFace.getOppositeFace());
        }
        return data;
    }

    private Vector3f wallVentDisplayTranslation(BlockFace face, double depth, double width, double height) {
        float x = face == BlockFace.EAST || face == BlockFace.WEST ? (float) (-depth / 2.0) : (float) (-width / 2.0);
        float y = (float) (-height / 2.0);
        float z = face == BlockFace.NORTH || face == BlockFace.SOUTH ? (float) (-depth / 2.0) : (float) (-width / 2.0);
        return new Vector3f(x, y, z);
    }

    private Vector3f wallVentDisplayScale(BlockFace face, double depth, double width, double height) {
        float x = face == BlockFace.EAST || face == BlockFace.WEST ? (float) depth : (float) width;
        float z = face == BlockFace.NORTH || face == BlockFace.SOUTH ? (float) depth : (float) width;
        return new Vector3f(x, (float) height, z);
    }

    private double yawDegrees(BlockFace face) {
        return switch (face) {
            case SOUTH -> 180.0;
            case EAST -> 90.0;
            case WEST -> -90.0;
            default -> 0.0;
        };
    }

    private double wallFixtureYawDegrees(BlockFace face) {
        return switch (face) {
            case NORTH -> 180.0;
            case SOUTH -> 0.0;
            case EAST -> -90.0;
            case WEST -> 90.0;
            default -> 0.0;
        };
    }

    public boolean handleLibraryVentInteract(Player player, Entity entity) {
        if (player == null || entity == null || !session.running || !player.getWorld().equals(world)) {
            return false;
        }
        LibraryVent vent = libraryVents.get(entity.getUniqueId());
        if (vent == null) {
            return false;
        }
        Entity linkedEntity = vent.linkedInteractionId() == null ? null : Bukkit.getEntity(vent.linkedInteractionId());
        LibraryVent linked = linkedEntity == null ? null : libraryVents.get(linkedEntity.getUniqueId());
        if (linked == null) {
            return true;
        }
        Location destination = new Location(world, linked.x() + 0.5, linked.y(), linked.z() + 0.5,
                (float) wallFixtureYawDegrees(linked.face().getOppositeFace()), player.getLocation().getPitch());
        player.teleport(destination);
        player.setFallDistance(0.0f);
        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 60, 4, true, true, true));
        world.playSound(destination, Sound.BLOCK_IRON_TRAPDOOR_OPEN, 0.7f, 1.45f);
        return true;
    }

    private boolean isMonsterNear(Location location, double radius) {
        double radiusSquared = radius * radius;
        for (LivingEntity entity : world.getLivingEntities()) {
            if (entity.getScoreboardTags().contains("omgames_hoc_monster")
                    && entity.getLocation().distanceSquared(location) <= radiusSquared) {
                return true;
            }
        }
        return false;
    }

    private Location ventGateDestination(Location playerLocation, HallsExplorationGenerator.Cell gate) {
        if (playerLocation == null) {
            return null;
        }
        HallsExplorationGenerator.Cell from = new HallsExplorationGenerator.Cell(
                playerLocation.getBlockX(), playerLocation.getBlockZ());
        List<HallsExplorationGenerator.Cell> candidates = new ArrayList<>();
        int dx = Integer.compare(gate.x() - from.x(), 0);
        int dz = Integer.compare(gate.z() - from.z(), 0);
        if (Math.abs(gate.x() - from.x()) >= Math.abs(gate.z() - from.z()) && dx != 0) {
            candidates.add(new HallsExplorationGenerator.Cell(gate.x() + dx, gate.z()));
        }
        if (dz != 0) {
            candidates.add(new HallsExplorationGenerator.Cell(gate.x(), gate.z() + dz));
        }
        for (BlockFace face : List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)) {
            candidates.add(new HallsExplorationGenerator.Cell(gate.x() + face.getModX(), gate.z() + face.getModZ()));
        }
        for (HallsExplorationGenerator.Cell candidate : candidates) {
            if (candidate.equals(gate)) {
                continue;
            }
            return new Location(world, candidate.x() + 0.5, origin.y(), candidate.z() + 0.5);
        }
        return null;
    }

    private List<HallsSession.Cell> libraryVentCandidateCells(HallsExplorationGenerator.Room room) {
        List<HallsSession.Cell> cells = new ArrayList<>();
        for (int z = 0; z < room.layout().depth(); z++) {
            for (int x = 0; x < room.layout().width(); x++) {
                if (room.layout().at(x, z) == 'O') {
                    cells.add(new HallsSession.Cell(x, z));
                }
            }
        }
        return cells;
    }

    void removeLibraryVents() {
        for (LibraryVent vent : Set.copyOf(libraryVents.values())) {
            Entity interaction = Bukkit.getEntity(vent.interactionId());
            if (interaction != null) {
                interaction.remove();
            }
            for (UUID displayId : vent.displayIds()) {
                Entity display = Bukkit.getEntity(displayId);
                if (display != null) {
                    display.remove();
                }
            }
        }
        libraryVents.clear();
    }

    void tickLibraryVentSmoke() {
        if (libraryVents.isEmpty()) {
            return;
        }
        for (LibraryVent vent : libraryVents.values()) {
            world.spawnParticle(Particle.SMOKE,
                    new Location(world, vent.x() + 0.5, vent.y() + 1.0, vent.z() + 0.5),
                    2, 0.12, 0.18, 0.12, 0.01);
        }
    }

    private record LibraryVentCandidate(int roomIndex, HallsExplorationGenerator.Cell cell, BlockFace face) {
    }

    static final class LibraryVent {
        private final UUID interactionId;
        private final List<UUID> displayIds;
        private final int x;
        private final int y;
        private final int z;
        private final BlockFace face;
        private UUID linkedInteractionId;

        private LibraryVent(UUID interactionId, List<UUID> displayIds, int x, int y, int z, BlockFace face) {
            this.interactionId = interactionId;
            this.displayIds = displayIds;
            this.x = x;
            this.y = y;
            this.z = z;
            this.face = face;
        }

        private UUID interactionId() {
            return interactionId;
        }

        List<UUID> displayIds() {
            return displayIds;
        }

        private int x() {
            return x;
        }

        private int y() {
            return y;
        }

        private int z() {
            return z;
        }

        private BlockFace face() {
            return face;
        }

        private UUID linkedInteractionId() {
            return linkedInteractionId;
        }

        private void setLinkedInteractionId(UUID linkedInteractionId) {
            this.linkedInteractionId = linkedInteractionId;
        }
    }
}
