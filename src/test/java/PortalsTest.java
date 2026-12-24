import com.izarooni.wkem.client.User;
import com.izarooni.wkem.client.meta.QuestMission;
import com.izarooni.wkem.event.ChannelChangeRequest;
import com.izarooni.wkem.event.GameEnterRequest;
import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.event.PlayerMapTransferRequest;
import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.portals.*;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.io.MapFactory;
import com.izarooni.wkem.io.meta.TemplateMap;
import com.izarooni.wkem.io.meta.TemplateMapPortal;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.scheduler.TaskExecutor;
import com.izarooni.wkem.server.Server;
import com.izarooni.wkem.server.world.Channel;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.service.Backbone;
import com.izarooni.wkem.util.Trunk;
import com.izarooni.wkem.util.Vector2D;
import org.apache.mina.core.filterchain.IoFilterAdapter;
import org.apache.mina.core.session.DummySession;
import org.apache.mina.core.session.IoSession;
import org.apache.mina.core.write.WriteRequest;
import org.h2.jdbcx.JdbcConnectionPool;

import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Collectors;

/**
 * Real map data, no network and an in-memory database
 */
public class PortalsTest {

    static int checks, failures;
    static final TreeMap<Integer, TemplateMap> templates = new TreeMap<>();
    static final java.util.Map<Player, List<byte[]>> sent = new HashMap<>();

    static void check(String what, Object expected, Object actual) {
        checks++;
        if (!Objects.equals(expected, actual)) {
            failures++;
            System.out.println("FAILED " + what + ": expected " + expected + " got " + actual);
        }
    }

    static ByteBuffer buf(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    static int u16(byte[] b, int offset) { // offset in the body
        return buf(b).getShort(offset + 2) & 0xFFFF;
    }

    static String ops(List<byte[]> packets) { // opcode/code/step
        return packets.stream().map(b -> u16(b, -2) + (Set.of(25, 52, 60, 164).contains(u16(b, -2)) ? "/" + b[2] + (b.length > 3 ? "/" + b[3] : "") : ""))
                .collect(Collectors.joining(" "));
    }

    static List<byte[]> take(Player p) {
        List<byte[]> l = new ArrayList<>(sent.get(p));
        sent.get(p).clear();
        return l;
    }

    static Player newPlayer(Connection con, Channel channel, int n) throws Exception {
        DummySession session = new DummySession();
        List<byte[]> packets = new CopyOnWriteArrayList<>();
        session.getFilterChain().addLast("capture", new IoFilterAdapter() {
            @Override
            public void filterWrite(NextFilter next, IoSession s, WriteRequest r) {
                packets.add(((EndianWriter) r.getMessage()).array());
            }
        });
        User user = new User(session);
        user.setChannel(channel);
        Player p = new Player();
        p.setUsername("test" + n);
        try (PreparedStatement ps = con.prepareStatement("insert into players (account_id, username, hair, eyes, gender) values (1, ?, 0, 0, 1)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, p.getUsername());
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                p.setId(rs.getInt(1));
            }
        }
        con.commit();
        p.setUser(user);
        user.setPlayer(p);
        sent.put(p, packets);
        return p;
    }

    static void request(Player p, int destination) {
        PacketRequest r = new PlayerMapTransferRequest();
        try {
            EndianWriter w = new EndianWriter();
            w.writeShort(destination);
            r.setUser(p.getUser());
            if (r.process(new EndianReader(w.array()))) r.run();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Throwable t) { // other threads would keep the process alive
            t.printStackTrace();
            failures++;
        }
        System.out.println(checks + " checks, " + failures + " failed");
        System.exit(failures == 0 ? 0 : 1);
    }

    static void run(String[] args) throws Exception {
        Field pool = Trunk.class.getDeclaredField("pool");
        pool.setAccessible(true);
        pool.set(null, JdbcConnectionPool.create("jdbc:h2:mem:portals;DB_CLOSE_DELAY=-1", "root", ""));
        com.izarooni.wkem.io.Config.load(null);
        DataReader.createCache();
        for (int i = 0; i < 2000; i++) {
            if (MapFactory.get(i) != null) templates.put(i, MapFactory.get(i));
        }
        Features.init();
        // the quest feature has its own test
        MapTransfers.setQuestAccepted((player, questID) -> player.getQuests().values().stream().anyMatch(q -> q.contains(new QuestMission(questID))));
        if (args.length > 0) dump(args[0]);

        try (Connection con = Trunk.getConnection()) {
            con.setAutoCommit(false);
            Trunk.migrate(con);
            Trunk.migrate(con); // idempotent
            con.createStatement().executeUpdate("insert into users values (default, 'u', 'p')");
            Channel channel = new Channel(0, 0, "127.0.0.1", 0, 10); // any free port
            data(channel);
            packets(con, channel);
            rules(con, channel);
            warpers(con, channel);
            positions(con, channel);
            concurrency(con, channel);
            login(con, channel);
            channel.dispose();
        }
        TaskExecutor.dispose();
    }

    static void dump(String file) throws Exception {
        try (PrintStream out = new PrintStream(file)) {
            for (TemplateMap m : templates.values()) {
                for (TemplateMapPortal p : m.portals) {
                    out.println(Arrays.asList(m.id, p.location.getX(), p.location.getY(), p.width, p.height, p.type, p.destinationID, p.destinationID2, p.destinationID3,
                            p.items[0], p.itemCounts[0], p.quests[0], p.quests[1], p.quests[2], p.mission ? 1 : 0, p.hidden ? 1 : 0));
                }
            }
        }
    }

    static void data(Channel channel) {
        List<String> dead = new ArrayList<>();
        int maxNpcs = 0, outside = 0;
        for (TemplateMap t : templates.values()) {
            Map map = channel.getMap(t.id);
            check("npcs of " + t.id, t.spawnPoints == null ? 0 : t.spawnPoints.size(), map.getNpcs().size());
            for (int id : map.getNpcs().keySet()) check("npc id", true, id > 0 && id < 500);
            maxNpcs = Math.max(maxNpcs, map.getNpcs().size());
            for (TemplateMapPortal p : t.portals) {
                if (p.destinationID != 0 && channel.getMap(p.destinationID) == null) dead.add(t.id + "->" + p.destinationID);
            }
            int townID = t.townID == 0 ? t.id : t.townID;
            check("town of " + t.id, true, channel.getMap(townID) != null);
            map.dispose();
        }
        System.out.println(templates.size() + " maps, most npcs " + maxNpcs + ", portals to missing maps " + dead);
        check("portals to missing maps", List.of("196->789"), dead);
        check("missing map", null, channel.getMap(0));
    }

    static void packets(Connection con, Channel channel) throws Exception {
        Map map = new Map(77);
        channel.replaceMap(map);
        List<Player> players = new ArrayList<>();
        for (int i = 0; i < 130; i++) {
            Player p = newPlayer(con, channel, i);
            p.setMapId(77);
            p.setLocation(new Vector2D(100 + i, 200));
            map.addEntity(p);
            players.add(p);
        }
        check("npc ids are not taken by players", 74, (int) map.getNpcs().keySet().stream().filter(i -> i < 500).count());

        List<byte[]> first = take(players.get(0));
        check("first entry", "25/0/2 25/0/3 25/0/4 25/0/5", ops(first.subList(0, 4)));
        check("others appear", 129, (int) first.stream().filter(b -> u16(b, -2) == PacketOperations.PlayerAppear.Id && b.length == 162).count());
        check("25/0/2 size", 6 + 160, first.get(0).length); // the list has the player itself
        check("25/0/3 size", 2 + 4 + 74 * 69, first.get(1).length);
        check("empty lists", "6 6", first.get(2).length + " " + first.get(3).length);

        Player last = players.get(129);
        List<byte[]> l = take(last);
        for (byte[] b : l) check("size below the client's limit", true, b.length - 2 + 8 < 20000);
        int listed = u16(l.get(0), 2);
        check("list size", 2 + 4 + listed * 160, l.get(0).length);
        check("all players, including itself", 130, listed + (int) l.stream().filter(b -> u16(b, -2) == PacketOperations.PlayerAppear.Id).count());

        // the same map with another operation
        Map other = channel.getMap(302);
        Player a = players.get(3), b = players.get(4);
        sent.values().forEach(List::clear);
        check("transfer", true, MapTransfers.transfer(a, 302, new Vector2D(300, 301)));
        check("disappear", "41", ops(take(b)));
        l = take(a);
        check("transfer steps", "60/0/2 60/0/3 60/0/4 60/0/5", ops(l));
        check("60/0/2 size", 2 + 12 + 160, l.get(0).length);
        check("transfer header", Arrays.asList(302, a.getId(), 300, 301, 1),
                Arrays.asList(u16(l.get(0), 2), u16(l.get(0), 4), u16(l.get(0), 6), u16(l.get(0), 8), u16(l.get(0), 10)));
        check("npcs of 302", other.getNpcs().size(), u16(l.get(1), 2));
        check("nothing sent to the old map only", null, map.getPlayers().get(a.getId()));

        MapTransfers.transfer(b, 302, new Vector2D(400, 401));
        check("appear", "40", ops(take(a)));
        byte[] list = take(b).get(0);
        check("own record", Arrays.asList(2, b.getId(), 400, 401), Arrays.asList(u16(list, 10), u16(list, 12 + 2), u16(list, 12 + 26), u16(list, 12 + 28)));
        check("record", Arrays.asList(a.getId(), 300, 301), Arrays.asList(u16(list, 172 + 2), u16(list, 172 + 26), u16(list, 172 + 28)));
        check("record name", "test3", new String(list, 2 + 12 + 160 + 4, 5));
        check("record size", 2 + 12 + 2 * 160, list.length);

        // revive: extra hp field
        a.setHp(0);
        MapTransfers.revive(a);
        l = take(a);
        check("revive steps", "52/0/2 52/0/3 52/0/4 52/0/5", ops(l).replaceAll("( 40)+$", ""));
        check("revive", Arrays.asList(a.getMapId(), 50, 1), Arrays.asList(u16(l.get(0), 2), u16(l.get(0), 10), u16(l.get(0), 12)));
        check("revive size", 2 + 14 + 160, l.get(0).length);

        // dead npcs are not listed
        Npc npc = other.getNpcs().values().stream().filter(n -> n.getMaxHp() > 0).findFirst().orElse(null);
        if (npc != null) {
            npc.setHp(0);
            MapTransfers.transfer(a, 302, null);
            check("npcs without the dead one", other.getNpcs().size() - 1, u16(take(a).get(1), 2));
        }
        // npc ids are reused, never above 499
        Npc spare = map.getNpcs().values().iterator().next();
        for (int i = 0; i < 1200; i++) {
            map.removeEntity(spare);
            map.addEntity(spare);
        }
        check("npc count after respawns", 74, map.getNpcs().size());
        check("npc id after respawns", true, spare.getObjectID() < 500 && map.getNpcs().get(spare.getObjectID()) == spare);
        players.forEach(Player::dispose);
        check("everyone left", 0, map.getPlayers().size() + other.getPlayers().size());
        check("a player that left can't transfer", false, MapTransfers.transfer(a, 302, null));
    }

    static Player at(Connection con, Channel channel, int mapID) throws Exception {
        Player p = newPlayer(con, channel, 1000 + sent.size());
        p.setMapId(mapID);
        channel.getMap(mapID).addEntity(p);
        take(p);
        return p;
    }

    static void warp(Player p, int npcID, int index, int mapID) throws Exception {
        EndianWriter w = new EndianWriter();
        w.writeShort(npcID);
        w.writeShort(index);
        w.writeShort(mapID);
        PacketRequest r = PacketOperations.handlerOf(252).getDeclaredConstructor().newInstance();
        r.setUser(p.getUser());
        if (r.process(new EndianReader(w.array()))) r.run();
    }

    static void warpers(Connection con, Channel channel) throws Exception {
        Player p = at(con, channel, 301);
        p.setHp(50);
        int used = 0;
        for (int npcID : new int[]{442, 443, 444, 449, 546, 553, 617, 645}) {
            List<com.izarooni.wkem.feature.shops.ShopItem> stock = com.izarooni.wkem.feature.shops.ShopFactory.getStock(npcID);
            TemplateMap home = templates.values().stream().filter(t -> t.spawnPoints != null && t.spawnPoints.stream().anyMatch(s -> s.id == npcID)).findFirst().orElse(null);
            System.out.println("warper " + npcID + " in " + home + ": " + stock);
            if (home == null) continue;
            channel.replaceMap(new Map(home.id)); // the other tests removed its npcs
            for (int i = 0; i < stock.size(); i++) {
                int price = stock.get(i).price, map = stock.get(i).id, level = stock.get(i).levelRequirement;
                MapTransfers.transfer(p, home.id, null);
                p.setLevel((byte) level);
                p.setZed(price - 1);
                take(p);
                warp(p, npcID, i, map);
                List<byte[]> l = take(p);
                check("too expensive", "252", ops(l));
                check("refused", 1, (int) l.get(0)[2]);
                p.setZed(price + 7);
                if (level > 1) {
                    p.setLevel((byte) (level - 1));
                    warp(p, npcID, i, map);
                    check("level too low", home.id, p.getMapId());
                    p.setLevel((byte) level);
                }
                warp(p, npcID, i, map + 1);
                warp(p, npcID, i + 1, map);
                warp(p, 20, i, map);
                warp(p, 65535, i, map);
                p.setHp(0);
                warp(p, npcID, i, map);
                p.setHp(50);
                check("still there", home.id, p.getMapId());
                check("not paid", price + 7, p.getZed());
                take(p);
                warp(p, npcID, i, map);
                l = take(p);
                l.removeIf(b -> u16(b, -2) != 252 && u16(b, -2) != 60);
                check("steps", "252 60/0/2 60/0/3 60/0/4 60/0/5", ops(l));
                check("result", "0 9 " + 7, l.get(0)[2] + " " + l.get(0).length + " " + buf(l.get(0)).getInt(5));
                check("arrived", map, p.getMapId());
                check("paid", 7, p.getZed());
                used++;
                if (map != home.id) {
                    p.setZed(price);
                    if (channel.getMap(map).getNpcs().values().stream().noneMatch(n -> n.getTemplate().id == npcID)) {
                        warp(p, npcID, i, map);
                        check("npc in another map", price, p.getZed());
                    }
                }
            }
        }
        check("warps used", true, used > 10);
        p.dispose();
    }

    static void rules(Connection con, Channel channel) throws Exception {
        // every portal the client shows, except those with requirements
        int used = 0, refused = 0;
        List<String> reasons = new ArrayList<>();
        Player p = at(con, channel, 301);
        for (TemplateMap t : templates.values()) {
            for (TemplateMapPortal portal : t.portals) {
                if (portal.hidden || portal.destinationID == 0) continue;
                MapTransfers.transfer(p, t.id, null);
                take(p);
                request(p, portal.destinationID);
                if (p.getMapId() == portal.destinationID) {
                    used++;
                    TemplateMap d = MapFactory.get(portal.destinationID);
                    check("inside of " + d.id, true, p.getLocation().getX() >= 0 && p.getLocation().getX() <= d.mapWidth && p.getLocation().getY() >= 0 && p.getLocation().getY() <= d.mapHeight);
                } else {
                    refused++;
                    reasons.add(t.id + "->" + portal.destinationID + (portal.quests[0] != 0 ? " quest" : portal.itemCounts[0] > 0 ? " item" : ""));
                    check("refused from " + t.id, "60/1", ops(take(p)));
                    check("stays", t.id, p.getMapId());
                }
            }
        }
        System.out.println("portals used " + used + ", refused " + refused + " " + reasons);

        MapTransfers.transfer(p, 301, null);
        request(p, 302);
        check("301 to 302", 302, p.getMapId());
        take(p);
        request(p, 5);
        check("no such portal", 302, p.getMapId());
        check("no such portal", "60/1", ops(take(p)));
        request(p, 65535);
        check("bad id", "60/1", ops(take(p)));

        // round trip appears at the portal that leads back
        int pairs = 0;
        for (TemplateMap t : templates.values()) {
            for (TemplateMapPortal there : t.portals) {
                TemplateMap d = templates.get(there.destinationID);
                if (d == null || there.hidden) continue;
                List<TemplateMapPortal> back = d.portals.stream().filter(y -> y.leadsTo(t.id) && !y.hidden).collect(Collectors.toList());
                if (back.size() != 1) continue;
                MapTransfers.transfer(p, t.id, null);
                request(p, d.id);
                if (p.getMapId() != d.id) continue;
                check("arrival " + t.id + "->" + d.id, back.get(0).getCenter().toString(), p.getLocation().toString());
                pairs++;
            }
        }
        System.out.println("arrivals at the portal back " + pairs);

        // dead players can't walk
        MapTransfers.transfer(p, 301, null);
        p.setHp(0);
        request(p, 302);
        check("dead", 301, p.getMapId());
        p.setHp(50);

        // quests
        int quests = 0;
        for (TemplateMap t : templates.values()) {
            for (TemplateMapPortal portal : t.portals) {
                if (portal.hidden || portal.quests[0] == 0 || PortalKeys.isKey((short) portal.items[0])) continue;
                if (t.portals.stream().filter(x -> x.destinationID == portal.destinationID).count() > 1) continue;
                if (MapFactory.get(portal.destinationID) == null) continue;
                MapTransfers.transfer(p, t.id, null);
                request(p, portal.destinationID);
                check("quest portal " + t.id, t.id, p.getMapId());
                HashSet<QuestMission> active = p.getQuests().get(QuestMission.Status.InProgress);
                active.add(new QuestMission((short) portal.quests[0]));
                request(p, portal.destinationID);
                // the portal to 907 also takes an item
                check("quest portal " + t.id + " with quest", portal.itemCounts[0] > 0 ? t.id : portal.destinationID, p.getMapId());
                active.clear();
                quests++;
            }
        }
        check("has quest portals", true, quests > 0);
        System.out.println("quest portals tested " + quests);

        // keys: refused without the item, one use per item
        MapTransfers.transfer(p, 166, null);
        request(p, 60);
        check("key needed", 166, p.getMapId());
        PortalKeys.onItemUsed(p, (short) 1);
        request(p, 60);
        check("other item", 166, p.getMapId());
        PortalKeys.onItemUsed(p, (short) 3346);
        request(p, 60);
        check("key used", 60, p.getMapId());
        MapTransfers.transfer(p, 166, null);
        request(p, 60);
        check("key is gone", 166, p.getMapId());

        // level
        TemplateMap to58 = templates.values().stream().filter(t -> t.portals.stream().anyMatch(x -> x.destinationID == 58 && !x.hidden)).findFirst().get();
        MapTransfers.transfer(p, to58.id, null);
        p.setLevel((byte) 200);
        request(p, 58);
        check("level 200", to58.id, p.getMapId());

        check("commands", true, Commands.getCommands().keySet().containsAll(List.of("goto", "portals", "useportal", "town")));
        check("goto", "no such map 0", Commands.getCommands().get("goto").handler.run(p, new String[]{"0"}));
        System.out.println(Commands.getCommands().get("portals").handler.run(p, new String[0]));
        p.dispose();
    }

    static Player reload(Connection con, int id) throws Exception {
        try (ResultSet rs = con.createStatement().executeQuery("select * from players where id = " + id)) {
            rs.next();
            Player p = new Player();
            p.load(con, rs);
            return p;
        }
    }

    static void positions(Connection con, Channel channel) throws Exception {
        Player p = at(con, channel, 301);
        MapTransfers.transfer(p, 5, new Vector2D(700, 600));
        long end = System.currentTimeMillis() + 5000; // saved by another thread
        while (reload(con, p.getId()).getMapId() != 5 && System.currentTimeMillis() < end) Thread.sleep(20);
        check("saved after the transfer", "5 700 600", at(reload(con, p.getId())));

        p.setLocation(new Vector2D(710, 610));
        p.save(con);
        check("saved with the player", "5 710 610", at(reload(con, p.getId())));
        p.setLocation(new Vector2D(710, 0)); // in the air
        p.save(con);
        check("falls back to the spawn", true, reload(con, p.getId()).getLocation().getY() > 0);
        p.setMapId(789);
        p.save(con);
        check("unknown map", 301, reload(con, p.getId()).getMapId());
        p.dispose();
    }

    static String at(Player p) {
        return p.getMapId() + " " + p.getLocation().getX() + " " + p.getLocation().getY();
    }

    // login packet to map, then another channel
    static void login(Connection con, Channel channel) throws Exception {
        Channel channel2 = new Channel(0, 1, "127.0.0.1", 0, 10);
        Server server = new Server(0);
        server.getChannels().add(channel);
        server.getChannels().add(channel2);
        Backbone.getServers().add(server);

        con.createStatement().executeUpdate("insert into users values (default, 'someone', 'pw')");
        int accountID;
        try (ResultSet rs = con.createStatement().executeQuery("select id from users where username = 'someone'")) {
            rs.next();
            accountID = rs.getInt(1);
        }
        Player created = newPlayer(con, channel, 5000);
        con.createStatement().executeUpdate("update players set account_id = " + accountID + " where id = " + created.getId());
        con.commit();

        User user = created.getUser();
        user.setPlayer(null); // a new connection has none
        EndianWriter w = new EndianWriter();
        w.writeAsciiString("someone", 20);
        w.writeAsciiString("pw", 32);
        w.write(0);
        w.write(0);
        w.writeAsciiString(created.getUsername(), 20);
        PacketRequest enter = new GameEnterRequest();
        enter.setUser(user);
        check("login", true, enter.process(new EndianReader(w.array())));
        enter.run();
        List<byte[]> l = take(created);
        check("login steps", "25/0/1 25/0/2 25/0/3 25/0/4 25/0/5", ops(l.subList(0, 5)));
        Player p = user.getPlayer();
        check("info has the position", p.getLocation().getX(), buf(l.get(0)).getShort(2 + 4 + 2 + 20 + 3 + 4) & 0xFFFF);
        check("not at the edge of the map", true, p.getLocation().getY() > 0);

        w = new EndianWriter();
        w.writeShort(1);
        PacketRequest change = new ChannelChangeRequest();
        change.setUser(user);
        change.process(new EndianReader(w.array()));
        change.run();
        check("channel steps", "164/0/2 164/0/3 164/0/4 164/0/5", ops(take(created)));
        check("in channel 2", true, user.getChannel() == channel2 && channel2.getPlayers().containsKey(p.getId()) && !channel.getPlayers().containsKey(p.getId())
                && channel2.getMap(p.getMapId()).getPlayers().containsKey(p.getId()) && !channel.getMap(p.getMapId()).getPlayers().containsKey(p.getId()));
        w = new EndianWriter();
        w.writeShort(9);
        change = new ChannelChangeRequest();
        change.setUser(user);
        change.process(new EndianReader(w.array()));
        change.run();
        check("no such channel", "164/1", ops(take(created)));
        user.dispose();
        check("left", true, channel2.getMap(p.getMapId()).getPlayers().isEmpty());
        channel2.dispose();
    }

    static void concurrency(Connection con, Channel channel) throws Exception {
        Player a = at(con, channel, 301), b = at(con, channel, 302);
        CountDownLatch done = new CountDownLatch(4);
        for (int t = 0; t < 4; t++) {
            Player p = t % 2 == 0 ? a : b;
            int n = t;
            Thread thread = new Thread(() -> {
                for (int i = 0; i < 500; i++) MapTransfers.transfer(p, (i + n) % 2 == 0 ? 301 : 302, null);
                done.countDown();
            });
            thread.setDaemon(true);
            thread.start();
        }
        check("no deadlock", true, done.await(60, java.util.concurrent.TimeUnit.SECONDS));
        for (Player p : List.of(a, b)) {
            long maps = channel.getMaps().stream().filter(m -> m.getPlayers().containsValue(p)).count();
            check("in one map", 1L, maps);
            check("in the right map", p, channel.getMap(p.getMapId()).getPlayers().get(p.getId()));
        }
    }
}
