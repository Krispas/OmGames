package krispasi.omGames.shared.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.TreeSet;
import krispasi.omGames.MockServerTest;
import krispasi.omGames.OmGames;
import krispasi.omGames.TestWorld;
import krispasi.omGames.bank.BankAtmDepositMenu;
import krispasi.omGames.bank.BankManager;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

class MenusTest extends MockServerTest {
    private static final int FIRST_DEPOSIT_SLOT = 10;

    private OmGames plugin;
    private BankManager bank;
    private PlayerMock player;

    @BeforeEach
    void setUp() {
        server.addWorld(new TestWorld("bedwars_lobby"));
        plugin = startOmGames();
        bank = readField(plugin, "bankManager");
        player = server.addPlayer("Admin");
        player.setOp(true);
    }

    @Test
    void everyBankMenuOpensAndHandlesClicks() {
        bank.createAccount(player);
        String account = bank.playerAccountId(player.getUniqueId());
        bank.createCard(null, account);
        bank.createTerminal(account);
        String terminal = bank.listTerminals(account).getFirst().terminalId();
        assertTrue(bank.createTerminalItem(player, terminal).success());
        assertTrue(bank.createNonPlayerAccount("Shop").success());
        String shop = bank.listAccounts().stream()
                .filter(other -> !other.accountId().equals(account)).findFirst().orElseThrow().accountId();

        Set<String> found = new TreeSet<>();
        bank.openTerminalItemEditMenu(player, bank.listTerminalItems(terminal).getFirst().itemId());
        found.addAll(clickThroughFrom(openMenu()));
        bank.openAtmWithdrawMenu(player, bank.listCards(account).getFirst().cardId());
        found.addAll(clickThroughFrom(openMenu()));
        bank.openAtmDepositMenu(player, bank.listCards(account).getFirst().cardId());
        found.addAll(clickThroughFrom(openMenu()));
        bank.openAccountMenu(player, shop);
        found.addAll(clickThroughFrom(openMenu()));
        bank.openTerminalOwnerMenu(player, terminal);
        found.addAll(clickThroughFrom(openMenu()));
        bank.openTerminalAdminMenu(player, terminal);
        found.addAll(clickThroughFrom(openMenu()));
        bank.openAdminMenu(player);
        found.addAll(clickThroughFrom(openMenu()));
        assertEquals(18, found.size(), found.toString());
    }

    @Test
    void otherMenusOpenAndHandleClicks() {
        for (String command : List.of("bw config", "omgames gif", "bank fortuna", "bw start")) {
            assertTrue(player.performCommand(command), command);
            assertTrue(openMenu() != null, command);
            clickThroughFrom(openMenu());
        }
    }

    @Test
    void itemsCannotBeMovedInMenus() {
        bank.openAdminMenu(player);
        player.getInventory().setItem(11, new ItemStack(Material.DIAMOND));
        InventoryView view = player.getOpenInventory();
        for (ClickType click : List.of(ClickType.LEFT, ClickType.SHIFT_LEFT, ClickType.DOUBLE_CLICK, ClickType.NUMBER_KEY)) {
            assertTrue(player.simulateInventoryClick(view, click, view.getTopInventory().getSize() + 11).isCancelled());
        }
    }

    @Test
    void depositMenuTakesItemsAndGivesThemBack() {
        openDeposit();
        InventoryView view = player.getOpenInventory();
        assertTrue(!player.simulateInventoryClick(view, ClickType.LEFT, FIRST_DEPOSIT_SLOT).isCancelled());
        assertTrue(!player.simulateInventoryClick(view, ClickType.LEFT, 54 + 11).isCancelled());
        assertTrue(player.simulateInventoryClick(view, ClickType.LEFT, 0).isCancelled());

        // The fake server starts counting at the hotbar here, a real one at the row above it.
        player.getInventory().setItem(11, new ItemStack(Material.DIAMOND, 7));
        assertTrue(player.simulateInventoryClick(view, ClickType.SHIFT_LEFT, 54 + 11).isCancelled());
        assertEquals(7, view.getTopInventory().getItem(FIRST_DEPOSIT_SLOT).getAmount());
        assertNull(player.getInventory().getItem(11));

        player.closeInventory();
        assertTrue(player.getInventory().contains(Material.DIAMOND, 7));
    }

    @Test
    void depositedItemsComeBackOnShutdown() {
        openDeposit();
        player.getOpenInventory().getTopInventory().setItem(FIRST_DEPOSIT_SLOT, new ItemStack(Material.DIAMOND, 7));
        server.getPluginManager().disablePlugin(plugin);
        assertTrue(player.getInventory().contains(Material.DIAMOND, 7));
        assertNull(openMenu());
    }

    private void openDeposit() {
        bank.createAccount(player);
        String account = bank.playerAccountId(player.getUniqueId());
        bank.createCard(null, account);
        player.getInventory().clear();
        bank.openAtmDepositMenu(player, bank.listCards(account).getFirst().cardId());
        assertTrue(openMenu() instanceof BankAtmDepositMenu);
    }

    /** Clicks every slot of the menu and of all menus that open by that. Errors end up in the log and fail the test. */
    private Set<String> clickThroughFrom(Menu first) {
        Set<String> found = new TreeSet<>();
        Queue<Menu> queue = new ArrayDeque<>();
        found.add(first.getClass().getSimpleName());
        queue.add(first);
        while (!queue.isEmpty()) {
            Menu menu = queue.remove();
            for (int slot = 0; slot < menu.getInventory().getSize(); slot++) {
                for (ClickType click : List.of(ClickType.LEFT, ClickType.RIGHT)) {
                    menu.open(player);
                    InventoryClickEvent event = player.simulateInventoryClick(player.getOpenInventory(), click, slot);
                    assertTrue(event.isCancelled() || menu instanceof BankAtmDepositMenu);
                    Menu next = openMenu();
                    if (next != null && found.add(next.getClass().getSimpleName())) {
                        queue.add(next);
                    }
                }
            }
        }
        return found;
    }

    private Menu openMenu() {
        return player.getOpenInventory().getTopInventory().getHolder() instanceof Menu menu ? menu : null;
    }
}
