import com.sun.net.httpserver.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class Server {
    static final Map<String, Integer> sessions = new ConcurrentHashMap<>();
    static final Dao dao = new Dao();
    static final DateTimeFormatter F = DateTimeFormatter.ofPattern("dd MMM, HH:mm"), T = DateTimeFormatter.ofPattern("HH:mm");

    public static void main(String[] a) throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress(8080), 0);
        s.createContext("/", Server::handle);
        s.start();
        System.out.println("Running at http://localhost:8080");
    }

    static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;"); }

    static void send(HttpExchange ex, int code, String type, String body) throws Exception {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        ex.sendResponseHeaders(code, b.length); ex.getResponseBody().write(b); ex.close();
    }
    static void redirect(HttpExchange ex, String to) throws Exception { ex.getResponseHeaders().set("Location", to); ex.sendResponseHeaders(302, -1); ex.close(); }

    static Map<String, String> params(String s) throws Exception {
        Map<String, String> m = new HashMap<>();
        if (s == null || s.isEmpty()) return m;
        for (String p : s.split("&")) { String[] kv = p.split("=", 2); m.put(kv[0], kv.length > 1 ? URLDecoder.decode(kv[1], "UTF-8") : ""); }
        return m;
    }

    static int uid(HttpExchange ex) {
        String ck = ex.getRequestHeaders().getFirst("Cookie");
        if (ck != null) for (String c : ck.split(";\\s*")) if (c.startsWith("sid=")) return sessions.getOrDefault(c.substring(4), -1);
        return -1;
    }

    static void reschedule(int uid) throws Exception {
        List<Task> pending = new ArrayList<>();
        for (Task t : dao.list(uid)) if (!t.isDone()) pending.add(t);
        Scheduler.generate(pending, LocalDateTime.now());
        for (Task t : pending) dao.saveStart(t.getId(), t.getStart());
    }

    static String page(String title, String body, boolean nav) {
        return "<!DOCTYPE html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><title>" + title
            + "</title><link rel=stylesheet href=/style.css></head><body>" + (nav ? "<header><h1>Daily Schedule Optimizer</h1><form method=post action=/logout><button class=ghost>Log out</button></form></header>" : "")
            + "<main>" + body + "</main></body></html>";
    }

    static String authForm(String kind, String err) {
        boolean login = kind.equals("login");
        return page(login ? "Login" : "Register", "<div class=card narrow><h2>" + (login ? "Log in" : "Create account") + "</h2>"
            + (err == null ? "" : "<p class=err>" + err + "</p>") + "<form method=post action=/" + kind + ">"
            + "<label>Username<input name=username required maxlength=50></label><label>Password<input type=password name=password required minlength=4></label>"
            + "<button>" + (login ? "Log in" : "Register") + "</button></form><p>" + (login ? "No account? <a href=/register>Register</a>" : "Have an account? <a href=/login>Log in</a>") + "</p></div>", false);
    }

    static String taskForm(Task t) {
        String dl = t == null ? "" : t.getDeadline().toString().substring(0, 16);
        int pr = t == null ? 2 : t.getPriority();
        return "<form method=post action=" + (t == null ? "/add" : "/update") + " class=row>"
            + (t == null ? "" : "<input type=hidden name=id value=" + t.getId() + ">")
            + "<label>Title<input name=title required maxlength=150 value=\"" + (t == null ? "" : esc(t.getTitle())) + "\"></label>"
            + "<label>Priority<select name=priority><option value=3" + (pr == 3 ? " selected" : "") + ">High</option><option value=2" + (pr == 2 ? " selected" : "") + ">Medium</option><option value=1" + (pr == 1 ? " selected" : "") + ">Low</option></select></label>"
            + "<label>Deadline<input type=datetime-local name=deadline required value=" + dl + "></label>"
            + "<label>Duration (min)<input type=number name=duration min=5 max=720 required value=" + (t == null ? 30 : t.getDuration()) + "></label>"
            + "<button>" + (t == null ? "Add task" : "Save changes") + "</button></form>";
    }

    static String dashboard(int uid, String q) throws Exception {
        List<Task> all = dao.list(uid);
        int done = 0, overdue = 0, pend = 0, mins = 0;
        List<Task> sched = new ArrayList<>(), unsched = new ArrayList<>(), over = new ArrayList<>(), completed = new ArrayList<>();
        for (Task t : (q == null || q.isBlank()) ? all : Scheduler.search(all, q)) {
            if (t.isDone()) completed.add(t); else if (t.getStart() != null) sched.add(t); else unsched.add(t);
            if (t.isOverdue()) over.add(t);
        }
        for (Task t : all) { if (t.isDone()) done++; else { pend++; if (t.getStart() != null) mins += t.getDuration(); } if (t.isOverdue()) overdue++; }
        sched.sort(Comparator.comparing(Task::getStart));
        StringBuilder b = new StringBuilder();
        b.append("<section class=stats><div><b>").append(all.size()).append("</b>Total</div><div><b>").append(done).append("</b>Completed</div><div><b>")
         .append(pend).append("</b>Pending</div><div class=bad><b>").append(overdue).append("</b>Overdue</div><div><b>").append(mins / 60).append("h ").append(mins % 60).append("m</b>Scheduled</div></section>");
        b.append("<div class=card><h2>Add a task</h2>").append(taskForm(null)).append("</div>");
        b.append("<div class=card><div class=bar><h2>Your schedule</h2><form method=post action=/regenerate><button>Re-generate</button></form>")
         .append("<form method=get action=/dashboard><input name=q placeholder='Search tasks' value=\"").append(q == null ? "" : esc(q)).append("\"></form></div>");
        b.append("<table><tr><th>Time</th><th>Task</th><th>Priority</th><th>Deadline</th><th></th></tr>");
        for (Task t : sched) row(b, t, T.format(t.getStart()) + " – " + T.format(t.getEnd()));
        for (Task t : unsched) row(b, t, "Not scheduled");
        if (sched.isEmpty() && unsched.isEmpty()) b.append("<tr><td colspan=5>No pending tasks.</td></tr>");
        b.append("</table></div>");
        b.append("<div class=card><h2>Overdue</h2>").append(over.isEmpty() ? "<p>Nothing overdue 🎉</p>" : "<table>");
        for (Task t : over) row(b, t, "Overdue");
        if (!over.isEmpty()) b.append("</table>");
        b.append("</div><div class=card><h2>Completed</h2>").append(completed.isEmpty() ? "<p>No completed tasks yet.</p>" : "<table>");
        for (Task t : completed) b.append("<tr class=done><td>").append(esc(t.getTitle())).append("</td><td>").append(t.priorityName()).append("</td><td>").append(F.format(t.getDeadline())).append("</td></tr>");
        if (!completed.isEmpty()) b.append("</table>");
        b.append("</div>");
        return page("Dashboard", b.toString(), true);
    }

    static void row(StringBuilder b, Task t, String when) {
        String cls = t.isOverdue() || t.missesDeadline() ? " class=late" : "";
        b.append("<tr").append(cls).append("><td>").append(when).append("</td><td>").append(esc(t.getTitle())).append(" <small>(").append(t.getDuration()).append(" min)</small>")
         .append(t.missesDeadline() ? " <span class=tag>misses deadline</span>" : "").append("</td><td><span class='p p").append(t.getPriority()).append("'>").append(t.priorityName())
         .append("</span></td><td>").append(F.format(t.getDeadline())).append("</td><td class=acts>")
         .append("<form method=post action=/complete><input type=hidden name=id value=").append(t.getId()).append("><button title=Done>✓</button></form>")
         .append("<a class=btn href=/edit?id=").append(t.getId()).append(">Edit</a>")
         .append("<form method=post action=/delete onsubmit=\"return confirm('Delete?')\"><input type=hidden name=id value=").append(t.getId()).append("><button class=danger>✕</button></form></td></tr>");
    }

    static void handle(HttpExchange ex) {
        try {
            String path = ex.getRequestURI().getPath(), method = ex.getRequestMethod();
            Map<String, String> q = params(ex.getRequestURI().getRawQuery()), f = new HashMap<>();
            if (method.equals("POST")) f = params(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (path.equals("/style.css")) { send(ex, 200, "text/css", Files.readString(Path.of("web/style.css"))); return; }
            int uid = uid(ex);
            switch (path) {
                case "/login", "/register" -> {
                    String kind = path.substring(1);
                    if (method.equals("GET")) { send(ex, 200, "text/html", authForm(kind, null)); return; }
                    try {
                        int id = kind.equals("login") ? dao.login(f.get("username").trim(), f.get("password")) : dao.register(f.get("username").trim(), f.get("password"));
                        if (id < 0) { send(ex, 200, "text/html", authForm(kind, "Invalid username or password")); return; }
                        String sid = UUID.randomUUID().toString(); sessions.put(sid, id);
                        ex.getResponseHeaders().add("Set-Cookie", "sid=" + sid + "; Path=/; HttpOnly; SameSite=Lax");
                        redirect(ex, "/dashboard");
                    } catch (java.sql.SQLIntegrityConstraintViolationException e) { send(ex, 200, "text/html", authForm(kind, "Username already taken")); }
                }
                case "/logout" -> { ex.getResponseHeaders().add("Set-Cookie", "sid=; Path=/; Max-Age=0"); redirect(ex, "/login"); }
                default -> {
                    if (uid < 0) { redirect(ex, "/login"); return; }
                    switch (path) {
                        case "/dashboard" -> { reschedule(uid); send(ex, 200, "text/html", dashboard(uid, q.get("q"))); }
                        case "/edit" -> { Task t = dao.get(Integer.parseInt(q.getOrDefault("id", "0")), uid); if (t == null) { redirect(ex, "/dashboard"); return; }
                            send(ex, 200, "text/html", page("Edit task", "<div class=card><h2>Edit task</h2>" + taskForm(t) + "<p><a href=/dashboard>Cancel</a></p></div>", true)); }
                        case "/add", "/update" -> { dao.save(path.equals("/add") ? 0 : Integer.parseInt(f.get("id")), uid, f.get("title").trim(), Integer.parseInt(f.get("priority")),
                                LocalDateTime.parse(f.get("deadline")), Integer.parseInt(f.get("duration"))); redirect(ex, "/dashboard"); }
                        case "/complete" -> { dao.complete(Integer.parseInt(f.get("id")), uid); redirect(ex, "/dashboard"); }
                        case "/delete" -> { dao.delete(Integer.parseInt(f.get("id")), uid); redirect(ex, "/dashboard"); }
                        case "/regenerate" -> redirect(ex, "/dashboard");
                        default -> redirect(ex, "/dashboard");
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            try { send(ex, 500, "text/plain", "Something went wrong: " + e.getMessage()); } catch (Exception ignored) {}
        }
    }
}
