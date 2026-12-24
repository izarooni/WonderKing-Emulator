package com.izarooni.wkem.feature.combat;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.server.world.Map;

/**
 * The client decides what hits, rolls the damage and reports it here
 * <p>
 * [004E2710]
 */
public class DamageRequest extends PacketRequest {

    static final int ToPlayer = 0;
    static final int ToNpc = 1;
    static final int ToCompanion = 2; // whatever the player summoned; it has its own HP [0044B270]

    /**
     * Player locations are only updated by movement packets and npc locations are an estimate, so this only stops
     * hits from the other side of a map. TODO placeholder
     */
    private static final int MaxDistance = 1500;

    private byte type, skillLevel;
    private int targetID, knockback, damage, attackerID, skillID;

    @Override
    public boolean process(EndianReader reader) {
        // 29 bytes
        if (reader.available() < 29) return false;
        type = reader.readByte(); // 0
        targetID = reader.readShort() & 0xFFFF; // 1
        knockback = reader.readShort() & 0xFFFF; // 3 - see NpcMotion.getDirection
        damage = reader.readShort() & 0xFFFF; // 5
        reader.readByte(); // 7 - source of the damage; 3 is a fall [00457620]
        attackerID = reader.readShort() & 0xFFFF; // 8
        skillID = reader.readShort() & 0xFFFF; // 10
        skillLevel = reader.readByte(); // 12 - 0 for basic attacks
        // 13 - byte critical, 14 - byte element bonus, 15 - byte, 16 - byte, 17 - int, 21 - int, 25 - int
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null || player.getMap() == null || player.getHp() < 1) return;

        if (type == ToNpc) {
            hitNpc(player, player.getMap());
        } else if (type == ToPlayer && targetID == player.getId()) {
            // only hurts the sender, so there's nothing to gain from a value that's too high
            Combat.damagePlayer(player, damage);
        }
    }

    private void hitNpc(Player player, Map map) {
        if (attackerID != player.getId() || damage < 1 || map.getNpcs() == null) return;
        Npc npc = map.getNpcs().get(targetID);
        if (npc == null || !HitLimiter.allow(player)) return;
        if (player.getLocation().distance(npc.getLocation()) > MaxDistance) {
            getLogger().warn("{} hit {} from too far away", player, npc);
            return;
        }
        int max = DamageLimit.of(player, npc, skillID, skillLevel);
        if (max < 1) {
            getLogger().warn("{} used invalid skill {} level {}", player, skillID, skillLevel);
            return;
        }
        if (damage > max) getLogger().warn("{} reported {} damage, limited to {}", player, damage, max);
        if (!Combat.damageNpc(player, map, npc, Math.min(damage, max), NpcMotion.getDirection(knockback)) && npc.isDead()) {
            // the client still has it alive
            getUser().sendPacket(GamePacketCreator.getNpcDisappear(npc.getObjectID()));
        }
    }
}
