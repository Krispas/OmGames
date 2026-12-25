package krispasi.omGames.bedwars.game;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import krispasi.omGames.bedwars.model.TeamColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Editors and command spectators, who watch without playing.
 */
public final class MatchSpectators {
    private final GameSession session;
    private final Map<UUID, TeamColor> assignments;
    private final JavaPlugin plugin;
    private final Set<UUID> editorPlayers = new HashSet<>();
    final Set<UUID> lockedCommandSpectators = new HashSet<>();

    MatchSpectators(GameSession session) {
        this.session = session;
        this.assignments = session.assignments;
        this.plugin = session.plugin;
    }

    void reset() {
        clearEditors();
        lockedCommandSpectators.clear();
    }

    public boolean isEditor(UUID playerId) {
        return playerId != null && editorPlayers.contains(playerId);
    }

    public boolean isLockedCommandSpectator(UUID playerId) {
        return playerId != null && lockedCommandSpectators.contains(playerId);
    }

    public void addLockedCommandSpectator(UUID playerId) {
        if (playerId == null) {
            return;
        }
        lockedCommandSpectators.add(playerId);
    }

    public void removeLockedCommandSpectator(UUID playerId) {
        if (playerId == null) {
            return;
        }
        lockedCommandSpectators.remove(playerId);
    }

    public Location getLockedCommandSpectatorLocation() {
        return session.lobby().resolveMapLobbyLocation();
    }

    public void addEditor(Player player) {
        if (player == null) {
            return;
        }
        UUID playerId = player.getUniqueId();
        editorPlayers.add(playerId);
        if (session.state == GameState.RUNNING) {
            applyEditorInvisibility(player);
            hideEditorFromParticipants(player);
        }
    }

    public void removeEditor(Player player) {
        if (player == null) {
            return;
        }
        UUID playerId = player.getUniqueId();
        if (!editorPlayers.remove(playerId)) {
            return;
        }
        if (player.hasPotionEffect(PotionEffectType.INVISIBILITY)) {
            player.removePotionEffect(PotionEffectType.INVISIBILITY);
        }
        showEditorToParticipants(player);
    }

    private void applyEditorInvisibility(Player player) {
        if (player == null) {
            return;
        }
        player.addPotionEffect(new PotionEffect(
                PotionEffectType.INVISIBILITY,
                Integer.MAX_VALUE,
                0,
                false,
                false,
                false
        ));
    }

    private void hideEditorFromParticipants(Player editor) {
        if (plugin == null || editor == null) {
            return;
        }
        UUID editorId = editor.getUniqueId();
        for (UUID playerId : assignments.keySet()) {
            if (playerId.equals(editorId)) {
                continue;
            }
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                player.hidePlayer(plugin, editor);
            }
        }
    }

    void hideEditorsFrom(Player viewer) {
        if (plugin == null || viewer == null) {
            return;
        }
        for (UUID editorId : editorPlayers) {
            Player editor = Bukkit.getPlayer(editorId);
            if (editor != null && !editor.getUniqueId().equals(viewer.getUniqueId())) {
                viewer.hidePlayer(plugin, editor);
            }
        }
    }

    private void showEditorToParticipants(Player editor) {
        if (plugin == null || editor == null) {
            return;
        }
        UUID editorId = editor.getUniqueId();
        for (UUID playerId : assignments.keySet()) {
            if (playerId.equals(editorId)) {
                continue;
            }
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) {
                player.showPlayer(plugin, editor);
            }
        }
    }

    void clearEditors() {
        if (editorPlayers.isEmpty()) {
            return;
        }
        if (plugin != null) {
            for (UUID editorId : new HashSet<>(editorPlayers)) {
                Player editor = Bukkit.getPlayer(editorId);
                if (editor != null) {
                    if (editor.hasPotionEffect(PotionEffectType.INVISIBILITY)) {
                        editor.removePotionEffect(PotionEffectType.INVISIBILITY);
                    }
                    for (Player viewer : Bukkit.getOnlinePlayers()) {
                        viewer.showPlayer(plugin, editor);
                    }
                }
            }
        }
        editorPlayers.clear();
    }
}
