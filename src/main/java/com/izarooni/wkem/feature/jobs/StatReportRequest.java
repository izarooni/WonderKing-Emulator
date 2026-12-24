package com.izarooni.wkem.feature.jobs;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;

/**
 * The stats the client currently has, in the layout of the stat packet, plus one byte about running processes.
 * Compares them with the server's to find wrong fields. [004D02B0]
 */
public class StatReportRequest extends PacketRequest {

    static final int Size = 120;
    private byte[] stats;

    @Override
    public boolean process(EndianReader reader) {
        if (reader.available() < Size) return false;
        stats = reader.read(Size);
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null) return;
        EndianWriter w = new EndianWriter(Size);
        player.encodeBasicStats(w);
        player.encodeStats(w);
        String diff = compare(w.array(), stats);
        getLogger().info("{} stat report: {}", player, diff.isEmpty() ? "matches" : diff);
    }

    static String compare(byte[] server, byte[] client) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Size; i += 2) {
            int a = server[i] & 0xFF | (server[i + 1] & 0xFF) << 8, b = client[i] & 0xFF | (client[i + 1] & 0xFF) << 8;
            if (a != b) sb.append(String.format("[offset %d: server %d, client %d] ", i, a, b));
        }
        return sb.toString().trim();
    }
}
