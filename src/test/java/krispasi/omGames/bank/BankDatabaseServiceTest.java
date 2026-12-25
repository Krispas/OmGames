package krispasi.omGames.bank;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import krispasi.omGames.DatabaseTest;
import org.bukkit.Material;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BankDatabaseServiceTest extends DatabaseTest {
    private final UUID player = UUID.randomUUID();
    private BankDatabaseService bank;
    private String account;

    @BeforeEach
    void setUp() {
        bank = new BankDatabaseService(plugin, database);
        bank.load();
        account = bank.createPlayerAccount(player, "Player", 1).accountId();
        assertNotNull(bank.createNonPlayerAccount("shop", "Shop", 1));
        long start = balance(account);
        assertTrue(start >= 100 ? bank.withdraw(account, start - 100) || start == 100 : bank.deposit(account, 100 - start));
        bank.createTerminal("shop", player, "Player", "terminal", "Terminal", 1);
        bank.createTerminalItem("bread", "terminal", "Bread", 10, Material.BREAD, 0);
        bank.addCartItem(player, "bread", 3);
    }

    @Test
    void paymentMovesTheMoneyAndEmptiesTheCart() {
        assertEquals(30, bank.listCart(player, "terminal").getFirst().lineTotal());
        assertTrue(bank.transferAndClearCart(account, "shop", player, "terminal", 30));
        assertEquals(70, balance(account));
        assertEquals(30, balance("shop"));
        assertTrue(bank.listCart(player, "terminal").isEmpty());
    }

    @Test
    void paymentWithoutEnoughMoneyChangesNothing() {
        assertFalse(bank.transferAndClearCart(account, "shop", player, "terminal", 101));
        assertUnchanged();
    }

    @Test
    void paymentToMissingAccountChangesNothing() {
        assertFalse(bank.transferAndClearCart(account, "nobody", player, "terminal", 30));
        assertUnchanged();
    }

    @Test
    void negativeAmountsAreRefused() {
        assertFalse(bank.transferAndClearCart(account, "shop", player, "terminal", -30));
        assertFalse(bank.deposit(account, -5));
        assertFalse(bank.withdraw(account, -5));
        assertUnchanged();
    }

    @Test
    void moneyCannotBeOverdrawn() {
        assertFalse(bank.withdraw(account, 101));
        assertUnchanged();
    }

    @Test
    void balanceSurvivesRestart() {
        assertTrue(bank.deposit(account, 5));
        bank.shutdown();
        reopenDatabase();
        bank = new BankDatabaseService(plugin, database);
        bank.load();
        assertEquals(105, balance(account));
        assertEquals(account, bank.getPlayerAccount(player).accountId());
    }

    @Test
    void hugeCartDoesNotOverflow() {
        BankCartLine line = new BankCartLine(player, "terminal", "item", "Item", Long.MAX_VALUE / 2, 10);
        assertEquals(Long.MAX_VALUE, line.lineTotal());
    }

    private void assertUnchanged() {
        assertEquals(100, balance(account));
        assertEquals(0, balance("shop"));
        assertEquals(1, bank.listCart(player, "terminal").size());
    }

    private long balance(String accountId) {
        return bank.getAccount(accountId).balance();
    }
}
