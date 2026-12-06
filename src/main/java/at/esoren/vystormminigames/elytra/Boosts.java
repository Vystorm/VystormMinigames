package at.esoren.vystormminigames.elytra;

import at.esoren.vystormminigames.course.Boost;
import at.esoren.vystormminigames.course.Vec;

/** Ring boosts and launches, in blocks per tick. Pure. */
public final class Boosts {
    private Boosts() {}

    /**
     * The velocity after a ring: FACING adds the strength along the ring's facing, LOOK along the player's view,
     * RESTORE raises the speed to the strength along the current direction (along the facing for a standing player)
     * and never lowers it; then the speed is limited to {@code cap}.
     */
    public static Vec apply(Vec velocity, Boost boost, Vec facing, Vec look, double cap) {
        Vec v = velocity;
        switch (boost.kind()) {
            case NONE -> { return velocity; }
            case FACING -> v = v.plus(facing.normalize().scale(boost.strength()));
            case LOOK -> v = v.plus(look.normalize().scale(boost.strength()));
            case RESTORE -> {
                double speed = v.length();
                if (speed < boost.strength()) v = (speed < 1e-9 ? facing.normalize() : v.scale(1 / speed)).scale(boost.strength());
            }
        }
        return clamp(v, cap);
    }

    /** The velocity limited to a speed. */
    public static Vec clamp(Vec v, double cap) {
        double speed = v.length();
        return speed > cap && speed > 0 ? v.scale(cap / speed) : v;
    }

    /** The start velocity: {@code speed} along the facing. */
    public static Vec launch(Vec facing, double speed) { return facing.normalize().scale(speed); }
}
