package com.izarooni.wkem.feature.console;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Plays through every feature of a server that is already running, using only sockets. It creates accounts and
 * characters, so the server needs an empty storage/ of its own.
 * <pre>
 * SmokeTest &lt;login port&gt; &lt;bridge port&gt; play       first start with an empty storage/
 * SmokeTest &lt;login port&gt; &lt;bridge port&gt; again      after a restart: is everything still there
 * SmokeTest &lt;login port&gt; &lt;bridge port&gt; hold       changes something and stays online until the server stops
 * SmokeTest &lt;login port&gt; &lt;bridge port&gt; old &lt;account&gt; &lt;password&gt; &lt;character&gt;      a character of an older version
 * </pre>
 */
public class SmokeTest {

    private static final int Club = 70, HpPotion = 380, MpPotion = 381, Scarecrow = 20;

    private static int port, bridgePort, checks, failures;

    private static boolean check(String what, boolean ok) {
        checks++;
        if (!ok) failures++;
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        return ok;
    }

    private static boolean equal(String what, Object expected, Object actual) {
        boolean ok = String.valueOf(expected).equals(String.valueOf(actual));
        return check(ok ? what : what + " - expected " + expected + " but got " + actual, ok);
    }

    private static Body body() {
        return new Body();
    }

    /** builds the body of a request */
    private static class Body {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Body b(int v) {
            out.write(v);
            return this;
        }

        Body s(int v) {
            return b(v).b(v >> 8);
        }

        Body i(int v) {
            return s(v).s(v >> 16);
        }

        Body text(String s, int length) {
            byte[] b = Arrays.copyOf(s.getBytes(StandardCharsets.ISO_8859_1), length);
            out.write(b, 0, length);
            return this;
        }
    }

    private static class Packet {
        final int op;
        final ByteBuffer body;

        Packet(int op, byte[] body) {
            this.op = op;
            this.body = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
        }

        int size() {
            return body.capacity();
        }

        int u8(int i) {
            return body.get(i) & 0xFF;
        }

        int u16(int i) {
            return body.getShort(i) & 0xFFFF;
        }

        int i32(int i) {
            return body.getInt(i);
        }

        String text(int i, int length) {
            return new String(body.array(), i, length, StandardCharsets.ISO_8859_1).split("\0", 2)[0];
        }

        @Override
        public String toString() {
            return op + "[" + size() + "]";
        }
    }

    private static class Client implements Closeable {
        final Socket socket;
        final DataInputStream in;
        final boolean login;
        final ArrayDeque<Packet> queue = new ArrayDeque<>();
        String name;
        int id;
        Packet info;

        Client(int port, boolean login) throws IOException {
            this.login = login;
            socket = new Socket("127.0.0.1", port);
            socket.setTcpNoDelay(true);
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        }

        void send(int op, Body body) throws Exception {
            byte[] b = body.out.toByteArray();
            if (login) {
                for (int i = 0; i < b.length; i++) b[i] ^= i ^ (3 * (254 - i)); // LoginDecoder
            } else {
                b = ConsoleTest.GameClient.encrypt(b);
            }
            Body packet = body().s(b.length + 8).s(op).i(0);
            packet.out.write(b, 0, b.length);
            socket.getOutputStream().write(packet.out.toByteArray());
        }

        private Packet read(int timeout) throws IOException {
            socket.setSoTimeout(Math.max(1, timeout));
            in.mark(1);
            int first;
            try {
                first = in.read();
            } catch (SocketTimeoutException e) {
                return null;
            }
            if (first < 0) throw new IOException("the server closed the connection");
            socket.setSoTimeout(5000);
            int length = first | in.readUnsignedByte() << 8;
            int op = in.readUnsignedByte() | in.readUnsignedByte() << 8;
            in.readInt();
            byte[] b = new byte[length - 8];
            in.readFully(b);
            return new Packet(op, b);
        }

        /** next packet with the opcode; the ones before it are kept */
        Packet await(int op) throws IOException {
            return await(op, 3000);
        }

        Packet await(int op, int timeout) throws IOException {
            for (Packet p : queue) {
                if (p.op == op) {
                    queue.remove(p);
                    return p;
                }
            }
            long end = System.currentTimeMillis() + timeout;
            while (System.currentTimeMillis() < end) {
                Packet p = read((int) (end - System.currentTimeMillis()));
                if (p == null) break;
                if (p.op == op) return p;
                queue.add(p);
            }
            return null;
        }

        /** forget everything received so far */
        void clear() throws IOException {
            queue.clear();
            while (read(60) != null) ;
        }

        /** sends a request and waits for the reply with an opcode and size */
        Packet request(String what, int op, Body body, int replyOp, int... sizes) throws Exception {
            clear();
            send(op, body);
            Packet p = await(replyOp);
            if (!check(what + ": reply " + replyOp, p != null)) return new Packet(replyOp, new byte[256]);
            check(what + ": size " + p.size(), Arrays.stream(sizes).anyMatch(s -> s == p.size()));
            return p.size() < 64 ? new Packet(p.op, Arrays.copyOf(p.body.array(), Math.max(p.size(), 64))) : p;
        }

        String command(String text) throws Exception {
            clear();
            String message = name + " : " + text;
            send(61, body().b(message.length()).s(id).text(message, message.length()));
            Packet p = await(61);
            return p == null ? "(no answer)" : p.text(3, p.u8(0));
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    private static class Bridge implements Closeable {
        final Socket socket = new Socket("127.0.0.1", bridgePort);
        final BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

        Bridge() throws IOException {
            socket.setSoTimeout(5000);
        }

        Map<?, ?> player(String name) throws Exception {
            Map<String, Object> params = new LinkedHashMap<>(), request = new LinkedHashMap<>();
            params.put("player", name);
            request.put("id", 1);
            request.put("method", "get_player");
            request.put("params", params);
            socket.getOutputStream().write((Json.write(request) + "\n").getBytes(StandardCharsets.UTF_8));
            Map<?, ?> reply = (Map<?, ?>) Json.parse(in.readLine());
            Object result = reply.get("result");
            if (result == null) throw new IOException("bridge: " + reply);
            return (Map<?, ?>) result;
        }

        /** "slot:item x quantity" of one storage */
        String storage(String name, String type) throws Exception {
            List<?> items = (List<?>) ((Map<?, ?>) player(name).get("storage")).get(type);
            if (items == null) return "";
            return items.stream().map(i -> (Map<?, ?>) i).map(i -> i.get("slot") + ":" + i.get("id") + "x" + i.get("quantity"))
                    .sorted().collect(Collectors.joining(" "));
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    public static void main(String[] args) throws Exception {
        port = Integer.parseInt(args[0]);
        bridgePort = Integer.parseInt(args[1]);
        try {
            if (args[2].equals("play")) play();
            else if (args[2].equals("again")) again();
            else if (args[2].equals("hold")) hold();
            else if (args[2].equals("mine")) mine();
            else old(args[3], args[4], args[5]);
        } catch (Exception e) {
            e.printStackTrace(System.out);
            check("finished without an exception", false);
        }
        System.out.println(checks + " checks, " + failures + " failures");
        if (failures > 0) System.exit(1);
    }

    //region login server

    private static Client login(String account, String password) throws Exception {
        Client c = new Client(port, true);
        Packet p = c.request("login of " + account, 11, body().text(account, 20).text(password, 32), 12, 5 + 5 * 2);
        equal("login accepted", 0, p.u8(0));
        equal("gender new characters start with", 1, p.u8(1));
        equal("channels", 2, p.u16(3));
        return c;
    }

    /** @return names by position */
    private static String[] characters(Client c) throws Exception {
        Packet p = c.request("channel select", 13, body().s(0).s(0), 13, 20, 20 + 132, 20 + 264, 20 + 396);
        equal("channel port", port + 1, p.u16(17));
        String[] names = new String[3];
        for (int i = 0; i < p.u8(19); i++) names[p.i32(20 + i * 132)] = p.text(24 + i * 132, 20);
        return names;
    }

    private static void create(Client c, int position, String name, int job, int gender) throws Exception {
        Packet p = c.request("name check of " + name, 14, body().text(name, 20), 14, 1);
        equal("name is free", 0, p.u8(0));
        p = c.request("create " + name, 15, body().b(position).b(0).s(0).text(name, 20).b(job).b(gender).b(0).b(0).b(0).b(0), 15, 133);
        equal("created", 0, p.u8(0));
        equal("position of the new character", position, p.i32(1));
        equal("name of the new character", name, p.text(5, 20));
        equal("job of the new character", job, p.u8(25));
        // the items the client shows while creating the character [00627520, 006275C0]
        int look = (job - 1) * 6 + (gender - 1) * 3;
        List<Integer> equipped = new ArrayList<>();
        for (int i = 0; i < 20; i++) equipped.add(p.u16(53 + i * 2));
        check("hair, eyes, shirt and pants of the new character " + equipped,
                equipped.containsAll(Arrays.asList(1 + look, 25 + look, gender == 1 ? 49 : 52, gender == 1 ? 58 : 55)));
    }

    /** @param offset of the number of players, 160 bytes each */
    private static boolean hasPlayer(Packet p, int offset, int id) {
        int found = 0;
        for (int i = 0; i < p.u16(offset); i++) if (p.u16(offset + 2 + i * 160 + 2) == id) found++;
        return found == 1 && p.size() == offset + 2 + p.u16(offset) * 160;
    }

    private static Client enter(String account, String password, int position, String name) throws Exception {
        Client c = new Client(port + 1, false);
        c.name = name;
        c.send(25, body().text(account, 20).text(password, 32).b(0).b(position).text(name, 20));
        for (int step = 1; step <= 5; step++) {
            Packet p = c.await(25);
            if (!check(name + " enters the game, step " + step, p != null && p.u8(1) == step)) throw new IOException("can't enter the game");
            if (step == 1) c.info = p;
            // the client can't hit anything unless its own character is in the list
            if (step == 2) check("own character is in the player list", hasPlayer(p, 2, c.info.u16(4)));
        }
        c.id = c.info.u16(4);
        equal("name in the player info", name, c.info.text(6, 20));
        check("key settings", c.await(410) != null);
        return c;
    }

    //endregion

    /** takes as long as one round of the client's bar */
    private static void mine() throws Exception {
        Client login = login("miner", "secret");
        create(login, 0, "Digger", 1, 1);
        login.close();
        login = login("other", "secret");
        create(login, 0, "Watcher", 4, 2);
        login.close();
        Client a = enter("miner", "secret", 0, "Digger"), b = enter("other", "secret", 0, "Watcher");
        try (Bridge bridge = new Bridge()) {
            a.command("/item 436 2");
            a.command("/map 890");
            Packet p = a.request("mine", 343, body().s(a.id).i(0x2000), 343, 6);
            equal("shows the pickaxe", a.id + " " + 0x2000, p.u16(0) + " " + p.i32(2));
            long start = System.currentTimeMillis();
            Thread.sleep(29000);
            check("too early", slotOf(bridge, "Digger", 436) >= 0 && bridge.storage("Digger", "Item").contains(":436x2"));
            p = a.await(345, 3000); // nothing is found in about one of 20 rounds
            System.out.println("      " + (p == null ? "nothing" : p.u8(0) + " items") + " after " + (System.currentTimeMillis() - start) + " ms: " + bridge.storage("Digger", "Item"));
            check("a pickaxe is used up", bridge.storage("Digger", "Item").contains(":436x1"));
            check("the ore is in the inventory", p == null || bridge.storage("Digger", "Item").contains(":" + p.u16(1) + "x"));
            p = a.request("stop", 344, body(), 344, 2);
            equal("stopped", a.id, p.u16(0));
        }

        a.command("/level 10");
        check("the gift box lights up", a.await(257, 5000) != null);
        Packet gifts = a.request("gift box", 258, body().s(0), 258, 4 + 2 * 44);
        equal("gifts for levels 5 and 10", "4256 4124", gifts.u16(4 + 25) + " " + gifts.u16(4 + 44 + 25));
        a.request("take the ticket", 259, body().s(0).i(gifts.i32(4)), 259, 12);
        a.command("/zed 600");
        a.command("/map 303");
        Packet paid = a.request("warp npc", 252, body().s(442).s(0).s(316), 252, 7);
        equal("paid", 0, paid.u8(0));
        a.close();
        b.close();
    }

    private static void play() throws Exception {
        Client login = login("smoke", "secret");
        equal("no characters yet", "[null, null, null]", Arrays.toString(characters(login)));
        create(login, 0, "Smoky", 1, 1);
        create(login, 2, "Third", 2, 2);
        Packet p = login.request("name check", 14, body().text("Nobody", 20), 14, 1);
        p = login.request("character without a gender", 15, body().b(1).b(0).s(0).text("Nobody", 20).b(1).b(0).b(0).b(0).b(0).b(0), 15, 1);
        equal("refused", 2, p.u8(0));
        p = login.request("taken name", 14, body().text("Smoky", 20), 14, 1);
        equal("name is taken", 1, p.u8(0));
        equal("characters keep their position", "[Smoky, null, Third]", Arrays.toString(characters(login)));
        p = login.request("character select", 17, body().b(0).text("Smoky", 20), 17, 56);
        equal("character selected", 0, p.u8(0));
        login.close();

        Client wrong = new Client(port, true);
        p = wrong.request("wrong password", 11, body().text("smoke", 20).text("nothing", 32), 12, 1);
        check("wrong password is refused", p.u8(0) != 0);
        wrong.close();

        login = login("other", "secret");
        create(login, 0, "Watcher", 4, 2);
        login.close();

        Client a = enter("smoke", "secret", 0, "Smoky");
        Client b = enter("other", "secret", 0, "Watcher");
        try (Bridge bridge = new Bridge()) {
            p = a.await(40);
            check("others appear", p != null && p.size() == 160 && p.u16(2) == b.id);
            equal("start map", 301, a.info.u16(2));
            equal("start level", 1, a.info.u8(4 + 24));
            check("full hp", a.info.u16(4 + 33) > 0 && a.info.u16(4 + 33) == ((Number) bridge.player("Smoky").get("max_hp")).intValue());
            // the amounts below are for a character without money
            a.command("/zed -" + bridge.player("Smoky").get("zed"));
            equal("no money", 0, bridge.player("Smoky").get("zed"));
            moveAndChat(a, b);
            quest(a, b, bridge);
            items(a, b, bridge);
            portal(a, bridge);
            commandsAndShops(a, b, bridge);
            warehouse(a, bridge);
            cashShop(a, b, bridge);
            exp(a, bridge);
            growth(a, bridge);
            death(a, b, bridge);
            loa(a, bridge);
            social(a, b, bridge);
            leave(a, b, bridge);
        }
        b.close();
    }

    private static void move(Client c, int x, int y) throws Exception {
        c.send(26, body().s(c.id).s(1).s(x).s(y).b(0).i(0));
    }

    private static void moveAndChat(Client a, Client b) throws Exception {
        b.clear();
        move(a, 2800, 644);
        Packet p = b.await(26);
        check("others see the movement", p != null && p.u16(0) == a.id);
        String text = "Smoky : hello";
        b.clear();
        a.send(61, body().b(text.length()).s(a.id).text(text, text.length()));
        p = b.await(61);
        check("others read the chat", p != null && p.size() == 3 + text.length() && p.text(3, p.u8(0)).equals(text));
        equal("not a game master", "Commands are for game masters only", b.command("/zed 1"));
    }

    private static void hit(Client c, int npc, int damage) throws Exception {
        c.send(46, body().b(1).s(npc).s(1).s(damage).b(0).s(c.id).s(1).b(0).i(0).i(0).i(-1).i(0));
    }

    /** @return hits needed */
    private static int kill(Client a, int npc) throws Exception {
        for (int i = 1; i <= 40; i++) {
            hit(a, npc, 9);
            Packet hp = a.await(64);
            if (hp == null) {
                check("a hit is answered", false);
                return i;
            }
            if (i == 1) check("npc hp packet", hp.size() == 10 && hp.u16(0) == npc && hp.i32(2) < 40);
            if (hp.i32(2) == 0) {
                check("the npc dies", a.await(43) != null);
                return i;
            }
            Thread.sleep(60);
        }
        check("the npc dies", false);
        return 40;
    }

    private static void quest(Client a, Client b, Bridge bridge) throws Exception {
        Packet p = a.request("talk to npc 17", 84, body().s(17).s(8), 84, 5 + 2);
        equal("npc 17 offers quest 2", "17 0 0 1 2", p.u16(0) + " " + p.u8(2) + " " + p.u8(3) + " " + p.u8(4) + " " + p.u16(5));
        p = a.request("accept quest 2", 85, body().s(17).s(2).s(8), 85, 8);
        equal("quest accepted", "17 2 1", p.u16(0) + " " + p.u16(2) + " " + p.u8(4));
        p = a.request("complete it too early", 86, body().s(17).s(2).b(100).s(8), 86, 5);
        equal("not completed", 0, p.u8(4));

        b.clear();
        a.clear();
        for (int npc = 1; npc <= 3; npc++) {
            move(a, 2800 - (npc - 1) * 130, 644);
            a.queue.clear();
            int hits = kill(a, npc);
            System.out.println("      scarecrow " + npc + " died after " + hits + " hits");
            p = a.await(157);
            check("the kill counts for the quest", p != null && p.size() == 5 && p.u16(0) == 2 && p.u16(2) == Scarecrow && p.u8(4) == npc);
        }
        check("others see the npc die", b.await(43) != null);
        p = a.request("complete quest 2", 86, body().s(17).s(2).b(100).s(8), 86, 5);
        equal("quest completed", 3, p.u8(4));
        equal("exp of the quest; scarecrows give none", 1, bridge.player("Smoky").get("exp"));
        equal("quest rewards", "0:380x10 1:381x10", bridge.storage("Smoky", "Item"));
        equal("quest money", 300, bridge.player("Smoky").get("zed"));
        p = a.request("complete it again", 86, body().s(17).s(2).b(100).s(8), 86, 5);
        equal("only once", 0, p.u8(4));
        p = a.request("talk again", 84, body().s(17).s(8), 84, 5);
        equal("the quest isn't offered again", 0, p.u8(4));
        long time = System.currentTimeMillis();
        b.clear();
        p = b.await(42, 15000);
        check("npc respawns after " + (System.currentTimeMillis() - time) / 1000 + " s", p != null && p.size() == 69);
    }

    private static void items(Client a, Client b, Bridge bridge) throws Exception {
        a.command("/hp 5"); // refused or not, only game masters can do this
        Packet p = a.request("use a potion", 63, body().b(1).b(0).s(HpPotion).b(0), 63, 7);
        equal("one potion less", "1 1 0 380 9", p.u8(0) + " " + p.u8(1) + " " + p.u8(2) + " " + p.u16(3) + " " + p.u16(5));
        p = a.request("move an item", 53, body().b(1).b(0).s(HpPotion).b(1).b(5), 53, 35);
        equal("moved", "1 0 380", p.u8(0) + " " + p.u16(3) + " " + p.u16(20));
        p = a.request("move from an empty slot", 53, body().b(1).b(0).s(HpPotion).b(1).b(6), 53, 1);
        equal("refused", 0, p.u8(0));

        b.clear();
        p = a.request("drop 4 potions", 56, body().b(1).b(5).s(HpPotion).s(4).b(0), 56, 18);
        equal("5 left", "1 380 5", p.u8(0) + " " + p.u16(3) + " " + p.u16(5));
        Packet spawn = b.await(44);
        if (!check("others see the item on the ground", spawn != null && spawn.size() == 14 && spawn.u16(6) == HpPotion && spawn.u16(8) == 4)) return;
        equal("the bag after the drop", "1:381x10 5:380x5", bridge.storage("Smoky", "Item"));
        p = a.request("drop more than there is", 56, body().b(1).b(5).s(HpPotion).s(6).b(0), 56, 1);
        equal("refused", 0, p.u8(0));

        a.clear();
        b.clear();
        a.send(49, body().s(spawn.u16(4)));
        p = b.await(49);
        check("others see the pickup", p != null && p.size() == 10 && p.u8(1) == 1 && p.u16(4) == spawn.u16(4));
        a.send(49, body().s(spawn.u16(4)));
        a.clear();
        equal("picked up once", "1:381x10 5:380x9", bridge.storage("Smoky", "Item"));

        p = a.request("drop 100 zed", 56, body().b(0).b(0).s(435).i(100), 56, 18);
        equal("money left", 200, p.i32(5));
        spawn = b.await(44);
        if (check("money on the ground", spawn != null && spawn.u16(6) == 435)) {
            int before = ((Number) bridge.player("Watcher").get("zed")).intValue();
            b.clear();
            move(b, spawn.u16(10), 644);
            b.send(49, body().s(spawn.u16(4)));
            p = b.await(49);
            check("someone else picks it up", p != null && p.u16(2) == b.id);
            b.clear();
            equal("and has it", before + 100, bridge.player("Watcher").get("zed"));
        }
    }

    private static void portal(Client a, Bridge bridge) throws Exception {
        Packet p = a.request("portal that isn't here", 60, body().s(303), 60, 1);
        equal("refused", 1, p.u8(0));
        a.clear();
        a.send(60, body().s(302));
        for (int step = 2; step <= 5; step++) {
            p = a.await(60);
            check("portal to 302, step " + step, p != null && p.u8(0) == 0 && p.u8(1) == step && (step != 2 || p.u16(2) == 302));
            if (step == 2) check("own character is in the player list", hasPlayer(p, 10, a.id));
        }
        equal("map after the portal", 302, bridge.player("Smoky").get("map") instanceof Map
                ? ((Map<?, ?>) bridge.player("Smoky").get("map")).get("id") : bridge.player("Smoky").get("map"));
        p = a.request("buy from npc 529", 65, body().s(529).s(0).s(4413).s(2).s(5), 65, 3 + 16 + 4);
        equal("2 potions for 40", "0 1 1 4413 2 160", p.u8(0) + " " + p.u8(1) + " " + p.u8(2) + " " + p.u16(4) + " " + p.u16(6) + " " + p.i32(19));
        p = a.request("buy without money", 65, body().s(529).s(0).s(4413).s(9).s(5), 65, 1);
        equal("refused", 2, p.u8(0));
    }

    private static void commandsAndShops(Client a, Client b, Bridge bridge) throws Exception {
        equal("/zed", "you have 5160", a.command("/zed 5000"));
        check("/map", a.command("/map 303").startsWith("You are in 0303_Elgaill Town"));
        Packet p = a.request("buy a club", 65, body().s(9).s(0).s(Club).s(1).s(8), 65, 3 + 16 + 4);
        equal("bought", "0 0 1 0 70 1 5060", p.u8(0) + " " + p.u8(1) + " " + p.u8(2) + " " + p.u8(3) + " " + p.u16(4) + " " + p.u16(6) + " " + p.i32(19));
        p = a.request("buy 1000 arrows", 65, body().s(11).s(1).s(305).s(1).s(6), 65, 3 + 16 + 4);
        equal("bundle", "305 1000 4660", p.u16(4) + " " + p.u16(6) + " " + p.i32(19));

        b.command("/town");
        p = a.request("equip the club", 54, body().b(0).b(0).s(Club).b(0).b(3), 54, 33);
        equal("swapped with the other club", "1 70 70", p.u8(0) + " " + p.u16(3) + " " + p.u16(20));
        check("stats are sent", a.await(59) != null);
        check("the avatar is sent", a.await(47) != null);
        p = a.request("unequip the club", 55, body().b(0).b(3).s(Club).b(0).b(4), 55, 33);
        equal("in slot 4", "1 0 4 70", p.u8(0) + " " + p.u16(3) + " " + p.u8(17) + " " + p.u16(18));
        equal("equipped or not", "0:70x1 4:70x1", bridge.storage("Smoky", "Equip"));
        p = a.request("sell a club", 66, body().s(9).b(1).b(0).b(0).s(Club).s(1).s(8), 66, 5);
        check("sold", p.u8(0) == 0 && p.i32(1) > 4660);
        equal("one club left", "4:70x1", bridge.storage("Smoky", "Equip"));
        p = a.request("sell it again", 66, body().s(9).b(1).b(0).b(0).s(Club).s(1).s(8), 66, 1);
        equal("refused", 5, p.u8(0));
        a.request("equip the other club", 54, body().b(0).b(4).s(Club).b(0).b(3), 54, 33);
        equal("nothing left in the bag", "", bridge.storage("Smoky", "Equip"));
    }

    private static void warehouse(Client a, Bridge bridge) throws Exception {
        Packet p = a.request("deposit 3 potions", 101, body().b(1).b(5).s(HpPotion).s(3).b(7).s(0).s(0), 101, 36);
        equal("6 in the bag, 3 in the warehouse", "0 380 6 7 380 3", p.u8(0) + " " + p.u16(4) + " " + p.u16(6) + " " + p.u8(20) + " " + p.u16(21) + " " + p.u16(23));
        p = a.request("move in the warehouse", 242, body().b(7).s(HpPotion).b(2), 242, 33);
        equal("moved", 1, p.u8(0));
        p = a.request("take 1 back", 102, body().b(2).s(HpPotion).s(1).b(1).b(5).s(0).s(0), 102, 36);
        equal("7 in the bag", "0 7", p.u8(0) + " " + p.u16(6));
        p = a.request("deposit money", 103, body().b(1).i(1000).s(0).s(0), 103, 9);
        equal("1000 in the warehouse", "0 1000", p.u8(0) + " " + p.i32(5));
        p = a.request("deposit too much", 103, body().b(1).i(2000000000).s(0).s(0), 103, 9);
        equal("refused", 1, p.u8(0));
        equal("the bag", true, bridge.storage("Smoky", "Item").contains("5:380x7"));
    }

    private static void cashShop(Client a, Client b, Bridge bridge) throws Exception {
        equal("/cash", "balance 100000, points 0", a.command("/cash 100000"));
        a.clear();
        a.send(274, body().s(999));
        Packet p = a.await(263);
        check("balance before the shop", p != null && p.size() == 11 && p.i32(0) == 100000);
        p = a.await(60);
        check("the Item Mall opens", p != null && p.size() == 4 && p.u8(1) == 6 && p.u16(2) == 999);
        int duration = 0;
        for (; duration < 9; duration++) {
            a.clear();
            a.send(255, body().b(0).b(1).s(1).s(1).b(duration)); // item 1, "Heroic Red Mane"
            p = a.await(255);
            if (p == null || p.u8(0) == 0) break;
        }
        if (check("cash item bought", p != null && p.size() == 20 && p.u8(0) == 0 && p.u16(11) == 1 && p.i32(1) < 100000)) {
            System.out.println("      duration type " + duration + ", balance " + p.i32(1));
        }
        a.clear();
        a.send(274, body().s(303));
        p = a.await(60);
        check("back in the map", p != null && p.u8(1) == 2 && p.u16(2) == 303);
        p = a.request("wear it", 261, body().b(0).s(1).b(12), 261, 19);
        equal("worn", "0 0 1", p.u8(0) + " " + p.u16(2) + " " + p.u16(12));
        check("stats are sent", a.await(59) != null);
        equal("equipped cash item", "12:1x1", bridge.storage("Smoky", "EquippedCash"));
        equal("cash bag", "", bridge.storage("Smoky", "Cash"));

        // a cash item from a general command and its use
        check("/item gives cash items", a.command("/item 3705").startsWith("Received 1 x "));
        p = a.request("use a bag extension", 268, body().b(0).s(3705), 268, 12);
        equal("used up", "0 1 0 0", p.u8(0) + " " + p.u8(1) + " " + p.u8(2) + " " + p.u16(3));
        equal("cash bag is empty", "", bridge.storage("Smoky", "Cash"));
        check("item in the second bag", a.command("/item 436 1").startsWith("Received 1 x "));
        p = a.request("move to the second bag", 53, body().b(1).b(1).s(MpPotion).b(1).b(30), 53, 35);
        equal("moved", 1, p.u8(0));
    }

    private static void exp(Client a, Bridge bridge) throws Exception {
        a.command("/map 304");
        int objectID = -1;
        for (Object o : (List<?>) bridge.player("Smoky").get("map_npcs")) {
            Map<?, ?> npc = (Map<?, ?>) o;
            if (((Number) npc.get("id")).intValue() != 74) continue;
            objectID = ((Number) npc.get("object_id")).intValue();
            move(a, ((Number) npc.get("x")).intValue(), ((Number) npc.get("y")).intValue());
            break;
        }
        if (!check("npc 74 is in map 304", objectID > 0)) return;
        a.clear();
        for (int i = 0; i < 100; i++) {
            hit(a, objectID, 9);
            Packet hp = a.await(64);
            if (hp == null || hp.i32(2) == 0) break;
            Thread.sleep(60);
        }
        Packet p = a.await(50);
        check("exp for a kill", p != null && p.size() == 12 && p.i32(2) == 2);
        equal("exp after the kill", 3, bridge.player("Smoky").get("exp"));
    }

    private static void growth(Client a, Bridge bridge) throws Exception {
        equal("/level", "Level 12", a.command("/level 12"));
        Packet p = a.request("spend a stat point", 67, body().b(0), 59, 120);
        equal("54 stat points left", 54, p.u16(72));
        equal("22 skill points", 22, p.u16(74));
        p = a.request("learn Upper Flash", 72, body().s(565), 72, 6);
        equal("level 1", "0 565 1 21", p.u8(0) + " " + p.u16(1) + " " + p.u8(3) + " " + p.u16(4));
        p = a.request("quick slot", 68, body().b(3).s(565).b(2), 68, 5);
        equal("set", "0 3 565 2", p.u8(0) + " " + p.u8(1) + " " + p.u16(2) + " " + p.u8(4));
        a.clear();
        a.command("/heal");
        a.clear();
        a.send(30, body().b(1).b(3).s(a.id).s(565).b(1).b(1).s(100).s(200).i(1));
        p = a.await(30);
        check("cast the skill", p != null && p.size() == 24 && p.u16(4) == 565);
        p = a.request("use a buff potion", 63, body().b(1).b(findSlot(a, bridge, 382)).s(382).b(0), 63, 7);
        equal("used", 1, p.u8(0));
        a.clear();
        check("/jobup", a.command("/jobup").equals("Offered"));
        a.clear();
        a.send(143, body().b(1).i(5));
        p = a.await(143);
        check("job change", p != null && p.size() == 1 && p.u8(0) == 0);
    }

    private static int findSlot(Client a, Bridge bridge, int item) throws Exception {
        a.command("/item " + item);
        for (String s : bridge.storage("Smoky", "Item").split(" ")) {
            if (s.contains(":" + item + "x")) return Integer.parseInt(s.substring(0, s.indexOf(':')));
        }
        return 0;
    }

    private static void death(Client a, Client b, Bridge bridge) throws Exception {
        a.command("/map 302");
        a.clear();
        a.send(61, body().b(24).s(a.id).text("Smoky : /hurtme 60000   ", 24));
        Packet p = a.await(51);
        check("the player dies", p != null && p.size() == 2 && p.u16(0) == a.id);
        a.clear();
        a.send(52, body().s(303));
        for (int step = 2; step <= 5; step++) {
            p = a.await(52);
            check("revival, step " + step, p != null && p.u8(0) == 0 && p.u8(1) == step);
            if (step == 2) check("own character is in the player list", hasPlayer(p, 12, a.id));
        }
        Map<?, ?> player = bridge.player("Smoky");
        equal("full hp", player.get("max_hp"), player.get("hp"));
    }

    /** @return the slot of an item in the item bag */
    private static int slotOf(Bridge bridge, String name, int itemID) throws Exception {
        for (String s : bridge.storage(name, "Item").split(" ")) {
            if (s.contains(":" + itemID + "x")) return Integer.parseInt(s.substring(0, s.indexOf(':')));
        }
        return -1;
    }

    private static void loa(Client a, Bridge bridge) throws Exception {
        a.command("/map 302");
        Packet p = a.request("accept quest 4", 85, body().s(18).s(4).s(999), 85, 8);
        equal("accepted", 1, p.u8(4));
        a.send(355, body().s(523));
        p = a.request("complete quest 4", 86, body().s(18).s(4).b(100).s(999), 86, 5);
        equal("completed after a right click on Loa", 3, p.u8(4));
        equal("her item was taken", -1, slotOf(bridge, "Smoky", 4414));
    }

    private static void social(Client a, Client b, Bridge bridge) throws Exception {
        a.command("/map 301");
        a.command("/level 30");
        a.command("/item 1675 1");
        a.command("/item " + MpPotion + " 3");

        b.clear();
        a.send(165, body().text("Watcher", 20));
        Packet p = b.await(165);
        check("friend request", p != null && p.text(0, 20).equals("Smoky"));
        a.clear();
        b.send(166, body().b(0).text("Smoky", 20));
        p = a.await(166);
        check("now friends", p != null && p.u8(0) == 0 && p.text(1, 20).equals("Watcher"));
        b.clear();
        a.send(139, body().b(0).text("Watcher", 20).b(5).text("hello", 5));
        p = b.await(139);
        check("whisper", p != null && p.u8(0) == 0 && p.text(1, 20).equals("Smoky") && p.text(22, 5).equals("hello"));

        b.clear();
        a.send(126, body().b(0).s(b.id).text("Watcher", 20).b(0).b(0));
        p = b.await(126);
        check("party invitation", p != null && p.size() == 25);
        a.clear();
        b.send(127, body().b(1).b(0).s(a.id).text("Smoky", 20).b(0).b(0));
        p = a.await(128);
        check("both are in the party", p != null && p.size() == 5 + 2 * 39 && p.u16(0) == a.id);

        a.clear();
        a.send(202, body().text("Smokers", 17).b(1).b(slotOf(bridge, "Smoky", 1675)).s(1675));
        p = a.await(202);
        check("guild created", p != null && p.u8(0) == 0);
        equal("the stone is used up", -1, slotOf(bridge, "Smoky", 1675));
        b.clear();
        a.send(205, body().text("Watcher", 20).text("Smokers", 17));
        p = b.await(205);
        check("guild invitation", p != null && p.size() == 37 && p.text(20, 17).equals("Smokers"));
        a.clear();
        b.send(206, body().b(0).text("Smoky", 20));
        p = a.await(207);
        check("joined the guild", p != null && p.size() == 28);

        b.clear();
        a.send(79, body().b(0).s(a.id).s(b.id));
        p = b.await(79);
        check("trade request", p != null && p.size() == 5 && p.u16(1) == a.id);
        a.clear();
        b.send(79, body().b(1).b(0).s(a.id).s(b.id));
        p = a.await(79);
        check("trade opened", p != null && p.size() == 6 && p.u8(1) == 0);
        int before = ((Number) bridge.player("Watcher").get("zed")).intValue();
        a.command("/zed 100");
        a.send(80, body().s(a.id).b(8).i(100));
        a.send(80, body().s(a.id).b(0).b(1).b(slotOf(bridge, "Smoky", MpPotion)).s(MpPotion).s(2).i(0).i(0).s(0).b(0));
        p = b.await(80);
        check("offered zed", p != null && p.size() == 8 && p.i32(4) == 100);
        p = b.await(80);
        check("offered potions", p != null && p.size() == 21 && p.u16(6) == MpPotion && p.u16(8) == 2);
        a.send(81, body().b(0));
        p = b.await(81);
        check("partner confirmed", p != null && p.u8(0) == 0);
        b.send(81, body().b(0));
        p = b.await(82);
        check("trade completed", p != null && p.u8(0) == 0);
        equal("zed received", before + 100, ((Number) bridge.player("Watcher").get("zed")).intValue());
        check("potions received", bridge.storage("Watcher", "Item").contains(":" + MpPotion + "x"));
    }

    /** everything that must survive a restart */
    private static String describe(Bridge bridge, String name) throws Exception {
        Map<?, ?> p = bridge.player(name);
        StringBuilder sb = new StringBuilder();
        for (String key : new String[]{"level", "exp", "zed", "hp", "mp", "max_hp", "max_mp", "stats"}) sb.append(key).append(' ').append(p.get(key)).append(", ");
        for (String type : new String[]{"Equipped", "EquippedCash", "Item", "Equip", "Cash"}) {
            sb.append(type).append(' ').append(bridge.storage(name, type)).append(", ");
        }
        return sb.toString();
    }

    private static void leave(Client a, Client b, Bridge bridge) throws Exception {
        a.clear();
        a.command("/heal");
        String before = describe(bridge, "Smoky");
        String warehouse = a.command("/warehouse"), skills = a.command("/listskills"), quests = a.command("/quest list");
        b.clear();
        a.send(152, body());
        a.close();
        Thread.sleep(700);
        Client again = enter("smoke", "secret", 0, "Smoky");
        equal("everything is there after logging in again", before, describe(bridge, "Smoky"));
        equal("warehouse", warehouse, again.command("/warehouse"));
        equal("skills", skills, again.command("/listskills"));
        equal("quests", quests, again.command("/quest list"));
        check("warehouse isn't empty", warehouse.contains("2: 380 x2") && warehouse.contains("1000 zed"));

        // logging in a second time ends the first session
        Client second = enter("smoke", "secret", 0, "Smoky");
        boolean closed = false;
        try {
            again.clear();
        } catch (IOException e) {
            closed = true;
        }
        check("the first session is closed", closed);
        equal("and nothing is lost", before, describe(bridge, "Smoky"));
        System.out.println("STATE " + before + "| " + warehouse + " | " + skills + " | " + quests);
        // stays connected: the server is stopped with players online
        Thread.sleep(300);
        second.command("/zed 7");
    }

    private static void again() throws Exception {
        Client login = login("smoke", "secret");
        equal("characters", "[Smoky, null, Third]", Arrays.toString(characters(login)));
        login.close();
        Client a = enter("smoke", "secret", 0, "Smoky");
        try (Bridge bridge = new Bridge()) {
            System.out.println("STATE " + describe(bridge, "Smoky") + "| " + a.command("/warehouse") + " | " + a.command("/listskills") + " | " + a.command("/quest list"));
        }
        check("friend after a restart", a.command("/friend").contains("Watcher"));
        check("guild after a restart", a.command("/guild info").contains("Smokers"));
        a.close();
        Client third = enter("smoke", "secret", 2, "Third");
        check("third character enters the game", third.info != null);
        third.close();
    }

    private static void hold() throws Exception {
        Client a = enter("smoke", "secret", 0, "Smoky");
        a.command("/zed 1111");
        a.command("/item 436 5");
        a.request("deposit money", 103, body().b(1).i(500).s(0).s(0), 103, 9);
        try (Bridge bridge = new Bridge()) {
            System.out.println("STATE " + describe(bridge, "Smoky") + "| " + a.command("/warehouse") + " | " + a.command("/listskills") + " | " + a.command("/quest list"));
        }
        System.out.println("HOLDING");
        try {
            while (true) a.read(1000);
        } catch (IOException e) {
            System.out.println("disconnected: " + e.getMessage());
        }
    }

    private static void old(String account, String password, String name) throws Exception {
        Client login = login(account, password);
        String[] names = characters(login);
        System.out.println("      characters " + Arrays.toString(names));
        login.close();
        List<String> list = Arrays.asList(names);
        if (!check("the character is in the list", list.contains(name))) return;
        for (int visit = 1; visit <= 2; visit++) {
            Client c = enter(account, password, list.indexOf(name), name);
            try (Bridge bridge = new Bridge()) {
                System.out.println("STATE " + visit + " " + describe(bridge, name));
            }
            c.close();
            Thread.sleep(500);
        }
    }
}
