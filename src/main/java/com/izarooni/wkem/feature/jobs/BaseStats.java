package com.izarooni.wkem.feature.jobs;

import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.packet.accessor.EndianReader;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * basecharacterstatdata.dat, 428 byte records [00411C40]
 */
public class BaseStats {

    private static final int RecordSize = 428;
    private static Map<Integer, short[]> stats;

    private BaseStats() {
    }

    static void load() throws IOException {
        Map<Integer, short[]> loaded = new HashMap<>();
        try (FileInputStream in = DataReader.openFile(new File("value", "basecharacterstatdata.dat"))) {
            EndianReader r = new EndianReader(in.readAllBytes());
            r.seek(5);
            int count = r.readInt();
            for (int i = 0; i < count; i++) {
                r.seek(9 + i * RecordSize);
                int job = r.readInt(); // 0
                r.skip(12);
                short[] s = new short[6];
                for (int j = 0; j < s.length; j++) {
                    s[j] = (short) r.readInt(); // 16 - str, dex, int, vit, luk, wis
                }
                loaded.put(job, s);
            }
        }
        stats = loaded;
    }

    /**
     * @param job first job, 1 to 4. The records of later jobs are empty
     * @return stats of a new character indexed by {@link com.izarooni.wkem.life.meta.Stat}
     */
    public static synchronized short[] get(int job) {
        if (stats == null) {
            try {
                load();
            } catch (IOException e) {
                throw new IllegalStateException("unable to load character stat data", e);
            }
        }
        short[] s = job < 1 || job > 4 ? null : stats.get(job);
        return s == null ? new short[6] : s.clone();
    }
}
