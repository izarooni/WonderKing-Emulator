package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

import java.sql.SQLException;

// [005298C0] [00615B40]
public class GameOptionsRequest extends PacketRequest {

    private byte[] options;

    @Override
    public boolean process(EndianReader reader) {
        options = reader.read(GameOptions.Size);
        return FriendsFeature.isInGame(getUser());
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        try {
            GameOptions.set(player, options);
        } catch (SQLException e) {
            getLogger().error("Failed to save the options of {}", player, e);
        }
    }
}
