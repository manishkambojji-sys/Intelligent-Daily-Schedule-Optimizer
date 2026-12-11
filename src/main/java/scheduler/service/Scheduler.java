package scheduler.service;

import scheduler.model.Task;
import scheduler.model.UserSettings;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Greedy daily scheduler: priority, deadline, then duration, with deadline and work-window checks. */
public final class Scheduler {
    public static final Comparator<Task> RULE = Comparator.comparingInt(Task::getPriority).reversed()
            .thenComparing(Task::getDeadline).thenComparingInt(Task::getDuration);

    private Scheduler() { }

    public static final class Result {
        private final LocalDate date;
        private final List<Task> scheduled;
        private final List<String> unscheduled;
        private final UserSettings settings;
        private Result(LocalDate date, List<Task> scheduled, List<String> unscheduled, UserSettings settings) {
            this.date = date;
            this.scheduled = new ArrayList<>(scheduled);
            this.unscheduled = new ArrayList<>(unscheduled);
            this.settings = settings;
        }
        public LocalDate getDate() { return date; }
        public List<Task> getScheduled() { return new ArrayList<>(scheduled); }
        public List<String> getUnscheduled() { return new ArrayList<>(unscheduled); }
        public UserSettings getSettings() { return settings; }
    }

    public static Result restore(LocalDate date, List<Task> scheduled, List<String> unscheduled, UserSettings settings) {
        if (date == null || scheduled == null || unscheduled == null || settings == null)
            throw new IllegalArgumentException("A saved plan must include its date, tasks, explanations, and settings.");
        return new Result(date, scheduled, unscheduled, settings);
    }

    public static boolean overlaps(Task a, Task b) {
        return a.getStart() != null && b.getStart() != null
                && a.getStart().isBefore(b.getEnd()) && b.getStart().isBefore(a.getEnd());
    }

    /** Recomputes all starts and returns both placed tasks and user-readable rejection reasons. */
    public static Result generate(List<Task> pending, LocalDateTime now) {
        return generate(pending, now, UserSettings.defaults());
    }

    public static Result generate(List<Task> pending, LocalDateTime now, UserSettings settings) {
        if (pending == null || now == null || settings == null) throw new IllegalArgumentException("Tasks, current time, and settings are required.");
        List<Task> sorted = new ArrayList<>();
        for (Task task : pending) {
            if (task == null) throw new IllegalArgumentException("Task list cannot contain null.");
            task.setStart(null);
            if (!task.isDone()) sorted.add(task);
        }
        sorted.sort(RULE);

        LocalDate day = now.toLocalDate();
        LocalDateTime cursor = now.withSecond(0).withNano(0);
        int remainder = cursor.getMinute() % 5;
        if (remainder != 0) cursor = cursor.plusMinutes(5 - remainder);
        LocalDateTime opening = day.atTime(settings.getWorkdayStart());
        LocalDateTime closing = day.atTime(settings.getWorkdayEnd());
        if (!cursor.isBefore(closing)) {
            day = day.plusDays(1);
            opening = day.atTime(settings.getWorkdayStart());
            closing = day.atTime(settings.getWorkdayEnd());
            cursor = opening;
        } else if (cursor.isBefore(opening)) {
            cursor = opening;
        }

        List<Task> placed = new ArrayList<>();
        List<String> rejected = new ArrayList<>();
        for (Task task : sorted) {
            LocalDateTime end = cursor.plusMinutes(task.getDuration());
            String reason = end.isAfter(closing) ? "Not enough time remains in the " + settings.getWorkdayStart() + "–" + settings.getWorkdayEnd() + " work window."
                    : end.isAfter(task.getDeadline()) ? "Cannot finish by the task deadline." : null;
            if (reason != null) {
                rejected.add("#" + task.getId() + " " + task.getTitle() + " — " + reason);
                continue;
            }
            task.setStart(cursor);
            for (Task previous : placed) {
                if (overlaps(previous, task)) throw new IllegalStateException("Scheduling conflict between tasks " + previous.getId() + " and " + task.getId());
            }
            placed.add(task);
            cursor = task.getEnd().plusMinutes(settings.getBreakMinutes());
        }
        return new Result(day, placed, rejected, settings);
    }

    /**
     * Rule check for manually moving one scheduled task. Returns a readable error, or null when the move is allowed:
     * same plan day, inside the work window, finishing by the deadline, and not overlapping any other scheduled task.
     */
    public static String validateMove(Result plan, Task task, LocalDateTime newStart) {
        if (plan == null || task == null || newStart == null) return "A scheduled task and a new start time are required.";
        LocalDateTime start = newStart.withSecond(0).withNano(0);
        LocalDateTime end = start.plusMinutes(task.getDuration());
        UserSettings settings = plan.getSettings();
        if (!start.toLocalDate().equals(plan.getDate())) return "Choose a start time on the plan date, " + plan.getDate() + ".";
        if (start.isBefore(plan.getDate().atTime(settings.getWorkdayStart())) || end.isAfter(plan.getDate().atTime(settings.getWorkdayEnd())))
            return "The task must stay inside the " + settings.getWorkdayStart() + "–" + settings.getWorkdayEnd() + " work window.";
        if (end.isAfter(task.getDeadline())) return "The task would finish after its deadline.";
        for (Task other : plan.getScheduled()) {
            if (other.getId() == task.getId() || other.getStart() == null) continue;
            if (start.isBefore(other.getEnd()) && other.getStart().isBefore(end))
                return "Scheduling conflict with \"" + other.getTitle() + "\" (" + other.getStart().toLocalTime() + "–" + other.getEnd().toLocalTime() + ").";
        }
        return null;
    }

    public static List<Task> search(List<Task> all, String query) {
        List<Task> result = new ArrayList<>();
        String normalized = query == null ? "" : query.toLowerCase(Locale.ROOT);
        for (Task task : all) if (task.getTitle().toLowerCase(Locale.ROOT).contains(normalized)) result.add(task);
        return result;
    }
}
