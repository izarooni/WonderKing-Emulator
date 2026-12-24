package com.izarooni.wkem.feature.console;

import com.izarooni.wkem.client.User;
import com.izarooni.wkem.event.PlayerChatRequest;
import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.life.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs {@link Commands} for chat and for the bridge
 */
public class Console {

    private static final Logger LOGGER = LoggerFactory.getLogger(Console.class);

    /**
     * Not a player id (those are below 4000): the client shows the line as a system message, without a chat bubble.
     * It isn't 7000 because that one hides a line equal to the previous one. [004F5F40]
     */
    static final short SystemMessage = 7001;
    // the client copies the text into a 256 byte buffer [00448EB0]
    static final int MaxLineLength = 200;
    static final int MaxLines = 30;

    private static final Object lock = new Object();

    private Console() {
    }

    /**
     * @param text what the client sent, "name : message". The message itself may contain " : "
     */
    public static String getMessage(String playerName, String text) {
        String prefix = playerName + " : ";
        return text.startsWith(prefix) ? text.substring(prefix.length()) : text;
    }

    /**
     * @return true if the text was a command, which nobody else should see
     */
    public static boolean handleChat(User user, String text) {
        String message = getMessage(user.getPlayer().getUsername(), text).trim();
        if (!message.startsWith("/")) return false;
        runFromClient(user, message);
        return true;
    }

    /**
     * Runs a command that a client asked for, if its account is allowed to, and shows the result to that client only
     */
    static void runFromClient(User user, String line) {
        String reply;
        try {
            if (GameMasters.isGameMaster(user.getId())) {
                LOGGER.info("{} runs '{}'", user.getPlayer(), line);
                reply = run(user.getPlayer(), line);
            } else {
                LOGGER.warn("{} is not a game master and tried '{}'", user.getPlayer(), line);
                reply = "Commands are for game masters only";
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to look up the game master flag of {}", user, e);
            reply = "Can't check if you are a game master";
        } catch (CommandException e) {
            reply = e.getMessage();
        }
        for (String s : splitLines(reply)) {
            user.sendPacket(PlayerChatRequest.getChatText(SystemMessage, s));
        }
    }

    /**
     * No permission check.
     *
     * @param line command with or without the leading slash
     */
    public static String run(Player player, String line) throws CommandException {
        String[] words = line.trim().split("\\s+");
        String name = words[0].startsWith("/") ? words[0].substring(1) : words[0];
        Commands.Command command = find(name);
        if (command == null) throw new CommandException("Unknown command '" + name + "', see /help");

        String[] args = new String[words.length - 1];
        System.arraycopy(words, 1, args, 0, args.length);
        try {
            String output;
            // chat and the bridge run on different threads. This is not a lock on the player because features may
            // hold one of their own while they call each other
            synchronized (lock) {
                output = command.handler.run(player, args);
            }
            return output == null ? "" : output;
        } catch (CommandException e) {
            throw e;
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            // handlers parse their arguments without checking them
            LOGGER.debug("bad arguments for '{}'", line, e);
            throw new CommandException("Syntax: " + getSyntax(command));
        } catch (Exception e) {
            LOGGER.error("Command '{}' failed for {}", line, player, e);
            throw new CommandException("/" + command.name + " failed: " + e);
        }
    }

    static Commands.Command find(String name) {
        Commands.Command command = Commands.getCommands().get(name);
        if (command != null) return command;
        for (Commands.Command c : Commands.getCommands().values()) {
            if (c.name.equalsIgnoreCase(name)) return c;
        }
        return null;
    }

    /**
     * Some usages repeat the name of the command and some don't
     */
    static String getSyntax(Commands.Command c) {
        String usage = c.usage == null ? "" : c.usage.trim();
        if (usage.equals(c.name) || usage.startsWith(c.name + " ")) return "/" + usage;
        return ("/" + c.name + " " + usage).trim();
    }

    static List<String> splitLines(String text) {
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\n")) {
            // the last byte of a chat text changes how it's displayed when it's 1 or 2 [00448EB0]
            line = line.replaceAll("\\p{Cntrl}", " ").replaceAll("[^ -~\\u00A0-\\u00FF]", "?").trim();
            while (line.length() > MaxLineLength) {
                int end = line.lastIndexOf(' ', MaxLineLength);
                if (end <= 0) end = MaxLineLength;
                lines.add(line.substring(0, end));
                line = line.substring(end).trim();
            }
            if (!line.isEmpty()) lines.add(line);
        }
        if (lines.size() > MaxLines) {
            int hidden = lines.size() - MaxLines + 1;
            lines = new ArrayList<>(lines.subList(0, MaxLines - 1));
            lines.add("... " + hidden + " more lines");
        }
        return lines;
    }
}
