package krispasi.omGames.bedwars.gui;

import java.util.Arrays;
import krispasi.omGames.shared.menu.Menu;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

public class TimeCapsuleViewMenu extends Menu {
    private static final int INVENTORY_SIZE = 27;
    private static final Component TITLE = Component.text("Time Capsule View", NamedTextColor.GOLD);


    public TimeCapsuleViewMenu(ItemStack[] contents) {
        super(INVENTORY_SIZE, TITLE);
        if (contents != null) {
            inventory.setContents(Arrays.copyOf(contents, INVENTORY_SIZE));
        }
    }

    @Override
    protected void onClick(Player player, int slot, InventoryClickEvent event) {
    }
}
