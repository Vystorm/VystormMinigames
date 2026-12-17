package at.esoren.vystormminigames.course;

import at.esoren.vystormminigames.board.Leaderboards;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.CourseStore;
import at.esoren.vystormminigames.run.RunManager;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * The loaded courses and every change to them. A change that affects times (the course's layout version grows) ends
 * the runs on that course with {@code RULES_CHANGED} before it is saved, so no run under old rules enters the new
 * list, and starts the new leaderboard list.
 * Server thread only.
 */
public final class CourseRegistry {
    private final CourseStore store;
    private final CourseStore drafts;
    private final Map<String, Course> staged = new java.util.concurrent.ConcurrentSkipListMap<>();
    private java.util.function.BiConsumer<String, Integer> stagedNotice = (id, count) -> {};
    public void onStaged(java.util.function.BiConsumer<String, Integer> notice) { stagedNotice = notice; }
    public Optional<Course> editable(String id) { return Optional.ofNullable(staged.getOrDefault(id, courses.get(id))); }

    private final RunManager runs;
    private final Leaderboards boards;
    // read on every player's thread (moves, Folia), written by admin actions (synchronized)
    private final Map<String, Course> courses = new java.util.concurrent.ConcurrentSkipListMap<>();
    private Consumer<Collection<Course>> changed = all -> {};

    public CourseRegistry(CourseStore store, RunManager runs, Leaderboards boards) {
        this.store = store;
        this.drafts = store.drafts();
        this.runs = runs;
        this.boards = boards;
    }

    /** Called with all courses after a load or any change (region registration). */
    public void onChange(Consumer<Collection<Course>> listener) { changed = listener; }

    /**
     * Reads every course file (server start). A file whose stored layout fingerprint does not match its layout was
     * changed by hand while the server was off: as at {@link #reload()}, its layout number is raised (unless the edit
     * raised it already past the leaderboard's) and saved, and a new leaderboard starts with the old list kept as
     * "previous". Files without a stored fingerprint (0.1.0, 0.2.0) are taken as they are.
     */
    public synchronized void load() {
        courses.clear();
        staged.clear();
        staged.putAll(drafts.loadAll());
        courses.putAll(store.loadAll());
        for (Course course : courses.values()) {
            if (!store.fingerprintStale(course)) continue;
            int listed = boards.layoutVersion(course.id());
            if (listed == 0 || course.layoutVersion() <= listed) course.layoutVersion(Math.max(course.layoutVersion(), listed) + 1);
            store.log("courses/" + course.id() + ".yml: the layout was changed in the file while the server was off; a new leaderboard starts (layout "
                    + course.layoutVersion() + ", the old list is kept as previous).");
            saveQuietly(course);
        }
        syncBoards();
        changed.accept(all());
    }

    private void saveQuietly(Course course) {
        try { store.save(course); }
        catch (IOException failure) { store.log("courses/" + course.id() + ".yml: the new layout number " + course.layoutVersion() + " could not be saved: " + failure.getMessage()); }
    }

    /** What a reload found: loaded courses, runs ended, courses whose layout changed, files with errors. */
    public record ReloadResult(int courses, int abortedRuns, List<String> changed, int broken) {}

    /**
     * Reads every course file again (the admin edited them by hand). Runs on a course whose layout fingerprint or
     * layout number changed end with {@code RULES_CHANGED}; a changed fingerprint is a new layout even if the file
     * kept its number (the number is raised and saved, and a new leaderboard starts). Runs on a course that is gone
     * (deleted or now broken) end with {@code COURSE_REMOVED}, runs on a course closed in the file with {@code LEFT};
     * all other runs go on with the new course object. Broken files are set aside as at the start. Server thread.
     */
    public synchronized ReloadResult reload() {
        Map<String, Course> fresh = store.loadAll();
        int aborted = 0;
        List<String> changedIds = new ArrayList<>();
        for (Course old : List.copyOf(courses.values())) {
            Course now = fresh.get(old.id());
            if (now == null) { aborted += runs.abortCourse(old.id(), RunManager.AbortReason.COURSE_REMOVED); continue; }
            boolean layout = !old.layoutFingerprint().equals(now.layoutFingerprint());
            if (layout || old.layoutVersion() != now.layoutVersion()) {
                changedIds.add(old.id());
                aborted += runs.abortCourse(old.id(), now.state() == Course.State.CLOSED
                        ? RunManager.AbortReason.COURSE_CLOSED : RunManager.AbortReason.RULES_CHANGED);
                if (layout && now.layoutVersion() <= old.layoutVersion()) {
                    now.layoutVersion(old.layoutVersion() + 1);
                    saveQuietly(now);
                } else if (store.fingerprintStale(now)) saveQuietly(now); // the stored fingerprint follows, or the next start would count the edit again
                continue;
            }
            if (now.state() == Course.State.CLOSED) { aborted += runs.abortCourse(old.id(), RunManager.AbortReason.COURSE_CLOSED); continue; }
            runs.rebind(now);
        }
        courses.clear();
        courses.putAll(fresh);
        syncBoards();
        changed.accept(all());
        return new ReloadResult(courses.size(), aborted, List.copyOf(changedIds), store.brokenCount());
    }

    private void syncBoards() {
        for (Course course : courses.values()) if (boards.layoutVersion(course.id()) != course.layoutVersion() && boards.layoutVersion(course.id()) != 0)
            boards.newLayout(course.id(), course.layoutVersion());
    }

    public Collection<Course> all() { return List.copyOf(courses.values()); }

    public Optional<Course> get(String id) { return Optional.ofNullable(id == null ? null : courses.get(id)); }

    public boolean exists(String id) { return courses.containsKey(id) || store.broken(id); }

    /** Adds a new course and saves it. */
    public synchronized void add(Course course) throws IOException {
        if (exists(course.id())) throw new IllegalArgumentException("course " + course.id() + " exists");
        if (staged.containsKey(course.id())) { drafts.delete(course.id()); staged.remove(course.id()); }
        store.save(course);
        courses.put(course.id(), course);
        boards.newLayout(course.id(), course.layoutVersion());
        changed.accept(all());
    }

    /**
     * Writes a detached candidate before publication. Timing changes on an occupied or ranked layout accumulate
     * in the staged course until staff publish between runs. Returns true for an immediately published layout change.
     */
    public synchronized boolean update(String id, Consumer<Course> change) throws IOException {
        Course course = courses.get(id);
        if (course == null) throw new IllegalArgumentException("no course " + id);
        int before = course.layoutVersion();
        Course candidate = staged.getOrDefault(id, course).copy();
        change.accept(candidate);
        if (course.mode() == at.esoren.vystormminigames.course.Mode.SPLEEF &&
                (!course.spleef().materialSet().equals(candidate.spleef().materialSet()) || !course.regionMin().equals(candidate.regionMin())
                || !course.regionMax().equals(candidate.regionMax()))) candidate.floorStale(true);
        boolean layout = candidate.layoutVersion() != before;
        if (staged.containsKey(id) && course.state() != Course.State.CLOSED && candidate.state() == Course.State.CLOSED) {
            Course closed = course.copy();
            closed.state(Course.State.CLOSED);
            drafts.save(candidate);
            store.save(closed);
            staged.get(id).applySettings(candidate);
            runs.abortCourse(id, RunManager.AbortReason.COURSE_CLOSED);
            course.applySettings(closed);
            changed.accept(all());
            return false;
        }
        if (staged.containsKey(id) || candidate.state() != Course.State.CLOSED && layout && (runs.playersOn(id) > 0 || boards.size(id) > 0)) {
            drafts.save(candidate);
            if (staged.containsKey(id)) staged.get(id).applySettings(candidate); else staged.put(id, candidate);
            stagedNotice.accept(id, runs.playersOn(id));
            return false;
        }
        store.save(candidate);
        if (candidate.state() == Course.State.CLOSED) {
            runs.abortCourse(id, RunManager.AbortReason.COURSE_CLOSED);
        } else if (layout) runs.abortCourse(id, RunManager.AbortReason.RULES_CHANGED);
        course.applySettings(candidate);
        if (layout) boards.newLayout(id, course.layoutVersion());
        changed.accept(all());
        return layout;
    }

    public synchronized boolean publish(String id) throws IOException {
        Course candidate = staged.get(id);
        Course live = courses.get(id);
        if (candidate == null || live == null || runs.playersOn(id) != 0) return false;
        boolean layout = !candidate.layoutFingerprint().equals(live.layoutFingerprint());
        candidate.layoutVersion(live.layoutVersion() + (layout ? 1 : 0));
        store.save(candidate);
        live.applySettings(candidate);
        if (layout) boards.newLayout(id, live.layoutVersion());
        changed.accept(all());
        drafts.delete(id);
        staged.remove(id);
        return true;
    }

    /** Ends the runs, moves the file to deleted/ and forgets the course. */
    public synchronized void delete(String id) throws IOException {
        if (!courses.containsKey(id)) return;
        runs.abortCourse(id, RunManager.AbortReason.LEFT);
        drafts.delete(id);
        staged.remove(id);
        store.delete(id);
        courses.remove(id);
        changed.accept(all());
    }

    public List<String> ids() { return new ArrayList<>(courses.keySet()); }
}
