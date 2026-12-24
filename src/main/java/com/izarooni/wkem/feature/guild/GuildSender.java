package com.izarooni.wkem.feature.guild;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Sends packets in the order they were created. While a player enters a map their client discards everything else, which
 * would leave it with an outdated list of members. Entering a map holds the lock of the player; since nothing else is
 * locked here, waiting for it is safe.
 */
class GuildSender {

    private static final Logger LOGGER = LoggerFactory.getLogger(GuildSender.class);
    private static final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "guilds");
        t.setDaemon(true);
        return t;
    });

    private GuildSender() {
    }

    static void send(Player player, EndianWriter w) {
        executor.execute(() -> {
            synchronized (player) {
                User user = player.getUser();
                if (user != null) user.sendPacket(w);
            }
        });
    }

    static void repeat(Runnable task, int seconds) {
        executor.scheduleWithFixedDelay(() -> {
            try {
                task.run();
            } catch (RuntimeException e) { // it wouldn't run again
                LOGGER.error("Failed to update guilds", e);
            }
        }, seconds, seconds, TimeUnit.SECONDS);
    }

    /**
     * Waits until everything created so far is sent, for tests
     */
    static void flush() throws Exception {
        executor.submit(() -> {
        }).get();
    }
}
