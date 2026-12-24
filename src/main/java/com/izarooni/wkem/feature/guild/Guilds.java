package com.izarooni.wkem.feature.guild;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.inventory.PlayerItems;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.io.meta.TemplateItem;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.util.Trunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Every guild is kept in memory; changes are written to the database first and at once.
 * <p>
 * The lock of this class comes after all others: nothing that is done while holding it waits for another one.
 */
public class Guilds {

    static final int RequiredLevel = 30; // string 2069 and [005068D0]
    /** TODO placeholder; the client has no time limit for its dialogs. Until then others can't invite the player */
    static volatile int offerSeconds = 60;
    private static final int MarkSize = 16 * 16 * 2;
    private static final int MaxMarkUpload = 491; // [00403050]
    // also the name of a file and, unfortunately, a format string [00505BB0] [00502F70]
    private static final Pattern GuildName = Pattern.compile("[!-~&&[^\"*./:<>?\\\\|%]]{4,16}");

    /**
     * Whether clients are told that a guild has a mark. They download it from
     * http://ndoors-wkflag.pandonetworks.com/NdoorsWKFlag/&lt;guild name&gt;.dat [00403550], a server that is gone: only
     * enable this if that address is redirected to something that serves {@link #getMark(String)}.
     */
    static volatile boolean publishMarks = false;

    private static final Logger LOGGER = LoggerFactory.getLogger(Guilds.class);
    private static final Object lock = new Object();
    private static final HashMap<String, Guild> guilds = new HashMap<>(); // by name in lower case
    private static final ConcurrentHashMap<Integer, GuildMember> members = new ConcurrentHashMap<>(); // by player id
    private static final HashMap<Integer, Offer> offers = new HashMap<>(); // by the id of the player who has to answer
    private static volatile boolean loaded;

    /**
     * An invitation, or the position of the master if the player is already a member
     */
    private static class Offer {
        final Guild guild;
        final int senderID;
        final long expiration = System.nanoTime() + offerSeconds * 1_000_000_000L;

        Offer(Guild guild, int senderID) {
            this.guild = guild;
            this.senderID = senderID;
        }

        boolean isExpired() {
            return expiration - System.nanoTime() < 0;
        }
    }

    private interface Update {
        void run(Connection con) throws SQLException;
    }

    private Guilds() {
    }

    // region public queries

    /**
     * @return an empty string if the player isn't in a guild
     */
    public static String getName(Player player) {
        GuildMember m = members.get(player.getId());
        return m == null ? "" : m.guild.name;
    }

    public static boolean isSameGuild(Player a, Player b) {
        GuildMember m = members.get(a.getId()), n = members.get(b.getId());
        return m != null && n != null && m.guild == n.guild;
    }

    /**
     * @return the compressed file the client expects, null if the guild has none
     */
    public static byte[] getMark(String guildName) {
        synchronized (lock) {
            Guild guild = guilds.get(guildName.toLowerCase());
            return guild == null || guild.mark == null ? null : guild.mark.clone();
        }
    }

    public static boolean isValidName(String name) {
        return GuildName.matcher(name).matches();
    }
    // endregion

    // region persistence

    /**
     * The first character that is loaded loads all guilds: without one nobody can do anything with them
     */
    static void load(Connection con) throws SQLException {
        if (loaded) return;
        synchronized (lock) {
            if (loaded) return;
            guilds.clear();
            members.clear();
            offers.clear();
            for (Guild guild : GuildTable.load(con)) {
                guilds.put(guild.name.toLowerCase(), guild);
                for (GuildMember m : guild.members) members.put(m.playerID, m);
            }
            loaded = true;
        }
    }

    /**
     * Forgets everything, as if the server was restarted
     */
    static void unload() {
        synchronized (lock) {
            loaded = false;
        }
    }

    /**
     * @return false, changing nothing, if it failed
     */
    private static boolean write(Update update) {
        try (Connection con = Trunk.getConnection()) {
            return write(con, update);
        } catch (SQLException e) {
            LOGGER.error("Failed to change a guild", e);
            return false;
        }
    }

    private static boolean write(Connection con, Update update) {
        try {
            con.setAutoCommit(false);
            try {
                update.run(con);
                con.commit();
                return true;
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            } finally {
                con.setAutoCommit(true);
            }
        } catch (SQLException | RuntimeException e) {
            LOGGER.error("Failed to change a guild", e);
            return false;
        }
    }
    // endregion

    // region helpers, all but the first two need the lock
    static GuildMember get(Player player) {
        return members.get(player.getId());
    }

    static boolean isOnline(GuildMember m) {
        return Features.getOnlinePlayer(m.playerID) != null;
    }

    /**
     * @return null if the player has left the game or isn't in a guild
     */
    private static GuildMember getActive(Player player) {
        return isInGame(player) ? members.get(player.getId()) : null;
    }

    private static boolean isInGame(Player player) {
        return Features.getOnlinePlayer(player.getId()) == player;
    }

    private static void send(Player player, EndianWriter w) {
        GuildSender.send(player, w);
    }

    private static void send(GuildMember m, EndianWriter w) {
        Player player = Features.getOnlinePlayer(m.playerID);
        if (player != null) send(player, w);
    }

    /**
     * @param except may be null
     */
    private static void broadcast(Guild guild, EndianWriter w, GuildMember except) {
        for (GuildMember m : guild.members) {
            if (m != except) send(m, w);
        }
    }

    /**
     * Whose offer the player is answering. It can't be answered again.
     *
     * @param username of the sender
     * @return the sender, null if there is no such offer
     */
    private static GuildMember takeOffer(Player player, String username) {
        Offer offer = offers.get(player.getId());
        if (offer == null) return null;
        GuildMember sender = members.get(offer.senderID);
        if (sender != null && !sender.name.equalsIgnoreCase(username)) return null;
        offers.remove(player.getId());
        return sender == null || sender.guild != offer.guild || offer.isExpired() ? null : sender;
    }

    private static boolean addOffer(Player player, GuildMember sender) {
        Offer pending = offers.get(player.getId());
        if (pending != null && !pending.isExpired()) return false;
        offers.put(player.getId(), new Offer(sender.guild, sender.playerID));
        return true;
    }

    private static void add(GuildMember m, Player player) {
        m.guild.members.add(m);
        members.put(m.playerID, m);
        offers.remove(m.playerID);
        if (player == null) return;
        send(player, GuildPackets.getOwnGuild(m.guild));
        send(player, GuildPackets.getData(m.guild)); // needed for guild chat and invitations from the context menu
        send(player, GuildPackets.getPlayerGuilds(List.of(m)));
        sendToMap(player, GuildPackets.getPlayerGuild(m), false);
    }

    private static void remove(GuildMember m) {
        m.guild.members.remove(m);
        members.remove(m.playerID, m);
        offers.remove(m.playerID);
        Player player = Features.getOnlinePlayer(m.playerID);
        if (player == null) return;
        // a client without the list ignores that it left. The name has to go first or it's restored [00457620]
        send(player, GuildPackets.getOwnGuild(null));
        sendToMap(player, GuildPackets.getPlayerGuildRemoved(m.playerID), true);
    }

    private static boolean isPrintable(String s) {
        return s.chars().allMatch(c -> c >= ' ');
    }

    private static void sendToMap(Player player, EndianWriter w, boolean includeSelf) {
        Map map = player.getMap();
        if (map == null) {
            if (includeSelf) send(player, w);
            return;
        }
        for (Player p : map.getPlayers().values()) {
            if (p != player) send(p, w);
        }
        if (includeSelf) send(player, w);
    }
    // endregion

    // region events

    static void onGameEnter(Player player) {
        synchronized (lock) {
            GuildMember m = members.get(player.getId());
            if (m == null) return;
            send(player, GuildPackets.getOwnGuild(m.guild));
            send(player, GuildPackets.getData(m.guild)); // the client complains about unknown members without it
            refresh(m, player);
            broadcast(m.guild, GuildPackets.getOnline(m, true), m);
        }
    }

    static void onGameLeave(Player player) {
        synchronized (lock) {
            offers.remove(player.getId());
            offers.values().removeIf(o -> o.senderID == player.getId());
            GuildMember m = members.get(player.getId());
            if (m == null) return;
            refresh(m, player);
            broadcast(m.guild, GuildPackets.getOnline(m, false), m);
        }
    }

    /**
     * Guild names above the players in the map
     */
    static void onMapEnter(Player player) {
        if (members.isEmpty()) return;
        synchronized (lock) {
            Map map = player.getMap();
            if (map == null) return;
            List<GuildMember> known = new ArrayList<>();
            for (Player p : map.getPlayers().values()) {
                GuildMember m = members.get(p.getId());
                if (m != null) known.add(m);
            }
            if (!known.isEmpty()) send(player, GuildPackets.getPlayerGuilds(known));
            GuildMember m = members.get(player.getId());
            if (m != null) sendToMap(player, GuildPackets.getPlayerGuild(m), false);
        }
    }

    /**
     * Call after deleting a character; its row in the database is gone already
     */
    public static void onPlayerDeleted(int playerID) {
        synchronized (lock) {
            GuildMember m = members.get(playerID);
            if (m == null) return;
            Guild guild = m.guild;
            if (m.grade == GuildMember.Master) {
                GuildMember successor = GuildTable.getSuccessor(guild);
                if (successor == null) {
                    write(con -> GuildTable.deleteGuild(con, guild)); // if it fails the guild is deleted when loading
                    guilds.remove(guild.name.toLowerCase());
                } else {
                    write(con -> GuildTable.updateMember(con, successor, GuildMember.Master, successor.title));
                    m.grade = GuildMember.Member;
                    successor.grade = GuildMember.Master;
                    broadcast(guild, GuildPackets.getNewMaster(m.name, successor.name), null);
                }
            }
            broadcast(guild, GuildPackets.getLeft(m, false), null);
            remove(m);
        }
    }

    /**
     * Levels and jobs change in several places, so they are compared regularly
     */
    static void refresh() {
        if (members.isEmpty()) return;
        for (Player player : Features.getOnlinePlayers()) {
            synchronized (lock) {
                GuildMember m = getActive(player);
                if (m != null) refresh(m, player);
            }
        }
    }

    private static void refresh(GuildMember m, Player player) {
        int level = player.getLevel() & 0xFF, job = GuildMember.getJob(player);
        if (m.level != level) {
            m.level = level;
            broadcast(m.guild, GuildPackets.getLevel(m), null);
        }
        if (m.job != job) {
            m.job = job;
            broadcast(m.guild, GuildPackets.getJob(m), null);
        }
    }
    // endregion

    // region requests

    static void checkName(Player player, String name) {
        synchronized (lock) {
            int result = !isValidName(name) ? GuildPackets.Error
                    : guilds.containsKey(name.toLowerCase()) ? GuildPackets.NameCheck_InUse : GuildPackets.Ok;
            send(player, GuildPackets.getResult(PacketOperations.Guild_Name_Check, result));
        }
    }

    /**
     * Uses up the Guild Union Stone in the slot
     */
    static void create(Player player, String name, int slot, short itemID) {
        User user = player.getUser();
        if (user == null) return;
        int result;
        // found() saves the player. Others also hold a connection while they wait for PlayerGains, so there could be none left
        synchronized (user) {
            try (Connection con = Trunk.getConnection()) {
                synchronized (PlayerGains.class) {
                    TemplateItem template = ItemFactory.getBaseItem(itemID);
                    result = canCreate(player, name);
                    if (result == GuildPackets.Ok) {
                        Item stone = template == null || template.itemTypeId != Item.Type.Guild_Union_Stone.Id ? null
                                : PlayerItems.takeFrom(player, StorageType.Item, slot, itemID, 1, true);
                        if (stone == null) {
                            result = GuildPackets.Create_NoItem;
                        } else if (!found(con, player, name)) {
                            PlayerItems.give(player, stone);
                            result = GuildPackets.Error;
                        }
                    }
                }
            } catch (SQLException e) { // getting or closing the connection, nothing else throws it
                LOGGER.error("No connection to create a guild", e);
                return;
            }
        }
        if (result != GuildPackets.Ok) send(player, GuildPackets.getResult(PacketOperations.Guild_Create, result));
    }

    /**
     * @return a result of the creation packet
     */
    static int canCreate(Player player, String name) {
        synchronized (lock) {
            if (members.containsKey(player.getId())) return GuildPackets.Create_AlreadyMember;
            if ((player.getLevel() & 0xFF) < RequiredLevel) return GuildPackets.Create_LowLevel;
            return isInGame(player) && isValidName(name) && !guilds.containsKey(name.toLowerCase()) ? GuildPackets.Ok : GuildPackets.Error;
        }
    }

    /**
     * Saves the player in the same transaction, so that the item can't come back. That takes other locks, so this
     * can't hold the one of the guilds; the locks of the user and {@link PlayerGains} keep the result of
     * {@link #canCreate} valid: joining needs an answer of the same user, creating needs the latter
     */
    static boolean found(Connection con, Player player, String name) {
        Guild[] guild = new Guild[1];
        GuildMember[] master = new GuildMember[1];
        if (!write(con, c -> {
            guild[0] = GuildTable.insertGuild(c, name);
            master[0] = new GuildMember(guild[0], player, GuildMember.Master);
            GuildTable.insertMember(c, master[0]);
            player.save(c);
        })) return false;
        synchronized (lock) {
            guilds.put(name.toLowerCase(), guild[0]);
            send(player, GuildPackets.getResult(PacketOperations.Guild_Create, GuildPackets.Ok));
            add(master[0], player);
        }
        LOGGER.info("{} created {}", player, guild[0]);
        return true;
    }

    static void sendData(Player player) {
        synchronized (lock) {
            GuildMember m = getActive(player);
            send(player, m == null ? GuildPackets.getOwnGuild(null) : GuildPackets.getData(m.guild));
        }
    }

    static void invite(Player player, String username) {
        synchronized (lock) {
            GuildMember m = getActive(player);
            if (m == null) return;
            Player target = Features.getOnlinePlayer(username);
            int result;
            if (m.grade < GuildMember.Member || target == player) result = GuildPackets.Error;
            else if (target == null) result = GuildPackets.Invite_NotConnected;
            else if (members.containsKey(target.getId())) result = GuildPackets.Invite_AlreadyMember;
            else if (m.guild.members.size() >= m.guild.getCapacity()) result = GuildPackets.Invite_Full;
            else if (!addOffer(target, m)) result = GuildPackets.Invite_Busy;
            else {
                send(target, GuildPackets.getInvitation(m.name, m.guild.name));
                return;
            }
            send(player, GuildPackets.getResult(PacketOperations.Unk0x00CE, result, target == null ? username : target.getUsername()));
        }
    }

    static void answerInvitation(Player player, boolean accepted, String inviter) {
        synchronized (lock) {
            if (!isInGame(player) || members.containsKey(player.getId())) return;
            GuildMember m = takeOffer(player, inviter);
            if (m == null || m.grade < GuildMember.Member) {
                if (accepted) sendInvitationResult(player, GuildPackets.Error, inviter);
                return;
            }
            Player sender = Features.getOnlinePlayer(m.playerID);
            int result = GuildPackets.Invite_Refused;
            if (accepted) {
                result = m.guild.members.size() >= m.guild.getCapacity() ? GuildPackets.Invite_Full
                        : join(player, m.guild) ? GuildPackets.Ok : GuildPackets.Error;
                if (result != GuildPackets.Ok) sendInvitationResult(player, GuildPackets.Error, inviter);
            }
            if (sender != null) sendInvitationResult(sender, result, player.getUsername());
        }
    }

    private static void sendInvitationResult(Player player, int result, String name) {
        send(player, GuildPackets.getResult(PacketOperations.Unk0x00CE, result, name));
    }

    /**
     * Without an invitation, but not if there are too many members
     */
    static boolean join(Player player, String guildName) {
        synchronized (lock) {
            Guild guild = guilds.get(guildName.toLowerCase());
            return guild != null && isInGame(player) && !members.containsKey(player.getId())
                    && guild.members.size() < guild.getCapacity() && join(player, guild);
        }
    }

    private static boolean join(Player player, Guild guild) {
        GuildMember m = new GuildMember(guild, player, GuildMember.Initiate);
        if (!write(con -> GuildTable.insertMember(con, m))) return false;
        add(m, player);
        broadcast(guild, GuildPackets.getJoined(m), m);
        return true;
    }

    static void changeTitle(Player player, String username, String title) {
        synchronized (lock) {
            GuildMember m = getActive(player);
            if (m == null) return;
            GuildMember target = m.guild.findMember(username);
            String s = title.trim(); // clearing the title sends spaces
            // shown on the buttons for elite members and higher, although string 3148 says assistant master
            boolean ok = m.grade >= GuildMember.Elite && target != null
                    && s.length() < GuildPackets.TitleSize && s.indexOf(' ') < 0 && isPrintable(s)
                    && write(con -> GuildTable.updateMember(con, target, target.grade, s));
            if (ok) {
                target.title = s;
                broadcast(m.guild, GuildPackets.getTitle(target), null);
            }
            send(player, GuildPackets.getResult(PacketOperations.Unk0x00D0, ok ? GuildPackets.Ok : GuildPackets.Failed, username));
        }
    }

    static void leave(Player player) {
        synchronized (lock) {
            GuildMember m = getActive(player);
            if (m == null) return;
            // the client sends the disband request for a master
            if (m.grade == GuildMember.Master || !write(con -> GuildTable.deleteMember(con, m.playerID))) {
                send(player, GuildPackets.getResult(PacketOperations.Unk0x00D2, GuildPackets.Failed));
                return;
            }
            send(player, GuildPackets.getResult(PacketOperations.Unk0x00D2, GuildPackets.Ok));
            broadcast(m.guild, GuildPackets.getLeft(m, false), m);
            remove(m);
        }
    }

    static void expel(Player player, String username) {
        synchronized (lock) {
            GuildMember m = getActive(player);
            if (m == null) return;
            GuildMember target = m.guild.findMember(username);
            boolean ok = m.grade >= GuildMember.Officer && target != null && target.grade < m.grade
                    && write(con -> GuildTable.deleteMember(con, target.playerID));
            if (ok) {
                broadcast(m.guild, GuildPackets.getLeft(target, true), null);
                remove(target);
            }
            send(player, GuildPackets.getResult(PacketOperations.Unk0x00D3, ok ? GuildPackets.Ok : GuildPackets.Failed));
        }
    }

    static void disband(Player player, String guildName) {
        synchronized (lock) {
            GuildMember m = getActive(player);
            if (m == null) return;
            Guild guild = m.guild;
            boolean ok = m.grade == GuildMember.Master && guild.name.equals(guildName)
                    && write(con -> GuildTable.deleteGuild(con, guild));
            send(player, GuildPackets.getResult(PacketOperations.Unk0x00D5, ok ? GuildPackets.Ok : GuildPackets.Failed));
            if (!ok) return;
            LOGGER.info("{} disbanded {}", player, guild);
            broadcast(guild, GuildPackets.getDisbanded(guild), null);
            guilds.remove(guild.name.toLowerCase());
            for (GuildMember member : new ArrayList<>(guild.members)) remove(member);
        }
    }

    static void changeNotice(Player player, String notice) {
        synchronized (lock) {
            GuildMember m = getActive(player);
            // the client checks the same and has no message for a refusal
            if (m == null || m.grade != GuildMember.Master || notice.isEmpty() || notice.length() > GuildPackets.MaxNotice
                    || !isPrintable(notice)) return;
            Guild guild = m.guild;
            if (!write(con -> GuildTable.updateGuild(con, guild, notice, guild.mark, guild.markVersion))) return;
            guild.notice = notice;
            broadcast(guild, GuildPackets.getNotice(guild), null);
        }
    }

    // [00603030]
    static void changeGrade(Player player, boolean promotion, String username) {
        synchronized (lock) {
            GuildMember m = getActive(player);
            if (m == null) return;
            GuildMember target = m.guild.findMember(username);
            boolean ok = false;
            if (m.grade >= GuildMember.Elite && target != null && target != m) {
                int grade = target.grade + (promotion ? 1 : -1);
                ok = target.grade < m.grade && grade >= GuildMember.Initiate && grade < m.grade
                        && write(con -> GuildTable.updateMember(con, target, grade, target.title));
                if (ok) {
                    target.grade = grade;
                    broadcast(m.guild, GuildPackets.getGrade(target), null);
                }
            }
            send(player, GuildPackets.getGradeResult(ok ? GuildPackets.Ok : GuildPackets.Failed, username));
        }
    }

    static void offerTransfer(Player player, String username) {
        synchronized (lock) {
            GuildMember m = getActive(player);
            if (m == null) return;
            GuildMember target = m.guild.findMember(username);
            Player targetPlayer = target == null ? null : Features.getOnlinePlayer(target.playerID);
            int result;
            if (m.grade != GuildMember.Master || target == null || target == m) result = GuildPackets.Error;
            else if (targetPlayer == null || !isSameChannel(player, targetPlayer)) result = GuildPackets.Transfer_OtherChannel;
            else if (!canLead(target)) result = GuildPackets.Failed;
            else if (!addOffer(targetPlayer, m)) result = GuildPackets.Transfer_Refused;
            else {
                send(targetPlayer, GuildPackets.getTransferOffer(m.name));
                return;
            }
            sendTransferResult(player, result, username);
        }
    }

    static void answerTransfer(Player player, boolean accepted, String masterName) {
        synchronized (lock) {
            GuildMember m = getActive(player);
            if (m == null) return;
            GuildMember master = takeOffer(player, masterName);
            if (master == null || master.guild != m.guild || master.grade != GuildMember.Master) {
                if (accepted) sendTransferResult(player, GuildPackets.Error, masterName);
                return;
            }
            Player masterPlayer = Features.getOnlinePlayer(master.playerID);
            int result = GuildPackets.Transfer_Refused;
            if (accepted) {
                result = masterPlayer != null && isSameChannel(player, masterPlayer) && canLead(m) && write(con -> {
                    GuildTable.updateMember(con, master, GuildMember.Member, master.title);
                    GuildTable.updateMember(con, m, GuildMember.Master, m.title);
                }) ? GuildPackets.Ok : GuildPackets.Failed;
                if (result != GuildPackets.Ok) sendTransferResult(player, GuildPackets.Error, masterName);
            }
            if (masterPlayer != null) sendTransferResult(masterPlayer, result, m.name);
            if (result == GuildPackets.Ok) {
                master.grade = GuildMember.Member;
                m.grade = GuildMember.Master;
                broadcast(m.guild, GuildPackets.getNewMaster(master.name, m.name), null);
            }
        }
    }

    // [005068D0]
    private static boolean canLead(GuildMember m) {
        return m.level >= RequiredLevel && m.guild.members.size() <= Guild.getCapacity(m.level);
    }

    private static boolean isSameChannel(Player a, Player b) {
        User u = a.getUser(), v = b.getUser();
        return u != null && v != null && u.getChannel() == v.getChannel();
    }

    private static void sendTransferResult(Player player, int result, String name) {
        send(player, GuildPackets.getResult(PacketOperations.Unk0x00DB, result, name));
    }

    static void changeMark(Player player, byte[] mark) {
        synchronized (lock) {
            GuildMember m = getActive(player);
            boolean ok = m != null && m.grade == GuildMember.Master && isMark(mark);
            if (ok) {
                Guild guild = m.guild;
                int version = guild.markVersion % Byte.MAX_VALUE + 1; // one of the packets reads a signed byte
                ok = write(con -> GuildTable.updateGuild(con, guild, guild.notice, mark, version));
                if (ok) {
                    guild.mark = mark;
                    guild.markVersion = version;
                }
            }
            // the client shows its own copy after this
            send(player, GuildPackets.getResult(PacketOperations.Unk0x00DD, ok ? 1 : 0));
            if (ok && publishMarks) {
                for (GuildMember member : m.guild.members) {
                    Player p = Features.getOnlinePlayer(member.playerID);
                    if (p == null || p == player) continue;
                    send(p, GuildPackets.getPlayerGuilds(List.of(member)));
                    sendToMap(p, GuildPackets.getPlayerGuild(member), false);
                }
                sendToMap(player, GuildPackets.getPlayerGuild(m), false);
            }
        }
    }

    // [00403270]
    private static boolean isMark(byte[] mark) {
        if (mark.length == 0 || mark.length > MaxMarkUpload) return false;
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(mark);
            int length = inflater.inflate(new byte[MarkSize + 1]);
            return length == MarkSize && inflater.finished();
        } catch (DataFormatException e) {
            return false;
        } finally {
            inflater.end();
        }
    }

    /**
     * @param usernames up to ten receivers, the client sends the text again for every ten members who are online; none
     *                  if it doesn't know the members
     */
    static void chat(Player player, String text, Collection<String> usernames) {
        synchronized (lock) {
            GuildMember m = getActive(player);
            if (m == null || text.isEmpty() || !isPrintable(text)) return;
            // the client puts the name in front of the message
            if (!text.startsWith(m.name + " : ")) text = m.name + " : " + text;
            if (text.length() > GuildPackets.MaxChat) text = text.substring(0, GuildPackets.MaxChat);
            EndianWriter w = GuildPackets.getChat(text);
            for (GuildMember member : m.guild.members) {
                if (member != m && (usernames.isEmpty() || usernames.contains(member.name))) send(member, w);
            }
        }
    }

    static void sendMemberInfo(Player player, String username) {
        synchronized (lock) {
            GuildMember m = getActive(player);
            GuildMember target = m == null ? null : m.guild.findMember(username);
            Player p = target == null ? null : Features.getOnlinePlayer(target.playerID);
            User user = p == null ? null : p.getUser();
            if (user == null || user.getChannel() == null) return; // the client has nothing for this
            send(player, GuildPackets.getMemberInfo(user.getChannel().getId(), target.job, p.getMapId()));
        }
    }
    // endregion

    static String describe(Player player) {
        synchronized (lock) {
            GuildMember m = members.get(player.getId());
            if (m == null) return "Not in a guild";
            StringBuilder s = new StringBuilder(m.guild.name).append(", ").append(m.guild.members.size()).append(" of ").append(m.guild.getCapacity());
            for (GuildMember member : m.guild.members) {
                s.append('\n').append(member).append(isOnline(member) ? " online" : " offline");
            }
            return s.toString();
        }
    }
}
