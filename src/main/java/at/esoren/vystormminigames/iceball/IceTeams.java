package at.esoren.vystormminigames.iceball;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

/**
 * The look of ice-ball teams in the world: a coloured name tag (a scoreboard team per colour in the main scoreboard)
 * and dyed leather armour from the kit. A player who was in another scoreboard team before the round goes back to it.
 * Server thread.
 */
public final class IceTeams {
    /** Team 1 to 8: red, blue, green, yellow, aqua, pink, orange, white. */
    static final ChatColor[] CHAT = {ChatColor.RED, ChatColor.BLUE, ChatColor.GREEN, ChatColor.YELLOW, ChatColor.AQUA,
            ChatColor.LIGHT_PURPLE, ChatColor.GOLD, ChatColor.WHITE};
    static final int[] RGB = {0xB02E26, 0x3C44AA, 0x5E7C16, 0xFED83D, 0x3AB3DA, 0xF38BAA, 0xF9801D, 0xF9FFFE};
    static final String PREFIX = "vmgice";

    private final Supplier<Scoreboard> board;
    /** Player name -> the scoreboard team the player was in before the round. */
    private final Map<UUID, String> before = new java.util.concurrent.ConcurrentHashMap<>();

    public IceTeams(Supplier<Scoreboard> board) { this.board = board; }

    public static Color color(int team) { return Color.fromRGB(RGB[(Math.max(1, team) - 1) % RGB.length]); }

    public static ChatColor chat(int team) { return CHAT[(Math.max(1, team) - 1) % CHAT.length]; }

    /** Puts a player into the coloured team (team 0: nothing). */
    public void join(Player player, int team) {
        if (team < 1 || player == null) return;
        try {
            Scoreboard scoreboard = board.get();
            Team previous = scoreboard.getEntryTeam(player.getName());
            if (previous != null && !previous.getName().startsWith(PREFIX)) before.put(player.getUniqueId(), previous.getName());
            String name = PREFIX + team;
            Team t = scoreboard.getTeam(name);
            if (t == null) t = scoreboard.registerNewTeam(name);
            t.setColor(chat(team));
            t.setAllowFriendlyFire(false);
            t.addEntry(player.getName());
        } catch (RuntimeException failure) { /* no scoreboard: the armour still shows the team */ }
    }

    /** Takes a player out of the coloured team (back into the team of before, if any). */
    public void leave(Player player) {
        if (player == null) return;
        try {
            Scoreboard scoreboard = board.get();
            Team now = scoreboard.getEntryTeam(player.getName());
            if (now != null && now.getName().startsWith(PREFIX)) now.removeEntry(player.getName());
            String previous = before.remove(player.getUniqueId());
            Team back = previous == null ? null : scoreboard.getTeam(previous);
            if (back != null && now != null && now.getName().startsWith(PREFIX)) back.addEntry(player.getName());
        } catch (RuntimeException ignored) { /* no scoreboard */ }
    }

    /** Removes the coloured teams (at start: a crash leaves them in the world's scoreboard file; at stop). */
    public void cleanup() {
        try {
            for (Team t : board.get().getTeams()) if (t.getName().startsWith(PREFIX)) t.unregister();
        } catch (RuntimeException ignored) { /* no scoreboard */ }
    }
}
