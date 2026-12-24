package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.packet.accessor.EndianWriter;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;

public class CashPacketCreator {

    /**
     * Messages the client has for its Item Mall and cash inventory. Not every packet knows every code
     */
    public static final byte
            Ok = 0,
            NoSpace = 1,
            NotEnoughCash = 2,
            Error = 3,
            NoSpaceForGift = 6,
            UnknownPlayer = 7,
            NotAvailable = 8, // for a gift: it was already received
            NotWearable = 14,
            TryAgainLater = 17,
            LevelTooLow = 18;

    private CashPacketCreator() {
    }

    /**
     * A reply of only a code; {@link #Ok} is accepted for the operations whose success has no body
     */
    public static EndianWriter getStatus(PacketOperations op, int status) {
        EndianWriter w = new EndianWriter(3);
        w.writeShort(op.Id);
        w.write(status);
        return w;
    }

    // [004C7E60]
    public static EndianWriter getServerClock() {
        EndianWriter w = new EndianWriter(10);
        w.writeShort(PacketOperations.Unk0x00BA.Id);
        w.writeInt(CashItem.now()); // 0
        w.writeInt(0); // 4 - only used modulo 1000
        return w;
    }

    /**
     * Loads the Item Mall. The client copies its balance when the map is loaded, so {@link #getInventory} goes first
     */
    // [00455320] case 6
    public static EndianWriter getShopEnter() {
        EndianWriter w = new EndianWriter(6);
        w.writeShort(PacketOperations.MapTransfer.Id);
        w.write(0);
        w.write(6);
        w.writeShort(CashShop.MAP_ID);
        return w;
    }

    /**
     * "You cannot move."
     */
    // [00455320]
    public static EndianWriter getMapTransferDenied() {
        return getStatus(PacketOperations.MapTransfer, 1);
    }

    /**
     * 10 bytes
     */
    private static void encodeSlot(EndianWriter w, byte slot, CashItem item) {
        w.write(slot); // 0
        CashItem.encode(w, item); // 1
    }

    // [004D2AB0]
    public static EndianWriter getInventory(CashTransaction t) {
        EndianWriter w = new EndianWriter(13 + 10 * (t.getInventory().size() + t.getEquipped().size()));
        w.writeShort(PacketOperations.CashInventory.Id);
        w.writeInt(t.getBalance()); // 0
        w.writeInt(t.getPoints()); // 4
        w.write(CashTransaction.BAGS); // 8
        w.write(t.getInventory().size()); // 9
        for (CashItem item : t.getInventory()) {
            encodeSlot(w, item.getInventorySlot(), item);
        }
        w.write(t.getEquipped().size());
        for (CashItem item : t.getEquipped()) {
            encodeSlot(w, item.getInventorySlot(), item);
        }
        return w;
    }

    /**
     * Shows the current content of only some inventory slots
     */
    // [004CDDB0]
    public static EndianWriter getUpdate(CashTransaction t, Collection<Byte> slots) {
        EndianWriter w = new EndianWriter(4 + 10 * slots.size());
        w.writeShort(PacketOperations.UpdateInventory.Id);
        w.write(slots.size());
        for (byte slot : slots) {
            encodeSlot(w, slot, t.getItem(slot));
        }
        w.write(0); // equip count
        return w;
    }

    // [004CC5D0]
    public static EndianWriter getBuy(CashTransaction t, Collection<CashItem> items) {
        EndianWriter w = new EndianWriter(12 + 10 * items.size());
        w.writeShort(PacketOperations.CashBuyItem.Id);
        w.write(Ok); // 0
        w.writeInt(t.getBalance()); // 1
        w.writeInt(t.getPoints()); // 5
        w.write(items.size()); // 9
        for (CashItem item : items) {
            encodeSlot(w, item.getInventorySlot(), item); // 10
        }
        return w;
    }

    // [004CC7C0]
    public static EndianWriter getGiftSent(int balance) {
        EndianWriter w = new EndianWriter(7);
        w.writeShort(PacketOperations.Unk0x0100.Id);
        w.write(Ok); // 0
        w.writeInt(balance); // 1
        return w;
    }

    // [004CC920]
    public static EndianWriter getGiftPage(int page, List<CashGift> gifts) {
        EndianWriter w = new EndianWriter(6 + 44 * gifts.size());
        w.writeShort(PacketOperations.GiftBox.Id);
        w.write(Ok); // 0
        w.writeShort(page); // 1
        w.write(gifts.size()); // 3
        for (CashGift gift : gifts) {
            LocalDateTime sentAt = LocalDateTime.ofInstant(Instant.ofEpochSecond(gift.sentAt), ZoneId.systemDefault());
            w.writeInt(gift.id); // 0
            w.write(gift.type); // 4
            // the client uses the name as a format string
            w.writeAsciiString(gift.sender.replace('%', '_'), 20); // 5
            w.writeShort(gift.itemID); // 25
            w.writeShort(gift.quantity); // 27
            w.write(gift.duration); // 29 - unproven
            w.write(sentAt.getYear() % 100); // 30
            w.write(sentAt.getMonthValue()); // 31
            w.write(sentAt.getDayOfMonth()); // 32
            w.skip(11); // 33 - unknown
        }
        return w;
    }

    /**
     * Lights up the gift box button until it is clicked
     */
    // [004FA430]
    public static EndianWriter getGiftAlert() {
        EndianWriter w = new EndianWriter(2);
        w.writeShort(PacketOperations.AlertGiftBox.Id);
        return w;
    }

    // [004CC9E0]
    public static EndianWriter getGiftReceived(CashItem item) {
        EndianWriter w = new EndianWriter(14);
        w.writeShort(PacketOperations.ReceiveGift.Id);
        w.write(Ok); // 0
        w.write(1); // 1
        encodeSlot(w, item.getInventorySlot(), item); // 2
        return w;
    }

    /**
     * 19 bytes
     */
    // [004CCB10]
    public static EndianWriter getEquip(CashTransaction t, byte slot, byte equipSlot) {
        CashItem equip = t.getEquip(equipSlot);
        EndianWriter w = new EndianWriter(21);
        w.writeShort(PacketOperations.CashEquip.Id);
        w.write(Ok); // 0
        encodeSlot(w, slot, t.getItem(slot)); // 1
        w.write(equipSlot); // 11
        w.writeShort(equip == null ? 0 : equip.getId()); // 12
        CashItem.encodeTime(w, equip); // 14
        return w;
    }

    /**
     * 19 bytes
     */
    // [004CCBB0]
    public static EndianWriter getUnequip(CashTransaction t, byte equipSlot, byte slot) {
        CashItem equip = t.getEquip(equipSlot);
        EndianWriter w = new EndianWriter(21);
        w.writeShort(PacketOperations.CashUnequip.Id);
        w.write(Ok); // 0
        w.write(equipSlot); // 1
        w.writeShort(equip == null ? 0 : equip.getId()); // 2
        CashItem.encodeTime(w, equip); // 4
        encodeSlot(w, slot, t.getItem(slot)); // 9
        return w;
    }

    /**
     * 21 bytes
     */
    // [004CCEE0]
    public static EndianWriter getMove(CashTransaction t, byte src, byte dst) {
        EndianWriter w = new EndianWriter(23);
        w.writeShort(PacketOperations.CashMove.Id);
        w.write(Ok); // 0
        encodeSlot(w, src, t.getItem(src)); // 1
        encodeSlot(w, dst, t.getItem(dst)); // 11
        return w;
    }

    // [004D2C70]
    public static EndianWriter getItemUse(CashTransaction t, Collection<Byte> slots) {
        EndianWriter w = new EndianWriter(4 + 10 * slots.size());
        w.writeShort(PacketOperations.CashItemUse.Id);
        w.write(Ok); // 0
        w.write(slots.size()); // 1
        for (byte slot : slots) {
            encodeSlot(w, slot, t.getItem(slot)); // 2
        }
        return w;
    }

    // [004CCCD0]
    public static EndianWriter getExpiredItems(Collection<Byte> slots) {
        return getExpired(PacketOperations.Unk0x010A, slots);
    }

    // [004CCDB0]
    public static EndianWriter getExpiredEquips(Collection<Byte> slots) {
        return getExpired(PacketOperations.Unk0x010B, slots);
    }

    private static EndianWriter getExpired(PacketOperations op, Collection<Byte> slots) {
        EndianWriter w = new EndianWriter(3 + 10 * slots.size());
        w.writeShort(op.Id);
        w.write(slots.size());
        for (byte slot : slots) {
            encodeSlot(w, slot, null);
        }
        return w;
    }

    /**
     * @param kind   0 or 1 only differ in color, 2 also shows a balloon with the look of the item
     * @param text   "name : message", under 200 characters
     * @param itemID only for kind 2
     */
    // [004D2EA0]
    public static EndianWriter getMegaphone(int kind, String text, short itemID) {
        EndianWriter w = new EndianWriter(6 + text.length());
        w.writeShort(PacketOperations.PurpleAnnouncement.Id);
        w.write(kind); // 0
        w.write(text.length()); // 1
        w.writeAsciiString(text); // 2
        if (kind == 2) w.writeShort(itemID);
        return w;
    }

    /**
     * 7 bytes
     *
     * @param itemID 0 if the coupon gave balance
     * @param amount the balance given
     */
    // [004D30A0]
    public static EndianWriter getCoupon(int code, short itemID, int amount) {
        EndianWriter w = new EndianWriter(9);
        w.writeShort(PacketOperations.Unk0x013A.Id);
        w.writeInt(code); // 0
        w.write(itemID == 0 ? 1 : 0); // 4
        w.writeShort(itemID == 0 ? amount : itemID); // 5
        return w;
    }
}
