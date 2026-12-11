package eval1;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Main Swing interface. Business operations are delegated to TaskManager and ScheduleGenerator. */
public final class SchedulerGUI extends JFrame {
    private static final Color BG = new Color(17, 24, 39);
    private static final Color SIDEBAR = new Color(11, 18, 32);
    private static final Color SURFACE = new Color(31, 41, 55);
    private static final Color BORDER = new Color(55, 65, 81);
    private static final Color TEXT = new Color(243, 244, 246);
    private static final Color MUTED = new Color(156, 163, 175);
    private static final Color ACCENT = new Color(99, 102, 241);
    private static final Color HIGH = new Color(248, 113, 113);
    private static final Color MEDIUM = new Color(251, 191, 36);
    private static final Color LOW = new Color(74, 222, 128);
    private static final DateTimeFormatter FORM_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private enum Page { DASHBOARD, ALL, PENDING, COMPLETED, OVERDUE, SCHEDULE, SUMMARY }
    private final TaskManager manager = new TaskManager();
    private final ScheduleGenerator scheduler = new ScheduleGenerator();
    private final TaskTableModel model = new TaskTableModel();
    private final JTable table = new JTable(model);
    private final JPanel view = new JPanel(new BorderLayout());
    private final JLabel title = new JLabel();
    private final JLabel subtitle = new JLabel();
    private final JLabel[] statValues = {new JLabel("0"), new JLabel("0"), new JLabel("0"), new JLabel("0")};
    private final JButton add = button("＋  Add Task", ACCENT, TEXT);
    private final JButton edit = button("Edit", SURFACE, TEXT);
    private final JButton delete = button("Delete", SURFACE, TEXT);
    private final JButton complete = button("Mark Complete", SURFACE, TEXT);
    private final JButton sort = button("Apply Sort", SURFACE, TEXT);
    private final JButton refresh = button("Refresh", SURFACE, TEXT);
    private final JButton generate = button("Generate Schedule", ACCENT, TEXT);
    private final JTextField search = new JTextField(18);
    private final JComboBox<String> priorityFilter = new JComboBox<>(new String[]{"All priorities", "High", "Medium", "Low"});
    private final JComboBox<String> statusFilter = new JComboBox<>(new String[]{"All statuses", "Pending", "Completed", "Overdue"});
    private final JComboBox<String> sortOrder = new JComboBox<>(new String[]{"Priority", "Deadline", "Duration"});
    private final JLabel feedback = label(" ", 12, MUTED, false);
    private final JPanel filters = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
    private Page page = Page.DASHBOARD;
    private ScheduleGenerator.Result scheduleResult;

    public SchedulerGUI() {
        super("Intelligent Daily Schedule Optimizer");
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(1000, 680));
        setSize(1220, 780);
        setLocationRelativeTo(null);
        getContentPane().setBackground(BG);
        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(buildSidebar(), BorderLayout.WEST);
        getContentPane().add(buildWorkspace(), BorderLayout.CENTER);
        wireActions();
        showPage(Page.DASHBOARD);
    }

    private JPanel buildSidebar() {
        JPanel bar = new JPanel();
        bar.setBackground(SIDEBAR);
        bar.setBorder(new EmptyBorder(22, 14, 18, 14));
        bar.setPreferredSize(new Dimension(215, 0));
        bar.setLayout(new BoxLayout(bar, BoxLayout.Y_AXIS));
        JLabel brand = label("DAILY\nSCHEDULER", 19, TEXT, true);
        brand.setBorder(new EmptyBorder(10, 12, 7, 6));
        brand.setAlignmentX(Component.LEFT_ALIGNMENT);
        bar.add(brand);
        JLabel sub = label("EVALUATION 1 · CORE JAVA", 10, MUTED, true);
        sub.setBorder(new EmptyBorder(0, 12, 28, 6));
        sub.setAlignmentX(Component.LEFT_ALIGNMENT);
        bar.add(sub);
        addNav(bar, "Dashboard", Page.DASHBOARD);
        addNav(bar, "All Tasks", Page.ALL);
        addNav(bar, "Pending Tasks", Page.PENDING);
        addNav(bar, "Completed Tasks", Page.COMPLETED);
        addNav(bar, "Overdue Tasks", Page.OVERDUE);
        addNav(bar, "Schedule", Page.SCHEDULE);
        addNav(bar, "Daily Summary", Page.SUMMARY);
        bar.add(Box.createVerticalGlue());
        JLabel footer = label("In-memory · Java Swing", 11, MUTED, false);
        footer.setBorder(new EmptyBorder(10, 12, 8, 6));
        bar.add(footer);
        return bar;
    }

    private void addNav(JPanel bar, String name, Page target) {
        JButton item = button(name, SIDEBAR, MUTED);
        item.setHorizontalAlignment(SwingConstants.LEFT);
        item.setBorder(new EmptyBorder(12, 13, 12, 8));
        item.setMaximumSize(new Dimension(Integer.MAX_VALUE, 46));
        item.setAlignmentX(Component.LEFT_ALIGNMENT);
        item.addActionListener(e -> showPage(target));
        bar.add(item);
        bar.add(Box.createVerticalStrut(3));
    }

    private JPanel buildWorkspace() {
        JPanel workspace = new JPanel(new BorderLayout(0, 16));
        workspace.setBackground(BG);
        workspace.setBorder(new EmptyBorder(25, 27, 22, 27));

        JPanel top = new JPanel();
        top.setOpaque(false);
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        JPanel heading = new JPanel(new BorderLayout());
        heading.setOpaque(false);
        JPanel headings = new JPanel();
        headings.setOpaque(false);
        headings.setLayout(new BoxLayout(headings, BoxLayout.Y_AXIS));
        title.setFont(new Font("SansSerif", Font.BOLD, 26));
        title.setForeground(TEXT);
        subtitle.setFont(new Font("SansSerif", Font.PLAIN, 13));
        subtitle.setForeground(MUTED);
        subtitle.setBorder(new EmptyBorder(5, 0, 0, 0));
        headings.add(title);
        headings.add(subtitle);
        heading.add(headings, BorderLayout.WEST);
        heading.add(label(LocalDate.now().toString(), 13, MUTED, false), BorderLayout.EAST);

        JPanel stats = new JPanel(new GridLayout(1, 4, 11, 0));
        stats.setOpaque(false);
        String[] names = {"TOTAL TASKS", "COMPLETED", "PENDING", "OVERDUE"};
        Color[] colors = {ACCENT, LOW, MEDIUM, HIGH};
        for (int i=0;i<names.length;i++) stats.add(statCard(names[i], statValues[i], colors[i]));

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        actions.setOpaque(false);
        actions.add(add); actions.add(edit); actions.add(delete); actions.add(complete);
        actions.add(sort); actions.add(refresh); actions.add(generate);
        filters.setOpaque(false);
        search.setToolTipText("Search task titles");
        styleFilter(search); styleFilter(priorityFilter); styleFilter(statusFilter); styleFilter(sortOrder);
        filters.add(label("Search", 11, MUTED, true)); filters.add(search);
        filters.add(priorityFilter); filters.add(statusFilter);
        filters.add(label("Sort by", 11, MUTED, true)); filters.add(sortOrder);
        top.add(heading);
        top.add(Box.createVerticalStrut(20));
        top.add(stats);
        top.add(Box.createVerticalStrut(16));
        top.add(actions);
        top.add(Box.createVerticalStrut(8));
        top.add(filters);
        feedback.setBorder(new EmptyBorder(5, 3, 0, 0));

        view.setOpaque(false);
        workspace.add(top, BorderLayout.NORTH);
        workspace.add(view, BorderLayout.CENTER);
        workspace.add(feedback, BorderLayout.SOUTH);
        return workspace;
    }

    private JPanel statCard(String name, JLabel value, Color accent) {
        JPanel card = new JPanel(new BorderLayout(5, 6));
        card.setBackground(SURFACE);
        card.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(BORDER), new EmptyBorder(12, 15, 12, 15)));
        card.add(label(name, 10, MUTED, true), BorderLayout.NORTH);
        value.setFont(new Font("SansSerif", Font.BOLD, 26));
        value.setForeground(accent);
        card.add(value, BorderLayout.CENTER);
        card.setPreferredSize(new Dimension(140, 77));
        return card;
    }

    private void wireActions() {
        add.addActionListener(e -> addTask());
        edit.addActionListener(e -> editTask());
        delete.addActionListener(e -> deleteTask());
        complete.addActionListener(e -> completeTask());
        refresh.addActionListener(e -> renderPage());
        sort.addActionListener(e -> {
            renderPage();
            showToast("Tasks sorted by " + sortOrder.getSelectedItem() + ".");
        });
        generate.addActionListener(e -> {
            scheduleResult = scheduler.generate(manager.getPendingTasks(), LocalDateTime.now());
            showPage(Page.SCHEDULE);
        });
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent event) { renderPage(); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent event) { renderPage(); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent event) { renderPage(); }
        });
        priorityFilter.addActionListener(e -> renderPage());
        statusFilter.addActionListener(e -> renderPage());
        sortOrder.addActionListener(e -> renderPage());
    }

    private void showPage(Page selected) {
        page = selected;
        switch (selected) {
            case DASHBOARD: title.setText("Dashboard"); subtitle.setText("Your tasks and progress at a glance."); break;
            case ALL: title.setText("All Tasks"); subtitle.setText("Manage every task in your list."); break;
            case PENDING: title.setText("Pending Tasks"); subtitle.setText("Incomplete tasks ready for planning."); break;
            case COMPLETED: title.setText("Completed Tasks"); subtitle.setText("Work you have already finished."); break;
            case OVERDUE: title.setText("Overdue Tasks"); subtitle.setText("Tasks whose deadlines have passed."); break;
            case SCHEDULE: title.setText("Daily Schedule"); subtitle.setText("Generated from pending tasks · 09:00–21:00 work window."); break;
            default: title.setText("Daily Summary"); subtitle.setText("Task totals, progress and schedule details."); break;
        }
        boolean taskPage = selected == Page.DASHBOARD || selected == Page.ALL || selected == Page.PENDING || selected == Page.COMPLETED || selected == Page.OVERDUE;
        add.setVisible(taskPage); edit.setVisible(taskPage); delete.setVisible(taskPage);
        complete.setVisible(taskPage); sort.setVisible(taskPage); refresh.setVisible(true);
        search.setVisible(taskPage); priorityFilter.setVisible(taskPage); statusFilter.setVisible(taskPage); sortOrder.setVisible(taskPage);
        filters.setVisible(taskPage);
        generate.setVisible(selected == Page.SCHEDULE);
        renderPage();
    }

    private void renderPage() {
        refreshStats();
        view.removeAll();
        switch (page) {
            case DASHBOARD:
            case ALL:
            case PENDING:
            case COMPLETED:
            case OVERDUE:
                model.showTasks(getVisibleTasks());
                styleTable();
                showTable(page == Page.DASHBOARD ? "Task overview" : page == Page.PENDING ? "Incomplete tasks"
                        : page == Page.COMPLETED ? "Completed tasks" : page == Page.OVERDUE ? "Overdue tasks · review these first" : "All tasks");
                break;
            case SCHEDULE: showSchedule(); break;
            case SUMMARY: showSummary(); break;
        }
        view.revalidate();
        view.repaint();
    }

    private void showTable(String heading) {
        JPanel card = cardPanel();
        card.setLayout(new BorderLayout(0, 11));
        card.add(label(heading, 14, TEXT, true), BorderLayout.NORTH);
        if (model.getRowCount() == 0) {
            String message = manager.getAllTasks().isEmpty() ? "No tasks yet — use Add Task to get started."
                    : "No tasks match the current search and filters.";
            JLabel empty = label(message, 13, MUTED, false);
            empty.setBorder(new EmptyBorder(24, 8, 24, 8));
            card.add(empty, BorderLayout.CENTER);
        } else {
            card.add(tableScroll(), BorderLayout.CENTER);
        }
        view.removeAll();
        view.add(card, BorderLayout.CENTER);
    }

    private void showSchedule() {
        JPanel card = cardPanel();
        card.setLayout(new BorderLayout(0, 12));
        List<Task> scheduled = scheduleResult == null ? new ArrayList<>() : scheduleResult.getScheduled();
        model.showSchedule(scheduled);
        styleTable();
        card.add(label(scheduleResult == null ? "Generate a schedule to view time slots" : "Plan for " + scheduleResult.getPlanDate(), 14, TEXT, true), BorderLayout.NORTH);
        JPanel body = new JPanel(new BorderLayout(0, 11));
        body.setOpaque(false);
        if (scheduled.isEmpty()) {
            body.add(label(scheduleResult == null ? "Choose Generate Schedule to build a plan." : "No tasks fit this plan.", 13, MUTED, false), BorderLayout.CENTER);
        } else {
            body.add(new TimelinePanel(scheduled), BorderLayout.NORTH);
            body.add(tableScroll(), BorderLayout.CENTER);
        }
        JTextArea rejected = new JTextArea();
        rejected.setEditable(false);
        rejected.setLineWrap(true);
        rejected.setWrapStyleWord(true);
        rejected.setBackground(new Color(57, 38, 42));
        rejected.setForeground(new Color(252, 165, 165));
        rejected.setFont(new Font("SansSerif", Font.PLAIN, 13));
        rejected.setBorder(new EmptyBorder(11, 13, 11, 13));
        if (scheduleResult == null) rejected.setText("Select Generate Schedule to create today's plan.");
        else if (scheduleResult.getUnscheduled().isEmpty()) rejected.setText("All pending tasks fit the schedule.");
        else {
            StringBuilder text = new StringBuilder("NOT SCHEDULED\n");
            for (String reason : scheduleResult.getUnscheduled()) text.append("• ").append(reason).append('\n');
            rejected.setText(text.toString());
        }
        rejected.setRows(scheduleResult == null || scheduleResult.getUnscheduled().isEmpty() ? 2 : Math.min(5, scheduleResult.getUnscheduled().size() + 1));
        body.add(new JScrollPane(rejected), BorderLayout.SOUTH);
        card.add(body, BorderLayout.CENTER);
        view.add(card, BorderLayout.CENTER);
    }

    private void showSummary() {
        if (scheduleResult == null) scheduleResult = scheduler.generate(manager.getPendingTasks(), LocalDateTime.now());
        List<Task> all = manager.getAllTasks();
        int completedCount = 0, overdueCount = 0;
        for (Task task : all) {
            if (task.isCompleted()) completedCount++;
            if (task.isOverdue(LocalDateTime.now())) overdueCount++;
        }
        int pendingCount = all.size() - completedCount;
        JPanel card = cardPanel();
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        addProgress(card, "Completed", completedCount, all.size(), LOW);
        addProgress(card, "Pending", pendingCount, all.size(), MEDIUM);
        addProgress(card, "Overdue", overdueCount, all.size(), HIGH);
        JPanel metrics = new JPanel(new GridLayout(1, 3, 12, 0));
        metrics.setOpaque(false);
        metrics.setBorder(new EmptyBorder(24, 0, 0, 0));
        metrics.add(summaryMetric("SCHEDULED TASKS", String.valueOf(scheduleResult.getScheduled().size())));
        metrics.add(summaryMetric("NOT SCHEDULED", String.valueOf(scheduleResult.getUnscheduled().size())));
        int minutes = 0;
        for (Task task : scheduleResult.getScheduled()) minutes += task.getDurationMinutes();
        metrics.add(summaryMetric("SCHEDULED TIME", minutes / 60 + "h " + minutes % 60 + "m"));
        card.add(metrics);
        view.add(card, BorderLayout.CENTER);
    }

    private void addProgress(JPanel parent, String name, int value, int max, Color color) {
        JPanel row = new JPanel(new BorderLayout(0, 6));
        row.setOpaque(false);
        row.setBorder(new EmptyBorder(5, 0, 8, 0));
        row.add(label(name + "   " + value + " / " + max, 13, TEXT, true), BorderLayout.NORTH);
        JProgressBar progress = new JProgressBar(0, Math.max(1, max));
        progress.setValue(value);
        progress.setForeground(color);
        progress.setBackground(BORDER);
        progress.setBorderPainted(false);
        row.add(progress, BorderLayout.CENTER);
        parent.add(row);
    }

    private JPanel summaryMetric(String title, String value) {
        JPanel metric = new JPanel(new BorderLayout(4, 7));
        metric.setBackground(SURFACE);
        metric.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(BORDER), new EmptyBorder(13, 14, 13, 14)));
        metric.add(label(title, 10, MUTED, true), BorderLayout.NORTH);
        metric.add(label(value, 22, TEXT, true), BorderLayout.CENTER);
        return metric;
    }

    private void refreshStats() {
        int total = 0, done = 0, pending = 0, overdue = 0;
        LocalDateTime now = LocalDateTime.now();
        for (Task task : manager.getAllTasks()) {
            total++;
            if (task.isCompleted()) done++;
            else { pending++; if (task.isOverdue(now)) overdue++; }
        }
        statValues[0].setText(String.valueOf(total));
        statValues[1].setText(String.valueOf(done));
        statValues[2].setText(String.valueOf(pending));
        statValues[3].setText(String.valueOf(overdue));
    }

    private List<Task> getVisibleTasks() {
        List<Task> result = switch (page) {
            case PENDING -> new ArrayList<>(manager.getPendingTasks());
            case COMPLETED -> {
                ArrayList<Task> completedTasks = new ArrayList<>();
                for (Task task : manager.getAllTasks()) if (task.isCompleted()) completedTasks.add(task);
                yield completedTasks;
            }
            case OVERDUE -> new ArrayList<>(manager.getOverdueTasks(LocalDateTime.now()));
            default -> new ArrayList<>(manager.getAllTasks());
        };
        String query = search.getText().trim().toLowerCase(Locale.ROOT);
        String selectedPriority = String.valueOf(priorityFilter.getSelectedItem());
        String selectedStatus = String.valueOf(statusFilter.getSelectedItem());
        result.removeIf(task -> !task.getTitle().toLowerCase(Locale.ROOT).contains(query)
                || (!selectedPriority.startsWith("All") && !task.getPriority().toString().equals(selectedPriority))
                || (!selectedStatus.startsWith("All") && !statusMatches(task, selectedStatus)));
        Comparator<Task> comparator = switch (String.valueOf(sortOrder.getSelectedItem())) {
            case "Deadline" -> Comparator.comparing(Task::getDeadline);
            case "Duration" -> Comparator.comparingInt(Task::getDurationMinutes).thenComparing(Task::getDeadline);
            default -> Comparator.comparingInt((Task task) -> task.getPriority().getRank()).reversed()
                    .thenComparing(Task::getDeadline).thenComparingInt(Task::getDurationMinutes);
        };
        result.sort(comparator);
        return result;
    }

    private boolean statusMatches(Task task, String selectedStatus) {
        return switch (selectedStatus) {
            case "Pending" -> !task.isCompleted() && !task.isOverdue(LocalDateTime.now());
            case "Completed" -> task.isCompleted();
            case "Overdue" -> task.isOverdue(LocalDateTime.now());
            default -> true;
        };
    }

    private void addTask() {
        TaskDraft draft = TaskDialog.show(this, null);
        if (draft == null) return;
        manager.addTask(draft.title, draft.priority, draft.deadline, draft.duration);
        afterChange("Task added.");
    }

    private void editTask() {
        Task task = selectedTask();
        if (task == null) return;
        TaskDraft draft = TaskDialog.show(this, task);
        if (draft == null) return;
        if (!manager.updateTask(task.getId(), draft.title, draft.priority, draft.deadline, draft.duration)) {
            showError("That task no longer exists.");
            return;
        }
        afterChange("Task updated.");
    }

    private void deleteTask() {
        Task task = selectedTask();
        if (task == null) return;
        int confirm = JOptionPane.showConfirmDialog(this, "Delete ‘" + task.getTitle() + "’?", "Confirm deletion", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (confirm != JOptionPane.YES_OPTION) return;
        manager.deleteTask(task.getId());
        afterChange("Task deleted.");
    }

    private void completeTask() {
        Task task = selectedTask();
        if (task == null) return;
        if (!manager.markCompleted(task.getId())) {
            showError("That task no longer exists.");
            return;
        }
        afterChange("Task marked complete.");
    }

    private Task selectedTask() {
        int row = table.getSelectedRow();
        if (row < 0 || model.isScheduleMode()) {
            showError("Select a task from the table first.");
            return null;
        }
        return model.getTaskAt(table.convertRowIndexToModel(row));
    }

    private void afterChange(String message) {
        scheduleResult = null;
        showToast(message);
        renderPage();
    }

    private void showToast(String message) {
        feedback.setText(message);
        javax.swing.Timer timer = new javax.swing.Timer(2600, event -> feedback.setText(" "));
        timer.setRepeats(false);
        timer.start();
    }

    private void styleTable() {
        table.setRowHeight(38);
        table.setFillsViewportHeight(true);
        table.setBackground(SURFACE);
        table.setForeground(TEXT);
        table.setSelectionBackground(new Color(67, 56, 202));
        table.setSelectionForeground(TEXT);
        table.setGridColor(BORDER);
        table.setShowVerticalLines(false);
        table.setFont(new Font("SansSerif", Font.PLAIN, 13));
        table.getTableHeader().setBackground(new Color(24, 33, 48));
        table.getTableHeader().setForeground(MUTED);
        table.getTableHeader().setFont(new Font("SansSerif", Font.BOLD, 11));
        table.getTableHeader().setPreferredSize(new Dimension(0, 38));
        table.setDefaultRenderer(Object.class, new PriorityRenderer());
    }

    private JScrollPane tableScroll() {
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createLineBorder(BORDER));
        scroll.getViewport().setBackground(SURFACE);
        return scroll;
    }

    private JPanel cardPanel() {
        JPanel card = new JPanel();
        card.setBackground(SURFACE);
        card.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(BORDER), new EmptyBorder(16, 17, 16, 17)));
        return card;
    }

    private void showError(String message) {
        JOptionPane.showMessageDialog(this, message, "Task Manager", JOptionPane.WARNING_MESSAGE);
    }

    private static JLabel label(String text, int size, Color color, boolean bold) {
        JLabel label = new JLabel(text);
        label.setFont(new Font("SansSerif", bold ? Font.BOLD : Font.PLAIN, size));
        label.setForeground(color);
        return label;
    }

    private static void styleFilter(JComponent component) {
        component.setFont(new Font("SansSerif", Font.PLAIN, 12));
        component.setForeground(TEXT);
        component.setBackground(SURFACE);
        component.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(BORDER), new EmptyBorder(5, 7, 5, 7)));
    }

    private static JButton button(String text, Color background, Color foreground) {
        JButton button = new JButton(text);
        button.setFont(new Font("SansSerif", Font.BOLD, 12));
        button.setForeground(foreground);
        button.setBackground(background);
        button.setOpaque(true);
        button.setFocusPainted(false);
        button.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(background == SIDEBAR ? SIDEBAR : BORDER), new EmptyBorder(8, 12, 8, 12)));
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return button;
    }

    private static final class PriorityRenderer extends DefaultTableCellRenderer {
        @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value, selected, focus, row, column);
            setBorder(new EmptyBorder(0, 10, 0, 8));
            if (selected) return this;
            setBackground(SURFACE);
            setForeground(TEXT);
            TaskTableModel model = (TaskTableModel)table.getModel();
            int modelColumn = table.convertColumnIndexToModel(column);
            int priorityColumn = model.isScheduleMode() ? 3 : 2;
            if (modelColumn == priorityColumn && value == Priority.HIGH) setForeground(HIGH);
            else if (modelColumn == priorityColumn && value == Priority.MEDIUM) setForeground(MEDIUM);
            else if (modelColumn == priorityColumn && value == Priority.LOW) setForeground(LOW);
            if (!model.isScheduleMode()) {
                Task task = model.getTaskAt(table.convertRowIndexToModel(row));
                if (task.isCompleted()) setForeground(MUTED);
                else if (modelColumn == 5 && task.isOverdue(LocalDateTime.now())) setForeground(HIGH);
            }
            return this;
        }
    }

    /** Compact visual day strip so scheduled slots can be read at a glance. */
    private static final class TimelinePanel extends JPanel {
        private static final int LEFT = 96;
        private final List<Task> tasks;

        TimelinePanel(List<Task> tasks) {
            this.tasks = new ArrayList<>(tasks);
            setBackground(SURFACE);
            setPreferredSize(new Dimension(640, 34 + tasks.size() * 34));
            setBorder(new EmptyBorder(3, 3, 3, 3));
        }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int width = Math.max(180, getWidth() - LEFT - 18);
            int top = 24;
            g.setFont(new Font("SansSerif", Font.PLAIN, 10));
            for (int hour = 9; hour <= 21; hour += 3) {
                int x = LEFT + (hour - 9) * width / 12;
                g.setColor(BORDER);
                g.drawLine(x, top - 7, x, top + tasks.size() * 34 - 5);
                g.setColor(MUTED);
                g.drawString(String.format("%02d:00", hour), x - 16, 12);
            }
            for (int i = 0; i < tasks.size(); i++) {
                Task task = tasks.get(i);
                int y = top + i * 34;
                int startMinutes = (task.getScheduledStart().getHour() - 9) * 60 + task.getScheduledStart().getMinute();
                int endMinutes = startMinutes + task.getDurationMinutes();
                int x = LEFT + startMinutes * width / 720;
                int barWidth = Math.max(4, (endMinutes - startMinutes) * width / 720);
                Color accent = task.getPriority() == Priority.HIGH ? HIGH : task.getPriority() == Priority.MEDIUM ? MEDIUM : LOW;
                g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 42));
                g.fillRoundRect(LEFT, y, width, 22, 8, 8);
                g.setColor(accent);
                g.fillRoundRect(x, y, barWidth, 22, 8, 8);
                g.setColor(TEXT);
                String text = task.getScheduledStart().format(DateTimeFormatter.ofPattern("HH:mm"))
                        + "  " + task.getTitle();
                g.drawString(text, 8, y + 16);
            }
            g.dispose();
        }
    }

    private static final class TaskDraft {
        final String title;
        final Priority priority;
        final LocalDateTime deadline;
        final int duration;
        TaskDraft(String title, Priority priority, LocalDateTime deadline, int duration) {
            this.title = title; this.priority = priority; this.deadline = deadline; this.duration = duration;
        }
    }

    private static final class TaskDialog {
        static TaskDraft show(JFrame owner, Task existing) {
            JDialog dialog = new JDialog(owner, existing == null ? "Add Task" : "Edit Task", Dialog.ModalityType.APPLICATION_MODAL);
            dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            JPanel form = new JPanel(new GridBagLayout());
            form.setBackground(BG);
            form.setBorder(new EmptyBorder(20, 22, 18, 22));
            JTextField taskTitle = new JTextField(existing == null ? "" : existing.getTitle(), 25);
            taskTitle.setDocument(new javax.swing.text.PlainDocument() {
                @Override public void insertString(int offset, String text, javax.swing.text.AttributeSet attributes)
                        throws javax.swing.text.BadLocationException {
                    if (text != null && getLength() + text.length() <= 150) super.insertString(offset, text, attributes);
                }
            });
            JComboBox<Priority> priority = new JComboBox<>(new Priority[]{Priority.HIGH, Priority.MEDIUM, Priority.LOW});
            priority.setSelectedItem(existing == null ? Priority.MEDIUM : existing.getPriority());
            JTextField deadline = new JTextField(existing == null
                    ? LocalDateTime.now().plusDays(1).withHour(17).withMinute(0).withSecond(0).withNano(0).format(FORM_TIME)
                    : existing.getDeadline().format(FORM_TIME), 19);
            JTextField duration = new JTextField(existing == null ? "30" : String.valueOf(existing.getDurationMinutes()), 8);
            styleInput(taskTitle); styleInput(priority); styleInput(deadline); styleInput(duration);
            GridBagConstraints c = new GridBagConstraints();
            c.insets = new Insets(7, 6, 7, 6); c.anchor = GridBagConstraints.WEST; c.fill = GridBagConstraints.HORIZONTAL;
            field(form,c,0,"Task title",taskTitle);
            field(form,c,1,"Priority",priority);
            field(form,c,2,"Deadline (yyyy-MM-dd HH:mm)",deadline);
            field(form,c,3,"Duration (1–720 minutes)",duration);
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT,8,0)); buttons.setOpaque(false);
            JButton cancel = button("Cancel",SURFACE,TEXT);
            JButton save = button(existing == null ? "Add Task" : "Save Changes",ACCENT,TEXT);
            buttons.add(cancel); buttons.add(save);
            c.gridx=0; c.gridy=4; c.gridwidth=2; c.weightx=1; c.insets=new Insets(16,6,2,6); form.add(buttons,c);
            TaskDraft[] result = new TaskDraft[1];
            cancel.addActionListener(e -> dialog.dispose());
            save.addActionListener(e -> {
                String name=taskTitle.getText().trim();
                if(name.isEmpty()) { warn(dialog,"Enter a task title."); taskTitle.requestFocus(); return; }
                int minutes;
                try { minutes=Integer.parseInt(duration.getText().trim()); }
                catch(NumberFormatException ex) { warn(dialog,"Duration must be a whole number from 1 to 720."); duration.requestFocus(); return; }
                if(minutes<1 || minutes>720) { warn(dialog,"Duration must be from 1 to 720 minutes."); duration.requestFocus(); return; }
                try {
                    LocalDateTime due=LocalDateTime.parse(deadline.getText().trim(),FORM_TIME);
                    result[0]=new TaskDraft(name,(Priority)priority.getSelectedItem(),due,minutes);
                    dialog.dispose();
                } catch(DateTimeParseException ex) { warn(dialog,"Enter a valid deadline as yyyy-MM-dd HH:mm."); deadline.requestFocus(); }
            });
            dialog.add(form); dialog.pack(); dialog.setLocationRelativeTo(owner); dialog.setVisible(true);
            return result[0];
        }

        private static void field(JPanel form, GridBagConstraints c, int row, String name, JComponent input) {
            c.gridy=row; c.gridx=0; c.weightx=0; c.gridwidth=1; form.add(label(name,12,MUTED,true),c);
            c.gridx=1; c.weightx=1; form.add(input,c);
        }

        private static void styleInput(JComponent input) {
            input.setFont(new Font("SansSerif",Font.PLAIN,13));
            input.setForeground(TEXT); input.setBackground(SURFACE);
            input.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(BORDER),new EmptyBorder(7,9,7,9)));
        }

        private static void warn(Component parent,String message) {
            JOptionPane.showMessageDialog(parent,message,"Check task details",JOptionPane.WARNING_MESSAGE);
        }
    }
}
