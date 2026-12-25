package krispasi.omGames.bedwars.game;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.model.Arena;
import krispasi.omGames.bedwars.model.BedLocation;
import krispasi.omGames.bedwars.model.BedState;
import krispasi.omGames.bedwars.model.BlockPoint;
import krispasi.omGames.bedwars.model.TeamColor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Bed;
import org.bukkit.entity.Player;

/**
 * The beds of all teams.
 */
public final class MatchBeds {
    private final GameSession session;
    private final BedwarsManager bedwarsManager;
    private final Arena arena;
    private final Map<UUID, TeamColor> assignments;
    private final Map<TeamColor, BedState> bedStates = new EnumMap<>(TeamColor.class);
    private final Map<TeamColor, BedLocation> activeBedLocations = new EnumMap<>(TeamColor.class);
    private final Map<BlockPoint, TeamColor> bedBlocks = new HashMap<>();

    MatchBeds(GameSession session) {
        this.session = session;
        this.bedwarsManager = session.bedwarsManager;
        this.arena = session.arena;
        this.assignments = session.assignments;
    }

    void reset() {
        bedStates.clear();
        activeBedLocations.clear();
        bedBlocks.clear();
    }

    public boolean reviveBed(TeamColor team) {
        if (team == null) {
            return false;
        }
        BedLocation location = arena.getBeds().get(team);
        World world = arena.getWorld();
        if (location == null || world == null) {
            return false;
        }
        boolean addedToMatch = session.teamsInMatch.add(team);
        if (!addedToMatch && getBedState(team) == BedState.ALIVE) {
            return false;
        }
        BedLocation previous = clearTrackedBed(team);
        if (previous != null && !previous.equals(location)) {
            removeBedBlocks(previous);
        }
        setBedAlive(team, location);
        restoreBed(world, team, location);
        session.respawns().eliminatedTeams.remove(team);
        session.respawns().eliminationOrder.remove(team);
        session.bases().initializeBaseCenters();
        session.upgrades().syncForgeTiers();
        session.sidebar().updateSidebars();
        return true;
    }

    public boolean placeTeamBed(Player player, BedLocation location) {
        if (player == null || location == null || !session.isRunning() || !session.isParticipant(player.getUniqueId())) {
            return false;
        }
        TeamColor team = session.getTeam(player.getUniqueId());
        if (team == null) {
            return false;
        }
        if (session.phases().suddenDeathActive) {
            player.sendMessage(Component.text("This bed is disabled after sudden death.", NamedTextColor.RED));
            return false;
        }
        if (getBedState(team) == BedState.ALIVE) {
            player.sendMessage(Component.text("Your team already has a bed.", NamedTextColor.RED));
            return false;
        }
        if (!session.world().isInsideMap(location.head()) || !session.world().isInsideMap(location.foot())) {
            player.sendMessage(Component.text("You cannot place your bed outside the map.", NamedTextColor.RED));
            return false;
        }
        if (session.world().isPlacementBlocked(location.head()) || session.world().isPlacementBlocked(location.foot())) {
            player.sendMessage(Component.text("You cannot place your bed here.", NamedTextColor.RED));
            return false;
        }
        session.teamsInMatch.add(team);
        BedLocation previous = clearTrackedBed(team);
        if (previous != null && !previous.equals(location)) {
            removeBedBlocks(previous);
        }
        setBedAlive(team, location);
        session.respawns().eliminatedTeams.remove(team);
        session.respawns().eliminationOrder.remove(team);
        session.respawns().reviveEliminatedTeammates(team);
        session.bases().initializeBaseCenters();
        session.upgrades().syncForgeTiers();
        session.sidebar().updateSidebars();
        session.broadcast(Component.text("The ", NamedTextColor.GREEN)
                .append(team.displayComponent())
                .append(Component.text(" team rebuilt their bed. Respawns are back online.", NamedTextColor.GREEN)));
        session.playSoundToParticipants(Sound.BLOCK_RESPAWN_ANCHOR_SET_SPAWN, 1.0f, 1.2f);
        return true;
    }

    public BedState getBedState(TeamColor team) {
        return bedStates.getOrDefault(team, BedState.DESTROYED);
    }

    public BedLocation getActiveBedLocation(TeamColor team) {
        return activeBedLocations.get(team);
    }

    public TeamColor getBedOwner(BlockPoint point) {
        return bedBlocks.get(point);
    }

    public void handleBedDestroyed(TeamColor team, Player breaker) {
        if (team == null || getBedState(team) == BedState.DESTROYED) {
            return;
        }
        if (session.statsEnabled && breaker != null && session.isParticipant(breaker.getUniqueId())) {
            bedwarsManager.getStatsService().addBedBroken(breaker.getUniqueId());
        }
        if (breaker != null) {
            session.partyExp().queuePartyExp(breaker.getUniqueId(), MatchPartyExp.PARTY_EXP_BED_BREAK);
        }
        session.respawns().grantPendingRespawnGrace(team);
        destroyBed(team);
        session.connections().removeDisconnectedParticipantsWithoutRespawnGrace(team);
        session.broadcast(Component.text("The ", NamedTextColor.RED)
                .append(team.displayComponent())
                .append(Component.text(" bed was destroyed!", NamedTextColor.RED)));
        session.playSoundToParticipants(Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 1.0f);

        Title title = Title.title(
                Component.text("Your Bed was destroyed!", NamedTextColor.RED),
                Component.text("You will no longer respawn.", NamedTextColor.GRAY),
                GameSession.ALERT_TITLE_TIMES
        );
        for (UUID playerId : assignments.keySet()) {
            if (team.equals(assignments.get(playerId))) {
                Player player = Bukkit.getPlayer(playerId);
                if (player != null) {
                    player.showTitle(title);
                }
            }
        }
        session.respawns().checkTeamEliminated(team);
    }

    void initializeBeds() {
        bedStates.clear();
        activeBedLocations.clear();
        bedBlocks.clear();
        for (Map.Entry<TeamColor, BedLocation> entry : arena.getBeds().entrySet()) {
            if (!session.teamsInMatch.contains(entry.getKey())) {
                continue;
            }
            setBedAlive(entry.getKey(), entry.getValue());
        }
    }

    void destroyBed(TeamColor team) {
        bedStates.put(team, BedState.DESTROYED);
        session.upgrades().removeHealPoolEffects(team);
        BedLocation location = clearTrackedBed(team);
        if (location == null) {
            return;
        }
        removeBedBlocks(location);
    }

    private void setBedAlive(TeamColor team, BedLocation location) {
        if (team == null || location == null) {
            return;
        }
        bedStates.put(team, BedState.ALIVE);
        activeBedLocations.put(team, location);
        bedBlocks.put(location.head(), team);
        bedBlocks.put(location.foot(), team);
    }

    private BedLocation clearTrackedBed(TeamColor team) {
        if (team == null) {
            return null;
        }
        BedLocation location = activeBedLocations.remove(team);
        if (location == null) {
            return null;
        }
        bedBlocks.remove(location.head());
        bedBlocks.remove(location.foot());
        return location;
    }

    private void removeBedBlocks(BedLocation location) {
        World world = arena.getWorld();
        if (world == null) {
            return;
        }
        Block headBlock = world.getBlockAt(location.head().x(), location.head().y(), location.head().z());
        Block footBlock = world.getBlockAt(location.foot().x(), location.foot().y(), location.foot().z());
        session.world().rememberOriginalBlock(headBlock);
        session.world().rememberOriginalBlock(footBlock);
        headBlock.setType(Material.AIR, false);
        footBlock.setType(Material.AIR, false);
    }

    void restoreBeds() {
        World world = arena.getWorld();
        if (world == null) {
            return;
        }
        for (Map.Entry<TeamColor, BedLocation> entry : arena.getBeds().entrySet()) {
            restoreBed(world, entry.getKey(), entry.getValue());
        }
    }

    void removeActivePlacedBeds() {
        for (Map.Entry<TeamColor, BedLocation> entry : activeBedLocations.entrySet()) {
            BedLocation activeLocation = entry.getValue();
            if (activeLocation == null) {
                continue;
            }
            BedLocation originalLocation = arena.getBeds().get(entry.getKey());
            if (!activeLocation.equals(originalLocation)) {
                removeBedBlocks(activeLocation);
            }
        }
    }

    void applyBedLayout() {
        World world = arena.getWorld();
        if (world == null) {
            return;
        }
        for (Map.Entry<TeamColor, BedLocation> entry : arena.getBeds().entrySet()) {
            if (session.teamsInMatch.contains(entry.getKey())) {
                restoreBed(world, entry.getKey(), entry.getValue());
            } else {
                removeBedBlocks(entry.getValue());
            }
        }
    }

    private void restoreBed(World world, TeamColor team, BedLocation bed) {
        BlockPoint head = bed.head();
        BlockPoint foot = bed.foot();
        int dx = head.x() - foot.x();
        int dz = head.z() - foot.z();
        org.bukkit.block.BlockFace facing = switch (dx + "," + dz) {
            case "1,0" -> org.bukkit.block.BlockFace.EAST;
            case "-1,0" -> org.bukkit.block.BlockFace.WEST;
            case "0,1" -> org.bukkit.block.BlockFace.SOUTH;
            case "0,-1" -> org.bukkit.block.BlockFace.NORTH;
            default -> org.bukkit.block.BlockFace.NORTH;
        };

        Block headBlock = world.getBlockAt(head.x(), head.y(), head.z());
        session.world().rememberOriginalBlock(headBlock);
        headBlock.setType(team.bed(), false);
        Bed headData = (Bed) team.bed().createBlockData();
        headData.setPart(Bed.Part.HEAD);
        headData.setFacing(facing);
        headBlock.setBlockData(headData, false);

        Block footBlock = world.getBlockAt(foot.x(), foot.y(), foot.z());
        session.world().rememberOriginalBlock(footBlock);
        footBlock.setType(team.bed(), false);
        Bed footData = (Bed) team.bed().createBlockData();
        footData.setPart(Bed.Part.FOOT);
        footData.setFacing(facing);
        footBlock.setBlockData(footData, false);
    }
}
