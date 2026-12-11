package eval1;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/** Creates a non-overlapping workday schedule, retaining reasons for unplaced tasks. */
public class ScheduleGenerator {
    private static final LocalTime DAY_START = LocalTime.of(9, 0);
    private static final LocalTime DAY_END = LocalTime.of(21, 0);
    private static final int BREAK_MINUTES = 10;

    public static class Result {
        private final LocalDate planDate;
        private final List<Task> scheduled;
        private final List<String> unscheduled;

        private Result(LocalDate planDate, List<Task> scheduled, List<String> unscheduled) {
            this.planDate = planDate;
            this.scheduled = scheduled;
            this.unscheduled = unscheduled;
        }

        public LocalDate getPlanDate() { return planDate; }
        public List<Task> getScheduled() { return new ArrayList<>(scheduled); }
        public List<String> getUnscheduled() { return new ArrayList<>(unscheduled); }
    }

    public Result generate(List<Task> pendingTasks, LocalDateTime now) {
        ArrayList<Task> sorted = new ArrayList<>();
        for (Task task : pendingTasks) {
            task.setScheduledStart(null);
            if (!task.isCompleted()) sorted.add(task);
        }
        sorted.sort(java.util.Comparator.comparingInt((Task task) -> task.getPriority().getRank()).reversed()
                .thenComparing(Task::getDeadline)
                .thenComparingInt(Task::getDurationMinutes));

        LocalDate day = now.toLocalDate();
        LocalDateTime cursor = now.withSecond(0).withNano(0);
        int remainder = cursor.getMinute() % 5;
        if (remainder != 0) cursor = cursor.plusMinutes(5 - remainder);
        LocalDateTime opening = day.atTime(DAY_START);
        LocalDateTime closing = day.atTime(DAY_END);
        if (!cursor.isBefore(closing)) {
            day = day.plusDays(1);
            opening = day.atTime(DAY_START);
            closing = day.atTime(DAY_END);
            cursor = opening;
        }
        if (cursor.isBefore(opening)) cursor = opening;

        ArrayList<Task> scheduled = new ArrayList<>();
        ArrayList<String> unscheduled = new ArrayList<>();
        for (Task task : sorted) {
            LocalDateTime end = cursor.plusMinutes(task.getDurationMinutes());
            if (end.isAfter(closing)) {
                unscheduled.add("#" + task.getId() + " " + task.getTitle() + " — not enough time in the workday");
            } else if (end.isAfter(task.getDeadline())) {
                unscheduled.add("#" + task.getId() + " " + task.getTitle() + " — cannot finish before its deadline");
            } else {
                task.setScheduledStart(cursor);
                for (Task previous : scheduled) {
                    if (previous.getScheduledStart().isBefore(task.getScheduledEnd())
                            && task.getScheduledStart().isBefore(previous.getScheduledEnd())) {
                        throw new IllegalStateException("Scheduling conflict between tasks " + previous.getId() + " and " + task.getId());
                    }
                }
                scheduled.add(task);
                cursor = end.plusMinutes(BREAK_MINUTES);
            }
        }
        return new Result(day, scheduled, unscheduled);
    }
}
