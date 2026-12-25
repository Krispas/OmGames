package krispasi.omGames.chess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import krispasi.omGames.DatabaseTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/**
 * Plays real matches on a board in the lobby.
 */
class ChessMatchTest extends DatabaseTest {
    private ChessDatabaseService chessDatabase;
    private ChessMatchRuntime match;
    private PlayerMock white;
    private PlayerMock black;

    @BeforeEach
    void setUp() {
        server.addSimpleWorld("bedwars_lobby");
        white = server.addPlayer("White");
        black = server.addPlayer("Black");
        chessDatabase = new ChessDatabaseService(plugin, database);
        chessDatabase.load();
        match = new ChessMatchRuntime(plugin, chessDatabase);
        ok(match.buildBoard(white, 0, 10, 0));
        ok(match.setTeam(ChessSide.WHITE, List.of(white)));
        ok(match.setTeam(ChessSide.BLACK, List.of(black)));
        ok(match.setSetting("allow_undo", true));
        ok(match.startMatch());
    }

    @Test
    void piecesStartOnTheirSquares() {
        assertEquals(32, match.getActivePieces().size());
        assertEquals("white_king", at("E1").logName());
        assertEquals("white_queen", at("D1").logName());
        assertEquals("black_king", at("E8").logName());
    }

    @Test
    void checkmateEndsTheMatch() {
        play(white, "F2", "F3");
        play(black, "E7", "E5");
        play(white, "G2", "G4");
        play(black, "D8", "H4");
        assertFalse(match.isMatchActive());
        assertTrue(chessDatabase.getMostRecentMatchLog().result().startsWith("black team won by checkmate"));
        assertTrue(chessDatabase.loadActiveMatchStates().isEmpty());
    }

    @Test
    void illegalMovesAndWrongTurnsAreRefused() {
        move(white, "E2", "E5");
        assertEquals("white_pawn", at("E2").logName());
        move(black, "E7", "E5");
        assertEquals("black_pawn", at("E7").logName());
        assertEquals(ChessSide.WHITE, match.getTurn());
    }

    @Test
    void undoGivesTheCapturedPieceBack() {
        play(white, "E2", "E4");
        play(black, "D7", "D5");
        play(white, "E4", "D5");
        assertEquals(31, match.getActivePieces().size());
        ok(match.undo(white, true));
        assertEquals(32, match.getActivePieces().size());
        assertEquals("black_pawn", at("D5").logName());
        assertEquals("white_pawn", at("E4").logName());
        assertEquals(ChessSide.WHITE, match.getTurn());
    }

    @Test
    void matchContinuesAfterRestart() {
        play(white, "E2", "E4");
        play(black, "D7", "D5");
        match.shutdown();
        reopenDatabase();
        chessDatabase = new ChessDatabaseService(plugin, database);
        chessDatabase.load();
        List<ChessDatabaseService.ActiveMatchState> states = chessDatabase.loadActiveMatchStates();
        assertEquals(1, states.size());
        match = new ChessMatchRuntime(plugin, chessDatabase);
        match.restoreActiveMatchState(states.getFirst());
        assertTrue(match.isMatchActive());
        assertNull(at("E2"));
        play(white, "E4", "D5");
        assertEquals(ChessSide.BLACK, match.getTurn());
    }

    @Test
    void savedMatchFromBeforePausingExistedIsUpgraded() throws SQLException {
        chessDatabase.shutdown();
        try (Statement statement = database.connection().createStatement()) {
            statement.execute("ALTER TABLE chess_active_match_state DROP COLUMN paused");
        }
        chessDatabase.load();
        assertFalse(chessDatabase.loadActiveMatchStates().getFirst().paused());
    }

    private ChessPiece at(String square) {
        return match.getPieceAt(ChessSquare.fromNotation(square));
    }

    private void move(PlayerMock player, String from, String to) {
        match.attemptMove(player, at(from), ChessSquare.fromNotation(to));
    }

    private void play(PlayerMock player, String from, String to) {
        ChessPiece piece = at(from);
        move(player, from, to);
        assertEquals(ChessSquare.fromNotation(to), piece.square(), from + " to " + to);
    }

    private static void ok(ChessManager.Result result) {
        assertTrue(result.success(), result.message());
    }
}
