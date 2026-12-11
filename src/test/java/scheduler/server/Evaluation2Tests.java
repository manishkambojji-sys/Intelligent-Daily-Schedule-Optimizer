package scheduler.server;

import scheduler.dao.DaoTests;
import scheduler.model.Task;
import scheduler.model.UserSettings;
import scheduler.service.Scheduler;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.net.URLEncoder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import com.sun.net.httpserver.HttpServer;

/** Dependency-free Evaluation 2 checks. Database flows require MySQL and Connector/J. */
public final class Evaluation2Tests {
    private static int checks;

    public static void main(String[] args) throws Exception {
        checks += DaoTests.runPasswordHashingChecks();
        taskValidationAndSearch();
        scheduleRules();
        manualMoveAndDescription();
        userScheduleSettings();
        evaluation1TaskViews();
        ownershipAndPendingChecks();
        requestParsing();
        safeDashboardRendering();
        httpSmokeTests();
        System.out.println("Evaluation 2 tests passed: " + checks + " checks.");
    }

    private static void taskValidationAndSearch() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 5, 8, 0);
        Task high = task(1, "Write REPORT", 3, now.plusHours(10), 60);
        Task low = task(2, "Read book", 1, now.plusHours(10), 30);
        check(Scheduler.search(List.of(high, low), "report").equals(List.of(high)), "case-insensitive search");
        check(Scheduler.search(List.of(high), null).size() == 1, "null search is all tasks");
        expectIllegal(() -> task(0, " ", 4, null, 0), "invalid task fields rejected");
        expectIllegal(() -> task(0, "Valid title", 2, now, 10), "non-positive task ID rejected");
        expectIllegal(() -> task(1, "x".repeat(151), 1, now, 1), "title bound matches schema");
    }

    private static void scheduleRules() {
        Scheduler.Result plan = Scheduler.generate(List.of(task(2, "Low", 1, LocalDateTime.of(2026, 12, 5, 17, 0), 30),
                task(1, "High", 3, LocalDateTime.of(2026, 12, 5, 17, 0), 60)), LocalDateTime.of(2026, 12, 5, 8, 0));
        List<Task> placed = plan.getScheduled();
        check(placed.size() == 2 && placed.get(0).getPriority() == 3, "priority order");
        check(placed.get(0).getStart().equals(LocalDateTime.of(2026, 12, 5, 9, 0)), "workday opening");
        check(placed.get(1).getStart().equals(LocalDateTime.of(2026, 12, 5, 10, 10)), "ten-minute break");
        check(!Scheduler.overlaps(placed.get(0), placed.get(1)), "no overlapping slots");

        LocalDateTime afterHours = LocalDateTime.of(2026, 12, 5, 22, 20);
        Task nextDay = task(3, "Tomorrow", 2, LocalDateTime.of(2026, 12, 6, 12, 0), 40);
        Scheduler.Result next = Scheduler.generate(List.of(nextDay), afterHours);
        check(next.getDate().equals(LocalDateTime.of(2026, 12, 6, 0, 0).toLocalDate()), "after-hours plan date rolls forward");
        check(nextDay.getStart().equals(LocalDateTime.of(2026, 12, 6, 9, 0)), "next-day opening");
        Task past = task(4, "Late", 3, afterHours.minusHours(1), 20);
        Scheduler.Result missed = Scheduler.generate(List.of(past), afterHours);
        check(missed.getScheduled().isEmpty(), "past-deadline task is not scheduled");
        check(missed.getUnscheduled().get(0).contains("deadline"), "unscheduled reason identifies deadline");
        check(Scheduler.generate(List.of(), afterHours).getScheduled().isEmpty(), "empty schedule");

        Task exactDeadline = task(5, "Exact fit", 3, LocalDateTime.of(2026, 12, 5, 9, 30), 30);
        Scheduler.Result exact = Scheduler.generate(List.of(exactDeadline), LocalDateTime.of(2026, 12, 5, 9, 0));
        check(exact.getScheduled().contains(exactDeadline), "task ending exactly at deadline is accepted");
        Task tooLate = task(6, "Outside work hours", 2, LocalDateTime.of(2026, 12, 5, 23, 0), 30);
        Scheduler.Result closing = Scheduler.generate(List.of(tooLate), LocalDateTime.of(2026, 12, 5, 20, 45));
        check(closing.getScheduled().isEmpty() && closing.getUnscheduled().get(0).contains("work window"), "task that exceeds 21:00 is rejected");
        Task conflictA = task(7, "A", 1, afterHours.plusDays(1), 30);
        Task conflictB = task(8, "B", 1, afterHours.plusDays(1), 30);
        conflictA.setStart(LocalDateTime.of(2026, 12, 6, 9, 0));
        conflictB.setStart(LocalDateTime.of(2026, 12, 6, 9, 20));
        check(Scheduler.overlaps(conflictA, conflictB), "overlap detector flags intersecting intervals");
        conflictB.setStart(LocalDateTime.of(2026, 12, 6, 9, 30));
        check(!Scheduler.overlaps(conflictA, conflictB), "back-to-back intervals do not overlap");
    }

    private static void evaluation1TaskViews() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 5, 12, 0);
        Task late = task(10, "Late work", 3, now.minusHours(1), 30);
        Task pending = task(11, "Future work", 2, now.plusDays(1), 30);
        Task done = new Task(12, "Finished", 1, now.plusDays(1), 15, true, null);
        List<Task> all = List.of(pending, late, done);
        check(Server.filterTasks(all, "", "pending", "all", "priority", now).equals(List.of(late, pending)),
                "pending view includes overdue incomplete tasks and sorts by priority");
        check(Server.filterTasks(all, "", "overdue", "all", "deadline", now).equals(List.of(late)), "overdue view filters by deadline");
        check(Server.filterTasks(all, "", "completed", "all", "deadline", now).equals(List.of(done)), "completed view filters completed tasks");
        check(Server.filterTasks(all, "future", "all", "2", "title", now).equals(List.of(pending)), "search, priority filter, and title sort work together");
        check(done.getCompletedAt() == null, "legacy completed task does not receive a fabricated completion date");
        LocalDateTime recorded = now.minusMinutes(5);
        Task recentlyDone = new Task(13, "Recorded completion", 2, now.plusDays(1), 10, true, null, recorded);
        check(recentlyDone.getCompletedAt().equals(recorded), "known completion date is preserved in the canonical task model");
    }

    private static void ownershipAndPendingChecks() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 5, 12, 0);
        Task overdue = task(30, "Overdue but pending", 2, now.minusMinutes(1), 15);
        Task future = task(31, "Future pending", 1, now.plusHours(2), 15);
        Task completed = new Task(32, "Already done", 1, now.plusHours(2), 15, true, null);
        List<Task> pending = Server.pendingTasks(List.of(overdue, future, completed));
        check(pending.equals(List.of(overdue, future)), "pending set includes overdue incomplete tasks and excludes completed tasks");
        check(Server.filterTasks(List.of(overdue, future, completed), "", "pending", "all", "deadline", now)
                .equals(List.of(overdue, future)), "Pending view consistently includes overdue incomplete tasks");
        check(Server.filterTasks(List.of(overdue, future, completed), "", "overdue", "all", "deadline", now)
                .equals(List.of(overdue)), "Overdue view is a subset of incomplete tasks");

        // Structural regression checks: all task and saved-plan reads/writes must carry owner predicates.
        checks += DaoTests.runOwnershipSqlCheck();
        check(Server.sessionExpired(100L, 100L) && !Server.sessionExpired(101L, 100L), "session expiry boundary is enforced");
        check(DatabaseIntegrationTests.isIntegrationDatabase("jdbc:mysql://127.0.0.1:3306/scheduler_integration_dev"),
                "integration harness accepts only the named local dev database");
        check(!DatabaseIntegrationTests.isIntegrationDatabase("jdbc:mysql://127.0.0.1:3306/scheduler_db"),
                "integration harness refuses the application database");
        check(!DatabaseIntegrationTests.isIntegrationDatabase("jdbc:mysql://example.invalid:3306/scheduler_integration_dev"),
                "integration harness refuses nonlocal databases");
        Task userATask = task(33, "A only", 3, now.plusHours(2), 20);
        Task userBTask = task(34, "B only", 1, now.plusHours(2), 20);
        Scheduler.Result userAPlan = Scheduler.generate(Server.pendingTasks(List.of(userATask)), now);
        check(userAPlan.getScheduled().stream().allMatch(task -> task.getId() == userATask.getId())
                        && userAPlan.getScheduled().stream().noneMatch(task -> task.getId() == userBTask.getId()),
                "schedule generation receives only the caller-scoped task set");
    }

    private static void userScheduleSettings() {
        UserSettings settings = new UserSettings(java.time.LocalTime.of(8, 30), java.time.LocalTime.NOON, 0);
        LocalDateTime now = LocalDateTime.of(2026, 12, 5, 7, 0);
        Task first = task(20, "Morning", 3, now.toLocalDate().atTime(12, 0), 90);
        Task second = task(21, "Next", 2, now.toLocalDate().atTime(12, 0), 60);
        Scheduler.Result result = Scheduler.generate(List.of(first, second), now, settings);
        check(result.getDate().equals(now.toLocalDate()), "custom plan uses current date");
        check(first.getStart().equals(now.toLocalDate().atTime(8, 30)), "custom workday opening is respected");
        check(second.getStart().equals(now.toLocalDate().atTime(10, 0)), "zero-minute custom break is respected");
        check(result.getSettings().getWorkdayEnd().equals(java.time.LocalTime.NOON), "generated result retains the user's window");
        Scheduler.Result regenerated = Scheduler.generate(List.of(first, second), now, settings);
        check(regenerated.getScheduled().get(0).getStart().equals(first.getStart())
                        && regenerated.getScheduled().get(1).getStart().equals(second.getStart()),
                "regenerating an identical plan is deterministic");
        UserSettings secondUser = new UserSettings(java.time.LocalTime.of(10, 15), java.time.LocalTime.of(18, 0), 20);
        Task otherUserTask = task(22, "Other user's work", 2, now.toLocalDate().atTime(18, 0), 30);
        Scheduler.Result otherUserPlan = Scheduler.generate(List.of(otherUserTask), now, secondUser);
        check(otherUserTask.getStart().equals(now.toLocalDate().atTime(10, 15)), "different user settings produce a separate workday plan");
        expectIllegal(() -> new UserSettings(java.time.LocalTime.NOON, java.time.LocalTime.of(11, 0), 10), "invalid custom workday rejected");
        expectIllegal(() -> new UserSettings(java.time.LocalTime.of(9, 0), java.time.LocalTime.of(10, 0), 121), "break range validated");
    }

    private static void requestParsing() {
        Map<String, String> parsed = Server.params("q=hello+world&tag=%3Cscript%3E");
        check(parsed.get("q").equals("hello world"), "form space parsing");
        check(parsed.get("tag").equals("<script>"), "form percent decoding");
        expectIllegal(() -> Server.params("id=1&id=2"), "duplicate fields rejected");
        expectIllegal(() -> Server.params("%XX=x"), "malformed encoding rejected");
    }

    private static void safeDashboardRendering() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 5, 8, 0);
        Task task = task(7, "<script>alert('x')</script>", 3, now.plusHours(5), 30);
        String table = Server.taskTable(List.of(task), "csrf-token");
        check(!table.contains("<script>") && table.contains("&lt;script&gt;"), "task title escaped in HTML table");
        Scheduler.Result plan = Scheduler.generate(List.of(task), now);
        String schedule = Server.scheduleView(plan);
        check(schedule.contains("timeline-block p3 start-1 span-1"), "schedule uses safe CSS classes for timeline bars");
        check(schedule.contains("09:00") && schedule.contains("09:30"), "schedule renders start and end times");
    }

    private static void httpSmokeTests() throws Exception {
        ExecutorService workers = Executors.newFixedThreadPool(2);
        HttpServer server = Server.createServer(new InetSocketAddress("127.0.0.1", 0), workers);
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            HttpClient client = HttpClient.newHttpClient();
            HttpResponse<String> login = client.send(HttpRequest.newBuilder(URI.create(base + "/login")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            check(login.statusCode() == 200 && login.body().contains("Welcome back"), "login page served over HTTP");
            String cookie = login.headers().firstValue("set-cookie").orElse("");
            check(cookie.contains("HttpOnly") && cookie.contains("SameSite=Strict"), "session cookie flags");
            check(login.headers().firstValue("content-security-policy").orElse("").contains("frame-ancestors 'none'"), "security response headers");
            Matcher csrfToken = Pattern.compile("name=csrf value='([^']+)'").matcher(login.body());
            check(csrfToken.find(), "login page carries a CSRF token matching its session cookie");
            HttpResponse<String> css = client.send(HttpRequest.newBuilder(URI.create(base + "/style.css")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            check(css.statusCode() == 200 && css.body().contains("--bg:#0b1120"), "premium stylesheet served");
            HttpResponse<String> protectedPost = client.send(HttpRequest.newBuilder(URI.create(base + "/login"))
                    .header("Cookie", cookie.split(";", 2)[0])
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("username=demo&password=correct%20horse")).build(),
                    HttpResponse.BodyHandlers.ofString());
            check(protectedPost.statusCode() == 403, "CSRF token required on authentication POST");
            String body = "csrf=" + URLEncoder.encode(csrfToken.group(1), StandardCharsets.UTF_8);
            HttpResponse<String> validTokenPost = client.send(HttpRequest.newBuilder(URI.create(base + "/logout"))
                    .header("Cookie", cookie.split(";", 2)[0])
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            check(validTokenPost.statusCode() == 303 && validTokenPost.headers().firstValue("location").orElse("").equals("/login"),
                    "matching session token passes CSRF guard");
            HttpResponse<String> dashboard = client.send(HttpRequest.newBuilder(URI.create(base + "/dashboard")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            check(dashboard.statusCode() == 303 && dashboard.headers().firstValue("location").orElse("").equals("/login"),
                    "unauthenticated dashboard redirects to login");
        } finally {
            server.stop(0);
            workers.shutdownNow();
        }
    }

    private static void manualMoveAndDescription() {
        LocalDateTime now = LocalDateTime.of(2030, 1, 7, 8, 0);
        Task a = task(1, "A", 3, now.plusDays(1), 60);
        Task b = task(2, "B", 2, now.plusDays(1), 30);
        Task tight = task(3, "Tight", 1, now.plusHours(2), 30);
        Scheduler.Result plan = Scheduler.generate(List.of(a, b, tight), now);
        // A 09:00-10:00, B 10:10-10:40 (Tight cannot meet its 10:00 deadline).
        check(Scheduler.validateMove(plan, b, LocalDateTime.of(2030, 1, 7, 14, 0)) == null, "move to a free slot is allowed");
        check(Scheduler.validateMove(plan, b, LocalDateTime.of(2030, 1, 7, 9, 30)).contains("conflict"), "move onto another task is a conflict");
        check(Scheduler.validateMove(plan, b, LocalDateTime.of(2030, 1, 7, 8, 0)).contains("work window"), "move before the work window is rejected");
        check(Scheduler.validateMove(plan, b, LocalDateTime.of(2030, 1, 7, 20, 45)).contains("work window"), "move past the work window end is rejected");
        check(Scheduler.validateMove(plan, b, LocalDateTime.of(2030, 1, 8, 10, 0)).contains("plan date"), "move to another day is rejected");
        check(Scheduler.validateMove(plan, a, LocalDateTime.of(2030, 1, 7, 10, 0)).contains("conflict") == true, "adjacent overlap detected for a longer task");
        Task d = new Task(9, "Docs", "Bring ID card", 2, now.plusDays(1), 20, false, null, null);
        check(d.getDescription().equals("Bring ID card") && task(10, "X", 1, now.plusDays(1), 5).getDescription().isEmpty(), "task description stored and defaults to empty");
        expectIllegal(() -> new Task(11, "Long", "x".repeat(501), 2, now.plusDays(1), 20, false, null, null), "description over 500 characters rejected");
    }

    private static Task task(int id, String title, int priority, LocalDateTime deadline, int duration) {
        return new Task(id, title, priority, deadline, duration, false, null);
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
