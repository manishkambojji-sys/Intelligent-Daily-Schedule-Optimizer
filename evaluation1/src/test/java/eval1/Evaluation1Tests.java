package eval1;

import java.time.LocalDateTime;
import java.util.List;

/** Dependency-free regression checks; compile separately from the application sources. */
public final class Evaluation1Tests {
    private static int checks;

    public static void main(String[] args) {
        taskOperationsAndValidation();
        schedulingRules();
        System.out.println("Evaluation 1 tests passed: " + checks + " checks.");
    }

    private static void taskOperationsAndValidation() {
        TaskManager manager = new TaskManager();
        LocalDateTime now = LocalDateTime.of(2026, 12, 5, 10, 0);
        Task task = manager.addTask("Write report", Priority.HIGH, now.plusHours(2), 30);
        check(task.getId() == 1, "first task ID");
        check(manager.updateTask(task.getId(), "Updated report", Priority.MEDIUM, now.plusHours(3), 45), "update existing");
        check(task.getTitle().equals("Updated report") && task.getScheduledStart() == null, "update fields and clear prior slot");
        check(manager.markCompleted(task.getId()), "mark completed");
        check(task.isCompleted() && manager.getPendingTasks().isEmpty(), "completed task is not pending");
        check(manager.deleteTask(task.getId()) && manager.findTask(task.getId()) == null, "delete existing task");
        expectIllegal(() -> manager.addTask(" ", Priority.LOW, now, 10), "blank title rejected");
        expectIllegal(() -> manager.addTask("t".repeat(151), Priority.LOW, now, 10), "title length bound");
        expectIllegal(() -> manager.addTask("Too long", Priority.LOW, now, 721), "duration over limit rejected");
        check(manager.addTask("Next valid", Priority.LOW, now.plusDays(1), 1).getId() == 2, "failed add does not consume ID");
        check(!manager.updateTask(999, "Missing", Priority.LOW, now, 10), "update missing ID rejected");
        Task overdue = manager.addTask("Overdue", Priority.HIGH, now.minusMinutes(1), 10);
        check(manager.getOverdueTasks(now).contains(overdue), "overdue task filter");
        Task lowPriority = manager.addTask("Low priority", Priority.LOW, now.plusDays(1), 10);
        check(manager.getTasksSorted().get(0) == overdue, "priority sort order");
        check(manager.getTasksSorted().contains(lowPriority), "sort includes pending tasks");
    }

    private static void schedulingRules() {
        ScheduleGenerator generator = new ScheduleGenerator();
        LocalDateTime now = LocalDateTime.of(2026, 12, 5, 8, 0);
        Task first = task(1, "High task", Priority.HIGH, now.plusHours(10), 60);
        Task second = task(2, "Low task", Priority.LOW, now.plusHours(10), 30);
        ScheduleGenerator.Result day = generator.generate(List.of(second, first), now);
        check(day.getPlanDate().equals(now.toLocalDate()), "work before opening stays on same day");
        check(first.getScheduledStart().equals(now.toLocalDate().atTime(9, 0)), "schedule begins at opening");
        check(second.getScheduledStart().equals(now.toLocalDate().atTime(10, 10)), "break follows first task");
        check(first.getScheduledEnd().compareTo(second.getScheduledStart()) <= 0, "scheduled tasks do not overlap");

        LocalDateTime late = LocalDateTime.of(2026, 12, 5, 22, 15);
        Task tomorrow = task(3, "Tomorrow task", Priority.MEDIUM, late.plusDays(1).withHour(12), 45);
        ScheduleGenerator.Result nextDay = generator.generate(List.of(tomorrow), late);
        check(nextDay.getPlanDate().equals(late.toLocalDate().plusDays(1)), "after-hours plan rolls to next day");
        check(tomorrow.getScheduledStart().equals(late.toLocalDate().plusDays(1).atTime(9, 0)), "next day starts at 09:00");

        LocalDateTime exactClose = LocalDateTime.of(2026, 12, 5, 21, 0);
        ScheduleGenerator.Result closePlan = generator.generate(List.of(tomorrow), exactClose);
        check(closePlan.getPlanDate().equals(exactClose.toLocalDate().plusDays(1)), "exact closing time rolls to next day");
        Task impossible = task(4, "Past due", Priority.HIGH, late.minusHours(1), 20);
        ScheduleGenerator.Result rejected = generator.generate(List.of(impossible), late);
        check(rejected.getScheduled().isEmpty(), "past deadline not scheduled");
        check(rejected.getUnscheduled().get(0).contains("deadline"), "past deadline has explanation");
        Task completed = new Task(5, "Done", Priority.HIGH, late.plusHours(4), 20, true);
        check(generator.generate(List.of(completed), now).getScheduled().isEmpty(), "completed task excluded");
        check(generator.generate(List.of(), now).getScheduled().isEmpty(), "empty list supported");
    }

    private static Task task(int id, String title, Priority priority, LocalDateTime deadline, int duration) {
        return new Task(id, title, priority, deadline, duration);
    }

    private static void expectIllegal(Runnable action, String name) {
        try { action.run(); }
        catch (IllegalArgumentException expected) { check(true, name); return; }
        throw new AssertionError("Expected IllegalArgumentException: " + name);
    }

    private static void check(boolean condition, String name) {
        checks++;
        if (!condition) throw new AssertionError("Failed: " + name);
    }
}
