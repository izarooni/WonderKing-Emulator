package com.izarooni.wkem.feature.console;

import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.magic.PacketOperations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;

/**
 * Commands typed in chat. The general commands and the bridge are started by the Backbone, after every feature had the
 * chance to register its own commands.
 */
public class ConsoleFeature implements Feature {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConsoleFeature.class);

    @Override
    public void init() {
        PacketOperations.Dev_Command.handler = DevCommandRequest.class;
    }

    @Override
    public String[] migrations() {
        return new String[]{"db/console.sql"};
    }

    @Override
    public void onGameEnter(Player player) {
        try {
            String reason = GameMasters.getReason(player.getUser().getId());
            if (reason != null) LOGGER.info("{} is a game master and can use commands ({})", player, reason);
        } catch (SQLException e) {
            LOGGER.error("Failed to look up the game master flag of {}", player, e);
        }
    }
}
