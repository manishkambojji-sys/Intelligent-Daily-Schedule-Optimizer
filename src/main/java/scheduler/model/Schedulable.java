package scheduler.model;

import java.time.LocalDateTime;
public interface Schedulable {
    int getPriority();
    LocalDateTime getDeadline();
    int getDuration();
    LocalDateTime getStart();
    LocalDateTime getEnd();
}
