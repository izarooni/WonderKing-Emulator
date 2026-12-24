package com.izarooni.wkem.feature.jobs;

import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.DynamicStats;
import com.izarooni.wkem.life.meta.Stat;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Levels, stats and job changes
 */
public class JobsFeature implements Feature {

    // string 2025: "Go meet NPC 'Automan' in Francis Town for the first advancement when you reach level 30!"
    private static final int Automan = 44;

    // the stage each player was offered
    private static final Map<Player, Integer> offers = Collections.synchronizedMap(new WeakHashMap<>());

    @Override
    public void init() throws Exception {
        BaseStats.load();
        ItemStats.load();

        PacketOperations.Unk0x0043.handler = StatPointRequest.class; // 67
        PacketOperations.Job_Change_ID.handler = JobChangeRequest.class; // 143
        PacketOperations.Character_Info_To_Server.handler = StatReportRequest.class; // 425

        Commands.register("level", "<1-" + ExpTable.MaxLevel + ">", (player, args) -> {
            int level = Integer.parseInt(args[0]);
            if (level < 1 || level > ExpTable.MaxLevel) return "Level must be 1 to " + ExpTable.MaxLevel;
            Progress.setLevel(player, level);
            return "Level " + player.getLevel();
        });
        Commands.register("exp", "<amount>", (player, args) -> {
            Progress.gainExp(player, Long.parseLong(args[0]));
            return String.format("Level %d, %d / %d", player.getLevel(), player.getExp(), ExpTable.getRequired(player.getLevel()));
        });
        Commands.register("jobup", "offers the next job change, ignoring the level", (player, args) ->
                offerJobChange(player, true) ? "Offered" : "No job change left");
        // the client keeps every message that contains /statp for itself, see DevCommandRequest
        Commands.register("setstatpoints", "<amount>", (player, args) -> {
            synchronized (player) {
                player.setStatPoints(DynamicStats.limit(Integer.parseInt(args[0])));
                Progress.refresh(player);
            }
            return "Stat points " + player.getStatPoints();
        });
        Commands.register("resetstats", "", (player, args) -> Progress.resetStats(player) ? "Reset" : "Nothing to reset");
        Commands.register("stats", "", (player, args) -> describe(player));
        Commands.register("statcheck", "compares the client's stats with the server's in the log", (player, args) -> {
            player.getUser().sendPacket(JobsPacketCreator.getStatReportRequest());
            return "Requested, see the server log";
        });
    }

    @Override
    public String[] migrations() {
        return new String[]{"db/jobs.sql"};
    }

    @Override
    public void load(Connection con, Player player) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("select * from player_jobs where player_id = ?")) {
            ps.setInt(1, player.getId());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    player.setJob2(rs.getByte("job2"));
                    player.setJob3(rs.getByte("job3"));
                    player.setJob4(rs.getByte("job4"));
                    player.setStatPoints(rs.getInt("stat_points"));
                    // logging in dead is untested, so characters that left while dead get 1 HP
                    player.setHp(Math.max(1, rs.getInt("hp")));
                    player.setMp(rs.getInt("mp"));
                    player.recalculate();
                } else {
                    // character from before this table existed
                    player.setStatPoints(Progress.getUnspentStatPoints(player));
                    player.recalculate();
                    player.setHp(player.getMaxHp());
                    player.setMp(player.getMaxMp());
                }
            }
        }
    }

    @Override
    public void save(Connection con, Player player) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("merge into player_jobs " +
                "(player_id, job2, job3, job4, stat_points, hp, mp) key (player_id) values (?, ?, ?, ?, ?, ?, ?)");
             // Player.save wrote these without the lock, a level up since then would be saved only by half
             PreparedStatement ps2 = con.prepareStatement("update players set exp = ?, level = ?, job = ?, str = ?, dex = ?, " +
                     "`int` = ?, luk = ?, vitality = ?, wisdom = ? where id = ?")) {
            synchronized (player) {
                ps.setInt(1, player.getId());
                ps.setByte(2, player.getJob2());
                ps.setByte(3, player.getJob3());
                ps.setByte(4, player.getJob4());
                ps.setInt(5, player.getStatPoints());
                ps.setInt(6, player.getHp());
                ps.setInt(7, player.getMp());

                ps2.setLong(1, player.getExp());
                ps2.setShort(2, player.getLevel());
                ps2.setByte(3, player.getJob());
                ps2.setShort(4, player.getStr());
                ps2.setShort(5, player.getDex());
                ps2.setShort(6, player.getInt());
                ps2.setShort(7, player.getLuk());
                ps2.setShort(8, player.getVitality());
                ps2.setShort(9, player.getWisdom());
                ps2.setInt(10, player.getId());
            }
            ps.executeUpdate();
            ps2.executeUpdate();
        }
    }

    /**
     * Call after answering a talk request, with the npc the player really talked to.
     * Which npc gives the second advancement is unknown, so Automan gives both
     *
     * @return true if a job change was offered
     */
    public static boolean onNpcTalk(Player player, Npc npc) {
        return npc != null && npc.getTemplate().id == Automan && offerJobChange(player, false);
    }

    /**
     * Lets the player do their next job change once
     *
     * @param force ignore the required level
     * @return false if there is no job change left or the level is too low
     */
    public static boolean offerJobChange(Player player, boolean force) {
        int stage = Jobs.getNextStage(player);
        int level = Jobs.getRequiredLevel(stage);
        if (stage == 0 || !force && (level < 0 || player.getLevel() < level)) return false;
        offers.put(player, stage);
        player.getUser().sendPacket(JobsPacketCreator.getJobChangeOffer(stage));
        return true;
    }

    /**
     * @return the offered stage, which can't be used again, or 0
     */
    static int takeOffer(Player player) {
        Integer stage = offers.remove(player);
        return stage == null ? 0 : stage;
    }

    private static String describe(Player p) {
        DynamicStats d = p.getDynamicStats();
        StringBuilder sb = new StringBuilder();
        for (int job : new int[]{p.getJob(), p.getJob2(), p.getJob3(), p.getJob4()}) {
            if (job != 0) sb.append(Jobs.getName(job)).append(' ');
        }
        for (Stat s : Stat.values()) sb.append(s).append(' ').append(d.getStat(s)).append(", ");
        return sb.append(String.format("HP %d/%d, MP %d/%d, attack %d-%d, range %d-%d, magic %d, defense %d, hit %d, evasion %d, critical %d",
                p.getHp(), p.getMaxHp(), p.getMp(), p.getMaxMp(), d.getMinWeaponAttack(), d.getMaxWeaponAttack(),
                d.getMinRangeAttack(), d.getMaxRangeAttack(), d.getMagicAttack(), d.getPDD(), d.getHitRate(),
                d.getEvasion(), d.getCritical())).toString();
    }
}
