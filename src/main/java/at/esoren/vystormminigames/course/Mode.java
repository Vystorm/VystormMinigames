package at.esoren.vystormminigames.course;

/**
 * The game mode of a course. PARKOUR and ELYTRA are timed courses, SPLEEF and ICEBALL are arenas with rounds;
 * MINECART is declared for a later step.
 */
public enum Mode { PARKOUR, ELYTRA, SPLEEF, MINECART, ICEBALL;

    /** Whether this mode plays rounds in an arena (no gates, no times). */
    public boolean arena() { return this == SPLEEF || this == ICEBALL; }
}
