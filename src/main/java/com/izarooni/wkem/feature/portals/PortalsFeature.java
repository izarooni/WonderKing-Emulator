package com.izarooni.wkem.feature.portals;

import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.io.MapFactory;
import com.izarooni.wkem.io.meta.TemplateMap;
import com.izarooni.wkem.io.meta.TemplateMapPortal;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.scheduler.TaskExecutor;
import com.izarooni.wkem.util.Trunk;
import com.izarooni.wkem.util.Vector2D;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.stream.Collectors;

public class PortalsFeature implements Feature {

    private static final Logger LOGGER = LoggerFactory.getLogger(PortalsFeature.class);
    private static final int DefaultMapID = 301; // same as the default of players.map_id

    @Override
    public void init() {
        PacketOperations.PlayerRevive.handler = PlayerReviveRequest.class;
        PacketOperations.UseWarper.handler = WarperRequest.class; // 252
        MapTransfers.onEnter(player -> TaskExecutor.executeAsynchronously(() -> saveNow(player)));

        Commands.register("goto", "goto <map> [x y]", (player, args) -> {
            if (args.length != 1 && args.length != 3) return "goto <map> [x y]";
            int mapID = Integer.parseInt(args[0]);
            Vector2D location = args.length == 1 ? null : new Vector2D(Integer.parseInt(args[1]), Integer.parseInt(args[2]));
            return MapTransfers.transfer(player, mapID, location) ? "moved to " + MapFactory.get(mapID) : "no such map " + mapID;
        });
        Commands.register("portals", "portals", (player, args) -> {
            TemplateMap map = player.getMap().getTemplate();
            return map.portals.stream().map(PortalsFeature::describe).collect(Collectors.joining("\n", map + "\n", ""));
        });
        Commands.register("useportal", "useportal <destination map>", (player, args) -> {
            if (args.length != 1) return "useportal <destination map>";
            return MapTransfers.usePortal(player, Integer.parseInt(args[0])) ? "ok" : "refused";
        });
        Commands.register("town", "town", (player, args) -> MapTransfers.revive(player) ? "ok" : "no town");
    }

    private static String describe(TemplateMapPortal portal) {
        TemplateMap destination = MapFactory.get(portal.destinationID);
        return String.format("%d %s at %d,%d%s", portal.destinationID, destination == null ? "(missing)" : destination.name,
                portal.getCenter().getX(), portal.getCenter().getY(), portal.hidden ? " (hidden)" : "");
    }

    @Override
    public String[] migrations() {
        return new String[]{"db/portals.sql"};
    }

    @Override
    public void load(Connection con, Player player) throws SQLException {
        if (MapFactory.get(player.getMapId()) == null) {
            LOGGER.warn("{} was in map {} which has no data", player, player.getMapId());
            player.setMapId(DefaultMapID);
        }
        TemplateMap map = MapFactory.get(player.getMapId());
        if (map == null) return;

        player.setLocation(MapTransfers.getSpawn(map));
        try (PreparedStatement ps = con.prepareStatement("select x, y from player_positions where player_id = ? and map_id = ?")) {
            ps.setInt(1, player.getId());
            ps.setInt(2, player.getMapId());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return;
                int x = rs.getInt("x"), y = rs.getInt("y");
                // the client reports y = 0 while in the air [00461FA0]
                if (x > 0 && x < map.mapWidth && y > 0 && y < map.mapHeight) {
                    player.setLocation(new Vector2D(x, y));
                }
            }
        }
    }

    @Override
    public void save(Connection con, Player player) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("merge into player_positions (player_id, map_id, x, y) key (player_id) values (?, ?, ?, ?)")) {
            ps.setInt(1, player.getId());
            ps.setInt(2, player.getMapId());
            ps.setInt(3, player.getLocation().getX());
            ps.setInt(4, player.getLocation().getY());
            ps.executeUpdate();
        }
    }

    private void saveNow(Player player) {
        try (Connection con = Trunk.getConnection()) {
            saveMap(con, player);
        } catch (SQLException e) {
            LOGGER.error("Failed to save the position of {}", player, e);
        }
    }

    void saveMap(Connection con, Player player) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("update players set map_id = ? where id = ?")) {
            ps.setInt(1, player.getMapId());
            ps.setInt(2, player.getId());
            ps.executeUpdate();
        }
        save(con, player);
        if (!con.getAutoCommit()) con.commit();
    }
}
