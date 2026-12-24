package com.izarooni.wkem.feature.monsterbook;

import java.util.HashMap;
import java.util.Map;

/**
 * Cards a player has registered. Hold the monitor of this object to check and change it in one step.
 */
public class CardBook {

    /**
     * Quantities are sent as uint16
     */
    public static final int MAX_QUANTITY = 0xFFFF;

    /**
     * How long to wait for the request the client sends by itself after a withdrawal
     */
    private static final long ECHO_MILLIS = 3000;

    private final HashMap<Short, Integer> cards = new HashMap<>();
    private final HashMap<Short, Integer> withdrawn = new HashMap<>();
    private long withdrawnAt;

    public synchronized int count(short itemID) {
        return cards.getOrDefault(itemID, 0);
    }

    /**
     * @return false, changing nothing, if the book can't hold that many
     */
    public synchronized boolean add(short itemID, int quantity) {
        int current = count(itemID);
        if (quantity < 1 || quantity > MAX_QUANTITY - current) return false;
        cards.put(itemID, current + quantity);
        return true;
    }

    /**
     * @return false, changing nothing, if there are fewer than the quantity
     */
    public synchronized boolean remove(short itemID, int quantity) {
        int current = count(itemID);
        if (quantity < 1 || quantity > current) return false;
        if (quantity == current) cards.remove(itemID);
        else cards.put(itemID, current - quantity);
        return true;
    }

    /**
     * Uses the cards of one transformation
     *
     * @return false, changing nothing, if any of the cards is missing
     */
    public synchronized boolean removeSet(CardCollection c) {
        // the 3 cards of a cash collection are the same item and are counted once
        int kinds = c.cash ? 1 : CardCollection.CARD_COUNT;
        for (int i = 0; i < kinds; i++) {
            if (count(c.cards[i]) < c.transformCost) return false;
        }
        for (int i = 0; i < kinds; i++) {
            remove(c.cards[i], c.transformCost);
        }
        return true;
    }

    public synchronized boolean hasAny(CardCollection c) {
        for (short card : c.cards) {
            if (count(card) > 0) return true;
        }
        return false;
    }

    /**
     * The client registers every card it receives through packet 49 [00448310], also the one that was just withdrawn
     */
    synchronized void expectEcho(short itemID) {
        dropOldEchoes();
        withdrawn.merge(itemID, 1, Integer::sum);
        withdrawnAt = System.nanoTime();
    }

    /**
     * @return true if a request to register the card is only the reaction to a withdrawal and must be ignored
     */
    synchronized boolean isEcho(short itemID) {
        dropOldEchoes();
        if (!withdrawn.containsKey(itemID)) return false;
        withdrawn.computeIfPresent(itemID, (id, n) -> n > 1 ? n - 1 : null);
        return true;
    }

    private void dropOldEchoes() {
        if (System.nanoTime() - withdrawnAt > ECHO_MILLIS * 1000000) withdrawn.clear();
    }

    /**
     * @return a copy of all quantities by item id
     */
    public synchronized Map<Short, Integer> snapshot() {
        return new HashMap<>(cards);
    }
}
