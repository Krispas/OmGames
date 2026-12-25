package krispasi.omGames.bedwars.game;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.gui.TeamPickMenu;
import krispasi.omGames.bedwars.item.TeamSelectItemData;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.BlockPoint;
import krispasi.omGames.bedwars.recovery.MatchParticipantMarker;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Team;

/**
 * The time before a match: the countdown, the island above the map and the items to prepare the match.
 */
public final class MatchLobby {
    private static final int LOBBY_REGEN_DURATION_TICKS = 60;

    private final GameSession session;
    private final BedwarsManager bedwarsManager;
    private final Arena arena;
    private final List<BukkitTask> tasks;
    private final JavaPlugin plugin;
    private final Map<BlockPoint, BlockState> temporaryMapLobbyIslandBlocks = new HashMap<>();
    boolean teamPickEnabled;
    BukkitTask lobbyCountdownTask;
    boolean lobbyCountdownPaused;
    int lobbyCountdownRemaining;
    UUID lobbyInitiatorId;

    MatchLobby(GameSession session) {
        this.session = session;
        this.bedwarsManager = session.bedwarsManager;
        this.arena = session.arena;
        this.tasks = session.tasks;
        this.plugin = session.plugin;
    }

    void cancelCountdown() {
        if (lobbyCountdownTask != null) {
            lobbyCountdownTask.cancel();
        }
        lobbyCountdownTask = null;
        lobbyCountdownPaused = false;
        lobbyCountdownRemaining = 0;
        lobbyInitiatorId = null;
    }

    void reset() {
        temporaryMapLobbyIslandBlocks.clear();
    }

    public boolean isLobbyInitiator(UUID playerId) {
        return playerId != null && playerId.equals(lobbyInitiatorId);
    }

    public boolean isTeamPickEnabled() {
        return teamPickEnabled;
    }

    public void setTeamPickEnabled(boolean enabled) {
        teamPickEnabled = enabled;
    }

    public void openTeamPickMenu(Player player) {
        if (player == null) {
            return;
        }
        if (!session.isLobby() || !teamPickEnabled || !session.world().isInArenaWorld(player.getWorld())) {
            return;
        }
        new TeamPickMenu(session, player).open(player);
    }

    void applyLobbyBuffsToLobbyPlayers() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!session.world().isInArenaWorld(player.getWorld()) || player.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            applyLobbyBuffs(player);
        }
    }

    void applyLobbyBuffs(Player player) {
        if (player == null) {
            return;
        }
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setExhaustion(0.0f);
        player.addPotionEffect(new PotionEffect(
                PotionEffectType.REGENERATION,
                LOBBY_REGEN_DURATION_TICKS,
                0,
                false,
                false,
                false
        ), true);
    }

    public int getLobbyCountdownRemaining() {
        return lobbyCountdownRemaining;
    }

    public boolean isLobbyCountdownPaused() {
        return lobbyCountdownPaused;
    }

    public void toggleLobbyCountdownPause() {
        if (lobbyCountdownTask == null) {
            return;
        }
        lobbyCountdownPaused = !lobbyCountdownPaused;
    }

    public void skipLobbyCountdown() {
        if (lobbyCountdownTask == null) {
            return;
        }
        lobbyCountdownRemaining = 0;
        lobbyCountdownPaused = false;
        session.beginMatchFromLobby();
    }

    void startLobbyCountdown() {
        if (lobbyCountdownTask != null) {
            lobbyCountdownTask.cancel();
        }
        lobbyCountdownTask = new BukkitRunnable() {
            @Override
            public void run() {
                session.safeRun("lobbyCountdown", () -> {
                    if (session.state != GameState.LOBBY) {
                        cancel();
                        return;
                    }
                    if (lobbyCountdownPaused) {
                        return;
                    }
                    if (lobbyCountdownRemaining <= 0) {
                        session.showTitleAll(Component.text("GO!", NamedTextColor.GREEN), Component.empty());
                        session.beginMatchFromLobby();
                        cancel();
                        return;
                    }
                    session.startCountdownRemaining = lobbyCountdownRemaining;
                    session.showTitleAll(Component.text("Starting in " + lobbyCountdownRemaining, NamedTextColor.YELLOW), Component.empty());
                    lobbyCountdownRemaining--;
                });
            }
        }.runTaskTimer(plugin, 0L, 20L);
        tasks.add(lobbyCountdownTask);
    }

    void createTemporaryMapLobbyIsland() {
        removeTemporaryMapLobbyIsland();
        Location lobby = resolveMapLobbyLocation();
        if (lobby == null || lobby.getWorld() == null) {
            return;
        }
        World world = lobby.getWorld();
        int floorY = lobby.getBlockY() - 1;
        if (floorY < world.getMinHeight() || floorY >= world.getMaxHeight()) {
            return;
        }
        int centerX = lobby.getBlockX();
        int centerZ = lobby.getBlockZ();
        for (int dx = -7; dx <= 7; dx++) {
            for (int dz = -7; dz <= 7; dz++) {
                Block block = world.getBlockAt(centerX + dx, floorY, centerZ + dz);
                BlockPoint point = new BlockPoint(block.getX(), block.getY(), block.getZ());
                temporaryMapLobbyIslandBlocks.put(point, block.getState());
                session.world().rememberOriginalBlock(block);
                block.setType(Material.BARRIER, false);
            }
        }
    }

    void removeTemporaryMapLobbyIsland() {
        if (temporaryMapLobbyIslandBlocks.isEmpty()) {
            return;
        }
        for (BlockState snapshot : temporaryMapLobbyIslandBlocks.values()) {
            if (snapshot != null) {
                snapshot.update(true, false);
            }
        }
        temporaryMapLobbyIslandBlocks.clear();
    }

    void giveTeamSelectItem(Player player) {
        MatchParticipantMarker.mark(bedwarsManager.getPlugin(), player);
        ItemStack item = new ItemStack(Material.RED_BED);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text("Pick a Team", NamedTextColor.YELLOW));
        meta.lore(List.of(
                Component.text("Right click to choose your team.", NamedTextColor.GRAY)
        ));
        TeamSelectItemData.apply(meta);
        item.setItemMeta(meta);
        placeLobbyItem(player, item, 4);
    }

    void giveLobbyControlItems(Player player) {
        if (player == null) {
            return;
        }
        MatchParticipantMarker.mark(bedwarsManager.getPlugin(), player);
        ItemStack manage = new ItemStack(Material.WHITE_BED);
        ItemMeta manageMeta = manage.getItemMeta();
        manageMeta.displayName(Component.text("Manage Teams", NamedTextColor.YELLOW));
        manageMeta.lore(List.of(
                Component.text("Right click to edit teams.", NamedTextColor.GRAY)
        ));
        krispasi.omGames.bedwars.item.LobbyControlItemData.apply(manageMeta, "manage");
        manage.setItemMeta(manageMeta);

        ItemStack pause = new ItemStack(Material.RED_CONCRETE);
        ItemMeta pauseMeta = pause.getItemMeta();
        pauseMeta.displayName(Component.text("Pause Timer", NamedTextColor.RED));
        pauseMeta.lore(List.of(
                Component.text("Right click to pause/resume.", NamedTextColor.GRAY)
        ));
        krispasi.omGames.bedwars.item.LobbyControlItemData.apply(pauseMeta, "pause");
        pause.setItemMeta(pauseMeta);

        ItemStack skip = new ItemStack(Material.GREEN_CONCRETE);
        ItemMeta skipMeta = skip.getItemMeta();
        skipMeta.displayName(Component.text("Skip Timer", NamedTextColor.GREEN));
        skipMeta.lore(List.of(
                Component.text("Right click to start.", NamedTextColor.GRAY)
        ));
        krispasi.omGames.bedwars.item.LobbyControlItemData.apply(skipMeta, "skip");
        skip.setItemMeta(skipMeta);

        placeLobbyItem(player, manage, 0);
        placeLobbyItem(player, pause, 1);
        placeLobbyItem(player, skip, 2);
    }

    private void placeLobbyItem(Player player, ItemStack item, int slot) {
        if (player == null || item == null) {
            return;
        }
        if (slot >= 0 && slot < 9 && player.getInventory().getItem(slot) == null) {
            player.getInventory().setItem(slot, item);
            return;
        }
        player.getInventory().addItem(item);
    }

    Location resolveMapLobbyLocation() {
        Location mapLobby = arena.getMapLobbyLocation();
        if (mapLobby != null) {
            return mapLobby;
        }
        World world = arena.getWorld();
        return world != null && arena.getCenter() != null ? arena.getCenter().toLocation(world) : null;
    }
}
