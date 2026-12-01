import java.time.LocalDateTime;
public class Task implements Schedulable {
    private int id, priority, duration;
    private String title;
    private LocalDateTime deadline, start;
    private boolean done;
    public Task(int id, String title, int priority, LocalDateTime deadline, int duration, boolean done, LocalDateTime start) {
        this.id = id; this.title = title; this.priority = priority; this.deadline = deadline;
        this.duration = duration; this.done = done; this.start = start;
    }
    public int getId() { return id; }
    public String getTitle() { return title; }
    public int getPriority() { return priority; }
    public LocalDateTime getDeadline() { return deadline; }
    public int getDuration() { return duration; }
    public boolean isDone() { return done; }
    public LocalDateTime getStart() { return start; }
    public void setStart(LocalDateTime s) { start = s; }
    public LocalDateTime getEnd() { return start == null ? null : start.plusMinutes(duration); }
    public boolean isOverdue() { return !done && deadline.isBefore(LocalDateTime.now()); }
    public boolean missesDeadline() { return start != null && getEnd().isAfter(deadline); }
    public String priorityName() { return priority == 3 ? "High" : priority == 2 ? "Medium" : "Low"; }
}
