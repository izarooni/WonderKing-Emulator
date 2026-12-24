package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.NotAvailable;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Ok;
import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.TryAgainLater;

/**
 * Using an item of the cash inventory. The rest of the packet depends on the item's type
 */
// [004E22B0]
public class CashItemUseRequest extends PacketRequest {

    private byte slot;
    private short itemID;
    private EndianReader reader;

    @Override
    public boolean process(EndianReader reader) {
        slot = reader.readByte(); // 0
        itemID = reader.readShort(); // 1
        this.reader = reader; // 3
        return getUser().getPlayer() != null;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        int status = CashShop.execute(player, t -> {
            CashItem item = t.find(slot, itemID);
            if (item == null) return NotAvailable;
            int type = (int) item.getTemplate().itemTypeId;
            CashItemUse use = CashShop.getUse(type);
            if (use == null) {
                getLogger().info("no use for cash item {} of type {}", itemID, type);
                return TryAgainLater;
            }
            int result = use.use(player, item, reader, t);
            if (result == Ok) t.sendFirst(CashPacketCreator.getItemUse(t, t.getChangedSlots())); // the use may move the player to a map
            return result;
        });
        if (status != Ok) {
            getUser().sendPacket(CashPacketCreator.getStatus(PacketOperations.CashItemUse, status));
        }
    }
}
