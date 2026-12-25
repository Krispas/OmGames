package krispasi.omGames.hallsofcarnage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;
import krispasi.omGames.DatabaseTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HallsShameServiceTest extends DatabaseTest {
    private final UUID player = UUID.randomUUID();
    private HallsShameService shame;

    @BeforeEach
    void setUp() {
        shame = new HallsShameService(plugin, database);
        shame.load();
    }

    @Test
    void shameSurvivesRestart() {
        shame.addShame(player, 4);
        shame.addShame(player, 5);
        shame.shutdown();
        reopenDatabase();
        setUp();
        assertEquals(9, shame.getShame(player));
    }

    @Test
    void lowerEndlessFloorDoesNotReplaceTheRecord() {
        shame.recordEndlessFloor("endless", player, 12, 1);
        shame.recordEndlessFloor("endless", player, 7, 2);
        assertEquals(12, shame.getEndlessLeaderboard(10).getFirst().highestFloor());
    }

    @Test
    void hardestCompletedDifficultyIsShown() {
        shame.recordCompletion("story", "hard", player, 5, 1);
        shame.recordCompletion("story", "easy", player, 1, 2);
        assertEquals("hard", shame.bestCompletedDifficulty(player, "story"));
    }
}
