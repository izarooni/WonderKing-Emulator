package com.izarooni.wkem.feature.trade;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Puts an item or money into the trade window
 */
// [00521CB0] [0051FFB0]
public class TradeOfferRequest extends PacketRequest {

    private int playerID, slot, inventory, inventorySlot, quantity;
    private short itemID;

    @Override
    public boolean process(EndianReader reader) {
        if (reader.available() < 7) return false;
        playerID = reader.readShort() & 0xFFFF; // 0
        slot = reader.readByte() & 0xFF; // 2
        if (slot == TradeOffer.ZedSlot) {
            quantity = reader.readInt(); // 3
            return true;
        }
        if (reader.available() < 6) return false;
        inventory = reader.readByte(); // 3 - 0: equip, 1: item
        inventorySlot = reader.readByte() & 0xFF; // 4
        itemID = reader.readShort(); // 5
        quantity = reader.readShort() & 0xFFFF; // 7
        // 9 - 11 bytes of item stats, which can't be trusted
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null || player.getId() != playerID) return;
        if (slot == TradeOffer.ZedSlot) Trades.offerZed(player, quantity);
        else Trades.offerItem(player, slot, inventory, inventorySlot, itemID, quantity);
    }
}
