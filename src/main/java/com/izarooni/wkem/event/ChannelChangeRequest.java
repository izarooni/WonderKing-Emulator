package com.izarooni.wkem.event;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.feature.portals.MapPackets;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Channel;
import com.izarooni.wkem.server.world.Map;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.service.Backbone;

import java.util.List;

/**
 * @author izarooni
 */
public class ChannelChangeRequest extends PacketRequest {

    private short channelID;

    @Override
    public boolean process(EndianReader reader) {
        channelID = reader.readShort();
        return true;
    }

    @Override
    public void run() {
        User user = getUser();
        Player player = user.getPlayer();
        Channel ch = user.getChannel();
        if (channelID == ch.getId()) {
            return;
        }

        List<Channel> channels = Backbone.getServers().get(ch.getServerId()).getChannels();
        if (channelID < 0 || channelID >= channels.size() || player.getMap() == null) {
            user.sendPacket(MapPackets.getFailed(PacketOperations.Channel_Change));
            return;
        }
        Channel channel = channels.get(channelID);
        Map newMap = channel.getMap(player.getMapId());
        // client socket doesn't change...
        channel.getPlayers().put(player.getId(), player); // first, or friends and guilds could see them offline
        ch.getPlayers().remove(player.getId(), player);
        user.setChannel(channel);
        newMap.enter(player, PacketOperations.Channel_Change); // respawn character in new channel map instance
    }
}
