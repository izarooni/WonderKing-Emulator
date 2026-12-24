package com.izarooni.wkem.feature.monsterbook;

/**
 * One entry of the monster book: a monster and its 3 cards
 */
public class CardCollection {

    public static final int CARD_COUNT = 3;

    /**
     * Number of the book tab as the client sends it
     */
    public static final int BOOK_NORMAL = 1, BOOK_CASH = 2;

    /**
     * Same as the id of the npc template
     */
    public int id;
    /**
     * Starts at 1. A page holds 6 collections
     */
    public int page;
    /**
     * Place in the page, starts at 0
     */
    public int position;
    public boolean cash;
    /**
     * How many of each card a transformation uses
     */
    public int transformCost;
    public String name;
    /**
     * Cards of the cash book hold the same item 3 times
     */
    public final short[] cards = new short[CARD_COUNT];
    /**
     * Skill that turns the player into the monster
     */
    public int skillID;

    public int getBook() {
        return cash ? BOOK_CASH : BOOK_NORMAL;
    }

    /**
     * @return number of the page slot as the client sends it, starts at 1 [005B5830]
     */
    public int getSlot() {
        return position + 1;
    }

    /**
     * @return -1 if the item isn't a card of this collection
     */
    public int indexOf(short itemID) {
        for (int i = 0; i < CARD_COUNT; i++) {
            if (cards[i] == itemID) return i;
        }
        return -1;
    }

    @Override
    public String toString() {
        return String.format("CardCollection{id=%d, name='%s', cash=%b, page=%d, slot=%d}", id, name, cash, page, getSlot());
    }
}
