package scheduler.server;

import scheduler.dao.Dao;
import scheduler.model.Task;
import scheduler.model.UserSettings;
import scheduler.service.Scheduler;

import java.net.URI;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.security.SecureRandom;
import java.util.List;
import java.util.UUID;

/** Opt-in checks that write uniquely named fixtures only to scheduler_integration_dev. */
public final class DatabaseIntegrationTests {
    private static int checks;

    public static void main(String[] args) throws Exception {
        String url = System.getenv("DB_URL");
        if (!isIntegrationDatabase(url)) {
            throw new IllegalStateException("Refusing database test: DB_URL must target localhost/scheduler_integration_dev.");
        }
        if (System.getenv("DB_USER") == null || System.getenv("DB_USER").isBlank()
                || System.getenv("DB_PASS") == null || System.getenv("DB_PASS").isEmpty()) {
            throw new IllegalStateException("Set DB_USER and DB_PASS for the development database.");
        }

        Dao dao = new Dao();
        dao.verifyConnection();
        String unique = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String userA = "phase4a_" + unique;
        String userB = "phase4b_" + unique;
        char[] passwordA = randomPassword();
        char[] passwordB = randomPassword();
        char[] loginA = passwordA.clone();
        char[] loginB = passwordB.clone();
        int idA = dao.register(userA, passwordA);
        int idB = dao.register(userB, passwordB);
        check(dao.login(userA, loginA) == idA, "User A registration and login");
        check(dao.login(userB, loginB) == idB, "User B registration and login");

        LocalDateTime now = LocalDateTime.now().withSecond(0).withNano(0);
        LocalDateTime nextDay = LocalDate.now().plusDays(1).atTime(18, 0);
        check(dao.save(0, idA, "Phase 4 scheduled " + unique, 3, nextDay, 35), "create User A scheduled task");
        check(dao.save(0, idA, "Phase 4 deadline miss " + unique, 2, now.minusMinutes(1), 25), "create User A unplaced task");
        check(dao.save(0, idB, "Phase 4 User B " + unique, 2, nextDay, 20), "create User B task");

        Task taskA = findTitle(dao.list(idA), "Phase 4 scheduled " + unique);
        Task unplacedA = findTitle(dao.list(idA), "Phase 4 deadline miss " + unique);
        Task taskB = findTitle(dao.list(idB), "Phase 4 User B " + unique);
        check(taskA != null && unplacedA != null && taskB != null, "both accounts retrieve only their own test tasks");
        check(dao.list(idA).stream().noneMatch(task -> task.getId() == taskB.getId()), "User A task list excludes User B task");
        check(dao.get(taskB.getId(), idA) == null, "User A cannot retrieve User B task by ID");
        check(!dao.delete(taskB.getId(), idA), "User A cannot delete User B task");
        check(!dao.complete(taskB.getId(), idA), "User A cannot complete User B task");
        check(!dao.save(taskB.getId(), idA, "Cross-user edit " + unique, 1, nextDay, 20), "User A cannot edit User B task");

        Scheduler.Result planA = Server.reschedule(idA);
        Scheduler.Result planB = Server.reschedule(idB);
        check(findId(planA.getScheduled(), taskA.getId()) != null, "User A task is scheduled");
        check(findId(planB.getScheduled(), taskB.getId()) != null, "User B task is scheduled");
        check(planA.getScheduled().stream().allMatch(task -> task.getId() == taskA.getId()), "User A schedule contains only User A tasks");
        check(planB.getScheduled().stream().allMatch(task -> task.getId() == taskB.getId()), "User B schedule contains only User B tasks");
        check(planA.getUnscheduled().stream().anyMatch(reason -> reason.contains("deadline")), "unplaced deadline explanation generated");
        check(dao.loadLatestSchedule(idA, dao.list(idA), dao.getSettings(idA)) != null, "User A retrieves saved plan");
        check(dao.loadLatestSchedule(idB, dao.list(idA), dao.getSettings(idB)) == null, "User B cannot load a plan for User A task set");
        check(dao.loadLatestSchedule(idA, dao.list(idB), dao.getSettings(idA)) == null, "User A cannot load a plan for User B task set");

        // A fresh DAO instance models a new application process reading persisted rows.
        Dao afterRestart = new Dao();
        Scheduler.Result restored = afterRestart.loadLatestSchedule(idA, afterRestart.list(idA), afterRestart.getSettings(idA));
        check(restored != null, "saved plan reloads through a fresh DAO instance");
        Task restoredScheduled = findId(restored.getScheduled(), taskA.getId());
        Task originalScheduled = findId(planA.getScheduled(), taskA.getId());
        check(restoredScheduled != null && originalScheduled != null
                && restoredScheduled.getStart().equals(originalScheduled.getStart()), "saved slot survives repository reload");
        check(restored.getUnscheduled().equals(planA.getUnscheduled()), "unplaced-task explanation survives repository reload");

        UserSettings changed = new UserSettings(LocalTime.of(10, 0), LocalTime.of(19, 0), 15);
        dao.saveSettings(idA, changed);
        Server.reschedule(idA);
        Scheduler.Result afterSettings = afterRestart.loadLatestSchedule(idA, afterRestart.list(idA), afterRestart.getSettings(idA));
        check(afterSettings != null && afterSettings.getSettings().getWorkdayStart().equals(LocalTime.of(10, 0)), "settings change replaces the latest plan");

        check(dao.save(taskA.getId(), idA, taskA.getTitle(), taskA.getPriority(), taskA.getDeadline(), 50), "update task duration");
        Server.reschedule(idA);
        Scheduler.Result afterTaskChange = afterRestart.loadLatestSchedule(idA, afterRestart.list(idA), afterRestart.getSettings(idA));
        Task changedTask = afterTaskChange == null ? null : findId(afterTaskChange.getScheduled(), taskA.getId());
        check(changedTask != null && changedTask.getDuration() == 50, "task mutation replaces latest plan with updated task data");

        System.out.println("Database integration checks passed: " + checks + ". Unique test accounts and tasks remain in scheduler_integration_dev.");
    }

    static boolean isIntegrationDatabase(String url) {
        if (url == null || !url.startsWith("jdbc:mysql://")) return false;
        try {
            URI uri = URI.create(url.substring("jdbc:".length()));
            String host = uri.getHost();
            return ("localhost".equals(host) || "127.0.0.1".equals(host) || "::1".equals(host))
                    && "/scheduler_integration_dev".equals(uri.getPath());
        } catch (IllegalArgumentException malformed) { return false; }
    }

    private static Task findTitle(List<Task> tasks, String title) {
        for (Task task : tasks) if (task.getTitle().equals(title)) return task;
        return null;
    }

    private static Task findId(List<Task> tasks, int id) {
        for (Task task : tasks) if (task.getId() == id) return task;
        return null;
    }

    private static char[] randomPassword() {
        char[] alphabet = "abcdefghijkmnopqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789!@#$%".toCharArray();
        char[] password = new char[32];
        SecureRandom random = new SecureRandom();
        for (int i = 0; i < password.length; i++) password[i] = alphabet[random.nextInt(alphabet.length)];
        return password;
    }

    private static void check(boolean condition, String label) {
        checks++;
        if (!condition) throw new AssertionError("Failed: " + label);
    }
}
