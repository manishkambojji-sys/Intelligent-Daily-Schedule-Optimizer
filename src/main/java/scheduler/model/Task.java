package scheduler.model;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/** Evaluation 2 task record with validated fields shared by persistence and scheduling. */
public class Task implements Schedulable {
    private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    public static final int MAX_DESCRIPTION = 500;
    private final int id;
    private final int priority;
    private final int duration;
    private final String title;
    private final LocalDateTime deadline;
    private final boolean done;
    private LocalDateTime start;
    private final LocalDateTime completedAt;
    private final String description;

    public Task(int id, String title, int priority, LocalDateTime deadline, int duration, boolean done, LocalDateTime start) {
        this(id, title, priority, deadline, duration, done, start, null);
    }

    public Task(int id, String title, int priority, LocalDateTime deadline, int duration, boolean done,
                LocalDateTime start, LocalDateTime completedAt) {
        this(id, title, "", priority, deadline, duration, done, start, completedAt);
    }

    public Task(int id, String title, String description, int priority, LocalDateTime deadline, int duration,
                boolean done, LocalDateTime start, LocalDateTime completedAt) {
        if (description != null && description.trim().length() > MAX_DESCRIPTION) throw new IllegalArgumentException("Description must be at most " + MAX_DESCRIPTION + " characters.");
        if (id <= 0) throw new IllegalArgumentException("Task ID must be positive.");
        if (title == null || title.isBlank() || title.trim().length() > 150) throw new IllegalArgumentException("Title must contain 1 to 150 characters.");
        if (priority < 1 || priority > 3) throw new IllegalArgumentException("Priority must be 1 (Low), 2 (Medium), or 3 (High).");
        if (deadline == null) throw new IllegalArgumentException("Deadline is required.");
        if (duration < 1 || duration > 720) throw new IllegalArgumentException("Duration must be from 1 to 720 minutes.");
        this.id = id;
        this.title = title.trim();
        this.priority = priority;
        this.deadline = deadline.withSecond(0).withNano(0);
        this.duration = duration;
        this.done = done;
        this.start = done ? null : start;
        this.completedAt = completedAt;
        this.description = description == null ? "" : description.trim();
    }

    public int getId() { return id; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    @Override public int getPriority() { return priority; }
    @Override public LocalDateTime getDeadline() { return deadline; }
    @Override public int getDuration() { return duration; }
    public boolean isDone() { return done; }
    /** Null for legacy completed rows whose historical completion time is unknown. */
    public LocalDateTime getCompletedAt() { return completedAt; }
    @Override public LocalDateTime getStart() { return start; }
    public void setStart(LocalDateTime start) { this.start = done ? null : start; }
    @Override public LocalDateTime getEnd() { return start == null ? null : start.plusMinutes(duration); }
    public boolean isOverdue() { return !done && deadline.isBefore(LocalDateTime.now()); }
    public boolean isOverdue(LocalDateTime now) { return !done && deadline.isBefore(now); }
    public boolean missesDeadline() { return start != null && getEnd().isAfter(deadline); }
    public String priorityName() { return priority == 3 ? "High" : priority == 2 ? "Medium" : "Low"; }
    public String deadlineText() { return deadline.format(DISPLAY); }

    @Override public boolean equals(Object other) { return other instanceof Task task && id == task.id; }
    @Override public int hashCode() { return Objects.hash(id); }
}
