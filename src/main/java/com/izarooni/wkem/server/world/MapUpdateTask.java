package com.izarooni.wkem.server.world;

import com.izarooni.wkem.feature.combat.Combat;
import com.izarooni.wkem.feature.skills.SkillEffects;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.util.Vector2D;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.*;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;

/**
 * @author izarooni
 */
public class MapUpdateTask implements Runnable {

    private static final Logger LOGGER = LoggerFactory.getLogger(MapUpdateTask.class);
    private final Channel channel;

    public MapUpdateTask(Channel channel) {
        this.channel = channel;
    }

    @Override
    public void run() {
        List<Map> activeAreas = channel.getMaps().stream()
                .filter(m -> !m.getPlayers().isEmpty())
                .collect(Collectors.toList());
        for (Map map : activeAreas) {
            try {
                doNpcMovement(map);
                Combat.update(map);
            } catch (RuntimeException e) {
                // the executor never runs a task again after it throws
                LOGGER.error("Failed to update {}", map, e);
            }
        }
    }

    private void doNpcMovement(Map map) {
        if (map.getNpcs() == null) return; // map has no spawn points
        for (Npc npc : map.getNpcs().values()) {
            if (npc.isDead()) continue;
            Rectangle area = npc.getTemplate().area;
            int
                    min = area.x,
                    max = area.x + area.width;

            Random rng = new Random();
            float x = ((rng.nextFloat() * (max - min + 1) + min));
            Vector2D location = npc.getLocation();
            var destination = new Vector2D(x, location.y);
            float speed = SkillEffects.getWalkSpeed(npc);
            if (speed == 0) {
                // stationary or stunned npc
                destination = location;
            }
            npc.setDirection((short) Integer.compare(destination.getX(), location.getX()));
            if (npc.getDirection() != 0) npc.getMotion().walk(destination.getX(), speed, System.currentTimeMillis());
            map.sendPacket(GamePacketCreator.getNpcMove(npc, destination, speed));
        }
    }
}
