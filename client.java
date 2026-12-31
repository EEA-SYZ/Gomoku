import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.WindowConstants;
import javax.swing.plaf.FontUIResource;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.JTableHeader;

/**
 * 五子棋联机对战客户端。
 *
 * 功能：连接服务器、输入昵称、浏览/搜索房间、创建/加入房间、准备/取消准备、
 * 15×15 棋盘对局、随机先手、胜负判定、结束后重新准备、退出房间。
 *
 * 客户端使用 Swing 绘制界面。Socket 读取由单独线程负责，读到消息后通过
 * SwingUtilities.invokeLater 切换回事件调度线程（EDT）更新界面。
 */
public class client {

    private static final int BOARD_SIZE = 15;
    private static final int EMPTY = 0;
    private static final int BLACK = 1;
    private static final int WHITE = 2;

    private static final Color BG = new Color(0xF5F0E5);
    private static final Color HEADER_BG = new Color(0x1F4D3A);
    private static final Color TEXT = new Color(0x263238);
    private static final Color MUTED = new Color(0x77715F);
    private static final Color ACCENT = new Color(0xB03A2E);
    private static final Color SUCCESS = new Color(0x2E7D32);
    private static final Color LINE_COLOR = new Color(0xDDD5C4);

    private static String fontFamily = "SansSerif";

    private final JFrame frame;
    private final CardLayout cardLayout = new CardLayout();
    private final JPanel cards = new JPanel(cardLayout);

    /* 登录与连接界面 */
    private JTextField hostField;
    private JTextField portField;
    private JTextField nicknameField;
    private JButton connectButton;
    private JButton loginButton;
    private JLabel connectStatus;
    private JLabel nicknameServerLabel;
    private JLabel nicknameStatus;

    /* 大厅界面 */
    private JTable roomTable;
    private DefaultTableModel roomModel;
    private JTextField searchField;
    private JLabel roomCountLabel;
    private JLabel lobbyStatus;
    private JLabel lobbyUserLabel;
    private JPanel lobbyPanel;

    /* 房间界面 */
    private JPanel roomPanel;
    private JLabel roomTitleLabel;
    private JLabel ownerLabel;
    private JLabel blackNameLabel;
    private JLabel whiteNameLabel;
    private JLabel blackStateLabel;
    private JLabel whiteStateLabel;
    private JLabel turnLabel;
    private JLabel resultLabel;
    private JTextArea statusArea;
    private JButton readyButton;
    private JButton leaveButton;
    private BoardPanel boardPanel;

    /* 网络状态 */
    private Socket socket;
    private BufferedReader reader;
    private BufferedWriter writer;
    private final Object sendLock = new Object();
    private volatile boolean closing = false;
    private volatile boolean loggedIn = false;

    private String host = "127.0.0.1";
    private int port = 8888;
    private String nickname = "";
    private long connectionId = 0;

    /* 当前房间与棋局状态，只在 EDT 中读写 */
    private int roomId = -1;
    private String roomName = "";
    private int mySeat = -1;
    private final String[] players = {"", ""};
    private final boolean[] ready = {false, false};
    private String roomStatus = "WAITING";
    private String roomOwner = "";
    private int roomTurn = -1;
    private int[][] board = new int[BOARD_SIZE][BOARD_SIZE];
    private boolean playing = false;
    private boolean gameOver = false;
    private int lastRow = -1;
    private int lastCol = -1;
    private List<int[]> winLine = new ArrayList<int[]>();
    private boolean movePending = false;
    private String submittedSearch = "";

    public static void main(String[] args) {
        initFontFamily();
        try {
            UIManager.setLookAndFeel("javax.swing.plaf.nimbus.NimbusLookAndFeel");
        } catch (Exception ignored) {
            // 使用默认外观
        }
        applyUiFont();
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                new client().show();
            }
        });
    }

    private static void initFontFamily() {
        String[] families = GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames();
        for (String family : families) {
            if ("Microsoft YaHei".equalsIgnoreCase(family)) {
                fontFamily = family;
                return;
            }
        }
    }

    private static void applyUiFont() {
        Enumeration<Object> keys = UIManager.getDefaults().keys();
        while (keys.hasMoreElements()) {
            Object key = keys.nextElement();
            Object value = UIManager.get(key);
            if (value instanceof FontUIResource) {
                Font original = (Font) value;
                UIManager.put(key, new FontUIResource(fontFamily, original.getStyle(), original.getSize()));
            }
        }
    }

    private static Font uiFont(int style, int size) {
        return new Font(fontFamily, style, size);
    }

    public client() {
        frame = new JFrame("五子棋联机对战");
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.setMinimumSize(new Dimension(980, 720));
        frame.setSize(1060, 790);
        frame.setLocationRelativeTo(null);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                closing = true;
                closeSocket();
                frame.dispose();
                System.exit(0);
            }
        });

        cards.setBackground(BG);
        cards.add(buildConnectPanel(), "connect");
        cards.add(buildNicknamePanel(), "nickname");
        cards.add(buildLobbyPanel(), "lobby");
        cards.add(buildRoomPanel(), "room");
        frame.setContentPane(cards);
        cardLayout.show(cards, "connect");
    }

    private void show() {
        frame.setVisible(true);
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                hostField.requestFocusInWindow();
            }
        });
    }

    /* ==================== 界面搭建 ==================== */

    private JPanel buildConnectPanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBackground(BG);

        JPanel card = new JPanel(new GridBagLayout());
        card.setBackground(Color.WHITE);
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(LINE_COLOR),
                BorderFactory.createEmptyBorder(30, 46, 30, 46)));

        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = 0;
        c.gridwidth = 2;
        c.anchor = GridBagConstraints.CENTER;

        JLabel title = new JLabel("五子棋 · 联机对战");
        title.setFont(uiFont(Font.BOLD, 28));
        title.setForeground(HEADER_BG);
        card.add(title, c);

        c.gridy = 1;
        c.insets = new Insets(5, 0, 24, 0);
        JLabel subtitle = new JLabel("Java Socket  /  多线程  /  Swing");
        subtitle.setFont(uiFont(Font.PLAIN, 13));
        subtitle.setForeground(MUTED);
        card.add(subtitle, c);

        c.gridy = 2;
        c.gridwidth = 2;
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.NONE;
        c.insets = new Insets(0, 0, 6, 0);
        card.add(fieldLabel("服务器地址"), c);

        c.gridy = 3;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1.0;
        hostField = createTextField("127.0.0.1", 20);
        hostField.addActionListener(e -> connectToServer());
        card.add(hostField, c);

        c.gridy = 4;
        c.fill = GridBagConstraints.NONE;
        c.weightx = 0;
        c.insets = new Insets(14, 0, 6, 0);
        card.add(fieldLabel("端口"), c);

        c.gridy = 5;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1.0;
        portField = createTextField("8888", 20);
        portField.addActionListener(e -> connectToServer());
        card.add(portField, c);

        c.gridy = 6;
        c.insets = new Insets(26, 0, 8, 0);
        connectButton = primaryButton("连接服务器");
        connectButton.addActionListener(e -> connectToServer());
        card.add(connectButton, c);

        c.gridy = 7;
        c.insets = new Insets(6, 0, 0, 0);
        connectStatus = new JLabel("默认连接本机 127.0.0.1:8888", JLabel.CENTER);
        connectStatus.setFont(uiFont(Font.PLAIN, 12));
        connectStatus.setForeground(MUTED);
        card.add(connectStatus, c);

        panel.add(card);
        return panel;
    }

    private JPanel buildNicknamePanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBackground(BG);

        JPanel card = new JPanel(new GridBagLayout());
        card.setBackground(Color.WHITE);
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(LINE_COLOR),
                BorderFactory.createEmptyBorder(30, 46, 30, 46)));

        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = 0;
        c.gridwidth = 2;
        c.anchor = GridBagConstraints.CENTER;

        JLabel title = new JLabel("连接成功");
        title.setFont(uiFont(Font.BOLD, 26));
        title.setForeground(HEADER_BG);
        card.add(title, c);

        c.gridy = 1;
        c.insets = new Insets(5, 0, 24, 0);
        nicknameServerLabel = new JLabel(" ", JLabel.CENTER);
        nicknameServerLabel.setFont(uiFont(Font.PLAIN, 13));
        nicknameServerLabel.setForeground(MUTED);
        card.add(nicknameServerLabel, c);

        c.gridy = 2;
        c.gridwidth = 2;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(0, 0, 6, 0);
        card.add(fieldLabel("请输入昵称（最多 16 个字符）"), c);

        c.gridy = 3;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1.0;
        nicknameField = createTextField("", 20);
        nicknameField.setEnabled(false);
        nicknameField.addActionListener(e -> login());
        card.add(nicknameField, c);

        c.gridy = 4;
        c.insets = new Insets(24, 0, 8, 0);
        loginButton = primaryButton("进入游戏大厅");
        loginButton.setEnabled(false);
        loginButton.addActionListener(e -> login());
        card.add(loginButton, c);

        c.gridy = 5;
        c.insets = new Insets(6, 0, 0, 0);
        nicknameStatus = new JLabel(" ", JLabel.CENTER);
        nicknameStatus.setFont(uiFont(Font.PLAIN, 12));
        nicknameStatus.setForeground(MUTED);
        card.add(nicknameStatus, c);

        panel.add(card);
        return panel;
    }

    private JPanel buildLobbyPanel() {
        lobbyPanel = new JPanel(new BorderLayout());
        lobbyPanel.setBackground(BG);

        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(HEADER_BG);
        header.setBorder(BorderFactory.createEmptyBorder(13, 20, 13, 20));
        JLabel title = new JLabel("游戏大厅");
        title.setFont(uiFont(Font.BOLD, 22));
        title.setForeground(Color.WHITE);
        lobbyUserLabel = new JLabel(" ");
        lobbyUserLabel.setFont(uiFont(Font.PLAIN, 13));
        lobbyUserLabel.setForeground(new Color(220, 235, 225));
        header.add(title, BorderLayout.WEST);
        header.add(lobbyUserLabel, BorderLayout.EAST);

        JPanel toolbar = new JPanel(new BorderLayout(10, 0));
        toolbar.setBackground(BG);
        toolbar.setBorder(BorderFactory.createEmptyBorder(14, 18, 10, 18));

        JPanel searchPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        searchPanel.setOpaque(false);
        JLabel searchLabel = new JLabel("搜索房间：");
        searchLabel.setFont(uiFont(Font.BOLD, 13));
        searchLabel.setForeground(TEXT);
        searchField = createTextField("", 22);
        searchField.setPreferredSize(new Dimension(260, 34));
        searchField.addActionListener(e -> searchRooms());
        JButton searchButton = primaryButton("搜索");
        searchButton.setFont(uiFont(Font.BOLD, 13));
        searchButton.addActionListener(e -> searchRooms());
        searchPanel.add(searchLabel);
        searchPanel.add(searchField);
        searchPanel.add(searchButton);

        roomCountLabel = new JLabel("共 0 个房间");
        roomCountLabel.setFont(uiFont(Font.PLAIN, 13));
        roomCountLabel.setForeground(MUTED);
        toolbar.add(searchPanel, BorderLayout.WEST);
        toolbar.add(roomCountLabel, BorderLayout.EAST);

        roomModel = new DefaultTableModel(
                new Object[]{"房间号", "房间名称", "房主", "人数", "状态"}, 0) {
            private static final long serialVersionUID = 1L;

            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        roomTable = new JTable(roomModel);
        roomTable.setFont(uiFont(Font.PLAIN, 13));
        roomTable.setRowHeight(32);
        roomTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        roomTable.setShowVerticalLines(false);
        roomTable.setShowHorizontalLines(true);
        roomTable.setGridColor(new Color(0xEEE7D7));
        roomTable.setSelectionBackground(new Color(0xDFEBDB));
        roomTable.setSelectionForeground(TEXT);
        roomTable.setFillsViewportHeight(true);
        roomTable.setDefaultRenderer(Object.class, new RoomTableRenderer());

        JTableHeader tableHeader = roomTable.getTableHeader();
        tableHeader.setFont(uiFont(Font.BOLD, 13));
        tableHeader.setReorderingAllowed(false);
        tableHeader.setPreferredSize(new Dimension(0, 36));
        tableHeader.setBackground(new Color(0xE8DDC5));
        tableHeader.setForeground(TEXT);

        roomTable.getColumnModel().getColumn(0).setPreferredWidth(70);
        roomTable.getColumnModel().getColumn(1).setPreferredWidth(280);
        roomTable.getColumnModel().getColumn(2).setPreferredWidth(150);
        roomTable.getColumnModel().getColumn(3).setPreferredWidth(70);
        roomTable.getColumnModel().getColumn(4).setPreferredWidth(100);
        roomTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    joinSelectedRoom();
                }
            }
        });

        JScrollPane tableScroll = new JScrollPane(roomTable);
        tableScroll.getViewport().setBackground(Color.WHITE);
        tableScroll.setBorder(BorderFactory.createLineBorder(LINE_COLOR));

        JPanel tableWrapper = new JPanel(new BorderLayout());
        tableWrapper.setBackground(BG);
        tableWrapper.setBorder(BorderFactory.createEmptyBorder(0, 18, 0, 18));
        tableWrapper.add(tableScroll, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(12, 0));
        bottom.setBackground(BG);
        bottom.setBorder(BorderFactory.createEmptyBorder(12, 18, 14, 18));

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        buttons.setOpaque(false);
        JButton createButton = primaryButton("新建房间");
        createButton.addActionListener(e -> createRoom());
        JButton joinButton = secondaryButton("加入选中房间");
        joinButton.addActionListener(e -> joinSelectedRoom());
        JButton refreshButton = secondaryButton("刷新列表");
        refreshButton.addActionListener(e -> refreshRooms());
        buttons.add(createButton);
        buttons.add(joinButton);
        buttons.add(refreshButton);

        lobbyStatus = new JLabel("正在获取房间列表...");
        lobbyStatus.setFont(uiFont(Font.PLAIN, 12));
        lobbyStatus.setForeground(MUTED);
        bottom.add(buttons, BorderLayout.WEST);
        bottom.add(lobbyStatus, BorderLayout.EAST);

        JPanel body = new JPanel(new BorderLayout());
        body.setBackground(BG);
        body.add(toolbar, BorderLayout.NORTH);
        body.add(tableWrapper, BorderLayout.CENTER);
        body.add(bottom, BorderLayout.SOUTH);

        lobbyPanel.add(header, BorderLayout.NORTH);
        lobbyPanel.add(body, BorderLayout.CENTER);
        return lobbyPanel;
    }

    private JPanel buildRoomPanel() {
        roomPanel = new JPanel(new BorderLayout());
        roomPanel.setBackground(BG);

        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(HEADER_BG);
        header.setBorder(BorderFactory.createEmptyBorder(13, 20, 13, 20));
        roomTitleLabel = new JLabel("房间");
        roomTitleLabel.setFont(uiFont(Font.BOLD, 21));
        roomTitleLabel.setForeground(Color.WHITE);
        header.add(roomTitleLabel, BorderLayout.WEST);

        boardPanel = new BoardPanel();
        boardPanel.setPreferredSize(new Dimension(620, 620));
        boardPanel.setMinimumSize(new Dimension(420, 420));

        JPanel boardWrapper = new JPanel(new BorderLayout());
        boardWrapper.setOpaque(false);
        boardWrapper.add(boardPanel, BorderLayout.CENTER);

        JPanel side = new JPanel();
        side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));
        side.setBackground(Color.WHITE);
        side.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(LINE_COLOR),
                BorderFactory.createEmptyBorder(16, 14, 14, 14)));
        side.setPreferredSize(new Dimension(276, 0));

        JLabel infoTitle = new JLabel("对局信息");
        infoTitle.setFont(uiFont(Font.BOLD, 16));
        infoTitle.setForeground(HEADER_BG);
        infoTitle.setAlignmentX(Component.LEFT_ALIGNMENT);
        side.add(infoTitle);

        ownerLabel = new JLabel("房主：—");
        ownerLabel.setFont(uiFont(Font.PLAIN, 12));
        ownerLabel.setForeground(MUTED);
        ownerLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        side.add(Box.createVerticalStrut(4));
        side.add(ownerLabel);
        side.add(Box.createVerticalStrut(10));
        side.add(separator());

        side.add(Box.createVerticalStrut(10));
        side.add(createPlayerPanel(true));
        side.add(Box.createVerticalStrut(8));
        side.add(createPlayerPanel(false));
        side.add(Box.createVerticalStrut(12));
        side.add(separator());
        side.add(Box.createVerticalStrut(10));

        turnLabel = new JLabel("等待开始");
        turnLabel.setFont(uiFont(Font.BOLD, 17));
        turnLabel.setForeground(HEADER_BG);
        turnLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        side.add(turnLabel);

        statusArea = new JTextArea("加入房间后，等待对手加入。");
        statusArea.setEditable(false);
        statusArea.setFocusable(false);
        statusArea.setOpaque(false);
        statusArea.setBorder(null);
        statusArea.setLineWrap(true);
        statusArea.setWrapStyleWord(true);
        statusArea.setFont(uiFont(Font.PLAIN, 12));
        statusArea.setForeground(MUTED);
        statusArea.setAlignmentX(Component.LEFT_ALIGNMENT);
        statusArea.setMaximumSize(new Dimension(Integer.MAX_VALUE, 48));
        side.add(Box.createVerticalStrut(4));
        side.add(statusArea);

        resultLabel = new JLabel(" ");
        resultLabel.setFont(uiFont(Font.BOLD, 15));
        resultLabel.setForeground(ACCENT);
        resultLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        side.add(Box.createVerticalStrut(4));
        side.add(resultLabel);

        side.add(Box.createVerticalGlue());

        readyButton = primaryButton("准备");
        readyButton.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        readyButton.setAlignmentX(Component.LEFT_ALIGNMENT);
        readyButton.setVisible(false);
        readyButton.addActionListener(e -> toggleReady());
        side.add(readyButton);
        side.add(Box.createVerticalStrut(8));

        leaveButton = secondaryButton("退出房间");
        leaveButton.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        leaveButton.setAlignmentX(Component.LEFT_ALIGNMENT);
        leaveButton.addActionListener(e -> leaveRoom());
        side.add(leaveButton);

        JTextArea ruleArea = new JTextArea("规则：双方都准备后开始，先手随机；轮流落子，先连成五子者获胜。");
        ruleArea.setEditable(false);
        ruleArea.setFocusable(false);
        ruleArea.setOpaque(false);
        ruleArea.setBorder(null);
        ruleArea.setLineWrap(true);
        ruleArea.setWrapStyleWord(true);
        ruleArea.setFont(uiFont(Font.PLAIN, 11));
        ruleArea.setForeground(MUTED);
        ruleArea.setAlignmentX(Component.LEFT_ALIGNMENT);
        ruleArea.setMaximumSize(new Dimension(Integer.MAX_VALUE, 50));
        side.add(Box.createVerticalStrut(12));
        side.add(ruleArea);

        JPanel body = new JPanel(new BorderLayout(16, 0));
        body.setBackground(BG);
        body.setBorder(BorderFactory.createEmptyBorder(14, 16, 16, 16));
        body.add(boardWrapper, BorderLayout.CENTER);
        body.add(side, BorderLayout.EAST);

        roomPanel.add(header, BorderLayout.NORTH);
        roomPanel.add(body, BorderLayout.CENTER);
        return roomPanel;
    }

    private JPanel createPlayerPanel(boolean black) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 54));

        JPanel line = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        line.setOpaque(false);
        line.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel stone = new JLabel(black ? "●" : "○");
        stone.setFont(uiFont(Font.PLAIN, 22));
        stone.setForeground(black ? new Color(0x1B1B1B) : new Color(0x6D6D6D));
        JLabel name = new JLabel(black ? "黑方：等待加入" : "白方：等待加入");
        name.setFont(uiFont(Font.BOLD, 14));
        name.setForeground(TEXT);
        line.add(stone);
        line.add(name);

        JLabel state = new JLabel(" ");
        state.setFont(uiFont(Font.PLAIN, 12));
        state.setForeground(MUTED);
        state.setAlignmentX(Component.LEFT_ALIGNMENT);

        panel.add(line);
        panel.add(state);
        if (black) {
            blackNameLabel = name;
            blackStateLabel = state;
        } else {
            whiteNameLabel = name;
            whiteStateLabel = state;
        }
        return panel;
    }

    private JPanel separator() {
        JPanel line = new JPanel();
        line.setBackground(new Color(0xE7DFCF));
        line.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
        line.setPreferredSize(new Dimension(0, 1));
        line.setAlignmentX(Component.LEFT_ALIGNMENT);
        return line;
    }

    private JLabel fieldLabel(String text) {
        JLabel label = new JLabel(text);
        label.setFont(uiFont(Font.BOLD, 13));
        label.setForeground(TEXT);
        return label;
    }

    private JTextField createTextField(String text, int columns) {
        JTextField field = new JTextField(text, columns);
        field.setFont(uiFont(Font.PLAIN, 14));
        field.setForeground(TEXT);
        field.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(0xC8BFAE)),
                BorderFactory.createEmptyBorder(7, 10, 7, 10)));
        field.setPreferredSize(new Dimension(330, 38));
        return field;
    }

    private JButton primaryButton(String text) {
        JButton button = new JButton(text);
        button.setFont(uiFont(Font.BOLD, 14));
        button.setForeground(Color.WHITE);
        button.setBackground(HEADER_BG);
        button.setFocusPainted(false);
        button.setCursor(new Cursor(Cursor.HAND_CURSOR));
        button.setBorder(BorderFactory.createEmptyBorder(9, 18, 9, 18));
        button.setOpaque(true);
        return button;
    }

    private JButton secondaryButton(String text) {
        JButton button = new JButton(text);
        button.setFont(uiFont(Font.BOLD, 13));
        button.setForeground(TEXT);
        button.setBackground(new Color(0xEEE5D1));
        button.setFocusPainted(false);
        button.setCursor(new Cursor(Cursor.HAND_CURSOR));
        button.setBorder(BorderFactory.createEmptyBorder(9, 18, 9, 18));
        button.setOpaque(true);
        return button;
    }

    /* ==================== 网络操作 ==================== */

    private void connectToServer() {
        String requestedHost = sanitize(hostField.getText());
        if (requestedHost.isEmpty()) {
            setStatus(connectStatus, "请输入服务器地址", ACCENT);
            return;
        }
        int requestedPort;
        try {
            requestedPort = Integer.parseInt(sanitize(portField.getText()));
            if (requestedPort < 1 || requestedPort > 65535) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException e) {
            setStatus(connectStatus, "端口应为 1～65535 之间的整数", ACCENT);
            return;
        }

        connectButton.setEnabled(false);
        setStatus(connectStatus, "正在连接 " + requestedHost + ":" + requestedPort + " ...", MUTED);
        frame.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        closeSocket();
        loggedIn = false;

        try {
            Socket newSocket = new Socket();
            newSocket.connect(new InetSocketAddress(requestedHost, requestedPort), 3000);
            newSocket.setTcpNoDelay(true);
            newSocket.setSoTimeout(5000);
            socket = newSocket;
            reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            host = requestedHost;
            port = requestedPort;
            connectionId++;

            nicknameServerLabel.setText("已连接 " + host + ":" + port);
            nicknameStatus.setText("请输入昵称，然后进入大厅");
            nicknameStatus.setForeground(MUTED);
            nicknameField.setEnabled(true);
            nicknameField.setText("");
            loginButton.setEnabled(true);
            cardLayout.show(cards, "nickname");
            nicknameField.requestFocusInWindow();
        } catch (IOException e) {
            closeSocket();
            setStatus(connectStatus, "连接失败：" + friendlyMessage(e), ACCENT);
        } finally {
            frame.setCursor(Cursor.getDefaultCursor());
            connectButton.setEnabled(true);
        }
    }

    private void login() {
        String requestedNickname = sanitize(nicknameField.getText());
        if (requestedNickname.isEmpty()) {
            setStatus(nicknameStatus, "昵称不能为空", ACCENT);
            nicknameField.requestFocusInWindow();
            return;
        }
        if (requestedNickname.codePointCount(0, requestedNickname.length()) > 16) {
            setStatus(nicknameStatus, "昵称最多 16 个字符", ACCENT);
            nicknameField.requestFocusInWindow();
            return;
        }

        loginButton.setEnabled(false);
        setStatus(nicknameStatus, "正在登录...", MUTED);
        try {
            sendRaw("LOGIN\t" + requestedNickname);
            String response = reader.readLine();
            if (response == null) {
                throw new IOException("服务器已关闭连接");
            }
            String[] parts = response.split("\t", -1);
            if ("LOGIN_OK".equals(parts[0])) {
                loggedIn = true;
                nickname = parts.length > 1 ? parts[1] : requestedNickname;
                socket.setSoTimeout(0);
                searchField.setText("");
                submittedSearch = "";
                lobbyUserLabel.setText("玩家：" + nickname + "    |    " + host + ":" + port);
                lobbyStatus.setText("正在获取房间列表...");
                lobbyStatus.setForeground(MUTED);
                cardLayout.show(cards, "lobby");
                frame.setTitle("五子棋 - " + nickname);
                startReaderThread();
            } else if ("LOGIN_ERR".equals(parts[0])) {
                setStatus(nicknameStatus, parts.length > 1 ? parts[1] : "登录失败", ACCENT);
                loginButton.setEnabled(true);
                nicknameField.requestFocusInWindow();
            } else {
                throw new IOException("服务器返回了无法识别的响应");
            }
        } catch (IOException e) {
            resetToConnect("登录失败：" + friendlyMessage(e));
            loginButton.setEnabled(true);
        }
    }

    private void startReaderThread() {
        final long id = connectionId;
        final BufferedReader input = reader;
        Thread thread = new Thread(new Runnable() {
            public void run() {
                try {
                    String line;
                    while (!closing && (line = input.readLine()) != null) {
                        final String message = line;
                        SwingUtilities.invokeLater(new Runnable() {
                            public void run() {
                                if (loggedIn) {
                                    handleServerMessage(message);
                                }
                            }
                        });
                    }
                } catch (IOException ignored) {
                    // 连接断开，在 finally 中通知界面
                } finally {
                    if (!closing) {
                        SwingUtilities.invokeLater(new Runnable() {
                            public void run() {
                                if (connectionId == id) {
                                    connectionLost();
                                }
                            }
                        });
                    }
                }
            }
        }, "client-reader");
        thread.setDaemon(true);
        thread.start();
    }

    private void sendRaw(String message) throws IOException {
        synchronized (sendLock) {
            if (writer == null) {
                throw new IOException("尚未连接服务器");
            }
            writer.write(message);
            writer.newLine();
            writer.flush();
        }
    }

    private void sendLine(String message) {
        try {
            sendRaw(message);
        } catch (IOException e) {
            closeSocket();
        }
    }

    private void closeSocket() {
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
            // 忽略关闭异常
        }
        socket = null;
        reader = null;
        writer = null;
    }

    private void resetToConnect(String message) {
        loggedIn = false;
        connectionId++;
        closeSocket();
        resetRoomState();
        nickname = "";
        nicknameField.setText("");
        nicknameField.setEnabled(false);
        loginButton.setEnabled(true);
        hostField.setEnabled(true);
        portField.setEnabled(true);
        connectButton.setEnabled(true);
        setStatus(connectStatus, message, ACCENT);
        cardLayout.show(cards, "connect");
        frame.setTitle("五子棋联机对战");
    }

    private void connectionLost() {
        if (closing || !loggedIn) {
            return;
        }
        resetToConnect("与服务器的连接已断开，请重新连接");
        JOptionPane.showMessageDialog(frame,
                "与服务器的连接已断开。\n请检查服务器是否仍在运行，然后重新连接。",
                "连接断开", JOptionPane.WARNING_MESSAGE);
    }

    /* ==================== 大厅操作 ==================== */

    private void searchRooms() {
        if (!loggedIn || roomId >= 0) {
            return;
        }
        submittedSearch = sanitize(searchField.getText());
        sendLine("SEARCH\t" + submittedSearch);
        setStatus(lobbyStatus, "正在搜索...", MUTED);
    }

    private void refreshRooms() {
        if (!loggedIn || roomId >= 0) {
            return;
        }
        submittedSearch = sanitize(searchField.getText());
        sendLine("SEARCH\t" + submittedSearch);
        setStatus(lobbyStatus, "正在刷新房间列表...", MUTED);
    }

    private void createRoom() {
        if (!loggedIn || roomId >= 0) {
            return;
        }
        String input = JOptionPane.showInputDialog(frame, "请输入房间名称：", "新建房间",
                JOptionPane.QUESTION_MESSAGE);
        if (input == null) {
            return;
        }
        String roomName = sanitize(input);
        if (roomName.isEmpty()) {
            JOptionPane.showMessageDialog(frame, "房间名称不能为空。", "提示",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (roomName.codePointCount(0, roomName.length()) > 24) {
            JOptionPane.showMessageDialog(frame, "房间名称最多 24 个字符。", "提示",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        sendLine("CREATE\t" + roomName);
    }

    private void joinSelectedRoom() {
        if (!loggedIn || roomId >= 0) {
            return;
        }
        int selectedRow = roomTable.getSelectedRow();
        if (selectedRow < 0) {
            setStatus(lobbyStatus, "请先选中一个房间", ACCENT);
            return;
        }
        Object roomIdValue = roomModel.getValueAt(selectedRow, 0);
        sendLine("JOIN\t" + roomIdValue);
    }

    private void leaveRoom() {
        if (roomId < 0) {
            return;
        }
        leaveButton.setEnabled(false);
        setStatus(statusArea, "正在退出房间...", MUTED);
        sendLine("LEAVE");
    }

    private void toggleReady() {
        if (roomId < 0 || mySeat < 0) {
            return;
        }
        boolean target = !ready[mySeat];
        sendLine("READY\t" + (target ? "1" : "0"));
    }

    /* ==================== 服务器消息处理 ==================== */

    private void handleServerMessage(String message) {
        if (message == null || message.isEmpty()) {
            return;
        }
        String[] parts = message.split("\t", -1);
        String type = parts[0];
        if ("ROOMS".equals(type)) {
            handleRooms(parts);
        } else if ("JOIN_OK".equals(type)) {
            handleJoinOk(parts);
        } else if ("ROOM_UPDATE".equals(type)) {
            handleRoomUpdate(parts);
        } else if ("GAME_START".equals(type)) {
            handleGameStart(parts);
        } else if ("MOVE".equals(type)) {
            handleMove(parts);
        } else if ("GAME_OVER".equals(type)) {
            handleGameOver(parts);
        } else if ("GAME_ABORTED".equals(type)) {
            handleGameAborted(parts);
        } else if ("NOTICE".equals(type)) {
            handleNotice(parts);
        } else if ("LEFT".equals(type)) {
            handleLeft();
        } else if ("ERROR".equals(type)) {
            handleError(parts);
        }
    }

    private void handleRooms(String[] parts) {
        if (parts.length < 2) {
            return;
        }
        int count;
        try {
            count = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return;
        }

        roomModel.setRowCount(0);
        int offset = 2;
        for (int i = 0; i < count; i++) {
            if (offset + 4 >= parts.length) {
                break;
            }
            String id = parts[offset];
            String name = parts[offset + 1];
            String owner = parts[offset + 2];
            int playerCount;
            try {
                playerCount = Integer.parseInt(parts[offset + 3]);
            } catch (NumberFormatException e) {
                playerCount = 0;
            }
            String status = parts[offset + 4];
            String statusText;
            if ("PLAYING".equals(status)) {
                statusText = "对战中";
            } else if (playerCount >= 2) {
                statusText = "等待准备";
            } else {
                statusText = "等待加入";
            }
            roomModel.addRow(new Object[]{id, name, owner, playerCount + "/2", statusText});
            offset += 5;
        }

        if (submittedSearch.isEmpty()) {
            roomCountLabel.setText("共 " + count + " 个房间");
        } else {
            roomCountLabel.setText("搜索到 " + count + " 个房间");
        }

        if (count == 0) {
            if (submittedSearch.isEmpty()) {
                setStatus(lobbyStatus, "暂无房间，点击“新建房间”创建第一个房间", MUTED);
            } else {
                setStatus(lobbyStatus, "没有找到名称包含“" + submittedSearch + "”的房间", MUTED);
            }
        } else {
            setStatus(lobbyStatus, "房间列表已更新", MUTED);
        }
        roomTable.clearSelection();
    }

    private void handleJoinOk(String[] parts) {
        if (parts.length < 4) {
            return;
        }
        try {
            roomId = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return;
        }
        roomName = parts[2];
        try {
            mySeat = Integer.parseInt(parts[3]);
        } catch (NumberFormatException e) {
            mySeat = -1;
        }

        players[0] = "";
        players[1] = "";
        ready[0] = false;
        ready[1] = false;
        roomStatus = "WAITING";
        roomOwner = "";
        roomTurn = -1;
        board = new int[BOARD_SIZE][BOARD_SIZE];
        playing = false;
        gameOver = false;
        lastRow = -1;
        lastCol = -1;
        winLine.clear();
        movePending = false;
        resultLabel.setText(" ");
        leaveButton.setEnabled(true);
        readyButton.setVisible(false);
        setStatus(statusArea, "已加入房间，等待房间信息...", MUTED);

        frame.setTitle("五子棋 - " + roomName);
        cardLayout.show(cards, "room");
        updateRoomUi();
    }

    private void handleRoomUpdate(String[] parts) {
        if (parts.length < 10 || roomId < 0) {
            return;
        }
        int id;
        try {
            id = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return;
        }
        if (id != roomId) {
            return;
        }

        roomName = parts[2];
        players[0] = "-".equals(parts[3]) ? "" : parts[3];
        players[1] = "-".equals(parts[4]) ? "" : parts[4];
        ready[0] = "1".equals(parts[5]);
        ready[1] = "1".equals(parts[6]);
        roomStatus = parts[7];
        try {
            roomTurn = Integer.parseInt(parts[8]);
        } catch (NumberFormatException e) {
            roomTurn = -1;
        }
        roomOwner = "-".equals(parts[9]) ? "" : parts[9];

        playing = "PLAYING".equals(roomStatus);
        if (playing) {
            gameOver = false;
        }
        movePending = false;
        updateRoomUi();
    }

    private void handleGameStart(String[] parts) {
        if (roomId < 0 || parts.length < 2) {
            return;
        }
        int firstSeat;
        try {
            firstSeat = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return;
        }
        board = new int[BOARD_SIZE][BOARD_SIZE];
        winLine.clear();
        lastRow = -1;
        lastCol = -1;
        playing = true;
        gameOver = false;
        movePending = false;
        roomStatus = "PLAYING";
        roomTurn = firstSeat;
        resultLabel.setText(" ");
        readyButton.setVisible(false);
        boardPanel.clearHover();
        updateRoomUi();
        boardPanel.repaint();
    }

    private void handleMove(String[] parts) {
        if (roomId < 0 || parts.length < 4) {
            return;
        }
        try {
            int seat = Integer.parseInt(parts[1]);
            int row = Integer.parseInt(parts[2]);
            int col = Integer.parseInt(parts[3]);
            if ((seat != 0 && seat != 1) || row < 0 || row >= BOARD_SIZE || col < 0 || col >= BOARD_SIZE) {
                return;
            }
            board[row][col] = seat + 1;
            lastRow = row;
            lastCol = col;
            movePending = false;
            boardPanel.repaint();
        } catch (NumberFormatException ignored) {
            // 忽略格式不正确的落子消息
        }
    }

    private void handleGameOver(String[] parts) {
        if (roomId < 0 || parts.length < 3) {
            return;
        }
        int winner;
        try {
            winner = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return;
        }
        String reason = parts[2];

        winLine.clear();
        if ("FIVE".equals(reason)) {
            for (int i = 3; i + 1 < parts.length; i += 2) {
                try {
                    winLine.add(new int[]{Integer.parseInt(parts[i]), Integer.parseInt(parts[i + 1])});
                } catch (NumberFormatException ignored) {
                    // 忽略格式不正确的坐标
                }
            }
        }

        playing = false;
        gameOver = true;
        movePending = false;
        readyButton.setVisible(false);

        if (winner == 0 || winner == 1) {
            String color = winner == 0 ? "黑方" : "白方";
            String name = players[winner].isEmpty() ? "玩家" : players[winner];
            resultLabel.setText(color + " " + name + " 获胜！");
            resultLabel.setForeground(ACCENT);
        } else {
            resultLabel.setText("本局和棋");
            resultLabel.setForeground(MUTED);
        }
        turnLabel.setText("本局结束");
        turnLabel.setForeground(ACCENT);
        setStatus(statusArea, "本局结束，双方重新准备后可开始下一局。", MUTED);
        boardPanel.repaint();

        // 胜方直接显示在右侧结果栏，不弹出阻塞式对话框；接下来的
        // ROOM_UPDATE 会把“准备”按钮重新显示出来。
    }

    private void handleGameAborted(String[] parts) {
        if (roomId < 0) {
            return;
        }
        playing = false;
        gameOver = true;
        movePending = false;
        winLine.clear();
        lastRow = -1;
        lastCol = -1;
        board = new int[BOARD_SIZE][BOARD_SIZE];
        readyButton.setVisible(false);
        resultLabel.setText(parts.length > 1 ? parts[1] : "对手已离开");
        resultLabel.setForeground(ACCENT);
        turnLabel.setText("对局已中止");
        turnLabel.setForeground(ACCENT);
        setStatus(statusArea, "等待新的对手加入房间。", MUTED);
        boardPanel.clearHover();
        boardPanel.repaint();
    }

    private void handleNotice(String[] parts) {
        if (roomId < 0) {
            return;
        }
        String message = parts.length > 1 ? parts[1] : "收到服务器通知";
        if (!playing && message.contains("对手已离开")) {
            board = new int[BOARD_SIZE][BOARD_SIZE];
            winLine.clear();
            lastRow = -1;
            lastCol = -1;
            gameOver = false;
            resultLabel.setText(" ");
            boardPanel.clearHover();
            boardPanel.repaint();
        }
        setStatus(statusArea, message, ACCENT);
    }

    private void handleLeft() {
        resetRoomState();
        leaveButton.setEnabled(true);
        cardLayout.show(cards, "lobby");
        frame.setTitle("五子棋 - " + nickname);
        searchField.setText("");
        submittedSearch = "";
        setStatus(lobbyStatus, "已退出房间，正在刷新房间列表...", MUTED);
        sendLine("LIST\t");
    }

    private void handleError(String[] parts) {
        String message = parts.length > 1 ? parts[1] : "操作失败";
        if (roomId >= 0) {
            movePending = false;
            setStatus(statusArea, "操作失败：" + message, ACCENT);
            if (leaveButton != null) {
                leaveButton.setEnabled(true);
            }
        } else if (loggedIn) {
            setStatus(lobbyStatus, message, ACCENT);
            JOptionPane.showMessageDialog(frame, message, "操作提示", JOptionPane.WARNING_MESSAGE);
        }
    }

    /* ==================== 房间界面更新 ==================== */

    private void resetRoomState() {
        roomId = -1;
        roomName = "";
        mySeat = -1;
        players[0] = "";
        players[1] = "";
        ready[0] = false;
        ready[1] = false;
        roomStatus = "WAITING";
        roomOwner = "";
        roomTurn = -1;
        board = new int[BOARD_SIZE][BOARD_SIZE];
        playing = false;
        gameOver = false;
        lastRow = -1;
        lastCol = -1;
        winLine.clear();
        movePending = false;
        if (readyButton != null) {
            readyButton.setVisible(false);
        }
        if (leaveButton != null) {
            leaveButton.setEnabled(true);
        }
        if (resultLabel != null) {
            resultLabel.setText(" ");
        }
        if (boardPanel != null) {
            boardPanel.clearHover();
            boardPanel.repaint();
        }
    }

    private void updateRoomUi() {
        if (roomId < 0) {
            return;
        }
        roomTitleLabel.setText("房间：" + roomName + "  (#" + roomId + ")");
        ownerLabel.setText("房主：" + (roomOwner.isEmpty() ? "—" : roomOwner));

        blackNameLabel.setText("黑方：" + formatPlayerName(0));
        whiteNameLabel.setText("白方：" + formatPlayerName(1));
        blackStateLabel.setText(formatPlayerState(0));
        whiteStateLabel.setText(formatPlayerState(1));
        blackStateLabel.setForeground(playerStateColor(0));
        whiteStateLabel.setForeground(playerStateColor(1));

        boolean both = !players[0].isEmpty() && !players[1].isEmpty();
        if (playing) {
            if (roomTurn == mySeat) {
                turnLabel.setText("轮到你落子");
                turnLabel.setForeground(SUCCESS);
                setStatus(statusArea, "请点击棋盘交叉点落子。", MUTED);
            } else {
                turnLabel.setText("等待对手落子");
                turnLabel.setForeground(MUTED);
                setStatus(statusArea, "对手正在思考，请稍候。", MUTED);
            }
        } else if (gameOver) {
            turnLabel.setText("本局结束");
            turnLabel.setForeground(ACCENT);
            setStatus(statusArea, "本局已经结束，双方重新准备后可开始下一局。", MUTED);
        } else if (!both) {
            turnLabel.setText("等待对手加入");
            turnLabel.setForeground(HEADER_BG);
            setStatus(statusArea, "把房间号告诉好友，等待另一位玩家加入。", MUTED);
        } else {
            turnLabel.setText("等待准备");
            turnLabel.setForeground(HEADER_BG);
            if (ready[mySeat]) {
                setStatus(statusArea, "你已准备，等待对手准备。", MUTED);
            } else {
                setStatus(statusArea, "双方都点击“准备”后，对局立即开始。", MUTED);
            }
        }

        boolean showReady = both && !playing;
        readyButton.setVisible(showReady);
        readyButton.setEnabled(showReady);
        readyButton.setText(ready[mySeat] ? "取消准备" : "准备");

        roomPanel.revalidate();
        roomPanel.repaint();
        boardPanel.repaint();
    }

    private String formatPlayerName(int seat) {
        if (players[seat].isEmpty()) {
            return "等待加入";
        }
        return players[seat] + (mySeat == seat ? "（我）" : "");
    }

    private String formatPlayerState(int seat) {
        if (players[seat].isEmpty()) {
            return " ";
        }
        if (playing) {
            return "对局中";
        }
        if (!players[0].isEmpty() && !players[1].isEmpty()) {
            return ready[seat] ? "已准备" : "未准备";
        }
        return "等待对手";
    }

    private Color playerStateColor(int seat) {
        if (players[seat].isEmpty()) {
            return MUTED;
        }
        if (playing) {
            return MUTED;
        }
        if (!players[0].isEmpty() && !players[1].isEmpty()) {
            return ready[seat] ? SUCCESS : new Color(0x9A6700);
        }
        return MUTED;
    }

    private void setStatus(JLabel label, String message, Color color) {
        label.setText(message);
        label.setForeground(color);
    }

    private void setStatus(JTextArea area, String message, Color color) {
        area.setText(message);
        area.setForeground(color);
    }

    private static String sanitize(String value) {
        if (value == null) {
            return "";
        }
        return value.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim();
    }

    private static String friendlyMessage(IOException e) {
        String message = e.getMessage();
        return message == null || message.trim().isEmpty() ? e.getClass().getSimpleName() : message;
    }

    /* ==================== 表格渲染器 ==================== */

    private static class RoomTableRenderer extends DefaultTableCellRenderer {
        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                boolean hasFocus, int row, int column) {
            Component component = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
            if (isSelected) {
                setBackground(table.getSelectionBackground());
                setForeground(table.getSelectionForeground());
            } else {
                setBackground((row % 2 == 0) ? Color.WHITE : new Color(0xFBF8F1));
                setForeground(TEXT);
            }

            if (column == 0 || column == 3 || column == 4) {
                setHorizontalAlignment(CENTER);
            } else {
                setHorizontalAlignment(LEFT);
            }

            if (column == 4 && !isSelected) {
                String state = String.valueOf(value);
                if ("对战中".equals(state)) {
                    setForeground(ACCENT);
                    setFont(uiFont(Font.BOLD, 13));
                } else if ("等待准备".equals(state)) {
                    setForeground(new Color(0x9A6700));
                    setFont(uiFont(Font.PLAIN, 13));
                } else {
                    setForeground(SUCCESS);
                    setFont(uiFont(Font.PLAIN, 13));
                }
            } else {
                setFont(uiFont(Font.PLAIN, 13));
            }
            return component;
        }
    }

    /* ==================== 棋盘 ==================== */

    private class BoardPanel extends JPanel {
        private static final long serialVersionUID = 1L;
        private int hoverRow = -1;
        private int hoverCol = -1;

        BoardPanel() {
            setOpaque(true);
            setBackground(new Color(0xD9B46F));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    handleBoardClick(e.getX(), e.getY());
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    clearHover();
                }
            });
            addMouseMotionListener(new MouseMotionAdapter() {
                @Override
                public void mouseMoved(MouseEvent e) {
                    updateHover(e.getX(), e.getY());
                }
            });
        }

        private void handleBoardClick(int x, int y) {
            if (!playing || gameOver || movePending || roomTurn != mySeat || roomTurn < 0) {
                return;
            }
            int[] cell = toCell(x, y);
            if (cell == null || board[cell[0]][cell[1]] != EMPTY) {
                return;
            }
            movePending = true;
            clearHover();
            sendLine("MOVE\t" + cell[0] + "\t" + cell[1]);
        }

        private void updateHover(int x, int y) {
            if (!playing || gameOver || movePending || roomTurn != mySeat) {
                setHover(-1, -1);
                setCursor(Cursor.getDefaultCursor());
                return;
            }
            int[] cell = toCell(x, y);
            if (cell != null && board[cell[0]][cell[1]] == EMPTY) {
                setHover(cell[0], cell[1]);
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            } else {
                setHover(-1, -1);
                setCursor(Cursor.getDefaultCursor());
            }
        }

        private void setHover(int row, int col) {
            if (hoverRow == row && hoverCol == col) {
                return;
            }
            hoverRow = row;
            hoverCol = col;
            repaint();
        }

        void clearHover() {
            hoverRow = -1;
            hoverCol = -1;
            setCursor(Cursor.getDefaultCursor());
            repaint();
        }

        private int[] toCell(int x, int y) {
            Geometry geometry = geometry();
            if (geometry.cell <= 0) {
                return null;
            }
            int col = (int) Math.round((x - geometry.left) / geometry.cell);
            int row = (int) Math.round((y - geometry.top) / geometry.cell);
            if (row < 0 || row >= BOARD_SIZE || col < 0 || col >= BOARD_SIZE) {
                return null;
            }
            double centerX = geometry.left + col * geometry.cell;
            double centerY = geometry.top + row * geometry.cell;
            double dx = x - centerX;
            double dy = y - centerY;
            double tolerance = geometry.cell * 0.48;
            if (dx * dx + dy * dy > tolerance * tolerance) {
                return null;
            }
            return new int[]{row, col};
        }

        private Geometry geometry() {
            int width = getWidth();
            int height = getHeight();
            if (width <= 0 || height <= 0) {
                return new Geometry(0, 0, 0);
            }
            double pad = Math.max(22.0, Math.min(width, height) * 0.07);
            double usable = Math.min(width, height) - 2 * pad;
            double cell = usable / (BOARD_SIZE - 1);
            double left = (width - usable) / 2.0;
            double top = (height - usable) / 2.0;
            return new Geometry(cell, left, top);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g2 = (Graphics2D) graphics.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

            int width = getWidth();
            int height = getHeight();
            g2.setPaint(new GradientPaint(0, 0, new Color(0xEFDBA9), 0, height, new Color(0xD2A45C)));
            g2.fillRect(0, 0, width, height);

            Geometry geometry = geometry();
            if (geometry.cell <= 0) {
                g2.dispose();
                return;
            }

            drawGrid(g2, geometry);
            drawStarPoints(g2, geometry);
            drawStones(g2, geometry);
            drawWinningRings(g2, geometry);
            drawLastMove(g2, geometry);
            drawHover(g2, geometry);
            g2.dispose();
        }

        private void drawGrid(Graphics2D g2, Geometry geometry) {
            double end = geometry.cell * (BOARD_SIZE - 1);
            g2.setColor(new Color(0x5A3B1B));
            g2.setStroke(new BasicStroke(1.15f));
            for (int i = 0; i < BOARD_SIZE; i++) {
                double position = i * geometry.cell;
                g2.draw(new Line2D.Double(geometry.left, geometry.top + position,
                        geometry.left + end, geometry.top + position));
                g2.draw(new Line2D.Double(geometry.left + position, geometry.top,
                        geometry.left + position, geometry.top + end));
            }
            g2.setStroke(new BasicStroke(2.2f));
            g2.draw(new Line2D.Double(geometry.left, geometry.top, geometry.left + end, geometry.top));
            g2.draw(new Line2D.Double(geometry.left, geometry.top + end,
                    geometry.left + end, geometry.top + end));
            g2.draw(new Line2D.Double(geometry.left, geometry.top, geometry.left, geometry.top + end));
            g2.draw(new Line2D.Double(geometry.left + end, geometry.top,
                    geometry.left + end, geometry.top + end));
        }

        private void drawStarPoints(Graphics2D g2, Geometry geometry) {
            int[][] points = {{3, 3}, {3, 11}, {11, 3}, {11, 11}, {7, 7}};
            double radius = Math.max(3.0, geometry.cell * 0.075);
            g2.setColor(new Color(0x4A2F12));
            for (int[] point : points) {
                double x = geometry.left + point[1] * geometry.cell;
                double y = geometry.top + point[0] * geometry.cell;
                g2.fill(new Ellipse2D.Double(x - radius, y - radius, radius * 2, radius * 2));
            }
        }

        private void drawStones(Graphics2D g2, Geometry geometry) {
            double radius = geometry.cell * 0.43;
            for (int row = 0; row < BOARD_SIZE; row++) {
                for (int col = 0; col < BOARD_SIZE; col++) {
                    if (board[row][col] == EMPTY) {
                        continue;
                    }
                    double x = geometry.left + col * geometry.cell;
                    double y = geometry.top + row * geometry.cell;
                    drawStone(g2, x, y, radius, board[row][col] == BLACK);
                }
            }
        }

        private void drawStone(Graphics2D g2, double centerX, double centerY, double radius, boolean black) {
            g2.setColor(new Color(0, 0, 0, 55));
            g2.fill(new Ellipse2D.Double(centerX - radius + 1.5, centerY - radius + 2.5,
                    radius * 2, radius * 2));

            Point2D focus = new Point2D.Double(centerX - radius * 0.34, centerY - radius * 0.34);
            float gradientRadius = (float) (radius * 1.55);
            float[] fractions = {0f, 0.55f, 1f};
            Color[] colors;
            if (black) {
                colors = new Color[]{new Color(115, 115, 115), new Color(32, 32, 32), new Color(0, 0, 0)};
            } else {
                colors = new Color[]{new Color(255, 255, 255), new Color(246, 243, 234),
                        new Color(191, 184, 168)};
            }
            g2.setPaint(new RadialGradientPaint(focus, gradientRadius, fractions, colors));
            Ellipse2D.Double stone = new Ellipse2D.Double(centerX - radius, centerY - radius,
                    radius * 2, radius * 2);
            g2.fill(stone);

            g2.setColor(black ? new Color(0, 0, 0, 150) : new Color(120, 112, 96, 180));
            g2.setStroke(new BasicStroke(1.0f));
            g2.draw(stone);
        }

        private void drawWinningRings(Graphics2D g2, Geometry geometry) {
            if (winLine.isEmpty()) {
                return;
            }
            double radius = geometry.cell * 0.43;
            g2.setColor(new Color(255, 190, 0, 220));
            g2.setStroke(new BasicStroke(Math.max(2.2f, (float) (geometry.cell * 0.075))));
            for (int[] cell : winLine) {
                if (cell[0] < 0 || cell[0] >= BOARD_SIZE || cell[1] < 0 || cell[1] >= BOARD_SIZE) {
                    continue;
                }
                double x = geometry.left + cell[1] * geometry.cell;
                double y = geometry.top + cell[0] * geometry.cell;
                double ringRadius = radius + Math.max(2.0, geometry.cell * 0.07);
                g2.draw(new Ellipse2D.Double(x - ringRadius, y - ringRadius,
                        ringRadius * 2, ringRadius * 2));
            }
        }

        private void drawLastMove(Graphics2D g2, Geometry geometry) {
            if (lastRow < 0 || lastCol < 0 || board[lastRow][lastCol] == EMPTY) {
                return;
            }
            double x = geometry.left + lastCol * geometry.cell;
            double y = geometry.top + lastRow * geometry.cell;
            double radius = Math.max(2.2, geometry.cell * 0.105);
            g2.setColor(new Color(255, 255, 255, 190));
            g2.fill(new Ellipse2D.Double(x - radius - 1.2, y - radius - 1.2,
                    (radius + 1.2) * 2, (radius + 1.2) * 2));
            g2.setColor(new Color(0xD32F2F));
            g2.fill(new Ellipse2D.Double(x - radius, y - radius, radius * 2, radius * 2));
        }

        private void drawHover(Graphics2D g2, Geometry geometry) {
            if (!playing || gameOver || movePending || roomTurn != mySeat
                    || hoverRow < 0 || hoverCol < 0 || board[hoverRow][hoverCol] != EMPTY) {
                return;
            }
            double radius = geometry.cell * 0.43;
            double x = geometry.left + hoverCol * geometry.cell;
            double y = geometry.top + hoverRow * geometry.cell;
            g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.38f));
            drawStone(g2, x, y, radius, mySeat == 0);
            g2.setComposite(AlphaComposite.SrcOver);
        }
    }

    private static class Geometry {
        final double cell;
        final double left;
        final double top;

        Geometry(double cell, double left, double top) {
            this.cell = cell;
            this.left = left;
            this.top = top;
        }
    }
}
