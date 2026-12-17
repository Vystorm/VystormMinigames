package at.esoren.vystormminigames.platform;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.schedule.TaskGroup;
import at.esoren.vystormminigames.ui.Host;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Provides server access and dispatches player feedback on the owning thread. Server thread only.
 * Internal, not API.
 */
public record GameServer(JavaPlugin plugin, API core, Lang lang, Host host,
                         TaskGroup tasks, Threads threads, Teleports teleports) {
    private static final org.bukkit.NamespacedKey QUIET = org.bukkit.NamespacedKey.fromString("minigames:quiet-hud");
    public boolean quiet(Player player) {
        return player.getPersistentDataContainer().has(QUIET, org.bukkit.persistence.PersistentDataType.BYTE);
    }
    public void quietHud(Player player, boolean enabled) {
        if (enabled) player.getPersistentDataContainer().set(QUIET, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        else player.getPersistentDataContainer().remove(QUIET);
        host.say(player, enabled ? "hud-quiet" : "hud-normal");
    }
    /** An action bar line, sent on the player's thread. */
    public void bar(Player player, String key, Object... args) {
        if (player == null) return;
        if (threads.owns(player)) lang.actionBar(player, key, args);
        else threads.player(player, () -> lang.actionBar(player, key, args));
    }

    /** The main scoreboard; null on Folia, which has none (the pushing rule and the team name colours are off there). */
    public org.bukkit.scoreboard.Scoreboard mainScoreboard() {
        if (!core.tasks().supports(TaskGroup.ServerFeature.SCOREBOARDS)) return null;
        return plugin.getServer().getScoreboardManager().getMainScoreboard();
    }

    public Player online(UUID id) { return id == null ? null : plugin.getServer().getPlayer(id); }

    /** Work about one runner on his thread (at once on Paper, Purpur and Spigot, and for a player who is offline). */
    public void forRunner(UUID id, Runnable work) {
        Player player = online(id);
        if (player == null) work.run();
        else threads.player(player, work);
    }

}
