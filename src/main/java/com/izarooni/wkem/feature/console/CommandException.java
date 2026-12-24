package com.izarooni.wkem.feature.console;

/**
 * A command was refused; the message is shown to whoever ran it
 */
public class CommandException extends Exception {

    public CommandException(String message) {
        super(message);
    }
}
