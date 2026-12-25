package krispasi.omGames.bank;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import krispasi.omGames.shared.menu.Menu;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;

public final class BankTerminalsMenu extends Menu {
    private static final int SIZE = 54;
    private static final int BACK_SLOT = 45;
    private static final int CREATE_TERMINAL_SLOT = 10;
    private static final int TERMINAL_START_SLOT = 18;

    private final BankManager manager;
    private final String accountId;
    private final Map<Integer, String> terminalSlots = new HashMap<>();

    public BankTerminalsMenu(BankManager manager, String accountId) {
        super(SIZE, Component.text("Bank Terminals", NamedTextColor.GOLD));
        this.manager = manager;
        this.accountId = accountId;
        refresh();
    }

    @Override
    protected void onClick(Player player, int slot, InventoryClickEvent event) {
        if (slot == BACK_SLOT) {
            manager.openAccountMenu(player, accountId);
            return;
        }
        if (slot == CREATE_TERMINAL_SLOT) {
            send(player, manager.createTerminal(player, accountId));
            refresh();
            return;
        }
        String terminalId = terminalSlots.get(slot);
        if (terminalId != null) {
            manager.openTerminalAdminMenu(player, terminalId);
        }
    }

    private void refresh() {
        inventory.clear();
        terminalSlots.clear();
        inventory.setItem(CREATE_TERMINAL_SLOT, item(
                Material.COPPER_BLOCK,
                Component.text("+ Terminal", NamedTextColor.GREEN),
                List.of(Component.text("Creates terminal ownership data.", NamedTextColor.GRAY))
        ));
        int slot = TERMINAL_START_SLOT;
        for (BankTerminal terminal : manager.listTerminals(accountId)) {
            if (slot >= SIZE) {
                break;
            }
            inventory.setItem(slot, item(
                    Material.COMPARATOR,
                    Component.text(terminal.name(), NamedTextColor.AQUA),
                    List.of(
                            Component.text("Owner: " + terminal.ownerName(), NamedTextColor.GRAY),
                            Component.text("Items: " + manager.listTerminalItems(terminal.terminalId()).size(), NamedTextColor.GRAY),
                            Component.text("Click to open owner menu.", NamedTextColor.DARK_GRAY)
                    )
            ));
            terminalSlots.put(slot, terminal.terminalId());
            slot++;
        }
        inventory.setItem(BACK_SLOT, item(
                Material.ARROW,
                Component.text("Back", NamedTextColor.YELLOW),
                List.of(Component.text("Return to account.", NamedTextColor.GRAY))
        ));
    }

    private void send(Player player, BankManager.Result result) {
        player.sendMessage(Component.text(result.message(), result.success() ? NamedTextColor.GREEN : NamedTextColor.RED));
    }
}
