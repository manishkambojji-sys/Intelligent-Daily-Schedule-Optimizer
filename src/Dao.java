import java.security.*;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;

public class Dao {
    static String env(String k, String d) { String v = System.getenv(k); return v == null ? d : v; }
    final String url = env("DB_URL", "jdbc:mysql://localhost:3306/scheduler_db"), usr = env("DB_USER", "root"), pwd = env("DB_PASS", "");
    Connection c() throws SQLException { return DriverManager.getConnection(url, usr, pwd); }

    static String hash(String salt, String p) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((salt + p).getBytes("UTF-8")));
    }

    public int register(String u, String p) throws Exception {
        byte[] s = new byte[16]; new SecureRandom().nextBytes(s);
        String salt = HexFormat.of().formatHex(s);
        try (Connection c = c(); PreparedStatement ps = c.prepareStatement("INSERT INTO users(username,password) VALUES(?,?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, u); ps.setString(2, salt + ":" + hash(salt, p)); ps.executeUpdate();
            ResultSet k = ps.getGeneratedKeys(); k.next(); return k.getInt(1);
        }
    }

    public int login(String u, String p) throws Exception {
        try (Connection c = c(); PreparedStatement ps = c.prepareStatement("SELECT id,password FROM users WHERE username=?")) {
            ps.setString(1, u); ResultSet r = ps.executeQuery();
            if (!r.next()) return -1;
            String[] sp = r.getString(2).split(":");
            return hash(sp[0], p).equals(sp[1]) ? r.getInt(1) : -1;
        }
    }

    static Task map(ResultSet r) throws SQLException {
        java.sql.Timestamp s = r.getTimestamp("scheduled_start");
        return new Task(r.getInt("id"), r.getString("title"), r.getInt("priority"), r.getTimestamp("deadline").toLocalDateTime(),
                r.getInt("duration"), r.getBoolean("done"), s == null ? null : s.toLocalDateTime());
    }

    public List<Task> list(int uid) throws SQLException {
        List<Task> l = new ArrayList<>();
        try (Connection c = c(); PreparedStatement ps = c.prepareStatement("SELECT * FROM tasks WHERE user_id=? ORDER BY deadline")) {
            ps.setInt(1, uid); ResultSet r = ps.executeQuery(); while (r.next()) l.add(map(r));
        }
        return l;
    }

    public Task get(int id, int uid) throws SQLException {
        try (Connection c = c(); PreparedStatement ps = c.prepareStatement("SELECT * FROM tasks WHERE id=? AND user_id=?")) {
            ps.setInt(1, id); ps.setInt(2, uid); ResultSet r = ps.executeQuery(); return r.next() ? map(r) : null;
        }
    }

    public void save(int id, int uid, String title, int pr, LocalDateTime dl, int dur) throws SQLException {
        String sql = id == 0 ? "INSERT INTO tasks(title,priority,deadline,duration,user_id) VALUES(?,?,?,?,?)"
                             : "UPDATE tasks SET title=?,priority=?,deadline=?,duration=? WHERE user_id=? AND id=?";
        try (Connection c = c(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, title); ps.setInt(2, pr); ps.setTimestamp(3, java.sql.Timestamp.valueOf(dl)); ps.setInt(4, dur); ps.setInt(5, uid);
            if (id != 0) ps.setInt(6, id);
            ps.executeUpdate();
        }
    }

    public void exec(String sql, Object... a) throws SQLException {
        try (Connection c = c(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < a.length; i++) ps.setObject(i + 1, a[i]); ps.executeUpdate();
        }
    }
    public void delete(int id, int uid) throws SQLException { exec("DELETE FROM tasks WHERE id=? AND user_id=?", id, uid); }
    public void complete(int id, int uid) throws SQLException { exec("UPDATE tasks SET done=TRUE, scheduled_start=NULL WHERE id=? AND user_id=?", id, uid); }
    public void saveStart(int id, LocalDateTime s) throws SQLException {
    exec("UPDATE tasks SET scheduled_start=? WHERE id=?",
       s == null ? null : java.sql.Timestamp.valueOf(s), id);
}}