package at.esoren.vystormminigames.platform;

import Vystorm.vystorm_core.schedule.TaskGroup;
import Vystorm.vystorm_core.schedule.TaskGroupInterface;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

/**
 * Where the plugin's world work runs. On Paper, Purpur and Spigot the main thread owns every player and block, so all
 * of it runs at once, exactly as before. On Folia a player belongs to the thread of the region he stands in and a block
 * to the thread of its chunk: work for a player or a place that the current thread does not own is handed to the
 * owner's next tick (Core's task groups). One code path for both: the question is only "do I own it now?".
 * Any thread.
 */
public interface Threads {
    /** Runs {@code work} for the player on the thread that owns him: at once when the current thread does. */
    void player(Player player, Runnable work);

    /** Runs {@code work} on the thread that owns this place's chunk: at once when the current thread does. */
    void place(Location at, Runnable work);

    /** Runs {@code work} for the player after {@code ticks} ticks on his thread; not when he left meanwhile. */
    void playerLater(Player player, long ticks, Runnable work);

    /** Whether the current thread may touch this player now. */
    boolean owns(Entity entity);

    /** Whether the current thread may touch this place now. */
    boolean owns(Location at);

    /** Everything at once on the calling thread (tests; a server without Core's task groups). */
    Threads INLINE = new Threads() {
        @Override public void player(Player player, Runnable work) { work.run(); }
        @Override public void place(Location at, Runnable work) { work.run(); }
        @Override public void playerLater(Player player, long ticks, Runnable work) { work.run(); }
        @Override public boolean owns(Entity entity) { return true; }
        @Override public boolean owns(Location at) { return true; }
    };

    /**
     * Through a Core task group: owned work at once (its failures reach the caller, as before), other work to its
     * owner's next tick. A hand-off the server refuses (the plugin is stopping) is dropped: a player's saved state
     * then comes back at his next join.
     */
    static Threads of(TaskGroupInterface scheduler, TaskGroup tasks) {
        return new Threads() {
            @Override public void player(Player player, Runnable work) {
                if (player == null) return;
                if (scheduler.owns(player)) { work.run(); return; }
                try { tasks.entity(player, work); } catch (RuntimeException refused) { /* the plugin is stopping */ }
            }
            @Override public void place(Location at, Runnable work) {
                if (at == null || at.getWorld() == null || scheduler.owns(at)) { work.run(); return; }
                try { tasks.region(at, work); } catch (RuntimeException refused) { /* the plugin is stopping */ }
            }
            @Override public void playerLater(Player player, long ticks, Runnable work) {
                if (player == null) return;
                try { tasks.entityLater(player, ticks, work); } catch (RuntimeException refused) { /* the plugin is stopping */ }
            }
            @Override public boolean owns(Entity entity) { return entity == null || scheduler.owns(entity); }
            @Override public boolean owns(Location at) { return at == null || at.getWorld() == null || scheduler.owns(at); }
        };
    }
}
