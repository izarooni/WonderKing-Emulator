package com.izarooni.wkem.io.meta;

import com.izarooni.wkem.util.Vector2D;

import java.util.Arrays;

/**
 * 88 bytes, 84 in some older files
 *
 * @author izarooni
 */
// [004124F0] copied to dword_A86F50
public class TemplateMapPortal {

    public Vector2D location; // 0
    public int width, height; // 8
    // 16 - number of destinations; a menu opens if there are more than 1 but the data has none of these
    public int type; // 20 - 2: "You must get off the mount."
    public int unk1, unk2; // 24
    public int destinationID; // 32 - sent by the client
    public int destinationID2, destinationID3; // 36
    public int[] items; // 44 - not used by the client
    public int[] itemCounts; // 56
    public int[] quests; // 68 - one of these must be received or completed
    public boolean mission; // 80 - the client shows the quest name in place of the destination
    public boolean hidden; // 84 - the client doesn't create the portal

    @Override
    public String toString() {
        return String.format("TemplateMapPortal{location=%s, width=%d, height=%d, type=%d, destinationID=%d, items=%s, itemCounts=%s, quests=%s, mission=%b, hidden=%b}",
                location, width, height, type, destinationID, Arrays.toString(items), Arrays.toString(itemCounts), Arrays.toString(quests), mission, hidden);
    }

    public Vector2D getCenter() {
        return new Vector2D(location.getX() + width / 2, location.getY() + height / 2);
    }

    public boolean leadsTo(int mapID) {
        return mapID != 0 && (destinationID == mapID || destinationID2 == mapID || destinationID3 == mapID);
    }
}
