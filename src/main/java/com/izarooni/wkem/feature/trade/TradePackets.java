package com.izarooni.wkem.feature.trade;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

class TradePackets {

    // results of a request
    static final int Refusing = 2; // "is refusing to trade."
    static final int NotInMap = 3; // "is not in this map."
    static final int Busy = 4; // "Is currently trading with someone else."

    private TradePackets() {
    }

    /**
     * Asks the receiver if they want to trade. The dialog closes without an answer after 5 seconds [00523950]
     */
    // [004C45A0] 5 bytes; both players must be in the map of the receiver
    static EndianWriter getRequest(Player from, Player to) {
        EndianWriter w = new EndianWriter(7);
        w.writeShort(PacketOperations.Trade_Request.Id);
        w.write(0); // 0
        w.writeShort(from.getId()); // 1
        w.writeShort(to.getId()); // 3
        return w;
    }

    /**
     * The answer for the player who asked, opens the trade window if accepted. The client crashes if the other player
     * isn't in its map.
     */
    // [004C45A0] 6 bytes
    static EndianWriter getAnswer(Player from, Player to, boolean accepted) {
        EndianWriter w = new EndianWriter(8);
        w.writeShort(PacketOperations.Trade_Request.Id);
        w.write(1); // 0
        w.write(accepted ? 0 : 1); // 1 - "has refused to trade with you."
        w.writeShort(from.getId()); // 2 - not used
        w.writeShort(to.getId()); // 4
        return w;
    }

    // [004C45A0] 1 byte
    static EndianWriter getRequestFailed(int result) {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(PacketOperations.Trade_Request.Id);
        w.write(result);
        return w;
    }

    /**
     * Both players get this, the client recognizes its own side by the id
     */
    // [004C4860] [0051F980] 21 bytes
    static EndianWriter getItem(Player owner, int slot, TradeOffer.Entry entry) {
        EndianWriter w = new EndianWriter(23);
        w.writeShort(PacketOperations.Trade_Offer.Id);
        w.write(0); // 0
        w.writeShort(owner.getId()); // 1
        w.write(slot); // 3 - 0 to 7
        w.write(entry.type == StorageType.Equip ? 0 : 1); // 4 - not used
        w.write(entry.slot); // 5 - not used
        w.writeShort(entry.item.getId()); // 6
        w.writeShort(entry.item.getQuantity()); // 8
        entry.item.getStats().encode(w); // 10
        return w;
    }

    // [004C4860] [0051FAB0] 8 bytes
    static EndianWriter getZed(Player owner, int zed) {
        EndianWriter w = new EndianWriter(10);
        w.writeShort(PacketOperations.Trade_Offer.Id);
        w.write(0); // 0
        w.writeShort(owner.getId()); // 1
        w.write(TradeOffer.ZedSlot); // 3
        w.writeInt(zed); // 4
        return w;
    }

    /**
     * "'s inventory will be full." The only refusal of an offer the client has
     */
    // [004C4860] 1 byte
    static EndianWriter getPartnerFull() {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(PacketOperations.Trade_Offer.Id);
        w.write(1); // 0
        return w;
    }

    /**
     * The other player has confirmed. From here on the client doesn't put any more items into the window [00521CB0]
     */
    // [004C4940] 1 byte
    static EndianWriter getPartnerConfirmed() {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(PacketOperations.Trade_Confirm.Id);
        w.write(0); // 0 - 1: not confirmed
        return w;
    }

    /**
     * Replaces both inventory tabs and the money and closes the window. The client answers with a cancellation. It
     * doesn't read the stats of the items in the second tab.
     */
    // [004C4960] 7 bytes + 300 per bag
    static EndianWriter getCompleted(Player player) {
        EndianWriter w = new EndianWriter(9 + 300 * 2);
        w.writeShort(PacketOperations.Trade_Result.Id);
        w.write(0); // 0
        w.write(player.getStorage().get(StorageType.Equip).getBags()); // 1
        w.write(player.getStorage().get(StorageType.Item).getBags()); // 2
        player.getStorage().get(StorageType.Equip).encodeBags(w); // 3
        player.getStorage().get(StorageType.Item).encodeBags(w);
        w.writeInt(player.getZed());
        return w;
    }

    /**
     * "The transaction has been cancelled." Closes the window; the client answers with a cancellation of its own
     */
    // [004C4960] 1 byte
    static EndianWriter getCancelled() {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(PacketOperations.Trade_Result.Id);
        w.write(1); // 0
        return w;
    }
}
