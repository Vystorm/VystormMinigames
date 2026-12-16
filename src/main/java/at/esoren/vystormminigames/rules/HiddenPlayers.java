package at.esoren.vystormminigames.rules;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The rule "hide other players": a runner on such a course does not see the other players; they still see the
 * runner. The hide is plugin-scoped on the server ({@code hidePlayer(Plugin, Player)}), so another plugin's own
 * hiding is never undone. Handled both ways: a player who joins during the run is hidden from every hiding runner,
 * and a player who was offline when a run ended (Bukkit keeps the runner's hide entry for them) is shown again on
 * join. Run end, quit and disable show everything again. Server thread.
 */
public final class HiddenPlayers {
    /** The server side: hide or show {@code target} for {@code viewer} (both online, else nothing happens). */
    public interface View {
        void hide(UUID viewer, UUID target);
        void show(UUID viewer, UUID target);
    }

    private final View view;
    private final Set<UUID> hiding = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public HiddenPlayers(View view) { this.view = view; }

    public boolean hiding(UUID runner) { return hiding.contains(runner); }

    /** The runner's run started on a course that hides players. */
    public void start(UUID runner, Collection<UUID> online) {
        hiding.add(runner);
        for (UUID other : online) if (!other.equals(runner)) view.hide(runner, other);
    }

    /** The runner's run ended (finish, abort, quit): every online player is shown again. */
    public void end(UUID runner, Collection<UUID> online) {
        if (!hiding.remove(runner)) return;
        for (UUID other : online) if (!other.equals(runner)) view.show(runner, other);
    }

    /** A player joined: hidden from each hiding runner, shown to everyone else (lifts a hide left from an ended run). */
    public void joined(UUID player, Collection<UUID> online) {
        for (UUID viewer : online) {
            if (viewer.equals(player)) continue;
            if (hiding.contains(viewer)) view.hide(viewer, player); else view.show(viewer, player);
        }
    }

    /** A player left: no longer a hiding runner. */
    public void quit(UUID player) { hiding.remove(player); }

    /** Plugin disabled (or the switch turned off): everyone shown again to everyone this plugin hid them from. */
    public void showAll(Collection<UUID> online) {
        for (UUID runner : List.copyOf(hiding)) end(runner, online);
        hiding.clear();
    }
}
