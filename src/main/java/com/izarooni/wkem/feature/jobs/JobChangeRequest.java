package com.izarooni.wkem.feature.jobs;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianReader;

/**
 * Answer to {@link JobsPacketCreator#getJobChangeOffer(int)} [00581F40] [004C6290]
 */
public class JobChangeRequest extends PacketRequest {

    private int job;

    @Override
    public boolean process(EndianReader reader) {
        // 0 - the offered stage, but also 2 for the third stage. The offer is remembered instead
        reader.readByte();
        // 1 - int, the client sets only the lowest byte for the first stage [00581EE0]
        job = reader.readInt() & 0xFF;
        return true;
    }

    @Override
    public void run() {
        Player player = getUser().getPlayer();
        if (player == null) return;

        int stage = JobsFeature.takeOffer(player);
        int result = stage == 0 ? JobsPacketCreator.JobChange_Error : Progress.changeJob(player, stage, job);
        if (result == JobsPacketCreator.JobChange_Ok) {
            getLogger().info("{} changed job to {}", player, Jobs.getName(job));
            Progress.refresh(player);
        } else {
            getLogger().warn("{} can't change job to {}, stage {}", player, job, stage);
        }
        getUser().sendPacket(JobsPacketCreator.getJobChangeResult(result));
    }
}
