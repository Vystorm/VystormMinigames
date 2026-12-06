package at.esoren.vystormminigames.run;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Vec;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * One player on one course. A run is ARMED (session open, timer not running: started by command or menu, waiting
 * for the player to leave the START gate) or STARTED. Times are wall-clock nanos from the injected clock. Server
 * thread; read-only outside the run package.
 */
public final class Run {
    final UUID player;
    /** Replaced by {@link RunManager#rebind} when a reload reads an unchanged course again. */
    Course course;
    final String courseId;
    final int layoutVersion;
    final RunManager.StartCause cause;
    final boolean practice;
    int nextGateIndex = 1;
    long startNanos;
    long penaltyMillis;
    int resets;
    int lastCheckpoint;
    boolean started;
    boolean resumingStart;
    final Set<Integer> visited = new HashSet<>();
    /** Feet position after the last move or teleport we saw; null before the first one. */
    Vec lastFeet;
    /** Split times of this run: checkpoint gate index to millis since the start (penalties included). */
    final java.util.Map<Integer, Long> splits = new java.util.LinkedHashMap<>();
    /** The last split against the personal best, its gate and the clock time it was reached (for the action bar). */
    Long splitDelta;
    int splitGate;
    long splitAtNanos;
    /** On the respawn screen after a death that skipped the damage event; an end that came meanwhile. */
    boolean dead;
    RunManager.AbortReason pendingAbort;
    /** The expected ring the player was last told about missing (-1 = none). */
    int missedReported = -1;
    /** Clock time the player was first seen outside the region (0 = inside). */
    long outsideSince;

    Run(UUID player, Course course, RunManager.StartCause cause) {
        this.player = player;
        this.course = course;
        this.courseId = course.id();
        this.layoutVersion = course.layoutVersion();
        this.cause = cause;
        practice = cause == RunManager.StartCause.TEST || course.state() != Course.State.OPEN;
    }

    public UUID player() { return player; }
    public String courseId() { return courseId; }
    public int layoutVersion() { return layoutVersion; }
    /** Index of the gate expected next (in-order courses); for "any order" one more than the checkpoints reached. */
    public int nextGateIndex() { return nextGateIndex; }
    public long boundarySeconds(long now) {
        return outsideSince == 0 ? -1 : Math.max(0, (RunManager.GRACE_NANOS - (now - outsideSince) + 999_999_999L) / 1_000_000_000L);
    }
    public long startNanos() { return startNanos; }
    public long penaltyMillis() { return penaltyMillis; }
    public int resets() { return resets; }
    /** Index of the last gate reached that a reset returns to (0 = START). */
    public int lastCheckpoint() { return lastCheckpoint; }
    public boolean started() { return started; }
    public RunManager.StartCause cause() { return cause; }
    public Course course() { return course; }

    /** The last split against the personal best while it is shown ({@link RunManager#SPLIT_SHOW_NANOS} after the checkpoint). */
    public java.util.OptionalLong splitDelta(long nowNanos) {
        return splitDelta != null && nowNanos - splitAtNanos <= RunManager.SPLIT_SHOW_NANOS ? java.util.OptionalLong.of(splitDelta) : java.util.OptionalLong.empty();
    }

    /** The gate of the last split. */
    public int splitGate() { return splitGate; }

    /** Time so far including penalties (0 while armed). */
    public long elapsedMillis(long nowNanos) { return started ? (nowNanos - startNanos) / 1_000_000L + penaltyMillis : 0; }
}
