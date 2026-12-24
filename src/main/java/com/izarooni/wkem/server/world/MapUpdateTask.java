package com.izarooni.wkem.server.world;

import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.util.Vector2D;

import java.awt.*;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;

/**
 * @author izarooni
 */
public class MapUpdateTask implements Runnable {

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
            doNpcMovement(map);
        }
    }

    private void doNpcMovement(Map map) {
        if (map.getNpcs() == null) return; // map has no spawn points
        for (Npc npc : map.getNpcs().values()) {
            Rectangle area = npc.getTemplate().area;
            int
                    min = area.x,
                    max = area.x + area.width;

            Random rng = new Random();
            float x = ((rng.nextFloat() * (max - min + 1) + min));
            var destination = new Vector2D(x, npc.getLocation().y);
            if (npc.getVelocity().x == 0) {
                // stationary npc
                destination = npc.getLocation();
            }
            npc.setDirection((short) Integer.compare(destination.getX(), npc.getLocation().getX()));
            map.sendPacket(GamePacketCreator.getNpcMove(npc, destination));
            npc.setLocation(destination);
        }
    }
}
