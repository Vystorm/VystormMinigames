package at.esoren.vystormminigames.spleef;

import java.util.List;
import java.util.UUID;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/** Spleef events for other plugins (rewards, statistics), fired on the server thread. */
public final class RoundEvents {
    private RoundEvents() {}

    /** A round started with these players (a test round has the admin only). */
    public static final class RoundStartedEvent extends Event {
        private static final HandlerList HANDLERS = new HandlerList();
        private final String arena;
        private final List<UUID> players;
        private final boolean test;

        public RoundStartedEvent(String arena, List<UUID> players, boolean test) { this.arena = arena; this.players = List.copyOf(players); this.test = test; }

        public String arenaId() { return arena; }
        public List<UUID> players() { return players; }
        public boolean test() { return test; }
        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }

    /** A round ended: one winner, a draw among several, or void (nobody won). {@code counted}: it went into the statistics. */
    public static final class RoundEndedEvent extends Event {
        private static final HandlerList HANDLERS = new HandlerList();
        private final String arena;
        private final SpleefRounds.Kind kind;
        private final List<UUID> winners, players;
        private final boolean counted;

        public RoundEndedEvent(String arena, SpleefRounds.Kind kind, List<UUID> winners, List<UUID> players, boolean counted) {
            this.arena = arena;
            this.kind = kind;
            this.winners = List.copyOf(winners);
            this.players = List.copyOf(players);
            this.counted = counted;
        }

        public String arenaId() { return arena; }
        public SpleefRounds.Kind kind() { return kind; }
        public List<UUID> winners() { return winners; }
        public List<UUID> players() { return players; }
        public boolean counted() { return counted; }
        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }
}
