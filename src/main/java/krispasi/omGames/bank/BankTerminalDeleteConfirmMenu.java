package krispasi.omGames.bank;

import java.util.List;
import krispasi.omGames.shared.menu.Menu;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;

public final class BankTerminalDeleteConfirmMenu extends Menu {
    private static final int SIZE = 27;
    private static final int CONFIRM_SLOT = 11;
    private static final int SUMMARY_SLOT = 13;
    private static final int CANCEL_SLOT = 15;

    private final BankManager manager;
    private final String terminalId;
    private final String accountId;

    public BankTerminalDeleteConfirmMenu(BankManager manager, String terminalId, String accountId) {
        super(SIZE, Component.text("Delete Terminal", NamedTextColor.RED));
        this.manager = manager;
        this.terminalId = terminalId;
        this.accountId = accountId;
        refresh();
    }

    @Override
    protected void onClick(Player player, int slot, InventoryClickEvent event) {
        if (slot == CANCEL_SLOT) {
            manager.openTerminalAdminMenu(player, terminalId);
            return;
        }
        if (slot == CONFIRM_SLOT) {
            BankManager.Result result = manager.deleteTerminal(terminalId);
            player.sendMessage(Component.text(result.message(), result.success() ? NamedTextColor.GREEN : NamedTextColor.RED));
            if (result.success()) {
                manager.openTerminalsMenu(player, accountId);
            } else {
                manager.openTerminalAdminMenu(player, terminalId);
            }
        }
    }

    private void refresh() {
        inventory.clear();
        BankTerminal terminal = manager.getTerminal(terminalId);
        inventory.setItem(CONFIRM_SLOT, item(
                Material.LIME_CONCRETE,
                Component.text("Confirm Delete", NamedTextColor.GREEN),
                List.of(Component.text("This removes terminal data, items, and carts.", NamedTextColor.GRAY))
        ));
        inventory.setItem(SUMMARY_SLOT, item(
                Material.COMPARATOR,
                Component.text(terminal == null ? "Missing Terminal" : terminal.name(), terminal == null ? NamedTextColor.RED : NamedTextColor.GOLD),
                List.of(Component.text("Terminal id: " + shortId(terminalId), NamedTextColor.DARK_GRAY))
        ));
        inventory.setItem(CANCEL_SLOT, item(
                Material.RED_CONCRETE,
                Component.text("Cancel", NamedTextColor.RED),
                List.of(Component.text("Return without deleting.", NamedTextColor.GRAY))
        ));
    }

    private String shortId(String id) {
        return id == null || id.length() <= 10 ? String.valueOf(id) : id.substring(0, 10);
    }
}
