package com.izarooni.wkem.feature.monsterbook;

import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;

/**
 * Cards of monsters are registered in a book. A full set of 3 turns the player into the monster for a while.
 */
public class MonsterBookFeature implements Feature {

    @Override
    public void init() throws Exception {
        MonsterBook.loadCollections();

        PacketOperations.Unk0x0165.handler = CardRegisterRequest.class; // 357
        PacketOperations.Unk0x0166.handler = CardListRequest.class; // 358
        PacketOperations.Unk0x0167.handler = CardTransformRequest.class; // 359
        PacketOperations.Unk0x0168.handler = CardWithdrawRequest.class; // 360

        Commands.register("mbcards", "[npc id] - put a set of monster cards in your bag, or list the monsters", (player, args) -> {
            if (args.length == 0) return listCollections(player);
            CardCollection c = parseCollection(args[0]);
            if (c == null) return "No cards of that monster";
            int kinds = c.cash ? 1 : CardCollection.CARD_COUNT, given = 0;
            for (int i = 0; i < kinds; i++) {
                if (PlayerGains.giveItem(player, c.cards[i], 1)) given++;
            }
            return String.format("Received %d of %d %s cards", given, kinds, c.name);
        });
        Commands.register("mbfill", "<npc id> [quantity] - add monster cards directly to your monster book", (player, args) -> {
            CardCollection c = args.length > 0 ? parseCollection(args[0]) : null;
            if (c == null) return "No cards of that monster";
            int quantity = args.length > 1 ? Integer.parseInt(args[1]) : 1;
            int kinds = c.cash ? 1 : CardCollection.CARD_COUNT, added = 0;
            for (int i = 0; i < kinds; i++) {
                if (MonsterBook.getBook(player).add(c.cards[i], quantity)) added++;
            }
            return String.format("Added %d of %d %s cards. Open the page again to see them", added, kinds, c.name);
        });
        Commands.register("mbtransform", "<npc id> - turn into a monster without using cards", (player, args) -> {
            CardCollection c = args.length > 0 ? parseCollection(args[0]) : null;
            if (c == null) return "No cards of that monster";
            MonsterBook.transformEffect.accept(player, c);
            return "Transformed into " + c.name;
        });
    }

    private static CardCollection parseCollection(String arg) {
        try {
            return MonsterBook.getCollection(Integer.parseInt(arg));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String listCollections(Player player) {
        CardBook book = MonsterBook.getBook(player);
        StringBuilder sb = new StringBuilder();
        for (CardCollection c : MonsterBook.getCollections()) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(c.id).append(' ').append(c.name).append(' ').append(book.count(c.cards[0]));
            if (!c.cash) sb.append('/').append(book.count(c.cards[1])).append('/').append(book.count(c.cards[2]));
        }
        return sb.toString();
    }

    @Override
    public String[] migrations() {
        return new String[]{"db/monsterbook.sql"};
    }

    @Override
    public void load(Connection con, Player player) throws SQLException {
        CardBook book = new CardBook();
        try (PreparedStatement ps = con.prepareStatement("select item_id, quantity from monsterbook_cards where player_id = ?")) {
            ps.setInt(1, player.getId());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    book.add(rs.getShort("item_id"), rs.getInt("quantity"));
                }
            }
        }
        MonsterBook.setBook(player, book);
    }

    @Override
    public void save(Connection con, Player player) throws SQLException {
        CardBook book = MonsterBook.findBook(player);
        if (book == null) return; // never loaded; keep what's stored
        try (PreparedStatement ps = con.prepareStatement("delete from monsterbook_cards where player_id = ?")) {
            ps.setInt(1, player.getId());
            ps.executeUpdate();
        }
        Map<Short, Integer> cards = book.snapshot();
        if (cards.isEmpty()) return;
        try (PreparedStatement ps = con.prepareStatement("insert into monsterbook_cards (player_id, item_id, quantity) values (?, ?, ?)")) {
            ps.setInt(1, player.getId());
            for (Map.Entry<Short, Integer> card : cards.entrySet()) {
                ps.setShort(2, card.getKey());
                ps.setInt(3, card.getValue());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }
}
