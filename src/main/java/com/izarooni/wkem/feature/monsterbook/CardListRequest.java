package com.izarooni.wkem.feature.monsterbook;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

import java.util.LinkedHashSet;

/**
 * Sent each time a page of the book is shown
 */
public class CardListRequest extends PacketRequest {

    private int book;
    private final LinkedHashSet<CardCollection> collections = new LinkedHashSet<>();

    @Override // [005B87E0] normal, [005B9FE0] cash
    public boolean process(EndianReader reader) {
        if (getUser().getPlayer() == null || reader.available() < 13) return false;
        book = reader.readByte() + 1; // here the tabs start at 0
        for (int i = 0; i < MonsterBookPackets.MAX_LIST_SIZE; i++) {
            CardCollection c = MonsterBook.getCollection(reader.readShort() & 0xFFFF); // 0 when the page has fewer
            if (c != null && c.getBook() == book) collections.add(c);
        }
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        getUser().sendPacket(MonsterBookPackets.getCardList(book - 1, MonsterBook.getBook(player), collections));
    }
}
