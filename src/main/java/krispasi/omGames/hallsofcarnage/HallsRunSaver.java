package krispasi.omGames.hallsofcarnage;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import krispasi.omGames.storage.YamlFiles;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Writes a run to its save file and restores it.
 */
final class HallsRunSaver {
    private final HallsSession session;
    private final JavaPlugin plugin;
    private final HallsScenario scenario;
    private final File dataFolder;
    private final Set<UUID> participants;
    // Participants who are offline right now, as they were when they left.
    final Map<UUID, OfflineParticipant> offlineParticipants = new HashMap<>();
    final Map<Integer, List<HallsCampRuntime.PlotState>> savedCampStates = new HashMap<>();
    final Map<Integer, Set<Integer>> savedCampUnlockedDoors = new HashMap<>();

    HallsRunSaver(HallsSession session) {
        this.session = session;
        this.plugin = session.plugin;
        this.scenario = session.scenario;
        this.dataFolder = session.dataFolder;
        this.participants = session.participants;
    }

    void replaceOfflineState(UUID playerId, HallsSaveData.PlayerState state) {
        // Floor time 0 never matches, so the player is brought to the elevator when they return.
        offlineParticipants.put(playerId, new OfflineParticipant(state, 0L));
    }

    List<HallsCampRuntime.PlotState> activeCampPlotStates() {
        if (session.isCurrentFloorCamp()) {
            captureCurrentCampState();
        }
        return savedCampStates.getOrDefault(sharedCampStateKey(), List.of());
    }

    public void save(String reason) {
        try {
            captureCurrentCampState();
            if (!session.elevator().elevatorChestSnapshotLocked) {
                session.elevator().captureElevatorChestContents(false);
            }
            File folder = new File(dataFolder, "saves");
            if (!folder.exists() && !folder.mkdirs()) {
                plugin.getLogger().warning("Failed to create Halls save folder: " + folder);
                return;
            }
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.set("schema-version", 1);
            yaml.set("reason", reason);
            yaml.set("scenario", scenario.id());
            yaml.set("endless.run-seed", session.endlessRunSeed);
            yaml.set("host", session.hostId.toString());
            yaml.set("difficulty.id", session.difficultyId);
            yaml.set("difficulty.multiplier", session.difficultyMultiplier);
            yaml.set("current-floor", session.currentFloor);
            yaml.set("active-level-type", session.activeLevelTypeId);
            yaml.set("saved-at", System.currentTimeMillis());
            yaml.set("participants", participants.stream().map(UUID::toString).sorted().toList());
            yaml.set("storage.wood", session.storage().woodScrap);
            yaml.set("storage.iron", session.storage().ironScrap);
            yaml.set("storage.diamond", session.storage().diamondScrap);
            yaml.set("storage.redstone", session.storage().redstoneScrap);
            yaml.set("storage.coins", session.storage().coins);
            yaml.set("camp-bank.coins", session.storage().campBankCoins);
            yaml.set("camp-bank.keys", session.storage().campKeys);
            yaml.set("camp-bank.keys-earned", session.storage().campKeysEarned);
            yaml.set("shame.current", session.storage().runShame);
            yaml.set("research.points", session.storage().researchPoints);
            yaml.set("research.unlocked", session.storage().unlockedResearch.stream().sorted().toList());
            yaml.set("research.exploration-floors-since-camp", session.explorationFloorsSinceCamp);
            yaml.set("team-lives.remaining", session.lives().remainingLives);
            yaml.set("team-lives.last-camp-floor", session.lives().lastCampFloor);
            yaml.set("elevator-chest", java.util.Arrays.asList(session.elevator().elevatorChestContents));
            savePlayers(yaml);
            saveCamps(yaml);
            if (session.lives().lastCampCheckpoint != null) {
                session.lives().lastCampCheckpoint.save(yaml);
            }
            YamlFiles.save(yaml, saveFile());
        } catch (IOException | RuntimeException ex) {
            plugin.getLogger().warning("Failed to save Halls session " + session.id + ": " + ex.getMessage());
        }
    }

    void restoreSavedSessionState(HallsSaveData save) {
        session.lives().ghostPlayers.clear();
        savedCampStates.clear();
        savedCampStates.putAll(save.camps());
        resetCampHarvestForNewRun();
        savedCampUnlockedDoors.clear();
        savedCampUnlockedDoors.putAll(save.campUnlockedDoors());
        session.elevator().elevatorChestContents = cloneArray(save.elevatorChest(), 27);
        session.elevator().elevatorChestSnapshotLocked = true;
        session.storage().woodScrap = Math.max(0, save.woodScrap());
        session.storage().ironScrap = Math.max(0, save.ironScrap());
        session.storage().diamondScrap = Math.max(0, save.diamondScrap());
        session.storage().redstoneScrap = Math.max(0, save.redstoneScrap());
        session.storage().coins = Math.max(0, save.coins());
        session.storage().campBankCoins = Math.max(0, save.campBankCoins());
        session.storage().campKeys = Math.max(0, save.campKeys());
        session.storage().campKeysEarned = Math.max(0, save.campKeysEarned());
        session.storage().runShame = Math.max(0, save.runShame());
        session.storage().researchPoints = Math.max(0, save.researchPoints());
        session.storage().unlockedResearch.clear();
        session.storage().unlockedResearch.addAll(save.unlockedResearch());
        session.storage().unlockRootResearch();
        session.explorationFloorsSinceCamp = Math.max(0, save.explorationFloorsSinceCamp());
        session.lives().remainingLives = Math.max(0, save.remainingLives());
        session.lives().lastCampFloor = Math.max(0, save.lastCampFloor());
        session.activeFloorModifiers = HallsFloorModifiers.none();
        session.lives().firstGhostCoinCacheDropped = false;
        session.utilities().compassTrailCountdown = 0;
        session.utilities().utilityCooldowns.clear();
        session.combat().sculkMaulSplashCooldowns.clear();
        session.planner().scannedFloorModifiers.clear();
        session.totems().healthTotemLevels.clear();
        session.totems().speedTotemLevels.clear();
        session.sculkRuntime.clearAll();
        for (Map.Entry<UUID, HallsSaveData.PlayerState> entry : save.players().entrySet()) {
            session.sculkRuntime.setSculk(entry.getKey(), entry.getValue().sculk());
        }
        session.lives().lastCampCheckpoint = HallsCampCheckpoint.fromSaveData(save.lastCampCheckpoint());
    }

    void restoreSavedPlayer(Player player, HallsSaveData.PlayerState state) {
        if (player == null || state == null) {
            return;
        }
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        for (int slot = 0; slot <= 8 && slot < state.hotbar().length; slot++) {
            inventory.setItem(slot, cloneOrNull(state.hotbar()[slot]));
        }
        ItemStack[] armor = cloneArray(state.armor(), 4);
        inventory.setArmorContents(armor);
        inventory.setItemInOffHand(cloneOrNull(state.offhand()));
        session.items().applyInventoryLimit(player);
    }

    void restoreSavedHealth(Player player, HallsSaveData.PlayerState state) {
        if (player == null) {
            return;
        }
        double savedHealth = state == null ? -1.0 : state.health();
        if (savedHealth <= 0.0) {
            session.lives().healPlayerToFull(player);
            return;
        }
        player.setHealth(Math.min(session.lives().maxHealth(player), Math.max(1.0, savedHealth)));
    }

    ItemStack[] cloneArray(ItemStack[] source, int size) {
        ItemStack[] copy = new ItemStack[size];
        if (source == null) {
            return copy;
        }
        for (int i = 0; i < Math.min(source.length, size); i++) {
            copy[i] = cloneOrNull(source[i]);
        }
        return copy;
    }

    Map<UUID, HallsSaveData.PlayerState> capturePlayerStates() {
        Map<UUID, HallsSaveData.PlayerState> states = new HashMap<>();
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            states.put(playerId, capturePlayerState(playerId, player));
        }
        return Map.copyOf(states);
    }

    HallsSaveData.PlayerState capturePlayerState(UUID playerId, Player player) {
        OfflineParticipant offline = player == null ? offlineParticipants.get(playerId) : null;
        if (offline != null) {
            HallsSaveData.PlayerState last = offline.state();
            return new HallsSaveData.PlayerState(last.name(), session.lives().ghostPlayers.contains(playerId), last.health(),
                    session.sculkRuntime.sculkPercent(playerId),
                    session.totems().aggregateTotemLevel(session.totems().healthTotemLevels, playerId),
                    session.totems().aggregateTotemLevel(session.totems().speedTotemLevels, playerId),
                    cloneArray(last.hotbar(), 9), cloneArray(last.armor(), 4), cloneOrNull(last.offhand()));
        }
        String name = player == null ? playerId.toString().substring(0, 8) : player.getName();
        ItemStack[] hotbar = new ItemStack[9];
        ItemStack[] armor = new ItemStack[4];
        ItemStack offhand = null;
        if (player != null) {
            PlayerInventory inventory = player.getInventory();
            for (int slot = 0; slot <= 8; slot++) {
                hotbar[slot] = cloneOrNull(inventory.getItem(slot));
            }
            armor = cloneArray(inventory.getArmorContents(), 4);
            offhand = cloneOrNull(inventory.getItemInOffHand());
        }
        return new HallsSaveData.PlayerState(
                name,
                session.lives().ghostPlayers.contains(playerId),
                player == null ? -1.0 : Math.max(0.0, player.getHealth()),
                session.sculkRuntime.sculkPercent(playerId),
                session.totems().aggregateTotemLevel(session.totems().healthTotemLevels, playerId),
                session.totems().aggregateTotemLevel(session.totems().speedTotemLevels, playerId),
                hotbar,
                armor,
                offhand
        );
    }

    private void savePlayers(YamlConfiguration yaml) {
        for (UUID playerId : participants) {
            Player player = Bukkit.getPlayer(playerId);
            HallsSaveData.PlayerState state = capturePlayerState(playerId, player);
            String path = "players." + playerId;
            yaml.set(path + ".ghost", session.lives().ghostPlayers.contains(playerId));
            yaml.set(path + ".health", state.health());
            yaml.set(path + ".sculk", session.sculkRuntime.sculkPercent(playerId));
            yaml.set(path + ".health-totem-level", session.totems().aggregateTotemLevel(session.totems().healthTotemLevels, playerId));
            yaml.set(path + ".speed-totem-level", session.totems().aggregateTotemLevel(session.totems().speedTotemLevels, playerId));
            if (player == null && !offlineParticipants.containsKey(playerId)) {
                continue;
            }
            yaml.set(path + ".name", state.name());
            yaml.set(path + ".hotbar", java.util.Arrays.asList(state.hotbar()));
            yaml.set(path + ".armor", java.util.Arrays.asList(state.armor()));
            yaml.set(path + ".offhand", state.offhand());
        }
    }

    private void saveCamps(YamlConfiguration yaml) {
        Set<Integer> campKeys = new HashSet<>();
        campKeys.addAll(savedCampStates.keySet());
        campKeys.addAll(savedCampUnlockedDoors.keySet());
        for (Integer campKey : campKeys) {
            List<HallsCampRuntime.PlotState> states = savedCampStates.getOrDefault(campKey, List.of());
            List<Map<String, Object>> plots = new ArrayList<>();
            for (HallsCampRuntime.PlotState state : states) {
                Map<String, Object> row = new HashMap<>();
                row.put("plot", state.plotId());
                row.put("building", state.buildingId());
                row.put("level", state.level());
                row.put("harvest-remaining", state.harvestRemaining());
                row.put("harvest-used", state.harvestUsed());
                row.put("storage", java.util.Arrays.asList(cloneArray(state.storageContents(), 54)));
                plots.add(row);
            }
            yaml.set("camps." + campKey + ".plots", plots);
            Set<Integer> unlockedDoors = savedCampUnlockedDoors.getOrDefault(campKey, Set.of());
            if (!unlockedDoors.isEmpty()) {
                yaml.set("camps." + campKey + ".unlocked-doors", unlockedDoors.stream().sorted().toList());
            }
        }
    }

    File saveFile() {
        String participantsKey = participants.stream()
                .map(UUID::toString)
                .sorted()
                .collect(java.util.stream.Collectors.joining("_"));
        return new File(new File(dataFolder, "saves"), scenario.id() + "_" + participantsKey + ".yml");
    }

    private ItemStack cloneOrNull(ItemStack item) {
        return item == null || item.getType().isAir() ? null : item.clone();
    }

    void captureCurrentCampState() {
        if (!session.isCurrentFloorCamp() || session.builder().isBuildingCamp()) {
            return;
        }
        List<HallsCampRuntime.PlotState> snapshot = session.campRuntime.snapshot();
        Set<Integer> unlockedDoors = session.campRuntime.unlockedDoors();
        if (unlockedDoors.isEmpty()) {
            savedCampUnlockedDoors.remove(sharedCampStateKey());
        } else {
            savedCampUnlockedDoors.put(sharedCampStateKey(), unlockedDoors);
        }
        if (snapshot.isEmpty()) {
            savedCampStates.remove(sharedCampStateKey());
            return;
        }
        savedCampStates.put(sharedCampStateKey(), snapshot);
    }

    int sharedCampStateKey() {
        return 0;
    }

    void resetCampHarvestForNewRun() {
        for (Map.Entry<Integer, List<HallsCampRuntime.PlotState>> entry : new ArrayList<>(savedCampStates.entrySet())) {
            List<HallsCampRuntime.PlotState> refreshed = new ArrayList<>();
            for (HallsCampRuntime.PlotState state : entry.getValue()) {
                HallsBuildingType building = session.buildingTypes.get(state.buildingId());
                if (building != null && defaultRunUses(building, Math.max(1, Math.min(3, state.level()))) > 0) {
                    int level = Math.max(1, Math.min(3, state.level()));
                    refreshed.add(new HallsCampRuntime.PlotState(
                            state.plotId(),
                            state.buildingId(),
                            level,
                            defaultRunUses(building, level),
                            0,
                            state.storageContents()));
                    continue;
                }
                refreshed.add(state);
            }
            savedCampStates.put(entry.getKey(), List.copyOf(refreshed));
        }
    }

    void refreshCurrentCampRunUses() {
        session.campRuntime.refreshRunUses();
        captureCurrentCampState();
    }

    private int defaultRunUses(HallsBuildingType building, int level) {
        if (building == null) {
            return 0;
        }
        int configured = building.level(level).harvestUses();
        if (configured > 0) {
            return configured;
        }
        if (building.id().equals("sculk_purifier") || building.id().startsWith("sculk_purifier_")) {
            return 3;
        }
        if (building.id().equals("grindstone") || building.id().equals("forge")) {
            return 1;
        }
        if (building.id().equals("health_totem") || building.id().equals("speed_totem")) {
            return 1;
        }
        return 0;
    }

    record OfflineParticipant(HallsSaveData.PlayerState state, long floorStartedAtMillis) {
    }
}
