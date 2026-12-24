package com.izarooni.wkem.feature.cashshop;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/**
 * One record of Client_BillingItemData.dat
 */
public class CashProduct {

    /**
     * A quantity and duration the product is sold in
     */
    public static class Option {
        public final byte duration;
        public final int quantity;
        public final int price;

        Option(byte duration, int quantity, int price) {
            this.duration = duration;
            this.quantity = quantity;
            this.price = price;
        }
    }

    /**
     * An item inside a package or treasure chest
     */
    public static class Content {
        public final byte duration;
        public final short itemID;
        public final int quantity;
        public final float weight; // chests only

        Content(byte duration, short itemID, int quantity, float weight) {
            this.duration = duration;
            this.itemID = itemID;
            this.quantity = quantity;
            this.weight = weight;
        }
    }

    public final short id;
    public final short itemID;
    public final int discount; // in tenths
    public final LocalDateTime discountEnd; // null if there is none
    public final List<Option> options;
    public final List<Content> contents;
    public final List<Content> rewards;

    CashProduct(short id, short itemID, int discount, LocalDateTime discountEnd, List<Option> options, List<Content> contents, List<Content> rewards) {
        this.id = id;
        this.itemID = itemID;
        this.discount = discount;
        this.discountEnd = discountEnd;
        this.options = Collections.unmodifiableList(options);
        this.contents = Collections.unmodifiableList(contents);
        this.rewards = Collections.unmodifiableList(rewards);
    }

    /**
     * @return null if the product isn't sold that way
     */
    public Option findOption(int quantity, int duration) {
        for (Option o : options) {
            if (o.quantity == quantity && o.duration == duration) return o;
        }
        return null;
    }

    /**
     * The price shown by the client, which rounds a discounted price down to a multiple of 100
     */
    // [005D4860] [00597F70]
    public int getPrice(Option option, LocalDateTime now) {
        if (discount < 1 || discountEnd == null || !now.isBefore(discountEnd)) return option.price;
        int price = option.price * (10 - discount) / 10;
        return price - price % 100;
    }

    /**
     * @param roll at least 0 and less than 1
     */
    public Content pickReward(double roll) {
        double total = 0;
        for (Content c : rewards) total += c.weight;
        double at = roll * total;
        for (Content c : rewards) {
            at -= c.weight;
            if (at < 0) return c;
        }
        return rewards.get(rewards.size() - 1);
    }
}
