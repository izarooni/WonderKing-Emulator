package com.izarooni.wkem.feature.console;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.io.Config;
import com.izarooni.wkem.io.NpcFactory;
import com.izarooni.wkem.io.meta.TemplateNpc;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.DynamicStats;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.server.Server;
import com.izarooni.wkem.server.world.Channel;
import com.izarooni.wkem.service.Backbone;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.Semaphore;

/**
 * Lets a tool on this computer look at the server and run commands. One JSON object per line:
 * {"id":1,"method":"ping","params":{}} is answered with {"id":1,"result":...} or {"id":1,"error":"text"}.
 * <p>
 * Whoever can connect has full control, so it only ever listens on the loopback address and is off by default.
 */
public class AdminBridge {

    private static final Logger LOGGER = LoggerFactory.getLogger(AdminBridge.class);
    private static final int MaxConnections = 8;
    private static final int MaxLineLength = 256 * 1024;
    private static final int MaxPacketBody = 0x7FFF - 8; // LoginEncoder's limit less the header
    private static final int DefaultLogLimit = 200;

    private static AdminBridge instance;

    private final LogBuffer log = LogBuffer.install();
    private final ServerSocket socket;
    private final Semaphore connections = new Semaphore(MaxConnections);

    /**
     * Starts the bridge if server.ini enables it. A failure doesn't stop the server.
     */
    public static synchronized void start() {
        if (!Config.Console.BridgeEnabled || instance != null) return;
        try {
            instance = new AdminBridge(Config.Console.BridgePort);
            LOGGER.info("Admin bridge bound to {}", instance.socket.getLocalSocketAddress());
        } catch (IOException e) {
            LOGGER.error("Failed to start the admin bridge on port {}", Config.Console.BridgePort, e);
        }
    }

    AdminBridge(int port) throws IOException {
        socket = new ServerSocket();
        socket.bind(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), port));
        startThread(this::accept, "bridge");
    }

    int getPort() {
        return socket.getLocalPort();
    }

    private static void startThread(Runnable runnable, String name) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        thread.start();
    }

    private void accept() {
        while (!socket.isClosed()) {
            try {
                Socket client = socket.accept();
                if (!connections.tryAcquire()) {
                    client.close();
                    continue;
                }
                startThread(() -> {
                    try (client) {
                        serve(client);
                    } catch (IOException e) {
                        LOGGER.debug("bridge connection ended", e);
                    } finally {
                        connections.release();
                    }
                }, "bridge-" + client.getPort());
            } catch (IOException e) {
                LOGGER.warn("bridge can't accept a connection", e);
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException ie) {
                    return;
                }
            }
        }
    }

    private void serve(Socket client) throws IOException {
        client.setTcpNoDelay(true);
        OutputStream out = client.getOutputStream();
        BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
        for (String line = readLine(in); line != null; line = readLine(in)) {
            if (line.trim().isEmpty()) continue;
            Map<String, Object> reply = new LinkedHashMap<>();
            boolean valid = false;
            try {
                Object request = Json.parse(line);
                if (!(request instanceof Map)) throw new Json.ParseException("not an object");
                valid = true;
                reply.put("id", ((Map<?, ?>) request).get("id"));
                reply.put("result", handle((Map<?, ?>) request));
            } catch (Json.ParseException e) {
                reply.put("id", null);
                reply.put("error", "invalid request: " + e.getMessage());
            } catch (CommandException e) {
                reply.put("error", e.getMessage());
            } catch (Exception e) {
                LOGGER.error("bridge request failed", e);
                reply.put("error", e.toString());
            }
            out.write((Json.write(reply) + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            // a web page can make a browser send text here. Its request starts with HTTP headers, so never look
            // at what follows a line that isn't JSON
            if (!valid) return;
        }
    }

    private static String readLine(BufferedReader in) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int c = in.read(); c != -1; c = in.read()) {
            if (c == '\n') return sb.toString();
            if (sb.length() >= MaxLineLength) throw new IOException("line too long");
            sb.append((char) c);
        }
        return null;
    }

    private Object handle(Map<?, ?> request) throws CommandException, SQLException {
        Object p = request.get("params");
        if (p != null && !(p instanceof Map)) throw new CommandException("params must be an object");
        Map<?, ?> params = p == null ? Collections.emptyMap() : (Map<?, ?>) p;
        String method = String.valueOf(request.get("method"));
        switch (method) {
            case "ping":
                return object("pong", true, "time", System.currentTimeMillis(), "players", getPlayers().size());
            case "list_players": {
                List<Object> list = new ArrayList<>();
                for (Player player : getPlayers()) list.add(describe(player));
                return object("players", list);
            }
            case "get_player":
                return describeFully(findPlayer(params));
            case "list_commands": {
                List<Object> list = new ArrayList<>();
                for (Commands.Command c : Commands.getCommands().values()) {
                    list.add(object("name", c.name, "usage", Console.getSyntax(c)));
                }
                return object("commands", list);
            }
            case "run_command": {
                String command = getString(params, "command");
                Player player = findPlayer(params);
                LOGGER.info("bridge runs '{}' as {}", command, player);
                return object("output", Console.run(player, command));
            }
            case "get_log":
                return log.get(params.get("since") == null ? null : getLong(params, "since", 0, Long.MAX_VALUE),
                        params.get("limit") == null ? DefaultLogLimit : (int) getLong(params, "limit", 1, 2000));
            case "send_packet":
                return sendPacket(params);
            default:
                throw new CommandException("unknown method '" + method + "'");
        }
    }

    private static Object sendPacket(Map<?, ?> params) throws CommandException {
        int opcode = (int) getLong(params, "opcode", 0, 0xFFFF);
        byte[] body = parseHex(getString(params, "hex"));
        if (body.length > MaxPacketBody) throw new CommandException("body is longer than " + MaxPacketBody + " bytes");
        Player player = findPlayer(params);
        EndianWriter w = new EndianWriter(2 + body.length);
        w.writeShort(opcode);
        w.write(body);
        player.getUser().sendPacket(w);
        LOGGER.info("bridge sent opcode {} with {} bytes to {}", opcode, body.length, player);
        return object("sent", body.length);
    }

    static byte[] parseHex(String hex) throws CommandException {
        hex = hex.replaceAll("\\s", "");
        if (hex.length() % 2 != 0 || !hex.matches("[0-9a-fA-F]*")) {
            throw new CommandException("hex must be pairs of hexadecimal digits");
        }
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return b;
    }

    private static String getString(Map<?, ?> params, String key) throws CommandException {
        Object value = params.get(key);
        if (!(value instanceof String)) throw new CommandException(key + " must be a string");
        return (String) value;
    }

    private static long getLong(Map<?, ?> params, String key, long min, long max) throws CommandException {
        Object value = params.get(key);
        if (!(value instanceof Long)) throw new CommandException(key + " must be an integer");
        long n = (Long) value;
        if (n < min || n > max) throw new CommandException(key + " must be from " + min + " to " + max);
        return n;
    }

    /**
     * A channel can still list a player who left it, so only connected ones count, once
     */
    static Collection<Player> getPlayers() {
        Map<Integer, Player> players = new TreeMap<>();
        for (Server server : Backbone.getServers()) {
            for (Channel channel : server.getChannels()) {
                for (Player player : channel.getPlayers().values()) {
                    User user = player.getUser();
                    if (user != null && user.getSession() != null && user.getChannel() != null) {
                        players.put(player.getId(), player);
                    }
                }
            }
        }
        return players.values();
    }

    /**
     * @param key name or id
     */
    static Player findPlayer(String key) throws CommandException {
        Collection<Player> players = getPlayers();
        for (Player player : players) {
            if (player.getUsername().equalsIgnoreCase(key)) return player;
        }
        for (Player player : players) {
            if (String.valueOf(player.getId()).equals(key)) return player;
        }
        throw new CommandException("player '" + key + "' is not online");
    }

    private static Player findPlayer(Map<?, ?> params) throws CommandException {
        Object key = params.get("player");
        if (!(key instanceof String) && !(key instanceof Long)) {
            throw new CommandException("player must be a name or an id");
        }
        return findPlayer(key.toString());
    }

    private static Map<String, Object> object(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put((String) pairs[i], pairs[i + 1]);
        return map;
    }

    private static Map<String, Object> describe(Player player) {
        com.izarooni.wkem.server.world.Map map = player.getMap();
        Channel channel = player.getUser().getChannel();
        return object("id", player.getId(), "name", player.getUsername(),
                "level", player.getLevel(), "job", player.getJob(),
                "server", channel == null ? null : channel.getServerId(),
                "channel", channel == null ? null : channel.getId() + 1,
                "map", player.getMapId(), "map_name", map == null ? null : map.getTemplate().name,
                "x", player.getLocation().getX(), "y", player.getLocation().getY());
    }

    private static Map<String, Object> describeFully(Player player) throws SQLException {
        Map<String, Object> o = describe(player);
        User user = player.getUser();
        DynamicStats stats = player.getDynamicStats();
        o.put("account", object("id", user.getId(), "name", user.getUsername(),
                "game_master", GameMasters.getReason(user.getId())));
        o.put("hp", player.getHp());
        o.put("max_hp", player.getMaxHp());
        o.put("mp", player.getMp());
        o.put("max_mp", player.getMaxMp());
        o.put("exp", player.getExp());
        o.put("zed", player.getZed());
        o.put("stats", object("str", player.getStr(), "dex", player.getDex(), "int", player.getInt(),
                "vitality", player.getVitality(), "luk", player.getLuk(), "wisdom", player.getWisdom(),
                "min_attack", stats.getMinWeaponAttack(), "max_attack", stats.getMaxWeaponAttack(),
                "magic_attack", stats.getMagicAttack(), "defense", stats.getPDD(), "hit_rate", stats.getHitRate()));

        Map<String, Object> storage = new LinkedHashMap<>();
        for (StorageType type : StorageType.values()) {
            List<Object> items = describe(player.getStorage().get(type));
            if (!items.isEmpty()) storage.put(type.name(), items);
        }
        o.put("storage", storage);

        List<Object> npcs = new ArrayList<>();
        com.izarooni.wkem.server.world.Map map = player.getMap();
        if (map != null && map.getNpcs() != null) {
            for (Npc npc : map.getNpcs().values()) {
                TemplateNpc template = NpcFactory.getNpc(npc.getTemplate().id);
                npcs.add(object("object_id", npc.getObjectID(), "id", npc.getTemplate().id,
                        "name", template == null ? null : GeneralCommands.clean(template.name), "hp", npc.getHp(),
                        "x", npc.getLocation().getX(), "y", npc.getLocation().getY()));
            }
        }
        o.put("map_npcs", npcs);
        return o;
    }

    private static List<Object> describe(Storage storage) {
        // the player's own thread may be moving items while this reads them
        for (int attempt = 0; attempt < 5; attempt++) {
            try {
                List<Object> list = new ArrayList<>();
                for (Item item : storage.getItems()) {
                    list.add(object("slot", item.getInventorySlot(), "id", item.getId(),
                            "name", GeneralCommands.clean(item.getTemplate().name), "quantity", item.getQuantity()));
                }
                return list;
            } catch (ConcurrentModificationException e) {
                Thread.yield();
            }
        }
        return Collections.singletonList("busy, try again");
    }
}
