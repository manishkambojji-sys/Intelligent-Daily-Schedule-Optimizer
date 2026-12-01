package eval1;

/** The three supported task priority levels. */
public enum Priority {
    LOW(1, "Low"), MEDIUM(2, "Medium"), HIGH(3, "High");

    private final int rank;
    private final String label;

    Priority(int rank, String label) {
        this.rank = rank;
        this.label = label;
    }

    public int getRank() { return rank; }

    @Override
    public String toString() { return label; }
}
