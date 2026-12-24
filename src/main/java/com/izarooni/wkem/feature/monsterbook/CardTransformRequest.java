package com.izarooni.wkem.feature.monsterbook;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Use a complete set of cards to turn into the monster
 */
public class CardTransformRequest extends PacketRequest {

    private int collectionID;

    @Override // [005B6710]
    public boolean process(EndianReader reader) {
        Player player = getUser().getPlayer();
        if (player == null || player.getMap() == null || reader.available() < 4) return false;
        collectionID = reader.readShort() & 0xFFFF;
        // the cost and slot are also sent, but both are known from the collection
        return true;
    }

    @Override
    public void run() {
        User user = getUser();
        Player player = user.getPlayer();
        CardCollection c = MonsterBook.getCollection(collectionID);

        int result = MonsterBook.useCards(player, c);
        user.sendPacket(MonsterBookPackets.getTransformResult(result, c));
        if (result == MonsterBookPackets.SUCCESS) {
            MonsterBook.transformEffect.accept(player, c);
        }
    }
}
