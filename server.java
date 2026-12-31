import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.WindowConstants;
import javax.swing.table.DefaultTableModel;

/**
 * 五子棋联机对战服务器。
 *
 * 启动方式：
 *   java server                 启动带监控界面的服务器（默认端口 8888）
 *   java server --nogui         以无界面模式启动（便于测试）
 *   java server --port 9000     指定监听端口
 *
 * 服务器包含一个接收连接的线程和每个客户端一个处理线程，所有共享状态都在
 * LOCK 上同步。客户端发来的消息以及服务器发出的消息均为 UTF-8 文本行，
 * 命令与字段之间使用制表符（\t）分隔。
 *
 * 说明：本程序只保存运行期内存数据，不写入文件或数据库，符合“无持久化”的要求。
 */
public class server {

    private static final int BOARD_SIZE = 15;
    private static final int STATUS_WAITING = 0;
    private static final int STATUS_PLAYING = 1;
    private static final int DEFAULT_PORT = 8888;

    private static final Object LOCK = new Object();
    private static final Map<String, ClientHandler> CLIENTS = new HashMap<String, ClientHandler>();
    private static final Map<Integer, Room> ROOMS = new LinkedHashMap<Integer, Room>();
    private static final Random RANDOM = new Random();
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private static int port = DEFAULT_PORT;
    private static int nextRoomId = 1;
    private static ServerSocket serverSocket;
    private static volatile boolean running = false;

    /* ---------- 服务器监控界面组件 ---------- */
    private static JFrame frame;
    private static JLabel statusLabel;
    private static JLabel onlineLabel;
    private static JLabel roomLabel;
    private static JTextArea logArea;
    private static DefaultTableModel roomTableModel;

    public static void main(String[] args) {
        boolean noGui = false;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("--nogui".equalsIgnoreCase(arg) || "console".equalsIgnoreCase(arg)) {
                noGui = true;
            } else if ("--port".equalsIgnoreCase(arg) && i + 1 < args.length) {
                port = parsePort(args[++i]);
            } else if (arg.startsWith("--port=")) {
                port = parsePort(arg.substring("--port=".length()));
            }
        }

        boolean desktop = !noGui && !GraphicsEnvironment.isHeadless();
        try {
            serverSocket = new ServerSocket(port);
        } catch (IOException e) {
            String message = "无法在端口 " + port + " 启动服务器：" + e.getMessage();
            if (desktop) {
                SwingUtilities.invokeLater(new Runnable() {
                    public void run() {
                        JOptionPane.showMessageDialog(null, message, "启动失败",
                                JOptionPane.ERROR_MESSAGE);
                    }
                });
            } else {
                System.err.println(message);
            }
            return;
        }

        running = true;
        if (desktop) {
            SwingUtilities.invokeLater(new Runnable() {
                public void run() {
                    createGui();
                    log("服务器已启动，正在监听端口 " + port);
                    startAcceptLoop();
                }
            });
        } else {
            System.out.println("五子棋服务器已启动，监听端口 " + port + "（无界面模式）");
            startAcceptLoop();
        }
    }

    private static int parsePort(String value) {
        try {
            int parsed = Integer.parseInt(value);
            if (parsed >= 1 && parsed <= 65535) {
                return parsed;
            }
        } catch (NumberFormatException ignored) {
            // 使用默认端口
        }
        System.err.println("无效端口：" + value + "，将使用默认端口 " + DEFAULT_PORT);
        return DEFAULT_PORT;
    }

    private static void startAcceptLoop() {
        Thread acceptThread = new Thread(new Runnable() {
            public void run() {
                while (running) {
                    try {
                        Socket socket = serverSocket.accept();
                        ClientHandler handler = new ClientHandler(socket);
                        Thread thread = new Thread(handler, "client-" + socket.getRemoteSocketAddress());
                        thread.setDaemon(false);
                        thread.start();
                    } catch (IOException e) {
                        if (running) {
                            log("接受客户端连接失败：" + e.getMessage());
                        }
                    }
                }
            }
        }, "accept-loop");
        acceptThread.start();
    }

    private static void stopServer() {
        if (!running) {
            return;
        }
        running = false;
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (IOException ignored) {
            // 忽略关闭异常
        }

        List<ClientHandler> snapshot;
        synchronized (LOCK) {
            snapshot = new ArrayList<ClientHandler>(CLIENTS.values());
            CLIENTS.clear();
            ROOMS.clear();
        }
        for (ClientHandler handler : snapshot) {
            handler.closeSocket();
        }
        log("服务器已停止");
        refreshServerView();
    }

    /* ---------- 监控界面 ---------- */

    private static void createGui() {
        try {
            UIManager.setLookAndFeel("javax.swing.plaf.nimbus.NimbusLookAndFeel");
        } catch (Exception ignored) {
            // 使用默认外观
        }

        frame = new JFrame("五子棋对战服务器");
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.setMinimumSize(new Dimension(760, 560));
        frame.setSize(880, 640);
        frame.setLocationRelativeTo(null);

        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(new Color(31, 77, 58));
        header.setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));

        JPanel headerText = new JPanel(new GridLayout(2, 1, 0, 2));
        headerText.setOpaque(false);
        JLabel title = new JLabel("五子棋对战服务器");
        title.setFont(new Font("Microsoft YaHei", Font.BOLD, 20));
        title.setForeground(Color.WHITE);
        statusLabel = new JLabel("正在启动...");
        statusLabel.setFont(new Font("Microsoft YaHei", Font.PLAIN, 12));
        statusLabel.setForeground(new Color(220, 235, 225));
        headerText.add(title);
        headerText.add(statusLabel);

        JButton stopButton = new JButton("停止服务");
        stopButton.setFocusPainted(false);
        stopButton.setFont(new Font("Microsoft YaHei", Font.PLAIN, 12));
        stopButton.setBackground(new Color(176, 58, 46));
        stopButton.setForeground(Color.WHITE);
        stopButton.addActionListener(e -> {
            stopServer();
            stopButton.setEnabled(false);
        });

        header.add(headerText, BorderLayout.CENTER);
        header.add(stopButton, BorderLayout.EAST);

        JPanel summaryPanel = new JPanel(new GridLayout(1, 2, 12, 0));
        summaryPanel.setBackground(new Color(247, 242, 231));
        summaryPanel.setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 14));
        onlineLabel = new JLabel("在线玩家：0");
        roomLabel = new JLabel("房间数量：0");
        Font summaryFont = new Font("Microsoft YaHei", Font.BOLD, 13);
        onlineLabel.setFont(summaryFont);
        roomLabel.setFont(summaryFont);
        onlineLabel.setForeground(new Color(55, 71, 79));
        roomLabel.setForeground(new Color(55, 71, 79));
        summaryPanel.add(onlineLabel);
        summaryPanel.add(roomLabel);

        roomTableModel = new DefaultTableModel(
                new Object[]{"房间号", "房间名称", "房主", "人数", "状态"}, 0) {
            private static final long serialVersionUID = 1L;

            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable roomTable = new JTable(roomTableModel);
        roomTable.setFont(new Font("Microsoft YaHei", Font.PLAIN, 12));
        roomTable.setRowHeight(28);
        roomTable.getTableHeader().setFont(new Font("Microsoft YaHei", Font.BOLD, 12));
        roomTable.setFillsViewportHeight(true);
        roomTable.setShowVerticalLines(false);

        logArea = new JTextArea();
        logArea.setEditable(false);
        logArea.setFont(new Font("Microsoft YaHei", Font.PLAIN, 12));
        logArea.setBackground(new Color(250, 250, 247));
        logArea.setForeground(new Color(38, 50, 56));
        logArea.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));

        JSplitPane splitPane = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                titledScroll("房间列表", roomTable), titledScroll("运行日志", logArea));
        splitPane.setResizeWeight(0.42);
        splitPane.setDividerSize(6);
        splitPane.setBorder(BorderFactory.createEmptyBorder(8, 12, 12, 12));
        splitPane.setBackground(new Color(247, 242, 231));

        JPanel top = new JPanel(new BorderLayout());
        top.add(header, BorderLayout.NORTH);
        top.add(summaryPanel, BorderLayout.SOUTH);

        JPanel content = new JPanel(new BorderLayout());
        content.setBackground(new Color(247, 242, 231));
        content.add(top, BorderLayout.NORTH);
        content.add(splitPane, BorderLayout.CENTER);

        frame.setContentPane(content);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                stopServer();
                frame.dispose();
            }
        });

        refreshServerView();
        frame.setVisible(true);
    }

    private static JScrollPane titledScroll(String title, Component component) {
        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setBackground(Color.WHITE);
        JLabel label = new JLabel(title);
        label.setFont(new Font("Microsoft YaHei", Font.BOLD, 12));
        label.setForeground(new Color(31, 77, 58));
        label.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        wrapper.add(label, BorderLayout.NORTH);
        JScrollPane scrollPane = new JScrollPane(component);
        scrollPane.setBorder(BorderFactory.createLineBorder(new Color(220, 214, 200)));
        wrapper.add(scrollPane, BorderLayout.CENTER);
        return new JScrollPane(wrapper);
    }

    private static void refreshServerView() {
        if (statusLabel == null && roomTableModel == null) {
            return;
        }
        final int online;
        final int playingCount;
        final Object[][] rows;
        synchronized (LOCK) {
            online = CLIENTS.size();
            playingCount = countPlayingRooms();
            rows = new Object[ROOMS.size()][5];
            int index = 0;
            for (Room room : ROOMS.values()) {
                rows[index][0] = room.id;
                rows[index][1] = room.name;
                rows[index][2] = room.owner == null ? "-" : room.owner;
                rows[index][3] = room.playerCount() + "/2";
                if (room.status == STATUS_PLAYING) {
                    rows[index][4] = "对战中";
                } else if (room.playerCount() == 2) {
                    rows[index][4] = "等待准备";
                } else {
                    rows[index][4] = "等待加入";
                }
                index++;
            }
        }

        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                if (statusLabel != null) {
                    String state = running ? "服务运行中" : "服务已停止";
                    statusLabel.setText(state + "   |   端口 " + port + "   |   在线 " + online
                            + "   |   房间 " + rows.length + "   |   对局 " + playingCount);
                }
                if (onlineLabel != null) {
                    onlineLabel.setText("在线玩家：" + online);
                }
                if (roomLabel != null) {
                    roomLabel.setText("房间数量：" + rows.length);
                }
                if (roomTableModel != null) {
                    roomTableModel.setRowCount(0);
                    for (Object[] row : rows) {
                        roomTableModel.addRow(row);
                    }
                }
            }
        });
    }

    private static int countPlayingRooms() {
        int count = 0;
        for (Room room : ROOMS.values()) {
            if (room.status == STATUS_PLAYING) {
                count++;
            }
        }
        return count;
    }

    private static void log(String message) {
        final String line = "[" + LocalTime.now().format(TIME_FORMAT) + "] " + message;
        System.out.println(line);
        if (logArea != null) {
            SwingUtilities.invokeLater(new Runnable() {
                public void run() {
                    logArea.append(line + "\n");
                    logArea.setCaretPosition(logArea.getDocument().getLength());
                }
            });
        }
    }

    /* ---------- 通用工具方法 ---------- */

    /**
     * 去掉首尾空白，并把协议中不允许出现的控制字符替换为空格。
     * 昵称、房间名和搜索词都通过该方法清洗，避免破坏以制表符分隔的消息格式。
     */
    private static String cleanText(String value, int maxCodePoints) {
        if (value == null) {
            return "";
        }
        String cleaned = value.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim();
        if (cleaned.codePointCount(0, cleaned.length()) > maxCodePoints) {
            cleaned = cleaned.substring(0, cleaned.offsetByCodePoints(0, maxCodePoints)).trim();
        }
        return cleaned;
    }

    private static String nameOrDash(ClientHandler client) {
        return client == null ? "-" : client.nickname;
    }

    private static void sendRoomListLocked(ClientHandler client) {
        client.send(buildRoomList(client.searchKeyword));
    }

    private static String buildRoomList(String keyword) {
        String filter = keyword == null ? "" : keyword.toLowerCase(Locale.ROOT);
        List<Room> matched = new ArrayList<Room>();
        for (Room room : ROOMS.values()) {
            if (filter.isEmpty() || room.name.toLowerCase(Locale.ROOT).contains(filter)) {
                matched.add(room);
            }
        }

        StringBuilder builder = new StringBuilder("ROOMS\t").append(matched.size());
        for (Room room : matched) {
            builder.append('\t').append(room.id)
                    .append('\t').append(room.name)
                    .append('\t').append(room.owner == null ? "-" : room.owner)
                    .append('\t').append(room.playerCount())
                    .append('\t').append(room.status == STATUS_PLAYING ? "PLAYING" : "WAITING");
        }
        return builder.toString();
    }

    private static void broadcastRoomListLocked() {
        for (ClientHandler client : new ArrayList<ClientHandler>(CLIENTS.values())) {
            if (client.room == null) {
                sendRoomListLocked(client);
            }
        }
    }

    private static void broadcastRoomUpdateLocked(Room room) {
        String message = roomUpdateMessage(room);
        if (room.seats[0] != null) {
            room.seats[0].send(message);
        }
        if (room.seats[1] != null) {
            room.seats[1].send(message);
        }
    }

    private static String roomUpdateMessage(Room room) {
        return "ROOM_UPDATE\t" + room.id
                + "\t" + room.name
                + "\t" + nameOrDash(room.seats[0])
                + "\t" + nameOrDash(room.seats[1])
                + "\t" + (room.ready[0] ? "1" : "0")
                + "\t" + (room.ready[1] ? "1" : "0")
                + "\t" + (room.status == STATUS_PLAYING ? "PLAYING" : "WAITING")
                + "\t" + room.turn
                + "\t" + (room.owner == null ? "-" : room.owner);
    }

    private static void startGameLocked(Room room) {
        room.status = STATUS_PLAYING;
        room.board = new int[BOARD_SIZE][BOARD_SIZE];
        room.turn = RANDOM.nextInt(2);       // 先手随机决定
        room.ready[0] = true;
        room.ready[1] = true;

        broadcastRoom(room, "GAME_START\t" + room.turn);
        broadcastRoomUpdateLocked(room);
        broadcastRoomListLocked();

        String first = room.turn == 0 ? "黑方" : "白方";
        String firstName = room.seats[room.turn] == null ? "-" : room.seats[room.turn].nickname;
        log("房间 #" + room.id + " 开始对局，先手：" + first + " " + firstName);
        refreshServerView();
    }

    private static void finishGameLocked(Room room, int winnerSeat, List<int[]> winningLine) {
        room.status = STATUS_WAITING;
        room.ready[0] = false;
        room.ready[1] = false;
        room.turn = -1;

        StringBuilder message = new StringBuilder("GAME_OVER\t").append(winnerSeat);
        if (winnerSeat < 0) {
            message.append("\tDRAW");
        } else {
            message.append("\tFIVE");
            for (int[] cell : winningLine) {
                message.append('\t').append(cell[0]).append('\t').append(cell[1]);
            }
        }
        broadcastRoom(room, message.toString());

        // 服务端棋盘立即清空；客户端会保留本局终局画面直到双方再次开始。
        room.board = new int[BOARD_SIZE][BOARD_SIZE];
        broadcastRoomUpdateLocked(room);
        broadcastRoomListLocked();

        if (winnerSeat < 0) {
            log("房间 #" + room.id + " 对局结束：和棋");
        } else {
            String color = winnerSeat == 0 ? "黑方" : "白方";
            String name = room.seats[winnerSeat] == null ? "-" : room.seats[winnerSeat].nickname;
            log("房间 #" + room.id + " 对局结束：" + color + " " + name + " 获胜");
        }
        refreshServerView();
    }

    private static void broadcastRoom(Room room, String message) {
        if (room.seats[0] != null) {
            room.seats[0].send(message);
        }
        if (room.seats[1] != null) {
            room.seats[1].send(message);
        }
    }

    /**
     * 返回当前落子所在的连续同色棋子，长度达到 5 即获胜。
     */
    private static List<int[]> findWinningLine(int[][] board, int row, int col, int stone) {
        int[][] directions = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
        for (int[] direction : directions) {
            int dr = direction[0];
            int dc = direction[1];

            int back = 0;
            int r = row - dr;
            int c = col - dc;
            while (inside(r, c) && board[r][c] == stone) {
                back++;
                r -= dr;
                c -= dc;
            }

            int forward = 0;
            r = row + dr;
            c = col + dc;
            while (inside(r, c) && board[r][c] == stone) {
                forward++;
                r += dr;
                c += dc;
            }

            if (back + forward + 1 >= 5) {
                List<int[]> line = new ArrayList<int[]>();
                int startRow = row - back * dr;
                int startCol = col - back * dc;
                for (int i = 0; i < back + forward + 1; i++) {
                    line.add(new int[]{startRow + i * dr, startCol + i * dc});
                }
                return line;
            }
        }
        return null;
    }

    private static boolean inside(int row, int col) {
        return row >= 0 && row < BOARD_SIZE && col >= 0 && col < BOARD_SIZE;
    }

    private static boolean isBoardFull(int[][] board) {
        for (int[] row : board) {
            for (int cell : row) {
                if (cell == 0) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 从房间中移除一名玩家，并处理房间保留/销毁、对局中止以及房主转移。
     * 调用方必须持有 LOCK。
     */
    private static void leaveRoomLocked(ClientHandler client, boolean notifyClient) {
        Room room = client.room;
        if (room == null) {
            return;
        }

        int oldSeat = client.seat;
        boolean wasPlaying = room.status == STATUS_PLAYING;
        String oldNickname = client.nickname;
        room.seats[oldSeat] = null;
        room.ready[oldSeat] = false;
        client.room = null;
        client.seat = -1;

        if (notifyClient) {
            client.send("LEFT\t" + room.id);
        }

        room.status = STATUS_WAITING;
        room.ready[0] = false;
        room.ready[1] = false;
        room.turn = -1;
        room.board = new int[BOARD_SIZE][BOARD_SIZE];

        ClientHandler other = room.seats[0] != null ? room.seats[0] : room.seats[1];
        if (other == null) {
            ROOMS.remove(room.id);
            log("房间 #" + room.id + "（" + room.name + "）双方均已离开，房间已销毁");
        } else {
            room.owner = other.nickname;
            if (wasPlaying) {
                other.send("GAME_ABORTED\t对手已离开，本局结束");
            } else {
                other.send("NOTICE\t对手已离开房间");
            }
            broadcastRoomUpdateLocked(room);
            log("玩家 " + oldNickname + " 离开房间 #" + room.id + "，房间保留");
        }

        broadcastRoomListLocked();
        refreshServerView();
    }

    /* ---------- 数据模型 ---------- */

    private static class Room {
        final int id;
        final String name;
        String owner;
        final ClientHandler[] seats = new ClientHandler[2];
        final boolean[] ready = new boolean[2];
        int status = STATUS_WAITING;
        int turn = -1;
        int[][] board = new int[BOARD_SIZE][BOARD_SIZE];

        Room(int id, String name, ClientHandler creator) {
            this.id = id;
            this.name = name;
            this.owner = creator.nickname;
            this.seats[0] = creator;
        }

        int playerCount() {
            return (seats[0] == null ? 0 : 1) + (seats[1] == null ? 0 : 1);
        }
    }

    private static class ClientHandler implements Runnable {
        private final Socket socket;
        private final String remote;
        private final Object writeLock = new Object();
        private BufferedReader in;
        private BufferedWriter out;
        private volatile boolean closed = false;
        private boolean cleaned = false;

        private String nickname;
        private Room room;
        private int seat = -1;
        private String searchKeyword = "";

        ClientHandler(Socket socket) {
            this.socket = socket;
            this.remote = String.valueOf(socket.getRemoteSocketAddress());
        }

        public void run() {
            try {
                socket.setTcpNoDelay(true);
                in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));

                String line;
                while (!closed && (line = in.readLine()) != null) {
                    if (line.trim().isEmpty()) {
                        continue;
                    }
                    synchronized (LOCK) {
                        try {
                            handleCommand(line);
                        } catch (RuntimeException e) {
                            log("处理客户端 " + (nickname == null ? remote : nickname) + " 的消息异常："
                                    + e.getMessage());
                            send("ERROR\t服务器处理消息时出现异常，请重试");
                        }
                    }
                }
            } catch (IOException e) {
                if (!closed && running) {
                    log("客户端连接异常：" + (nickname == null ? remote : nickname) + " - " + e.getMessage());
                }
            } finally {
                cleanup();
            }
        }

        private void handleCommand(String line) {
            String[] parts = line.split("\t", -1);
            String command = parts[0];

            if ("LOGIN".equals(command)) {
                handleLogin(parts);
                return;
            }
            if ("PING".equals(command)) {
                send("PONG");
                return;
            }
            if ("DISCONNECT".equals(command)) {
                closeSocket();
                return;
            }
            if (nickname == null) {
                send("LOGIN_ERR\t请先登录");
                return;
            }

            if ("LIST".equals(command) || "SEARCH".equals(command)) {
                handleList(parts);
            } else if ("CREATE".equals(command)) {
                handleCreate(parts);
            } else if ("JOIN".equals(command)) {
                handleJoin(parts);
            } else if ("READY".equals(command)) {
                handleReady(parts);
            } else if ("MOVE".equals(command)) {
                handleMove(parts);
            } else if ("LEAVE".equals(command)) {
                handleLeave();
            } else {
                send("ERROR\t未知命令：" + command);
            }
        }

        private void handleLogin(String[] parts) {
            if (nickname != null) {
                send("ERROR\t你已登录，无需重复登录");
                return;
            }
            String nick = parts.length > 1 ? cleanText(parts[1], 16) : "";
            if (nick.isEmpty()) {
                send("LOGIN_ERR\t昵称不能为空");
                return;
            }
            if (CLIENTS.containsKey(nick)) {
                send("LOGIN_ERR\t该昵称已被使用，请更换昵称");
                return;
            }

            nickname = nick;
            CLIENTS.put(nick, this);
            send("LOGIN_OK\t" + nick);
            log("玩家上线：" + nick + "（" + remote + "）");
            sendRoomListLocked(this);
            refreshServerView();
        }

        private void handleList(String[] parts) {
            if (room != null) {
                send("ERROR\t请先退出当前房间");
                return;
            }
            searchKeyword = parts.length > 1 ? cleanText(parts[1], 40) : "";
            sendRoomListLocked(this);
        }

        private void handleCreate(String[] parts) {
            if (room != null) {
                send("ERROR\t你已经在房间中");
                return;
            }
            String roomName = parts.length > 1 ? cleanText(parts[1], 24) : "";
            if (roomName.isEmpty()) {
                send("ERROR\t房间名称不能为空");
                return;
            }
            for (Room existing : ROOMS.values()) {
                if (existing.name.equalsIgnoreCase(roomName)) {
                    send("ERROR\t同名房间已存在，请换一个名称");
                    return;
                }
            }

            Room newRoom = new Room(nextRoomId++, roomName, this);
            ROOMS.put(newRoom.id, newRoom);
            room = newRoom;
            seat = 0;

            send("JOIN_OK\t" + newRoom.id + "\t" + newRoom.name + "\t" + seat);
            broadcastRoomUpdateLocked(newRoom);
            broadcastRoomListLocked();
            log("玩家 " + nickname + " 创建房间 #" + newRoom.id + "：" + roomName);
            refreshServerView();
        }

        private void handleJoin(String[] parts) {
            if (room != null) {
                send("ERROR\t你已经在房间中");
                return;
            }
            if (parts.length < 2) {
                send("ERROR\t缺少房间号");
                return;
            }
            int roomId;
            try {
                roomId = Integer.parseInt(parts[1]);
            } catch (NumberFormatException e) {
                send("ERROR\t房间号格式不正确");
                return;
            }

            Room target = ROOMS.get(roomId);
            if (target == null) {
                send("ERROR\t房间不存在或已被销毁");
                sendRoomListLocked(this);
                return;
            }
            if (target.playerCount() >= 2) {
                send("ERROR\t房间已满");
                return;
            }
            if (target.status == STATUS_PLAYING) {
                send("ERROR\t房间正在对局中");
                return;
            }

            int newSeat = target.seats[0] == null ? 0 : 1;
            target.seats[newSeat] = this;
            target.ready[0] = false;
            target.ready[1] = false;
            if (target.owner == null) {
                target.owner = nickname;
            }
            room = target;
            seat = newSeat;

            send("JOIN_OK\t" + target.id + "\t" + target.name + "\t" + seat);
            broadcastRoomUpdateLocked(target);
            broadcastRoomListLocked();
            log("玩家 " + nickname + " 加入房间 #" + target.id + "（" + target.name + "）");
            refreshServerView();
        }

        private void handleReady(String[] parts) {
            if (room == null) {
                send("ERROR\t你当前不在房间中");
                return;
            }
            if (room.playerCount() < 2) {
                send("ERROR\t等待对手加入后再准备");
                return;
            }
            if (room.status == STATUS_PLAYING) {
                send("ERROR\t对局已经开始");
                return;
            }
            boolean ready = parts.length > 1 && ("1".equals(parts[1]) || "true".equalsIgnoreCase(parts[1]));
            room.ready[seat] = ready;
            log("玩家 " + nickname + " 在房间 #" + room.id + (ready ? " 已准备" : " 取消准备"));

            if (room.ready[0] && room.ready[1]) {
                startGameLocked(room);
            } else {
                broadcastRoomUpdateLocked(room);
            }
        }

        private void handleMove(String[] parts) {
            if (room == null || room.status != STATUS_PLAYING) {
                send("ERROR\t当前没有进行中的对局");
                return;
            }
            if (room.turn != seat) {
                send("ERROR\t还没有轮到你落子");
                return;
            }
            if (parts.length < 3) {
                send("ERROR\t落子坐标不完整");
                return;
            }
            int row;
            int col;
            try {
                row = Integer.parseInt(parts[1]);
                col = Integer.parseInt(parts[2]);
            } catch (NumberFormatException e) {
                send("ERROR\t落子坐标格式不正确");
                return;
            }
            if (!inside(row, col)) {
                send("ERROR\t落子位置超出棋盘范围");
                return;
            }
            if (room.board[row][col] != 0) {
                send("ERROR\t该位置已有棋子");
                return;
            }

            room.board[row][col] = seat + 1;
            broadcastRoom(room, "MOVE\t" + seat + "\t" + row + "\t" + col);

            List<int[]> winningLine = findWinningLine(room.board, row, col, seat + 1);
            if (winningLine != null) {
                finishGameLocked(room, seat, winningLine);
                return;
            }
            if (isBoardFull(room.board)) {
                finishGameLocked(room, -1, null);
                return;
            }

            room.turn = 1 - seat;
            broadcastRoomUpdateLocked(room);
        }

        private void handleLeave() {
            if (room == null) {
                send("ERROR\t你当前不在房间中");
                return;
            }
            leaveRoomLocked(this, true);
        }

        private void cleanup() {
            synchronized (this) {
                if (cleaned) {
                    return;
                }
                cleaned = true;
            }
            closeSocket();

            synchronized (LOCK) {
                if (room != null) {
                    leaveRoomLocked(this, false);
                }
                boolean removed = false;
                if (nickname != null) {
                    removed = CLIENTS.remove(nickname, this);
                }
                if (removed) {
                    log("玩家离线：" + nickname);
                    refreshServerView();
                }
            }
        }

        private void send(String message) {
            synchronized (writeLock) {
                if (closed || out == null) {
                    return;
                }
                try {
                    out.write(message);
                    out.newLine();
                    out.flush();
                } catch (IOException e) {
                    closeSocket();
                }
            }
        }

        private void closeSocket() {
            if (closed) {
                return;
            }
            closed = true;
            try {
                socket.close();
            } catch (IOException ignored) {
                // 忽略关闭异常
            }
        }
    }
}
