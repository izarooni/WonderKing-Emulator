package com.izarooni.wkem.event;

import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

/**
 * @author izarooni
 */
public class ItemMoveRequest extends PacketRequest {

    private short srcItemID, dstItemID;
    private byte srcPos, dstPos;

    @Override
    public boolean process(EndianReader reader) {
        srcItemID = reader.readShort();
        srcPos = reader.readByte();
        dstItemID = reader.readShort();
        dstPos = reader.readByte();
        if (reader.available() > 0) {
            getLogger().info("{}", reader.toString());
        } else {
            getLogger().info("({} , {}) ~ ({}, {})", srcItemID, srcPos, dstItemID, dstPos);
        }
        return false;
    }

    @Override
    public void run() {

    }

    public static EndianWriter getItemMove() {
        EndianWriter w = new EndianWriter();
        w.writeShort(PacketOperations.Item_Move.Id);
        w.write(1); // boolean

//        w.write();
//        w.write();
//
//        w.writeShort();
//        w.writeShort();
//        w.writeInt();
//        w.writeInt();
//        w.writeShort();
//
//        w.write();
//        w.write();
//        w.write();
//
//        w.writeShort();
//        w.writeShort();
//        w.writeInt();
//        w.writeInt();
//        w.writeShort();
//
//        w.writeInt();
        return w;
    }
}
