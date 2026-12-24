package com.izarooni.wkem.feature.mining;

import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.scheduler.TaskExecutor;

/**
 * Digging for ore with a pickaxe
 */
public class MiningFeature implements Feature {

    @Override
    public void init() {
        PacketOperations.StartMining.handler = MiningStartRequest.class; // 343
        PacketOperations.StopMining.handler = MiningStopRequest.class; // 344

        TaskExecutor.executeRepeating(() -> Mining.update(System.currentTimeMillis()), Mining.UpdateInterval, Mining.UpdateInterval);
    }
}
