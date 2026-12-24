package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.sql.SQLException;
import java.time.LocalDateTime;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Error;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.NotAvailable;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.NotEnoughCash;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.NotWearable;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Ok;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.UnknownPlayer;

/**
 * Buying an item for someone else, which goes to their gift box
 */
// [00599090]
public class CashGiftRequest extends PacketRequest {

    private byte currency;
    private short itemID;
    private int quantity;
    private byte duration;
    private String recipient;

    @Override
    public boolean process(EndianReader reader) {
        currency = reader.readByte(); // 0 - always 0
        itemID = reader.readShort(); // 1
        quantity = Short.toUnsignedInt(reader.readShort()); // 3
        duration = reader.readByte(); // 5
        recipient = CashGiftNameRequest.readName(reader); // 6
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        int status = CashShop.execute(getUser().getPlayer(), this::give);
        if (status != Ok) {
            getUser().sendPacket(CashPacketCreator.getStatus(PacketOperations.Unk0x0100, status));
        }
    }

    private int give(CashTransaction t) throws SQLException {
        Player player = getUser().getPlayer();
        if (currency != 0 || !CashShop.isInside(player)) return Error;
        CashProduct product = CashCatalogue.get(itemID);
        CashProduct.Option option = product == null ? null : product.findOption(quantity, duration);
        if (option == null) return NotAvailable;
        CashGiftNameRequest.Recipient to = CashGiftNameRequest.Recipient.find(t.getConnection(), recipient);
        if (to == null) return UnknownPlayer;
        long sexNo = ItemFactory.getBaseItem(itemID).sexNo;
        if (sexNo != 0 && sexNo != to.gender) return NotWearable;
        if (!t.gain(-product.getPrice(option, LocalDateTime.now()), 0)) return NotEnoughCash;
        CashGift.insert(t.getConnection(), to.playerID, CashGift.FROM_PLAYER, player.getUsername(), itemID, quantity, duration);
        t.send(CashPacketCreator.getGiftSent(t.getBalance()));
        t.after(() -> CashShop.alertGift(to.playerID));
        return Ok;
    }
}
