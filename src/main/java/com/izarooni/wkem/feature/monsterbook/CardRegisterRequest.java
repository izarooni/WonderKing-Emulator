package com.izarooni.wkem.feature.monsterbook;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

import java.util.Collections;

/**
 * Sent when a card is used in the bag, and by the client itself for each card it receives through packet 49 [00448310]
 */
public class CardRegisterRequest extends PacketRequest {

    private byte book;
    private short itemID;

    @Override // [005B56E0]
    public boolean process(EndianReader reader) {
        if (getUser().getPlayer() == null || reader.available() < 5) return false;
        book = reader.readByte(); // 1 - other items, 2 - cash
        reader.readByte(); // bag slot; any card of the same item will do
        itemID = reader.readShort();
        reader.readByte(); // index of the card in its collection
        return true;
    }

    @Override
    public void run() {
        User user = getUser();
        Player player = user.getPlayer();

        if (MonsterBook.getBook(player).isEcho(itemID)) return;
        int result = MonsterBook.register(player, book, itemID);
        user.sendPacket(MonsterBookPackets.getRegisterResult(result));
        if (result == MonsterBookPackets.SUCCESS) {
            // the client doesn't count the card by itself. this updates the page in case it's open
            CardCollection c = MonsterBook.getCollectionOfCard(itemID);
            user.sendPacket(MonsterBookPackets.getCardList(book - 1, MonsterBook.getBook(player), Collections.singleton(c)));
        }
    }
}
