package krispasi.omGames.bank;

import java.util.List;
import krispasi.omGames.shared.menu.Menu;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;

public final class BankNonPlayerAccountEditorMenu extends Menu {
    private static final int SIZE = 27;
    private static final int CREATE_SLOT = 11;
    private static final int BACK_SLOT = 18;

    private final BankManager manager;

    public BankNonPlayerAccountEditorMenu(BankManager manager) {
        super(SIZE, Component.text("Non-Player Account", NamedTextColor.GOLD));
        this.manager = manager;
        refresh();
    }

    @Override
    protected void onClick(Player player, int slot, InventoryClickEvent event) {
        if (slot == BACK_SLOT) {
            manager.openAdminMenu(player);
            return;
        }
        if (slot == CREATE_SLOT) {
            manager.beginCreateNonPlayerAccountPrompt(player);
        }
    }

    private void refresh() {
        inventory.clear();
        inventory.setItem(CREATE_SLOT, item(
                Material.CHEST,
                Component.text("Name Account", NamedTextColor.GREEN),
                List.of(
                        Component.text("Enter the account name in chat.", NamedTextColor.GRAY),
                        Component.text("Editors are selected after creation.", NamedTextColor.DARK_GRAY)
                )
        ));
        inventory.setItem(BACK_SLOT, item(
                Material.ARROW,
                Component.text("Back", NamedTextColor.YELLOW),
                List.of(Component.text("Return to Bank Admin.", NamedTextColor.GRAY))
        ));
    }
}
