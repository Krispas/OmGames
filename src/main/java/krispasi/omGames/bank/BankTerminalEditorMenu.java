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

public final class BankTerminalEditorMenu extends Menu {
    private static final int SIZE = 54;
    private static final int NEW_ITEM_SLOT = 10;
    private static final int END_EDIT_SLOT = 16;
    private static final int ITEM_START_SLOT = 18;

    private final BankManager manager;
    private final String terminalId;
    private final Map<Integer, String> itemSlots = new HashMap<>();

    public BankTerminalEditorMenu(BankManager manager, String terminalId) {
        super(SIZE, Component.text("Terminal Editor", NamedTextColor.GOLD));
        this.manager = manager;
        this.terminalId = terminalId;
        refresh();
    }

    @Override
    protected void onClick(Player player, int slot, InventoryClickEvent event) {
        if (slot == NEW_ITEM_SLOT) {
            BankManager.Result result = manager.createTerminalItem(player, terminalId);
            player.sendMessage(Component.text(result.message(), result.success() ? NamedTextColor.GREEN : NamedTextColor.RED));
            List<BankTerminalItem> items = manager.listTerminalItems(terminalId);
            if (result.success() && !items.isEmpty()) {
                manager.openTerminalItemEditMenu(player, items.get(items.size() - 1).itemId());
                return;
            }
            refresh();
            return;
        }
        if (slot == END_EDIT_SLOT) {
            BankManager.Result result = manager.stopTerminalEditing(player, terminalId);
            player.sendMessage(Component.text(result.message(), NamedTextColor.YELLOW));
            player.closeInventory();
            return;
        }
        String itemId = itemSlots.get(slot);
        if (itemId != null) {
            manager.openTerminalItemEditMenu(player, itemId);
        }
    }

    private void refresh() {
        inventory.clear();
        itemSlots.clear();
        BankTerminal terminal = manager.getTerminal(terminalId);
        inventory.setItem(NEW_ITEM_SLOT, item(
                Material.EMERALD,
                Component.text("+ Item", NamedTextColor.GREEN),
                List.of(Component.text("Create a new sellable terminal item.", NamedTextColor.GRAY))
        ));
        inventory.setItem(END_EDIT_SLOT, item(
                Material.BARRIER,
                Component.text("End Edit", NamedTextColor.RED),
                List.of(Component.text("Removes your terminal editor item.", NamedTextColor.GRAY))
        ));
        inventory.setItem(13, item(
                Material.COMPARATOR,
                Component.text(terminal == null ? "Unknown Terminal" : terminal.name(), NamedTextColor.GOLD),
                List.of(Component.text("Items: " + manager.listTerminalItems(terminalId).size(), NamedTextColor.GRAY))
        ));

        int slot = ITEM_START_SLOT;
        for (BankTerminalItem item : manager.listTerminalItems(terminalId)) {
            if (slot >= SIZE) {
                break;
            }
            inventory.setItem(slot, item(
                    item.iconMaterial(),
                    Component.text(item.displayName(), NamedTextColor.AQUA),
                    List.of(
                            Component.text("Price: " + item.price(), NamedTextColor.GRAY),
                            Component.text("Click block: " + item.clickLocationText(), NamedTextColor.GRAY),
                            Component.text("Click to edit.", NamedTextColor.DARK_GRAY)
                    )
            ));
            itemSlots.put(slot, item.itemId());
            slot++;
        }
    }
}
