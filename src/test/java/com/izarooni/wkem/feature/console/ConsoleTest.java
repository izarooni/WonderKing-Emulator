package com.izarooni.wkem.feature.console;

import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.codec.AES;
import com.izarooni.wkem.service.Backbone;
import com.izarooni.wkem.util.Trunk;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.*;
import java.util.*;
import java.util.function.Predicate;

/**
 * Starts the real server and talks to it as a game client and as a bridge client. Run it in an empty directory with a
 * copy of value/, because it writes its own server.ini and storage/ there. "hold 60" keeps the server up for 60
 * seconds with two players online instead of running the checks.
 */
public class ConsoleTest {

    private static final int Port = 12001, BridgePort = 12901;
    private static int checks, failures;

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) failures++;
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
    }

    private static void check(String what, Object expected, Object actual) {
        check(what + (Objects.equals(expected, actual) ? "" : " - expected " + expected + " but got " + actual), Objects.equals(expected, actual));
    }

    public static class Packet {
        final int opcode;
        final byte[] body;

        Packet(int opcode, byte[] body) {
            this.opcode = opcode;
            this.body = body;
        }

        /** [00448EB0] */
        String chat() {
            int length = body[0] & 0xFF;
            if (body.length != 3 + length) throw new IllegalStateException("chat length");
            return new String(body, 3, length, StandardCharsets.ISO_8859_1);
        }

        int u16(int i) {
            return (body[i] & 0xFF) | (body[i + 1] & 0xFF) << 8;
        }

        int i32(int i) {
            return u16(i) | u16(i + 2) << 16;
        }
    }

    public static class GameClient implements Closeable {
        final Socket socket;
        final DataInputStream in;
        final String name;
        final int id;
        final List<Packet> received = new ArrayList<>();

        GameClient(int port, String account, String name, int id) throws Exception {
            this.name = name;
            this.id = id;
            socket = new Socket("127.0.0.1", port);
            socket.setSoTimeout(5000);
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            // [004C2B50] 76 bytes
            byte[] body = new byte[76];
            put(body, 0, account);
            put(body, 20, "secret");
            put(body, 54, name);
            send(25, body);
            await(p -> p.opcode == 25 && p.body.length > 200);
        }

        private static void put(byte[] body, int offset, String s) {
            byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
            System.arraycopy(b, 0, body, offset, b.length);
        }

        private static byte[] swap(byte[] b, int length) {
            byte[] r = b.clone();
            for (int i = 0; i < length; i++) r[i] = b[i ^ 3];
            return r;
        }

        static byte[] encrypt(byte[] body) throws Exception {
            byte[] key = {1, 2, 3, 4, 5, 6, 7, 8, 9, 1, 2, 3, 4, 5, 6, 7};
            int[] tail = {0xFE, 0xDC, 0xBA, 0x98, 0x76, 0x54, 0x32, 0x10, 0x0F, 0x1E, 0x2D, 0x3C, 0x4B, 0x5A, 0x69, 0x78};
            int end = body.length - body.length % 16;
            Cipher cipher = Cipher.getInstance("AES/ECB/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(swap(key, 16), "AES"));
            byte[] r = body.clone();
            byte[] blocks = swap(cipher.doFinal(swap(Arrays.copyOf(body, end), end)), end);
            System.arraycopy(blocks, 0, r, 0, end);
            for (int i = end; i < body.length; i++) r[i] ^= tail[i - end];
            return r;
        }

        void send(int opcode, byte[] body) throws Exception {
            byte[] encrypted = encrypt(body);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int length = body.length + 8;
            out.write(length);
            out.write(length >> 8);
            out.write(opcode);
            out.write(opcode >> 8);
            out.write(new byte[4]);
            out.write(encrypted);
            socket.getOutputStream().write(out.toByteArray());
        }

        /** the text is sent as it is, use say() for what a player would type */
        void chat(int id, String text) throws Exception {
            byte[] b = text.getBytes("windows-1252");
            byte[] body = new byte[3 + b.length];
            body[0] = (byte) b.length;
            body[1] = (byte) id;
            body[2] = (byte) (id >> 8);
            System.arraycopy(b, 0, body, 3, b.length);
            send(61, body);
        }

        void say(String message) throws Exception {
            chat(id, name + " : " + message);
        }

        Packet read() throws IOException {
            int length = in.readUnsignedByte() | in.readUnsignedByte() << 8;
            int opcode = in.readUnsignedByte() | in.readUnsignedByte() << 8;
            in.readInt();
            byte[] body = new byte[length - 8];
            in.readFully(body);
            Packet p = new Packet(opcode, body);
            received.add(p);
            return p;
        }

        Packet await(Predicate<Packet> p) throws IOException {
            while (true) {
                Packet packet = read();
                if (p.test(packet)) return packet;
            }
        }

        /** runs a command and returns its first reply line */
        String command(String message) throws Exception {
            say(message);
            Packet p = await(x -> x.opcode == 61);
            if (p.u16(1) != 7001) return "[" + p.u16(1) + "] " + p.chat();
            return p.chat();
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    static class BridgeClient implements Closeable {
        final Socket socket;
        final BufferedReader in;
        int nextID = 1;

        BridgeClient() throws IOException {
            socket = new Socket("127.0.0.1", BridgePort);
            socket.setSoTimeout(5000);
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        }

        String raw(String line) throws IOException {
            socket.getOutputStream().write((line + "\n").getBytes(StandardCharsets.UTF_8));
            return in.readLine();
        }

        Map<?, ?> call(String method, Object... params) throws Exception {
            Map<String, Object> p = new LinkedHashMap<>();
            for (int i = 0; i < params.length; i += 2) p.put((String) params[i], params[i + 1]);
            Map<String, Object> request = new LinkedHashMap<>();
            long id = nextID++;
            request.put("id", id);
            request.put("method", method);
            request.put("params", p);
            Map<?, ?> reply = (Map<?, ?>) Json.parse(raw(Json.write(request)));
            if (!Objects.equals(reply.get("id"), id)) throw new IllegalStateException("wrong id in " + reply);
            return reply;
        }

        Map<?, ?> result(String method, Object... params) throws Exception {
            Map<?, ?> reply = call(method, params);
            if (reply.containsKey("error")) throw new IllegalStateException(method + ": " + reply.get("error"));
            return (Map<?, ?>) reply.get("result");
        }

        String error(String method, Object... params) throws Exception {
            return (String) call(method, params).get("error");
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    private static int addPlayer(Connection con, int account, String name) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("insert into players (account_id, username, hair, eyes, gender) values (?, ?, 1, 25, 1)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, account);
            ps.setString(2, name);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static int addUser(Connection con, String name) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("insert into users values (default, ?, 'secret')", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        String ini = "[server]\nip = 127.0.0.1\nport = " + Port + "\nworlds = 1\nchannels = 2\nauto_register = true\n"
                + "[console]\ngame_masters = \nfirst_account_gm = true\nbridge = true\nbridge_port = " + BridgePort + "\n";
        if (Files.exists(Paths.get("server.ini")) || Files.exists(Paths.get("storage"))) {
            System.out.println("Refusing to replace the server.ini or storage/ of this directory");
            System.exit(2);
        }
        Files.write(Paths.get("server.ini"), ini.getBytes(StandardCharsets.UTF_8));

        testJson();
        testText();

        Backbone.main(new String[0]);
        int gm, plain;
        try (Connection con = Trunk.getConnection()) {
            int first = addUser(con, "first"), second = addUser(con, "second");
            gm = addPlayer(con, first, "Boss");
            plain = addPlayer(con, second, "Guest");
        }

        GameClient boss = new GameClient(Port + 1, "first", "Boss", gm);
        GameClient guest = new GameClient(Port + 1, "second", "Guest", plain);
        if (args.length > 0 && args[0].equals("hold")) {
            System.out.println("HOLDING");
            System.out.flush();
            boss.socket.setSoTimeout(0);
            guest.socket.setSoTimeout(0);
            drain(boss);
            drain(guest);
            Thread.sleep(Long.parseLong(args[1]) * 1000);
            System.exit(0);
        }
        testChat(boss, guest);
        testCommands(boss, guest);
        testDevCommands(boss, guest);
        testBridge(boss, guest);
        testDuplicateSaves(boss);
        System.out.println(checks + " checks, " + failures + " failures");
        System.exit(failures == 0 ? 0 : 1);
    }

    private static void drain(GameClient client) {
        Thread t = new Thread(() -> {
            try {
                while (true) {
                    Packet p = client.read();
                    if (p.opcode != 27) System.out.println(client.name + " received " + p.opcode + " " + new EndianReader(p.body));
                }
            } catch (IOException e) {
                System.out.println(client.name + " " + e);
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private static void testJson() throws Exception {
        String text = "{\"id\":1,\"a\":[true,null,-2.5,\"q\\\"\\\\\\n\\u00e9\"],\"o\":{}}";
        check("json round trip", text, Json.write(Json.parse(text)));
        for (String bad : new String[]{"", "{", "{\"a\":}", "[1,]", "GET / HTTP/1.1", "{} x", "\"\\x\"", "01", "nul", "\"abc"}) {
            boolean thrown = false;
            try {
                Json.parse(bad);
            } catch (Json.ParseException e) {
                thrown = true;
            }
            check("json rejects " + bad, thrown);
        }
        boolean thrown = false;
        try {
            Json.parse("[".repeat(100000));
        } catch (Json.ParseException e) {
            thrown = true;
        }
        check("json depth limit", thrown);
    }

    private static void testText() throws Exception {
        AES.expandKey();
        byte[] plain = "0123456789abcdefghij".getBytes(StandardCharsets.US_ASCII);
        byte[] b = GameClient.encrypt(plain);
        AES.decrypt(b);
        check("test client's encryption matches the server", Arrays.equals(plain, b));

        check("message with a separator inside", "a : b", Console.getMessage("Boss", "Boss : a : b"));
        List<String> lines = Console.splitLines(String.join(" ", Collections.nCopies(100, "word")) + "\n\nend\1\n\uD83D\uDE00");
        check("long lines are split", lines.stream().allMatch(l -> l.length() <= Console.MaxLineLength));
        check("control characters and unmappable text are replaced", Arrays.asList("end", "?"), lines.subList(lines.size() - 2, lines.size()));
        check("line count is limited", Console.MaxLines, Console.splitLines("x\n".repeat(100)).size());
        check("password hidden", "Login user('a') password('***')", LogBuffer.redact("Login user('a') password('b')"));
        check("password with quotes hidden", "Login user('a') password('***')", LogBuffer.redact("Login user('a') password('b'c')"));
        check("password packet hidden", !LogBuffer.redact("x: 0B 00" + " 41".repeat(56)).contains("41"));
        check("other packets shown", LogBuffer.redact("5C 00 0B 00 41").contains("41"));
    }

    private static void testChat(GameClient boss, GameClient guest) throws Exception {
        guest.say("hello : world");
        Packet p = boss.await(x -> x.opcode == 61);
        check("chat is broadcast with the separator", "Guest : hello : world", p.chat());
        check("chat has the sender's id", guest.id, p.u16(1));
        guest.await(x -> x.opcode == 61);

        guest.chat(boss.id, "Boss : I am the boss");
        p = boss.await(x -> x.opcode == 61);
        check("another player's name can't be used", "Guest : Boss : I am the boss", p.chat());
        check("another player's id can't be used", guest.id, p.u16(1));
        guest.await(x -> x.opcode == 61);

        guest.chat(guest.id, "Guest waves\1");
        check("actions are passed on unchanged", "Guest waves\1", boss.await(x -> x.opcode == 61).chat());
        guest.await(x -> x.opcode == 61);

        String text = "x".repeat(200);
        guest.say(text);
        check("text over 127 bytes", "Guest : " + text, boss.await(x -> x.opcode == 61).chat());
        guest.await(x -> x.opcode == 61);

        check("commands need a game master", "Commands are for game masters only", guest.command("/help"));
        boss.say("marker");
        check("commands are not broadcast", "Boss : marker", boss.await(x -> x.opcode == 61).chat());
        guest.await(x -> x.opcode == 61);
    }

    private static void testCommands(GameClient boss, GameClient guest) throws Exception {
        check("first account is a game master", boss.command("/help").startsWith("Commands: "));
        boss.await(x -> x.opcode == 61 && x.chat().startsWith("Use /help "));
        check("/m hello", "No map is called 'hello'", boss.command("/m hello"));
        check("/m without a map", "Syntax: /m <id or name>", boss.command("/m"));
        check("unknown map", "No map has the id 99999", boss.command("/map 99999"));
        check("Item Mall", "Use /itemmall", boss.command("/map 999"));
        check("negative map", "No map has the id -1", boss.command("/m -1"));
        check("number out of range", "Syntax: /map <id or name>", boss.command("/map 99999999999"));
        check("unknown command", "Unknown command 'nothing', see /help", boss.command("/nothing"));
        check("empty command", "Unknown command '', see /help", boss.command("/"));
        check("command with a separator inside", "No map is called 'a : b'", boss.command("/m a : b"));
        check("command name ignores case", "/map <id or name>", boss.command("/HELP map"));

        Player player = AdminBridge.findPlayer("boss");
        for (String s : new String[]{"0", "-5", "abc", "99999999999"}) {
            boss.command("/item 70 " + s);
            check("no items for quantity " + s, 0, PlayerGains.countItem(player, (short) 70));
        }
        check("/item", boss.command("/item 70 3").startsWith("Received 3 x "));
        check("item given", 3, PlayerGains.countItem(player, (short) 70));
        check("unknown item", "No item has the id 32000", boss.command("/item 32000"));
        check("item id that would wrap a short", "Must be from 1 to 32767", boss.command("/item 65606"));
        check("item by ambiguous name", boss.command("/item sword").startsWith("Which one? "));
        boss.await(x -> x.opcode == 61); // second line
        check("/zed", "you have 500", boss.command("/zed 500"));
        check("/zed can't go below 0", "not possible", boss.command("/zed -501"));
        check("/exp", boss.command("/exp 100").startsWith("Level "));

        boss.say("/level 12");
        Packet p;
        check("stats packet is 120 bytes", 120, boss.await(x -> x.opcode == 59).body.length);
        check("/level", "Level 12", boss.await(x -> x.opcode == 61).chat());
        check("/level out of range", boss.command("/level 151").equals("Level must be 1 to 150"));
        check("/job", boss.command("/job 2").startsWith("Your job is 2"));

        boss.command("/hp 5");
        check("/hp", 5, player.getHp());
        boss.say("/heal");
        p = boss.await(x -> x.opcode == 58);
        check("hp packet [00448BA0]", "6 " + player.getMaxHp() + " " + player.getMaxMp() + " 1000", p.body.length + " " + p.u16(0) + " " + p.u16(2) + " " + p.u16(4));
        boss.await(x -> x.opcode == 61);

        boss.say("/map 1");
        p = boss.await(x -> x.opcode == 60);
        check("map transfer", 1, p.u16(2));
        check("/map", boss.await(x -> x.opcode == 61).chat().startsWith("You are in "));
        check("player is in the map", 1, player.getMap().getId());
        check("/players lists both", "Boss Guest", boss.command("/players").split(" ")[0] + " " + boss.await(x -> x.opcode == 61).chat().split(" ")[0]);
        check("/warp", boss.command("/warp guest").startsWith("You are with Guest"));
        check("same map after /warp", 301, player.getMap().getId());
        check("/warp to nobody", "player 'nobody' is not online", boss.command("/warp nobody"));

        int before = player.getMap().getNpcs().size();
        boss.say("/spawn 1 2");
        p = boss.await(x -> x.opcode == 42);
        check("npc packet [004478D0]", "69 1", p.body.length + " " + p.u16(5));
        check("npc object id is below 500", p.u16(3) < 500);
        check("/spawn", boss.await(x -> x.opcode == 61).chat().startsWith("Spawned 2 x "));
        check("npcs added", before + 2, player.getMap().getNpcs().size());
        check("unknown npc", "No npc has the id 9999", boss.command("/spawn 9999"));
        check("too many npcs", "Must be from 1 to 20", boss.command("/spawn 1 100000"));
        boss.command("/whereami");
        check("/reloadmap", boss.command("/m 301") != null);
        for (int i = 0; i < 100; i++) {
            Packet x = boss.received.get(boss.received.size() - 1);
            if (x.opcode == 61 && x.chat().startsWith("You are in")) break;
            boss.read();
        }
        boss.say("/reloadmap");
        check("/reloadmap keeps players", boss.await(x -> x.opcode == 61 && x.chat().startsWith("Reloaded")) != null
                && player.getMap().getPlayers().size() == 2);
        boss.say("/test");
        p = boss.await(x -> x.opcode == 320);
        check("/test", "4 0 1 " + boss.id, p.body.length + " " + p.body[0] + " " + p.body[1] + " " + p.u16(2));
        boss.await(x -> x.opcode == 61);
        check("/save", "Saved", boss.command("/save"));
        try (Connection con = Trunk.getConnection(); PreparedStatement ps = con.prepareStatement("select level, money from players where id = ?")) {
            ps.setInt(1, boss.id);
            ResultSet rs = ps.executeQuery();
            rs.next();
            check("saved to the database", "12 500", rs.getInt(1) + " " + rs.getInt(2));
        }

        check("/gm on", "The account of Guest is a game master (set with /gm)", boss.command("/gm Guest on"));
        check("new game master", guest.command("/zed 1").startsWith("you have"));
        check("/gm default", "The account of Guest is not a game master", boss.command("/gm Guest default"));
        check("no longer a game master", "Commands are for game masters only", guest.command("/zed 1"));
        check("/gm unknown", "No character is called 'x'", boss.command("/gm x on"));
        check("/gm bad state", "Must be on, off or default", boss.command("/gm Guest maybe"));
    }

    private static void devCommand(GameClient client, int type, int value) throws Exception {
        client.send(94, new byte[]{(byte) type, (byte) value, (byte) (value >> 8), (byte) (value >> 16), (byte) (value >> 24)});
    }

    private static void testDevCommands(GameClient boss, GameClient guest) throws Exception {
        devCommand(boss, 1, 5);
        check("/money", "you have 505", boss.await(x -> x.opcode == 61).chat());
        devCommand(boss, 2, 13);
        check("/level through the client's own command", "Level 13", boss.await(x -> x.opcode == 61).chat());
        devCommand(boss, 11, 1); // must not answer
        devCommand(boss, 4, -1);
        check("/gomap", "No map has the id -1", boss.await(x -> x.opcode == 61).chat());
        devCommand(guest, 1, 5);
        check("dev commands need a game master", "Commands are for game masters only", guest.await(x -> x.opcode == 61).chat());
    }

    private static void testBridge(GameClient boss, GameClient guest) throws Exception {
        for (InetAddress a : InetAddress.getAllByName(InetAddress.getLocalHost().getHostName())) {
            if (a.isLoopbackAddress()) continue;
            boolean refused = false;
            try (Socket s = new Socket()) {
                s.connect(new java.net.InetSocketAddress(a, BridgePort), 1000);
            } catch (ConnectException | java.net.SocketTimeoutException | java.net.NoRouteToHostException e) {
                refused = true;
            }
            check("bridge not reachable through another address", refused);
            break;
        }
        try (BridgeClient bridge = new BridgeClient()) {
            check("ping", true, bridge.result("ping").get("pong"));
            check("list_players", 2, ((List<?>) bridge.result("list_players").get("players")).size());
            Map<?, ?> player = bridge.result("get_player", "player", "BOSS");
            check("get_player by name", "Boss 13 505", player.get("name") + " " + player.get("level") + " " + player.get("zed"));
            check("get_player says why", "first account", ((Map<?, ?>) player.get("account")).get("game_master"));
            check("get_player by id", "Guest", bridge.result("get_player", "player", guest.id).get("name"));
            check("get_player storage", !((Map<?, ?>) player.get("storage")).isEmpty());
            check("get_player offline", "player 'x' is not online", bridge.error("get_player", "player", "x"));
            check("get_player without a player", "player must be a name or an id", bridge.error("get_player"));
            check("list_commands", Commands.getCommands().size(), ((List<?>) bridge.result("list_commands").get("commands")).size());
            check("run_command", "you have 6", bridge.result("run_command", "player", "Guest", "command", "zed 5").get("output"));
            check("run_command with a slash", "you have 7", bridge.result("run_command", "player", "Guest", "command", "/zed 1").get("output"));
            check("run_command failure", "Unknown command 'x', see /help", bridge.error("run_command", "player", "Guest", "command", "x"));
            check("run_command empty", "Unknown command '', see /help", bridge.error("run_command", "player", "Guest", "command", " "));
            check("unknown method", "unknown method 'x'", bridge.error("x"));

            check("send_packet", 3L, bridge.result("send_packet", "player", "Guest", "opcode", 480, "hex", "01 ff0A").get("sent"));
            Packet p = guest.await(x -> x.opcode == 480);
            check("packet arrives", "01 FF 0A", new EndianReader(p.body).toString());
            check("send_packet bad hex", "hex must be pairs of hexadecimal digits", bridge.error("send_packet", "player", "Guest", "opcode", 1, "hex", "0g"));
            check("send_packet bad opcode", "opcode must be from 0 to 65535", bridge.error("send_packet", "player", "Guest", "opcode", -1, "hex", ""));
            check("send_packet too long", "body is longer than 32759 bytes", bridge.error("send_packet", "player", "Guest", "opcode", 1, "hex", "00".repeat(32760)));
            check("send_packet longest", 32759L, bridge.result("send_packet", "player", "Guest", "opcode", 481, "hex", "00".repeat(32759)).get("sent"));
            check("longest packet arrives", 32759, guest.await(x -> x.opcode == 481).body.length);

            Object since = bridge.result("get_log").get("next");
            guest.send(400, new byte[]{1, 2, 3});
            guest.send(700, new byte[]{4});
            guest.send(40000, new byte[]{5});
            guest.say("sync");
            guest.await(x -> x.opcode == 61);
            String log = String.valueOf(bridge.result("get_log", "since", since).get("lines"));
            check("unhandled packet in the log", log.contains("No handler for packet '400'") && log.contains("01 02 03"));
            check("opcodes outside the table in the log", log.contains("No handler for packet '700'") && log.contains("No handler for packet '-25536'"));
            Object next = bridge.result("get_log", "since", since).get("next");
            check("nothing new in the log", 0, ((List<?>) bridge.result("get_log", "since", next).get("lines")).size());
            Map<?, ?> page = bridge.result("get_log", "since", 0, "limit", 2);
            check("log pages", "2 true", ((List<?>) page.get("lines")).size() + " " + page.get("more"));
        }
        try (BridgeClient bridge = new BridgeClient()) {
            String reply = bridge.raw("POST / HTTP/1.1\r\n\r\n{\"id\":1,\"method\":\"run_command\",\"params\":{\"player\":\"Guest\",\"command\":\"zed 1000\"}}");
            check("a browser gets an error", reply.contains("\"error\":\"invalid request"));
            String end;
            try {
                end = bridge.in.readLine();
            } catch (IOException e) {
                end = null;
            }
            check("and is disconnected", null, end);
            check("without running its body", 7, AdminBridge.findPlayer("Guest").getZed());
        }
        List<BridgeClient> many = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            BridgeClient c = new BridgeClient();
            c.result("ping");
            many.add(c);
        }
        try (BridgeClient ninth = new BridgeClient()) {
            String reply;
            try {
                reply = ninth.raw("{\"id\":1,\"method\":\"ping\"}");
            } catch (IOException e) {
                reply = null;
            }
            check("ninth connection is refused", null, reply);
        }
        for (BridgeClient c : many) c.close();
        Thread.sleep(300);
        try (BridgeClient bridge = new BridgeClient()) {
            check("connections are released", true, bridge.result("ping").get("pong"));
            guest.close();
            Thread.sleep(500);
            check("player who left is not listed", 1, ((List<?>) bridge.result("list_players").get("players")).size());
        }
    }

    private static void testDuplicateSaves(GameClient boss) throws Exception {
        Player player = AdminBridge.findPlayer("Boss");
        int items = 0;
        for (StorageType t : StorageType.values()) items += player.getStorage().get(t).getItems().size();
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            Thread t = new Thread(() -> {
                try (Connection con = Trunk.getConnection()) {
                    con.setAutoCommit(false);
                    for (int j = 0; j < 20; j++) player.getUser().save(con);
                } catch (SQLException e) {
                    System.out.println("save failed " + e);
                }
            });
            t.start();
            threads.add(t);
        }
        for (Thread t : threads) t.join();
        try (Connection con = Trunk.getConnection(); PreparedStatement ps = con.prepareStatement("select count(*) from storage where player_id = ?")) {
            ps.setInt(1, boss.id);
            ResultSet rs = ps.executeQuery();
            rs.next();
            check("simultaneous saves don't duplicate items", items, rs.getInt(1));
        }
    }
}
