package com.izarooni.wkem.feature.trade;

import com.izarooni.wkem.event.PlayerChatRequest;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.inventory.InventoryPackets;
import com.izarooni.wkem.feature.inventory.PlayerItems;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.util.Trunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Predicate;

/**
 * Requests and open trades between players.
 * <p>
 * The client has no packet to take something out of a trade, nor one that takes back a player's own confirmation: once a
 * player has confirmed they can only wait or cancel. So instead of dropping the confirmations when an offer changes,
 * nothing may be added anymore as soon as either player has confirmed.
 * <p>
 * The lock of this class is always the last one taken, so a trade can be cancelled from anywhere until both players have
 * confirmed. After that the exchange checks by itself, holding PlayerGains.class, that both are still there. The final
 * save of a player needs the same lock, so it's either before that check fails or after the exchange.
 */
public class Trades {

    interface ConnectionSource {
        Connection get() throws SQLException;
    }

    static ConnectionSource connections = Trunk::getConnection;

    private static final Logger LOGGER = LoggerFactory.getLogger(Trades.class);

    /**
     * The dialog is open for 300 updates of the client, 5 seconds at full speed, and nothing is sent when it closes
     * [00523950]. The rest is for slow clients and connections
     */
    static long requestTimeout = 10_000;
    /** shown as a system message; players have ids below 4000 [004F5F40] */
    private static final short SystemMessage = 7001;

    private static class Request {
        final Player from, to;
        final long expires = System.nanoTime() + requestTimeout * 1_000_000;

        Request(Player from, Player to) {
            this.from = from;
            this.to = to;
        }

        boolean isExpired() {
            return System.nanoTime() - expires > 0;
        }
    }

    private static final Object lock = new Object();
    // both players of a request or trade are in the map
    private static final java.util.Map<Player, Request> requests = new HashMap<>();
    private static final java.util.Map<Player, Trade> trades = new HashMap<>();
    private static final Set<Player> refusing = Collections.newSetFromMap(new WeakHashMap<>());
    private static volatile Predicate<Player> refusesTrades = player -> false;

    private Trades() {
    }

    // region requests
    static void request(Player from, int targetID) {
        Map map = from.getMap();
        if (map == null) return;
        synchronized (map) { // nobody can enter or leave before the packet is sent
            synchronized (lock) {
                Trade trade = trades.get(from);
                if (trade != null) {
                    if (trade.completing) return;
                    // the client only asks while its window is closed. Some windows, like the npc shop, close it silently
                    close(trade, from);
                }
                forget(requests.get(from));

                Player to = map.getPlayers().get(targetID);
                if (!isPresent(from, map)) return;
                if (to == null || to == from || !isPresent(to, map)) {
                    send(from, TradePackets.getRequestFailed(TradePackets.NotInMap));
                } else if (isBusy(to)) {
                    send(from, TradePackets.getRequestFailed(TradePackets.Busy));
                } else if (refusing.contains(to) || refusesTrades.test(to) || from.getHp() < 1 || to.getHp() < 1) {
                    send(from, TradePackets.getRequestFailed(TradePackets.Refusing));
                } else {
                    Request request = new Request(from, to);
                    requests.put(from, request);
                    requests.put(to, request);
                    send(to, TradePackets.getRequest(from, to));
                }
            }
        }
    }

    static void answer(Player to, int requesterID, boolean accepted) {
        Map map = to.getMap();
        if (map == null) return;
        synchronized (map) {
            synchronized (lock) {
                Request request = requests.get(to);
                if (request != null && request.to == to && request.from.getId() == requesterID) {
                    forget(request);
                } else {
                    request = null; // never sent, answered already or replaced by another one
                }
                Player from = request == null ? null : request.from;
                boolean present = from != null && isPresent(from, map) && isPresent(to, map);
                if (!accepted) {
                    if (from == null) return;
                    send(from, present ? TradePackets.getAnswer(from, to, false) : TradePackets.getRequestFailed(TradePackets.NotInMap));
                } else if (present && !request.isExpired() && from.getHp() > 0 && to.getHp() > 0
                        && !trades.containsKey(from) && !trades.containsKey(to)) {
                    Trade trade = new Trade(from, to);
                    trades.put(from, trade);
                    trades.put(to, trade);
                    send(from, TradePackets.getAnswer(from, to, true));
                } else if (!trades.containsKey(to)) {
                    send(to, TradePackets.getCancelled()); // the client opened the window without waiting for an answer
                }
            }
        }
    }

    /**
     * In the game and not in the item mall, which is a map without a list of players
     */
    private static boolean isPresent(Player player, Map map) {
        return map.getPlayers().get(player.getId()) == player && Features.getOnlinePlayer(player.getId()) == player;
    }

    private static boolean isBusy(Player player) {
        if (trades.containsKey(player)) return true;
        Request request = requests.get(player);
        if (request != null && request.isExpired()) {
            forget(request);
            return false;
        }
        return request != null;
    }

    private static void forget(Request request) {
        if (request == null) return;
        requests.remove(request.from, request);
        requests.remove(request.to, request);
    }

    /**
     * @param refuses if the player doesn't want to trade with anyone. Must not lock anything that is held while trading
     */
    public static void setRefusesTrades(Predicate<Player> refuses) {
        refusesTrades = refuses;
    }

    /**
     * If both have the window of the same trade open
     */
    public static boolean isTrading(Player a, Player b) {
        synchronized (lock) {
            Trade trade = trades.get(a);
            return a != b && trade != null && trade == trades.get(b);
        }
    }

    static void setRefusing(Player player, boolean refuse) {
        synchronized (lock) {
            if (refuse) refusing.add(player);
            else refusing.remove(player);
        }
    }
    // endregion

    // region offers
    static void offerItem(Player player, int slot, int inventory, int inventorySlot, short itemID, int quantity) {
        synchronized (PlayerGains.class) {
            synchronized (lock) {
                Trade trade = getTradeToChange(player);
                if (trade == null) return;
                TradeOffer offer = trade.offerOf(player);
                if (slot < 0 || slot >= TradeOffer.Slots || offer.entries[slot] != null || inventory < 0 || inventory > 1) return;

                StorageType type = inventory == 0 ? StorageType.Equip : StorageType.Item;
                Item item = PlayerItems.find(player.getStorage().get(type), inventorySlot, itemID);
                if (item == null || quantity < 1 || quantity > item.getQuantity() || offer.contains(type, inventorySlot)) return;
                String refusal = TradeRules.getRefusal(item);
                if (refusal != null) {
                    tell(player, refusal);
                    return;
                }

                TradeOffer.Entry entry = new TradeOffer.Entry(type, inventorySlot, item.copy(quantity));
                offer.entries[slot] = entry;
                if (!canReceive(trade, offer)) {
                    offer.entries[slot] = null;
                    if (trades.get(player) == trade) send(player, TradePackets.getPartnerFull());
                    return;
                }
                for (TradeOffer o : trade.getOffers()) send(o.player, TradePackets.getItem(player, slot, entry));
            }
        }
    }

    static void offerZed(Player player, int zed) {
        synchronized (PlayerGains.class) {
            synchronized (lock) {
                Trade trade = getTradeToChange(player);
                if (trade == null) return;
                TradeOffer offer = trade.offerOf(player);
                // the client allows it once per trade
                if (offer.zed != 0 || zed < 1 || zed > TradeOffer.MaxZed || zed > player.getZed()) return;
                offer.zed = zed;
                if (!canReceive(trade, offer)) {
                    offer.zed = 0;
                    if (trades.get(player) == trade) tell(player, trade.offerTo(player).player.getUsername() + " can't carry that much zed.");
                    return;
                }
                for (TradeOffer o : trade.getOffers()) send(o.player, TradePackets.getZed(player, zed));
            }
        }
    }

    /**
     * Cancels the trade if something offered earlier is gone
     */
    private static boolean canReceive(Trade trade, TradeOffer offer) {
        Exchange exchange = new Exchange(trade);
        for (TradeOffer o : trade.getOffers()) {
            if (!exchange.take(o)) {
                close(trade, null);
                return false;
            }
        }
        return exchange.give(offer);
    }

    private static Trade getTradeToChange(Player player) {
        Trade trade = trades.get(player);
        if (trade == null) {
            send(player, TradePackets.getCancelled()); // the window should not be open
            return null;
        }
        if (trade.isConfirmed()) {
            // both players have agreed to what is there, e.g. the other one while this was on its way
            tell(player, "The trade can't be changed after one of you has confirmed it.");
            return null;
        }
        return trade;
    }
    // endregion

    // region completion
    static void confirm(Player player) {
        Trade trade;
        synchronized (lock) {
            trade = trades.get(player);
            if (trade == null) {
                send(player, TradePackets.getCancelled());
                return;
            }
            if (trade.completing) return;
            trade.offerOf(player).confirmed = true;
            TradeOffer other = trade.offerTo(player);
            if (!other.confirmed) {
                send(other.player, TradePackets.getPartnerConfirmed());
                return;
            }
            trade.completing = true;
        }

        TradeOffer[] offers = trade.getOffers();
        boolean saved = false;
        // before PlayerGains, others hold a connection while they wait for that
        try (Connection con = connections.get()) {
            synchronized (PlayerGains.class) {
                try {
                    saved = exchange(trade, con);
                } finally {
                    for (TradeOffer offer : offers) finish(offer.player, saved);
                }
            }
        } catch (SQLException | RuntimeException e) {
            LOGGER.error("Trade {}: saved is {}", trade, saved, e); // true: only closing the connection failed
        } finally {
            synchronized (lock) { // without a connection
                if (trades.get(offers[0].player) == trade) close(trade, null);
            }
        }
        LOGGER.info("Trade {}: {}", saved ? "completed" : "failed", trade);
    }

    /**
     * Both players are saved in one transaction. One after the other, a crash in between would duplicate or lose what
     * they traded.
     *
     * @return false if nothing has changed
     */
    private static boolean exchange(Trade trade, Connection con) throws SQLException {
        Player a = trade.getOffers()[0].player, b = trade.getOffers()[1].player;
        Map map = a.getMap();
        // a player who leaves from now on is saved after this
        if (map == null || !isPresent(a, map) || !isPresent(b, map) || a.getHp() < 1 || b.getHp() < 1) return false;
        Exchange exchange = new Exchange(trade);
        for (TradeOffer o : trade.getOffers()) {
            if (!exchange.take(o)) return false;
        }
        for (TradeOffer o : trade.getOffers()) {
            if (!exchange.give(o)) return false;
        }

        boolean saved = false;
        con.setAutoCommit(false);
        try {
            exchange.apply();
            Player.saveTogether(con, a, b);
            saved = true;
        } finally {
            if (!saved) {
                exchange.undo();
                con.rollback();
            }
        }
        return true;
    }

    private static void finish(Player player, boolean completed) {
        synchronized (player) { // the client loses what it gets while the player enters a map
            synchronized (lock) {
                trades.remove(player);
                if (!completed) {
                    send(player, TradePackets.getCancelled());
                    return;
                }
                send(player, TradePackets.getCompleted(player));
                Storage storage = player.getStorage().get(StorageType.Item);
                List<Byte> slots = new ArrayList<>();
                storage.forEach(i -> {
                    if (!i.getStats().isPlain()) slots.add(i.getInventorySlot());
                });
                for (int i = 0; i < slots.size(); i += InventoryPackets.MaxGainEntries) {
                    send(player, InventoryPackets.getGain(player, storage, slots.subList(i, Math.min(slots.size(), i + InventoryPackets.MaxGainEntries))));
                }
            }
        }
    }
    // endregion

    /**
     * The player closed the window. The client also sends this after every trade and when it leaves an npc shop
     */
    static void close(Player player) {
        synchronized (lock) {
            Trade trade = trades.get(player);
            if (trade != null && !trade.completing) close(trade, player);
        }
    }

    /**
     * Ends whatever the player has to do with trading, because they left, died or went to another map. Any lock may be held
     */
    public static void cancel(Player player) {
        synchronized (lock) {
            Trade trade = trades.get(player);
            if (trade != null && !trade.completing) close(trade, null);
            Request request = requests.get(player);
            if (request != null) {
                forget(request);
                if (request.to == player && !request.isExpired()) {
                    send(request.from, TradePackets.getRequestFailed(TradePackets.NotInMap));
                }
            }
        }
    }

    /**
     * @param closed the player whose window is closed already, may be null
     */
    private static void close(Trade trade, Player closed) {
        for (TradeOffer offer : trade.getOffers()) {
            trades.remove(offer.player);
            if (offer.player != closed) send(offer.player, TradePackets.getCancelled());
        }
    }

    static String describe(Player player) {
        synchronized (lock) {
            Trade trade = trades.get(player);
            if (trade != null) return trade.toString();
            Request request = requests.get(player);
            if (request == null || request.isExpired()) return "no trade";
            return request.from.getUsername() + " has asked " + request.to.getUsername();
        }
    }

    private static void tell(Player player, String message) {
        send(player, PlayerChatRequest.getChatText(SystemMessage, message));
    }

    private static void send(Player player, EndianWriter w) {
        if (player.getUser() != null) player.getUser().sendPacket(w);
    }
}
