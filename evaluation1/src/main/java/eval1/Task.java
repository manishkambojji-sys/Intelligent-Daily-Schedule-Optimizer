package eval1;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/** A single task in the user's daily schedule. */
public class Task {
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final int id;
    private String title;
    private Priority priority;
    private LocalDateTime deadline;
    private int durationMinutes;
    private boolean completed;
    private LocalDateTime scheduledStart;

    public Task(int id, String title, Priority priority, LocalDateTime deadline, int durationMinutes) {
        this(id, title, priority, deadline, durationMinutes, false);
    }

    public Task(int id, String title, Priority priority, LocalDateTime deadline, int durationMinutes, boolean completed) {
        if (id <= 0) throw new IllegalArgumentException("Task ID must be positive.");
        this.id = id;
        update(title, priority, deadline, durationMinutes);
        this.completed = completed;
    }

    public void update(String title, Priority priority, LocalDateTime deadline, int durationMinutes) {
        if (title == null || title.isBlank() || title.trim().length() > 150)
            throw new IllegalArgumentException("Title must contain 1 to 150 characters.");
        if (priority == null) throw new IllegalArgumentException("Choose a priority.");
        if (deadline == null) throw new IllegalArgumentException("Deadline is required.");
        if (durationMinutes < 1 || durationMinutes > 720) throw new IllegalArgumentException("Duration must be from 1 to 720 minutes.");
        this.title = title.trim();
        this.priority = priority;
        this.deadline = deadline;
        this.durationMinutes = durationMinutes;
        this.scheduledStart = null;
    }

    public int getId() { return id; }
    public String getTitle() { return title; }
    public Priority getPriority() { return priority; }
    public LocalDateTime getDeadline() { return deadline; }
    public int getDurationMinutes() { return durationMinutes; }
    public boolean isCompleted() { return completed; }
    public LocalDateTime getScheduledStart() { return scheduledStart; }
    public LocalDateTime getScheduledEnd() { return scheduledStart == null ? null : scheduledStart.plusMinutes(durationMinutes); }
    public boolean isOverdue(LocalDateTime now) { return !completed && deadline.isBefore(now); }
    public void markCompleted() { completed = true; scheduledStart = null; }
    public void setScheduledStart(LocalDateTime scheduledStart) { this.scheduledStart = scheduledStart; }

    @Override
    public String toString() {
        String state = completed ? "Completed" : isOverdue(LocalDateTime.now()) ? "Overdue" : "Pending";
        return String.format("#%d | %-24s | %-6s | %4d min | due %s | %s",
                id, title, priority, durationMinutes, deadline.format(DISPLAY_TIME), state);
    }

    @Override
    public boolean equals(Object other) { return other instanceof Task task && id == task.id; }

    @Override
    public int hashCode() { return Objects.hash(id); }
}
