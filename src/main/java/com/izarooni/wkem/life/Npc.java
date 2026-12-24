package com.izarooni.wkem.life;

import com.izarooni.wkem.feature.combat.NpcMotion;
import com.izarooni.wkem.io.NpcFactory;
import com.izarooni.wkem.io.meta.TemplateNpc;
import com.izarooni.wkem.io.meta.TemplateSpawnPoint;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.util.Vector2D;

import java.awt.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * @author izarooni
 */
public class Npc extends Entity {

    private final TemplateSpawnPoint template;
    private short direction;
    private volatile boolean dead;
    private long respawnTime;
    private volatile NpcMotion motion;

    public Npc(TemplateSpawnPoint template) {
        this.template = template;

        TemplateNpc npc = NpcFactory.getNpc(template.id);
        setMaxHp(npc.hp);
        setMaxMp(npc.mp);
        setHp(getMaxHp());
        setMp(getMaxMp());
        setVelocity(new Vector2D(npc.speed, npc.jump));
        setLocation(new Vector2D(template.area.x, template.area.y));
    }

    @Override
    public String toString() {
        return "Npc{" +
                "template=" + template +
                ", direction=" + direction +
                '}';
    }

    @Override // [0004478D0]
    public void encode(EndianWriter w) {
        // 69 bytes
        w.writeShort(template.entityType); // 0 - not used by the client
        w.write(0); // 2 - not used by the client
        w.writeShort(getObjectID()); // 3
        w.writeShort(template.id); // 5
        w.writeShort(getMinX()); // 7
        w.writeShort(getMaxX()); // 9
        w.writeShort(getLocation().getX()); // 11
        w.writeShort(getLocation().getY()); // 13
        w.writeInt(getHp()); // 15
        w.writeFloat(getVelocity().x); // 19
        w.writeFloat(getVelocity().y); // 23
        // active status effects: short skillID[7], short level[7], short duration[7]
        w.skip(42); // 27
    }

    @Override
    public void dispose() {
    }

    /**
     * Some npcs have no HP at all, so HP alone doesn't tell
     */
    public boolean isDead() {
        return dead;
    }

    public void die() {
        motion.die(System.currentTimeMillis());
        // entityType is the respawn delay in seconds [00457620]; the death animation takes 2.5 seconds
        respawnTime = System.currentTimeMillis() + Math.max(3, template.entityType) * 1000L;
        dead = true;
    }

    public long getRespawnTime() {
        return respawnTime;
    }

    public void respawn() {
        setHp(getMaxHp());
        setMp(getMaxMp());
        setLocation(new Vector2D(template.area.x + ThreadLocalRandom.current().nextInt(Math.max(1, template.area.width)), template.area.y));
        dead = false;
    }

    /**
     * @return a copy of where the npc is now
     */
    @Override
    public Vector2D getLocation() {
        return new Vector2D(motion.getX(System.currentTimeMillis()), super.getLocation().y);
    }

    /**
     * Puts the npc there, standing still
     */
    @Override
    public void setLocation(Vector2D location) {
        super.setLocation(location);
        motion = new NpcMotion(location.x, getMinX(), getMaxX(), System.currentTimeMillis());
    }

    public NpcMotion getMotion() {
        return motion;
    }

    public TemplateSpawnPoint getTemplate() {
        return template;
    }

    /**
     * The client pushes the npc back when it leaves these bounds
     */
    public int getMinX() {
        return getBounds().x;
    }

    public int getMaxX() {
        Rectangle bounds = getBounds();
        return bounds.x + bounds.width;
    }

    // some spawn points don't intersect with any foothold
    private Rectangle getBounds() {
        return template.foothold == null ? template.area : template.foothold.area;
    }

    public short getDirection() {
        return direction;
    }

    public void setDirection(short direction) {
        this.direction = direction;
    }
}
