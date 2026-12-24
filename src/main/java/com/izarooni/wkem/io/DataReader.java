package com.izarooni.wkem.io;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Set;

/**
 * @author izarooni
 * @author ProjectInfinity
 */
public class DataReader {

    private static final Logger LOGGER = LoggerFactory.getLogger(DataReader.class);
    /** the client reads these without decrypting them */
    private static final Set<String> PlainFiles = Set.of(
            "SubSct1.dat", "SubSct2.dat", "MissionGiftData.dat", "CollectionClientData.ccb");

    public static void createCache() throws IOException {
        ItemFactory.loadBaseItemData();
        LOGGER.info("{} 'baseitemdata' entries cached", ItemFactory.baseItemData.size());
        MapFactory.createCache();
        LOGGER.info("{} map templates cached", MapFactory.templateMaps.size());
        NpcFactory.loadNpcStatData();
        LOGGER.info("{} npc templates cached", NpcFactory.templateNpcs.size());
    }

    /**
     * @param name path inside of the value folder
     */
    public static File getFile(String name) {
        return new File(Config.Data.Folder, name);
    }

    /**
     * Opens a file of the value folder, decrypted if {@link Config.Data#Encrypted} is set
     */
    public static InputStream openFile(File file) throws IOException {
        byte[] data = Files.readAllBytes(file.toPath());
        if (Config.Data.Encrypted && !PlainFiles.contains(file.getName())) {
            magic_xor(data, data.length);
        }
        return new ByteArrayInputStream(data);
    }

    public static void magic_xor(byte[] dat, int fileSize) {
        for (int i = 0; i < fileSize; ++i) {
            dat[i] = (byte) (dat[i] ^ 197);
        }
    }
}
