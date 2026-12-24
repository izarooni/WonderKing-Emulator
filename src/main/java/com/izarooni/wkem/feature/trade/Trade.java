package com.izarooni.wkem.feature.trade;

import com.izarooni.wkem.life.Player;

/**
 * Two players with an open trade window. Guarded by the lock of {@link Trades}
 */
class Trade {

    private final TradeOffer first, second;
    /** both have confirmed; ends by itself and can't be cancelled anymore */
    boolean completing;

    Trade(Player first, Player second) {
        this.first = new TradeOffer(first);
        this.second = new TradeOffer(second);
    }

    TradeOffer offerOf(Player player) {
        return first.player == player ? first : second;
    }

    TradeOffer offerTo(Player player) {
        return first.player == player ? second : first;
    }

    TradeOffer[] getOffers() {
        return new TradeOffer[]{first, second};
    }

    boolean isConfirmed() {
        return first.confirmed || second.confirmed;
    }

    @Override
    public String toString() {
        return first + " / " + second;
    }
}
