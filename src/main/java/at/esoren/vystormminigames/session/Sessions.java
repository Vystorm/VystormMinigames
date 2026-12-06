package at.esoren.vystormminigames.session;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Crash-safe sessions (findings-parkour.md, "Session safety protocol"):
 * <ol>
 *   <li>begin: capture, write the snapshot atomically, then the marker in the player's data, then clear and give the
 *   kit. A failed write aborts before anything is touched.</li>
 *   <li>end: set every value from the snapshot (never add), strip kit items, remove the marker, save the player's data,
 *   then delete the snapshot. A second end finds no snapshot and does nothing.</li>
 *   <li>join: snapshot and marker = end; snapshot without marker (the player's data was not saved after begin, so the
 *   old inventory is still there) = delete the snapshot only; marker without snapshot = strip kit items, remove the
 *   marker, log.</li>
 * </ol>
 * Server thread.
 */
public final class Sessions {
    /** begin could not save the player's state; nothing was changed (or everything was put back). */
    public static final class SessionException extends RuntimeException {
        SessionException(String message, Throwable cause) { super(message, cause); }
    }

    private final SnapshotStore store;
    private final Consumer<String> log;
    private final Set<UUID> active = ConcurrentHashMap.newKeySet();
    private java.util.function.BiFunction<UUID, PlayerState, PlayerState> placement = (player, saved) -> saved;
    private Consumer<UUID> pending = id -> {};
    public void pending(Consumer<UUID> listener) { pending = listener; }

    private Consumer<UUID> restored = player -> {};

    public Sessions(SnapshotStore store) { this(store, line -> {}); }

    /**
     * Where a restored player stands: gets the saved state and may return it at another place (the run engine moves a
     * player whose saved position lies in front of a START gate to the course's exit point). Everything else is
     * always restored as saved.
     */
    public void placement(java.util.function.BiFunction<UUID, PlayerState, PlayerState> place) { placement = place == null ? (player, saved) -> saved : place; }

    /** Told after every restore (the end of a run, or the restore at a join after a crash). */
    public void restored(Consumer<UUID> listener) { restored = listener == null ? player -> {} : listener; }

    public Sessions(SnapshotStore store, Consumer<String> log) {
        this.store = store;
        this.log = log == null ? line -> {} : log;
    }

    public SnapshotStore store() { return store; }

    /** Saves the player's state and prepares the player for a run; returns the snapshot id. */
    public String begin(UUID id, PlayerPort port, List<Map<String, Object>> kit) {
        if (active.contains(id) || store.exists(id)) throw new SessionException("a session of " + id + " is still open", null);
        PlayerState state;
        try { state = port.capture(); }
        catch (RuntimeException failure) { throw new SessionException("could not capture the state of " + id, failure); }
        String snapshotId = "s-" + Long.toString(System.currentTimeMillis(), 36) + "-" + Integer.toString((int) (Math.random() * 1_000_000), 36);
        try { store.write(id, snapshotId, state); }
        catch (IOException | RuntimeException failure) {
            throw new SessionException("could not save the state of " + id + "; the run does not start", failure);
        }
        try { port.setMarker(snapshotId); }
        catch (RuntimeException failure) {
            try { store.delete(id); } catch (RuntimeException ignored) { /* a file without marker is deleted on the next join */ }
            throw new SessionException("could not mark " + id + "; the run does not start", failure);
        }
        active.add(id);
        try {
            port.clearForRun();
            port.giveKit(kit == null ? List.of() : kit);
        } catch (RuntimeException failure) {
            try { end(id, port); } catch (RuntimeException alsoFailed) { failure.addSuppressed(alsoFailed); }
            throw new SessionException("could not prepare " + id + " for the run; the state was put back", failure);
        }
        return snapshotId;
    }

    /** Gives the player everything back; does nothing when there is no session. */
    public void end(UUID id, PlayerPort port) {
        active.remove(id);
        Optional<SnapshotStore.Snapshot> snapshot;
        try { snapshot = store.read(id); }
        catch (RuntimeException failure) { recoveryPending(id, failure); return; }
        if (snapshot.isEmpty()) return;
        PlayerState saved = snapshot.get().state();
        PlayerState state;
        try { state = placement.apply(id, saved); }
        catch (RuntimeException failure) { state = saved; }
        try { port.apply(state == null ? saved : state); }
        catch (RuntimeException failure) { recoveryPending(id, failure); return; }
        port.stripKitItems();
        port.clearMarker();
        port.savePlayerData();
        store.delete(id);
        restored.accept(id);
    }

    private void recoveryPending(UUID id, RuntimeException failure) {
        log.accept("Recovery pending for " + id + ": " + failure);
        pending.accept(id);
    }

    /** Settles what a crash or a quit left behind; see the class comment. */
    public void onJoin(UUID id, PlayerPort port) {
        boolean file;
        try { file = store.read(id).isPresent(); }
        catch (UncheckedIOException unreadable) {
            pending.accept(id);
            log.accept("The saved state of player " + id + " cannot be read (" + unreadable.getCause().getMessage()
                    + "). The player keeps the run state until the file is fixed; it was not deleted.");
            return;
        }
        Optional<String> marker = port.marker();
        if (file && marker.isPresent()) { end(id, port); return; }
        if (file) { store.delete(id); active.remove(id); return; }
        if (marker.isPresent()) {
            port.stripKitItems();
            port.clearMarker();
            log.accept("Player " + id + " had a run marker (" + marker.get() + ") but no saved state; course items were removed.");
        }
    }

    public boolean active(UUID id) { return active.contains(id); }
}
