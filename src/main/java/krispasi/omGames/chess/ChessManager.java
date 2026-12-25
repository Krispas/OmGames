package krispasi.omGames.chess;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import krispasi.omGames.storage.OmGamesDatabase;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

public final class ChessManager {
    private final JavaPlugin plugin;
    private final ChessDatabaseService databaseService;
    private final org.bukkit.NamespacedKey timestampKey;
    private final ChessMatchRuntime setupRuntime;
    private final ChessGuiController guiController;
    private final Map<String, ChessMatchRuntime> activeMatches = new LinkedHashMap<>();
    // Copy of the matches for the async chat event, which must not touch activeMatches.
    private volatile List<ChessMatchRuntime> chatMatches = List.of();

    public ChessManager(JavaPlugin plugin, OmGamesDatabase database) {
        this.plugin = plugin;
        this.databaseService = new ChessDatabaseService(plugin, database);
        this.timestampKey = new org.bukkit.NamespacedKey(plugin, "chess_timestamp");
        this.setupRuntime = new ChessMatchRuntime(plugin, databaseService);
        this.guiController = new ChessGuiController(plugin, this);
        this.setupRuntime.setGuiController(guiController);
    }

    public void load() {
        databaseService.load();
        for (ChessDatabaseService.ActiveMatchState state : databaseService.loadActiveMatchStates()) {
            ChessMatchRuntime runtime = new ChessMatchRuntime(plugin, databaseService);
            runtime.setGuiController(guiController);
            runtime.restoreActiveMatchState(state);
            if (runtime.isMatchActive()) {
                activeMatches.put(runtime.matchCommandName(), runtime);
                chatMatches = List.copyOf(activeMatches.values());
            } else {
                runtime.shutdown();
            }
        }
    }

    public void shutdown() {
        for (ChessMatchRuntime runtime : new ArrayList<>(activeMatches.values())) {
            runtime.shutdown();
        }
        setupRuntime.shutdown();
        databaseService.shutdown();
    }

    public Result buildBoard(org.bukkit.command.CommandSender sender, int x, int y, int z) {
        return setupRuntime.buildBoard(sender, x, y, z);
    }

    public Result resetBoard() {
        return resetBoard(null, null);
    }

    public Result resetBoard(org.bukkit.command.CommandSender sender, String boardName) {
        if ("*".equals(boardName)) {
            List<ChessDatabaseService.BoardRef> boards = databaseService.getBoards();
            if (boards.isEmpty()) return Result.fail("No chess boards are available.");
            int reset = 0;
            for (ChessDatabaseService.BoardRef board : boards) {
                ChessMatchRuntime runtime = activeMatchByBoard(board.timestamp());
                if (runtime != null) {
                    runtime.cancel();
                    purgeInactiveMatches();
                }
                if (setupRuntime.resetBoard(board.timestamp()).success()) reset++;
            }
            return Result.ok("Reset " + reset + " chess board" + (reset == 1 ? "" : "s") + ".");
        }
        String resolved = resolveBoardName(sender, boardName);
        if (resolved == null) {
            return Result.fail("No chess board is available.");
        }
        ChessMatchRuntime runtime = activeMatchByBoard(resolved);
        if (runtime != null) {
            runtime.cancel();
            purgeInactiveMatches();
        }
        return setupRuntime.resetBoard(resolved);
    }

    public Result setPalette(Material lightBlock, Material darkBlock, Material highlightBlock) {
        setupRuntime.setPalette(lightBlock, darkBlock, highlightBlock);
        for (ChessMatchRuntime runtime : activeMatches.values()) {
            runtime.setPalette(lightBlock, darkBlock, highlightBlock);
        }
        return Result.ok("Chess board palette set to " + lightBlock.getKey() + ", " + darkBlock.getKey()
                + ", " + highlightBlock.getKey() + ".");
    }

    public Result setSelectionBlock(Material selectionBlock) {                              //why isnt this merged with setPalette thing merge it, it should work like the highlight block
        setupRuntime.setSelectionBlock(selectionBlock);
        for (ChessMatchRuntime runtime : activeMatches.values()) {
            runtime.setSelectionBlock(selectionBlock);
        }
        return Result.ok("Chess selected-figure block set to " + selectionBlock.getKey() + ".");
    }

    public Result resetPalette() {
        setupRuntime.resetPalette();
        for (ChessMatchRuntime runtime : activeMatches.values()) {
            runtime.resetPalette();
        }
        return Result.ok("Chess board palette reset to defaults.");
    }

    public Result removeBoard(String timestamp) {
        if (timestamp == null || timestamp.isBlank()) {
            return Result.fail("Usage: /chess board remove <board|*>");
        }
        if (timestamp.equals("*")) {
            for (ChessMatchRuntime runtime : new ArrayList<>(activeMatches.values())) {
                runtime.cancelMatch("*");
            }
            activeMatches.clear();
            reapplyActivePlayerStates();
        } else {
            ChessMatchRuntime runtime = activeMatchByIdentifier(timestamp);
            if (runtime != null) {
                runtime.cancel();
                purgeInactiveMatches();
                reapplyActivePlayerStates();
            }
        }
        return setupRuntime.removeBoard(timestamp);
    }

    public List<String> getBoardTimestamps() {
        return databaseService.getBoards().stream()
                .map(ChessDatabaseService.BoardRef::timestamp)
                .toList();
    }

    public List<String> getActiveMatchTimestamps() {
        purgeInactiveMatches();
        return activeMatches.keySet().stream().toList();
    }

    public List<String> getMatchLogTimestamps() {
        return databaseService.getMatchLogTimestamps();
    }

    public Result setTeam(ChessSide side, List<Player> players) {
        return setupRuntime.setTeam(side, players);
    }

    public Result startMatch() {
        return startMatch(null);
    }

    public Result startMatch(org.bukkit.command.CommandSender sender, String boardTimestamp) {
        return startMatch(resolveBoardName(sender, boardTimestamp));
    }

    public Result startMatch(String boardTimestamp) {
        String resolvedBoardTimestamp = resolveBoardTimestamp(boardTimestamp);
        if (resolvedBoardTimestamp == null) {
            return Result.fail(boardTimestamp == null || boardTimestamp.isBlank()
                    ? "No chess board is available. Build one with /chess board build <x> <y> <z>."
                    : "No chess board exists for timestamp " + boardTimestamp + ".");
        }
        ChessMatchRuntime activeOnBoard = activeMatchByBoard(resolvedBoardTimestamp);
        if (activeOnBoard != null) {
            return Result.fail("Chess board " + resolvedBoardTimestamp + " already has active match "
                    + activeOnBoard.activeMatchStartedAt() + ".");
        }
        ChessMatchRuntime runtime = new ChessMatchRuntime(plugin, databaseService);
        runtime.setGuiController(guiController);
        copyPendingSetupTo(runtime);
        Result result = runtime.startMatch(resolvedBoardTimestamp);
        if (!result.success()) {
            runtime.shutdown();
            return result;
        }
        activeMatches.put(runtime.matchCommandName(), runtime);
        chatMatches = List.copyOf(activeMatches.values());
        return Result.ok(result.message() + " Log: " + runtime.activeMatchStartedAt() + ".");
    }

    public Result setTestMode(boolean enabled) {
        return setTestMode(null, null, enabled);
    }

    public Result setTestMode(org.bukkit.command.CommandSender sender, String target, boolean enabled) {
        ChessMatchRuntime runtime = activeMatchByTarget(sender, target);
        if (runtime != null) {
            return runtime.setTestMode(enabled);
        }
        return setupRuntime.setTestMode(enabled);
    }

    public Result setSetting(String settingKey, boolean value) {
        return setSetting(null, null, settingKey, value);
    }

    public Result setSetting(org.bukkit.command.CommandSender sender, String target, String settingKey, boolean value) {
        if (activeMatches.isEmpty()) {
            return setupRuntime.setSetting(settingKey, value);
        }
        ChessMatchRuntime runtime = activeMatchByTarget(sender, target);
        return runtime == null ? setupRuntime.setSetting(settingKey, value) : runtime.setSetting(settingKey, value);
    }

    public Result setFigureStyle(String style) {
        return setFigureStyle(null, null, style);
    }

    public Result setFigureStyle(org.bukkit.command.CommandSender sender, String target, String style) {
        if (activeMatches.isEmpty()) {
            return setupRuntime.setFigureStyle(style);
        }
        ChessMatchRuntime runtime = activeMatchByTarget(sender, target);
        return runtime == null ? setupRuntime.setFigureStyle(style) : runtime.setFigureStyle(style);
    }

    public Result setTimer(ChessTimerConfig timerConfig) {
        return setTimer(null, null, timerConfig);
    }

    public Result setTimer(org.bukkit.command.CommandSender sender, String target, ChessTimerConfig timerConfig) {
        ChessMatchRuntime runtime = activeMatchByTarget(sender, target);
        if (runtime != null) {
            return runtime.setTimer(timerConfig);
        }
        return setupRuntime.setTimer(timerConfig);
    }

    public Result togglePause(Player player, String target) {
        ChessMatchRuntime runtime = activeMatchByTarget(player, target);
        return runtime == null ? Result.fail("No chess match is active for you.") : runtime.togglePause();
    }

    public Result spectate(Player player, String target) {
        ChessMatchRuntime runtime = activeMatchByTarget(player, normalizeWildcardTarget(target));
        if (runtime == null) {
            return Result.fail("No active chess match matched.");
        }
        Result result = runtime.spectate(player);
        if (result.success()) {
            guiController.giveSpectatorHotbar(player);
        }
        return result;
    }

    public Result resetPlayer(Player player) {
        if (player == null) {
            return Result.fail("Player is not online.");
        }
        setupRuntime.resetPlayerRuntime(player);
        for (ChessMatchRuntime runtime : activeMatches.values()) {
            runtime.resetPlayerRuntime(player);
        }
        return Result.ok("Reset chess runtime state for " + player.getName() + ".");
    }

    public void openMenu(Player player) {
        guiController.openMenu(player);
    }

    public boolean handleGuiInventoryClick(Player player, org.bukkit.inventory.Inventory inventory, int slot) {
        return guiController.handleInventoryClick(player, inventory, slot);
    }

    public boolean handleGuiInventoryClose(Player player, org.bukkit.inventory.Inventory inventory) {
        return guiController.handleInventoryClose(player, inventory);
    }

    public boolean isChessToolbarItem(org.bukkit.inventory.ItemStack item) {
        return guiController.isToolbarItem(item);
    }

    public boolean handleGuiHotbarInteract(Player player, org.bukkit.inventory.ItemStack item) {
        return guiController.handleHotbarInteract(player, item);
    }

    Result startGuiMatch(Player challenger, Player target, ChessGuiController.PlayerOptions options) {
        if (challenger == null || target == null || options == null) {
            return Result.fail("Both chess players must be online.");
        }
        applyGuiOptions(challenger, options);
        List<Player> white = new ArrayList<>();
        List<Player> black = new ArrayList<>();
        ChessSide side = options.startingSide();
        if (side == null) {
            side = Math.random() < 0.5D ? ChessSide.WHITE : ChessSide.BLACK;
        }
        if (side == ChessSide.WHITE) {
            white.add(challenger);
            black.add(target);
        } else {
            white.add(target);
            black.add(challenger);
        }
        Result whiteResult = setTeam(ChessSide.WHITE, white);
        if (!whiteResult.success()) {
            return whiteResult;
        }
        Result blackResult = setTeam(ChessSide.BLACK, black);
        if (!blackResult.success()) {
            return blackResult;
        }
        Result startResult = startMatch(challenger, null);
        return startResult;
    }

    void applyGuiOptions(Player player, ChessGuiController.PlayerOptions options) {
        setupRuntime.setSetting("visualize_movement_check", options.showMovementHints());
        setupRuntime.setSetting("allow_undo", options.allowUndo());
        setupRuntime.setFigureStyle(options.figureStyle() == ChessSettings.FigureStyle.FLAT ? "flat" : "default");
        setupRuntime.setTimer(options.timerConfig());
    }

    public Result printLog(org.bukkit.command.CommandSender sender, String timestamp) {
        if (timestamp != null && timestamp.equals("*")) {
            int printed = 0;
            for (String storedTimestamp : databaseService.getMatchLogTimestamps()) {
                ChessDatabaseService.RecentMatchLog storedLog = databaseService.getMatchLog(storedTimestamp);
                if (storedLog != null) {
                    printLog(sender, storedLog);
                    printed++;
                }
            }
            return printed == 0 ? Result.fail("No chess match logs are stored.")
                    : Result.ok("Printed " + printed + " chess match log" + (printed == 1 ? "" : "s") + ".");
        }
        ChessDatabaseService.RecentMatchLog log = timestamp == null || timestamp.isBlank()
                ? databaseService.getMostRecentMatchLog()
                : databaseService.getMatchLog(timestamp);
        if (log == null) {
            return Result.fail("No chess match log matched.");
        }
        printLog(sender, log);
        return Result.ok("Printed chess match log.");
    }

    private void printLog(org.bukkit.command.CommandSender sender, ChessDatabaseService.RecentMatchLog log) {
        sender.sendMessage(Component.text(log.header(), NamedTextColor.GOLD));
        for (String setting : log.settings()) {
            sender.sendMessage(Component.text(setting, NamedTextColor.YELLOW));
        }
        for (String event : log.events()) {
            sender.sendMessage(Component.text(event, NamedTextColor.WHITE));
        }
        if (log.result() != null && !log.result().isBlank()) {
            sender.sendMessage(Component.text(log.result(), NamedTextColor.GREEN));
        }
    }

    public Result deleteLog(String timestamp) {
        if (timestamp == null || timestamp.isBlank()) {
            return Result.fail("Usage: /chess log delete <timestamp|*>");
        }
        int deleted = databaseService.deleteMatchLogs(timestamp);
        return deleted == 0 ? Result.fail("No chess match log matched " + timestamp + ".")
                : Result.ok("Deleted " + deleted + " chess match log" + (deleted == 1 ? "" : "s") + ".");
    }

    public Result searchLogs(org.bukkit.command.CommandSender sender, List<String> playerNames) {
        if (playerNames == null || playerNames.isEmpty()) {
            return Result.fail("Usage: /chess log search <player> [player...]");
        }
        List<String> timestamps = databaseService.searchMatchLogsByPlayers(playerNames);
        for (String timestamp : timestamps) {
            sender.sendMessage(Component.text(timestamp, NamedTextColor.WHITE));
        }
        return Result.ok("Found " + timestamps.size() + " chess match log" + (timestamps.size() == 1 ? "" : "s") + ".");
    }

    public Result cancelMatch(String timestamp) {
        return cancelMatch(null, timestamp);
    }

    public Result cancelMatch(org.bukkit.command.CommandSender sender, String timestamp) {
        if (timestamp == null || timestamp.isBlank()) {
            ChessMatchRuntime targeted = activeMatchByTarget(sender, null);
            if (targeted == null) {
                return Result.fail("No active chess match matched.");
            }
            timestamp = targeted.matchCommandName();
        }
        int active = 0;
        if (timestamp.equals("*")) {
            for (ChessMatchRuntime runtime : new ArrayList<>(activeMatches.values())) {
                runtime.cancel();
                active++;
            }
            activeMatches.clear();
        } else {
            ChessMatchRuntime runtime = activeMatchByIdentifier(timestamp);
            if (runtime != null) {
                runtime.cancel();
                purgeInactiveMatches();
                active = 1;
            }
        }
        reapplyActivePlayerStates();
        int stored = databaseService.cancelUnfinishedMatches(timestamp, java.time.format.DateTimeFormatter
                .ofPattern("yy.dd.MM-HH.mm.ss", Locale.ROOT)
                .format(java.time.LocalDateTime.now()));
        if (active == 0 && stored == 0) {
            return Result.fail("No active or unfinished chess match matched " + timestamp + ".");
        }
        return Result.ok("Cancelled " + active + " active match" + (active == 1 ? "" : "es")
                + " and " + stored + " stored log entr" + (stored == 1 ? "y" : "ies") + ".");
    }

    public Result resign(Player player) {
        ChessMatchRuntime runtime = activeMatchByTarget(player, null);
        return runtime == null ? Result.fail("No chess match is active for you.") : runtime.resign(player);
    }

    public Result voteDraw(Player player) {
        ChessMatchRuntime runtime = activeMatchByTarget(player, null);
        return runtime == null ? Result.fail("No chess match is active for you.") : runtime.voteDraw(player);
    }

    public Result undo(Player player, boolean operator) {
        ChessMatchRuntime runtime = activeMatchByTarget(player, null);
        return runtime == null ? Result.fail("No chess match is active for you.") : runtime.undo(player, operator);
    }

    public Result redo(Player player, boolean operator) {
        ChessMatchRuntime runtime = activeMatchByTarget(player, null);
        return runtime == null ? Result.fail("No chess match is active for you.") : runtime.redo(player, operator);
    }

    public Result backward(Player player) {
        ChessMatchRuntime runtime = activeMatchByTarget(player, null);      //backward and forward commands should be usable by players in that match any time even after a win/draw (that match does not need to be active)
        return runtime == null ? Result.fail("No chess match is active for you.") : runtime.backward(player);
    }

    public Result forward(Player player) {
        ChessMatchRuntime runtime = activeMatchByTarget(player, null);
        return runtime == null ? Result.fail("No chess match is active for you.") : runtime.forward(player);
    }

    public Result checkmate(Player player) {
        ChessMatchRuntime runtime = activeMatchByTarget(player, null);
        return runtime == null ? Result.fail("No chess match is active for you.") : runtime.checkmate(player);
    }

    public boolean handleEntityInteraction(Player player, Entity entity) {
        ChessMatchRuntime runtime = activeMatchForEntity(entity);
        return runtime != null && runtime.handleEntityInteraction(player, entity);
    }

    public boolean handleAirRightClick(Player player) {
        ChessMatchRuntime runtime = activeMatchForPlayer(player);
        return runtime != null && runtime.handleAirRightClick(player);
    }

    public boolean hasPendingPromotion(Player player) {
        for (ChessMatchRuntime runtime : chatMatches) {
            if (runtime.hasPendingPromotion(player)) {
                return true;
            }
        }
        return false;
    }

    public boolean handlePromotionChat(Player player, String message) {
        ChessMatchRuntime runtime = activeMatchForPlayer(player);
        return runtime != null && runtime.handlePromotionChat(player, message);
    }

    public void handleJoin(Player player) {
        for (ChessMatchRuntime runtime : activeMatches.values()) {
            runtime.handleJoin(player);
        }
    }

    public void handleQuit(Player player) {
        for (ChessMatchRuntime runtime : activeMatches.values()) {
            runtime.handleQuit(player);
        }
    }

    public void handleWorldChange(Player player) {
        for (ChessMatchRuntime runtime : activeMatches.values()) {
            runtime.handleWorldChange(player);
        }
    }

    public boolean isPromotionInventory(org.bukkit.inventory.Inventory inventory) {
        return activeMatchForPromotionInventory(inventory) != null;
    }

    public boolean handlePromotionInventoryClick(Player player, org.bukkit.inventory.Inventory inventory, int slot) {
        ChessMatchRuntime runtime = activeMatchForPromotionInventory(inventory);
        return runtime != null && runtime.handlePromotionInventoryClick(player, inventory, slot);
    }

    public boolean handlePromotionInventoryClose(Player player, org.bukkit.inventory.Inventory inventory) {
        ChessMatchRuntime runtime = activeMatchForPromotionInventory(inventory);
        return runtime != null && runtime.handlePromotionInventoryClose(player, inventory);
    }

    private ChessMatchRuntime activeMatchForEntity(Entity entity) {
        purgeInactiveMatches();
        if (entity == null) {
            return null;
        }
        String timestamp = entity.getPersistentDataContainer().get(timestampKey, PersistentDataType.STRING);
        for (ChessMatchRuntime runtime : activeMatches.values()) {
            if (runtime.hasEntityTimestamp(timestamp)) {
                return runtime;
            }
        }
        return null;
    }

    private ChessMatchRuntime activeMatchForPlayer(Player player) {
        purgeInactiveMatches();
        if (player == null) {
            return null;
        }
        UUID playerId = player.getUniqueId();
        ChessMatchRuntime nearestForPlayer = null;
        double nearestDistance = Double.MAX_VALUE;
        for (ChessMatchRuntime runtime : activeMatches.values()) {
            if (runtime.hasPlayer(playerId)) {
                double distance = runtime.distanceSquaredToBoard(player);
                if (distance < nearestDistance) {
                    nearestDistance = distance;
                    nearestForPlayer = runtime;
                }
            }
        }
        return nearestForPlayer == null ? mostRecentActiveMatch() : nearestForPlayer;
    }

    private ChessMatchRuntime activeMatchForPromotionInventory(org.bukkit.inventory.Inventory inventory) {
        purgeInactiveMatches();
        if (inventory == null) {
            return null;
        }
        for (ChessMatchRuntime runtime : activeMatches.values()) {
            if (runtime.ownsPromotionInventory(inventory)) {
                return runtime;
            }
        }
        return null;
    }

    private ChessMatchRuntime activeMatchByBoard(String boardTimestamp) {
        purgeInactiveMatches();
        for (ChessMatchRuntime runtime : activeMatches.values()) {
            if (runtime.hasEntityTimestamp(boardTimestamp)) {
                return runtime;
            }
        }
        return null;
    }

    private ChessMatchRuntime activeMatchByIdentifier(String identifier) {
        purgeInactiveMatches();
        if (identifier == null || identifier.isBlank()) {
            return null;
        }
        ChessMatchRuntime runtime = activeMatches.get(identifier);
        if (runtime != null) {
            return runtime;
        }
        if (identifier.endsWith("ma")) {
            runtime = activeMatches.get(identifier.substring(0, identifier.length() - 2) + "ma");
            if (runtime != null) {
                return runtime;
            }
            return activeMatchByBoard(identifier.substring(0, identifier.length() - 2));
        }
        return activeMatchByBoard(identifier);
    }

    private ChessMatchRuntime activeMatchByTarget(org.bukkit.command.CommandSender sender, String target) {
        target = normalizeWildcardTarget(target);
        ChessMatchRuntime runtime = activeMatchByIdentifier(target);
        if (runtime != null || target != null && !target.isBlank()) {
            return runtime;
        }
        if (sender instanceof Player player) {
            return activeMatchForPlayer(player);
        }
        String boardName = resolveBoardName(sender, null);
        return boardName == null ? mostRecentActiveMatch() : activeMatchByBoard(boardName);
    }

    private String normalizeWildcardTarget(String target) {
        return target != null && target.equals("*") ? null : target;
    }

    private ChessMatchRuntime mostRecentActiveMatch() {
        purgeInactiveMatches();
        ChessMatchRuntime last = null;
        for (ChessMatchRuntime runtime : activeMatches.values()) {
            last = runtime;
        }
        return last;
    }

    private String resolveBoardTimestamp(String boardTimestamp) {
        if (boardTimestamp == null || boardTimestamp.isBlank()) {
            ChessDatabaseService.BoardRef board = databaseService.getMostRecentBoard();
            return board == null ? null : board.timestamp();
        }
        ChessDatabaseService.BoardRef board = databaseService.getBoard(boardTimestamp);
        return board == null ? null : board.timestamp();
    }

    private String resolveBoardName(org.bukkit.command.CommandSender sender, String boardName) {
        if (boardName != null && !boardName.isBlank()) {
            return databaseService.getBoard(boardName) == null ? null : boardName;
        }
        if (sender instanceof Player player && sender.isOp()) {
            ChessDatabaseService.BoardRef nearest = nearestBoard(player);
            if (nearest != null) {
                return nearest.timestamp();
            }
        }
        ChessDatabaseService.BoardRef board = databaseService.getMostRecentBoard();
        return board == null ? null : board.timestamp();
    }

    private ChessDatabaseService.BoardRef nearestBoard(Player player) {
        ChessDatabaseService.BoardRef nearest = null;
        double best = Double.MAX_VALUE;
        for (ChessDatabaseService.BoardRef board : databaseService.getBoards()) {
            if (player.getWorld() == null || !player.getWorld().getName().equals(board.worldName())) {
                continue;
            }
            double dx = player.getLocation().getX() - (board.originX() + 8.0);
            double dy = player.getLocation().getY() - board.originY();
            double dz = player.getLocation().getZ() - (board.originZ() - 7.0);
            double distance = dx * dx + dy * dy + dz * dz;
            if (distance < best) {
                best = distance;
                nearest = board;
            }
        }
        return nearest;
    }

    public boolean isOpponent(Player player) {
        if (player == null) {
            return false;
        }
        UUID playerId = player.getUniqueId();
        for (ChessMatchRuntime runtime : activeMatches.values()) {
            if (runtime.hasPlayer(playerId)) {
                return true;
            }
        }
        return false;
    }

    private void purgeInactiveMatches() {
        if (activeMatches.entrySet().removeIf(entry -> !entry.getValue().isMatchActive())) {
            chatMatches = List.copyOf(activeMatches.values());
        }
    }

    private void reapplyActivePlayerStates() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            for (ChessMatchRuntime runtime : activeMatches.values()) {
                runtime.handleJoin(player);
            }
        }
    }

    private void copyPendingSetupTo(ChessMatchRuntime runtime) {
        // Pending setup still lives in the runtime implementation. This is intentionally narrow;
        // commands continue to use /chess match white|black and /chess match settings before start.
        runtime.importSetupFrom(setupRuntime);
    }

    public record Result(boolean success, String message) {
        public static Result ok(String message) {
            return new Result(true, message);
        }

        public static Result fail(String message) {
            return new Result(false, message);
        }
    }

    public record ChessTimerConfig(boolean enabled, long initialMillis, long checkBonusMillis, long moveBonusMillis) {
        public static ChessTimerConfig off() {
            return new ChessTimerConfig(false, 0L, 0L, 0L);
        }
    }
}
