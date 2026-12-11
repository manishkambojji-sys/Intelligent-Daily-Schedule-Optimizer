package scheduler.dao;

import scheduler.model.Task;
import scheduler.model.UserSettings;
import scheduler.service.Scheduler;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Properties;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** JDBC repository. Caller-supplied SQL values are always bound through PreparedStatements. */
public final class Dao {
    private static final int HASH_ITERATIONS = 210_000;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String TASK_LIST_SQL = "SELECT * FROM tasks WHERE user_id=? ORDER BY deadline";
    private static final String TASK_GET_SQL = "SELECT * FROM tasks WHERE id=? AND user_id=?";
    private static final String TASK_UPDATE_SQL = "UPDATE tasks SET title=?,description=?,priority=?,deadline=?,duration=? WHERE user_id=? AND id=?";
    private static final String TASK_DELETE_SQL = "DELETE FROM tasks WHERE id=? AND user_id=?";
    private static final String TASK_COMPLETE_SQL = "UPDATE tasks SET done=TRUE, completed_at=CURRENT_TIMESTAMP, scheduled_start=NULL WHERE id=? AND user_id=? AND done=FALSE";
    private static final String PLAN_LOAD_SQL = "SELECT id, plan_date FROM schedule_plans WHERE user_id=? ORDER BY created_at DESC, id DESC LIMIT 1";
    private static final String PLAN_ITEMS_SQL = "SELECT i.task_id, i.scheduled_start, i.scheduled_end, i.unscheduled_reason FROM schedule_items i JOIN schedule_plans p ON p.id=i.schedule_id JOIN tasks t ON t.id=i.task_id WHERE p.id=? AND p.user_id=? AND t.user_id=? ORDER BY i.scheduled_start, i.id";
    private final String url = env("DB_URL", "jdbc:mysql://localhost:3306/scheduler_db");

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null ? fallback : value;
    }

    private Connection connection() throws SQLException {
        String user = System.getenv("DB_USER");
        String password = System.getenv("DB_PASS");
        if (user == null || user.isBlank() || password == null) {
            throw new SQLException("Set DB_USER and DB_PASS before starting Evaluation 2.");
        }
        Properties properties = new Properties();
        properties.setProperty("user", user);
        properties.setProperty("password", password);
        properties.setProperty("connectTimeout", "5000");
        properties.setProperty("socketTimeout", "10000");
        return DriverManager.getConnection(url, properties);
    }

    public void verifyConnection() throws SQLException {
        try (Connection ignored = connection()) { /* opening the connection is the preflight */ }
    }

    static String hashPassword(char[] password) throws Exception {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        byte[] derived = derive(password, salt, HASH_ITERATIONS, 256);
        return "pbkdf2$" + HASH_ITERATIONS + "$" + Base64.getEncoder().withoutPadding().encodeToString(salt)
                + "$" + Base64.getEncoder().withoutPadding().encodeToString(derived);
    }

    private static byte[] derive(char[] password, byte[] salt, int iterations, int bits) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, bits);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        finally { spec.clearPassword(); }
    }

    static boolean verifyPassword(char[] password, String stored) throws Exception {
        if (stored == null) return false;
        if (stored.startsWith("pbkdf2$")) {
            try {
                String[] parts = stored.split("\\$", -1);
                if (parts.length != 4) return false;
                int iterations = Integer.parseInt(parts[1]);
                if (iterations < 100_000 || iterations > 2_000_000) return false;
                byte[] salt = Base64.getDecoder().decode(parts[2]);
                byte[] expected = Base64.getDecoder().decode(parts[3]);
                return MessageDigest.isEqual(expected, derive(password, salt, iterations, expected.length * 8));
            } catch (IllegalArgumentException malformed) { return false; }
        }
        // Existing accounts created with the old salted SHA-256 format are migrated on login.
        String[] legacy = stored.split(":", -1);
        if (legacy.length != 2) return false;
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest((legacy[0] + new String(password)).getBytes(StandardCharsets.UTF_8));
        byte[] expected;
        try { expected = java.util.HexFormat.of().parseHex(legacy[1]); }
        catch (IllegalArgumentException malformed) { return false; }
        return MessageDigest.isEqual(expected, digest);
    }

    public int register(String username, char[] password) throws Exception {
        String normalized = validateUsername(username);
        validatePassword(password);
        String encoded = hashPassword(password);
        try (Connection c = connection()) {
            boolean oldAutoCommit = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                int userId;
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO users(username,password) VALUES(?,?)", Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, normalized); ps.setString(2, encoded); ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) throw new SQLException("Database did not return a user ID.");
                        userId = keys.getInt(1);
                    }
                }
                try (PreparedStatement settings = c.prepareStatement("INSERT INTO user_settings(user_id) VALUES(?)")) {
                    settings.setInt(1, userId);
                    settings.executeUpdate();
                }
                c.commit();
                return userId;
            } catch (SQLException failure) {
                try { c.rollback(); } catch (SQLException rollbackFailure) { failure.addSuppressed(rollbackFailure); }
                throw failure;
            } finally { c.setAutoCommit(oldAutoCommit); }
        } finally { Arrays.fill(password, '\0'); }
    }

    private static String validateUsername(String username) {
        String value = username == null ? "" : username.trim();
        if (value.length() < 3 || value.length() > 50) throw new IllegalArgumentException("Username must contain 3 to 50 characters.");
        return value;
    }

    private static void validatePassword(char[] password) {
        if (password == null || password.length < 8 || password.length > 256)
            throw new IllegalArgumentException("Password must contain 8 to 256 characters.");
    }

    public int login(String username, char[] password) throws Exception {
        String normalized = validateUsername(username);
        if (password == null || password.length == 0) return -1;
        try (Connection c = connection();
             PreparedStatement ps = c.prepareStatement("SELECT id,password FROM users WHERE username=?")) {
            ps.setString(1, normalized);
            try (ResultSet rows = ps.executeQuery()) {
                if (!rows.next()) return -1;
                int userId = rows.getInt("id");
                String stored = rows.getString("password");
                if (!verifyPassword(password, stored)) return -1;
                if (!stored.startsWith("pbkdf2$")) {
                    try (PreparedStatement upgrade = c.prepareStatement("UPDATE users SET password=? WHERE id=?")) {
                        upgrade.setString(1, hashPassword(password)); upgrade.setInt(2, userId); upgrade.executeUpdate();
                    }
                }
                return userId;
            }
        } finally { Arrays.fill(password, '\0'); }
    }

    private static Task map(ResultSet row) throws SQLException {
        LocalDateTime start = row.getObject("scheduled_start", LocalDateTime.class);
        return new Task(row.getInt("id"), row.getString("title"), row.getString("description"), row.getInt("priority"),
                row.getObject("deadline", LocalDateTime.class), row.getInt("duration"), row.getBoolean("done"), start,
                row.getObject("completed_at", LocalDateTime.class));
    }

    public List<Task> list(int userId) throws SQLException {
        List<Task> tasks = new ArrayList<>();
        try (Connection c = connection();
             PreparedStatement ps = c.prepareStatement(TASK_LIST_SQL)) {
            ps.setInt(1, userId);
            try (ResultSet rows = ps.executeQuery()) { while (rows.next()) tasks.add(map(rows)); }
        }
        return tasks;
    }

    public UserSettings getSettings(int userId) throws SQLException {
        try (Connection c = connection();
             PreparedStatement ps = c.prepareStatement("SELECT workday_start,workday_end,break_minutes FROM user_settings WHERE user_id=?")) {
            ps.setInt(1, userId);
            try (ResultSet row = ps.executeQuery()) {
                if (!row.next()) return UserSettings.defaults();
                return new UserSettings(row.getTime("workday_start").toLocalTime(), row.getTime("workday_end").toLocalTime(), row.getInt("break_minutes"));
            }
        }
    }

    public void saveSettings(int userId, UserSettings settings) throws SQLException {
        String sql = "INSERT INTO user_settings(user_id,workday_start,workday_end,break_minutes) VALUES(?,?,?,?) "
                + "ON DUPLICATE KEY UPDATE workday_start=VALUES(workday_start),workday_end=VALUES(workday_end),break_minutes=VALUES(break_minutes)";
        try (Connection c = connection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, userId); ps.setTime(2, Time.valueOf(settings.getWorkdayStart()));
            ps.setTime(3, Time.valueOf(settings.getWorkdayEnd())); ps.setInt(4, settings.getBreakMinutes());
            ps.executeUpdate();
        }
    }

    public Task get(int id, int userId) throws SQLException {
        try (Connection c = connection();
             PreparedStatement ps = c.prepareStatement(TASK_GET_SQL)) {
            ps.setInt(1, id); ps.setInt(2, userId);
            try (ResultSet rows = ps.executeQuery()) { return rows.next() ? map(rows) : null; }
        }
    }

    public boolean save(int id, int userId, String title, int priority, LocalDateTime deadline, int duration) throws SQLException {
        return save(id, userId, title, "", priority, deadline, duration);
    }

    public boolean save(int id, int userId, String title, String description, int priority, LocalDateTime deadline, int duration) throws SQLException {
        if (id < 0) throw new SQLException("Task ID must be positive.");
        new Task(id == 0 ? 1 : id, title, description, priority, deadline, duration, false, null, null); // validates every field
        String sql = id == 0 ? "INSERT INTO tasks(title,description,priority,deadline,duration,user_id) VALUES(?,?,?,?,?,?)" : TASK_UPDATE_SQL;
        try (Connection c = connection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, title.trim()); ps.setString(2, description == null ? "" : description.trim());
            ps.setInt(3, priority); ps.setObject(4, deadline); ps.setInt(5, duration); ps.setInt(6, userId);
            if (id != 0) ps.setInt(7, id);
            int changed = ps.executeUpdate();
            if (changed != 1 && (id == 0 || !exists(c, id, userId))) return false;
            return true;
        }
    }

    private static boolean exists(Connection c, int id, int userId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM tasks WHERE id=? AND user_id=?")) {
            ps.setInt(1, id); ps.setInt(2, userId);
            try (ResultSet row = ps.executeQuery()) { return row.next(); }
        }
    }

    /** Persist the complete generated schedule atomically, scoped to the owner. */
    public void saveSchedule(int userId, List<Task> pending, Scheduler.Result result) throws SQLException {
        String sql = "UPDATE tasks SET scheduled_start=? WHERE user_id=? AND id=? AND done=FALSE";
        String planSql = "INSERT INTO schedule_plans(user_id,plan_date) VALUES(?,?)";
        String itemSql = "INSERT INTO schedule_items(schedule_id,task_id,scheduled_start,scheduled_end,unscheduled_reason) VALUES(?,?,?,?,?)";
        java.util.Map<Integer, String> reasons = new java.util.HashMap<>();
        for (String reason : result.getUnscheduled()) {
            int space = reason.indexOf(' ');
            int id = Integer.parseInt(reason.substring(1, space));
            int marker = reason.indexOf(" — ");
            reasons.put(id, marker < 0 ? reason : reason.substring(marker + 3));
        }
        try (Connection c = connection()) {
            boolean oldAutoCommit = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                try (PreparedStatement ownerCheck = c.prepareStatement("SELECT done FROM tasks WHERE id=? AND user_id=? FOR UPDATE")) {
                    for (Task task : pending) {
                        ownerCheck.setInt(1, task.getId()); ownerCheck.setInt(2, userId);
                        try (ResultSet row = ownerCheck.executeQuery()) {
                            if (!row.next() || row.getBoolean("done"))
                                throw new SQLException("The pending task set changed while its schedule was being generated.");
                        }
                    }
                }
                try (PreparedStatement plan = c.prepareStatement(planSql, Statement.RETURN_GENERATED_KEYS)) {
                    plan.setInt(1, userId); plan.setObject(2, result.getDate()); plan.executeUpdate();
                    int scheduleId;
                    try (ResultSet keys = plan.getGeneratedKeys()) {
                        if (!keys.next()) throw new SQLException("Database did not return a schedule ID.");
                        scheduleId = keys.getInt(1);
                    }
                    try (PreparedStatement item = c.prepareStatement(itemSql);
                         PreparedStatement update = c.prepareStatement(sql)) {
                        for (Task task : pending) {
                            item.setInt(1, scheduleId); item.setInt(2, task.getId());
                            if (task.getStart() == null) item.setNull(3, Types.TIMESTAMP); else item.setObject(3, task.getStart());
                            if (task.getEnd() == null) item.setNull(4, Types.TIMESTAMP); else item.setObject(4, task.getEnd());
                            String reason = reasons.get(task.getId());
                            if (reason == null) item.setNull(5, Types.VARCHAR); else item.setString(5, reason);
                            item.addBatch();
                            if (task.getStart() == null) update.setNull(1, Types.TIMESTAMP); else update.setObject(1, task.getStart());
                            update.setInt(2, userId); update.setInt(3, task.getId()); update.addBatch();
                        }
                        item.executeBatch(); update.executeBatch();
                    }
                }
                c.commit();
            } catch (SQLException | RuntimeException failure) {
                try { c.rollback(); } catch (SQLException rollbackFailure) { failure.addSuppressed(rollbackFailure); }
                throw failure;
            } finally { c.setAutoCommit(oldAutoCommit); }
        }
    }

    /** Loads the latest complete plan for this owner when it still represents the current pending tasks. */
    public Scheduler.Result loadLatestSchedule(int userId, List<Task> pending, UserSettings settings) throws SQLException {
        final long planId;
        final LocalDateTime planDateTime;
        try (Connection c = connection();
             PreparedStatement plan = c.prepareStatement(PLAN_LOAD_SQL)) {
            plan.setInt(1, userId);
            try (ResultSet row = plan.executeQuery()) {
                if (!row.next()) return null;
                planId = row.getLong("id");
                planDateTime = row.getDate("plan_date").toLocalDate().atStartOfDay();
            }
        }
        java.time.LocalDate planDate = planDateTime.toLocalDate();
        if (planDate.isBefore(java.time.LocalDate.now())) return null;

        java.util.Map<Integer, Task> current = new java.util.HashMap<>();
        for (Task task : pending) {
            if (task.isDone() || current.put(task.getId(), task) != null) return null;
        }
        List<Task> scheduled = new ArrayList<>();
        List<String> unscheduled = new ArrayList<>();
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        try (Connection c = connection(); PreparedStatement items = c.prepareStatement(PLAN_ITEMS_SQL)) {
            items.setLong(1, planId); items.setInt(2, userId); items.setInt(3, userId);
            try (ResultSet rows = items.executeQuery()) {
                while (rows.next()) {
                    int taskId = rows.getInt("task_id");
                    Task task = current.get(taskId);
                    if (task == null || !seen.add(taskId)) return null;
                    LocalDateTime start = rows.getObject("scheduled_start", LocalDateTime.class);
                    LocalDateTime end = rows.getObject("scheduled_end", LocalDateTime.class);
                    String reason = rows.getString("unscheduled_reason");
                    if (start == null) {
                        if (end != null || reason == null || reason.isBlank()) return null;
                        task.setStart(null);
                        unscheduled.add("#" + task.getId() + " " + task.getTitle() + " — " + reason);
                    } else {
                        if (end == null || !end.equals(start.plusMinutes(task.getDuration())) || reason != null) return null;
                        task.setStart(start);
                        scheduled.add(task);
                    }
                }
            }
        }
        if (seen.size() != current.size()) return null;
        for (Task task : pending) {
            if (task.getStart() != null && !task.getStart().toLocalDate().equals(planDate)) return null;
        }
        return Scheduler.restore(planDate, scheduled, unscheduled, settings);
    }

    /** Manually moves one scheduled task inside the owner's latest plan; both tables change in one transaction. */
    public boolean moveScheduledTask(int userId, int taskId, LocalDateTime start, int duration) throws SQLException {
        String itemSql = "UPDATE schedule_items i JOIN schedule_plans p ON p.id=i.schedule_id SET i.scheduled_start=?, i.scheduled_end=?, i.unscheduled_reason=NULL WHERE p.id=? AND p.user_id=? AND i.task_id=?";
        String taskSql = "UPDATE tasks SET scheduled_start=? WHERE id=? AND user_id=? AND done=FALSE";
        try (Connection c = connection()) {
            boolean oldAutoCommit = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                long planId;
                try (PreparedStatement plan = c.prepareStatement(PLAN_LOAD_SQL)) {
                    plan.setInt(1, userId);
                    try (ResultSet row = plan.executeQuery()) {
                        if (!row.next()) { c.rollback(); return false; }
                        planId = row.getLong("id");
                    }
                }
                int itemRows, taskRows;
                try (PreparedStatement item = c.prepareStatement(itemSql)) {
                    item.setObject(1, start); item.setObject(2, start.plusMinutes(duration));
                    item.setLong(3, planId); item.setInt(4, userId); item.setInt(5, taskId);
                    itemRows = item.executeUpdate();
                }
                try (PreparedStatement task = c.prepareStatement(taskSql)) {
                    task.setObject(1, start); task.setInt(2, taskId); task.setInt(3, userId);
                    taskRows = task.executeUpdate();
                }
                if (itemRows != 1 || taskRows != 1) { c.rollback(); return false; }
                c.commit();
                return true;
            } catch (SQLException | RuntimeException failure) {
                try { c.rollback(); } catch (SQLException rollbackFailure) { failure.addSuppressed(rollbackFailure); }
                throw failure;
            } finally { c.setAutoCommit(oldAutoCommit); }
        }
    }

    private int exec(String sql, Object... values) throws SQLException {
        try (Connection c = connection(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) ps.setObject(i + 1, values[i]);
            return ps.executeUpdate();
        }
    }
    public boolean delete(int id, int userId) throws SQLException { return exec(TASK_DELETE_SQL, id, userId) == 1; }
    public boolean complete(int id, int userId) throws SQLException {
        int changed = exec(TASK_COMPLETE_SQL, id, userId);
        return changed == 1 || get(id, userId) != null;
    }

    /** Narrow structural guard for unit tests; live cross-account isolation still needs MySQL integration tests. */
    static boolean ownershipSqlIsScoped() {
        return TASK_LIST_SQL.contains("WHERE user_id=?")
                && TASK_GET_SQL.contains("id=? AND user_id=?")
                && TASK_UPDATE_SQL.contains("WHERE user_id=? AND id=?")
                && TASK_DELETE_SQL.contains("id=? AND user_id=?")
                && TASK_COMPLETE_SQL.contains("id=? AND user_id=?")
                && PLAN_LOAD_SQL.contains("WHERE user_id=?")
                && PLAN_ITEMS_SQL.contains("p.user_id=? AND t.user_id=?");
    }
}
