package com.izarooni.wkem.feature.friends;

import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.util.List;

class NotePackets {

    // results of 364 [004CF2E0]
    static final int Sent = 0; // "Your message has been sent."
    static final int Failed = 1; // "Unable to send a message. Please try again later."
    static final int UnknownName = 2; // "Please enter the player's ID accurately."
    static final int RefusesMessages = 3; // "is refusing to receive messages."

    static final int PageSize = 13;
    static final int Pages = 7;
    static final int MaxLines = 5;
    static final int LineLength = 40;

    private NotePackets() {
    }

    // [004CF0B0], drawn by [0050C120]
    static EndianWriter getList(List<Notes.Note> notes) {
        EndianWriter w = create(PacketOperations.Mail_List, 2 + 55 * notes.size());
        w.write(0); // 0 - 1: "Failed to receive a message list."
        w.write(notes.size()); // 1
        for (Notes.Note n : notes) {
            w.writeInt(n.id); // 0
            w.writeInt(n.date.getMonthValue() * 100 + n.date.getDayOfMonth()); // 4 - 0 if the row is empty
            w.writeAsciiString(n.sender, 20); // 8
            w.writeAsciiString(n.getPreview(), 26); // 28 - must end with a null byte
            w.write(n.read ? 1 : 0); // 54
        }
        return w;
    }

    // [004CF1A0]
    static EndianWriter getNote(String[] lines) {
        EndianWriter w = create(PacketOperations.Mail_Read, 2 + 41 * lines.length);
        w.write(0); // 0
        w.write(lines.length); // 1
        for (int i = 0; i < lines.length; i++) {
            w.write(i); // 0
            w.writeAsciiString(lines[i], LineLength); // 1 - must end with a null byte
        }
        return w;
    }

    /**
     * Any result but 0 is an error, except for sending
     */
    static EndianWriter getResult(PacketOperations op, int result) {
        EndianWriter w = create(op, 1);
        w.write(result);
        return w;
    }

    private static EndianWriter create(PacketOperations op, int size) {
        EndianWriter w = new EndianWriter(2 + size);
        w.writeShort(op.Id);
        return w;
    }
}
