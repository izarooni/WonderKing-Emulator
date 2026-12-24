package com.izarooni.wkem.feature.quests;

import com.izarooni.wkem.feature.quests.QuestDefinition.Stack;
import com.izarooni.wkem.io.Config;
import com.izarooni.wkem.io.DataReader;
import org.ini4j.Profile;
import org.ini4j.Wini;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.*;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Reads the quests from the files of the client. SubSct1.dat and SubSct2.dat are in the root of the game folder and
 * have to be copied to the value folder.
 */
public class QuestFactory {

    private static final Logger LOGGER = LoggerFactory.getLogger(QuestFactory.class);
    private static final Charset CodePage = Charset.forName("Windows-1252");
    private static final String MissionFile = "quests.ini";

    // [00435080]
    private static final int DefinitionSize = 690;
    // [00432CD0]
    private static final int GiftSize = 92;
    /**
     * Used as npc and map of quests which don't involve an npc
     */
    public static final int NoNpc = 999;

    private static Map<Integer, QuestDefinition> quests = Collections.emptyMap();
    private static Map<Integer, List<QuestDefinition>> offers = Collections.emptyMap();
    private static Map<Integer, Stack[]> missions = Collections.emptyMap();

    private QuestFactory() {
    }

    public static QuestDefinition get(int questID) {
        return quests.get(questID);
    }

    public static Collection<QuestDefinition> getQuests() {
        return quests.values();
    }

    /**
     * @return quests which start at the npc, whether or not a player can take them
     */
    public static List<QuestDefinition> getOffers(int mapID, int npcID) {
        return offers.getOrDefault(QuestDefinition.place(mapID, npcID), Collections.emptyList());
    }

    /**
     * @return kills which clear the mission, empty if it doesn't need any, or null if the condition is unknown
     */
    public static Stack[] getMissionKills(int missionID) {
        return missions.get(missionID);
    }

    /**
     * Quests stay unavailable if a file is missing
     */
    static void load() throws IOException {
        File dialogues = findSubSct("SubSct1.dat");
        File definitions = findSubSct("SubSct2.dat");
        File gifts = DataReader.getFile("MissionGiftData.dat");
        for (File file : new File[]{dialogues, definitions, gifts}) {
            if (!file.exists()) {
                LOGGER.error("Quests are disabled, '{}' is missing (SubSct files can also be one folder above, like in the game)", file);
                return;
            }
        }
        Map<Integer, QuestDefinition> loaded = new TreeMap<>();
        readDefinitions(inflate(read(definitions), 0, (int) definitions.length()), loaded);
        readDialogues(read(dialogues), loaded);
        readGifts(read(gifts), loaded);

        Map<Integer, List<QuestDefinition>> starts = new HashMap<>();
        for (QuestDefinition q : loaded.values()) {
            starts.computeIfAbsent(QuestDefinition.place(q.startMap, q.startNpc), k -> new ArrayList<>()).add(q);
        }
        missions = readMissions();
        offers = starts;
        quests = loaded;

        LOGGER.info("{} quests cached", quests.size());
        StringJoiner unknown = new StringJoiner(", ");
        for (QuestDefinition q : quests.values()) {
            if (q.mission != 0 && !missions.containsKey(q.mission)) unknown.add(q.id + " (map " + q.mission + ")");
        }
        if (unknown.length() > 0) {
            LOGGER.warn("The mission of these quests has no clear condition in {}: {}", MissionFile, unknown);
        }
    }

    /**
     * The game has these files next to its value folder and not inside
     */
    private static File findSubSct(String name) {
        File file = DataReader.getFile(name);
        if (file.exists()) return file;
        File above = new File(Config.Data.Folder.getAbsoluteFile().getParentFile(), name);
        return above.exists() ? above : file;
    }

    // SubSct2.dat [00435480]
    private static void readDefinitions(byte[] b, Map<Integer, QuestDefinition> loaded) {
        int count = u16(b, 0);
        for (int i = 0; i < count; i++) {
            int o = 2 + i * DefinitionSize;
            QuestDefinition q = new QuestDefinition();
            q.id = u16(b, o);
            q.title = string(b, o + 2, 41);
            // 43 - 15 lines of description, 35 bytes each
            q.deliverItem = u16(b, o + 572);
            q.items = stacks(b, o + 574, o + 590);
            q.kills = stacks(b, o + 606, o + 622);
            q.choices = stacks(b, o + 638, o + 654);
            q.minLevel = u16(b, o + 670);
            q.startNpc = u16(b, o + 674);
            // the count at 686 is wrong for one quest, the client also skips zeros [00437F60]
            q.prerequisites = ids(b, o + 676, 5);
            q.job = u8(b, o + 687);
            q.requiredItem = u16(b, o + 688);
            q.rewards = new Stack[0];
            loaded.put(q.id, q);
        }
    }

    // SubSct1.dat [00439070], the dialogue of each map
    private static void readDialogues(byte[] b, Map<Integer, QuestDefinition> loaded) throws IOException {
        int count = u16(b, 0);
        for (int i = 0; i < count; i++) {
            int o = 2 + i * 12;
            int mapID = u16(b, o); // the upper half is not initialized
            readMapDialogue(mapID, inflate(b, i32(b, o + 8), i32(b, o + 4)), loaded);
        }
    }

    // [004388D0]
    private static void readMapDialogue(int mapID, byte[] b, Map<Integer, QuestDefinition> loaded) {
        int npcID = 0;
        for (int o = 0, size; o < b.length; o += size) {
            int type = u8(b, o), subtype = u8(b, o + 1);
            size = blockSize(type);
            if (type == 2) {
                npcID = u16(b, o + 5);
            } else if (type == 3 && subtype == 0xC0) {
                // talk
                QuestDefinition q = loaded.get(u16(b, o + 5));
                if (q != null) q.completeAt.add(QuestDefinition.place(mapID, npcID));
                q = loaded.get(u16(b, o + 13));
                if (q != null) q.progressAt.add(QuestDefinition.place(mapID, npcID));
            } else if (type == 3 && subtype == 0xC1) {
                // offer, there is exactly one for every quest
                QuestDefinition q = loaded.get(u16(b, o + 5));
                if (q == null) continue;
                q.startMap = mapID;
                q.mission = u16(b, o + 147);
                q.rewards = stacks(b, o + 169, o + 185);
                q.skillPoints = u8(b, o + 201);
                q.zed = i32(b, o + 205);
                q.exp = i32(b, o + 209);
                // not initialized without the flag
                q.advancement = u8(b, o + 167) == 0 ? 0 : u8(b, o + 213);
            }
        }
    }

    private static int blockSize(int type) {
        if (type == 1 || type == 2) return 48;
        if (type == 3) return 300;
        if (type >= 4 && type <= 12) return 16;
        if (type >= 0xA1 && type <= 0xA4 || type >= 0xB1 && type <= 0xB4) return 96;
        throw new IllegalArgumentException("unknown dialogue block " + type);
    }

    // MissionGiftData.dat [00432CD0]
    // the rewards are repeated here, but are outdated for quest 258. The client reads the limits only from this file
    private static void readGifts(byte[] b, Map<Integer, QuestDefinition> loaded) {
        int count = i32(b, 0);
        for (int i = 0; i < count; i++) {
            int o = 4 + i * GiftSize;
            QuestDefinition q = loaded.get(u16(b, o));
            if (q == null) continue;
            q.hitLimit = u16(b, o + 78);
            q.time = (u16(b, o + 82) * 60 + u16(b, o + 84)) * 60 + u16(b, o + 86);
            q.waits = u8(b, o + 88) == 1;
            int npcID = u16(b, o + 90);
            q.remote = npcID == 0 || npcID == NoNpc;
        }
    }

    private static Map<Integer, Stack[]> readMissions() throws IOException {
        File file = new File(MissionFile);
        URL resource = QuestFactory.class.getClassLoader().getResource(MissionFile);
        if (!file.exists() && resource == null) return Collections.emptyMap();
        Profile.Section section = (file.exists() ? new Wini(file) : new Wini(resource)).get("missions");
        Map<Integer, Stack[]> loaded = new HashMap<>();
        if (section == null) return loaded;
        for (Map.Entry<String, String> e : section.entrySet()) {
            try {
                loaded.put(Integer.parseInt(e.getKey().trim()), parseKills(e.getValue()));
            } catch (NumberFormatException t) {
                LOGGER.error("Ignored mission '{} = {}' in {}", e.getKey(), e.getValue(), MissionFile);
            }
        }
        return loaded;
    }

    /**
     * @param text "none" or for example "12x1, 13x20"
     */
    static Stack[] parseKills(String text) {
        if (text.trim().equalsIgnoreCase("none")) return new Stack[0];
        String[] split = text.split(",");
        Stack[] kills = new Stack[split.length];
        for (int i = 0; i < split.length; i++) {
            String[] kill = split[i].trim().split("x");
            if (kill.length != 2) throw new NumberFormatException(split[i]);
            kills[i] = new Stack(Integer.parseInt(kill[0].trim()), Integer.parseInt(kill[1].trim()));
            if (kills[i].count < 1) throw new NumberFormatException(split[i]);
        }
        return kills;
    }

    private static byte[] read(File file) throws IOException {
        try (InputStream in = DataReader.openFile(file)) {
            return in.readAllBytes();
        }
    }

    private static byte[] inflate(byte[] b, int offset, int length) throws IOException {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(b, offset, length);
            ByteArrayOutputStream out = new ByteArrayOutputStream(length * 4);
            byte[] buffer = new byte[8192];
            while (!inflater.finished()) {
                int n = inflater.inflate(buffer);
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) throw new IOException("truncated quest data");
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        } catch (DataFormatException e) {
            throw new IOException("corrupt quest data", e);
        } finally {
            inflater.end();
        }
    }

    private static int[] ids(byte[] b, int offset, int count) {
        int[] ids = new int[count];
        int n = 0;
        for (int i = 0; i < count; i++) {
            int id = u16(b, offset + i * 2);
            if (id != 0) ids[n++] = id;
        }
        return Arrays.copyOf(ids, n);
    }

    /**
     * 8 ids and 8 counts. The used ones always come first, so indexes are the same as in the client
     */
    private static Stack[] stacks(byte[] b, int ids, int counts) {
        Stack[] stacks = new Stack[8];
        int n = 0;
        for (int i = 0; i < 8; i++) {
            int id = u16(b, ids + i * 2);
            if (id != 0) stacks[n++] = new Stack(id, u16(b, counts + i * 2));
        }
        return Arrays.copyOf(stacks, n);
    }

    private static String string(byte[] b, int offset, int size) {
        int length = 0;
        while (length < size && b[offset + length] != 0) length++;
        return new String(b, offset, length, CodePage).trim();
    }

    private static int u8(byte[] b, int i) {
        return b[i] & 0xFF;
    }

    private static int u16(byte[] b, int i) {
        return u8(b, i) | u8(b, i + 1) << 8;
    }

    private static int i32(byte[] b, int i) {
        return u16(b, i) | u16(b, i + 2) << 16;
    }
}
