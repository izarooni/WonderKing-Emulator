package com.izarooni.wkem.feature.monsterbook;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Physics;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Every result other than those listed shows "Monster Book: Common Error"
 */
public class MonsterBookPackets {

    public static final int SUCCESS = 0;
    public static final int COMMON_ERROR = 255;

    // [004CEDC0]
    public static final int REGISTER_FAILED = 1;
    public static final int REGISTER_NOT_A_CARD = 2;

    // [004D48D0] [004CEF90]
    public static final int NOT_ENOUGH_CARDS = 1;
    public static final int NO_CARDS = 2;

    // [004CEF90]
    public static final int BAG_FULL = 4;

    /**
     * The client copies them to a buffer of 72 bytes without checking the count [004CEE60]
     */
    public static final int MAX_LIST_SIZE = 6;

    private MonsterBookPackets() {
    }

    // [004CEDC0]
    public static EndianWriter getRegisterResult(int result) {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(PacketOperations.Unk0x0165.Id); // 357
        w.write(result);
        return w;
    }

    /**
     * The client ignores collections that are not in the page it is showing, and clears the page before it asks for
     * another. Collections without cards are left out.
     */
    // [004CEE60]
    public static EndianWriter getCardList(int book, CardBook cards, Collection<CardCollection> collections) {
        List<int[]> entries = new ArrayList<>(MAX_LIST_SIZE);
        synchronized (cards) {
            for (CardCollection c : collections) {
                if (entries.size() == MAX_LIST_SIZE) break;
                if (!cards.hasAny(c)) continue;
                int[] entry = new int[CardCollection.CARD_COUNT * 2];
                for (int i = 0; i < CardCollection.CARD_COUNT; i++) {
                    int quantity = cards.count(c.cards[i]);
                    // the client clears the item id when it counts down to 0
                    entry[i * 2] = quantity == 0 ? 0 : c.cards[i];
                    entry[i * 2 + 1] = quantity;
                }
                entries.add(entry);
            }
        }
        EndianWriter w = new EndianWriter(5 + entries.size() * 12);
        w.writeShort(PacketOperations.Unk0x0166.Id); // 358
        w.write(SUCCESS); // 0 - 1 for "Failed to receive Card Book data."
        w.write(book); // 1 - not used by the client
        w.write(entries.size()); // 2
        for (int[] entry : entries) { // 3 - 12 bytes each: { short itemID, short quantity }[3]
            for (int value : entry) {
                w.writeShort(value);
            }
        }
        return w;
    }

    /**
     * On success the client subtracts the cost from its 3 quantities, closes the book and sends a request to use the
     * skill of the first card (71)
     */
    // [004D48D0]
    public static EndianWriter getTransformResult(int result, CardCollection c) {
        EndianWriter w = new EndianWriter(7);
        w.writeShort(PacketOperations.Unk0x0167.Id); // 359
        w.write(result); // 0
        w.writeShort(c == null ? 0 : c.id); // 1 - not used by the client
        w.write(c == null ? 0 : c.transformCost); // 3
        w.write(c == null ? 0 : c.getSlot()); // 4
        return w;
    }

    /**
     * On success the client subtracts one card
     */
    // [004CEF90]
    public static EndianWriter getWithdrawResult(int result, int slot, int cardIndex) {
        EndianWriter w = new EndianWriter(5);
        w.writeShort(PacketOperations.Unk0x0168.Id); // 360
        w.write(result); // 0
        w.write(slot); // 1
        w.write(cardIndex); // 2
        return w;
    }

    // [00418C90]
    public static EndianWriter getTransformEffect(Player player, CardCollection c) {
        EndianWriter w = new EndianWriter(28);
        w.writeShort(PacketOperations.Skill_Effect.Id);
        w.write(0); // 0 - target type: player
        w.writeShort(player.getId()); // 1 - source
        w.writeShort(player.getId()); // 3 - target
        w.writeShort(c.skillID); // 5
        w.write(1); // 7 - skill level
        w.writeShort(0); // 8 - not used by the client
        w.writeShort(player.getLocation().getX()); // 10 - only for teleport skills
        w.writeShort(player.getLocation().getY()); // 12
        w.writeInt(0); // 14 - not used by the client
        w.writeFloat(Physics.XVelocity); // 18 - replaces the speed of the player
        w.writeFloat(Physics.YVelocity); // 22
        return w;
    }
}
