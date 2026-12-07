package com.soundboard;

import javax.sound.sampled.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Modal dialog for application-wide settings:
 *  - Main playback device
 *  - Preview device
 *  - Default button colour
 *  - Run Command: command line + 2 parameters + Execute button
 */
public class AppSettingsDialog extends JDialog {

    /** Largest size the dialog may take so it fits a 1280x720 screen. */
    private static final int MAX_W = 1240, MAX_H = 660;

    /** Width (px) of the wrapped grey help notes; keeps each column ~520 px wide. */
    private static final int NOTE_WIDTH = 480;

    private final AppSettings settings;   // copy we edit
    private boolean confirmed = false;

    private JComboBox<String> mainDeviceCombo;
    private JComboBox<String> previewDeviceCombo;
    private JCheckBox         switchOutputCheck;
    private JComboBox<String> mainOutputCombo;
    private JComboBox<String> previewOutputCombo;
    private JComboBox<String> cacheCodecCombo;
    private JCheckBox         cacheNoDspCheck;
    private JButton           defaultBtnColorBtn;
    private Color             defaultBtnColor;
    private JCheckBox         clickColorCheck;
    private JButton           clickedColorBtn;
    private Color             clickedColor;
    private JCheckBox         revertColorsCheck;
    private boolean           revertColorsRequested = false;
    private JTextField        commandField;
    private JTextField        param1Field;
    private JTextField        param2Field;
    private JButton           executeBtn;
    private SpinnerIcon       spinner;

    /** Names of all javax.sound.sampled mixers that support Clip output. */
    private final List<String> mixerNames = new ArrayList<>();

    public AppSettingsDialog(Window owner, AppSettings current) {
        super(owner, "Application Settings", ModalityType.APPLICATION_MODAL);
        this.settings = current.copy();
        this.defaultBtnColor = parseColor(settings.defaultButtonColor, new Color(0x3a7ca5));
        this.clickedColor    = parseColor(settings.clickedButtonColor, new Color(0xc0392b));

        gatherMixers();
        buildUI();
        pack();
        // Fit a 1280x720 screen (leaving room for window borders/taskbar).
        Dimension pref = getSize();
        setSize(Math.min(pref.width, MAX_W), Math.min(pref.height, MAX_H));
        setResizable(false);
        setLocationRelativeTo(owner);
        setVisible(true);
    }

    public boolean isConfirmed()  { return confirmed; }
    /** True if the user asked (and pressed OK) to reset every button to its original colour. */
    public boolean isRevertColorsRequested() { return revertColorsRequested; }
    public AppSettings getResult() { return settings; }

    // ── gather available output mixers ────────────────────────────────────────

    private void gatherMixers() {
        mixerNames.add("(System default)");
        for (Mixer.Info info : AudioSystem.getMixerInfo()) {
            try {
                Mixer m = AudioSystem.getMixer(info);
                // Accept mixers that can provide a SourceDataLine or Clip
                DataLine.Info testLine = new DataLine.Info(Clip.class,
                    new AudioFormat(44100, 16, 2, true, false));
                if (m.isLineSupported(testLine)) {
                    mixerNames.add(info.getName());
                }
            } catch (Exception ignored) {}
        }
    }

    // ── UI ────────────────────────────────────────────────────────────────────

    private void buildUI() {
        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBorder(new EmptyBorder(12, 14, 10, 14));

        // Two columns: left = Audio Devices + Appearance, right = Audio Cache + Run Command.
        JPanel left  = new JPanel(new GridBagLayout());
        JPanel right = new JPanel(new GridBagLayout());

        GridBagConstraints lc = gbc(0, 0, GridBagConstraints.EAST);
        GridBagConstraints fc = gbc(1, 0, GridBagConstraints.WEST);
        fc.fill = GridBagConstraints.HORIZONTAL;
        fc.weightx = 1.0;

        int row = 0;

        // ── Audio devices section ─────────────────────────────────────────────
        addSectionHeader(left, "Audio Devices", row++);

        left.add(lbl("Main output device:"), at(lc, row));
        mainDeviceCombo = new JComboBox<>(mixerNames.toArray(new String[0]));
        selectByName(mainDeviceCombo, settings.mainDeviceName);
        left.add(mainDeviceCombo, at(fc, row++));

        left.add(lbl("Preview device:"), at(lc, row));
        previewDeviceCombo = new JComboBox<>(mixerNames.toArray(new String[0]));
        selectByName(previewDeviceCombo, settings.previewDeviceName);
        left.add(previewDeviceCombo, at(fc, row++));

        JComponent deviceNote = note("If only one device is listed, your system exposes a single" +
            " default mixer. Connect a second audio interface or use a virtual " +
            "device (e.g. PulseAudio sink) to get two.");
        deviceNote.setForeground(Color.GRAY);
        GridBagConstraints nc = at(fc, row++);
        nc.gridx = 0; nc.gridwidth = 2; nc.fill = GridBagConstraints.HORIZONTAL;
        left.add(deviceNote, nc);

        // ── Sound Settings output switching (Linux Mint / PulseAudio) ────────
        addSectionHeader(left, "Sound Settings output (Linux)", row++);

        List<String> outputLabels = new ArrayList<>();
        for (SoundOutputSwitcher.Output o : SoundOutputSwitcher.list()) outputLabels.add(o.label());

        switchOutputCheck = new JCheckBox("Switch Sound Settings output before playback");
        switchOutputCheck.setSelected(settings.switchSoundOutput);
        GridBagConstraints swc = at(fc, row++);
        swc.gridx = 0; swc.gridwidth = 2;
        left.add(switchOutputCheck, swc);

        left.add(lbl("Normal playback output:"), at(lc, row));
        mainOutputCombo = outputCombo(outputLabels, settings.mainOutputMatch);
        left.add(withTestButton(mainOutputCombo), at(fc, row++));

        left.add(lbl("Preview output:"), at(lc, row));
        previewOutputCombo = outputCombo(outputLabels, settings.previewOutputMatch);
        left.add(withTestButton(previewOutputCombo), at(fc, row++));

        JComponent outNote = note(outputLabels.isEmpty()
            ? "No outputs found — 'pactl' is missing or the sound server isn't running."
            : "Pick an entry, or type words that appear in its name (e.g. \"Speaker Built-in Audio\").");
        outNote.setForeground(Color.GRAY);
        GridBagConstraints onc = at(fc, row++);
        onc.gridx = 0; onc.gridwidth = 2; onc.fill = GridBagConstraints.HORIZONTAL;
        left.add(outNote, onc);

        // ── Appearance section ────────────────────────────────────────────────
        addSectionHeader(left, "Appearance", row++);

        left.add(lbl("Default button colour:"), at(lc, row));
        defaultBtnColorBtn = colorSwatch(defaultBtnColor);
        defaultBtnColorBtn.addActionListener(e -> {
            Color c = JColorChooser.showDialog(this, "Default button colour", defaultBtnColor);
            if (c != null) { defaultBtnColor = c; defaultBtnColorBtn.setBackground(c); }
        });
        left.add(defaultBtnColorBtn, at(fc, row++));

        left.add(lbl("Clicked buttons:"), at(lc, row));
        clickColorCheck = new JCheckBox("Change a button's colour when it is clicked");
        clickColorCheck.setSelected(settings.clickColorEnabled);
        left.add(clickColorCheck, at(fc, row++));

        left.add(lbl("Clicked button colour:"), at(lc, row));
        clickedColorBtn = colorSwatch(clickedColor);
        clickedColorBtn.addActionListener(e -> {
            Color c = JColorChooser.showDialog(this, "Clicked button colour", clickedColor);
            if (c != null) { clickedColor = c; clickedColorBtn.setBackground(c); }
        });
        clickColorCheck.addActionListener(e -> clickedColorBtn.setEnabled(clickColorCheck.isSelected()));
        clickedColorBtn.setEnabled(clickColorCheck.isSelected());
        left.add(clickedColorBtn, at(fc, row++));

        left.add(lbl("Reset colours:"), at(lc, row));
        revertColorsCheck = new JCheckBox("Revert all buttons to their original colour (applied on OK)");
        left.add(revertColorsCheck, at(fc, row++));

        row = 0;
        // ── Audio Cache section ───────────────────────────────────────────────
        addSectionHeader(right, "Audio Cache", row++);

        right.add(lbl("Cache codec:"), at(lc, row));
        cacheCodecCombo = new JComboBox<>(new String[]{"WAV", "MP3"});
        String codec = settings.cacheCodec;
        if (codec != null && codec.equalsIgnoreCase("MP3")) {
            cacheCodecCombo.setSelectedItem("MP3");
        } else {
            cacheCodecCombo.setSelectedItem("WAV");
        }
        cacheCodecCombo.addActionListener(e ->
            JOptionPane.showMessageDialog(this,
                "Cache codec will be applied to new audio encodings.\n" +
                "Existing cache will be cleared on OK.",
                "Cache codec", JOptionPane.INFORMATION_MESSAGE)
        );
        right.add(cacheCodecCombo, at(fc, row++));

        JComponent codecNote = note("WAV: native Java, lossless, no external dependencies. " +
            "MP3: uses ffmpeg if available, otherwise falls back to WAV.");
        codecNote.setForeground(Color.GRAY);
        GridBagConstraints codecNC = at(fc, row++);
        codecNC.gridx = 0; codecNC.gridwidth = 2; codecNC.fill = GridBagConstraints.HORIZONTAL;
        right.add(codecNote, codecNC);

        right.add(lbl("Cache no-DSP buttons:"), at(lc, row));
        cacheNoDspCheck = new JCheckBox(
            "Pre-cache buttons with no offset, fades, or volume change");
        cacheNoDspCheck.setSelected(settings.cacheNoDspButtons);
        GridBagConstraints chkC = at(fc, row++);
        right.add(cacheNoDspCheck, chkC);

        JComponent noDspNote = note("When enabled, all buttons are cached on save — even those " +
            "that play directly from source. Disable to cache only buttons with DSP " +
            "applied.");
        noDspNote.setForeground(Color.GRAY);
        GridBagConstraints noDspNC = at(fc, row++);
        noDspNC.gridx = 0; noDspNC.gridwidth = 2; noDspNC.fill = GridBagConstraints.HORIZONTAL;
        right.add(noDspNote, noDspNC);

        // ── Run Command section ───────────────────────────────────────────────
        addSectionHeader(right, "Run Command", row++);

        right.add(lbl("Command line:"), at(lc, row));
        commandField = new JTextField(settings.execCommand == null ? "" : settings.execCommand, 24);
        right.add(commandField, at(fc, row++));

        right.add(lbl("Parameter 1:"), at(lc, row));
        param1Field = new JTextField(settings.execParam1 == null ? "" : settings.execParam1, 24);
        right.add(param1Field, at(fc, row++));

        right.add(lbl("Parameter 2:"), at(lc, row));
        param2Field = new JTextField(settings.execParam2 == null ? "" : settings.execParam2, 24);
        right.add(param2Field, at(fc, row++));

        executeBtn = new JButton("Execute");
        executeBtn.addActionListener(e -> doExecute());
        spinner = new SpinnerIcon(22);
        spinner.setVisible(false);
        JPanel execPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        execPanel.add(executeBtn);
        execPanel.add(spinner);
        GridBagConstraints exC = at(fc, row++);
        exC.fill = GridBagConstraints.NONE;
        exC.anchor = GridBagConstraints.WEST;
        right.add(execPanel, exC);

        // Pack each column to the top, then place them side by side with a divider.
        JPanel leftTop  = new JPanel(new BorderLayout()); leftTop.add(left,  BorderLayout.NORTH);
        JPanel rightTop = new JPanel(new BorderLayout()); rightTop.add(right, BorderLayout.NORTH);

        JPanel columns = new JPanel(new GridBagLayout());
        GridBagConstraints cc = new GridBagConstraints();
        cc.gridy = 0; cc.weighty = 1.0; cc.fill = GridBagConstraints.BOTH; cc.anchor = GridBagConstraints.NORTH;
        cc.gridx = 0; cc.weightx = 1.0; columns.add(leftTop, cc);
        cc.gridx = 1; cc.weightx = 0.0; cc.insets = new Insets(0, 8, 0, 8);
        columns.add(new JSeparator(SwingConstants.VERTICAL), cc);
        cc.gridx = 2; cc.weightx = 1.0; cc.insets = new Insets(0, 0, 0, 0);
        columns.add(rightTop, cc);

        // Scroll pane is only a safety net for smaller screens; at 1280x720 it is not needed.
        JScrollPane scroll = new JScrollPane(columns,
            ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        root.add(scroll, BorderLayout.CENTER);

        // ── Buttons ───────────────────────────────────────────────────────────
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton ok     = new JButton("OK");
        JButton cancel = new JButton("Cancel");
        ok.setPreferredSize(new Dimension(80, 26));
        cancel.setPreferredSize(new Dimension(80, 26));
        ok.addActionListener(e -> doOk());
        cancel.addActionListener(e -> dispose());
        getRootPane().setDefaultButton(ok);
        btns.add(ok);
        btns.add(cancel);
        root.add(btns, BorderLayout.SOUTH);

        setContentPane(root);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
    }

    /**
     * Runs "command param1 param2" through the system shell (sh -c on Linux/macOS,
     * cmd /c on Windows) on a background thread, then reports the output / exit code.
     */
    private void doExecute() {
        String cmd = commandField.getText().trim();
        if (cmd.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Please enter a command line.",
                "Execute", JOptionPane.WARNING_MESSAGE);
            return;
        }
        String p1 = param1Field.getText().trim();
        String p2 = param2Field.getText().trim();
        StringBuilder full = new StringBuilder(cmd);
        if (!p1.isEmpty()) full.append(' ').append(p1);
        if (!p2.isEmpty()) full.append(' ').append(p2);
        final String commandLine = full.toString();

        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        ProcessBuilder pb = windows
            ? new ProcessBuilder("cmd", "/c", commandLine)
            : new ProcessBuilder("sh", "-c", commandLine);
        pb.redirectErrorStream(true);

        executeBtn.setEnabled(false);
        spinner.start();

        new Thread(() -> {
            String result;
            int type = JOptionPane.INFORMATION_MESSAGE;
            try {
                Process proc = pb.start();
                String out;
                try (java.io.InputStream in = proc.getInputStream()) {
                    out = new String(in.readAllBytes());
                }
                int code = proc.waitFor();
                result = "Exit code: " + code + " Check logs for more details.\n";
                AppLogger.info(result);
                AppLogger.info(out);
                if (code != 0) type = JOptionPane.WARNING_MESSAGE;
            } catch (Exception ex) {
                result = "Failed to run command, check logs for more details.\n";
                AppLogger.info(result);
                AppLogger.info(ex.getMessage());
                type = JOptionPane.ERROR_MESSAGE;
            }
            final String msg = result;
            final int msgType = type;
            SwingUtilities.invokeLater(() -> {
                spinner.stop();
                executeBtn.setEnabled(true);
                JOptionPane.showMessageDialog(this, commandLine + "\n\n" + msg,
                    "Execute", msgType);
            });
        }, "settings-execute").start();
	}

    /** Small animated "spinning wheel" shown while the command is running. */
    private static final class SpinnerIcon extends JComponent {
        private final int size;
        private int angle = 0;
        private final javax.swing.Timer timer;

        SpinnerIcon(int size) {
            this.size = size;
            setPreferredSize(new Dimension(size, size));
            timer = new javax.swing.Timer(40, e -> {
                angle = (angle + 30) % 360;
                repaint();
            });
        }

        void start() { angle = 0; setVisible(true); timer.start(); }
        void stop()  { timer.stop(); setVisible(false); }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                                RenderingHints.VALUE_ANTIALIAS_ON);
            int spokes = 12;
            int cx = getWidth() / 2, cy = getHeight() / 2;
            double outer = size / 2.0 - 2, inner = outer * 0.5;
            g2.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            Color base = UIManager.getColor("Label.foreground");
            if (base == null) base = Color.DARK_GRAY;
            for (int i = 0; i < spokes; i++) {
                // the spoke at the current angle is darkest; the ones behind it fade out
                double a = Math.toRadians(i * 360.0 / spokes);
                int head = angle / 30;
                int dist = ((head - i) % spokes + spokes) % spokes;
                int alpha = Math.max(30, 255 - dist * 20);
                g2.setColor(new Color(base.getRed(), base.getGreen(), base.getBlue(), alpha));
                g2.drawLine((int) Math.round(cx + Math.sin(a) * inner),
                            (int) Math.round(cy - Math.cos(a) * inner),
                            (int) Math.round(cx + Math.sin(a) * outer),
                            (int) Math.round(cy - Math.cos(a) * outer));
            }
            g2.dispose();
        }
    }

    private JComboBox<String> outputCombo(List<String> labels, String current) {
        DefaultComboBoxModel<String> model = new DefaultComboBoxModel<>();
        if (current != null && !current.isBlank() && !labels.contains(current)) model.addElement(current);
        for (String l : labels) model.addElement(l);
        JComboBox<String> cb = new JComboBox<>(model);
        cb.setEditable(true);
        cb.setSelectedItem(current == null ? "" : current);
        // Choosing an output means the user wants switching: tick the box for them.
        cb.addActionListener(e -> { if (switchOutputCheck != null) switchOutputCheck.setSelected(true); });
        return cb;
    }

    private JComponent withTestButton(JComboBox<String> cb) {
        JButton test = new JButton("Test");
        test.setToolTipText("Switch Sound Settings to this output now");
        test.addActionListener(e -> {
            String key = String.valueOf(cb.getEditor().getItem()).trim();
            String err = key.isEmpty() ? "Nothing selected." : SoundOutputSwitcher.switchTo(key);
            JOptionPane.showMessageDialog(this,
                err == null ? "Switched. Check the Output tab in Sound Settings." : err,
                "Test output", err == null ? JOptionPane.INFORMATION_MESSAGE : JOptionPane.ERROR_MESSAGE);
        });
        JPanel p = new JPanel(new BorderLayout(4, 0));
        p.add(cb, BorderLayout.CENTER);
        p.add(test, BorderLayout.EAST);
        return p;
    }

    private void doOk() {
        String main    = (String) mainDeviceCombo.getSelectedItem();
        String preview = (String) previewDeviceCombo.getSelectedItem();
        String codec   = (String) cacheCodecCombo.getSelectedItem();
        settings.mainDeviceName     = "(System default)".equals(main)    ? "" : main;
        settings.previewDeviceName  = "(System default)".equals(preview) ? "" : preview;
        settings.switchSoundOutput  = switchOutputCheck.isSelected();
        settings.mainOutputMatch    = String.valueOf(mainOutputCombo.getEditor().getItem()).trim();
        settings.previewOutputMatch = String.valueOf(previewOutputCombo.getEditor().getItem()).trim();
        settings.cacheCodec         = codec != null ? codec : "WAV";
        settings.cacheNoDspButtons  = cacheNoDspCheck.isSelected();
        settings.defaultButtonColor = toHex(defaultBtnColor);
        settings.clickColorEnabled  = clickColorCheck.isSelected();
        settings.clickedButtonColor = toHex(clickedColor);
        revertColorsRequested       = revertColorsCheck.isSelected();
        settings.execCommand        = commandField.getText();
        settings.execParam1         = param1Field.getText();
        settings.execParam2         = param2Field.getText();
        confirmed = true;
        dispose();
    }

    // ── layout helpers ────────────────────────────────────────────────────────

    private static void addSectionHeader(JPanel p, String text, int row) {
        JLabel h = new JLabel(text);
        h.setFont(h.getFont().deriveFont(Font.BOLD));
        h.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Color.LIGHT_GRAY));
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0; c.gridy = row; c.gridwidth = 2;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(10, 0, 4, 0);
        p.add(h, c);
    }

    /**
     * A button filled with its background colour. It paints itself because some
     * Swing look and feels ignore setBackground() on a JButton.
     */
    private static JButton colorSwatch(Color c) {
        JButton b = new JButton() {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                // fade the swatch while it is disabled
                if (!isEnabled()) {
                    g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.35f));
                }
                g2.setColor(getBackground());
                g2.fillRect(0, 0, getWidth(), getHeight());
                // outline keeps pale colours visible; darker when focused
                g2.setColor(isFocusOwner() ? Color.DARK_GRAY : Color.GRAY);
                g2.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
                g2.dispose();
            }
        };
        b.setBackground(c);
        b.setContentAreaFilled(false);
        b.setBorderPainted(false);
        b.setFocusPainted(false);
        b.setPreferredSize(new Dimension(100, 24));
        return b;
    }

    private static void selectByName(JComboBox<String> combo, String name) {
        if (name == null || name.isBlank()) { combo.setSelectedIndex(0); return; }
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (name.equals(combo.getItemAt(i))) { combo.setSelectedIndex(i); return; }
        }
        combo.setSelectedIndex(0);
    }

    /** Grey, word-wrapped help text of fixed width (so it never widens its column). */
    private static JComponent note(String text) {
        JTextArea t = new JTextArea(text);
        t.setLineWrap(true);
        t.setWrapStyleWord(true);
        t.setEditable(false);
        t.setFocusable(false);
        t.setOpaque(false);
        t.setBorder(null);
        t.setForeground(Color.GRAY);
        Font f = UIManager.getFont("Label.font");
        if (f != null) t.setFont(f.deriveFont(f.getSize2D() * 0.85f));
        // Fixed width, height computed for that width (JTextArea wraps to the width it is given).
        t.setSize(NOTE_WIDTH, Short.MAX_VALUE);
        t.setPreferredSize(new Dimension(NOTE_WIDTH, t.getPreferredSize().height));
        return t;
    }

    private static JLabel lbl(String t) {
        JLabel l = new JLabel(t);
        l.setHorizontalAlignment(SwingConstants.RIGHT);
        return l;
    }

    private static GridBagConstraints gbc(int col, int row, int anchor) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = col; c.gridy = row; c.anchor = anchor;
        c.insets = new Insets(4, 6, 4, 6);
        return c;
    }

    private static GridBagConstraints at(GridBagConstraints src, int row) {
        GridBagConstraints c = (GridBagConstraints) src.clone();
        c.gridy = row;
        return c;
    }

    private static Color parseColor(String hex, Color fallback) {
        try { return Color.decode(hex); } catch (Exception e) { return fallback; }
    }

    private static String toHex(Color c) {
        return String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
    }
}
