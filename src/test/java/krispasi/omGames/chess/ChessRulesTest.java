package krispasi.omGames.chess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import krispasi.omGames.DatabaseTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ChessRulesTest extends DatabaseTest {
    private static final List<ChessPieceType> PROMOTIONS =
            List.of(ChessPieceType.QUEEN, ChessPieceType.ROOK, ChessPieceType.BISHOP, ChessPieceType.HORSE);

    private ChessMatchRuntime match;

    @BeforeEach
    void setUp() {
        ChessDatabaseService chessDatabase = new ChessDatabaseService(plugin, database);
        chessDatabase.load();
        match = new ChessMatchRuntime(plugin, chessDatabase);
    }

    /**
     * Plays every possible line and counts the resulting positions. The right numbers are well known
     * (search for "chess perft results"), and any mistake in the rules changes them.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - | 3 | 8902",
            "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - | 2 | 2039",
            "8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - | 3 | 2812",
            "r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - | 2 | 264",
            "rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - | 2 | 1486",
            "r4rk1/1pp1qppp/p1np1n2/2b1p1B1/2B1P1b1/P1NP1N2/1PP1QPPP/R4RK1 w - - | 2 | 2079",
    })
    void numberOfPossiblePositionsIsRight(String position, int depth, long expected) {
        ChessSide side = setPosition(position);
        assertEquals(expected, countPositions(side, depth));
    }

    @Test
    void checkmateIsDetected() {
        ChessSide side = setPosition("rnb1kbnr/pppp1ppp/8/4p3/6Pq/5P2/PPPPP2P/RNBQKBNR w KQkq -");
        assertTrue(ChessRules.isKingInCheck(match, side));
        assertFalse(ChessRules.hasAnyLegalMove(match, side));
    }

    @Test
    void stalemateIsNotCheckmate() {
        ChessSide side = setPosition("7k/5Q2/6K1/8/8/8/8/8 b - -");
        assertFalse(ChessRules.isKingInCheck(match, side));
        assertFalse(ChessRules.hasAnyLegalMove(match, side));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "4k3/8/8/8/8/8/8/4K3 w - - | true",
            "4k3/8/8/8/8/8/8/4KN2 w - - | true",
            "4k3/8/8/8/8/8/8/4KB2 w - - | true",
            // Both bishops on the same color.
            "2b1k3/8/8/8/8/8/8/4KB2 w - - | true",
            // Bishops on different colors can still mate with help.
            "4kb2/8/8/8/8/8/8/4KB2 w - - | false",
            "4k3/8/8/8/8/8/8/3NKN2 w - - | false",
            "4k3/7p/8/8/8/8/8/4K3 w - - | false",
            "4k3/8/8/8/8/8/8/4K2R w - - | false",
    })
    void drawByMissingPieces(String position, boolean draw) {
        setPosition(position);
        assertEquals(draw, ChessRules.isDeadPosition(match));
    }

    private long countPositions(ChessSide side, int depth) {
        if (depth == 0) {
            return 1;
        }
        long count = 0;
        ChessBoardSnapshot before = ChessBoardSnapshot.capture(match);
        for (ChessPiece piece : List.copyOf(match.getActivePieces())) {
            if (piece.side() != side) {
                continue;
            }
            for (ChessSquare target : ChessRules.getCandidateMoves(match, match.getPieceById(piece.pieceId()), true)) {
                ChessPiece moving = match.getPieceById(piece.pieceId());
                if (match.executeMove(moving, target, false).promotionRequired()) {
                    for (ChessPieceType type : PROMOTIONS) {
                        moving.setType(type);
                        count += countPositions(side.opposite(), depth - 1);
                        moving = match.getPieceById(piece.pieceId());
                    }
                } else {
                    count += countPositions(side.opposite(), depth - 1);
                }
                match.restoreSnapshot(before, false);
            }
        }
        return count;
    }

    /**
     * Sets up a position in the usual FEN notation, without the move counters.
     */
    private ChessSide setPosition(String fen) {
        String[] parts = fen.split(" ");
        Map<UUID, ChessBoardSnapshot.PieceState> pieces = new LinkedHashMap<>();
        int rank = 7;
        for (String row : parts[0].split("/")) {
            int file = 0;
            for (char symbol : row.toCharArray()) {
                if (Character.isDigit(symbol)) {
                    file += symbol - '0';
                    continue;
                }
                ChessPieceType type = switch (Character.toLowerCase(symbol)) {
                    case 'k' -> ChessPieceType.KING;
                    case 'q' -> ChessPieceType.QUEEN;
                    case 'b' -> ChessPieceType.BISHOP;
                    case 'n' -> ChessPieceType.HORSE;
                    case 'r' -> ChessPieceType.ROOK;
                    default -> ChessPieceType.PAWN;
                };
                ChessSide side = Character.isUpperCase(symbol) ? ChessSide.WHITE : ChessSide.BLACK;
                boolean moved = type == ChessPieceType.PAWN && rank != (side == ChessSide.WHITE ? 1 : 6)
                        || type == ChessPieceType.KING && file != 4;
                pieces.put(UUID.randomUUID(), new ChessBoardSnapshot.PieceState(side, type,
                        new ChessSquare(file++, rank), null, null, moved, false, false, false, -1));
            }
            rank--;
        }
        ChessSide turn = parts[1].equals("w") ? ChessSide.WHITE : ChessSide.BLACK;
        String castling = parts[2];
        match.restoreSnapshot(new ChessBoardSnapshot(pieces, turn, null, null, null,
                !castling.matches(".*[KQ].*"), !castling.matches(".*[kq].*"), !castling.contains("K"), !castling.contains("Q"),
                !castling.contains("k"), !castling.contains("q")), false);
        return turn;
    }
}
