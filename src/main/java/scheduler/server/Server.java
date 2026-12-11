package scheduler.server;

import scheduler.dao.Dao;
import scheduler.model.Task;
import scheduler.model.UserSettings;
import scheduler.service.Scheduler;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Evaluation 2 HTTP application. It remains independent of the Evaluation 1 Swing launcher. */
public final class Server {
    private static final Logger LOG = Logger.getLogger(Server.class.getName());
    private static final Map<String, Session> SESSIONS = new ConcurrentHashMap<>();
    private static final Dao DAO = new Dao();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final AtomicLong REQUESTS = new AtomicLong();
    private static final long SESSION_TTL_MILLIS = 30 * 60 * 1000L;
    private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("dd MMM, HH:mm");
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter INPUT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");

    private Server() { }

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(env("PORT", "8080"));
        InetAddress bindAddress = InetAddress.getByName(env("BIND_ADDRESS", "127.0.0.1"));
        try {
            DAO.verifyConnection();
        } catch (SQLException unavailable) {
            System.err.println("Evaluation 2 cannot connect to MySQL. Check Connector/J, DB_URL, DB_USER, DB_PASS, and the database service.");
            System.exit(2);
        }
        ExecutorService workers = Executors.newFixedThreadPool(8);
        HttpServer server = createServer(new InetSocketAddress(bindAddress, port), workers);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { server.stop(1); workers.shutdownNow(); }));
        server.start();
        System.out.println("Evaluation 2 server running at http://" + bindAddress.getHostAddress() + ":" + port);
    }

    static HttpServer createServer(InetSocketAddress address, java.util.concurrent.Executor executor) throws IOException {
        HttpServer server = HttpServer.create(address, 0);
        server.createContext("/", Server::handle);
        server.setExecutor(executor);
        return server;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static final class Session {
        final int userId;
        final String csrf;
        volatile long expiresAt;
        Session(int userId, String csrf) { this.userId = userId; this.csrf = csrf; touch(); }
        void touch() { expiresAt = System.currentTimeMillis() + SESSION_TTL_MILLIS; }
    }

    private static String token() {
        byte[] bytes = new byte[32]; RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sessionId(HttpExchange exchange) {
        String cookie = exchange.getRequestHeaders().getFirst("Cookie");
        if (cookie != null) for (String part : cookie.split(";\\s*")) if (part.startsWith("sid=")) return part.substring(4);
        return null;
    }

    private static Session session(HttpExchange exchange) {
        String id = sessionId(exchange);
        Session value = id == null ? null : SESSIONS.get(id);
        if (value != null && sessionExpired(value.expiresAt, System.currentTimeMillis())) {
            SESSIONS.remove(id, value); value = null;
        }
        if (value != null) value.touch();
        if (REQUESTS.incrementAndGet() % 64 == 0) {
            long now = System.currentTimeMillis();
            SESSIONS.entrySet().removeIf(entry -> entry.getValue().expiresAt <= now);
        }
        return value;
    }

    static boolean sessionExpired(long expiresAt, long now) { return expiresAt <= now; }

    private static void createSession(HttpExchange exchange, int userId) {
        String id = UUID.randomUUID().toString();
        Session session = new Session(userId, token());
        SESSIONS.put(id, session);
        String cookie = "sid=" + id + "; Path=/; Max-Age=1800; HttpOnly; SameSite=Strict";
        if (Boolean.parseBoolean(System.getenv("COOKIE_SECURE"))) cookie += "; Secure";
        exchange.getResponseHeaders().add("Set-Cookie", cookie);
        exchange.setAttribute("session", session);
    }

    private static void expireSession(HttpExchange exchange) {
        String id = sessionId(exchange);
        if (id != null) SESSIONS.remove(id);
        exchange.getResponseHeaders().add("Set-Cookie", "sid=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict");
    }

    private static String esc(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    static Map<String, String> params(String encoded) {
        Map<String, String> values = new HashMap<>();
        if (encoded == null || encoded.isEmpty()) return values;
        try {
            for (String pair : encoded.split("&")) {
                String[] parts = pair.split("=", 2);
                String key = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
                String value = parts.length == 1 ? "" : URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
                if (values.putIfAbsent(key, value) != null) throw new IllegalArgumentException("Repeated form field.");
            }
        } catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("Invalid form encoding."); }
        return values;
    }

    private static Map<String, String> form(HttpExchange exchange) throws IOException {
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.toLowerCase(Locale.ROOT).startsWith("application/x-www-form-urlencoded"))
            throw new IllegalArgumentException("Expected a URL-encoded form.");
        byte[] bytes = exchange.getRequestBody().readNBytes(65_537);
        if (bytes.length > 65_536) throw new IllegalArgumentException("Form is too large.");
        return params(new String(bytes, StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType + "; charset=utf-8");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponseHeaders().set("Referrer-Policy", "same-origin");
        exchange.getResponseHeaders().set("Content-Security-Policy", "default-src 'self'; style-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) { out.write(bytes); }
    }

    private static void redirect(HttpExchange exchange, String location) throws IOException {
        exchange.getResponseHeaders().set("Location", location);
        exchange.sendResponseHeaders(303, -1);
        exchange.close();
    }

    private static String page(String title, String body, Session session) {
        return "<!doctype html><html lang=en><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<title>" + esc(title) + " · Daily Optimizer</title><link rel=stylesheet href=/style.css></head><body>"
                + "<header class=topbar><a class=brand href='/dashboard'><span class=brand-mark>DS</span><span>Daily<span class=brand-light>Optimizer</span></span></a>"
                + (session.userId > 0 ? "<form method=post action=/logout><input type=hidden name=csrf value='" + esc(session.csrf)
                        + "'><button class=ghost>Log out</button></form>" : "") + "</header><main>" + body + "</main></body></html>";
    }

    private static String authPage(String kind, String csrf, String error) {
        boolean login = kind.equals("login");
        return "<section class=auth-shell><section class='auth-card card'><p class=eyebrow>EVALUATION 2 · SECURE WORKSPACE</p><h1>"
                + (login ? "Welcome back" : "Create your workspace") + "</h1><p class=muted>Plan your day with clear priorities and realistic deadlines.</p>"
                + (error == null ? "" : "<div class=alert>" + esc(error) + "</div>")
                + "<form method=post action=/" + kind + "><input type=hidden name=csrf value='" + esc(csrf) + "'>"
                + "<label>Username<input name=username required minlength=3 maxlength=50 autocomplete=username></label>"
                + "<label>Password<input type=password name=password required " + (login ? "" : "minlength=8") + " maxlength=256 autocomplete='" + (login ? "current-password" : "new-password") + "'></label>"
                + "<button class=primary>" + (login ? "Log in" : "Create account") + "</button></form><p class=muted>"
                + (login ? "New here? <a href=/register>Create an account</a>" : "Already registered? <a href=/login>Log in</a>")
                + "</p></section></section>";
    }

    private static String taskForm(Task task, String csrf) {
        boolean edit = task != null;
        String deadline = edit ? task.getDeadline().format(INPUT) : LocalDateTime.now().plusDays(1).withHour(17).withMinute(0).withSecond(0).withNano(0).format(INPUT);
        int priority = edit ? task.getPriority() : 2;
        return "<form class='task-form card' method=post action='" + (edit ? "/update" : "/add") + "'>"
                + "<input type=hidden name=csrf value='" + esc(csrf) + "'>" + (edit ? "<input type=hidden name=id value='" + task.getId() + "'>" : "")
                + "<label>Task title<input name=title required maxlength=150 value='" + (edit ? esc(task.getTitle()) : "") + "' placeholder='e.g. Finish lab report'></label>"
                + "<label>Description<textarea name=description maxlength=500 rows=2 placeholder='Optional details'>" + (edit ? esc(task.getDescription()) : "") + "</textarea></label>"
                + "<label>Priority<select name=priority><option value=3" + (priority == 3 ? " selected" : "") + ">High</option><option value=2" + (priority == 2 ? " selected" : "") + ">Medium</option><option value=1" + (priority == 1 ? " selected" : "") + ">Low</option></select></label>"
                + "<label>Deadline<input type=datetime-local name=deadline required value='" + esc(deadline) + "'></label>"
                + "<label>Duration · minutes<input type=number name=duration min=1 max=720 required value='" + (edit ? task.getDuration() : 30) + "'></label>"
                + "<button class=primary>" + (edit ? "Save changes" : "Add task") + "</button></form>";
    }

    private static String settingsForm(UserSettings settings, String csrf) {
        return "<section class=hero><div><p class=eyebrow>PERSONALIZE YOUR PLAN</p><h1>Schedule settings</h1><p class=muted>Choose the hours and break used by your daily optimizer.</p></div></section>"
                + "<section class=card><form class=task-form method=post action=/settings><input type=hidden name=csrf value='" + esc(csrf) + "'>"
                + "<label>Workday starts<input type=time name=workday_start required value='" + settings.getWorkdayStart() + "'></label>"
                + "<label>Workday ends<input type=time name=workday_end required value='" + settings.getWorkdayEnd() + "'></label>"
                + "<label>Break · minutes<input type=number name=break_minutes min=0 max=120 required value='" + settings.getBreakMinutes() + "'></label>"
                + "<button class=primary>Save schedule settings</button></form></section>";
    }

    private static String stats(List<Task> tasks) {
        int completed = 0, overdue = 0, high = 0, plannedMinutes = 0;
        LocalDateTime now = LocalDateTime.now();
        for (Task task : tasks) {
            if (task.isDone()) completed++;
            else {
                if (task.isOverdue(now)) overdue++;
                if (task.getPriority() == 3) high++;
                if (task.getStart() != null) plannedMinutes += task.getDuration();
            }
        }
        int percent = tasks.isEmpty() ? 0 : completed * 100 / tasks.size();
        return "<section class=stats><article class=stat><span>Total tasks</span><strong>" + tasks.size() + "</strong><small>All your commitments</small></article>"
                + "<article class=stat><span>Completed</span><strong>" + completed + "</strong><small>" + percent + "% completion</small></article>"
                + "<article class=stat><span>Pending</span><strong>" + (tasks.size() - completed) + "</strong><small>" + high + " high priority</small></article>"
                + "<article class='stat stat-danger'><span>Overdue</span><strong>" + overdue + "</strong><small>Planned time " + (plannedMinutes / 60) + "h " + (plannedMinutes % 60) + "m</small></article></section>";
    }

    private static String dashboard(int userId, String csrf, Map<String, String> query, Scheduler.Result plan) throws SQLException {
        List<Task> all = DAO.list(userId);
        String search = query.getOrDefault("q", "").trim();
        String status = query.getOrDefault("status", "all");
        String priority = query.getOrDefault("priority", "all");
        String sort = query.getOrDefault("sort", "deadline");
        List<Task> visible = filterTasks(all, search, status, priority, sort, LocalDateTime.now());
        String view = query.getOrDefault("view", "dashboard");
        String activeNav = view.equals("dashboard") ? query.getOrDefault("status", "dashboard") : view;
        StringBuilder body = new StringBuilder("<section class=hero><div><p class=eyebrow>YOUR DAY, IN FOCUS</p><h1>Make room for what matters.</h1><p class=muted>Prioritize work, protect deadlines, and keep a realistic daily plan.</p></div><div class=hero-date>")
                .append(LocalDate.now()).append("<small>Today</small></div></section><div class=dashboard-shell>")
                .append(nav(csrf, activeNav)).append("<div class=dashboard-content>").append(stats(all));
        if (view.equals("schedule")) {
            body.append(scheduleView(plan));
        } else if (view.equals("summary")) {
            body.append(summaryView(all, plan));
        } else {
            body.append("<section class=card><div class=section-heading><div><p class=eyebrow>QUICK CAPTURE</p><h2>Add a task</h2></div><span class=muted>Stored securely in your account</span></div>")
                    .append(taskForm(null, csrf)).append("</section>")
                    .append("<section class=card><div class=section-heading><div><p class=eyebrow>YOUR WORKLOAD</p><h2>Tasks</h2></div><form class=inline method=post action=/regenerate><input type=hidden name=csrf value='")
                    .append(esc(csrf)).append("'><button class=secondary>Generate schedule</button></form></div>")
                    .append(filterForm(search, status, priority, sort)).append(taskTable(visible, csrf)).append("</section>")
                    .append(upcoming(all, LocalDateTime.now()));
        }
        body.append("</div></div>");
        return page("Dashboard", body.toString(), new Session(userId, csrf));
    }

    static List<Task> filterTasks(List<Task> all, String search, String status, String priority, String sort, LocalDateTime now) {
        List<Task> visible = new ArrayList<>();
        String normalizedSearch = search == null ? "" : search.toLowerCase(Locale.ROOT);
        for (Task task : all) {
            if (!task.getTitle().toLowerCase(Locale.ROOT).contains(normalizedSearch)) continue;
            if (priority != null && priority.matches("[1-3]") && task.getPriority() != Integer.parseInt(priority)) continue;
            // Evaluation 1 defines pending as every incomplete task, including overdue work.
            if ("pending".equals(status) && task.isDone()) continue;
            if ("completed".equals(status) && !task.isDone()) continue;
            if ("overdue".equals(status) && !task.isOverdue(now)) continue;
            visible.add(task);
        }
        Comparator<Task> comparator = switch (sort == null ? "deadline" : sort) {
            case "priority" -> Scheduler.RULE;
            case "duration" -> Comparator.comparingInt(Task::getDuration).thenComparing(Task::getDeadline);
            case "title" -> Comparator.comparing(task -> task.getTitle().toLowerCase(Locale.ROOT));
            default -> Comparator.comparing(Task::getDeadline);
        };
        visible.sort(comparator);
        return visible;
    }

    private static String nav(String csrf, String active) {
        return "<nav class=app-nav><p class=nav-heading>WORKSPACE</p>"
                + navLink("Overview", "/dashboard", active.equals("dashboard"))
                + navLink("All tasks", "/dashboard?status=all", active.equals("all"))
                + navLink("Pending", "/dashboard?status=pending", active.equals("pending"))
                + navLink("Completed", "/dashboard?status=completed", active.equals("completed"))
                + navLink("Overdue", "/dashboard?status=overdue", active.equals("overdue"))
                + "<p class=nav-heading nav-spacer>PLAN</p>"
                + navLink("Daily schedule", "/dashboard?view=schedule", active.equals("schedule"))
                + navLink("Daily summary", "/dashboard?view=summary", active.equals("summary"))
                + navLink("Settings", "/settings", active.equals("settings")) + "</nav>";
    }

    private static String navLink(String label, String href, boolean active) {
        return "<a class='nav-link" + (active ? " active" : "") + "' href='" + href + "'>" + esc(label) + "</a>";
    }

    private static String filterForm(String q, String status, String priority, String sort) {
        StringBuilder html = new StringBuilder("<form class=filters method=get action=/dashboard><input type=hidden name=view value=dashboard><label class=search-label>Search<input name=q value='")
                .append(esc(q)).append("' placeholder='Search task titles'></label><label>Status<select name=status>");
        String[][] statuses = {{"all", "All statuses"}, {"pending", "Pending"}, {"completed", "Completed"}, {"overdue", "Overdue"}};
        for (String[] option : statuses) html.append("<option value='").append(option[0]).append("'").append(status.equals(option[0]) ? " selected" : "").append(">").append(option[1]).append("</option>");
        html.append("</select></label><label>Priority<select name=priority>");
        String[][] priorities = {{"all", "All priorities"}, {"3", "High"}, {"2", "Medium"}, {"1", "Low"}};
        for (String[] option : priorities) html.append("<option value='").append(option[0]).append("'").append(priority.equals(option[0]) ? " selected" : "").append(">").append(option[1]).append("</option>");
        html.append("</select></label><label>Sort by<select name=sort>");
        String[][] sorts = {{"deadline", "Deadline"}, {"priority", "Priority"}, {"duration", "Duration"}, {"title", "Task name"}};
        for (String[] option : sorts) html.append("<option value='").append(option[0]).append("'").append(sort.equals(option[0]) ? " selected" : "").append(">").append(option[1]).append("</option>");
        return html.append("</select></label><button class=secondary>Apply</button></form>").toString();
    }

    static String taskTable(List<Task> tasks, String csrf) {
        if (tasks.isEmpty()) return "<div class=empty-state><strong>No matching tasks</strong><p>Add a task or change the filters to see your workload.</p></div>";
        StringBuilder html = new StringBuilder("<div class=table-wrap><table><thead><tr><th>Task</th><th>Priority</th><th>Deadline</th><th>Duration</th><th>Status</th><th>Actions</th></tr></thead><tbody>");
        for (Task task : tasks) {
            String status = task.isDone() ? "Completed" : task.isOverdue() ? "Overdue" : task.getStart() == null ? "Unscheduled" : "Scheduled";
            html.append("<tr><td><strong>").append(esc(task.getTitle())).append("</strong><small>#").append(task.getId())
                    .append(task.getDescription().isEmpty() ? "" : " · " + esc(task.getDescription())).append("</small></td><td><span class='priority p")
                    .append(task.getPriority()).append("'>").append(task.priorityName()).append("</span></td><td>").append(DISPLAY.format(task.getDeadline()))
                    .append("</td><td>").append(task.getDuration()).append(" min</td><td><span class='status s").append(status.toLowerCase(Locale.ROOT)).append("'>").append(status)
                    .append("</span></td><td class=actions><a class=icon-button href='/edit?id=").append(task.getId()).append("'>Edit</a>");
            if (!task.isDone()) html.append(postButton("/complete", task.getId(), csrf, "Complete", "secondary"));
            html.append("<a class='icon-button danger-text' href='/confirm-delete?id=").append(task.getId()).append("'>Delete</a></td></tr>");
        }
        return html.append("</tbody></table></div>").toString();
    }

    private static String postButton(String action, int id, String csrf, String text, String css) {
        return "<form method=post action='" + action + "'><input type=hidden name=csrf value='" + esc(csrf) + "'><input type=hidden name=id value='" + id
                + "'><button class='icon-button " + css + "'>" + text + "</button></form>";
    }

    static String scheduleView(Scheduler.Result plan) { return scheduleView(plan, null); }

    static String scheduleView(Scheduler.Result plan, String csrf) {
        StringBuilder html = new StringBuilder("<section class=card><div class=section-heading><div><p class=eyebrow>TIME-BLOCKED PLAN</p><h2>Schedule · ")
                .append(plan.getDate()).append("</h2></div><span class=muted>")
                .append(plan.getSettings().getWorkdayStart()).append("–").append(plan.getSettings().getWorkdayEnd())
                .append(" · ").append(plan.getSettings().getBreakMinutes()).append("-minute breaks</span></div>");
        if (plan.getScheduled().isEmpty()) html.append("<div class='empty-state'><strong>No tasks scheduled</strong><p>There are no pending tasks that fit the plan and their deadlines.</p></div>");
        else {
            html.append("<div class=schedule-list>");
            for (Task task : plan.getScheduled()) {
                long windowMinutes = java.time.Duration.between(plan.getSettings().getWorkdayStart(), plan.getSettings().getWorkdayEnd()).toMinutes();
                long start = java.time.Duration.between(plan.getSettings().getWorkdayStart(), task.getStart().toLocalTime()).toMinutes();
                int startColumn = (int) Math.min(12, start * 12 / windowMinutes + 1);
                int spanColumns = Math.min(13 - startColumn, Math.max(1, (int) ((task.getDuration() * 12L + windowMinutes - 1) / windowMinutes)));
                html.append("<article class=schedule-item><div class=time-range>").append(CLOCK.format(task.getStart())).append("<span>to</span>").append(CLOCK.format(task.getEnd()))
                        .append("</div><div class=timeline-track><span class='timeline-block p").append(task.getPriority()).append(" start-")
                        .append(startColumn).append(" span-").append(spanColumns).append("'>").append(esc(task.getTitle())).append("</span></div><span class='priority p")
                        .append(task.getPriority()).append("'>").append(task.priorityName()).append("</span>");
                if (csrf != null) html.append("<form class=inline method=post action=/move><input type=hidden name=csrf value='").append(esc(csrf))
                        .append("'><input type=hidden name=id value='").append(task.getId()).append("'><label>Move to<input type=datetime-local name=start required value='")
                        .append(task.getStart().format(INPUT)).append("'></label><button class='icon-button secondary'>Move</button></form>");
                html.append("</article>");
            }
            html.append("</div>");
        }
        if (!plan.getUnscheduled().isEmpty()) {
            html.append("<div class=alert><strong>Not scheduled</strong><ul>");
            for (String reason : plan.getUnscheduled()) html.append("<li>").append(esc(reason)).append("</li>");
            html.append("</ul></div>");
        }
        return html.append("</section>").toString();
    }

    private static String summaryView(List<Task> tasks, Scheduler.Result plan) {
        int done = 0, overdue = 0, high = 0, completedToday = 0, completedThisWeek = 0, unknownCompletionDates = 0;
        LocalDateTime now = LocalDateTime.now();
        LocalDate weekStart = now.toLocalDate().with(java.time.DayOfWeek.MONDAY);
        for (Task task : tasks) {
            if (task.isDone()) done++;
            if (task.isOverdue(now)) overdue++;
            if (!task.isDone() && task.getPriority() == 3) high++;
            if (task.isDone()) {
                if (task.getCompletedAt() == null) unknownCompletionDates++;
                else {
                    LocalDate completedDate = task.getCompletedAt().toLocalDate();
                    if (completedDate.equals(now.toLocalDate())) completedToday++;
                    if (!completedDate.isBefore(weekStart) && !completedDate.isAfter(now.toLocalDate())) completedThisWeek++;
                }
            }
        }
        int percent = tasks.isEmpty() ? 0 : done * 100 / tasks.size();
        return "<section class=card><p class=eyebrow>DAILY SUMMARY · " + LocalDate.now() + "</p><h2>Progress at a glance</h2><div class=summary-grid>"
                + summaryTile("Completion", percent + "%", done + " of " + tasks.size() + " tasks") + summaryTile("Overdue", String.valueOf(overdue), "Incomplete tasks past deadline")
                + summaryTile("High priority", String.valueOf(high), "Pending work items") + summaryTile("Scheduled tasks", String.valueOf(plan.getScheduled().size()), plan.getDate() + " · " + plan.getUnscheduled().size() + " unscheduled")
                + summaryTile("Planned time", plannedTime(plan), "Duration of tasks in this saved plan")
                + summaryTile("Completed today", String.valueOf(completedToday), "Based on recorded completion times")
                + summaryTile("Completed this week", String.valueOf(completedThisWeek), "Monday through today")
                + (unknownCompletionDates == 0 ? "" : "<p class=muted>" + unknownCompletionDates + " legacy completed task(s) have no recorded completion date.</p>")
                + "</div></section>" + scheduleView(plan);
    }

    private static String summaryTile(String name, String value, String caption) {
        return "<article class=summary-tile><span>" + esc(name) + "</span><strong>" + esc(value) + "</strong><small>" + esc(caption) + "</small></article>";
    }

    private static String plannedTime(Scheduler.Result plan) {
        int minutes = 0;
        for (Task task : plan.getScheduled()) minutes += task.getDuration();
        return (minutes / 60) + "h " + (minutes % 60) + "m";
    }

    private static String upcoming(List<Task> tasks, LocalDateTime now) {
        List<Task> upcoming = new ArrayList<>();
        for (Task task : tasks) if (!task.isDone() && task.getDeadline().isAfter(now) && !task.isOverdue(now)) upcoming.add(task);
        upcoming.sort(Comparator.comparing(Task::getDeadline));
        StringBuilder html = new StringBuilder("<section class=card><div class=section-heading><div><p class=eyebrow>COMING UP</p><h2>Upcoming deadlines</h2></div></div>");
        if (upcoming.isEmpty()) html.append("<div class=empty-state compact>Nothing due next. You have breathing room.</div>");
        else for (Task task : upcoming.subList(0, Math.min(4, upcoming.size())))
            html.append("<div class=upcoming-row><span class='priority p").append(task.getPriority()).append("'>").append(task.priorityName()).append("</span><strong>")
                    .append(esc(task.getTitle())).append("</strong><time>").append(DISPLAY.format(task.getDeadline())).append("</time></div>");
        return html.append("</section>").toString();
    }

    private static String editPage(Task task, Session session) {
        return page("Edit task", "<section class=hero><div><p class=eyebrow>UPDATE TASK</p><h1>Adjust the details.</h1></div></section>"
                + taskForm(task, session.csrf) + "<a class=back href=/dashboard>← Back to overview</a>", session);
    }

    private static String navToAuth(String csrf, String kind, String error) {
        return authPage(kind, csrf, error);
    }

    private static void handle(HttpExchange exchange) {
        try {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if (path.equals("/style.css")) {
                if (!method.equals("GET")) { send(exchange, 405, "text/plain", "Method not allowed."); return; }
                try (var stylesheet = Server.class.getResourceAsStream("/web/style.css")) {
                    if (stylesheet == null) throw new IOException("Stylesheet resource is missing.");
                    send(exchange, 200, "text/css", new String(stylesheet.readAllBytes(), StandardCharsets.UTF_8));
                }
                return;
            }
            if (!method.equals("GET") && !method.equals("POST")) {
                exchange.getResponseHeaders().set("Allow", "GET, POST");
                send(exchange, 405, "text/plain", "Method not allowed."); return;
            }
            Map<String, String> query = params(exchange.getRequestURI().getRawQuery());
            Session current = session(exchange);
            if (current == null) {
                if (!method.equals("GET")) { send(exchange, 403, "text/plain", "Reload the page to start a fresh session."); return; }
                createSession(exchange, 0);
                current = (Session) exchange.getAttribute("session");
            }
            Map<String, String> fields = method.equals("POST") ? form(exchange) : Map.of();
            if (method.equals("POST") && !MessageDigest.isEqual(current.csrf.getBytes(StandardCharsets.UTF_8),
                    fields.getOrDefault("csrf", "").getBytes(StandardCharsets.UTF_8))) {
                send(exchange, 403, "text/html", page("Security check", "<div class=alert>Security token expired. Reload and try again.</div>", current)); return;
            }
            if (path.equals("/login") || path.equals("/register")) {
                handleAuthentication(exchange, path.substring(1), method, fields, current);
                return;
            }
            if (current.userId <= 0) { redirect(exchange, "/login"); return; }
            switch (path) {
                case "/", "/dashboard" -> {
                    if (!method.equals("GET")) { methodNotAllowed(exchange); return; }
                    Scheduler.Result plan = loadOrGenerateSchedule(current.userId);
                    List<Task> tasks = DAO.list(current.userId);
                    if (query.getOrDefault("view", "").equals("summary")) {
                        send(exchange, 200, "text/html", page("Daily summary", "<div class=dashboard-shell>" + nav(current.csrf, "summary") + "<div class=dashboard-content>" + stats(tasks) + summaryView(tasks, plan) + "</div></div>", current));
                    } else if (query.getOrDefault("view", "").equals("schedule")) {
                        send(exchange, 200, "text/html", page("Daily schedule", "<div class=dashboard-shell>" + nav(current.csrf, "schedule") + "<div class=dashboard-content>" + stats(tasks) + scheduleView(plan, current.csrf) + "</div></div>", current));
                    } else {
                        send(exchange, 200, "text/html", dashboard(current.userId, current.csrf, query, plan));
                    }
                }
                case "/schedule" -> {
                    if (!method.equals("GET")) { methodNotAllowed(exchange); return; }
                    Scheduler.Result plan = loadOrGenerateSchedule(current.userId);
                    send(exchange, 200, "text/html", page("Daily schedule", "<div class=dashboard-shell>" + nav(current.csrf, "schedule") + "<div class=dashboard-content>" + stats(DAO.list(current.userId)) + scheduleView(plan, current.csrf) + "</div></div>", current));
                }
                case "/settings" -> {
                    if (method.equals("GET")) {
                        send(exchange, 200, "text/html", page("Schedule settings", "<div class=dashboard-shell>" + nav(current.csrf, "settings")
                                + "<div class=dashboard-content>" + settingsForm(DAO.getSettings(current.userId), current.csrf) + "</div></div>", current));
                        return;
                    }
                    if (!method.equals("POST")) { methodNotAllowed(exchange); return; }
                    LocalTime start = parseTime(fields, "workday_start");
                    LocalTime end = parseTime(fields, "workday_end");
                    UserSettings settings = new UserSettings(start, end, parseInt(fields, "break_minutes"));
                    DAO.saveSettings(current.userId, settings);
                    reschedule(current.userId);
                    redirect(exchange, "/settings");
                }
                case "/edit" -> {
                    if (!method.equals("GET")) { methodNotAllowed(exchange); return; }
                    Task task = DAO.get(parseId(query.get("id")), current.userId);
                    if (task == null) { send(exchange, 404, "text/html", page("Not found", "<div class=empty-state>Task not found.</div>", current)); return; }
                    send(exchange, 200, "text/html", editPage(task, current));
                }
                case "/confirm-delete" -> {
                    if (!method.equals("GET")) { methodNotAllowed(exchange); return; }
                    Task task = DAO.get(parseId(query.get("id")), current.userId);
                    if (task == null) { send(exchange, 404, "text/html", page("Not found", "<div class=empty-state>Task not found.</div>", current)); return; }
                    String content = "<section class=card><p class=eyebrow>CONFIRM ACTION</p><h1>Delete this task?</h1><p>“" + esc(task.getTitle())
                            + "” will be removed from your account.</p><form method=post action=/delete><input type=hidden name=csrf value='" + esc(current.csrf)
                            + "'><input type=hidden name=id value='" + task.getId() + "'><button class=danger>Delete task</button> <a class=secondary href=/dashboard>Cancel</a></form></section>";
                    send(exchange, 200, "text/html", page("Confirm deletion", content, current));
                }
                case "/add", "/update" -> {
                    if (!method.equals("POST")) { methodNotAllowed(exchange); return; }
                    int id = path.equals("/add") ? 0 : parseId(fields.get("id"));
                    LocalDateTime deadline = parseDeadline(fields.get("deadline"));
                    boolean saved = DAO.save(id, current.userId, required(fields, "title").trim(), fields.getOrDefault("description", ""), parseInt(fields, "priority"), deadline, parseInt(fields, "duration"));
                    if (!saved) { send(exchange, 404, "text/html", page("Not found", "<div class=empty-state>Task not found.</div>", current)); return; }
                    reschedule(current.userId); redirect(exchange, "/dashboard");
                }
                case "/complete" -> {
                    if (!method.equals("POST")) { methodNotAllowed(exchange); return; }
                    if (!DAO.complete(parseId(fields.get("id")), current.userId)) {
                        send(exchange, 404, "text/html", page("Not found", "<div class=empty-state>Task not found.</div>", current)); return;
                    }
                    reschedule(current.userId); redirect(exchange, "/dashboard");
                }
                case "/delete" -> {
                    if (!method.equals("POST")) { methodNotAllowed(exchange); return; }
                    if (!DAO.delete(parseId(fields.get("id")), current.userId)) {
                        send(exchange, 404, "text/html", page("Not found", "<div class=empty-state>Task not found.</div>", current)); return;
                    }
                    reschedule(current.userId); redirect(exchange, "/dashboard");
                }
                case "/move" -> {
                    if (!method.equals("POST")) { methodNotAllowed(exchange); return; }
                    int id = parseId(fields.get("id"));
                    LocalDateTime newStart = parseDeadline(fields.get("start"));
                    Scheduler.Result plan = loadOrGenerateSchedule(current.userId);
                    Task moving = null;
                    for (Task candidate : plan.getScheduled()) if (candidate.getId() == id) moving = candidate;
                    if (moving == null) throw new IllegalArgumentException("Only tasks in the current schedule can be moved.");
                    String conflict = Scheduler.validateMove(plan, moving, newStart);
                    if (conflict != null) {
                        send(exchange, 409, "text/html", page("Schedule conflict", "<div class=alert>" + esc(conflict) + "</div><a class=back href='/dashboard?view=schedule'>← Back to schedule</a>", current));
                        return;
                    }
                    if (!DAO.moveScheduledTask(current.userId, id, newStart.withSecond(0).withNano(0), moving.getDuration())) throw new IllegalArgumentException("The task could not be moved.");
                    redirect(exchange, "/dashboard?view=schedule");
                }
                case "/regenerate" -> {
                    if (!method.equals("POST")) { methodNotAllowed(exchange); return; }
                    reschedule(current.userId); redirect(exchange, "/dashboard?view=schedule");
                }
                case "/logout" -> {
                    if (!method.equals("POST")) { methodNotAllowed(exchange); return; }
                    expireSession(exchange); redirect(exchange, "/login");
                }
                default -> send(exchange, 404, "text/html", page("Not found", "<div class=empty-state><h1>Page not found</h1><a href=/dashboard>Return to overview</a></div>", current));
            }
        } catch (IllegalArgumentException invalid) {
            safelySend(exchange, 400, "<div class=alert>" + esc(invalid.getMessage()) + "</div>");
        } catch (SQLException database) {
            LOG.log(Level.WARNING, "Database request failed: " + database.getClass().getSimpleName());
            safelySend(exchange, 503, "<div class=alert>Database unavailable. Check the MySQL service, Connector/J, and DB configuration.</div>");
        } catch (Exception failure) {
            LOG.log(Level.SEVERE, "Request failed: " + failure.getClass().getSimpleName());
            safelySend(exchange, 500, "<div class=alert>We could not complete the request. Please try again.</div>");
        }
    }

    private static void safelySend(HttpExchange exchange, int status, String content) {
        try { send(exchange, status, "text/html", page("Request error", content, new Session(0, ""))); }
        catch (IOException ignored) { exchange.close(); }
    }

    private static void methodNotAllowed(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().set("Allow", "GET, POST");
        send(exchange, 405, "text/plain", "Method not allowed.");
    }

    private static String required(Map<String, String> fields, String name) {
        String value = fields.get(name);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Enter " + name + ".");
        return value;
    }

    private static int parseInt(Map<String, String> fields, String name) {
        try { return Integer.parseInt(required(fields, name)); }
        catch (NumberFormatException invalid) { throw new IllegalArgumentException(name + " must be a whole number."); }
    }

    private static int parseId(String value) {
        try {
            int id = Integer.parseInt(value);
            if (id <= 0) throw new IllegalArgumentException("Invalid task ID.");
            return id;
        } catch (NumberFormatException invalid) { throw new IllegalArgumentException("Invalid task ID."); }
    }

    private static LocalDateTime parseDeadline(String value) {
        try { return LocalDateTime.parse(required(Map.of("deadline", value == null ? "" : value), "deadline"), INPUT); }
        catch (DateTimeParseException invalid) { throw new IllegalArgumentException("Choose a valid deadline."); }
    }

    private static LocalTime parseTime(Map<String, String> fields, String name) {
        try { return LocalTime.parse(required(fields, name)); }
        catch (java.time.format.DateTimeParseException invalid) { throw new IllegalArgumentException("Choose a valid " + name.replace('_', ' ') + "."); }
    }


private static void handleAuthentication(HttpExchange exchange, String kind, String method,
                                         Map<String, String> fields, Session session) throws Exception {
    if (!method.equals("GET") && !method.equals("POST")) {
        methodNotAllowed(exchange);
        return;
    }

    if (session.userId > 0) {
        redirect(exchange, "/dashboard");
        return;
    }

    String title = kind.equals("login") ? "Log in" : "Create account";

    if (method.equals("GET")) {
        send(exchange, 200, "text/html",
                page(title, navToAuth(session.csrf, kind, null), session));
        return;
    }

    char[] password = new char[0];
    try {
        String username = required(fields, "username");
        password = required(fields, "password").toCharArray();
        int userId = kind.equals("login")
                ? DAO.login(username, password)
                : DAO.register(username, password);

        if (userId <= 0) {
            send(exchange, 401, "text/html",
                    page(title, navToAuth(session.csrf, kind,
                            "Username or password was not accepted."), session));
            return;
        }

        String oldId = sessionId(exchange);
        if (oldId != null) SESSIONS.remove(oldId);

        createSession(exchange, userId);
        redirect(exchange, "/dashboard");

    } catch (IllegalArgumentException invalid) {
        send(exchange, 400, "text/html",
                page(title, navToAuth(session.csrf, kind,
                        invalid.getMessage()), session));

    } catch (SQLException failure) {
        if ("23000".equals(failure.getSQLState())) {
            send(exchange, 409, "text/html",
                    page(title, navToAuth(session.csrf, kind,
                            "That username is already registered."), session));
            return;
        }
        throw failure;

    } finally {
        java.util.Arrays.fill(password, '\0');
    }
}

    static Scheduler.Result reschedule(int userId) throws SQLException {
        List<Task> all = DAO.list(userId);
        List<Task> pending = new ArrayList<>();
        for (Task task : all) if (!task.isDone()) pending.add(task);
        Scheduler.Result result = Scheduler.generate(pending, LocalDateTime.now(), DAO.getSettings(userId));
        DAO.saveSchedule(userId, pending, result);
        return result;
    }

    static Scheduler.Result loadOrGenerateSchedule(int userId) throws SQLException {
        List<Task> pending = pendingTasks(DAO.list(userId));
        UserSettings settings = DAO.getSettings(userId);
        Scheduler.Result saved = DAO.loadLatestSchedule(userId, pending, settings);
        if (saved != null) return saved;
        Scheduler.Result generated = Scheduler.generate(pending, LocalDateTime.now(), settings);
        DAO.saveSchedule(userId, pending, generated);
        return generated;
    }

    static List<Task> pendingTasks(List<Task> tasks) {
        List<Task> pending = new ArrayList<>();
        for (Task task : tasks) if (!task.isDone()) pending.add(task);
        return pending;
    }
}
