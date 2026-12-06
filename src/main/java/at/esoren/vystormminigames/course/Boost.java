package at.esoren.vystormminigames.course;

/**
 * The boost of a ring on an elytra course, in blocks per tick (1 b/t = 20 m/s). FACING adds the strength along the
 * ring's facing (the default: the admin can predict it), LOOK along the player's view, RESTORE raises the speed to
 * the strength if it is lower (at most 1.5, so a ladder of such rings cannot climb for ever on its own). The course
 * cap is applied after every boost. There is no "multiply" kind: weak when slow, runaway when fast.
 */
public record Boost(Kind kind, double strength) {
    public enum Kind { NONE, FACING, LOOK, RESTORE }

    public static final double MIN = 0.05, MAX = 1.5;
    public static final Boost NONE = new Boost(Kind.NONE, 0);
    public static final Boost DEFAULT = new Boost(Kind.FACING, 0.3);

    public Boost {
        if (kind == null) kind = Kind.NONE;
        strength = kind == Kind.NONE ? 0 : Math.max(MIN, Math.min(MAX, strength));
    }

    public boolean none() { return kind == Kind.NONE; }
}
