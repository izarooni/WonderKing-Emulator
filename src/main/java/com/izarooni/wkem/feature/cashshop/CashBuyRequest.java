package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Error;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.LevelTooLow;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.NoSpace;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.NotAvailable;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.NotEnoughCash;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Ok;

/**
 * Buying everything in the basket, or nothing
 */
// [00597AA0]
public class CashBuyRequest extends PacketRequest {

    private static final int MAX_PRODUCTS = 8;

    private byte currency;
    private short[] itemIDs;
    private int[] quantities;
    private byte[] durations;

    @Override
    public boolean process(EndianReader reader) {
        currency = reader.readByte(); // 0
        int count = Byte.toUnsignedInt(reader.readByte()); // 1
        if (getUser().getPlayer() == null) return false;
        if (currency < 0 || currency > 1 || count < 1 || count > MAX_PRODUCTS || reader.available() < count * 5) {
            getUser().sendPacket(CashPacketCreator.getStatus(PacketOperations.Cash_BuyItem, Error));
            return false;
        }
        itemIDs = new short[count];
        quantities = new int[count];
        durations = new byte[count];
        for (int i = 0; i < count; i++) {
            itemIDs[i] = reader.readShort(); // 0
            quantities[i] = Short.toUnsignedInt(reader.readShort()); // 2
            durations[i] = reader.readByte(); // 4
        }
        return true;
    }

    @Override
    public void run() {
        int status = CashShop.execute(getUser().getPlayer(), this::buy);
        if (status != Ok) {
            getUser().sendPacket(CashPacketCreator.getStatus(PacketOperations.Cash_BuyItem, status));
        }
    }

    private int buy(CashTransaction t) {
        Player player = getUser().getPlayer();
        if (!CashShop.isInside(player)) return Error;
        LocalDateTime now = LocalDateTime.now();
        long total = 0;
        for (int i = 0; i < itemIDs.length; i++) {
            CashProduct product = CashCatalogue.get(itemIDs[i]);
            CashProduct.Option option = product == null ? null : product.findOption(quantities[i], durations[i]);
            if (option == null) return NotAvailable;
            total += product.getPrice(option, now);
        }
        if (total > (currency == 0 ? t.getBalance() : t.getPoints())) return NotEnoughCash;
        if (itemIDs.length > t.getFreeSlots()) return NoSpace;

        List<CashItem> items = new ArrayList<>(itemIDs.length);
        for (int i = 0; i < itemIDs.length; i++) {
            CashItem item = t.add(itemIDs[i], quantities[i], durations[i]);
            if (item.getTemplate().levelRequirement > player.getLevel()) return LevelTooLow;
            items.add(item);
        }
        int price = (int) total; // no more than the balance
        if (!t.gain(currency == 0 ? -price : 0, currency == 0 ? 0 : -price)) return Error;
        t.send(CashPacketCreator.getBuy(t, items));
        return Ok;
    }
}
