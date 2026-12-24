package com.izarooni.wkem.feature.cashshop;

import com.izarooni.wkem.event.PacketRequest;
import com.izarooni.wkem.packet.accessor.EndianReader;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.regex.Pattern;

import static com.izarooni.wkem.feature.cashshop.CashPacketCreator.Ok;

/**
 * Coupons are made with the "coupon" command
 */
// [00596BD0]
public class CashCouponRequest extends PacketRequest {

    // [004D30A0]
    private static final int
            NoSlots = 1,
            Failed = -100, // "no user info" is the closest to an internal error
            Incorrect = -200,
            UsesExceeded = -203,
            Used = -208;

    private static final Pattern CODE = Pattern.compile("[0-9A-Za-z]{4}(-[0-9A-Za-z]{4}){3}");

    private String code;

    static boolean isCode(String s) {
        return CODE.matcher(s).matches();
    }

    @Override
    public boolean process(EndianReader reader) {
        code = reader.readAsciiString(19);
        if (getUser().getPlayer() == null) return false;
        if (!isCode(code)) {
            getUser().sendPacket(CashPacketCreator.getCoupon(Incorrect, (short) 0, 0));
            return false;
        }
        return true;
    }

    @Override
    public void run() {
        int status = CashShop.execute(getUser().getPlayer(), this::redeem);
        if (status != Ok) {
            getUser().sendPacket(CashPacketCreator.getCoupon(status == CashPacketCreator.Error ? Failed : status, (short) 0, 0));
        }
    }

    private int redeem(CashTransaction t) throws SQLException {
        Connection con = t.getConnection();
        short itemID;
        int amount;
        byte duration;
        try (PreparedStatement ps = con.prepareStatement("select * from cash_coupons where code = ?")) {
            ps.setString(1, code);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return Incorrect;
                itemID = rs.getShort("item_id");
                amount = rs.getInt("amount");
                duration = rs.getByte("duration");
            }
        }
        try (PreparedStatement ps = con.prepareStatement("select 1 from cash_coupon_uses where code = ? and account_id = ?")) {
            ps.setString(1, code);
            ps.setInt(2, t.getAccountID());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return Used;
            }
        }
        // other accounts may use it at the same time
        try (PreparedStatement ps = con.prepareStatement("update cash_coupons set uses_left = uses_left - 1 where code = ? and uses_left > 0")) {
            ps.setString(1, code);
            if (ps.executeUpdate() != 1) return UsesExceeded;
        }
        try (PreparedStatement ps = con.prepareStatement("insert into cash_coupon_uses (code, account_id) values (?, ?)")) {
            ps.setString(1, code);
            ps.setInt(2, t.getAccountID());
            ps.executeUpdate();
        }
        if (itemID == 0) {
            if (!t.gain(amount, 0)) return UsesExceeded;
        } else {
            if (!CashCatalogue.isCash(itemID)) return Incorrect;
            if (t.getFreeSlots() < 1) return NoSlots;
            t.add(itemID, amount, duration);
        }
        t.send(CashPacketCreator.getCoupon(Ok, itemID, amount));
        t.send(CashPacketCreator.getInventory(t)); // the reply has neither the balance nor the slot
        return Ok;
    }
}
