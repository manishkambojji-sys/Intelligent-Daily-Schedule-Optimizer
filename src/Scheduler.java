import java.time.*;
import java.util.*;

/** Rule-based scheduler: priority (high first), then earliest deadline, then shortest task; fills time slots. */
public class Scheduler {
    static final LocalTime DAY_START = LocalTime.of(9, 0), DAY_END = LocalTime.of(21, 0);
    static final int BREAK_MIN = 10;
// compare
    public static final Comparator<Task> RULE = Comparator.<Task>comparingInt(Task::getPriority).reversed()
            .thenComparing(Task::getDeadline).thenComparingInt(Task::getDuration);

    public static boolean overlaps(Task a, Task b) {
        return a.getStart() != null && b.getStart() != null
                && a.getStart().isBefore(b.getEnd()) && b.getStart().isBefore(a.getEnd());
    }

    /** Assigns start times to pending tasks (null start = does not fit in the day's window). */
    public static void generate(List<Task> pending, LocalDateTime now) {
        List<Task> sorted = new ArrayList<>(pending);
        sorted.sort(RULE);
        LocalDate day = now.toLocalDate();
        LocalDateTime t = now.withSecond(0).withNano(0);
        t = t.plusMinutes(5 - t.getMinute() % 5);
        LocalDateTime open = day.atTime(DAY_START), close = day.atTime(DAY_END);
        if (!t.isBefore(close)) { 
            day = day.plusDays(1); 
            open = day.atTime(DAY_START); 
            close = day.atTime(DAY_END); t = open; }
            // Scheduler chooses whichever is later — the current adjusted time or the opening time.
        LocalDateTime cur = t.isAfter(open) ? t : open;
        List<Task> placed = new ArrayList<>();
        // loop through Clear any previous start time
        for (Task task : sorted) {
            task.setStart(null);
            if (!cur.plusMinutes(task.getDuration()).isAfter(close)) {
                task.setStart(cur);
                for (Task p : placed) if (overlaps(p, task)) throw new IllegalStateException("Slot conflict");
                placed.add(task);
                cur = task.getEnd().plusMinutes(BREAK_MIN);
            }
        }
    }

    public static List<Task> search(List<Task> all, String q) {
        List<Task> r = new ArrayList<>();
        for (Task t : all) if (t.getTitle().toLowerCase().contains(q.toLowerCase())) r.add(t);
        return r;
    }
}
