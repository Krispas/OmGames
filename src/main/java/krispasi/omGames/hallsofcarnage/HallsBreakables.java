package krispasi.omGames.hallsofcarnage;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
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
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;

/**
 * Crates, pots and other props that players break for loot.
 */
final class HallsBreakables {
    private final HallsSession session;
    private final JavaPlugin plugin;
    private final World world;
    private final HallsConfig.BlockPoint origin;
    private final Map<String, HallsBreakableType> breakableTypes;
    private final Map<String, HallsItemType> itemTypes;
    final Map<UUID, BreakableProp> breakableProps = new HashMap<>();

    HallsBreakables(HallsSession session) {
        this.session = session;
        this.plugin = session.plugin;
        this.world = session.world;
        this.origin = session.origin;
        this.breakableTypes = session.breakableTypes;
        this.itemTypes = session.itemTypes;
    }

    public boolean handleBreakableAttack(Player player, Entity entity) {
        if (session.bossRuntime.isBossEntity(entity)) {
            HallsSessionBossRuntime.AttackResult result = session.bossRuntime.handleAttack(player, entity, session.combat().chargedMeleeDamage(player));
            if (result.damaged()) {
                player.resetCooldown();
                session.combat().applyBossDirectWeaponEffects(player);
            }
            return result.handled();
        }
        HallsSessionBossRuntime.AttackResult bossAttack = session.bossRuntime.handleAttack(player, entity, session.combat().chargedMeleeDamage(player));
        if (bossAttack.damaged()) {
            player.resetCooldown();
        }
        if (bossAttack.handled()) {
            return true;
        }
        if (session.trapRuntime.handleTrapAttack(player, entity)) {
            return true;
        }
        BreakableProp prop = entity == null ? null : breakableProps.get(entity.getUniqueId());
        if (prop == null) {
            return false;
        }
        prop.damage();
        Location location = entity.getLocation();
        world.playSound(location, Sound.BLOCK_BARREL_CLOSE, 0.7f, 1.25f);
        world.spawnParticle(Particle.BLOCK, location.clone().add(0.0, 0.75, 0.0), 12, 0.25, 0.25, 0.25,
                prop.material().createBlockData());
        if (prop.health() <= 0) {
            breakBreakableProp(prop);
            if (player != null) {
                player.sendMessage(Component.text(prop.breakMessage(), NamedTextColor.GRAY));
            }
        }
        return true;
    }

    void renderExplorationContents(HallsSession.ExplorationBuild build, Set<HallsExplorationGenerator.Cell> reservedCells) {
        long started = System.nanoTime();
        int before = new HashSet<>(breakableProps.values()).size();
        int rareRoomIndex = rareBreakableRoomIndex(build.plan(), reservedCells, build.random());
        for (int i = 0; i < build.plan().rooms().size(); i++) {
            placeGeneratedRoomContents(build.plan().rooms().get(i), build.random(), build.floor(), i,
                    build.floorDefinition(), build.levelType(), reservedCells, i == rareRoomIndex);
        }
        session.planner().debugGeneration("contents", started, "breakables " + (new HashSet<>(breakableProps.values()).size() - before));
    }

    int rareBreakableRoomIndex(HallsExplorationGenerator.Plan plan,
                                       Set<HallsExplorationGenerator.Cell> reservedCells,
                                       Random random) {
        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < plan.rooms().size(); i++) {
            HallsExplorationGenerator.Room room = plan.rooms().get(i);
            Set<HallsExplorationGenerator.Cell> usedCells = new HashSet<>();
            if (randomFreeContentCell(openContentCells(room), room, random, reservedCells, usedCells) != null) {
                candidates.add(i);
            }
        }
        return candidates.isEmpty() ? -1 : candidates.get(random.nextInt(candidates.size()));
    }

    private void placeRoomContents(HallsFloorBuilder.RoomPlacement room,
                                   Random random,
                                   int floor,
                                   int roomIndex,
                                   HallsScenario.FloorDefinition floorDefinition) {
        List<HallsSession.Cell> cells = session.builder().openInteriorCells(room);
        if (cells.isEmpty()) {
            return;
        }
        List<Integer> propLootRolls = bundledBreakableLootRolls(
                targetBreakableDropsForRoom(floorDefinition, roomIndex), cells.size(), random);
        for (int i = 0; i < propLootRolls.size(); i++) {
            HallsSession.Cell cell = cells.get(random.nextInt(cells.size()));
            HallsExplorationGenerator.Cell absolute = new HallsExplorationGenerator.Cell(room.startX() + cell.x(), room.startZ() + cell.z());
            spawnBreakableProp(absolute.x(), propBaseY(absolute), absolute.z(),
                    propArchetype(i, roomIndex, HallsLevelType.fallback("howling_corridors")),
                    propHealth(i), propLootRolls.get(i));
        }
    }

    void placeGeneratedRoomContents(HallsExplorationGenerator.Room room,
                                            Random random,
                                            int floor,
                                            int roomIndex,
                                            HallsScenario.FloorDefinition floorDefinition,
                                            HallsLevelType levelType,
                                            Set<HallsExplorationGenerator.Cell> reservedCells,
                                            boolean forceRareBreakable) {
        List<HallsSession.Cell> cells = openContentCells(room);
        if (cells.isEmpty()) {
            return;
        }
        List<Integer> propLootRolls = bundledBreakableLootRolls(
                targetBreakableDropsForRoom(floorDefinition, roomIndex), cells.size(), random);
        Set<HallsExplorationGenerator.Cell> usedCells = new HashSet<>();
        if (forceRareBreakable) {
            HallsSession.Cell cell = randomFreeContentCell(cells, room, random, reservedCells, usedCells);
            if (cell == null) {
                return;
            }
            HallsExplorationGenerator.Cell absolute = new HallsExplorationGenerator.Cell(room.startX() + cell.x(), room.startZ() + cell.z());
            usedCells.add(absolute);
            spawnBreakableProp(absolute.x(), propBaseY(absolute), absolute.z(),
                    rarePropArchetype(levelType), propHealth(0), 1);
            if (!propLootRolls.isEmpty()) {
                propLootRolls.removeFirst();
            }
        }
        for (int i = 0; i < propLootRolls.size(); i++) {
            HallsSession.Cell cell = randomFreeContentCell(cells, room, random, reservedCells, usedCells);
            if (cell == null) {
                return;
            }
            HallsExplorationGenerator.Cell absolute = new HallsExplorationGenerator.Cell(room.startX() + cell.x(), room.startZ() + cell.z());
            usedCells.add(absolute);
            spawnBreakableProp(absolute.x(), propBaseY(absolute), absolute.z(),
                    commonPropArchetype(i, roomIndex, levelType), propHealth(i), propLootRolls.get(i));
        }
    }

    private int propBaseY(HallsExplorationGenerator.Cell absolute) {
        return session.activeLiquidCells.contains(absolute) ? origin.y() - 2 : origin.y();
    }

    private int targetBreakableDropsForRoom(HallsScenario.FloorDefinition floorDefinition, int roomIndex) {
        int rooms = Math.max(1, floorDefinition.rooms());
        int baseDrops = Math.max(1, floorDefinition.breakables() / rooms);
        return baseDrops + (roomIndex < floorDefinition.breakables() % rooms ? 1 : 0);
    }

    private List<Integer> bundledBreakableLootRolls(int targetDrops, int availableCells, Random random) {
        int remainingDrops = Math.max(0, targetDrops);
        int remainingProps = Math.min(Math.max(0, availableCells), (remainingDrops + 1) / 2);
        List<Integer> rolls = new ArrayList<>();
        while (remainingDrops > 0 && remainingProps > 0) {
            int minForThis = Math.max(1, remainingDrops - (remainingProps - 1) * 3);
            int maxForThis = Math.min(3, remainingDrops - (remainingProps - 1));
            int count = minForThis;
            if (maxForThis > minForThis) {
                count += random.nextInt(maxForThis - minForThis + 1);
            }
            rolls.add(count);
            remainingDrops -= count;
            remainingProps--;
        }
        java.util.Collections.shuffle(rolls, random);
        return rolls;
    }

    private HallsSession.Cell randomFreeContentCell(List<HallsSession.Cell> cells,
                                       HallsExplorationGenerator.Room room,
                                       Random random,
                                       Set<HallsExplorationGenerator.Cell> reservedCells,
                                       Set<HallsExplorationGenerator.Cell> usedCells) {
        List<HallsSession.Cell> shuffled = new ArrayList<>(cells);
        java.util.Collections.shuffle(shuffled, random);
        for (HallsSession.Cell cell : shuffled) {
            HallsExplorationGenerator.Cell absolute = new HallsExplorationGenerator.Cell(room.startX() + cell.x(), room.startZ() + cell.z());
            if ((reservedCells == null || !reservedCells.contains(absolute)) && !usedCells.contains(absolute)) {
                return cell;
            }
        }
        return null;
    }

    private List<HallsSession.Cell> openContentCells(HallsExplorationGenerator.Room room) {
        if (!room.ventOnly()) {
            return session.builder().openInteriorCells(room);
        }
        List<HallsSession.Cell> cells = new ArrayList<>();
        for (int z = 1; z < room.layout().depth() - 1; z++) {
            for (int x = 1; x < room.layout().width() - 1; x++) {
                if (room.layout().at(x, z) == 'O') {
                    cells.add(new HallsSession.Cell(x, z));
                }
            }
        }
        return cells;
    }

    boolean isNearRoomExit(HallsFloorBuilder.RoomPlacement room, int x, int z) {
        return x == room.layout().width() / 2 || z == room.layout().depth() / 2;
    }

    boolean isNearRoomExit(HallsExplorationGenerator.Room room, int x, int z) {
        return x == room.layout().width() / 2 || z == room.layout().depth() / 2;
    }

    private HallsBreakableType propArchetype(int index, int roomIndex, HallsLevelType levelType) {
        return propArchetype(index, roomIndex, levelType, null);
    }

    private HallsBreakableType commonPropArchetype(int index, int roomIndex, HallsLevelType levelType) {
        HallsBreakableType type = propArchetype(index, roomIndex, levelType, "common");
        return type == null ? propArchetype(index, roomIndex, levelType, null) : type;
    }

    private HallsBreakableType rarePropArchetype(HallsLevelType levelType) {
        HallsBreakableType type = propArchetype(0, 0, levelType, "rare");
        return type == null ? propArchetype(0, 0, levelType, null) : type;
    }

    private HallsBreakableType propArchetype(int index, int roomIndex, HallsLevelType levelType, String rarity) {
        List<HallsBreakableType> archetypes = new ArrayList<>(breakableTypes.values());
        if (archetypes.isEmpty()) {
            archetypes = new ArrayList<>(HallsBreakableTypeLoader.loadBreakableTypes(plugin, null).values());
        }
        if (rarity != null) {
            archetypes = new ArrayList<>(archetypes.stream()
                    .filter(type -> type.rarity().equals(rarity))
                    .toList());
        }
        if (archetypes.isEmpty()) {
            return null;
        }
        archetypes.sort(Comparator.comparing(HallsBreakableType::id));
        int salt = levelType == null ? 0 : levelType.id().hashCode();
        return archetypes.get(Math.floorMod(index + roomIndex + salt, archetypes.size()));
    }

    private int propHealth(int index) {
        return 2 + Math.floorMod(index, 3);
    }

    HallsBreakableType breakableType(String id) {
        HallsBreakableType type = breakableTypes.get(id);
        if (type != null) {
            return type;
        }
        return HallsBreakableTypeLoader.loadBreakableTypes(plugin, null).values().iterator().next();
    }

    private void spawnBreakableProp(int x, int y, int z, HallsBreakableType archetype, int health) {
        spawnBreakableProp(x, y, z, archetype, health, 1);
    }

    private void spawnBreakableProp(int x, int y, int z, HallsBreakableType archetype, int health, int lootRolls) {
        spawnBreakableProp(x, y, z, archetype, health, archetype.loot(), lootRolls);
    }

    void spawnBreakableProp(int x,
                                    int y,
                                    int z,
                                    HallsBreakableType archetype,
                                    int health,
                                    List<HallsBreakableType.LootEntry> loot,
                                    int lootRolls) {
        List<UUID> displayIds = new ArrayList<>();
        for (HallsBreakableType.Part part : archetype.parts()) {
            displayIds.add(spawnPropDisplay(x + 0.5 + part.offsetX(), y + 0.5 + part.offsetY(), z + 0.5 + part.offsetZ(), part));
        }
        Location hitboxLocation = new Location(world, x + 0.5, y, z + 0.5);
        Interaction interaction = world.spawn(hitboxLocation, Interaction.class, entity -> {
            entity.setInteractionWidth(1.0f);
            entity.setInteractionHeight(archetype.hitboxHeight());
            entity.setResponsive(true);
            entity.setPersistent(false);
            entity.addScoreboardTag("omgames_hoc_breakable");
        });
        BreakableProp prop = new BreakableProp(interaction.getUniqueId(), displayIds, x, y, z, health,
                archetype.particleMaterial(), archetype.scrapDrops(), loot, Math.max(1, lootRolls), archetype.breakMessage());
        breakableProps.put(interaction.getUniqueId(), prop);
        for (UUID displayId : displayIds) {
            breakableProps.put(displayId, prop);
        }
    }

    private UUID spawnPropDisplay(double x, double y, double z, HallsBreakableType.Part part) {
        Location displayLocation = new Location(world, x, y, z);
        BlockDisplay display = world.spawn(displayLocation, BlockDisplay.class, entity -> {
            entity.setBlock(session.drops().displayBlockData(part.material(), part.blockData()));
            entity.setTransformation(smallRandomScaleTransformation(part.rotationX(), part.rotationY(), part.rotationZ()));
            entity.setPersistent(false);
            entity.addScoreboardTag("omgames_hoc_breakable");
        });
        return display.getUniqueId();
    }

    private void breakBreakableProp(BreakableProp prop) {
        Location dropLocation = null;
        Entity interaction = Bukkit.getEntity(prop.interactionId());
        if (interaction != null) {
            dropLocation = interaction.getLocation().clone().add(0.0, 0.25, 0.0);
        }
        removeBreakableProp(prop);
        session.drops().wakePhysicsDropsNear(dropLocation);
        if (dropLocation != null) {
            world.playSound(dropLocation, Sound.BLOCK_WOOD_BREAK, 0.8f, 1.0f);
            session.monsterRuntime.alert(dropLocation);
            for (int i = 0; i < prop.lootRolls(); i++) {
                applyLoot(prop.loot(), prop.scrapDrops(), dropLocation);
            }
        }
    }

    private void applyLoot(List<HallsBreakableType.LootEntry> loot, List<String> scrapDrops, Location dropLocation) {
        HallsBreakableType.LootEntry entry = rollLoot(loot);
        if (entry == null) {
            return;
        }
        int amount = entry.minAmount();
        if (entry.maxAmount() > entry.minAmount()) {
            amount += new Random().nextInt(entry.maxAmount() - entry.minAmount() + 1);
        }
        applyReward(resolveBreakableReward(entry.item(), scrapDrops), amount, dropLocation);
    }

    private String resolveBreakableReward(String reward, List<String> scrapDrops) {
        if (!reward.equals("scrap") && !reward.equals("random_scrap")) {
            return reward;
        }
        List<String> configured = scrapDrops == null || scrapDrops.isEmpty()
                ? List.of("wood_scrap", "iron_scrap")
                : scrapDrops;
        return configured.get(new Random().nextInt(configured.size()));
    }

    private HallsBreakableType.LootEntry rollLoot(List<HallsBreakableType.LootEntry> loot) {
        if (loot == null || loot.isEmpty()) {
            return null;
        }
        int totalWeight = loot.stream().mapToInt(HallsBreakableType.LootEntry::weight).sum();
        int roll = new Random().nextInt(Math.max(1, totalWeight));
        for (HallsBreakableType.LootEntry entry : loot) {
            roll -= entry.weight();
            if (roll < 0) {
                return entry;
            }
        }
        return loot.getLast();
    }

    private void applyReward(String reward, int amount, Location dropLocation) {
        ItemStack resolvedItem = resolveCatalogReward(reward, amount);
        if (resolvedItem != null) {
            session.drops().dropSessionItem(dropLocation, resolvedItem);
            return;
        }
        switch (reward) {
            case "blueprint" -> session.drops().dropSessionItem(dropLocation, session.items().blueprintFromScenario("normal", 8));
            case "normal_blueprint" -> session.drops().dropSessionItem(dropLocation, session.items().blueprintFromScenario("normal", 0));
            case "rare_blueprint" -> session.drops().dropSessionItem(dropLocation, session.items().blueprintFromScenario("rare", 0));
            case "coin", "coins" -> session.drops().dropSessionItem(dropLocation, session.items().coinItem(amount));
            case "wood_scrap" -> session.drops().dropSessionItem(dropLocation, session.items().scrapItem(Material.STICK, "Wood Scrap", NamedTextColor.GOLD, PropReward.WOOD_SCRAP, session.storage().multipliedScrap(amount)));
            case "iron_scrap" -> session.drops().dropSessionItem(dropLocation, session.items().scrapItem(Material.RAW_IRON, "Iron Scrap", NamedTextColor.GRAY, PropReward.IRON_SCRAP, session.storage().multipliedScrap(amount)));
            case "diamond_scrap" -> session.drops().dropSessionItem(dropLocation, session.items().scrapItem(Material.DIAMOND, "Diamond Scrap", NamedTextColor.AQUA, PropReward.DIAMOND_SCRAP, session.storage().multipliedScrap(amount)));
            case "redstone_scrap" -> session.drops().dropSessionItem(dropLocation, session.items().scrapItem(Material.REDSTONE, "Redstone Scrap", NamedTextColor.RED, PropReward.REDSTONE_SCRAP, session.storage().multipliedScrap(amount)));
            case "random_scrap", "scrap" -> {
                PropReward[] scraps = {PropReward.WOOD_SCRAP, PropReward.IRON_SCRAP, PropReward.DIAMOND_SCRAP, PropReward.REDSTONE_SCRAP};
                PropReward selected = scraps[new Random().nextInt(scraps.length)];
                applyReward(session.storage().scrapRewardId(selected), amount, dropLocation);
            }
            default -> {
            }
        }
    }

    private ItemStack resolveCatalogReward(String reward, int amount) {
        HallsItemType direct = itemTypes.get(reward);
        if (direct != null) {
            return session.items().definedItem(direct, amount);
        }
        return switch (reward) {
            case "weapon", "armor", "utility", "food" -> session.items().randomAllowedItem(reward, "normal", amount);
            case "rare_weapon" -> session.items().randomAllowedItem("weapon", "rare", amount);
            case "rare_armor" -> session.items().randomAllowedItem("armor", "rare", amount);
            case "rare_utility" -> session.items().randomAllowedItem("utility", "rare", amount);
            case "rare_food" -> session.items().randomAllowedItem("food", "rare", amount);
            default -> null;
        };
    }

    private Transformation smallRandomScaleTransformation() {
        return smallRandomScaleTransformation(0.0, 0.0, 0.0);
    }

    private Transformation smallRandomScaleTransformation(double rotationX, double rotationY, double rotationZ) {
        float scaleX = session.drops().randomDisplayScale(1.0f);
        float scaleY = session.drops().randomDisplayScale(1.0f);
        float scaleZ = session.drops().randomDisplayScale(1.0f);
        return HallsDisplayTransforms.centeredBlock(
                scaleX, scaleY, scaleZ,
                new Quaternionf().rotateXYZ((float) Math.toRadians(rotationX),
                        (float) Math.toRadians(rotationY),
                        (float) Math.toRadians(rotationZ)));
    }

    void removeBreakableProp(BreakableProp prop) {
        breakableProps.remove(prop.interactionId());
        for (UUID displayId : prop.displayIds()) {
            breakableProps.remove(displayId);
        }
        Entity interaction = Bukkit.getEntity(prop.interactionId());
        if (interaction != null) {
            interaction.remove();
        }
        for (UUID displayId : prop.displayIds()) {
            Entity display = Bukkit.getEntity(displayId);
            if (display != null) {
                display.remove();
            }
        }
    }

    static final class BreakableProp {
        private final UUID interactionId;
        private final List<UUID> displayIds;
        private final int x;
        private final int y;
        private final int z;
        private final Material material;
        private final List<String> scrapDrops;
        private final List<HallsBreakableType.LootEntry> loot;
        private final int lootRolls;
        private final String breakMessage;
        private int health;

        private BreakableProp(UUID interactionId,
                              List<UUID> displayIds,
                              int x,
                              int y,
                              int z,
                              int health,
                              Material material,
                              List<String> scrapDrops,
                              List<HallsBreakableType.LootEntry> loot,
                              int lootRolls,
                              String breakMessage) {
            this.interactionId = interactionId;
            this.displayIds = List.copyOf(displayIds);
            this.x = x;
            this.y = y;
            this.z = z;
            this.health = health;
            this.material = material;
            this.scrapDrops = List.copyOf(scrapDrops);
            this.loot = List.copyOf(loot);
            this.lootRolls = Math.max(1, lootRolls);
            this.breakMessage = breakMessage;
        }

        UUID interactionId() {
            return interactionId;
        }

        private List<UUID> displayIds() {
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

        private int health() {
            return health;
        }

        private Material material() {
            return material;
        }

        private List<String> scrapDrops() {
            return scrapDrops;
        }

        private List<HallsBreakableType.LootEntry> loot() {
            return loot;
        }

        private int lootRolls() {
            return lootRolls;
        }

        private String breakMessage() {
            return breakMessage;
        }

        private void damage() {
            health--;
        }
    }

    enum PropReward {
        WOOD_SCRAP,
        IRON_SCRAP,
        DIAMOND_SCRAP,
        REDSTONE_SCRAP
    }
}
