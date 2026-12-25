package krispasi.omGames.bank;

import java.util.List;
import krispasi.omGames.shared.menu.Menu;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;

public final class BankTerminalOwnerMenu extends Menu {
    private static final int SIZE = 27;
    private static final int EDIT_SLOT = 11;
    private static final int BUYER_VIEW_SLOT = 13;
    private static final int SUMMARY_SLOT = 15;
    private static final int DECONSTRUCT_SLOT = 20;

    private final BankManager manager;
    private final String terminalId;
    private final String placementId;

    public BankTerminalOwnerMenu(BankManager manager, String terminalId) {
        this(manager, terminalId, null);
    }

    public BankTerminalOwnerMenu(BankManager manager, String terminalId, String placementId) {
        super(SIZE, Component.text("Terminal Owner", NamedTextColor.GOLD));
        this.manager = manager;
        this.terminalId = terminalId;
        this.placementId = placementId;
        refresh();
    }

    @Override
    protected void onClick(Player player, int slot, InventoryClickEvent event) {
        BankTerminal terminal = manager.getTerminal(terminalId);
        if (slot == BUYER_VIEW_SLOT) {
            manager.openTerminalBuyerMenu(player, terminalId);
            return;
        }
        if (slot == EDIT_SLOT) {
            BankManager.Result result = manager.startTerminalEditing(player, terminalId);
            player.sendMessage(Component.text(result.message(), result.success() ? NamedTextColor.GREEN : NamedTextColor.RED));
            if (result.success()) {
                manager.openTerminalEditorMenu(player, terminalId);
            }
            return;
        }
        if (slot == DECONSTRUCT_SLOT && terminal != null) {
            BankManager.Result result = manager.getPlacementService().deconstruct(player, terminal.terminalId(), placementId);
            player.sendMessage(Component.text(result.message(), result.success() ? NamedTextColor.GREEN : NamedTextColor.RED));
            if (result.success()) {
                refresh();
            } else {
                refresh();
            }
            return;
        }
    }

    private void refresh() {
        inventory.clear();
        BankTerminal terminal = manager.getTerminal(terminalId);
        if (terminal == null) {
            inventory.setItem(SUMMARY_SLOT, item(Material.BARRIER, Component.text("Terminal not found", NamedTextColor.RED), List.of()));
            return;
        }
        inventory.setItem(EDIT_SLOT, item(
                Material.STICK,
                Component.text("Edit Terminal", NamedTextColor.YELLOW),
                List.of(
                        Component.text("Gives you a terminal editor.", NamedTextColor.GRAY),
                        Component.text("Owners, editors, and admins can edit.", NamedTextColor.DARK_GRAY)
                )
        ));
        inventory.setItem(BUYER_VIEW_SLOT, item(
                Material.CHEST,
                Component.text("Buyer View", NamedTextColor.AQUA),
                List.of(Component.text("Open the customer cart/check menu.", NamedTextColor.GRAY))
        ));
        inventory.setItem(SUMMARY_SLOT, item(
                Material.COMPARATOR,
                Component.text(terminal.name(), NamedTextColor.GOLD),
                List.of(
                        Component.text("Owner: " + terminal.ownerName(), NamedTextColor.GRAY),
                        Component.text("Items: " + manager.listTerminalItems(terminalId).size(), NamedTextColor.GRAY)
                )
        ));
        inventory.setItem(DECONSTRUCT_SLOT, item(
                Material.IRON_PICKAXE,
                Component.text("Deconstruct", NamedTextColor.YELLOW),
                List.of(
                        Component.text(placementId == null ? "Removes all placed entities for this terminal." : "Removes this placed terminal entity pair.", NamedTextColor.GRAY),
                        Component.text("Terminal data stays saved and item is returned.", NamedTextColor.DARK_GRAY)
                )
        ));
    }
}
