package at.esoren.vystormminigames.spleef;

import java.util.function.LongSupplier;

/**
 * The round engine's clock in game time: server ticks counted by the engine's own tick task, 50 ms each. A round
 * plays in the time the players see, also on a slowed server ({@code /tick rate 4}, a video recording), a lagging one
 * or a frozen one; with the wall clock the floor vanished five times too fast at 4 ticks per second and a test round
 * was over before anyone saw the decay. Server thread.
 */
public final class TickClock implements LongSupplier {
    /** One server tick in the engine's nanoseconds. */
    public static final long TICK_NANOS = 50_000_000L;

    /** Written by the one clock task (Folia: the global region), read by the arenas' region threads. */
    private volatile long ticks;

    /** One server tick has passed (call once per tick, before the engine's tick). */
    @SuppressWarnings("NonAtomicOperationOnVolatileField") // one writer
    public void advance() { ticks++; }

    public long ticks() { return ticks; }

    @Override public long getAsLong() { return ticks * TICK_NANOS; }
}
