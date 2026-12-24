package com.izarooni.wkem.feature;

import com.izarooni.wkem.life.Player;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * Test commands, usable from in-game chat and the development console
 */
public class Commands {

    public interface Handler {
        /**
         * @return text shown to whoever ran the command
         */
        String run(Player player, String[] args) throws Exception;
    }

    public static class Command {
        public final String name, usage;
        public final Handler handler;

        Command(String name, String usage, Handler handler) {
            this.name = name;
            this.usage = usage;
            this.handler = handler;
        }
    }

    private static final Map<String, Command> commands = new TreeMap<>();

    private Commands() {
    }

    public static void register(String name, String usage, Handler handler) {
        if (commands.putIfAbsent(name, new Command(name, usage, handler)) != null) {
            throw new IllegalArgumentException("duplicate command " + name);
        }
    }

    public static Map<String, Command> getCommands() {
        return Collections.unmodifiableMap(commands);
    }
}
