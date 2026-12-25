package krispasi.omGames.random;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import krispasi.omGames.shared.menu.Menu;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

public final class RandomGifSizeMenu extends Menu {
    private static final int SIZE = 54;
    private static final int BACK_SLOT = 45;
    private static final int START_SLOT = 10;

    private final RandomGifManager manager;
    private final String fileName;
    private final Map<Integer, RandomGifSize> sizeSlots = new HashMap<>();

    RandomGifSizeMenu(RandomGifManager manager, String fileName) {
        super(SIZE, Component.text("GIF Size", NamedTextColor.LIGHT_PURPLE));
        this.manager = manager;
        this.fileName = fileName;
        refresh();
    }

    @Override
    protected void onClick(Player player, int slot, InventoryClickEvent event) {
        if (slot == BACK_SLOT) {
            new RandomGifFileMenu(manager).open(player);
            return;
        }
        RandomGifSize selected = sizeSlots.get(slot);
        if (selected != null) {
            player.closeInventory();
            manager.beginMapIdPrompt(player, fileName, selected);
        }
    }

    private void refresh() {
        inventory.clear();
        sizeSlots.clear();

        int slot = START_SLOT;
        for (RandomGifSize size : RandomGifSize.MENU_SIZES) {
            inventory.setItem(slot, sizeItem(size));
            sizeSlots.put(slot, size);
            slot++;
            if (slot % 9 == 8) {
                slot += 2;
            }
        }

        inventory.setItem(BACK_SLOT, item(
                Material.ARROW,
                Component.text("Back", NamedTextColor.YELLOW),
                List.of(Component.text("Return to GIF files.", NamedTextColor.GRAY))
        ));
    }

    private ItemStack sizeItem(RandomGifSize size) {
        Material material = size.mapCount() == 1 ? Material.WHITE_STAINED_GLASS_PANE : Material.LIGHT_BLUE_STAINED_GLASS_PANE;
        return item(
                material,
                Component.text(size.label(), NamedTextColor.AQUA),
                List.of(
                        Component.text("Maps needed: " + size.mapCount(), NamedTextColor.GRAY),
                        Component.text("Uses consecutive map ids.", NamedTextColor.GRAY),
                        Component.text("Click to choose this size.", NamedTextColor.GREEN)
                )
        );
    }
}
