package at.esoren.vystormminigames.run;

import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * Events for other plugins, fired on the server thread. They carry the player's UUID and the course id (the player is
 * online when they fire; {@link Base#getPlayer()} looks them up). {@link RunStartingEvent} can be cancelled to veto a
 * start.
 */
public final class RunEvents {
    private RunEvents() {}

    /** Common fields. */
    public abstract static class Base extends Event {
        private final UUID player;
        private final String courseId;

        Base(UUID player, String courseId) { this.player = player; this.courseId = courseId; }

        public UUID playerId() { return player; }
        public String courseId() { return courseId; }
        public Player getPlayer() { return Bukkit.getPlayer(player); }
    }

    /** A run is about to start; cancel to refuse it (the player is told the start was refused). */
    public static final class RunStartingEvent extends Base implements Cancellable {
        private static final HandlerList HANDLERS = new HandlerList();
        private final RunManager.StartCause cause;
        private boolean cancelled;

        public RunStartingEvent(UUID player, String courseId, RunManager.StartCause cause) { super(player, courseId); this.cause = cause; }

        public RunManager.StartCause cause() { return cause; }
        @Override public boolean isCancelled() { return cancelled; }
        @Override public void setCancelled(boolean cancel) { cancelled = cancel; }
        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }

    /**
     * An elytra runner passed the expected ring outside it, or flew through a later ring while the expected one is
     * still missing (that ring does not count); fired once per expected ring.
     */
    public static final class RingMissedEvent extends Base {
        private static final HandlerList HANDLERS = new HandlerList();
        private final int expectedIndex;

        public RingMissedEvent(UUID player, String courseId, int expectedIndex) { super(player, courseId); this.expectedIndex = expectedIndex; }

        public int expectedIndex() { return expectedIndex; }
        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }

    /** The timer of a run started. */
    public static final class RunStartedEvent extends Base {
        private static final HandlerList HANDLERS = new HandlerList();

        private final boolean restarted;
        public RunStartedEvent(UUID player, String courseId) { this(player, courseId, false); }
        public RunStartedEvent(UUID player, String courseId, boolean restarted) { super(player, courseId); this.restarted = restarted; }
        public boolean restarted() { return restarted; }

        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }

    /**
     * A checkpoint was reached; {@code splitMillis} is the time since the start including penalties, {@code deltaMillis}
     * the difference to the player's best run on this layout at the same checkpoint (empty without one).
     */
    public static final class CheckpointEvent extends Base {
        private static final HandlerList HANDLERS = new HandlerList();
        private final int gateIndex;
        private final long splitMillis;
        private final Long deltaMillis;

        public CheckpointEvent(UUID player, String courseId, int gateIndex, long splitMillis) { this(player, courseId, gateIndex, splitMillis, null); }

        public CheckpointEvent(UUID player, String courseId, int gateIndex, long splitMillis, Long deltaMillis) {
            super(player, courseId);
            this.gateIndex = gateIndex;
            this.splitMillis = splitMillis;
            this.deltaMillis = deltaMillis;
        }

        /** Split minus the best run's split at this checkpoint (negative = faster); empty without a best run. */
        public java.util.OptionalLong deltaMillis() { return deltaMillis == null ? java.util.OptionalLong.empty() : java.util.OptionalLong.of(deltaMillis); }

        public int gateIndex() { return gateIndex; }
        public long splitMillis() { return splitMillis; }
        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }

    /** A run finished: time in milliseconds (penalties included), resets, rank on the leaderboard (0 = not ranked). */
    public static final class RunFinishedEvent extends Base {
        private static final HandlerList HANDLERS = new HandlerList();
        private final long millis;
        private final int resets;
        private final int rank;
        private final boolean personalBest;
        private final boolean firstFinish;
        private final boolean practice;
        public boolean practice() { return practice; }

        public RunFinishedEvent(UUID player, String courseId, long millis, int resets, int rank, boolean personalBest, boolean firstFinish) {
            this(player, courseId, millis, resets, rank, personalBest, firstFinish, false);
        }

        public RunFinishedEvent(UUID player, String courseId, long millis, int resets, int rank, boolean personalBest, boolean firstFinish, boolean practice) {
            super(player, courseId);
            this.practice = practice;
            this.millis = millis;
            this.resets = resets;
            this.rank = rank;
            this.personalBest = personalBest;
            this.firstFinish = firstFinish;
        }

        public long millis() { return millis; }
        public int resets() { return resets; }
        public int rank() { return rank; }
        public boolean personalBest() { return personalBest; }
        public boolean firstFinish() { return firstFinish; }
        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }

    /** A run ended without finishing. */
    public static final class RunAbortedEvent extends Base {
        private static final HandlerList HANDLERS = new HandlerList();
        private final RunManager.AbortReason reason;

        public RunAbortedEvent(UUID player, String courseId, RunManager.AbortReason reason) { super(player, courseId); this.reason = reason; }

        public RunManager.AbortReason reason() { return reason; }
        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }
}
