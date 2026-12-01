package eval1;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.GraphicsEnvironment;

/** Evaluation 1 desktop application entry point. */
public final class SchedulerApp {
    private SchedulerApp() { }

    public static void main(String[] args) {
        if (GraphicsEnvironment.isHeadless()) {
            System.err.println("A graphical desktop is required to run the Intelligent Daily Schedule Optimizer.");
            return;
        }
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {
                // Keep Swing's default look and feel if the platform theme is unavailable.
            }
            new SchedulerGUI().setVisible(true);
        });
    }
}
