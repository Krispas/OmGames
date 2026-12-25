package krispasi.omGames.shared.menu;

import java.util.List;
import java.util.logging.Level;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Sends inventory events to the open {@link Menu}.
 *
 * <p>Clicks are handled before the minigame listeners. Those skip cancelled clicks, so they do not see them.
 */
public final class MenuListener implements Listener {
    private final JavaPlugin plugin;

    public MenuListener(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false) instanceof Menu menu)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        run(menu, "click", () -> {
            if (event.getRawSlot() >= menu.getInventory().getSize()) {
                menu.onPlayerInventoryClick(player, event);
            } else {
                menu.onClick(player, event.getRawSlot(), event);
            }
        });
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof Menu menu) {
            event.setCancelled(true);
            run(menu, "drag", () -> menu.onDrag(event));
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder(false) instanceof Menu menu && event.getPlayer() instanceof Player player) {
            run(menu, "close", () -> menu.onClose(player));
        }
    }

    /** Closes every open menu. For the shutdown, when events no longer reach the plugin. */
    public void closeAll() {
        for (Player player : List.copyOf(plugin.getServer().getOnlinePlayers())) {
            if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof Menu menu) {
                run(menu, "close", () -> menu.onClose(player));
                player.closeInventory();
            }
        }
    }

    private void run(Menu menu, String action, Runnable handler) {
        try {
            handler.run();
        } catch (RuntimeException ex) {
            plugin.getLogger().log(Level.SEVERE, "Error on " + action + " in " + menu.getClass().getSimpleName(), ex);
        }
    }
}
