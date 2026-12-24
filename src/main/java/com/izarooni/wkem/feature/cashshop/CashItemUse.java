package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

import java.sql.SQLException;

/**
 * What happens when a cash item of some type is used. Register with {@link CashShop#registerUse}
 */
public interface CashItemUse {

    /**
     * Runs inside a transaction: use {@link CashTransaction#consume} to take the item, {@link CashTransaction#after} for
     * anything other players see, and don't start another transaction.
     *
     * @param reader positioned after the slot and item id
     * @return {@link CashPacketCreator#Ok}, or the message to show after undoing every change
     */
    int use(Player player, CashItem item, EndianReader reader, CashTransaction t) throws SQLException;
}
