package krispasi.omGames.bedwars.listener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import krispasi.omGames.MockServerTest;
import krispasi.omGames.OmGames;
import krispasi.omGames.TestWorld;
import krispasi.omGames.bedwars.BedwarsManager;
import krispasi.omGames.bedwars.game.GameSession;
import krispasi.omGames.bedwars.model.BlockPoint;
import krispasi.omGames.bedwars.model.TeamColor;
import org.bukkit.Location;
import org.bukkit.event.HandlerList;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

class TacticalNukeTest extends MockServerTest {
    /**
     * The match ends as soon as Blue is hit, while the nuke still has to check the other players.
     */
    @Test
    void nukeCanEndTheMatch() {
        server.addWorld(new TestWorld("bedwars_lobby"));
        TestWorld world = new TestWorld("bedwars");
        server.addWorld(world);
        OmGames plugin = startOmGames();
        BedwarsManager manager = readField(plugin, "bedwarsManager");
        GameSession session = new GameSession(manager, manager.getArena("Slumber"));
        session.events().setMatchEventRollEnabled(false);
        session.setMaxTeamSize(8);
        List<PlayerMock> winners = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            PlayerMock winner = server.addPlayer("Red" + i);
            winners.add(winner);
            session.assignTeam(winner.getUniqueId(), TeamColor.RED);
        }
        PlayerMock blue = server.addPlayer("Blue");
        session.assignTeam(blue.getUniqueId(), TeamColor.BLUE);
        manager.startSession(winners.getFirst(), session);
        tick(200);
        assertTrue(session.isRunning());
        BlockPoint bed = session.getArena().getBeds().get(TeamColor.BLUE).head();
        winners.getFirst().teleport(new Location(world, bed.x(), bed.y(), bed.z()));
        session.beds().handleBedDestroyed(TeamColor.BLUE, winners.getFirst());

        // Everyone except Blue is out of reach.
        Location center = blue.getLocation();
        winners.forEach(winner -> winner.teleport(center.clone().add(50, 0, 0)));
        BedwarsListener listener = HandlerList.getRegisteredListeners(plugin).stream()
                .map(registered -> registered.getListener())
                .filter(BedwarsListener.class::isInstance).map(BedwarsListener.class::cast)
                .findFirst().orElseThrow();
        listener.detonateTacticalNuke(session, winners.getFirst(), center, 10, Map.of(), Map.of());

        assertFalse(session.isActive());
        for (PlayerMock winner : winners) {
            assertFalse(winner.isDead());
            assertEquals("bedwars_lobby", winner.getWorld().getName());
        }
    }
}
