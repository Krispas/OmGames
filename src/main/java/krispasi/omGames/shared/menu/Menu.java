package krispasi.omGames.shared.menu;

import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * An inventory menu. {@link MenuListener} sends the events of an open menu here, so a menu needs no listener.
 *
 * <p>Nothing can be taken out of a menu or put into it unless the menu allows it itself.
 */
public abstract class Menu implements InventoryHolder {
    protected final Inventory inventory;

    protected Menu(int size, Component title) {
        this.inventory = Bukkit.createInventory(this, size, title);
    }

    public void open(Player player) {
        player.openInventory(inventory);
    }

    @Override
    public final Inventory getInventory() {
        return inventory;
    }

    /**
     * A click in the menu, not in the inventory of the player. It is already cancelled.
     *
     * @param slot the clicked slot, negative for a click outside the window
     */
    protected abstract void onClick(Player player, int slot, InventoryClickEvent event);

    /** A click in the inventory of the player while the menu is open. It is already cancelled. */
    protected void onPlayerInventoryClick(Player player, InventoryClickEvent event) {
    }

    /** Dragging items while the menu is open. It is already cancelled. */
    protected void onDrag(InventoryDragEvent event) {
    }

    protected void onClose(Player player) {
    }

    protected static ItemStack item(Material material, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(name);
        meta.lore(lore);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        item.setItemMeta(meta);
        return item;
    }
}
