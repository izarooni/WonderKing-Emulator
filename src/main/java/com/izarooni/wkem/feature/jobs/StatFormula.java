package com.izarooni.wkem.feature.jobs;

import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.DynamicStats;
import com.izarooni.wkem.life.meta.Element;
import com.izarooni.wkem.life.meta.Stat;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.server.world.Physics;

/**
 * Derived stats. The client has a copy of this calculation for running without a server [0046BFC0].
 * All divisions are integer divisions that truncate like the client's.
 * <p>
 * That function only knows four stats and uses the fourth, now vitality, for the attack of thieves and for evasion.
 * The stat descriptions of the client (strings 1718 to 1723) say that both come from luck, so luck is used here.
 */
public class StatFormula {

    // the client gets 1000 for the current and maximum fuel; source unknown
    public static final int MaxFuel = 1000;

    private StatFormula() {
    }

    public static DynamicStats calculate(Player player) {
        DynamicStats d = new DynamicStats();
        int level = player.getLevel();
        int job = player.getJob();

        d.addStat(Stat.Strength, player.getStr());
        d.addStat(Stat.Dexterity, player.getDex());
        d.addStat(Stat.Intelligence, player.getInt());
        d.addStat(Stat.Vitality, player.getVitality());
        d.addStat(Stat.Luck, player.getLuk());
        d.addStat(Stat.Wisdom, player.getWisdom());

        boolean ranged = false;
        int hp = 0, mp = 0;
        for (StorageType type : new StorageType[]{StorageType.Equipped, StorageType.EquippedCash}) {
            for (Item item : player.getStorage().get(type).getItems()) {
                ItemStats t = ItemStats.get(item.getId());
                if (t.isAmmunition()) continue;
                ranged |= t.isRangedWeapon();

                for (Stat s : Stat.values()) d.addStat(s, t.stats[s.ordinal()]);
                for (Element e : Element.values()) {
                    int i = e.ordinal();
                    d.addMinDamage(e, t.minElementDamage[i]);
                    d.addDamage(e, t.maxElementDamage[i] + t.bonusElementDamage[i]);
                    d.addResistance(e, t.resistance[i]);
                }
                d.addMinWeaponAttack(t.minAttack);
                d.addMaxWeaponAttack(t.maxAttack + t.physicalDamage);
                d.addMagicAttack(t.magicAttack);
                d.addPDD(t.defense);
                d.addHitRate(t.hitRate);
                d.addEvasion(t.evasion); // the client's function loses this one, it overwrites the sum
                d.addCritical(t.critical);
                d.addWalkSpeed(t.walkSpeed);
                d.addJumpSpeed(t.jumpSpeed);
                hp += t.hp;
                mp += t.mp;
            }
        }

        int str = d.getStat(Stat.Strength), dex = d.getStat(Stat.Dexterity);
        int $int = d.getStat(Stat.Intelligence), luk = d.getStat(Stat.Luck);

        d.addPDD(level / 5 + 2 * str / 10);
        for (Element e : Element.values()) d.addResistance(e, level / 5 + 2 * $int / 10);

        int attack = getAttack(job, level, str, dex, $int, luk);
        d.addMinWeaponAttack(attack);
        d.addMaxWeaponAttack(attack);
        if (ranged) {
            d.addMinRangeAttack(d.getMinWeaponAttack());
            d.addMaxRangeAttack(d.getMaxWeaponAttack());
        }
        d.addEvasion(d.getPDD() + 15 * level / 10 + 2 * luk / 10);

        // region placeholders, the client has no formula for these
        // client hit chance is 100 * hitRate / (hitRate + npc evasion) [0044C3B0]
        // no starter weapon has any hit rate so without a base value every attack misses
        d.addHitRate(level + dex);
        // string 1720: "Intelligence increases all classes' magic damage"
        d.addMagicAttack(4 * $int / 10);
        // string 1721: "Luck increases [..] all classes' critical and evasion rate"
        d.addCritical(luk / 5);
        // strings 1722 and 1723: vitality and wisdom increase maximum HP and MP
        short[] base = BaseStats.get(job);
        d.addMaxHp(50 + 15 * (level - 1) + 5 * (d.getStat(Stat.Vitality) - base[Stat.Vitality.ordinal()]) + hp);
        d.addMaxMp(50 + 10 * (level - 1) + 5 * (d.getStat(Stat.Wisdom) - base[Stat.Wisdom.ordinal()]) + mp);
        // endregion

        d.addWalkSpeed(Physics.XVelocity);
        d.addJumpSpeed(Physics.YVelocity);

        StatModifiers.apply(player, d);
        return d;
    }

    /**
     * 0.6 * level + 0.4 * primary stat of the first job [0046C66D]
     */
    static int getAttack(int job, int level, int str, int dex, int $int, int luk) {
        int primary;
        switch (job) {
            case 1:
                primary = str;
                break;
            case 2:
                primary = $int;
                break;
            case 3:
                primary = luk;
                break;
            case 4:
                primary = dex;
                break;
            default:
                return 0;
        }
        return 6 * level / 10 + 4 * primary / 10;
    }
}
