package scheduler.model;

import java.time.Duration;
import java.time.LocalTime;

/** Per-user daily scheduling window and break duration. */
public final class UserSettings {
    private final LocalTime workdayStart;
    private final LocalTime workdayEnd;
    private final int breakMinutes;

    public UserSettings(LocalTime workdayStart, LocalTime workdayEnd, int breakMinutes) {
        if (workdayStart == null || workdayEnd == null || !workdayStart.isBefore(workdayEnd))
            throw new IllegalArgumentException("Workday end must be later than workday start.");
        long window = Duration.between(workdayStart, workdayEnd).toMinutes();
        if (window < 30 || window > 1440) throw new IllegalArgumentException("Workday length must be between 30 minutes and 24 hours.");
        if (breakMinutes < 0 || breakMinutes > 120) throw new IllegalArgumentException("Break duration must be from 0 to 120 minutes.");
        this.workdayStart = workdayStart;
        this.workdayEnd = workdayEnd;
        this.breakMinutes = breakMinutes;
    }

    public static UserSettings defaults() { return new UserSettings(LocalTime.of(9, 0), LocalTime.of(21, 0), 10); }
    public LocalTime getWorkdayStart() { return workdayStart; }
    public LocalTime getWorkdayEnd() { return workdayEnd; }
    public int getBreakMinutes() { return breakMinutes; }
}
