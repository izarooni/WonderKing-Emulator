package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.life.Player;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Ok;

/**
 * Items put in the gift box when a character reaches a level, once per level. The client shows a window that names the
 * item when the level changes to one of these.
 */
// [005927D0]
class LevelGifts {

    private static class Reward {
        final int level;
        final short itemID;
        final byte duration;

        Reward(int level, int itemID, int duration) {
            this.level = level;
            this.itemID = (short) itemID;
            this.duration = (byte) duration;
        }
    }

    // the levels and items are from the client; it doesn't tell the quantity or duration
    private static final Reward[] Rewards = {
            new Reward(5, 4124, 0), // Guardian Stone
            new Reward(10, 4256, 1), // 150% Exp Ticket, one day like the one in the Super Level Up Set
            new Reward(30, 4061, 0), // Bronze Robot Mount
    };

    private LevelGifts() {
    }

    /**
     * Gives everything up to the player's level that they didn't get yet
     *
     * @param always light up the gift box button if there is any gift, not only for a new one
     */
    static void update(Player player, boolean always) {
        CashShop.execute(player, t -> {
            boolean alert = false;
            for (Reward reward : Rewards) {
                if (player.getLevel() < reward.level || !record(t.getConnection(), player.getId(), reward.level)) continue;
                CashGift.insert(t.getConnection(), player.getId(), CashGift.FROM_GM, "GM", reward.itemID, 1, reward.duration);
                alert = true;
            }
            if (alert || always && !CashGift.getPage(t.getConnection(), player.getId(), 0).isEmpty()) {
                t.send(CashPacketCreator.getGiftAlert());
            }
            return Ok;
        });
    }

    /**
     * @return false if it was given before
     */
    private static boolean record(Connection con, int playerID, int level) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("insert into level_gifts (player_id, level) select ?, ? " +
                "where not exists (select 1 from level_gifts where player_id = ? and level = ?)")) {
            ps.setInt(1, playerID);
            ps.setInt(2, level);
            ps.setInt(3, playerID);
            ps.setInt(4, level);
            return ps.executeUpdate() == 1;
        }
    }
}
