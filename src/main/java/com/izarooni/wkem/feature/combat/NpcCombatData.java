package com.izarooni.wkem.feature.combat;

import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.packet.accessor.EndianReader;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.HashMap;

/**
 * The part of basenpcstatdata.dat that is only needed for combat
 */
public class NpcCombatData {

    static final int TypeBreakable = 7;
    private static final int TypeUntouchable = 11;
    private static final int HeaderSize = 9;
    private static final int RecordSize = 792;

    private static HashMap<Integer, NpcCombatData> npcs = new HashMap<>();

    int id;
    int type;
    int protection; // 2: can't be hit [00443FF0]
    int weakness; // most damage that a negative elemental resistance adds [00444090]

    static NpcCombatData get(int id) {
        return npcs.get(id);
    }

    public static int size() {
        return npcs.size();
    }

    public static void load() throws IOException {
        byte[] data;
        try (FileInputStream fin = DataReader.openFile(new File("value", "basenpcstatdata.dat"))) {
            data = fin.readAllBytes();
        }
        EndianReader reader = new EndianReader(data);
        int count = reader.readInt(5);
        HashMap<Integer, NpcCombatData> loaded = new HashMap<>(count * 2);
        for (int i = 0; i < count; i++) {
            int offset = HeaderSize + i * RecordSize;
            NpcCombatData npc = new NpcCombatData();
            npc.id = reader.readInt(offset + 4);
            npc.type = reader.readInt(offset + 8);
            for (int j = 0; j < 4; j++) npc.weakness = Math.max(npc.weakness, -reader.readInt(offset + 100 + j * 4));
            npc.protection = reader.readInt(offset + 724);
            loaded.put(npc.id, npc);
        }
        npcs = loaded;
    }

    // [00443FF0]
    boolean isAttackable() {
        return type != TypeUntouchable && protection != 2 && id != 194;
    }
}
