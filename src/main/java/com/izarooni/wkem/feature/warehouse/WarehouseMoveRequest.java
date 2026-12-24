package com.izarooni.wkem.feature.warehouse;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;

// [00537E50]
public class WarehouseMoveRequest extends WarehouseRequest {

    private int source;
    private short itemID;
    private int destination;

    @Override
    public String toString() {
        return String.format("WarehouseMove{source=%d, itemID=%d, destination=%d}", source, itemID, destination);
    }

    @Override
    public boolean process(EndianReader reader) {
        // 4 bytes, the npc isn't sent
        source = reader.readByte() & 0xFF; // 0
        itemID = reader.readShort(); // 1
        destination = reader.readByte() & 0xFF; // 3
        return true;
    }

    @Override
    EndianWriter handle(Player player, Warehouse warehouse) {
        if (!warehouse.move(source, itemID, destination)) return null;
        return WarehousePackets.getMove(warehouse, source, destination);
    }

    @Override
    EndianWriter getFailed() {
        return WarehousePackets.getMoveFailed();
    }
}
