package at.esoren.vystormminigames.rules;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

/**
 * The rule "pushing" switched off: a runner is put into this plugin's own scoreboard team {@value #TEAM} on the main
 * scoreboard with the collision rule NEVER, so nobody pushes the runner and the runner pushes nobody. Core has no team
 * or collision facility ({@code setCollidable} does not stop player pushing: the client predicts it), and scoreboard
 * and tab plugins own teams, so this is done ONLY for a player who sees the main scoreboard and is in no team; anyone
 * else is left alone (one debug line, and the course menu says the rule is not active for that player). A run's end
 * takes the player out again; enable and disable remove the team (a crash leaves it in the world's scoreboard file).
 * Server thread.
 */
public final class NoPushTeam {
    public static final String TEAM = "vmg_nopush";

    /** What {@link #start} did. */
    public enum Result { APPLIED, NOT_NEEDED, OTHER_TEAMS }

    private final Supplier<Scoreboard> main;
    private final Consumer<String> debug;
    private final Set<String> added = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public NoPushTeam(Supplier<Scoreboard> main, Consumer<String> debug) {
        this.main = main;
        this.debug = debug == null ? line -> {} : debug;
    }

    /** Whether the team may be used for this player: on the main scoreboard and in no team of anyone else. */
    public boolean applies(Player player) {
        if (player == null) return true;
        Scoreboard board = board();
        if (board == null || player.getScoreboard() != board) return false;
        Team team = board.getEntryTeam(player.getName());
        return team == null || TEAM.equals(team.getName());
    }

    /** A run starts; {@code pushing} is the course's rule (true = vanilla pushing, nothing to do). */
    public Result start(Player player, boolean pushing) {
        if (pushing) return Result.NOT_NEEDED;
        if (!applies(player)) {
            debug.accept("[Minigames] pushing rule not applied to " + player.getName() + ": another plugin manages its scoreboard or team");
            return Result.OTHER_TEAMS;
        }
        Team team = team(true);
        if (team == null) return Result.OTHER_TEAMS;
        team.addEntry(player.getName());
        added.add(player.getName());
        return Result.APPLIED;
    }

    /** A run ended (finish, abort, quit): out of the team again, if we put the player there and nobody moved them since. */
    public void end(Player player) {
        if (player == null || !added.remove(player.getName())) return;
        Team team = team(false);
        if (team != null && team.hasEntry(player.getName())) team.removeEntry(player.getName());
    }

    /** Enable and disable: the team goes away with every entry in it. */
    public void cleanup() {
        added.clear();
        Team team = team(false);
        if (team != null) {
            try { team.unregister(); } catch (IllegalStateException alreadyGone) { /* unregistered meanwhile */ }
        }
    }

    private Scoreboard board() {
        try { return main.get(); } catch (RuntimeException noScoreboardYet) { return null; }
    }

    private Team team(boolean create) {
        Scoreboard board = board();
        if (board == null) return null;
        Team team = board.getTeam(TEAM);
        if (team == null && create) {
            team = board.registerNewTeam(TEAM);
            team.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
        }
        return team;
    }
}
