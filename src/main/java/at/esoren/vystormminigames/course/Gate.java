package at.esoren.vystormminigames.course;

/**
 * One gate of a course: its place in the order, its kind, its shape, the point a player is put back to (with view
 * direction), an optional text shown on crossing ("" = none) and, on elytra courses, the boost it gives.
 */
public record Gate(int index, Kind kind, GateShape shape, Vec respawn, float yaw, float pitch, String text, Boost boost) {
    public enum Kind { START, CHECKPOINT, FINISH }

    public Gate {
        if (kind == null || shape == null || respawn == null) throw new IllegalArgumentException("gate needs kind, shape and respawn");
        text = text == null ? "" : text;
        boost = boost == null ? Boost.NONE : boost;
    }

    /** A gate without a boost (jump and run). */
    public Gate(int index, Kind kind, GateShape shape, Vec respawn, float yaw, float pitch, String text) {
        this(index, kind, shape, respawn, yaw, pitch, text, Boost.NONE);
    }

    public Gate withIndex(int newIndex) { return new Gate(newIndex, kind, shape, respawn, yaw, pitch, text, boost); }

    public Gate withText(String newText) { return new Gate(index, kind, shape, respawn, yaw, pitch, newText, boost); }

    public Gate withRespawn(Vec point, float newYaw, float newPitch) { return new Gate(index, kind, shape, point, newYaw, newPitch, text, boost); }

    public Gate withBoost(Boost newBoost) { return new Gate(index, kind, shape, respawn, yaw, pitch, text, newBoost); }

    /** A rough centre of the shape, for previews and distances. */
    public Vec centre() {
        return shape.centre();
    }

    /** The direction a player leaves this gate in: the plane normal, or the respawn view for a touch box. */
    public Vec facing() {
        return switch (shape) {
            case GateShape.PlaneBox box -> box.normal().normalize();
            case GateShape.Ring ring -> ring.normal().normalize();
            case GateShape.TouchBox touch -> look(yaw, pitch);
        };
    }

    /** The view direction of a yaw and pitch (Minecraft: yaw 0 = +z, pitch positive = down). */
    public static Vec look(double yaw, double pitch) {
        double p = Math.toRadians(pitch), y = -Math.toRadians(yaw);
        return new Vec(Math.sin(y) * Math.cos(p), -Math.sin(p), Math.cos(y) * Math.cos(p));
    }
}
