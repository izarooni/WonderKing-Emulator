package com.izarooni.wkem.feature.skills;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.GamePacketCreator;

/**
 * 16 bytes [00419720]
 */
public class SkillCastRequest extends PacketRequest {

    private int playerID, skillID, direction, x, y;

    @Override
    public boolean process(EndianReader reader) {
        reader.readByte(); // 0 - 1 if used from a quick slot
        reader.readByte(); // 1 - quick slot
        playerID = reader.readShort(); // 2
        skillID = reader.readShort() & 0xFFFF; // 4
        direction = reader.readByte() < 0 ? -1 : 1; // 6
        reader.readByte(); // 7 - level; the server knows better
        x = reader.readShort(); // 8
        y = reader.readShort(); // 10
        reader.readInt(); // 12 - number of the attack

        Player player = getUser().getPlayer();
        return player != null && player.getMap() != null && player.getId() == playerID;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        TemplateSkill t = SkillFactory.get(skillID);
        int level = Skills.getUsableLevel(player, t);
        if (level == 0 || !Skills.startCast(player, t, level)) {
            getLogger().info("{} can't use skill {} (level {})", player.getUsername(), skillID, level);
            // the client doesn't wait for permission, show what it really has left
            Skills.send(player, GamePacketCreator.getPlayerHpMp(player));
            return;
        }
        Skills.broadcast(player.getMap(), SkillPacketCreator.getSkillCast(player, skillID, level, direction, x, y));
    }
}
