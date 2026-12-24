package com.izarooni.wkem.life;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.client.meta.QuestMission;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.inventory.StorageTable;
import com.izarooni.wkem.feature.jobs.StatFormula;
import com.izarooni.wkem.feature.skills.SkillPacketCreator;
import com.izarooni.wkem.feature.skills.Skills;
import com.izarooni.wkem.life.meta.DynamicStats;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.util.Vector2D;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.EnumMap;
import java.util.HashSet;

/**
 * @author izarooni
 */
public class Player extends Entity {

    private transient User user;
    private int id;
    private String username;
    private long exp;
    private short hair, eyes;
    private short str, dex, $int, luk;
    private short vitality, wisdom;
    private int mapId;
    private int zed;
    private int attraction;
    private byte loginPosition;
    private short level;
    private byte job, job2, job3, job4;
    private int statPoints;
    private byte gender;
    private EnumMap<StorageType, Storage> storage;
    private EnumMap<QuestMission.Status, HashSet<QuestMission>> quests;
    private transient Map map;
    private transient volatile boolean inGame;
    private transient DynamicStats dynamicStats;

    public Player() {
        setLevel((short) 1);
        setHp(50);
        setMaxHp(50);
        setMp(50);
        setMaxMp(50);
        setMapId(301);
        setLocation(new Vector2D(113, 0));
        storage = new EnumMap<>(StorageType.class);
        for (StorageType s : StorageType.values()) {
            storage.put(s, new Storage(s, (short) 20, (byte) 1));
        }
        quests = new EnumMap<>(QuestMission.Status.class);
        for (QuestMission.Status s : QuestMission.Status.values()) {
            quests.put(s, new HashSet<>());
        }
        setDynamicStats(new DynamicStats());
    }

    @Override
    public String toString() {
        return String.format("Player{id=%d, username='%s'}", id, username);
    }

    /**
     * From entering the game until the player quits or disconnects. Their channel still has them after that, until they
     * are saved
     */
    public boolean isInGame() {
        return inGame;
    }

    /**
     * Only for {@link Features}
     */
    public void setInGame(boolean inGame) {
        this.inGame = inGame;
    }

    @Override
    public synchronized void dispose() { // not while entering a map
        if (map != null) {
            map.removeEntity(this);
        }
    }

    /**
     * 160 bytes
     */
    @Override
    public void encode(EndianWriter w) {
        w.writeShort(getObjectID());
        w.writeShort(id);
        w.writeAsciiString(username, 20);
        w.write(job);
        w.write(gender);
        w.writeShort(getLocation().getX());
        w.writeShort(getLocation().getY());
        getStorage().get(StorageType.Equipped).encodeItemIDs(w, 20);
        getStorage().get(StorageType.EquippedCash).encodeItemIDs(w, 20);
        w.writeFloat(getDynamicStats().getWalkSpeed()); // 110
        w.writeFloat(getDynamicStats().getJumpSpeed()); // 114
        SkillPacketCreator.encodeBuffs(w, this); // 118
    }

    /**
     * 12 bytes, equipment included
     */
    public void encodeBasicStats(EndianWriter w) {
        getDynamicStats().encodeStats(w);
    }

    /**
     * 108 bytes, always sent after the 12 bytes of basic stats; offsets include those [004C3330]
     */
    public void encodeStats(EndianWriter w) {
        DynamicStats d = getDynamicStats();
        w.writeShort(DynamicStats.limit(getHp())); // 12
        w.writeShort(DynamicStats.limit(getMp())); // 14
        w.writeShort(DynamicStats.limit(getMaxHp())); // 16
        w.writeShort(DynamicStats.limit(getMaxMp())); // 18
        w.writeShort(StatFormula.MaxFuel); // 20
        d.encodeAttack(w); // 22
        w.writeShort(10); // 36 - stored but never used by the client
        d.encodeMinDamage(w); // 38
        d.encodeElements(w); // 46
        w.writeFloat(d.getWalkSpeed()); // 62
        w.writeFloat(d.getJumpSpeed()); // 66
        w.writeShort(DynamicStats.limit(d.getCritical())); // 70
        w.writeShort(DynamicStats.limit(statPoints)); // 72
        w.writeShort(DynamicStats.limit(getSkillPoints())); // 74
        w.writeShort(DynamicStats.limit(d.getMagicAttack())); // 76
        d.encodeBonuses(w); // 78
        w.writeInt(0); // 116 - dword_A9362C, unknown
    }

    /**
     * Must be called after anything that changes level, stats or equipment
     */
    public synchronized void recalculate() {
        DynamicStats d = StatFormula.calculate(this);
        setDynamicStats(d);
        setMaxHp(DynamicStats.limit(Math.max(1, d.getMaxHp())));
        setMaxMp(DynamicStats.limit(d.getMaxMp()));
        if (getHp() > getMaxHp()) setHp(getMaxHp());
        if (getMp() > getMaxMp()) setMp(getMaxMp());
    }

    public void load(Connection con, ResultSet r) throws SQLException {
        id = r.getInt("id");
        username = r.getString("username");
        exp = r.getLong("exp");
        hair = r.getShort("hair");
        eyes = r.getShort("eyes");
        str = r.getShort("str");
        dex = r.getShort("dex");
        $int = r.getShort("int");
        luk = r.getShort("luk");
        vitality = r.getShort("vitality");
        wisdom = r.getShort("wisdom");
        mapId = r.getInt("map_id");
        zed = r.getInt("money");
        attraction = r.getInt("attraction");
        level = r.getShort("level");
        job = r.getByte("job");
        gender = r.getByte("gender");

        StorageTable.load(con, this);
        Features.load(con, this);
    }

    public void save(Connection con) throws SQLException {
        saveTogether(con, this);
    }

    /**
     * Writes all of the players or none, for changes that move something from one to another
     */
    public static void saveTogether(Connection con, Player... players) throws SQLException {
        // items and money must not change, nor move to the storage of a feature, while they are written
        synchronized (PlayerGains.class) {
            // a partial save could lose or duplicate items
            boolean autoCommit = con.getAutoCommit();
            if (autoCommit) con.setAutoCommit(false);
            try {
                for (Player player : players) player.saveAll(con);
                con.commit();
            } catch (SQLException | RuntimeException e) {
                if (autoCommit) con.rollback();
                throw e;
            } finally {
                if (autoCommit) con.setAutoCommit(true);
            }
        }
    }

    private void saveAll(Connection con) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("update players\n" +
                "set username   = ?,\n" +
                "    exp        = ?,\n" +
                "    hair       = ?,\n" +
                "    eyes       = ?,\n" +
                "    str        = ?,\n" +
                "    dex        = ?,\n" +
                "    `int`      = ?,\n" +
                "    luk        = ?,\n" +
                "    vitality   = ?,\n" +
                "    wisdom     = ?,\n" +
                "    map_id     = ?,\n" +
                "    money      = ?,\n" +
                "    attraction = ?,\n" +
                "    level      = ?,\n" +
                "    job        = ?,\n" +
                "    gender     = ?,\n" +
                "    login_position = ?\n" +
                "where id = ?")) {
            ps.setString(1, getUsername());
            ps.setLong(2, getExp());
            ps.setShort(3, getHair());
            ps.setShort(4, getEyes());
            ps.setShort(5, getStr());
            ps.setShort(6, getDex());
            ps.setShort(7, getInt());
            ps.setShort(8, getLuk());
            ps.setShort(9, getVitality());
            ps.setShort(10, getWisdom());
            ps.setInt(11, getMapId());
            ps.setInt(12, getZed());
            ps.setInt(13, getAttraction());
            ps.setShort(14, getLevel());
            ps.setByte(15, getJob());
            ps.setByte(16, getGender());
            ps.setByte(17, getLoginPosition());
            ps.setInt(18, getId());
            ps.executeUpdate();
        }
        StorageTable.save(con, this);
        Features.save(con, this);
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public int getId() {
        return id;
    }

    public void setId(int id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public long getExp() {
        return exp;
    }

    public void setExp(long exp) {
        this.exp = exp;
    }

    public short getHair() {
        return hair;
    }

    public void setHair(short hair) {
        this.hair = hair;
    }

    public short getEyes() {
        return eyes;
    }

    public void setEyes(short eyes) {
        this.eyes = eyes;
    }

    public short getStr() {
        return str;
    }

    public void setStr(short str) {
        this.str = str;
    }

    public short getDex() {
        return dex;
    }

    public void setDex(short dex) {
        this.dex = dex;
    }

    public short getInt() {
        return $int;
    }

    public void setInt(short $int) {
        this.$int = $int;
    }

    public short getLuk() {
        return luk;
    }

    public void setLuk(short luk) {
        this.luk = luk;
    }

    public short getVitality() {
        return vitality;
    }

    public void setVitality(short vitality) {
        this.vitality = vitality;
    }

    public short getWisdom() {
        return wisdom;
    }

    public void setWisdom(short wisdom) {
        this.wisdom = wisdom;
    }

    public int getMapId() {
        return mapId;
    }

    public void setMapId(int mapId) {
        this.mapId = mapId;
    }

    public int getZed() {
        return zed;
    }

    public void setZed(int zed) {
        this.zed = zed;
    }

    public int getAttraction() {
        return attraction;
    }

    public void setAttraction(int attraction) {
        this.attraction = attraction;
    }

    public byte getLoginPosition() {
        return loginPosition;
    }

    public void setLoginPosition(byte loginPosition) {
        this.loginPosition = loginPosition;
    }

    public short getLevel() {
        return level;
    }

    public void setLevel(short level) {
        this.level = level;
    }

    public byte getJob() {
        return job;
    }

    public void setJob(byte job) {
        this.job = job;
    }

    public byte getJob2() {
        return job2;
    }

    public void setJob2(byte job2) {
        this.job2 = job2;
    }

    public byte getJob3() {
        return job3;
    }

    public void setJob3(byte job3) {
        this.job3 = job3;
    }

    public byte getJob4() {
        return job4;
    }

    public void setJob4(byte job4) {
        this.job4 = job4;
    }

    public int getStatPoints() {
        return statPoints;
    }

    public void setStatPoints(int statPoints) {
        this.statPoints = statPoints;
    }

    public int getSkillPoints() {
        return Skills.getSkillPoints(this);
    }

    public byte getGender() {
        return gender;
    }

    public void setGender(byte gender) {
        this.gender = gender;
    }

    public EnumMap<StorageType, Storage> getStorage() {
        return storage;
    }

    public EnumMap<QuestMission.Status, HashSet<QuestMission>> getQuests() {
        return quests;
    }

    public Map getMap() {
        return map;
    }

    public void setMap(Map map) {
        this.map = map;
    }

    public DynamicStats getDynamicStats() {
        return dynamicStats;
    }

    public void setDynamicStats(DynamicStats dynamicStats) {
        this.dynamicStats = dynamicStats;
    }
}
