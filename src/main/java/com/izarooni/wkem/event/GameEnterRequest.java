package com.izarooni.wkem.event;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.GamePacketCreator;
import com.izarooni.wkem.packet.magic.LoginPacketCreator;
import com.izarooni.wkem.server.Server;
import com.izarooni.wkem.server.world.Channel;
import com.izarooni.wkem.service.Backbone;
import org.apache.mina.core.session.IoSession;

/**
 * @author izarooni
 */
public class GameEnterRequest extends PacketRequest {

    private Player selectedPlayer;

    @Override
    public boolean process(EndianReader reader) {
        User user = getUser();
        if (user.getPlayer() != null) {
            getLogger().warn("{} entered the game twice", user.getPlayer());
            return false;
        }

        String accountUsername = reader.readAsciiString(20).trim();
        String password = reader.readAsciiString(32).trim();
        reader.readByte();
        int loginPosition = reader.readByte();
        String playerUsername = reader.readAsciiString(20);
        playerUsername = playerUsername.substring(0, playerUsername.indexOf('\0'));

        LoginPacketCreator result = user.login(accountUsername, password);
        if (result != LoginPacketCreator.LoginResponse_Ok) {
            getLogger().warn("incorrect credentials (acc_id: '{}')", accountUsername);
            return false;
        }
        selectedPlayer = findPlayer(user, playerUsername);
        if (selectedPlayer != null && endOtherSessions(selectedPlayer.getId())) {
            // the other session saved the character after it was loaded here
            result = user.login(accountUsername, password);
            selectedPlayer = result == LoginPacketCreator.LoginResponse_Ok ? findPlayer(user, playerUsername) : null;
        }
        if (selectedPlayer == null) {
            getLogger().warn("invalid character selection: {}", loginPosition);
            return false;
        } else if (selectedPlayer.getLoginPosition() != loginPosition) {
            getLogger().warn("character selection mismatch. got {} expected {}", loginPosition, selectedPlayer.getLoginPosition());
            return false;
        }
        return true;
    }

    private static Player findPlayer(User user, String username) {
        for (Player player : user.getPlayers()) {
            if (player != null && player.getUsername().equals(username)) return player;
        }
        return null;
    }

    /**
     * Every session saves its own copy of the items: whatever is dropped or traded away in one of two sessions would
     * be restored by the other
     *
     * @return true if there was another session
     */
    static boolean endOtherSessions(int playerID) {
        boolean found = false;
        for (Server server : Backbone.getServers()) {
            for (Channel channel : server.getChannels()) {
                Player player = channel.getPlayers().get(playerID);
                if (player == null) continue;
                User other = player.getUser();
                IoSession session = other.getSession();
                other.dispose(); // saves
                if (session != null) session.closeNow();
                channel.getPlayers().remove(playerID, player);
                found = true;
            }
        }
        return found;
    }

    @Override
    public void run() {
        User user = getUser();

        user.setPlayer(selectedPlayer);
        selectedPlayer.setUser(user);


        selectedPlayer.recalculate();
        user.sendPacket(GamePacketCreator.getPlayerInfo(selectedPlayer));

        Channel channel = user.getChannel();
        channel.getPlayers().put(selectedPlayer.getId(), selectedPlayer);
        channel.getMap(selectedPlayer.getMapId()).addEntity(selectedPlayer);
        // must be last: the client discards other packets until it has all parts of Game_Enter [00450900]
        Features.onGameEnter(selectedPlayer);
    }
}
