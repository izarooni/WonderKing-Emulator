package com.izarooni.wkem.feature.jobs;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.DynamicStats;
import com.izarooni.wkem.life.meta.Stat;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

public class JobsPacketCreator {

    private JobsPacketCreator() {
    }

    /**
     * @param gained shown as a message unless zero
     */
    // [00440AC0]
    public static EndianWriter getExpLevel(Player player, int gained, int bonus) {
        EndianWriter w = new EndianWriter(14);
        w.writeShort(PacketOperations.PlayerExpLevel.Id);
        w.writeShort(player.getLevel()); // 0
        w.writeInt(gained); // 2
        w.writeFloat(ExpTable.getPercent(player)); // 6
        w.writeShort(bonus); // 10 - bonus percentage included in the gained amount, shown as a message unless zero
        return w;
    }

    // [00449060]
    public static EndianWriter getLevelUpEffect(Player player) {
        EndianWriter w = new EndianWriter(4);
        w.writeShort(PacketOperations.LevelUpEffect.Id);
        w.writeShort(player.getId());
        return w;
    }

    // [00448BA0]
    public static EndianWriter getHpMp(Player player) {
        EndianWriter w = new EndianWriter(8);
        w.writeShort(PacketOperations.PlayerUpdateHpMp.Id);
        w.writeShort(DynamicStats.limit(player.getHp())); // 0
        w.writeShort(DynamicStats.limit(player.getMp())); // 2
        w.writeShort(StatFormula.MaxFuel); // 4
        return w;
    }

    /**
     * Also unlocks the buttons of the stat window. The client doesn't read the rest unless the result is 0
     */
    // [004C3C50]
    public static EndianWriter getStatPointResult(int result, Stat stat, int value, int remaining) {
        EndianWriter w = new EndianWriter(8);
        w.writeShort(PacketOperations.Unk0x0043.Id);
        w.write(result); // 0
        w.write(stat == null ? 0 : stat.ordinal()); // 1
        w.writeShort(DynamicStats.limit(value)); // 2
        w.writeShort(DynamicStats.limit(remaining)); // 4
        return w;
    }

    /**
     * Stage 1 opens a window with two jobs. The client answers 2 and 3 by itself with the only possible job
     */
    // [004C6290]
    public static EndianWriter getJobChangeOffer(int stage) {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(PacketOperations.JobChangeIdRequest.Id);
        w.write(stage);
        return w;
    }

    public static final int JobChange_Ok = 0;
    public static final int JobChange_AlreadyChanged = 1;
    public static final int JobChange_IncorrectJob = 2;
    public static final int JobChange_Error = 3;

    // [004C6350]
    public static EndianWriter getJobChangeResult(int result) {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(PacketOperations.JobChangeId.Id);
        w.write(result);
        return w;
    }

    /**
     * Makes the client answer with its current stats, see {@link StatReportRequest}
     */
    // [004D02B0]
    public static EndianWriter getStatReportRequest() {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(PacketOperations.CharacterInfoToServer.Id);
        w.write(1);
        return w;
    }
}
