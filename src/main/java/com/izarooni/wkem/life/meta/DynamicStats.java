package com.izarooni.wkem.life.meta;

import com.izarooni.wkem.packet.accessor.EndianWriter;

/**
 * @author izarooni
 */
public class DynamicStats {

    /**
     * What active skills add to a stat, in the order of the stat packet. The client shows it in brackets, keeps it
     * apart from the rest. It changes only the evasion by itself, for skills 568, 586 and 591 [0047C700] [0047CF20]
     */
    public enum Bonus {
        Strength, Dexterity, Intelligence, Vitality, Luck, Wisdom, // 78
        Defense, HitRate, Evasion, MagicAttack, Critical, // 90
        FireDamage, WaterDamage, DarkDamage, HolyDamage, // 100
        FireResistance, WaterResistance, DarkResistance, HolyResistance // 108
    }

    /**
     * @return the value limited to what fits in an unsigned short
     */
    public static int limit(int v) {
        return Math.max(0, Math.min(0xFFFF, v));
    }

    private int minWeaponAttack, maxWeaponAttack;
    private int minRangeAttack, maxRangeAttack;
    private int PDD;
    private int hitRate;
    private int evasion;
    private int magicAttack;
    private int critical;
    private int maxHp, maxMp;
    private float walkSpeed, jumpSpeed;

    private int[] stats;
    private int[] elementMinDamage;
    private int[] elementDamage;
    private int[] elementResistance;
    private int[] bonuses;

    public DynamicStats() {
        elementDamage = new int[Element.values().length];
        elementResistance = new int[Element.values().length];
        elementMinDamage = new int[Element.values().length];
        stats = new int[Stat.values().length];
        bonuses = new int[Bonus.values().length];
    }

    // 12 bytes
    public void encodeStats(EndianWriter w) {
        for (int v : stats) w.writeShort(limit(v));
    }

    // 14 bytes
    public void encodeAttack(EndianWriter w) {
        w.writeShort(limit(minWeaponAttack));
        w.writeShort(limit(maxWeaponAttack));
        w.writeShort(limit(minRangeAttack));
        w.writeShort(limit(maxRangeAttack));
        w.writeShort(limit(PDD));
        w.writeShort(limit(hitRate));
        w.writeShort(limit(evasion));
    }

    // 8 bytes
    public void encodeMinDamage(EndianWriter w) {
        for (int v : elementMinDamage) w.writeShort(limit(v));
    }

    // 38 bytes; signed, the client subtracts them from the totals
    public void encodeBonuses(EndianWriter w) {
        for (int v : bonuses) w.writeShort(Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, v)));
    }

    /* 16 bytes */
    public void encodeElements(EndianWriter w) {
        Element[] values = Element.values();
        for (Element e : values) {
            w.writeShort(limit(elementDamage[e.ordinal()]));
        }
        for (Element e : values) {
            w.writeShort(limit(elementResistance[e.ordinal()]));
        }
    }

    /**
     * Add the effect of an active skill, to the total as well
     */
    public void addBonus(Bonus b, int v) {
        bonuses[b.ordinal()] += v;
        int i = b.ordinal();
        if (i < Bonus.Defense.ordinal()) stats[i] += v;
        else if (b == Bonus.Defense) PDD += v;
        else if (b == Bonus.HitRate) hitRate += v;
        else if (b == Bonus.Evasion) evasion += v;
        else if (b == Bonus.MagicAttack) magicAttack += v;
        else if (b == Bonus.Critical) critical += v;
        else if (i < Bonus.FireResistance.ordinal()) elementDamage[i - Bonus.FireDamage.ordinal()] += v;
        else elementResistance[i - Bonus.FireResistance.ordinal()] += v;
    }

    public int getBonus(Bonus b) {
        return bonuses[b.ordinal()];
    }

    public int getStat(Stat s) {
        return stats[s.ordinal()];
    }

    public void addStat(Stat s, int v) {
        stats[s.ordinal()] += v;
    }

    public int getMinDamage(Element e) {
        return elementMinDamage[e.ordinal()];
    }

    public void addMinDamage(Element e, int v) {
        elementMinDamage[e.ordinal()] += v;
    }

    public int getResistance(Element e) {
        return elementResistance[e.ordinal()];
    }

    public void addResistance(Element e, int v) {
        elementResistance[e.ordinal()] += v;
    }

    public int getDamage(Element e) {
        return elementDamage[e.ordinal()];
    }

    public void addDamage(Element e, int v) {
        elementDamage[e.ordinal()] += v;
    }

    //region attacks
    public int getMinWeaponAttack() {
        return minWeaponAttack;
    }

    public void addMinWeaponAttack(int minWeaponAttack) {
        this.minWeaponAttack += minWeaponAttack;
    }

    public int getMaxWeaponAttack() {
        return maxWeaponAttack;
    }

    public void addMaxWeaponAttack(int maxWeaponAttack) {
        this.maxWeaponAttack += maxWeaponAttack;
    }

    public int getMinRangeAttack() {
        return minRangeAttack;
    }

    public void addMinRangeAttack(int minRangeAttack) {
        this.minRangeAttack += minRangeAttack;
    }

    public int getMaxRangeAttack() {
        return maxRangeAttack;
    }

    public void addMaxRangeAttack(int maxRangeAttack) {
        this.maxRangeAttack += maxRangeAttack;
    }

    public int getPDD() {
        return PDD;
    }

    public void addPDD(int PDD) {
        this.PDD += PDD;
    }

    public int getHitRate() {
        return hitRate;
    }

    public void addHitRate(int hitRate) {
        this.hitRate += hitRate;
    }

    public int getEvasion() {
        return evasion;
    }

    public void addEvasion(int evasion) {
        this.evasion += evasion;
    }

    public int getMagicAttack() {
        return magicAttack;
    }

    public void addMagicAttack(int magicAttack) {
        this.magicAttack += magicAttack;
    }

    public int getCritical() {
        return critical;
    }

    public void addCritical(int critical) {
        this.critical += critical;
    }
    //endregion

    public int getMaxHp() {
        return maxHp;
    }

    public void addMaxHp(int maxHp) {
        this.maxHp += maxHp;
    }

    public int getMaxMp() {
        return maxMp;
    }

    public void addMaxMp(int maxMp) {
        this.maxMp += maxMp;
    }

    public float getWalkSpeed() {
        return walkSpeed;
    }

    public void addWalkSpeed(float walkSpeed) {
        this.walkSpeed += walkSpeed;
    }

    public float getJumpSpeed() {
        return jumpSpeed;
    }

    public void addJumpSpeed(float jumpSpeed) {
        this.jumpSpeed += jumpSpeed;
    }
}
