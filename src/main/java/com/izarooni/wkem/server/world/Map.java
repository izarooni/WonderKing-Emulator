package com.izarooni.wkem.server.world;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.combat.MapDrops;
import com.izarooni.wkem.feature.portals.MapPackets;
import com.izarooni.wkem.feature.portals.MapTransfers;
import com.izarooni.wkem.io.MapFactory;
import com.izarooni.wkem.io.NpcFactory;
import com.izarooni.wkem.io.meta.TemplateMap;
import com.izarooni.wkem.io.meta.TemplateMapPortal;
import com.izarooni.wkem.io.meta.TemplateSpawnPoint;
import com.izarooni.wkem.life.Entity;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.util.Disposable;
import com.izarooni.wkem.util.PacketAnnouncer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * @author izarooni
 */
public class Map implements PacketAnnouncer, Disposable {

    private static final Logger LOGGER = LoggerFactory.getLogger(Map.class);
    private static final int MaxNpcs = 500; // size of the client's npc array [004478D0]

    private final int id;
    private final TemplateMap template;
    // maybe convert to an EnumMap for entity types in the future
    private final ConcurrentHashMap<Integer, Player> players;
    private final ConcurrentHashMap<Integer, Npc> npcs;
    private final MapDrops drops = new MapDrops(this);
    private int lastNpcID;

    public Map(int id) {
        this.id = id;

        template = MapFactory.get(id);
        if (template == null) throw new IllegalArgumentException("no data for map " + id);
        players = new ConcurrentHashMap<>(10);
        npcs = new ConcurrentHashMap<>();
        if (template.spawnPoints != null) {
            for (TemplateSpawnPoint sp : template.spawnPoints) {
                if (NpcFactory.getNpc(sp.id) == null) {
                    LOGGER.warn("Unknown npc in {} of {}", sp, template);
                    continue;
                }
                addEntity(new Npc(sp));
            }
        }
    }

    @Override
    public String toString() {
        return "Map{" +
                "id=" + id +
                ", template=" + template +
                '}';
    }

    @Override
    public Stream<User> getUsers() {
        return players.values().stream().map(Player::getUser);
    }

    @Override
    public void dispose() {
        players.clear();
        npcs.clear();
    }

    public int getId() {
        return id;
    }

    public TemplateMap getTemplate() {
        return template;
    }

    public ConcurrentHashMap<Integer, Player> getPlayers() {
        return players;
    }

    public ConcurrentHashMap<Integer, Npc> getNpcs() {
        return npcs;
    }

    public MapDrops getDrops() {
        return drops;
    }

    public Optional<Player> findPlayer(Predicate<Player> p) {
        return players.values().stream().filter(p).findFirst();
    }

    public Optional<TemplateMapPortal> findPortal(Predicate<TemplateMapPortal> p) {
        return template.portals.stream().filter(p).findFirst();
    }

    public void addEntity(Entity entity) {
        if (entity instanceof Player) {
            Player player = (Player) entity;
            enter(player, player.getMap() == null ? PacketOperations.Game_Enter : PacketOperations.Map_Transfer);
        } else if (entity instanceof Npc) {
            addNpc((Npc) entity);
        }
    }

    /**
     * Moves the player from their current map, if any, to their location in this one
     *
     * @param op which kind of transfer the client expects, see {@link MapPackets}
     */
    public void enter(Player player, PacketOperations op) {
        synchronized (player) {
            Map oldMap = player.getMap();
            if (oldMap != null) {
                oldMap.removeEntity(player);
            }

            synchronized (this) { // nobody may enter or spawn between creating the lists and becoming visible
                player.setObjectID(player.getId());
                player.setMap(this);
                player.setMapId(getId());

                for (EndianWriter w : MapPackets.getEnterMap(op, player, this)) {
                    player.getUser().sendPacket(w);
                }
                sendPacket(GamePacketCreator.getPlayerAppear(player));
                players.put(player.getId(), player);
            }
        }
        // the client drops these if they come between the packets above
        drops.show(player.getUser());
        MapTransfers.entered(player);
    }

    private synchronized void addNpc(Npc npc) {
        for (int i = 1; i < MaxNpcs; i++) {
            int objectID = (lastNpcID + i) % MaxNpcs;
            if (objectID == 0 || npcs.containsKey(objectID)) continue;

            lastNpcID = objectID;
            npc.setObjectID(objectID);
            npcs.put(objectID, npc);
            sendPacket(GamePacketCreator.getNpcAppear(npc));
            return;
        }
        LOGGER.warn("Too many npcs in {}", template);
    }

    public synchronized void removeEntity(Entity entity) {
        if (entity instanceof Player) {
            Player player = (Player) entity;
            players.remove(player.getId(), player);
            player.setMap(null);

            sendPacket(GamePacketCreator.getPlayerDisappear(player));
        } else if (entity instanceof Npc && npcs.remove(entity.getObjectID(), entity)) {
            sendPacket(GamePacketCreator.getNpcDisappear(entity.getObjectID()));
        }
    }
}
