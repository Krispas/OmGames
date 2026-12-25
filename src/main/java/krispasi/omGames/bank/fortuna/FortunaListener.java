package krispasi.omGames.bank.fortuna;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class FortunaListener implements Listener {
    private final FortunaManager fortunaManager;
    private final JavaPlugin plugin;

    public FortunaListener(FortunaManager fortunaManager, JavaPlugin plugin) {
        this.fortunaManager = fortunaManager;
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPromptChat(AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();
        if (!fortunaManager.hasPrompt(player)) {
            return;
        }
        event.setCancelled(true);
        String message = event.getMessage();
        Bukkit.getScheduler().runTask(plugin, () -> fortunaManager.handlePromptInput(player, message));
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        fortunaManager.cancelPrompt(event.getPlayer());
    }
}
