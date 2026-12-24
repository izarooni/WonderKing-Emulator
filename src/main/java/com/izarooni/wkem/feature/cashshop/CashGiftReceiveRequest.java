package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.sql.SQLException;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Error;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.NoSpaceForGift;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.NotAvailable;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Ok;

/**
 * Moving a gift to the cash inventory
 */
// [005A00D0]
public class CashGiftReceiveRequest extends PacketRequest {

    private int giftID;

    @Override
    public boolean process(EndianReader reader) {
        reader.readShort(); // 0 - which pages are shown
        giftID = reader.readInt(); // 2
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        int status = CashShop.execute(getUser().getPlayer(), this::receive);
        if (status != Ok) {
            getUser().sendPacket(CashPacketCreator.getStatus(PacketOperations.Receive_Gift, status));
        }
    }

    private int receive(CashTransaction t) throws SQLException {
        Player player = getUser().getPlayer();
        CashGift gift = CashGift.get(t.getConnection(), player.getId(), giftID);
        if (gift == null) return NotAvailable;
        if (!CashCatalogue.isCash(gift.itemID)) return Error;
        if (t.getFreeSlots() < 1) return NoSpaceForGift;
        if (!gift.delete(t.getConnection())) return NotAvailable;

        CashItem item = t.add(gift.itemID, gift.quantity, gift.duration); // its time starts now
        t.send(CashPacketCreator.getGiftReceived(item));

        // the client keeps showing the gift until it gets the page again
        int page = CashGift.getPageOf(t.getConnection(), player.getId(), giftID);
        t.send(CashPacketCreator.getGiftPage(page, CashGift.getPage(t.getConnection(), player.getId(), page)));
        return Ok;
    }
}
