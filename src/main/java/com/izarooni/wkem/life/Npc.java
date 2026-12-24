package com.izarooni.wkem.life;

import com.izarooni.wkem.io.NpcFactory;
import com.izarooni.wkem.io.meta.TemplateNpc;
import com.izarooni.wkem.io.meta.TemplateSpawnPoint;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.util.Vector2D;

import java.awt.*;

/**
 * @author izarooni
 */
public class Npc extends Entity {

    private final TemplateSpawnPoint template;
    private short direction;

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
