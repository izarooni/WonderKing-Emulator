package com.izarooni.wkem.feature.inventory;

import com.izarooni.wkem.io.meta.TemplateItem;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;

import java.util.function.Function;

/**
 * The checks of the client's inventory window [00512F60] [00549710]
 */
public class EquipRules {

    private static final int Weapon = 3, Shirt = 2, Pants = 5, Shield = 15;
    /** slots of the equipment window; hair and eyes have a slot number but can't be changed there [005495A0] */
    private static final int[] Slots = {14, 1, 9, 17, 3, 2, 8, 18, 15, 5, 11, 19, 4, 6, 10, 16};

    /**
     * Jobs 1 to 4 of a player, 0 if they don't have one. Replaced by whichever feature stores jobs 2 to 4
     */
    public static volatile Function<Player, int[]> jobs = p -> new int[]{p.getJob(), 0, 0, 0};

    private EquipRules() {
    }

    public static boolean isEquipmentSlot(long slotNo) {
        for (int slot : Slots) {
            if (slot == slotNo) return true;
        }
        return false;
    }

    /**
     * @param equipped the storage the item would be put in
     */
    public static boolean canEquip(Player player, TemplateItem t, Storage equipped) {
        if (t.kind < 0 || t.kind > 2 || !isEquipmentSlot(t.slotNo)) return false;
        if (t.sexNo != 0 && t.sexNo != player.getGender()) return false; // +84
        if (t.levelRequirement > player.getLevel()) return false; // +80
        int[] job = jobs.apply(player);
        if (t.weaponSomething != 0 && t.weaponSomething != job[0]) return false; // +88
        if (t.classNo2 != 0 && t.classNo2 != job[1]) return false; // +24
        if (t.classNo3 != 0 && t.classNo3 != job[2]) return false; // +28
        if (t.classNo4 != 0 && t.classNo4 != job[3]) return false; // +32

        // two-handed weapons also need the shield slot, one-piece clothes also need the pants slot (+40)
        if (t.slotNo == Weapon && t.slotNo2 == Shield) return equipped.getItem(Shield) == null;
        if (t.slotNo == Shirt && t.slotNo2 == Pants) return equipped.getItem(Pants) == null;
        if (t.slotNo == Shield) return !needsSecondSlot(equipped.getItem(Weapon));
        if (t.slotNo == Pants) return !needsSecondSlot(equipped.getItem(Shirt));
        return true;
    }

    private static boolean needsSecondSlot(Item item) {
        return item != null && item.getTemplate().slotNo2 != 0;
    }
}
