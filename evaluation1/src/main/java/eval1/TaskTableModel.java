package eval1;

import javax.swing.table.AbstractTableModel;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** JTable adapter for task lists and generated schedule rows. */
public final class TaskTableModel extends AbstractTableModel {
    private static final String[] TASK_COLUMNS = {"ID", "Task", "Priority", "Deadline", "Duration", "Status"};
    private static final String[] SCHEDULE_COLUMNS = {"Start", "End", "Task", "Priority", "Duration", "Deadline"};
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DEADLINE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private List<Task> tasks = new ArrayList<>();
    private boolean scheduleMode;

    public void showTasks(Collection<Task> tasks) {
        scheduleMode = false;
        this.tasks = new ArrayList<>(tasks);
        fireTableStructureChanged();
    }

    public void showSchedule(Collection<Task> tasks) {
        scheduleMode = true;
        this.tasks = new ArrayList<>(tasks);
        fireTableStructureChanged();
    }

    public Task getTaskAt(int row) { return tasks.get(row); }
    public boolean isScheduleMode() { return scheduleMode; }
    @Override public int getRowCount() { return tasks.size(); }
    @Override public int getColumnCount() { return scheduleMode ? SCHEDULE_COLUMNS.length : TASK_COLUMNS.length; }
    @Override public String getColumnName(int column) { return (scheduleMode ? SCHEDULE_COLUMNS : TASK_COLUMNS)[column]; }

    @Override public Object getValueAt(int row, int column) {
        Task task = tasks.get(row);
        if (scheduleMode) {
            switch (column) {
                case 0: return task.getScheduledStart().format(CLOCK);
                case 1: return task.getScheduledEnd().format(CLOCK);
                case 2: return task.getTitle();
                case 3: return task.getPriority();
                case 4: return task.getDurationMinutes() + " min";
                case 5: return task.getDeadline().format(DEADLINE);
                default: return "";
            }
        }
        switch (column) {
            case 0: return task.getId();
            case 1: return task.getTitle();
            case 2: return task.getPriority();
            case 3: return task.getDeadline().format(DEADLINE);
            case 4: return task.getDurationMinutes() + " min";
            case 5: return task.isCompleted() ? "Completed" : task.isOverdue(java.time.LocalDateTime.now()) ? "Overdue" : "Pending";
            default: return "";
        }
    }
}
