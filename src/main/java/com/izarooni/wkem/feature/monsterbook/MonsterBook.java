package com.izarooni.wkem.feature.monsterbook;

import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.io.meta.TemplateItem;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.packet.accessor.EndianReader;
import com.izarooni.wkem.server.world.Map;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.WeakHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;

public class MonsterBook {

    // records are read without any conversion [005B6490]
    static final int HEADER_SIZE = 4, RECORD_SIZE = 1020;

    /**
     * TODO placeholder; the chance is not in the client data
     */
    public static double cardDropChance = 0.05;

    /**
     * Starts the transformation after the cards were used. Shows the effect to the map by default; replace it when
     * another feature keeps track of active effects.
     */
    public static volatile BiConsumer<Player, CardCollection> transformEffect = MonsterBook::showTransform;

    private static final LinkedHashMap<Integer, CardCollection> collections = new LinkedHashMap<>();
    private static final HashMap<Short, CardCollection> collectionsByCard = new HashMap<>();
    // players are created on every login and never explicitly discarded
    private static final java.util.Map<Player, CardBook> books = Collections.synchronizedMap(new WeakHashMap<>());

    private MonsterBook() {
    }

    static void loadCollections() throws IOException {
        byte[] data;
        try (FileInputStream in = DataReader.openFile(new File("value/MonsterBook", "CollectionClientData.ccb"))) {
            data = in.readAllBytes();
        }
        EndianReader r = new EndianReader(data);
        int count = r.readInt();
        if (count < 1 || data.length != HEADER_SIZE + (long) count * RECORD_SIZE) {
            throw new IOException("unexpected size of the monster book data: " + data.length);
        }
        collections.clear();
        collectionsByCard.clear();
        for (int i = 0; i < count; i++) {
            int start = HEADER_SIZE + i * RECORD_SIZE;
            r.seek(start);
            CardCollection c = new CardCollection();
            c.position = r.readInt(); // 0
            c.page = r.readInt(); // 4
            c.id = r.readInt(); // 8
            c.cash = r.readInt() != 0; // 12
            c.transformCost = r.readInt(); // 16
            r.readInt(); // 20 - 30 or 60, equal to the minutes the skill lasts. not used by the client
            c.name = r.readAsciiString(17).split("\0", 2)[0]; // 24
            // 41 - char description[5][128]
            // 684 - picture of each card, 84 bytes: int x, y, width, height; char file[64]; int itemID [005B7DD0]
            for (int j = 0; j < CardCollection.CARD_COUNT; j++) {
                r.seek(start + 684 + j * 84 + 80); // 764, 848, 932 [005B5640]
                c.cards[j] = (short) r.readInt();
            }
            TemplateItem item = ItemFactory.getBaseItem(c.cards[0]);
            if (item == null) {
                throw new IOException("card of an unknown item in " + c);
            }
            c.skillID = (int) item.unk12; // 228 [004D48D0]

            collections.put(c.id, c);
            for (short card : c.cards) {
                collectionsByCard.put(card, c);
            }
        }
    }

    public static Collection<CardCollection> getCollections() {
        return Collections.unmodifiableCollection(collections.values());
    }

    /**
     * @param id same as the npc template id
     * @return null if there is none
     */
    public static CardCollection getCollection(int id) {
        return collections.get(id);
    }

    /**
     * @return null if the item isn't a card
     */
    public static CardCollection getCollectionOfCard(short itemID) {
        return collectionsByCard.get(itemID);
    }

    /**
     * The client asks to use this skill (71) after a transformation is accepted, although the player never learned it
     */
    public static boolean isTransformSkill(int skillID) {
        for (CardCollection c : collections.values()) {
            if (c.skillID == skillID) return true;
        }
        return false;
    }

    public static CardBook getBook(Player player) {
        return books.computeIfAbsent(player, p -> new CardBook());
    }

    /**
     * @return null if nothing was loaded or registered for the player
     */
    static CardBook findBook(Player player) {
        return books.get(player);
    }

    static void setBook(Player player, CardBook book) {
        books.put(player, book);
    }

    /**
     * Cards of the cash book are never dropped, they come from the Item Mall (client string 3308)
     *
     * @param npcID npc template id
     * @return item id of a card the monster drops, or 0 for none
     */
    public static short rollCardDrop(int npcID) {
        CardCollection c = collections.get(npcID);
        ThreadLocalRandom random = ThreadLocalRandom.current();
        if (c == null || c.cash || random.nextDouble() >= cardDropChance) return 0;
        return c.cards[random.nextInt(CardCollection.CARD_COUNT)];
    }

    /**
     * Puts a card straight into the bag. Use {@link #rollCardDrop(int)} instead if monsters drop items on the ground.
     *
     * @param npcID npc template id
     * @return item id of the card received, or 0 for none
     */
    public static short onNpcKilled(Player player, int npcID) {
        short card = rollCardDrop(npcID);
        if (card == 0 || !PlayerGains.giveItem(player, card, 1)) return 0;
        return card;
    }

    /**
     * Moves one card from the bag to the book
     *
     * @param book tab of the book the client chose, from the bag that holds the card
     */
    static int register(Player player, int book, short itemID) {
        CardCollection c = getCollectionOfCard(itemID);
        if (c == null || c.getBook() != book
                || ItemFactory.getBaseItem(itemID).itemTypeId != Item.Type.Monster_Card.Id) {
            return MonsterBookPackets.REGISTER_NOT_A_CARD;
        }
        CardBook cards = getBook(player);
        // the card must not be saved in neither place or both
        synchronized (PlayerGains.class) {
            if (cards.count(itemID) >= CardBook.MAX_QUANTITY || !PlayerGains.takeItem(player, itemID, 1)) {
                return MonsterBookPackets.REGISTER_FAILED;
            }
            cards.add(itemID, 1);
        }
        return MonsterBookPackets.SUCCESS;
    }

    /**
     * Moves one card from the book to the bag
     */
    static int withdraw(Player player, CardCollection c, short itemID) {
        // the client has no button for it in the cash book [005B9770]
        if (c == null || c.cash || c.indexOf(itemID) < 0) {
            return MonsterBookPackets.COMMON_ERROR;
        }
        CardBook cards = getBook(player);
        synchronized (PlayerGains.class) {
            if (cards.count(itemID) < 1) {
                return MonsterBookPackets.NO_CARDS;
            }
            if (!PlayerGains.giveItem(player, itemID, 1)) {
                return MonsterBookPackets.BAG_FULL;
            }
            cards.remove(itemID, 1);
        }
        return MonsterBookPackets.SUCCESS;
    }

    /**
     * Uses the cards; the caller starts the effect
     */
    static int useCards(Player player, CardCollection c) {
        if (c == null || player.getHp() < 1) {
            return MonsterBookPackets.COMMON_ERROR;
        }
        CardBook cards = getBook(player);
        synchronized (cards) {
            if (!cards.hasAny(c)) {
                return MonsterBookPackets.NO_CARDS;
            }
            return cards.removeSet(c) ? MonsterBookPackets.SUCCESS : MonsterBookPackets.NOT_ENOUGH_CARDS;
        }
    }

    public static void showTransform(Player player, CardCollection c) {
        Map map = player.getMap();
        if (map != null) {
            map.sendPacket(MonsterBookPackets.getTransformEffect(player, c));
        }
    }
}
