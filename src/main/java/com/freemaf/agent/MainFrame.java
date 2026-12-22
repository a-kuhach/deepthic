
package com.freemaf.agent;



import javax.swing.AbstractAction;

import javax.swing.ActionMap;

import javax.swing.BorderFactory;

import javax.swing.BoxLayout;

import javax.swing.InputMap;

import javax.swing.JButton;

import javax.swing.JComponent;

import javax.swing.JFrame;

import javax.swing.JLabel;

import javax.swing.JOptionPane;

import javax.swing.JPanel;

import javax.swing.JScrollPane;

import javax.swing.JTextArea;

import javax.swing.KeyStroke;

import javax.swing.SwingConstants;

import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;

import java.awt.BorderLayout;

import java.awt.Color;

import java.awt.Dimension;

import java.awt.Font;

import java.awt.GridBagConstraints;

import java.awt.GridBagLayout;

import java.awt.GridLayout;

import java.awt.Insets;

import java.awt.event.ActionEvent;

import java.awt.event.InputEvent;

import java.awt.event.KeyEvent;

import java.awt.event.MouseAdapter;

import java.awt.event.MouseEvent;

import java.io.IOException;

import java.nio.charset.StandardCharsets;

import java.nio.file.Files;

import java.nio.file.Path;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;



// DECISION D56 governs the start gate; D32 + D11 govern the control surface of this frame:
//   D56 [j05:S2-CHUNK1-PLAN-AMEND-D56-20261216]: instance 1 hosts ONLY the executor role; Play is
//   blocked while the pool holds fewer than two accounts; the start gate loops the add-profile flow
//   until two accounts exist; a decline or a failed login aborts the start with no instance launched.
//   D32 [j01]: the UI shows only the pause countdown; the add-account button appears only during a pause.
//   D11 [j01]: the speed button is hidden only; SpeedMode stays frozen at the INSTANT constant.
//   The one-new-profile recovery on double exhaustion is the 2.3R10 amendment
//   [j05:S2-2.3R10-AMEND-20261217_201622]; it relaunches the executor on a fresh current profile.
public final class MainFrame extends JFrame {



    private static final int[] FONT_SIZES = {10, 12, 18};

    private static final int STATUS_RECT_WIDTH_PX = 170;



    private final ChatConsole chatConsole = new ChatConsole();

    private final ConsolePanel psConsolePanel = new ConsolePanel();

    private final JTextArea inputArea = new JTextArea(5, 40);

    private final java.util.List<java.io.File> attachedFiles = new java.util.ArrayList<>();

    private final JPanel attachmentsListPanel = new JPanel();



    private javax.swing.JScrollPane attachmentsScroll;

    private javax.swing.JButton sendButton;

    private javax.swing.JButton startButton;



    private final JLabel statusLabel = new JLabel("Stopped");

    private final JLabel statusIndicator = new JLabel();

    private final JLabel cooldownLabel = new JLabel();
    private javax.swing.Timer cooldownTimer;
    private javax.swing.JButton addAccountButton;
    private JButton clearAccountsButton;



    private final PromptQueue promptQueue = new PromptQueue();

    private final ProcessManager processManager = new ProcessManager();

    private final Config config;

    private final QwenSession qwenSession;

    private final PowerShellExecutor powerShellExecutor;

    private final ContextPackager contextPackager;

    private final GlobalHotkeyListener hotkeyListener;



    private int fontLevel = 1;



    private volatile boolean startSequenceRunning;

    private volatile Thread startSequenceThread;

    private volatile long lastStopAtMs;

    private volatile boolean userMessageQueuedForStart;

    private static final boolean RECONNECT_FAIL_ONCE = Boolean.getBoolean("freemaf.reconnect.failOnce");
    private boolean injectedFailureConsumed = false;
    private static final long START_DEBUG_DELAY_MS = Long.getLong("freemaf.start.delayMs", 0L);
    private volatile CompletableFuture<Void> pendingCdpStart;
    private volatile AutomationLoop currentLoop;
    private volatile boolean recoveryRunning = false;
    private volatile Thread cdpLoopThread;

    // DECISION purge-reentrancy guard [j14:A14-DEFAULTS-ACCEPTED-20261221]:
    //   button is disabled-not-hidden (D-c); this guard prevents double execution.
    private final java.util.concurrent.atomic.AtomicBoolean purgeRunning = new java.util.concurrent.atomic.AtomicBoolean(false);

    private final com.freemaf.agent.cdp.CdpBootstrap cdpBootstrap;



    private StatusMarker.State currentState = StatusMarker.State.STOPPED;



    public MainFrame(Config config) {

        super(resolveWindowTitle());

        this.config = config;
        HistoryService.setMaxFilesPerSubfolder(config.getHistoryMaxFilesPerSubfolder());

        this.cdpBootstrap = new com.freemaf.agent.cdp.CdpBootstrap(config);
            this.cdpBootstrap.setStatusSink(this::appendSystem);
        this.qwenSession = new QwenSession(config, this.cdpBootstrap);
        this.qwenSession.setDebugSink(this::appendDebug);
            AppLogger.info("MainFrame: CDP mode enabled");

        this.powerShellExecutor = new PowerShellExecutor(processManager, config);

        this.contextPackager = new ContextPackager();

        this.hotkeyListener = new GlobalHotkeyListener(this::stopAction);

        this.qwenSession.setSpeedMode(SpeedMode.fromName(config.get("speed.mode", "INSTANT")));


        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);

        addWindowListener(new WindowAdapter() {

            @Override public void windowClosing(WindowEvent e) {

                CompletableFuture<Void> p = pendingCdpStart;

                if (p != null && !p.isDone()) {

                    try { p.get(5, TimeUnit.SECONDS); }

                    catch (Exception ignore) { }

                }

                dispose();

                System.exit(0);

            }

        });


        setSize(1200, 800);

        setLocationRelativeTo(null);

        setLayout(new BorderLayout());

        add(buildCenterPanel(), BorderLayout.CENTER);

        add(buildBottomPanel(), BorderLayout.SOUTH);

        restoreChatHistory();

        applyWhiteText(getContentPane());

        installPressFeedbackRecursive(getContentPane());

        updateStatusIndicator();

        updateStartButton();

        new Thread(hotkeyListener, "GlobalHotkey").start();

    }



    private static String resolveWindowTitle() {

        try {

            String name = Path.of(".").toAbsolutePath().normalize().getFileName().toString();

            if (name == null || name.isBlank()) name = "Project";

            return name + " - Deepthic";

        } catch (RuntimeException e) { return "Project - Deepthic"; }

    }



    private static void applyWhiteText(java.awt.Container c) {

        for (java.awt.Component comp : c.getComponents()) {

            if (comp instanceof JButton btn) {

                btn.setForeground(DarkTheme.BUTTON_TEXT);

                btn.setBackground(DarkTheme.BUTTON);

                btn.setOpaque(true);

                btn.setContentAreaFilled(true);

                btn.setBorderPainted(true);

                btn.setFocusPainted(false);

            } else if (comp instanceof JLabel lbl) {

                lbl.setForeground(DarkTheme.FG);

            }

            if (comp instanceof java.awt.Container) applyWhiteText((java.awt.Container) comp);

        }

    }



    private static void installPressFeedbackRecursive(java.awt.Container c) {

        for (java.awt.Component comp : c.getComponents()) {

            if (comp instanceof JButton btn) installPressFeedback(btn);

            if (comp instanceof java.awt.Container) installPressFeedbackRecursive((java.awt.Container) comp);

        }

    }



    private static void installPressFeedback(JButton b) {

        b.addMouseListener(new MouseAdapter() {

            @Override public void mousePressed(MouseEvent e) {

                if (b.isEnabled()) b.setBackground(DarkTheme.BUTTON.darker());

            }

            @Override public void mouseReleased(MouseEvent e) {

                b.setBackground(DarkTheme.BUTTON);

            }

            @Override public void mouseExited(MouseEvent e) {

                b.setBackground(DarkTheme.BUTTON);

            }

        });

    }



    private JComponent createDivider() {

        JPanel divider = new JPanel();

        divider.setBackground(DarkTheme.DIVIDER);

        divider.setPreferredSize(new Dimension(AgentConstants.DIVIDER_THICKNESS_PX, 1));

        divider.setMinimumSize(new Dimension(AgentConstants.DIVIDER_THICKNESS_PX, 1));

        return divider;

    }



    private JButton createTwoLineButton(String topText, String bottomText) {

        JButton btn = new JButton("<html><center>" + topText + "<br>" + bottomText + "</center></html>");

        btn.setContentAreaFilled(true);

        return btn;

    }



    private JPanel buildCenterPanel() {

        JPanel center = new JPanel(new GridLayout(1, 2));

        JPanel left = new JPanel(new BorderLayout());

        left.add(new JLabel("Chat"), BorderLayout.NORTH);

        left.add(chatConsole, BorderLayout.CENTER);

        JPanel right = new JPanel(new BorderLayout());

        right.add(new JLabel("PS Console"), BorderLayout.NORTH);

        right.add(psConsolePanel, BorderLayout.CENTER);

        center.add(left);

        center.add(right);

        return center;

    }



    private JPanel buildBottomPanel() {

        JPanel bottom = new JPanel(new GridBagLayout());

        bottom.setBackground(DarkTheme.BG);

        GridBagConstraints gbc = new GridBagConstraints();

        gbc.gridx = 0;

        gbc.weightx = 1.0;

        gbc.weighty = AgentConstants.BOTTOM_ROW_WEIGHT;

        gbc.fill = GridBagConstraints.BOTH;

        gbc.gridy = 0; bottom.add(buildRow1(), gbc);

        gbc.gridy = 1; bottom.add(buildRow2(), gbc);

        gbc.gridy = 2; bottom.add(buildRow3(), gbc);

        gbc.gridy = 3; bottom.add(buildRow4(), gbc);

        return bottom;

    }



    /** Row 1 - status rectangle first (left), then 7 buttons, in a single horizontal line. */

    private JPanel buildRow1() {

        JPanel row1 = new JPanel(new GridBagLayout());

        row1.setBackground(DarkTheme.BG);



        // Status rectangle: indicator top-left corner, state label centered inside.

        statusIndicator.setPreferredSize(new Dimension(AgentConstants.STATUS_INDICATOR_SIZE_PX, AgentConstants.STATUS_INDICATOR_SIZE_PX));

        statusIndicator.setMinimumSize(new Dimension(AgentConstants.STATUS_INDICATOR_SIZE_PX, AgentConstants.STATUS_INDICATOR_SIZE_PX));

        statusIndicator.setMaximumSize(new Dimension(AgentConstants.STATUS_INDICATOR_SIZE_PX, AgentConstants.STATUS_INDICATOR_SIZE_PX));

        statusIndicator.setOpaque(true);

        statusIndicator.setBorder(BorderFactory.createLineBorder(Color.DARK_GRAY));

        statusLabel.setHorizontalAlignment(SwingConstants.CENTER);



        JPanel statusRect = new JPanel(new GridBagLayout());

        statusRect.setBackground(DarkTheme.BG);

        statusRect.setBorder(BorderFactory.createLineBorder(Color.DARK_GRAY));

        GridBagConstraints si = new GridBagConstraints();

        si.gridx = 0; si.gridy = 0;

        si.anchor = GridBagConstraints.NORTHWEST;

        si.insets = new Insets(2, 4, 0, 0);

        statusRect.add(statusIndicator, si);

        GridBagConstraints st = new GridBagConstraints();

        st.gridx = 0; st.gridy = 0;

        st.weightx = 1.0; st.weighty = 1.0;

        st.fill = GridBagConstraints.BOTH;

        statusRect.add(statusLabel, st);
        cooldownLabel.setHorizontalAlignment(SwingConstants.CENTER);
        cooldownLabel.setFont(cooldownLabel.getFont().deriveFont(10f));
        cooldownLabel.setForeground(new Color(255, 165, 0));
        cooldownLabel.setVisible(false);
        GridBagConstraints cd = new GridBagConstraints();
        cd.gridx = 0; cd.gridy = 1;
        cd.anchor = GridBagConstraints.SOUTH;
        cd.insets = new Insets(0, 0, 2, 0);
        statusRect.add(cooldownLabel, cd);
        cooldownTimer = new javax.swing.Timer(1000, e -> refreshCooldownUi());

        statusRect.setPreferredSize(new Dimension(STATUS_RECT_WIDTH_PX, AgentConstants.ROW1_BUTTON_MIN_HEIGHT_PX));

        statusRect.setMinimumSize(new Dimension(STATUS_RECT_WIDTH_PX, AgentConstants.ROW1_BUTTON_MIN_HEIGHT_PX));



        JButton fontDown = new JButton("a-");

        JButton fontUp = new JButton("A+");

        startButton = createTwoLineButton(StartButtonGlyph.glyph(currentState, false), "Shift+F12");

        JButton restartButton = new JButton("Restart Plan");

        JButton calibrationButton = new JButton("Reconnect");

        JButton clearChatButton = new JButton("Clear Chat");
        addAccountButton = new JButton("Add Account");
        addAccountButton.setVisible(false);

        clearAccountsButton = new JButton("Clear Accounts");



        JButton[] buttons = {fontDown, fontUp, startButton, restartButton, calibrationButton, clearChatButton, addAccountButton, clearAccountsButton};

        int btnHeight = AgentConstants.ROW1_BUTTON_MIN_HEIGHT_PX;

        for (JButton b : buttons) {

            Dimension pref = b.getPreferredSize();

            b.setPreferredSize(new Dimension(pref.width, btnHeight));

            b.setMinimumSize(new Dimension(0, btnHeight));

        }



        GridBagConstraints gbc = new GridBagConstraints();

        gbc.gridy = 0;

        gbc.fill = GridBagConstraints.BOTH;

        gbc.weighty = 1.0;

        int col = 0;



        gbc.gridx = col++; gbc.weightx = 0; gbc.insets = new Insets(2, 2, 2, 2);

        row1.add(statusRect, gbc);



        for (JButton b : buttons) {

            gbc.gridx = col++; gbc.weightx = 0; gbc.insets = new Insets(2, 0, 2, 0);

            row1.add(createDivider(), gbc);

            gbc.gridx = col++; gbc.weightx = 1.0; gbc.insets = new Insets(2, 2, 2, 2);

            row1.add(b, gbc);

        }



        startButton.addActionListener(e -> handleStartButtonClick());

        restartButton.addActionListener(e -> restartAction());

        calibrationButton.addActionListener(e -> reconnectAction());

        clearChatButton.addActionListener(e -> clearChatAction());
        addAccountButton.addActionListener(e -> offerCooldownAddAccount());
        clearAccountsButton.addActionListener(e -> purgeAccountsAction());

        fontDown.addActionListener(e -> adjustFont(-1));

        fontUp.addActionListener(e -> adjustFont(+1));

        return row1;

    }



    private JPanel buildRow2() {

        JPanel row2 = new JPanel(new BorderLayout());

        row2.setBackground(DarkTheme.BG);

        JButton attachFilesButton = new JButton("Attach Files");

        attachFilesButton.addActionListener(e -> attachFilesAction());

        attachmentsListPanel.setLayout(new BoxLayout(attachmentsListPanel, BoxLayout.Y_AXIS));

        attachmentsListPanel.setBackground(DarkTheme.BG);

        attachmentsScroll = new JScrollPane(attachmentsListPanel);

        attachmentsScroll.setBorder(null);

        attachmentsScroll.getViewport().setBackground(DarkTheme.BG);

        attachmentsScroll.setVisible(false);

        row2.add(attachmentsScroll, BorderLayout.CENTER);

        JPanel attachButtons = new JPanel(new java.awt.GridLayout(1, 1, 4, 0));
        attachButtons.setBackground(DarkTheme.BG);
        attachButtons.add(attachFilesButton);
        row2.add(attachButtons, BorderLayout.EAST);

        return row2;

    }



    private JPanel buildRow3() {

        JPanel row3 = new JPanel(new BorderLayout());

        row3.setBackground(DarkTheme.BG);

        inputArea.setLineWrap(true);

        inputArea.setWrapStyleWord(true);

        inputArea.setBackground(DarkTheme.FIELD);

        inputArea.setForeground(DarkTheme.FG);

        inputArea.setCaretColor(DarkTheme.FG);

        inputArea.setFont(new Font("Monospaced", Font.PLAIN, 12));

        InputMap im = inputArea.getInputMap();

        ActionMap am = inputArea.getActionMap();

        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "submit");

        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK), "insert-break");

        am.put("submit", new AbstractAction() {

            @Override public void actionPerformed(ActionEvent e) { submitPrompt(); }

        });

        JScrollPane inputScroll = new JScrollPane(inputArea);

        inputScroll.setBackground(DarkTheme.BG);

        inputScroll.getViewport().setBackground(DarkTheme.FIELD);

        javax.swing.TransferHandler defaultTH = inputArea.getTransferHandler();

        javax.swing.TransferHandler attachHandler = buildAttachmentTransferHandler(defaultTH);

        inputArea.setTransferHandler(attachHandler);

        inputArea.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {

            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { updateSendButtonState(); }

            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { updateSendButtonState(); }

            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { updateSendButtonState(); }

        });

        row3.add(inputScroll, BorderLayout.CENTER);

        return row3;

    }



    /** Row 4 - full-width SEND button: SEND label followed by spaced "[Enter]" hint. */

    private JPanel buildRow4() {

        JPanel row4 = new JPanel(new BorderLayout());

        row4.setBackground(DarkTheme.BG);

        sendButton = new JButton("<html>SEND&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;<font color='#C0C0C0'>[Enter]</font></html>");

        sendButton.setHorizontalAlignment(SwingConstants.CENTER);

        sendButton.addActionListener(e -> submitPrompt());

        row4.add(sendButton, BorderLayout.CENTER);

        return row4;

    }



    private void adjustFont(int delta) {

        int newLevel = Math.max(0, Math.min(FONT_SIZES.length - 1, fontLevel + delta));

        if (newLevel == fontLevel) return;

        fontLevel = newLevel;

        int size = FONT_SIZES[fontLevel];

        chatConsole.setFontSize(size);

        psConsolePanel.setFontSize(size);

        inputArea.setFont(new Font("Monospaced", Font.PLAIN, size));

    }



    private void attachFilesAction() {

        javax.swing.JFileChooser chooser = new javax.swing.JFileChooser();

        chooser.setMultiSelectionEnabled(true);

        int result = chooser.showOpenDialog(this);

        if (result != javax.swing.JFileChooser.APPROVE_OPTION) return;

        java.io.File[] selected = chooser.getSelectedFiles();

        if (selected == null || selected.length == 0) return;

        addAttachedFiles(java.util.Arrays.asList(selected));

    }



    private void addAttachedFiles(java.util.List<java.io.File> files) {

        java.util.List<java.io.File> candidate = new java.util.ArrayList<>(attachedFiles);

        candidate.addAll(files);

        AttachmentValidator.Limits limits = new AttachmentValidator.Limits(
                config.getAttachmentsMaxFiles(), config.getAttachmentsMaxSizeMb() * 1024L * 1024L);
        AttachmentValidator.ValidationResult r = AttachmentValidator.validate(candidate, limits);

        if (!r.valid()) {

            javax.swing.JOptionPane.showMessageDialog(this, r.error(),

                    "Attachment error", javax.swing.JOptionPane.ERROR_MESSAGE);

            return;

        }

        attachedFiles.clear();

        attachedFiles.addAll(candidate);

        rebuildAttachmentsList();

        updateSendButtonState();

    }



    private void rebuildAttachmentsList() {

        if (attachmentsListPanel == null) return;

        attachmentsListPanel.removeAll();

        if (attachedFiles.isEmpty()) {

            if (attachmentsScroll != null) attachmentsScroll.setVisible(false);

        } else {

            if (attachmentsScroll != null) {

                int rows = attachedFiles.size();

                int height = Math.min(rows * 24, 96);

                attachmentsScroll.setPreferredSize(new Dimension(200, height));

                attachmentsScroll.setVisible(true);

            }

            for (int i = 0; i < attachedFiles.size(); i++) {

                final int idx = i;

                java.io.File f = attachedFiles.get(i);

                JPanel row = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 0));

                row.setBackground(DarkTheme.BG);

                JLabel name = new JLabel(f.getName());

                name.setForeground(DarkTheme.FG);

                JButton removeBtn = new JButton("\u2715");

                removeBtn.setMargin(new java.awt.Insets(0, 6, 0, 6));

                removeBtn.setForeground(DarkTheme.BUTTON_TEXT);

                removeBtn.setBackground(DarkTheme.BUTTON);

                removeBtn.setFocusPainted(false);

                removeBtn.addActionListener(e -> {

                    attachedFiles.remove(idx);

                    rebuildAttachmentsList();

                    updateSendButtonState();

                });

                row.add(name);

                row.add(removeBtn);

                attachmentsListPanel.add(row);

            }

        }

        attachmentsListPanel.revalidate();

        attachmentsListPanel.repaint();

        java.awt.Container parent = attachmentsListPanel.getParent();

        if (parent != null) { parent.revalidate(); parent.repaint(); }

        java.awt.Container content = getContentPane();

        if (content != null) { content.revalidate(); content.repaint(); }

    }



    private void updateSendButtonState() {

        if (sendButton == null) return;

        sendButton.setEnabled(SendButtonState.isEnabled(inputArea.getText(), attachedFiles.size()));

    }



    private javax.swing.TransferHandler buildAttachmentTransferHandler(javax.swing.TransferHandler delegate) {

        return new javax.swing.TransferHandler() {

            @Override public boolean canImport(TransferSupport support) {

                if (support.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor)) return true;

                return delegate != null && delegate.canImport(support);

            }

            @Override public boolean importData(TransferSupport support) {

                if (support.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor)) {

                    try {

                        @SuppressWarnings("unchecked")

                        java.util.List<java.io.File> files = (java.util.List<java.io.File>)

                                support.getTransferable().getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor);

                        addAttachedFiles(files);

                        return true;

                    } catch (Exception ex) {

                        AppLogger.warn("drag-and-drop import failed: " + ex.getMessage());

                        return false;

                    }

                }

                return delegate != null && delegate.importData(support);

            }

            @Override public int getSourceActions(javax.swing.JComponent c) {

                return delegate != null ? delegate.getSourceActions(c) : javax.swing.TransferHandler.COPY_OR_MOVE;

            }

            @Override public void exportToClipboard(javax.swing.JComponent comp, java.awt.datatransfer.Clipboard clip, int action) throws IllegalStateException {

                if (delegate != null) delegate.exportToClipboard(comp, clip, action);

            }

        };

    }




    private void restoreChatHistory() {

        List<ChatHistory.Entry> entries = ChatHistory.loadAll();

        for (ChatHistory.Entry e : entries) chatConsole.restoreEntry(e);

        if (!entries.isEmpty()) appendSystem("Chat history restored (" + entries.size() + " entries).");

    }



    private void clearChatAction() {

        ChatHistory.clear();

        chatConsole.clear();

        chatConsole.appendSystem("Chat history cleared.");

    }



    
private void submitPrompt() {

    String text = inputArea.getText().trim();

    java.util.List<java.io.File> files = new java.util.ArrayList<>(attachedFiles);

    if (!SendButtonState.isEnabled(text, files.size())) return;

    if (files.isEmpty()) {

        chatConsole.appendUser(text);

    } else {

        StringBuilder sb = new StringBuilder();

        if (!text.isEmpty()) sb.append(text).append(System.lineSeparator());

        sb.append("Attached files:");

        for (java.io.File f : files) sb.append(System.lineSeparator()).append("  - ").append(f.getName());

        chatConsole.appendUser(sb.toString());

    }

    inputArea.setText("");

    attachedFiles.clear();

    rebuildAttachmentsList();

    updateSendButtonState();

    SubmitRoute route = computeSubmitRoute(currentState, currentLoop != null);

    switch (route) {

        case START -> {

            promptQueue.addUser(text, files);

            config.setResumeAfterStop(false);

            appendSystem("Auto-start (STOPPED -> Start).");

            userMessageQueuedForStart = true;

            startAction();

        }

        case RESUME -> {

            promptQueue.addUser(text, files);

            appendSystem("Resuming paused loop to deliver user message.");

            currentLoop.resumeAfterUserInput();

        }

        case PENDING -> {

            promptQueue.addPendingUserDuringWorking(text, files);

            if (!files.isEmpty()) {

                appendSystem("Сообщение и файлы будут переданы агенту со следующим шагом.");

            } else {

                appendSystem("Сообщение будет передано агенту со следующим шагом.");

            }

        }

        case QUEUE_ONLY -> {

            promptQueue.addUser(text, files);

        }

    }

}



enum SubmitRoute { START, RESUME, PENDING, QUEUE_ONLY }



static SubmitRoute computeSubmitRoute(StatusMarker.State state, boolean loopActive) {

    if (state == StatusMarker.State.STOPPED) return SubmitRoute.START;

    if (state == StatusMarker.State.PAUSED && loopActive) return SubmitRoute.RESUME;

    if (state == StatusMarker.State.WORKING && loopActive) return SubmitRoute.PENDING;

    return SubmitRoute.QUEUE_ONLY;

}

    enum PlayRoute { PENDING_START, TERMINAL_RECOVERY, COOLDOWN_ADD_ACCOUNT, RESUME, STOP, START }

    record PlayDispatchState(boolean pendingStartInFlight, boolean awaitingNewProfile,
            boolean cooldownPauseActive, boolean paused, boolean workingOrPlanning) {}

    static PlayRoute evaluatePlayDispatch(PlayDispatchState s) {
        if (s.pendingStartInFlight()) return PlayRoute.PENDING_START;
        if (s.awaitingNewProfile()) return PlayRoute.TERMINAL_RECOVERY;
        if (s.cooldownPauseActive()) return PlayRoute.COOLDOWN_ADD_ACCOUNT;
        if (s.paused()) return PlayRoute.RESUME;
        if (s.workingOrPlanning()) return PlayRoute.STOP;
        return PlayRoute.START;
    }




    private void startAction() {

        EmergencyStop.reset();

        if (startSequenceRunning) { appendSystem("Start already running."); return; }

        startSequenceRunning = true;

        setStatus(StatusMarker.State.WORKING);

        updateStartButton();

        Thread t = new Thread(this::startSequence, "StartSequence");

        this.startSequenceThread = t;

        t.start();

    }



    private void handleStartButtonClick() {
        AutomationLoop loop = currentLoop;
        PlayDispatchState state = new PlayDispatchState(
                pendingCdpStart != null && !pendingCdpStart.isDone(),
                loop != null && loop.isAwaitingNewProfile(),
                loop != null && loop.isPaused() && !loop.cooldownTargetNickname().isEmpty(),
                loop != null && loop.isPaused(),
                loop != null && (currentState == StatusMarker.State.WORKING
                        || currentState == StatusMarker.State.PLANNING));
        PlayRoute route = evaluatePlayDispatch(state);
        if (route == PlayRoute.PENDING_START) {
            setStatus(StatusMarker.State.PLANNING);
            return;
        }
        if (route == PlayRoute.TERMINAL_RECOVERY) {
            offerOneProfileRecovery();
            return;
        }
        if (route == PlayRoute.COOLDOWN_ADD_ACCOUNT) {
            offerCooldownAddAccount();
            return;
        }
        if (route == PlayRoute.RESUME) {
            appendSystem("Resuming session...");
            loop.resumeFromPause();
            stopCooldownUi();
            return;
        }
        if (route == PlayRoute.STOP) {
            stopAction();
            return;
        }
        if (startSequenceRunning) {
            appendSystem("Start already running.");
            return;
        }
        startAction();
    }



    /**
     * Step 2.3R10.2: from the terminal PAUSED state offer ONE add-profile login, reusing the
     * start-gate flow for a single account. On success the new account becomes the executor
     * current account, the executor instance relaunches on it and all migration state is reset.
     */
    private void offerOneProfileRecovery() {
        if (recoveryRunning) { appendSystem("Account recovery already running."); return; }
        recoveryRunning = true;
        setStatus(StatusMarker.State.PLANNING);
        CompletableFuture.runAsync(() -> {
            boolean recovered = false;
            try {
                if (cdpBootstrap == null) { appendSystem("Account recovery needs CDP mode."); return; }
                if (!showConfirmDialog(new ConfirmRequest(
                        "All Qwen models are exhausted on the executor account. Log in to ONE new account now?",
                        "New Qwen account required", JOptionPane.INFORMATION_MESSAGE))) {
                    appendSystem("Account recovery declined; the run stays paused.");
                    return;
                }
                QwenProfilePool pool = QwenProfilePool.production();
                pool.load();
                com.freemaf.agent.cdp.AddProfileFlow flow = new com.freemaf.agent.cdp.AddProfileFlow();
                com.freemaf.agent.cdp.AddProfileFlow.Result launched = flow.run(pool);
                com.freemaf.agent.cdp.AddProfileFlow.Result added;
                if (com.freemaf.agent.cdp.AddProfileFlow.REASON_WAITING_OK.equals(launched.reason())) {
                    appendSystem("Chrome opened for manual Qwen login on " + launched.dirName()
                            + "; press OK in the dialog after the login completes.");
                    int outcome = showQwenLoginOkDialog();
                    if (outcome == 0) {
                        added = flow.finishAfterUserOk(pool);
                    } else {
                        flow.cancelPending();
                        String why = "user-declined-login";
                        if (outcome == 2) why = com.freemaf.agent.cdp.AddProfileFlow.REASON_LOGIN;
                        added = new com.freemaf.agent.cdp.AddProfileFlow.Result(false, "", launched.dirName(), why);
                    }
                } else {
                    added = launched;
                }
                if (!added.ok()) {
                    appendSystem("New Qwen account NOT added: " + added.reason());
                    return;
                }
                pool.load();
                AutomationLoop loop = currentLoop;
                boolean reviewerPause = loop != null && loop.isReviewerRotationPause();
                // DECISION D72 [j13:S6-6.3.2-R2-APPROVAL] - recovery used to install the fresh account as
                //   EXECUTOR even when the pause came from reviewer exhaustion, so the reviewer slot stayed
                //   on the exhausted account and the D68 gate re-fired forever. Install into the starving
                //   role slot instead. Supersedes the S6 no-Java-edit wording (user approval 2026-12-20).
                if (reviewerPause) {
                    if (!pool.makeReviewerCurrent(added.dirName())) {
                        appendSystem("New Qwen account could not become the reviewer account.");
                        return;
                    }
                    appendSystem("New Qwen account is now the reviewer account: " + added.dirName());
                    cdpBootstrap.relaunchReviewerOnCurrentProfile();
                    cdpBootstrap.openReviewer();
                    cdpBootstrap.activateReviewer();
                } else {
                    if (!pool.makeCurrent(added.dirName())) {
                        appendSystem("New Qwen account could not become the executor current account.");
                        return;
                    }
                    appendSystem("New Qwen account is now the executor account: " + added.dirName());
                    cdpBootstrap.relaunchExecutorOnCurrentProfile();
                    cdpBootstrap.ensureExecutorTabFresh();
                }
                if (loop != null) { loop.resetMigrationStateForNewProfile(); }
                recovered = true;
                appendSystem((reviewerPause ? "Reviewer" : "Executor")
                        + " relaunched on the new profile; migration state reset.");
            } catch (Exception ex) {
                appendSystem("Account recovery failed: " + ex.getMessage());
            } finally {
                recoveryRunning = false;
                if (!recovered) setStatus(StatusMarker.State.PAUSED);
            }
        });
    }

    private void offerCooldownAddAccount() {
        if (recoveryRunning) { appendSystem("Account recovery already running."); return; }
        recoveryRunning = true;
        setStatus(StatusMarker.State.PLANNING);
        CompletableFuture.runAsync(() -> {
            boolean addedOk = false;
            try {
                if (cdpBootstrap == null) { appendSystem("Adding an account needs CDP mode."); return; }
                QwenProfilePool pool = QwenProfilePool.production();
                pool.load();
                com.freemaf.agent.cdp.AddProfileFlow flow = new com.freemaf.agent.cdp.AddProfileFlow();
                com.freemaf.agent.cdp.AddProfileFlow.Result launched = flow.run(pool);
                com.freemaf.agent.cdp.AddProfileFlow.Result added;
                if (com.freemaf.agent.cdp.AddProfileFlow.REASON_WAITING_OK.equals(launched.reason())) {
                    appendSystem("Chrome opened for manual Qwen login on " + launched.dirName()
                            + "; press OK in the dialog after the login completes.");
                    int outcome = showQwenLoginOkDialog();
                    if (outcome == 0) {
                        added = flow.finishAfterUserOk(pool);
                    } else {
                        flow.cancelPending();
                        String why = "user-declined-login";
                        if (outcome == 2) why = com.freemaf.agent.cdp.AddProfileFlow.REASON_LOGIN;
                        added = new com.freemaf.agent.cdp.AddProfileFlow.Result(false, "", launched.dirName(), why);
                    }
                } else {
                    added = launched;
                }
                if (!added.ok()) {
                    appendSystem("New Qwen account NOT added: " + added.reason());
                    return;
                }
                pool.load();
                AutomationLoop loop = currentLoop;
                if (loop == null) {
                    addedOk = true;
                    appendSystem("New Qwen account inserted as next: " + added.dirName());
                    return;
                }
                boolean reviewerPause = loop.isReviewerRotationPause();
                // DECISION D78 [j13:S6-6.3.2-R3-APPROVAL] - the cooldown add-account path only inserted the
                //   account as next and resumed the OLD exhausted instance, so a reviewer pause kept re-firing
                //   the gate and the stale activePool overwrote the insertion (C-run 2026-12-21: profile-11 lost).
                //   Install into the starving slot and relaunch like offerOneProfileRecovery; the relaunch reloads
                //   activePool. Supersedes the S6 no-Java-edit wording (user approval 2026-12-21).
                if (reviewerPause) {
                    if (!pool.makeReviewerCurrent(added.dirName())) {
                        appendSystem("New Qwen account could not become the reviewer account.");
                        return;
                    }
                    appendSystem("New Qwen account is now the reviewer account: " + added.dirName());
                    cdpBootstrap.relaunchReviewerOnCurrentProfile();
                    cdpBootstrap.openReviewer();
                    cdpBootstrap.activateReviewer();
                } else {
                    if (!pool.makeCurrent(added.dirName())) {
                        appendSystem("New Qwen account could not become the executor current account.");
                        return;
                    }
                    appendSystem("New Qwen account is now the executor account: " + added.dirName());
                    cdpBootstrap.relaunchExecutorOnCurrentProfile();
                    cdpBootstrap.ensureExecutorTabFresh();
                }
                loop.resetMigrationStateForNewProfile();
                addedOk = true;
                appendSystem((reviewerPause ? "Reviewer" : "Executor")
                        + " relaunched on the new profile; migration state reset.");
            } catch (Exception ex) {
                appendSystem("Add-account failed: " + ex.getMessage());
            } finally {
                recoveryRunning = false;
                if (!addedOk) setStatus(StatusMarker.State.PAUSED);
            }
        });
    }

    private void updateStartButton() {

        if (startButton == null) return;

        boolean userPaused = currentLoop != null && currentLoop.isPaused();

        String glyph = StartButtonGlyph.glyph(currentState, userPaused);

        startButton.setText("<html><center>" + glyph + "<br>Shift+F12</center></html>");

        refreshClearAccountsButton();

    }





    private void reconnectAction() {


            
                // Fix-D (C5, N-64/N-69): refuse Reconnect while the pipeline is active.

                // Closing/opening CDP tabs mid-prompt loses the in-flight prompt (silently).

                // User must press Play/Stop first; that nulls currentLoop.

                if (currentLoop != null) {

                    AppLogger.warn("reconnectAction: refusing — pipeline active (currentLoop != null)");

                    appendSystem("Pipeline is active. Stop the pipeline (Play/Stop button) before reconnecting.");

                    SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(MainFrame.this,

                            "Pipeline is active. Stop the pipeline (Play/Stop button) before reconnecting.",

                            "Reconnect", JOptionPane.WARNING_MESSAGE));

                    return;

                }

                appendSystem("Reconnecting CDP tabs: closing reviewer + executor, then reopening executor...");


            new Thread(() -> {

                try {

                                        cdpBootstrap.stopAndClose();
                    try { Thread.sleep(1000L); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }

                    if (RECONNECT_FAIL_ONCE && !injectedFailureConsumed) {

                        injectedFailureConsumed = true;

                        throw new IllegalStateException("injected failure (freemaf.reconnect.failOnce)");

                    }

                                        cdpBootstrap.start(false, true, true);
                    cdpBootstrap.openExecutor();
                    appendSystem("Reconnected in CDP mode.");

                    SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(MainFrame.this,

                            "Reconnected in CDP mode.", "Reconnect", JOptionPane.INFORMATION_MESSAGE));

                } catch (Exception firstError) {

                    AppLogger.error("reconnect: first openExecutor failed: " + firstError.getMessage());

                    try {

                        cdpBootstrap.openExecutor();

                        cdpBootstrap.activateExecutor();

                    } catch (Exception secondError) {

                        AppLogger.error("reconnect: rollback openExecutor failed: " + secondError.getMessage());

                        appendSystem("Reconnect failed: " + secondError.getMessage());

                        SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(MainFrame.this,

                                "Reconnect failed. See agent/app.log.", "Reconnect", JOptionPane.ERROR_MESSAGE));

                        return;

                    }

                    appendSystem("Reconnect recovered from a transient error.");

                    SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(MainFrame.this,

                            "Reconnect recovered from a transient error.", "Reconnect", JOptionPane.WARNING_MESSAGE));

                }

            }, "ReconnectSequence").start();

            return;

    }

    private void startSequence() {

        startSequenceRunning = true;

        boolean userAlreadyQueued = userMessageQueuedForStart;

        userMessageQueuedForStart = false;

        try {

            if (Thread.currentThread().isInterrupted() || EmergencyStop.isStopped()) {

                AppLogger.info("startSequence: aborted at entry");

                setStatus(StatusMarker.State.STOPPED);

                return;

            }



                AppLogger.info("startSequence: CDP mode, async bootstrap start");

                                // Preserve orphans: adopt existing framework Chrome (see CdpBootstrap.doStart allowReuse path).

                appendSystem("Запуск CDP-инстансов, ожидайте...");

                pendingCdpStart = CompletableFuture.runAsync(() -> {

                    try {

                        if (START_DEBUG_DELAY_MS > 0) {

                            try { Thread.sleep(START_DEBUG_DELAY_MS); }

                            catch (InterruptedException ie) {

                                Thread.currentThread().interrupt();

                                throw new CompletionException(ie);

                            }

                        }

                        QwenProfilePool qwenPool = QwenProfilePool.production();
                        qwenPool.load();
                        while (!QwenProfilePool.canStartPipeline(qwenPool.accounts().size())) {
                            int poolHeld = qwenPool.accounts().size();
                            appendSystem("Qwen account pool: " + poolHeld + " of 2 required; adding the next account.");
                            if (!showConfirmDialog(new ConfirmRequest(
                                    "Play requires at least two Qwen accounts. Log in to the next account now?",
                                    "Qwen account required", JOptionPane.INFORMATION_MESSAGE))) {
                                String gateWhy = "start blocked: pool holds " + qwenPool.accounts().size() + " of 2 Qwen accounts;";
                                throw new CompletionException(new IllegalStateException(
                                        gateWhy + " the second account is missing (user declined)"));
                            }
                            com.freemaf.agent.cdp.AddProfileFlow addFlow = new com.freemaf.agent.cdp.AddProfileFlow();
                            com.freemaf.agent.cdp.AddProfileFlow.Result launched = addFlow.run(qwenPool);
                            com.freemaf.agent.cdp.AddProfileFlow.Result addedAccount;
                            if (com.freemaf.agent.cdp.AddProfileFlow.REASON_WAITING_OK.equals(launched.reason())) {
                                appendSystem("Chrome opened for manual Qwen login on " + launched.dirName()
                                        + "; press OK in the dialog after the login completes.");
                                int loginOutcome = showQwenLoginOkDialog();
                                if (loginOutcome == 0) {
                                    addedAccount = addFlow.finishAfterUserOk(qwenPool);
                                } else {
                                    addFlow.cancelPending();
                                    String cancelReason = "user-declined-login";
                                    if (loginOutcome == 2) cancelReason = com.freemaf.agent.cdp.AddProfileFlow.REASON_LOGIN;
                                    addedAccount = new com.freemaf.agent.cdp.AddProfileFlow.Result(
                                            false, "", launched.dirName(), cancelReason);
                                }
                            } else {
                                addedAccount = launched;
                            }
                            if (addedAccount.ok()) {
                                appendSystem("Qwen account added as next: " + addedAccount.nickname()
                                        + " (" + addedAccount.dirName() + "); identity pending until the first production start.");
                            } else {
                                appendSystem("Qwen account NOT added: " + addedAccount.reason());
                            }
                            qwenPool.load();
                            int poolAfter = qwenPool.accounts().size();
                            if (!addedAccount.ok() && !QwenProfilePool.canStartPipeline(poolAfter)) {
                                String gateWhy = "start blocked: pool holds " + poolAfter + " of 2 Qwen accounts;";
                                throw new CompletionException(new IllegalStateException(
                                        gateWhy + " the second account is missing; add-profile failed: "
                                                + addedAccount.reason()));
                            }
                        }

                        cdpBootstrap.start(false, true, true);

                        if (cdpBootstrap.isExecutorTabOpen()) {
                            AppLogger.info("startSequence: adopting existing executor tab (post-pause resume)");
                        } else {
                            cdpBootstrap.ensureExecutorTabFresh();
                        }

                    } catch (CompletionException ce) {

                        throw ce;

                    } catch (Exception ex) {

                        throw new CompletionException(ex);

                    }

                });

                pendingCdpStart.whenComplete((v, t) -> SwingUtilities.invokeLater(() -> {

                    if (t != null) showStartError(t); else onCdpStarted();

                }));

                return;

        } catch (Exception e) {

            appendSystem("Error - " + e.getMessage());

            setStatus(StatusMarker.State.STOPPED);

        } finally {

            if (pendingCdpStart == null) {
                this.currentLoop = null;
                startSequenceRunning = false;
                updateStartButton();
            }

        }

    }




    /**

     * Step 2.1.8a (N-38): narrow guard helper for testing.

     * Note (N-44): the `b != null` check is redundant because isRunning()

     * short-circuits on session != null; kept for testability parity.

     */

    public static boolean evaluateCdpStartedGuardForTest(com.freemaf.agent.cdp.CdpBootstrap b) {

        return b != null && b.isRunning();

    }



    private void showStartError(Throwable t) {

        AppLogger.error("startSequence: CDP start failed: " + (t == null ? "null" : t.getMessage()));

        final String msg = (t == null || t.getMessage() == null) ? "CDP start failed. See agent/app.log for details." : t.getMessage();

        SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(MainFrame.this,

                "CDP start failed. See agent/app.log for details." + System.lineSeparator() + msg,

                "Start failed", JOptionPane.ERROR_MESSAGE));

        setStatus(StatusMarker.State.STOPPED);

        startSequenceRunning = false;

        currentLoop = null;

        pendingCdpStart = null;

        updateStartButton();

    }



    private void onCdpStarted() {

        if (!evaluateCdpStartedGuardForTest(cdpBootstrap)) {

            AppLogger.warn("onCdpStarted: bootstrap not running (stopped before loop start); failing fast");

            showStartError(new IllegalStateException("bootstrap stopped before loop start"));

            return;

        }

        userMessageQueuedForStart = false;

        try {

            AutomationLoop loop = new AutomationLoop(chatConsole, psConsolePanel, statusMarkerProxy(), promptQueue,

                    qwenSession, powerShellExecutor, config, cdpBootstrap);

            loop.setCurrentLoopSupplier(() -> this.currentLoop);

            this.currentLoop = loop;

            updateStartButton();

            if (config.getResumeAfterStop()) {

                config.setResumeAfterStop(false);

                    String resumeRole = config.getResumeAfterStopRole();
                    if (resumeRole == null || resumeRole.isBlank()) resumeRole = "EXECUTOR";
                    String resumeMsg = "### ROLE_TO_ACT: " + resumeRole + System.lineSeparator()

                            + "Работа остановлена, последний выполнявшийся PS-скрипт убит в процессе, его лог утерян. Продолжи задачу с учётом того, что скрипт мог не выполниться, выполниться частично или полностью." + System.lineSeparator() + "Если ожидал ревью — запроси ревью заново.";

                    promptQueue.addUser(resumeMsg, java.util.List.of());
                    try { loop.resetExecutorContext(); } catch (Exception ignored) { }

                    appendSystem("Resume-after-stop: queued continuation prompt.");

                setStatus(StatusMarker.State.WORKING);

            } else {

                appendSystem("Waiting for a user message in the input field below.");
                setStatus(StatusMarker.State.PAUSED);
            }

            final AutomationLoop runLoop = loop;

            Thread loopThread = new Thread(() -> {


                try {


                    runLoop.run();


                } finally {


                    cdpLoopThread = null;


                    SwingUtilities.invokeLater(() -> {


                        startSequenceRunning = false;


                        currentLoop = null;


                        pendingCdpStart = null;


                        updateStartButton();


                    });


                }


            }, "CdpAutomationLoop");

            loopThread.setDaemon(true);

            this.cdpLoopThread = loopThread;

            loopThread.start();

        } catch (Exception e) {

            AppLogger.error("onCdpStarted: " + e.getMessage());

            showStartError(e);

        }

    }



    private StatusMarker statusMarkerProxy() {


        return new StatusMarker() {

            @Override public void setState(State state) {

                SwingUtilities.invokeLater(() -> MainFrame.this.setStatus(state));

            }

        };

    }



    // DECISION D-c [j14:A14-DEFAULTS-ACCEPTED-20261221]: purge button disabled-not-hidden outside full stop.
    private record ConfirmRequest(String message, String title, int messageType) {}

    private boolean showConfirmDialog(ConfirmRequest req) throws Exception {
        final boolean[] done = {false};
        SwingUtilities.invokeAndWait(() -> {
            int result = JOptionPane.showConfirmDialog(MainFrame.this, req.message(), req.title(),
                    JOptionPane.OK_CANCEL_OPTION, req.messageType());
            done[0] = result == JOptionPane.OK_OPTION;
        });
        return done[0];
    }

    /**
     * S8 step 8.6: sole enablement locus of the Clear Accounts button.
     * DECISION D-c [j14:A14-DEFAULTS-ACCEPTED-20261221]: the button is visible but DISABLED
     *   outside the full-stop state; enablement is PurgeGate.fullStop over the frame snapshot
     *   AND the purge re-entrancy guard; the button is never hidden.
     */
    private void refreshClearAccountsButton() {
        if (clearAccountsButton == null) return;
        clearAccountsButton.setEnabled(PurgeGate.fullStop(buildFullStopSnapshot()) && !purgeRunning.get());
    }

    /**
     * S8 Feature 2: full account purge execution sequence.
     * Runs on a daemon background thread; never blocks the EDT.
     * DECISION D-c/D-d [j14:A14-DEFAULTS-ACCEPTED-20261221]: button disabled-not-hidden; no auto add-account after purge.
     * DECISION close-before-delete R4/R6 [j15:S7-7.11-CLOSURE-20261222_044315]: stopAndClose before deletion.
     * DECISION store-root-only sweep R7 [j15:S7-7.11-CLOSURE-20261222_044315]: killFrameworkStoreProcesses.
     * DECISION KEEP-25 VALUE reset (TASK A14-TASK-20261221 section 6): five setters, no key added or removed.
     */
    private void purgeAccountsAction() {
        // EDT entry: re-check full stop and acquire re-entrancy guard
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::purgeAccountsAction);
            return;
        }
        PurgeGate.Snapshot entrySnapshot = buildFullStopSnapshot();
        if (!PurgeGate.fullStop(entrySnapshot)) {
            appendSystem("Clear Accounts: not in full-stop state; action refused.");
            return;
        }
        if (!purgeRunning.compareAndSet(false, true)) {
            appendSystem("Clear Accounts: purge already in progress.");
            return;
        }

        Thread purgeThread = new Thread(() -> {
            try {
                // Step 1: Re-check full stop via invokeAndWait snapshot read
                final PurgeGate.Snapshot[] snapshotHolder = new PurgeGate.Snapshot[1];
                SwingUtilities.invokeAndWait(() -> snapshotHolder[0] = buildFullStopSnapshot());
                if (!PurgeGate.fullStop(snapshotHolder[0])) {
                    appendSystem("Clear Accounts: state changed; purge aborted.");
                    return;
                }

                // Step 2: WARNING confirmation dialog with full consequences
                String confirmMsg = "This will permanently delete:\n"
                        + "- All Chrome profiles in agent/cache/qwen-profiles/\n"
                        + "- All generation counters and cooldown timestamps\n"
                        + "- All stored knowledge (nicknames, tab IDs, resume state)\n"
                        + "- All running browser sessions (executor and reviewer)\n\n"
                        + "This action is IRREVERSIBLE. You will need to log in again.\n\n"
                        + "Do you want to proceed?";
                ConfirmRequest req = new ConfirmRequest(confirmMsg, "Clear All Accounts", JOptionPane.WARNING_MESSAGE);
                boolean confirmed = showConfirmDialog(req);
                if (!confirmed) {
                    appendSystem("Clear Accounts: cancelled by user.");
                    return;
                }

                // Step 3: Post-OK full-stop re-check
                SwingUtilities.invokeAndWait(() -> snapshotHolder[0] = buildFullStopSnapshot());
                if (!PurgeGate.fullStop(snapshotHolder[0])) {
                    appendSystem("Clear Accounts: state changed after confirmation; purge aborted.");
                    return;
                }

                // Step 4: Close both instances (stopAndClose)
                // DECISION R4/R6 [j15:S7-7.11-CLOSURE-20261222_044315]: escalate to full closure.
                AppLogger.info("purgeAccountsAction: closing both CDP instances");
                if (cdpBootstrap != null) {
                    cdpBootstrap.stopAndClose();
                }
                appendSystem("Clear Accounts: browser sessions closed.");

                // Step 5: Store-root sweep (orphan/plain transient cleanup)
                // DECISION R7 [j15:S7-7.11-CLOSURE-20261222_044315]: store-root-only PID-tree kill.
                java.nio.file.Path storeRoot = java.nio.file.Path.of(AgentConstants.PROFILE_STORE_DIR).toAbsolutePath().normalize();
                int sweepCount = com.freemaf.agent.cdp.ChromeProcessLauncher.killFrameworkStoreProcesses(storeRoot);
                AppLogger.info("purgeAccountsAction: store sweep killed " + sweepCount + " process(es)");
                if (sweepCount > 0) {
                    appendSystem("Clear Accounts: terminated " + sweepCount + " orphan browser process(es).");
                }

                // Step 6: Delete profile directories and pool state
                QwenProfilePool pool = QwenProfilePool.production();
                pool.load();
                QwenProfilePool.PurgeResult purgeResult = pool.purgeAll();
                AppLogger.info("purgeAccountsAction: purgeAll dirsDeleted=" + purgeResult.dirsDeleted()
                        + " dirsFailed=" + purgeResult.dirsFailed() + " stateFileDeleted=" + purgeResult.stateFileDeleted());
                appendSystem("Clear Accounts: deleted " + purgeResult.dirsDeleted() + " profile director(ies), "
                        + (purgeResult.stateFileDeleted() ? "pool state file removed" : "pool state file absent") + ".");
                if (purgeResult.dirsFailed() > 0 || !purgeResult.failures().isEmpty()) {
                    appendSystem("Clear Accounts: WARNING - " + purgeResult.dirsFailed() + " deletion failure(s):");
                    for (String failure : purgeResult.failures()) {
                        appendSystem("  - " + failure);
                    }
                }

                // Step 7: Reload both pool instances (empty)
                pool.load();
                if (cdpBootstrap != null && cdpBootstrap.activePool() != null) {
                    cdpBootstrap.activePool().load();
                }
                AppLogger.info("purgeAccountsAction: pools reloaded empty");

                // Step 8: Reset the five config values via existing setters (KEEP-25 intact)
                config.setExecutorMessageCount(0);
                config.setResumeAfterStop(false);
                config.setResumeAfterStopRole("EXECUTOR");
                config.setCdpExecutorTabId("");
                config.setCdpReviewerTabId("");
                AppLogger.info("purgeAccountsAction: five config keys reset to defaults");
                appendSystem("Clear Accounts: configuration reset (message count, resume state, tab IDs).");

                // Step 9: Final report
                appendSystem("Clear Accounts: complete. Application stays STOPPED; pool is empty.");
                appendSystem("Next Play will re-enter the two-account start gate and add accounts as needed.");

            } catch (Exception ex) {
                AppLogger.error("purgeAccountsAction failed: " + ex.getMessage());
                appendSystem("Clear Accounts: ERROR - " + ex.getMessage());
            } finally {
                purgeRunning.set(false);
            }
        }, "AccountPurge");
        purgeThread.setDaemon(true);
        purgeThread.start();
    }

    private PurgeGate.Snapshot buildFullStopSnapshot() {
        boolean startInFlight = startSequenceRunning || recoveryRunning
                || (pendingCdpStart != null && !pendingCdpStart.isDone());
        boolean pipelineRunning = (currentLoop != null)
                || (cdpLoopThread != null && cdpLoopThread.isAlive());
        return new PurgeGate.Snapshot(currentState, startInFlight, pipelineRunning);
    }

    /** S2 2.2.2 captcha fix: bounded OK dialog for the manual Qwen login in plain Chrome (no CDP).
     *  Returns 0 = OK pressed, 1 = cancelled or closed, 2 = timed out after ADD_PROFILE_LOGIN_WAIT_MS. */
    private int showQwenLoginOkDialog() throws Exception {
        final int[] outcome = new int[] { 1 };
        SwingUtilities.invokeAndWait(() -> {
            JOptionPane pane = new JOptionPane(
                    "Log in to Qwen in the opened Chrome window, then press OK.",
                    JOptionPane.INFORMATION_MESSAGE, JOptionPane.OK_CANCEL_OPTION);
            javax.swing.JDialog dialog = pane.createDialog(MainFrame.this, "Qwen manual login");
            javax.swing.Timer timeout = new javax.swing.Timer(
                    (int) AgentConstants.ADD_PROFILE_LOGIN_WAIT_MS, ev -> {
                        outcome[0] = 2;
                        dialog.setVisible(false);
                        dialog.dispose();
                    });
            timeout.setRepeats(false);
            timeout.start();
            dialog.setVisible(true);
            timeout.stop();
            if (outcome[0] != 2) {
                Object value = pane.getValue();
                boolean ok = value instanceof Integer && (Integer) value == JOptionPane.OK_OPTION;
                outcome[0] = ok ? 0 : 1;
            }
        });
        return outcome[0];
    }



    private void appendSystem(String line) {

        SwingUtilities.invokeLater(() -> chatConsole.appendSystem(line));

    }



    private void appendDebug(String line) {

        if (!config.getBoolean("debug.show_in_chat", true)) return;

        SwingUtilities.invokeLater(() -> chatConsole.appendDebug(line));

    }



    private void setStatus(StatusMarker.State state) {

        this.currentState = state;

        SwingUtilities.invokeLater(() -> {

            statusLabel.setText(state.name());

            updateStartButton();

            updateStatusIndicator();
            refreshCooldownUi();

        });

    }



    private void updateStatusIndicator() {

        Color c = switch (currentState) {

            case STOPPED -> new Color(220, 50, 50);

            case WORKING, PLANNING, CALIBRATION -> new Color(150, 255, 80);

            case PAUSED -> new Color(255, 165, 0);

        };

        statusIndicator.setBackground(c);

    }

    private void refreshCooldownUi() {
        AutomationLoop loop = currentLoop;
        boolean active = loop != null && loop.isPaused() && !loop.cooldownTargetNickname().isEmpty();
        if (active) {
            cooldownLabel.setText(AccountCooldown.formatCountdown(loop.cooldownRemainingMs()));
            cooldownLabel.setVisible(true);
            if (addAccountButton != null) {
                addAccountButton.setVisible(true);
            }
            if (cooldownTimer != null && !cooldownTimer.isRunning()) {
                cooldownTimer.start();
            }
        } else {
            stopCooldownUi();
        }
    }

    private void stopCooldownUi() {
        if (cooldownTimer != null && cooldownTimer.isRunning()) {
            cooldownTimer.stop();
        }
        cooldownLabel.setVisible(false);
        if (addAccountButton != null) {
            addAccountButton.setVisible(false);
        }
    }



    /**
     * Q2c: resolve resumeAfterStopRole based on session transport and active role.
     * CDP: reviewer tab is closed on STOP; it will be reopened by the pipeline on
     * the next JUDGE/CODE_REVIEWER routing. EXECUTOR is the only valid role to resume.
     * Legacy: reviewer window stays open, keep its role for RESUME_REVIEWER_SESSION.
     */
    static String computeResumeAfterStopRole(boolean cdpEnabled, boolean isReviewerActive, String activeRole) {
        if (isReviewerActive) {
            return cdpEnabled ? "EXECUTOR" : (activeRole == null || activeRole.isBlank() ? "EXECUTOR" : activeRole);
        }
        return (activeRole == null || activeRole.isBlank()) ? "EXECUTOR" : activeRole;
    }

    private void stopAction() {


        EmergencyStop.stop();

        if (cdpBootstrap != null) {

            // Step 2.1.8b (N-34): defer stop off EDT. If async start is still in

            // flight, wait for it to finish before stopping; a stop that lands

            // before onCdpStarted leads to fail-fast via showStartError.

            CompletableFuture<Void> start = pendingCdpStart;

            final MainFrame selfForStop = this;

            if (start == null || start.isDone()) {

                CompletableFuture.runAsync(() -> {

                    try { selfForStop.cdpBootstrap.pauseForStop(); }

                    catch (Exception cex) { AppLogger.warn("stopAction: cdpBootstrap.stop failed: " + cex.getMessage()); }

                });

            } else {

                start.whenComplete((v, t) -> CompletableFuture.runAsync(() -> {

                    try { selfForStop.cdpBootstrap.pauseForStop(); }

                    catch (Exception cex) { AppLogger.warn("stopAction: cdpBootstrap.stop failed: " + cex.getMessage()); }

                }));

            }

            AppLogger.info("stopAction: cdpBootstrap.stop deferred (pendingCdpStart in-flight=" + (start != null && !start.isDone()) + ")");

        }


        lastStopAtMs = System.currentTimeMillis();
        Thread cdpT = cdpLoopThread;
        if (cdpT != null && cdpT.isAlive()) {
            AutomationLoop cl = currentLoop;
            if (cl != null) { try { cl.markTerminating(); } catch (Exception ignored) { } }
            cdpT.interrupt();
            final Thread jt = cdpT;
            CompletableFuture.runAsync(() -> {
                try { jt.join(5000L); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                if (jt.isAlive()) AppLogger.warn("stopAction: cdpLoopThread still alive after 5s join");
            });
            AppLogger.info("stopAction: cdpLoopThread interrupted + async join 5s");
        }
        Thread t = startSequenceThread;
        if (t != null && t.isAlive()) {

            AppLogger.info("stopAction: interrupting StartSequence thread");

            t.interrupt();

        }

        if (currentLoop != null) {

            
try {
                String activeRole = currentLoop.getActiveRole();
                String resolvedRole = computeResumeAfterStopRole(cdpBootstrap != null, currentLoop.isReviewerActive(), activeRole);
                config.setResumeAfterStopRole(resolvedRole);
                AppLogger.info("stopAction: recorded active role=" + resolvedRole + " for resume-after-stop (cdp=" + (cdpBootstrap != null) + ", reviewerActive=" + currentLoop.isReviewerActive() + ")");
            } catch (Exception roleEx) {

                AppLogger.warn("stopAction: failed to record active role: " + roleEx.getMessage());

                config.setResumeAfterStopRole("EXECUTOR");

            }

            config.setResumeAfterStop(true);


        }

        Process currentScriptProcess = processManager.getCurrentScriptProcess();

        if (currentScriptProcess != null) {

            processManager.killProcessTree(currentScriptProcess);

        } else {

            processManager.killCurrentProcess();

        }

        setStatus(StatusMarker.State.STOPPED);

        startSequenceRunning = false;

        currentLoop = null;
        stopCooldownUi();

        updateStartButton();

        chatConsole.appendSystem("Stopped by user");

    }



    private void restartAction() {

        Path wipPath = Path.of("agent", "project", "WIP.md");

        String wip;

        if (Files.exists(wipPath)) {

            try { wip = Files.readString(wipPath, StandardCharsets.UTF_8); }

            catch (IOException e) {

                chatConsole.appendSystem("Failed to read WIP.md - " + e.getMessage());

                wip = "(не удалось прочитать WIP.md: " + e.getMessage() + ")";

            }

        } else {

            wip = "(файл agent/project/WIP.md не найден — журнал ещё не создан)";

            chatConsole.appendSystem("WIP.md not found, sending restart without journal.");

        }

        String restartPrompt = PromptBuilder.buildFollowUp(
                SystemInstructionProvider.getFormatReminder() + System.lineSeparator()
                        + PromptBuilder.wipSizeIndicator(new ContextPackager().wipCharCount()),

                "### WIP.md" + System.lineSeparator() + wip + System.lineSeparator()

                        + "Roll back all changes described in the plan and start the plan from scratch.");

        promptQueue.add(restartPrompt);

        setStatus(StatusMarker.State.PLANNING);

        chatConsole.appendSystem("Restart instruction queued");

    }



}
