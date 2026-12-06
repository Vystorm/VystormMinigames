package at.esoren.vystormminigames.course;

/** A point or direction in block coordinates; no Bukkit types, so geometry and timing are tested without a server. */
public record Vec(double x, double y, double z) {
    public static final Vec ZERO = new Vec(0, 0, 0);

    public Vec minus(Vec o) { return new Vec(x - o.x, y - o.y, z - o.z); }

    public Vec plus(Vec o) { return new Vec(x + o.x, y + o.y, z + o.z); }

    public Vec scale(double s) { return new Vec(x * s, y * s, z * s); }

    public double dot(Vec o) { return x * o.x + y * o.y + z * o.z; }

    public double length() { return Math.sqrt(x * x + y * y + z * z); }

    public Vec cross(Vec o) { return new Vec(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x); }

    /** This direction with length 1; the zero vector stays zero. */
    public Vec normalize() {
        double l = length();
        return l == 0 ? this : scale(1 / l);
    }
}
