package krispasi.omGames.bank;

import java.util.UUID;

public record BankCartLine(UUID playerId, String terminalId, String itemId, String displayName, long price, int amount) {
    public long lineTotal() {
        // Saturates instead of overflowing, so a huge price cannot turn into a negative total.
        return price > 0L && amount > Long.MAX_VALUE / price ? Long.MAX_VALUE : price * amount;
    }
}
