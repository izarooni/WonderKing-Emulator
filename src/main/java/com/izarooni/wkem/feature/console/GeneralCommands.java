package com.izarooni.wkem.feature.console;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.cashshop.CashShop;
import com.izarooni.wkem.feature.portals.MapTransfers;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.io.MapFactory;
import com.izarooni.wkem.io.NpcFactory;
import com.izarooni.wkem.io.meta.TemplateItem;
import com.izarooni.wkem.io.meta.TemplateMap;
import com.izarooni.wkem.io.meta.TemplateNpc;
import com.izarooni.wkem.io.meta.TemplateSpawnPoint;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Channel;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.util.Trunk;
import com.izarooni.wkem.util.Vector2D;

import java.awt.*;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Commands that belong to no feature. A feature that registers the same name wins.
 */
public class GeneralCommands {

    // the client sends no chat from there, so a player moved there like to any other map could never leave [00427480]
    private static final int ItemMall = 999;
    // quantities are sent as a short, see Storage#encodeInventory
    private static final int MaxQuantity = Short.MAX_VALUE;

    private GeneralCommands() {
    }

    /**
     * Must be called after {@link com.izarooni.wkem.feature.Features#init()}
     */
    public static void register() {
        add("help", "[command]", GeneralCommands::help);
        add("players", "", (player, args) -> AdminBridge.getPlayers().stream()
                .map(p -> String.format("%s (id %d) level %d, channel %d, %s", p.getUsername(), p.getId(), p.getLevel(),
                        p.getUser().getChannel().getId() + 1, describe(MapFactory.get(p.getMapId()))))
                .collect(Collectors.joining("\n")));
        add("gm", "<player> [on|off|default]", GeneralCommands::gameMaster);
        add("save", "", GeneralCommands::save);

        add("item", "<id or name> [quantity]", GeneralCommands::item);
        add("job", "<1 warrior, 2 mage, 3 thief, 4 scout>", (player, args) -> {
            player.setJob((byte) parse(args[0], 1, 4));
            return "Your job is " + player.getJob() + ", enter the game again to see it";
        });
        add("heal", "", (player, args) -> {
            player.setHp(player.getMaxHp());
            player.setMp(player.getMaxMp());
            sendHpMp(player);
            return "HP " + player.getHp() + ", MP " + player.getMp();
        });
        add("hp", "<amount>", (player, args) -> {
            player.setHp(parse(args[0], 1, player.getMaxHp()));
            sendHpMp(player);
            return "HP " + player.getHp();
        });
        add("mp", "<amount>", (player, args) -> {
            player.setMp(parse(args[0], 0, player.getMaxMp()));
            sendHpMp(player);
            return "MP " + player.getMp();
        });

        add("map", "<id or name>", GeneralCommands::map);
        add("m", "<id or name>", GeneralCommands::map);
        add("warp", "<player>", GeneralCommands::warp);
        add("spawn", "<npc id> [count]", GeneralCommands::spawn);
        add("whereami", "", GeneralCommands::whereAmI);
        add("reloadmap", "", GeneralCommands::reloadMap);
        add("test", "", (player, args) -> {
            EndianWriter w = new EndianWriter();
            w.writeShort(PacketOperations.Give_Fame.Id);
            w.write(0);
            w.write(1);
            w.writeShort(player.getId());
            player.getUser().sendPacket(w);
            return "Sent";
        });
    }

    private static void add(String name, String usage, Commands.Handler handler) {
        if (!Commands.getCommands().containsKey(name)) Commands.register(name, usage, handler);
    }

    private static int parse(String text, int min, int max) throws CommandException {
        int n = Integer.parseInt(text);
        if (n < min || n > max) throw new CommandException("Must be from " + min + " to " + max);
        return n;
    }

    /**
     * Names in the data files end at the first null byte and can have anything after it
     */
    static String clean(String name) {
        int end = name.indexOf('\0');
        return (end < 0 ? name : name.substring(0, end)).trim();
    }

    private static String describe(TemplateMap map) {
        return map == null ? "unknown map" : String.format("%s (%d)", clean(map.name), map.id);
    }

    private static String help(Player player, String[] args) throws CommandException {
        if (args.length == 0) {
            return "Commands: " + String.join(", ", Commands.getCommands().keySet()) + "\nUse /help <command> for its syntax";
        }
        Commands.Command c = Console.find(args[0].startsWith("/") ? args[0].substring(1) : args[0]);
        if (c == null) throw new CommandException("Unknown command '" + args[0] + "'");
        return Console.getSyntax(c);
    }

    private static String gameMaster(Player player, String[] args) throws CommandException, SQLException {
        int accountID = GameMasters.findAccount(args[0]);
        if (accountID == -1) throw new CommandException("No character is called '" + args[0] + "'");
        if (args.length > 1) {
            switch (args[1].toLowerCase()) {
                case "on":
                    GameMasters.set(accountID, true);
                    break;
                case "off":
                    GameMasters.set(accountID, false);
                    break;
                case "default":
                    GameMasters.set(accountID, null);
                    break;
                default:
                    throw new CommandException("Must be on, off or default");
            }
        }
        String reason = GameMasters.getReason(accountID);
        return String.format("The account of %s is %s", args[0], reason == null ? "not a game master" : "a game master (" + reason + ")");
    }

    private static String save(Player player, String[] args) throws SQLException {
        try (Connection con = Trunk.getConnection()) {
            con.setAutoCommit(false);
            try {
                player.getUser().save(con);
            } catch (SQLException e) {
                con.rollback();
                throw e;
            }
        }
        return "Saved";
    }

    private static String item(Player player, String[] args) throws CommandException {
        int quantity = 1;
        String name = String.join(" ", args);
        if (args.length > 1 && args[args.length - 1].matches("-?\\d+")) {
            quantity = parse(args[args.length - 1], 1, MaxQuantity);
            name = String.join(" ", Arrays.copyOf(args, args.length - 1));
        }
        if (name.isEmpty()) throw new ArrayIndexOutOfBoundsException();
        TemplateItem item;
        if (name.matches("-?\\d+")) {
            item = ItemFactory.getBaseItem((short) parse(name, 1, Short.MAX_VALUE));
            if (item == null) throw new CommandException("No item has the id " + name);
        } else {
            String search = name;
            List<TemplateItem> items = ItemFactory.findItems(Pattern.quote(name)).collect(Collectors.toList());
            List<TemplateItem> exact = items.stream().filter(i -> clean(i.name).equalsIgnoreCase(search)).collect(Collectors.toList());
            if (exact.size() == 1) items = exact;
            if (items.isEmpty()) throw new CommandException("No item is called '" + name + "'");
            if (items.size() > 1) {
                throw new CommandException("Which one? " + items.stream().limit(10).map(i -> i.id + " " + clean(i.name)).collect(Collectors.joining(", "))
                        + (items.size() > 10 ? " and " + (items.size() - 10) + " more" : ""));
            }
            item = items.get(0);
        }
        if (!PlayerGains.giveItem(player, (short) item.id, quantity)) throw new CommandException("Not enough space");
        return String.format("Received %d x %s (%d)", quantity, clean(item.name), item.id);
    }

    private static void sendHpMp(Player player) {
        player.getUser().sendPacket(GamePacketCreator.getPlayerHpMp(player));
    }

    private static String map(Player player, String[] args) throws CommandException {
        String name = String.join(" ", args);
        if (name.isEmpty()) throw new ArrayIndexOutOfBoundsException();
        TemplateMap map;
        if (name.matches("-?\\d+")) {
            map = MapFactory.get(Integer.parseInt(name));
            if (map == null) throw new CommandException("No map has the id " + name);
        } else {
            List<TemplateMap> maps = MapFactory.find(name);
            if (maps.isEmpty()) throw new CommandException("No map is called '" + name + "'");
            if (maps.size() > 1) {
                throw new CommandException("Which one? " + maps.stream().limit(10).map(GeneralCommands::describe).collect(Collectors.joining(", "))
                        + (maps.size() > 10 ? " and " + (maps.size() - 10) + " more" : ""));
            }
            map = maps.get(0);
        }
        if (map.id == ItemMall) throw new CommandException("Use /itemmall");
        moveTo(player, map.id, null);
        return "You are in " + describe(map);
    }

    private static String warp(Player player, String[] args) throws CommandException {
        Player target = AdminBridge.findPlayer(args[0]);
        if (target == player) throw new CommandException("That's you");
        Channel channel = target.getUser().getChannel();
        if (channel != player.getUser().getChannel()) {
            throw new CommandException(target.getUsername() + " is in channel " + (channel.getId() + 1));
        }
        moveTo(player, target.getMapId(), target.getLocation());
        return "You are with " + target.getUsername() + " in " + describe(MapFactory.get(target.getMapId()));
    }

    /**
     * @param location null for the usual place to arrive
     */
    private static void moveTo(Player player, int mapID, Vector2D location) throws CommandException {
        if (player.getMapId() == ItemMall || CashShop.isInside(player)) throw new CommandException("Leave the Item Mall first");
        if (!MapTransfers.transfer(player, mapID, location)) throw new CommandException("You can't go to map " + mapID);
    }

    private static Map mapOf(Player player) throws CommandException {
        Map map = player.getMap();
        if (map == null) throw new CommandException("You are not in a map");
        return map;
    }

    private static String spawn(Player player, String[] args) throws CommandException {
        TemplateNpc npc = NpcFactory.getNpc(Integer.parseInt(args[0]));
        if (npc == null) throw new CommandException("No npc has the id " + args[0]);
        int count = args.length > 1 ? parse(args[1], 1, 20) : 1;
        Map map = mapOf(player);
        if (map.getNpcs() == null) throw new CommandException("This map can't have npcs");

        TemplateSpawnPoint point = new TemplateSpawnPoint();
        int x = Math.max(0, player.getLocation().getX() - 100);
        point.area = new Rectangle(x, player.getLocation().getY(), 200, 1);
        point.id = npc.id;
        for (int i = 0; i < count; i++) {
            Npc spawned = new Npc(point);
            spawned.setLocation(new Vector2D(player.getLocation()));
            map.addEntity(spawned);
            if (spawned.getObjectID() == 0) {
                throw new CommandException("Spawned " + i + ", the map has no object ids left. Use /reloadmap");
            }
        }
        return "Spawned " + count + " x " + clean(npc.name);
    }

    private static String whereAmI(Player player, String[] args) throws CommandException {
        Map map = mapOf(player);
        StringBuilder sb = new StringBuilder(String.format("%s at %d, %d", describe(map.getTemplate()),
                player.getLocation().getX(), player.getLocation().getY()));
        if (map.getNpcs() != null) {
            for (Npc npc : map.getNpcs().values()) {
                TemplateNpc template = NpcFactory.getNpc(npc.getTemplate().id);
                sb.append(String.format("\n%d: %s (%d) at %d, %d with %d HP", npc.getObjectID(), clean(template.name),
                        template.id, npc.getLocation().getX(), npc.getLocation().getY(), npc.getHp()));
            }
        }
        return sb.toString();
    }

    private static String reloadMap(Player player, String[] args) throws CommandException {
        mapOf(player);
        User user = player.getUser();
        Map newMap = new Map(player.getMapId()), oldMap = user.getChannel().replaceMap(newMap);
        if (oldMap != null) {
            oldMap.getPlayers().values().forEach(newMap::addEntity);
            if (oldMap.getNpcs() != null) oldMap.dispose();
        }
        return "Reloaded " + describe(newMap.getTemplate());
    }
}
