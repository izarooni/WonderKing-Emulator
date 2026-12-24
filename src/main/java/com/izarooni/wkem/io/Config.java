package com.izarooni.wkem.io;

import com.izarooni.wkem.service.Backbone;
import org.ini4j.Wini;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * @author izarooni
 */
public class Config {

    public static boolean load(String fileName) {
        try {
            if (fileName == null) fileName = FILE_NAME;
            File file = new File(fileName);
            if (!file.exists() && file.createNewFile()) {
                wini = new Wini(Backbone.class.getClassLoader().getResource(fileName));
                wini.setFile(file);
                wini.store(wini.getFile());
                LOGGER.info("Created configuration file, server will be hosted on localhost:10001 by default");
            } else {
                (wini = new Wini(file)).load();
            }
            return true;
        } catch (IOException e) {
            LOGGER.error("Failed to config settings file '{}'", fileName, e);
        }
        return false;
    }

    public static void save() throws IOException {
        wini.store(wini.getFile());
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(Config.class);
    private static final String FILE_NAME = "server.ini";
    private static Wini wini;

    private Config() {

    }

    private static String get(String section, String key, String defaultValue) {
        String value = wini.get(section, key);
        return value == null || value.trim().isEmpty() ? defaultValue : value.trim();
    }

    public static class Server {

        static {
            Address = wini.get("server", "ip", String.class);
            Port = wini.get("server", "port", int.class);
            ServerCount = wini.get("server", "worlds", int.class);
            ChannelCount = wini.get("server", "channels", int.class);
            AutoRegister = wini.get("server", "auto_register", boolean.class);
        }

        public static String Address;
        public static int Port;
        public static int ServerCount;
        public static int ChannelCount;
        public static boolean AutoRegister;
    }

    /**
     * Optional like the console section
     */
    public static class Data {

        static {
            if (wini == null) load(null); // tests read game files without starting the server
            Folder = new File(get("data", "path", "value"));
            Encrypted = Boolean.parseBoolean(get("data", "encrypted", "true"));
        }

        /** the value folder */
        public static File Folder;
        /** whether the value folder has the original files of the game, or decrypted ones */
        public static boolean Encrypted;
    }

    /**
     * Every key is optional; server.ini files created before this section existed don't have them
     */
    public static class Console {

        static {
            GameMasters = Arrays.stream(get("game_masters", "").split(","))
                    .map(s -> s.trim().toLowerCase()).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
            FirstAccountGameMaster = Boolean.parseBoolean(get("first_account_gm", "true"));
            BridgeEnabled = Boolean.parseBoolean(get("bridge", "false"));
            BridgePort = Integer.parseInt(get("bridge_port", "47801"));
        }

        private static String get(String key, String defaultValue) {
            return Config.get("console", key, defaultValue);
        }

        public static Set<String> GameMasters; // account names
        public static boolean FirstAccountGameMaster;
        public static boolean BridgeEnabled;
        public static int BridgePort;
    }
}
