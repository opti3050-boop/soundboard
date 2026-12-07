package com.soundboard;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import javax.swing.*;
import javax.swing.Timer;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import java.util.*;
import java.util.List;

/**
 * Main application window.
 *
 * Changes vs. previous version:
 *  - GridPanel is added directly to the tab (no JScrollPane) so it fills
 *    the available area with no scroll bars.  Pan with middle-mouse-drag,
 *    Alt+left-drag, or scroll wheel.
 *  - Right-click popup works because GridPanel now fires it on mousePressed.
 *  - "Settings" button opens AppSettingsDialog (device selection, colours).
 *  - "Preview" button in the right-click menu (and the toolbar) plays the
 *    selected button on the preview device.
 *  - AppSettings are saved/loaded as part of the layout JSON.
 */
public class MainWindow extends JFrame {

    private final AudioEngine    audio    = new AudioEngine();
    private final JTabbedPane    tabs     = new JTabbedPane(JTabbedPane.TOP);
    private final Gson           gson     = new GsonBuilder().setPrettyPrinting().create();
    private final List<GridPanel> pages   = new ArrayList<>();
    private final List<String>   tabIds   = new ArrayList<>(); // tab UUIDs, parallel to pages
    private       AppSettings    settings = new AppSettings();
    private final TtsPanel      ttsPanel = new TtsPanel(audio, this::addTtsButton);

    public boolean hotkeyCapturePaused = false;

    private SoundButton pendingCrossTabButton = null;
    private GridPanel   pendingSourcePage     = null;

    // ── transport bar ─────────────────────────────────────────────────────────
    private final JProgressBar progressBar = new JProgressBar(0, 1000);
    private final JButton      btnPlay     = new JButton("▶");
    private final JButton      btnPause    = new JButton("⏸");
    private final JButton      btnStop     = new JButton("⏹");
    private       Timer        progressTimer;

    // ── last right-clicked button (for toolbar Preview button) ────────────────
    private SoundButton lastRightClickedBtn  = null;
    private GridPanel   lastRightClickedPage = null;
    
    /** Loads the window/taskbar icon in several sizes from the classpath. */
    private static java.util.List<Image> loadAppIcons() {
        java.util.List<Image> icons = new ArrayList<>();
        for (int size : new int[]{16, 24, 32, 48, 64, 128, 256, 512}) {
            java.net.URL url = MainWindow.class.getResource("/icons/soundboard-" + size + ".png");
            if (url != null) icons.add(new ImageIcon(url).getImage());
        }
        return icons;
    }

    // ─────────────────────────────────────────────────────────────────────────
    public MainWindow() {
        super("Soundboard");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setIconImages(loadAppIcons());
        
        // Get the local graphics device screen resource
        //GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
        //GraphicsDevice gd = ge.getDefaultScreenDevice();
        
        // Bind the frame to full screen if the OS supports it
        //if (gd.isFullScreenSupported()) {
        //    gd.setFullScreenWindow(this);
        //} else {
            // Fallback strategy if exclusive full screen is rejected
        //    setExtendedState(JFrame.MAXIMIZED_BOTH);
        //}
        setSize(1366, 768);
        setLocationByPlatform(true);

        buildToolbar();
        add(tabs, BorderLayout.CENTER);

        // ── Pinned help tab (always first, never removable) ───────────────────
        tabs.addTab(HelpPanel.TAB_TITLE, new HelpPanel());

        // ── Pinned TTS tab (always second, never removable) ───────────────────
        tabs.addTab(TtsPanel.TAB_TITLE, ttsPanel);

        addPage("Page 1");
        tabs.setSelectedIndex(FIRST_PAGE_TAB);   // start on Page 1, not the help/TTS tabs

        // Pass settings to audio engine
        audio.setAppSettings(settings);
        audio.setMainDevice(settings.mainDeviceName);
        audio.setPreviewDevice(settings.previewDeviceName);
        SoundButton.clickedColor = settings.clickColorEnabled
                ? parseHexColor(settings.clickedButtonColor, new Color(0xc0392b)) : null;

        installGlobalHotkeys();
        installDragToTab();

        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                progressTimer.stop();
                audio.shutdown();
            }
        });
    }

    // ── toolbar ───────────────────────────────────────────────────────────────

    private void buildToolbar() {
        JToolBar bar = new JToolBar();
        bar.setFloatable(false);

        // ── Tab management ────────────────────────────────────────────────────
        bar.add(btn("New Tab",    this::newTab));
        bar.add(btn("Rename Tab", this::renameTab));
        bar.add(btn("Delete Tab", this::deleteTab));
        bar.addSeparator();

        // ── Button management ─────────────────────────────────────────────────
        bar.add(btn("New Button", this::newButtonCurrent));
        JButton autoSizeBtn = btn("Auto-Size Buttons", this::autoSizeAllButtons);
        autoSizeBtn.setToolTipText(
            "Resize every button on every page to height 40 and a width that fits its caption, then sort them alphabetically and lay them out in rows");
        bar.add(autoSizeBtn);
        bar.addSeparator();

        // ── Transport (Play / Pause / Stop) + progress bar ────────────────────
        btnPlay .setToolTipText("Re-play last played button");
        btnPause.setToolTipText("Pause / Resume");
        btnStop .setToolTipText("Stop playback (Space)");

        btnPlay .addActionListener(e -> replayLast());
        btnPause.addActionListener(e -> togglePause());
        btnStop .addActionListener(e -> { audio.stopAll(); updateTransportState(); });

        // Fixed size so the bar doesn't shrink when the label changes
        for (JButton b : new JButton[]{btnPlay, btnPause, btnStop}) {
            b.setPreferredSize(new Dimension(42, 26));
            b.setMargin(new Insets(2, 4, 2, 4));
            bar.add(b);
        }

        progressBar.setPreferredSize(new Dimension(220, 20));
        progressBar.setMaximumSize (new Dimension(220, 20));
        progressBar.setStringPainted(true);
        progressBar.setString("–");
        progressBar.setToolTipText("Playback progress");
        bar.add(Box.createHorizontalStrut(6));
        bar.add(progressBar);
        bar.addSeparator();

        updateTransportState();   // set initial enabled state

        // Poll clip position at 100 ms intervals on the EDT
        progressTimer = new Timer(250, e -> refreshProgress());
        progressTimer.setCoalesce(true);
        progressTimer.start();

        // ── Cache controls ────────────────────────────────────────────────────
        bar.add(btn("Stop All",    () -> { audio.stopAll(); updateTransportState(); }));
        bar.add(btn("Clear Cache", () -> {
            audio.clearCache();
            JOptionPane.showMessageDialog(this,
                "Cache cleared.", "Cache", JOptionPane.INFORMATION_MESSAGE);
        }));
        JButton regenBtn = btn("Regenerate Cache", this::regenerateAllCache);
        regenBtn.setToolTipText(
            "Re-encode every button's audio to disk cache in the background");
        bar.add(regenBtn);
        bar.addSeparator();

        // ── Settings ──────────────────────────────────────────────────────────
        JButton settingsBtn = btn("⚙ Settings", this::openSettings);
        settingsBtn.setToolTipText("Application settings: audio devices, colours");
        bar.add(settingsBtn);
        bar.addSeparator();

        // ── Save / Load ───────────────────────────────────────────────────────
        bar.add(btn("Save Layout…", this::saveLayout));
        bar.add(btn("Load Layout…", this::loadLayout));
        bar.addSeparator();


        add(bar, BorderLayout.NORTH);
    }

    private static JButton btn(String text, Runnable action) {
        JButton b = new JButton(text);
        b.addActionListener(e -> action.run());
        return b;
    }

    // ── settings ──────────────────────────────────────────────────────────────

    private void openSettings() {
        AppSettingsDialog dlg = new AppSettingsDialog(this, settings);
        if (dlg.isConfirmed()) {
            settings = dlg.getResult();
            if (dlg.isRevertColorsRequested()) revertButtonColors();
            applySettings();
        }
    }

    private static Color parseHexColor(String hex, Color fallback) {
        try { return Color.decode(hex); } catch (Exception e) { return fallback; }
    }

    /** Clear the "clicked" state of every button on every page. */
    private void revertButtonColors() {
        for (GridPanel page : pages)
            for (SoundButton b : page.getButtons()) b.data.clicked = false;
        repaintAllGrids();
    }

    private void applySettings() {
        audio.setMainDevice(settings.mainDeviceName);
        audio.setPreviewDevice(settings.previewDeviceName);
        audio.setAppSettings(settings);
        SoundButton.clickedColor = settings.clickColorEnabled
                ? parseHexColor(settings.clickedButtonColor, new Color(0xc0392b)) : null;
        // NOTE: do NOT clear the disk cache here — existing cache files remain
        // valid across device changes (they are codec-encoded PCM, not
        // device-specific).  Cache is cleared explicitly via the toolbar button
        // or when the user clicks "Regenerate Cache".
        repaintAllGrids();
    }

    private void repaintAllGrids() {
        pages.forEach(Component::repaint);
    }

    // ── tab management ────────────────────────────────────────────────────────

    public GridPanel addPage(String name) {
        String    pageId = UUID.randomUUID().toString();
        String    tabId  = UUID.randomUUID().toString();
        GridPanel grid   = new GridPanel(pageId);
        wireGrid(grid);
        pages.add(grid);
        tabIds.add(tabId);
        tabs.addTab(name, grid);
        tabs.setSelectedIndex(tabs.getTabCount() - 1);
        return grid;
    }

    /** Index 0 is the help tab, index 1 the TTS tab; page tabs start at index 2. */
    private static final int FIRST_PAGE_TAB = 2;

    private String getTabUuidAt(int tabIdx) {
        int pageIdx = tabIdx - FIRST_PAGE_TAB;
        if (pageIdx >= 0 && pageIdx < tabIds.size()) return tabIds.get(pageIdx);
        return "";
    }

    private void newTab() {
        String name = JOptionPane.showInputDialog(this, "Tab name:",
                "Page " + (tabs.getTabCount() - FIRST_PAGE_TAB + 1));
        if (name != null && !name.isBlank()) addPage(name.trim());
    }

    private void renameTab() {
        int idx = tabs.getSelectedIndex();
        if (idx < FIRST_PAGE_TAB) {
            JOptionPane.showMessageDialog(this, "The Help and TTS tabs cannot be renamed.");
            return;
        }
        String name = JOptionPane.showInputDialog(this, "New name:", tabs.getTitleAt(idx));
        if (name != null && !name.isBlank()) tabs.setTitleAt(idx, name.trim());
    }

    private void deleteTab() {
        int idx = tabs.getSelectedIndex();
        if (idx < FIRST_PAGE_TAB) {
            JOptionPane.showMessageDialog(this, "The Help and TTS tabs cannot be deleted.");
            return;
        }
        // Need at least one page tab remaining (plus the help tab)
        if (tabs.getTabCount() <= FIRST_PAGE_TAB + 1) {
            JOptionPane.showMessageDialog(this, "At least one page tab must remain.");
            return;
        }
        if (JOptionPane.showConfirmDialog(this,
                "Delete this tab and all its buttons?", "Confirm",
                JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
            int pageIdx = idx - FIRST_PAGE_TAB;
            pages.remove(pageIdx);
            tabIds.remove(pageIdx);
            tabs.removeTabAt(idx);
        }
    }

    private GridPanel currentPage() {
        int idx = tabs.getSelectedIndex();
        int pageIdx = idx - FIRST_PAGE_TAB;
        return (pageIdx >= 0 && pageIdx < pages.size()) ? pages.get(pageIdx) : null;
    }

    /** Resize all buttons on all pages (height 40, width from caption) and lay
     *  them out left-to-right in a row; when the visible page width is full,
     *  continue on a new row below. Buttons are sorted alphabetically
     *  by caption (case-insensitive). */
    private void autoSizeAllButtons() {
        final int startX = 40, startY = 40, gap = 10;
        for (GridPanel page : pages) {
            List<SoundButton> sorted = new ArrayList<>(page.getButtons());
            // Alphabetical by caption (case-insensitive); ties keep current position order
            sorted.sort(Comparator.<SoundButton, String>comparing(
                            b -> b.data.caption == null ? "" : b.data.caption.trim(),
                            String.CASE_INSENSITIVE_ORDER)
                        .thenComparingInt(b -> b.data.y)
                        .thenComparingInt(b -> b.data.x));

            // Rightmost x a button may end at: visible width minus a right margin.
            // (A page that isn't laid out yet reports 0, so fall back to 1200.)
            int limitX = page.getWidth() > 0 ? page.getWidth() - startX : 1200;

            int x = startX, y = startY;
            for (SoundButton b : sorted) {
                b.data.autoSize();
                // No room left in this row -> start a new row below
                if (x > startX && x + b.data.w > limitX) {
                    x = startX;
                    y += ButtonData.AUTO_HEIGHT + gap;
                }
                b.data.x = x;
                b.data.y = y;
                x += b.data.w + gap;
            }
            page.resetPan();   // also repaints; brings the layout into view
        }
    }

    /** Called by the TTS tab: add a button playing the generated MP3. */
    private void addTtsButton(String caption, String mp3Path) {
        if (pages.isEmpty()) return;
        GridPanel target;
        if (pages.size() == 1) {
            target = pages.get(0);
        } else {
            String[] names = new String[pages.size()];
            for (int i = 0; i < names.length; i++) names[i] = tabs.getTitleAt(i + FIRST_PAGE_TAB);
            Object sel = JOptionPane.showInputDialog(this, "Add the button to which page?",
                    "Add as button", JOptionPane.QUESTION_MESSAGE, null, names, names[0]);
            if (sel == null) return;
            target = pages.get(Arrays.asList(names).indexOf(sel));
        }
        Point spot = nextFreeSpot(target, 140, 80);
        ButtonData d = new ButtonData(spot.x, spot.y, 140, 80);
        d.caption  = caption;
        d.mp3Path  = mp3Path;
        d.colorHex = settings.defaultButtonColor;
        d.id       = UUID.randomUUID().toString();
        target.addButton(d);
        tabs.setSelectedIndex(pages.indexOf(target) + FIRST_PAGE_TAB);
    }

    private void newButtonCurrent() {
        GridPanel p = currentPage();
        if (p == null) return;
        Point spot = nextFreeSpot(p, 140, 80);   // same size as addButtonAt() creates
        addButtonAt(p, spot.x, spot.y, true);
    }

    /** First free spot for a w x h button, scanning left to right across the
     *  visible page width, then row by row downward. Free = not overlapping
     *  any existing button (with a 10 px gap). Falls back to (40, 40). */
    private Point nextFreeSpot(GridPanel page, int w, int h) {
        final int startX = 40, startY = 40, gap = 10, step = 10, maxY = 3000;
        int limitX = page.getWidth() > 0 ? page.getWidth() - startX : 1200;
        for (int y = startY; y + h <= maxY; y += step) {
            for (int x = startX; x + w <= limitX || x == startX; x += step) {
                Rectangle cand = new Rectangle(x, y, w + gap, h + gap);
                boolean free = true;
                for (SoundButton b : page.getButtons()) {
                    if (cand.intersects(b.bounds())) { free = false; break; }
                }
                if (free) return new Point(x, y);
            }
        }
        return new Point(startX, startY);
    }

    // ── wire grid callbacks ───────────────────────────────────────────────────

    private void wireGrid(GridPanel grid) {

        // Left-click → play on main device
        grid.onPlay = (page, btn) -> doPlay(btn);

        // Double-click → properties dialog
        grid.onDoubleClick = (page, btn) -> openProperties(page, btn);

        // Right-click on a button → popup menu
        grid.onButtonRightClick = (page, btn) -> {
            lastRightClickedBtn  = btn;
            lastRightClickedPage = page;

            JPopupMenu m = new JPopupMenu();
            m.add(menuItem("▶  Play",              () -> doPlay(btn)));
            m.add(menuItem("🔊  Preview (alt. device)  –  Shift+right-click", () -> doPreview(btn)));
            m.addSeparator();
            m.add(menuItem("Edit properties…",     () -> openProperties(page, btn)));
            m.addSeparator();
            m.add(menuItem("Delete button",        () -> page.removeButton(btn)));

            // Find the screen position of the button for the popup
            Point panelPos = SwingUtilities.convertPoint(
                grid, btn.data.x, btn.data.y, grid);
            m.show(grid, btn.data.x + btn.data.w / 2, btn.data.y + btn.data.h / 2);
        };

        // Shift + right-click on a button → preview on the alternate device
        grid.onButtonPreview = (page, btn) -> {
            lastRightClickedBtn  = btn;
            lastRightClickedPage = page;
            doPreview(btn);
        };

        // Right-click on empty canvas → create button
        grid.onCanvasRightClick = (page, x, y) -> {
            lastRightClickedBtn  = null;
            lastRightClickedPage = page;
            JPopupMenu m = new JPopupMenu();
            m.add(menuItem("New button here", () -> addButtonAt(page, x, y, true)));
            m.show(page, x, y);
        };

        // Drag-to-other-tab
        grid.onDragToOtherTab = (sourcePage, btn) -> {
            pendingCrossTabButton = btn;
            pendingSourcePage     = sourcePage;
        };
    }

    // ── playback ──────────────────────────────────────────────────────────────

    /** The last button that was played — used by the toolbar ▶ replay button. */
    private SoundButton lastPlayedBtn  = null;
    private String      lastPlayedTabId = "";

    private void doPlay(SoundButton btn) {
        
        AppLogger.info("doPlay method is called");
        
        if (btn.data.mp3Path == null || btn.data.mp3Path.isBlank()) {
            JOptionPane.showMessageDialog(this,
                "Right-click this button and set an audio file first.",
                "No sound assigned", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String tabId = getTabUuidAt(tabs.getSelectedIndex());
        lastPlayedBtn   = btn;
        lastPlayedTabId = tabId;
        if (settings.clickColorEnabled) {
            btn.data.clicked = true;      // drawn in the "clicked" colour until reverted in Settings
            repaintAllGrids();
        }
        audio.play(btn.data, tabId, msg -> SwingUtilities.invokeLater(() ->
            JOptionPane.showMessageDialog(this, msg, "Playback error",
                                          JOptionPane.ERROR_MESSAGE)));
        SwingUtilities.invokeLater(this::updateTransportState);
    }

    private void doPreview(SoundButton btn) {
        AppLogger.info("doPreview method is called");
        if (btn.data.mp3Path == null || btn.data.mp3Path.isBlank()) {
            JOptionPane.showMessageDialog(this,
                "Right-click this button and set an audio file first.",
                "No sound assigned", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String previewDev = settings.previewDeviceName;
        if (previewDev.isBlank() && settings.mainDeviceName.isBlank()) {
            JOptionPane.showMessageDialog(this,
                "No preview device is configured.\n" +
                "Open ⚙ Settings and choose a Preview device.",
                "Preview device not set", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String tabId = getTabUuidAt(tabs.getSelectedIndex());
        boolean started = audio.preview(btn.data, tabId, msg -> SwingUtilities.invokeLater(() ->
            JOptionPane.showMessageDialog(this, msg, "Preview error",
                                          JOptionPane.ERROR_MESSAGE)));
        if (!started) {
            JOptionPane.showMessageDialog(this,
                "A normal playback is in progress.\n" +
                "Preview and playback can't run at the same time — stop the playback first.",
                "Preview unavailable", JOptionPane.INFORMATION_MESSAGE);
        }
    }

    /** Re-play the last played button from the start. */
    private void replayLast() {
        AppLogger.info("replayLast method is called");
        if (lastPlayedBtn == null) return;
        audio.stopAll();
        audio.play(lastPlayedBtn.data, lastPlayedTabId, msg -> SwingUtilities.invokeLater(() ->
            JOptionPane.showMessageDialog(this, msg, "Playback error",
                                          JOptionPane.ERROR_MESSAGE)));
        SwingUtilities.invokeLater(this::updateTransportState);
    }

    private void togglePause() {
        AppLogger.info("togglePause method is called");
        if (audio.isPlaying()) {
            audio.pause();
        } else if (audio.isPaused()) {
            audio.resume();
        }
        updateTransportState();
    }

    /** Update the enabled state and label of the transport buttons. */
    private void updateTransportState() {
        //AppLogger.info("updateTransportState method is called");
        boolean playing = audio.isPlaying();
        boolean paused  = audio.isPaused();
        boolean active  = playing || paused;

        btnPlay .setEnabled(lastPlayedBtn != null);
        btnPause.setEnabled(active);
        btnStop .setEnabled(active);
        btnPause.setText(playing ? "⏸" : "▶‖");  // ⏸ when playing, resume icon when paused

        if (!active) {
            progressBar.setValue(0);
            progressBar.setString("–");
        }
    }

    // ── TEMPORARY diagnostics: "progress bar does not update" ────────────────
    // Writes "[progress-diag]" lines to the log (app_output.log). It only logs when the
    // engine state changes, and every 2 s while a sound is active, so it stays small.
    // Remove this method and its call in refreshProgress() once the issue is solved.
    private String lastProgressShape = "";
    private long   lastProgressDiagMs = 0;

    private void logProgressDiag(double[] times) {
        boolean playing = audio.isPlaying();
        boolean paused  = audio.isPaused();
        String shape = playing + "|" + paused + "|" + (times == null);
        long now = System.currentTimeMillis();
        boolean active = playing || paused || times != null;
        if (!shape.equals(lastProgressShape) || (active && now - lastProgressDiagMs > 2000)) {
            AppLogger.info("[progress-diag] playing=" + playing + " paused=" + paused
                + " times=" + (times == null ? "null"
                               : String.format("%.2f/%.2f s", times[0], times[1]))
                + " bar=" + progressBar.getValue() + " '" + progressBar.getString() + "'"
                + " timerRunning=" + progressTimer.isRunning());
            lastProgressShape = shape;
            lastProgressDiagMs = now;
        }
    }

    /** Called by the 100 ms timer to refresh the progress bar. */
    private void refreshProgress() {
        double[] times = audio.getProgressSeconds();
        logProgressDiag(times);
        if (times == null) {
            // Clip finished or nothing active
            if (progressBar.getValue() > 0) {
                progressBar.setValue(0);
                progressBar.setString("–");
                updateTransportState();
            }
            return;
        }
        double elapsed = times[0];
        double total   = times[1];
        int    ticks   = (total > 0) ? (int)(elapsed / total * 1000) : 0;
        progressBar.setValue(ticks);
        progressBar.setString(String.format("%s / %s",
            formatSeconds(elapsed), formatSeconds(total)));
        updateTransportState();
    }

    /** Format seconds as m:ss (e.g. 1:07) or 0:ss for clips under a minute. */
    private static String formatSeconds(double sec) {
        int s = (int) sec;
        return String.format("%d:%02d", s / 60, s % 60);
    }

    // ── drag between tabs ─────────────────────────────────────────────────────

    private void installDragToTab() {
        Toolkit.getDefaultToolkit().addAWTEventListener(e -> {
            if (e.getID() != MouseEvent.MOUSE_RELEASED) return;
            if (pendingCrossTabButton == null) return;

            MouseEvent me     = (MouseEvent) e;
            Point      tabPt  = SwingUtilities.convertPoint(
                                    (Component) me.getSource(), me.getPoint(), tabs);
            int targetTabIdx = tabs.indexAtLocation(tabPt.x, tabPt.y);
            int sourceTabIdx = pages.indexOf(pendingSourcePage) + FIRST_PAGE_TAB;

            SoundButton moving = pendingCrossTabButton;
            GridPanel   source = pendingSourcePage;
            pendingCrossTabButton = null;
            pendingSourcePage     = null;

            // Ignore drops on the help tab or same tab
            if (targetTabIdx >= FIRST_PAGE_TAB && targetTabIdx != sourceTabIdx) {
                GridPanel target = pages.get(targetTabIdx - FIRST_PAGE_TAB);
                source.removeButton(moving);
                moving.data.x = 40; moving.data.y = 40;
                target.addButton(moving.data);
                tabs.setSelectedIndex(targetTabIdx);
            }
        }, AWTEvent.MOUSE_EVENT_MASK);
    }

    // ── button creation & properties ─────────────────────────────────────────

    private void addButtonAt(GridPanel page, int x, int y, boolean openDialog) {
        ButtonData d = new ButtonData(x, y, 140, 80);
        d.colorHex = settings.defaultButtonColor;
        // Assign UUID if not already set (should be empty for new buttons)
        if (d.id == null || d.id.isBlank()) {
            d.id = UUID.randomUUID().toString();
        }
        SoundButton btn = page.addButton(d);
        if (openDialog) openProperties(page, btn);
    }

    private void openProperties(GridPanel page, SoundButton btn) {
        hotkeyCapturePaused = true;
        ButtonPropertiesDialog dlg = new ButtonPropertiesDialog(this, btn.data, audio);
        hotkeyCapturePaused = false;
        if (dlg.isConfirmed()) {
            btn.data.applyFrom(dlg.getData());
            page.repaint();
            // Kick off background cache generation so the next play is instant.
            // When cacheNoDspButtons is true (the default), cache every button
            // including those with no DSP. When false, preCache() handles the
            // no-DSP skip internally (it returns immediately for no-DSP buttons).
            String tabId = getTabUuidAt(tabs.indexOfComponent(page));
            if (settings.cacheNoDspButtons) {
                // Force cache even for no-DSP buttons by encoding them as WAV
                audio.preCacheAll(btn.data, tabId,
                    msg -> SwingUtilities.invokeLater(() ->
                        JOptionPane.showMessageDialog(this, msg,
                            "Cache error", JOptionPane.WARNING_MESSAGE)));
            } else {
                audio.preCache(btn.data, tabId,
                    msg -> SwingUtilities.invokeLater(() ->
                        JOptionPane.showMessageDialog(this, msg,
                            "Cache error", JOptionPane.WARNING_MESSAGE)));
            }
        }
    }

    /**
     * Clears the entire cache then re-encodes every button on every page in
     * the background. A status bar message is shown while it runs.
     */
    private void regenerateAllCache() {
        AppLogger.info("regenerateAllCache method is called");
        int total = pages.stream().mapToInt(p -> p.getButtons().size()).sum();
        if (total == 0) {
            JOptionPane.showMessageDialog(this,
                "No buttons to cache.", "Regenerate Cache",
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        int confirm = JOptionPane.showConfirmDialog(this,
            "This will clear the existing cache and re-encode all " + total +
            " button(s) in the background.\nContinue?",
            "Regenerate Cache", JOptionPane.YES_NO_OPTION);
        if (confirm != JOptionPane.YES_OPTION) return;

        audio.clearCache();

        // Submit one pre-cache task per button across all pages
        for (int i = 0; i < pages.size(); i++) {
            String    tabId = (i < tabIds.size()) ? tabIds.get(i) : "";
            GridPanel page  = pages.get(i);
            for (SoundButton btn : page.getButtons()) {
                audio.preCache(btn.data, tabId,
                    msg -> SwingUtilities.invokeLater(() ->
                        JOptionPane.showMessageDialog(this, msg,
                            "Cache error", JOptionPane.WARNING_MESSAGE)));
            }
        }

        JOptionPane.showMessageDialog(this,
            "Regeneration started for " + total + " button(s).\n" +
            "Files will appear in the cache folder as each one finishes.",
            "Regenerate Cache", JOptionPane.INFORMATION_MESSAGE);
    }

    // ── global hotkeys ────────────────────────────────────────────────────────

    private void installGlobalHotkeys() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager()
            .addKeyEventDispatcher(e -> {
                if (e.getID() != KeyEvent.KEY_PRESSED) return false;
                if (hotkeyCapturePaused) return false;
                Component focused = KeyboardFocusManager
                        .getCurrentKeyboardFocusManager().getFocusOwner();
                if (focused instanceof JTextField || focused instanceof JSpinner
                        || focused instanceof JTextArea) return false;

                String combo = HotkeyUtil.format(e);
                if (combo == null) return false;

                for (int pi = 0; pi < pages.size(); pi++) {
                    String tabId = (pi < tabIds.size()) ? tabIds.get(pi) : "";
                    for (SoundButton btn : pages.get(pi).getButtons())
                        if (combo.equals(btn.data.hotkey)) {
                            AppLogger.info("[progress-diag] hotkey play: " + combo
                                + " (" + btn.data.caption + ")");
                            audio.play(btn.data, tabId, msg -> SwingUtilities.invokeLater(() ->
                                JOptionPane.showMessageDialog(this, msg,
                                    "Playback error", JOptionPane.ERROR_MESSAGE)));
                            return true;
                        }
                }

                // Space bar = Stop. Only a plain Space press in the main window,
                // and only if no button owns the "Space" hotkey (checked above).
                if (e.getKeyCode() == KeyEvent.VK_SPACE && e.getModifiersEx() == 0
                        && focused != null
                        && SwingUtilities.getWindowAncestor(focused) == this) {
                    audio.stopAll();
                    updateTransportState();
                    return true;   // consume: don't also "click" a focused toolbar button
                }
                return false;
            });
    }

    // ── save / load ───────────────────────────────────────────────────────────

    private void saveLayout() {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Save layout");
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
                "Soundboard layout (*.json)", "json"));
        fc.setSelectedFile(new java.io.File("soundboard.json"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;

        java.io.File file = fc.getSelectedFile();
        if (!file.getName().endsWith(".json"))
            file = new java.io.File(file.getAbsolutePath() + ".json");

        LayoutData layout = new LayoutData();
        // Removing sensitive parameters
        settings.execParam2 = " ";
        layout.settings = settings;
        // Start from FIRST_PAGE_TAB to skip the pinned help and TTS tabs
        for (int i = FIRST_PAGE_TAB; i < tabs.getTabCount(); i++) {
            LayoutData.TabData td = new LayoutData.TabData();
            int pageIdx = i - FIRST_PAGE_TAB;
            td.id   = (pageIdx < tabIds.size()) ? tabIds.get(pageIdx) : "";
            td.name = tabs.getTitleAt(i);
            if (pageIdx < pages.size())
                for (SoundButton b : pages.get(pageIdx).getButtons())
                    td.buttons.add(b.data);
            layout.tabs.add(td);
        }

        try (Writer w = new OutputStreamWriter(
                new FileOutputStream(file), StandardCharsets.UTF_8)) {
            gson.toJson(layout, w);
            JOptionPane.showMessageDialog(this, "Saved to:\n" + file.getAbsolutePath());
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "Save failed:\n" + ex.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void loadLayout() {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Load layout");
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
                "Soundboard layout (*.json)", "json"));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;

        try (Reader r = new InputStreamReader(
                new FileInputStream(fc.getSelectedFile()), StandardCharsets.UTF_8)) {
            LayoutData layout = gson.fromJson(r, LayoutData.class);

            // Remove only page tabs; keep the help (0) and TTS (1) tabs
            while (tabs.getTabCount() > FIRST_PAGE_TAB)
                tabs.removeTabAt(tabs.getTabCount() - 1);
            pages.clear();
            tabIds.clear();

            if (layout.settings != null) {
                settings = layout.settings;
                applySettings();
                audio.setAppSettings(settings);
            }

            if (layout.tabs == null || layout.tabs.isEmpty()) {
                addPage("Page 1"); return;
            }
            for (LayoutData.TabData td : layout.tabs) {
                String    tabId  = (td.id != null && !td.id.isBlank()) ? td.id : UUID.randomUUID().toString();
                String    pageId = UUID.randomUUID().toString();
                GridPanel page   = new GridPanel(pageId);
                wireGrid(page);
                pages.add(page);
                tabIds.add(tabId);
                tabs.addTab(td.name, page);

                // Load buttons and ensure each has an ID
                if (td.buttons != null) {
                    for (ButtonData bd : td.buttons) {
                        if (bd.id == null || bd.id.isBlank()) {
                            bd.id = UUID.randomUUID().toString();
                        }
                        page.addButton(bd);
                    }
                }
            }

            // After all tabs are loaded, warm the cache from disk.
            // For buttons that have a valid cache file already on disk the next
            // play will use it instantly (isCacheValid() returns true).
            // For buttons whose cache is missing or stale, kick off a background
            // pre-cache so they are ready before the user hits play.
            populateCacheFromDisk();

        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "Load failed:\n" + ex.getMessage(),
                    "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * After loading a layout, scan the cache directory for each tab and
     * pre-cache any button whose cache file is absent or out-of-date.
     * Buttons whose cache file already exists on disk need no action — the
     * audio engine reads them directly on the next play.
     */
    private void populateCacheFromDisk() {
        boolean cacheAll = settings.cacheNoDspButtons;
        for (int i = 0; i < pages.size(); i++) {
            String    tabId = (i < tabIds.size()) ? tabIds.get(i) : "";
            GridPanel page  = pages.get(i);
            for (SoundButton btn : page.getButtons()) {
                if (btn.data.mp3Path == null || btn.data.mp3Path.isBlank()) continue;
                Consumer<String> onErr = msg -> SwingUtilities.invokeLater(() ->
                    JOptionPane.showMessageDialog(this, msg,
                        "Cache error", JOptionPane.WARNING_MESSAGE));
                if (cacheAll) {
                    audio.preCacheAll(btn.data, tabId, onErr);
                } else {
                    audio.preCache(btn.data, tabId, onErr);
                }
            }
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static JMenuItem menuItem(String text, Runnable action) {
        JMenuItem item = new JMenuItem(text);
        item.addActionListener(e -> action.run());
        return item;
    }
}
