package com.izarooni.wkem.feature.shops;

import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.io.meta.TemplateItem;

/**
 * One line of an NPC's stock, addressed by its index
 */
public class ShopItem {

    /**
     * An item id, except for teleport NPCs (type 13) where it is the id of the destination map [0063D880]
     */
    public final int id;
    /**
     * how many units one purchase contains, displayed as "name(1000)" [005329D0]
     */
    public final int bundle;
    /**
     * price of one bundle
     */
    public final int price;
    /**
     * minimum player level, only used by teleport NPCs [0063DC00]
     */
    public final int levelRequirement;

    ShopItem(int id, int bundle, int price, int levelRequirement) {
        this.id = id;
        this.bundle = bundle;
        this.price = price;
        this.levelRequirement = levelRequirement;
    }

    /**
     * The most bundles the client lets a player put in one line of the shopping cart [005356B0] [00533730]
     */
    public int getMaxQuantity() {
        // there is no quantity prompt for equips and large bundles
        // the client checks the item category (+4); every purchasable equip has a slot and nothing else does
        TemplateItem template = ItemFactory.getBaseItem((short) id);
        if (template.slotNo != 0 || bundle == 500 || bundle == 1000) return 1;

        switch (id) {
            case 250: // recipe books
            case 292:
            case 436: // pickaxe
            case 1675: // guild union stone
                return 1;
            case 224:
                return bundle == 1 ? 500 : bundle == 10 ? 50 : 0;
            case 456:
                return bundle == 1 ? 100 : bundle == 10 ? 10 : 0;
            case 305:
                return bundle == 1 ? 1000 : 100;
            case 1283:
            case 2239:
            case 2240:
                return 1000;
            case 523:
            case 524:
            case 1908:
            case 2261:
                return 500;
            case 1436:
            case 2260:
                return 200;
            default:
                return 100;
        }
    }

    @Override
    public String toString() {
        return "ShopItem{" +
                "id=" + id +
                ", bundle=" + bundle +
                ", price=" + price +
                ", levelRequirement=" + levelRequirement +
                '}';
    }
}
