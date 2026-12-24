package com.izarooni.wkem.feature.monsterbook;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Turn a card of the book back into an item
 */
public class CardWithdrawRequest extends PacketRequest {

    private int collectionID;
    private short itemID;

    @Override // [005B7D10]
    public boolean process(EndianReader reader) {
        if (getUser().getPlayer() == null || reader.available() < 6) return false;
        collectionID = reader.readShort() & 0xFFFF;
        itemID = reader.readShort();
        // the slot and card index are also sent, but both are known from the collection
        return true;
    }

    @Override
    public void run() {
        CardCollection c = MonsterBook.getCollection(collectionID);
        int result = MonsterBook.withdraw(getUser().getPlayer(), c, itemID);
        if (result == MonsterBookPackets.SUCCESS) MonsterBook.getBook(getUser().getPlayer()).expectEcho(itemID);
        int slot = c == null ? 0 : c.getSlot(), cardIndex = c == null ? 0 : Math.max(0, c.indexOf(itemID));
        getUser().sendPacket(MonsterBookPackets.getWithdrawResult(result, slot, cardIndex));
    }
}
