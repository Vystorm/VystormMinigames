package at.esoren.vystormminigames.board;

/** Time format of every shown time: minutes, seconds and milliseconds, {@code m:ss.SSS}. */
public final class Times {
    private Times() {}

    /** A split against the personal best: {@code +0.412} slower, {@code \u22121.203} faster (minutes shown from 60 s on). */
    public static String delta(long millis) {
        long ms = Math.abs(millis);
        String sign = millis < 0 ? "\u2212" : "+";
        if (ms >= 60_000) return sign + format(ms);
        long rest = ms % 1000;
        return sign + (ms / 1000) + "." + (rest < 100 ? rest < 10 ? "00" : "0" : "") + rest;
    }

    public static String format(long millis) {
        long ms = Math.max(0, millis);
        long minutes = ms / 60_000, seconds = ms / 1000 % 60, rest = ms % 1000;
        return minutes + ":" + (seconds < 10 ? "0" : "") + seconds + "." + (rest < 100 ? rest < 10 ? "00" : "0" : "") + rest;
    }
}
