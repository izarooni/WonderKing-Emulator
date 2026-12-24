package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.io.meta.TemplateItem;
import com.izarooni.wkem.packet.accessor.EndianReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

/**
 * Everything the client sells in the Item Mall
 */
// [00415200]
public class CashCatalogue {

    private static final Logger LOGGER = LoggerFactory.getLogger(CashCatalogue.class);
    private static final int HEADER_SIZE = 9, RECORD_SIZE = 219;

    private static final HashMap<Short, CashProduct> products = new HashMap<>(1000);

    private CashCatalogue() {
    }

    public static CashProduct get(short itemID) {
        return products.get(itemID);
    }

    public static Collection<CashProduct> getProducts() {
        return Collections.unmodifiableCollection(products.values());
    }

    static void load() throws IOException {
        byte[] data;
        try (FileInputStream fin = DataReader.openFile(new File("value", "Client_BillingItemData.dat"))) {
            data = fin.readAllBytes();
        }
        EndianReader r = new EndianReader(data);
        r.skip(4); // 0 - checksum
        r.skip(1); // 4 - version
        int count = r.readInt(); // 5
        if (count < 0 || (long) HEADER_SIZE + (long) count * RECORD_SIZE != data.length) {
            throw new IOException(String.format("%d products don't fit %d bytes", count, data.length));
        }
        products.clear();
        for (int i = 0; i < count; i++) {
            CashProduct product = decode(r, HEADER_SIZE + i * RECORD_SIZE);
            if (!isCash(product.itemID)) {
                LOGGER.warn("product {} sells item {} which can't go in the cash inventory", product.id, product.itemID);
                continue;
            }
            products.put(product.itemID, product);
        }
        LOGGER.info("{} Item Mall products cached", products.size());
    }

    public static boolean isCash(short itemID) {
        TemplateItem template = ItemFactory.getBaseItem(itemID);
        return itemID > 0 && template != null && template.cash != 0;
    }

    private static CashProduct decode(EndianReader r, int offset) {
        r.seek(offset);
        short id = r.readShort(); // 0
        short itemID = r.readShort(); // 2
        r.seek(offset + 16);
        int discount = r.readByte(); // 16
        LocalDateTime discountEnd = null;
        int year = r.readShort(), month = r.readShort(), day = r.readShort(); // 17
        if (discount > 0 && discount <= 10 && year > 0) {
            try {
                discountEnd = LocalDateTime.of(year, month, day, 23, 0);
            } catch (DateTimeException e) {
                LOGGER.warn("product {} has an invalid discount date {}-{}-{}", id, year, month, day);
            }
        }

        List<CashProduct.Option> options = new ArrayList<>(5);
        for (int i = 0; i < 5; i++) {
            byte duration = r.readByte(); // 23
            int quantity = Short.toUnsignedInt(r.readShort()); // 24
            int price = r.readInt(); // 26
            r.skip(4); // 30
            if (price == 0) break; // the client stops here as well [005D4860]
            if (price > 0 && quantity > 0 && CashItem.isDuration(duration)) {
                options.add(new CashProduct.Option(duration, quantity, price));
            }
        }

        List<CashProduct.Content> contents = new ArrayList<>(10);
        for (int i = 0; i < 10; i++) {
            r.seek(offset + 78 + i * 5);
            addContent(contents, id, r.readByte(), r.readShort(), Short.toUnsignedInt(r.readShort()), 0);
        }
        List<CashProduct.Content> rewards = new ArrayList<>(10);
        for (int i = 0; i < 10; i++) {
            r.seek(offset + 129 + i * 9);
            addContent(rewards, id, r.readByte(), r.readShort(), Short.toUnsignedInt(r.readShort()), r.readFloat());
        }
        return new CashProduct(id, itemID, discount, discountEnd, options, contents, rewards);
    }

    private static void addContent(List<CashProduct.Content> list, short productID, byte duration, short itemID, int quantity, float weight) {
        if (itemID == 0) return;
        if (!isCash(itemID) || quantity < 1 || !CashItem.isDuration(duration)) {
            LOGGER.warn("product {} contains an invalid item {}", productID, itemID);
            return;
        }
        list.add(new CashProduct.Content(duration, itemID, quantity, weight));
    }
}
