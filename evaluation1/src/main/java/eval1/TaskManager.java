package eval1;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Owns the in-memory task collection and provides task operations. */
public class TaskManager {
    private final ArrayList<Task> tasks = new ArrayList<>();
    private int nextId = 1;

    public Task addTask(String title, Priority priority, LocalDateTime deadline, int durationMinutes) {
        Task task = new Task(nextId, title, priority, deadline, durationMinutes);
        tasks.add(task);
        nextId++;
        return task;
    }

    public boolean updateTask(int id, String title, Priority priority, LocalDateTime deadline, int durationMinutes) {
        Task task = findTask(id);
        if (task == null) return false;
        task.update(title, priority, deadline, durationMinutes);
        return true;
    }

    public boolean deleteTask(int id) { return tasks.removeIf(task -> task.getId() == id); }

    public boolean markCompleted(int id) {
        Task task = findTask(id);
        if (task == null) return false;
        task.markCompleted();
        return true;
    }

    public Task findTask(int id) {
        for (Task task : tasks) if (task.getId() == id) return task;
        return null;
    }

    public List<Task> getAllTasks() { return new ArrayList<>(tasks); }

    public List<Task> getPendingTasks() {
        ArrayList<Task> result = new ArrayList<>();
        for (Task task : tasks) if (!task.isCompleted()) result.add(task);
        return result;
    }

    public List<Task> getOverdueTasks(LocalDateTime now) {
        ArrayList<Task> result = new ArrayList<>();
        for (Task task : tasks) if (task.isOverdue(now)) result.add(task);
        return result;
    }

    public List<Task> getTasksSorted() {
        List<Task> result = getPendingTasks();
        result.sort(Comparator.comparingInt((Task task) -> task.getPriority().getRank()).reversed()
                .thenComparing(Task::getDeadline)
                .thenComparingInt(Task::getDurationMinutes));
        return result;
    }
}
