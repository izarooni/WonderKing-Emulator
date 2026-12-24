package com.izarooni.wkem.feature.warehouse;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;

// [00538990]
public class WarehouseMoneyRequest extends WarehouseRequest {

    private byte operation;
    private int amount;

    @Override
    public String toString() {
        return String.format("WarehouseMoney{operation=%d, amount=%d}", operation, amount);
    }

    @Override
    public boolean process(EndianReader reader) {
        // 9 bytes
        operation = reader.readByte(); // 0 - 0: withdraw, 1: deposit
        amount = reader.readInt(); // 1
        readNpc(reader); // 5
        return true;
    }

    @Override
    EndianWriter handle(Player player, Warehouse warehouse) {
        boolean ok = operation == 0 ? warehouse.withdrawMoney(player, amount)
                : operation == 1 && warehouse.depositMoney(player, amount);
        return ok ? WarehousePackets.getMoney(player, warehouse) : null;
    }

    @Override
    EndianWriter getFailed() {
        return WarehousePackets.getMoneyFailed();
    }
}
