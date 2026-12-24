package com.izarooni.wkem.feature.quests;

import com.izarooni.wkem.client.meta.QuestMission;
import com.izarooni.wkem.event.QuestCompleteRequest;
import com.izarooni.wkem.event.QuestReceiveRequest;
import com.izarooni.wkem.feature.PlayerGains;
import com.izarooni.wkem.feature.quests.QuestDefinition.Stack;
import com.izarooni.wkem.feature.quests.QuestLog.State;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.packet.accessor.EndianWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * Everything players do with quests. Changes that involve items or money hold the lock of {@link PlayerGains}, so they
 * can't be done twice by simultaneous requests.
 */
public class QuestProgress {

    private static final Logger LOGGER = LoggerFactory.getLogger(QuestProgress.class);

    // [00436840] the client has room for 16 quests of an npc
    private static final int MaxNpcQuests = 16;
    // the client measures time on its own, so allow it to be a little off
    private static final int TimeTolerance = 5000;
    // "Let's look at the info!" needs an item that only comes from right clicking Loa
    private static final int InfoQuest = 4, Loa = 523, LoasConfirmation = 4414;

    // status in the response to accept and complete requests
    private static final byte Failed = 0, Accepted = 1, Completed = 3;

    private static final Map<Player, QuestLog> logs = Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile QuestHooks hooks = new QuestHooks() {
    };

    private QuestProgress() {
    }

    public static void setHooks(QuestHooks hooks) {
        QuestProgress.hooks = Objects.requireNonNull(hooks);
    }

    static QuestLog getLog(Player player) {
        return logs.computeIfAbsent(Objects.requireNonNull(player), p -> new QuestLog());
    }

    /**
     * @return null if nothing was loaded or done yet, in which case there is nothing to save
     */
    static QuestLog findLog(Player player) {
        return logs.get(player);
    }

    public static boolean isCompleted(Player player, int questID) {
        return getLog(player).isCompleted(questID);
    }

    public static boolean isActive(Player player, int questID) {
        return getLog(player).get(questID) != null;
    }

    //region hooks for other features

    /**
     * Call once for every player that gets credit for the kill
     *
     * @param npcID id of the template, not the object
     */
    public static void onNpcKilled(Player player, int npcID) {
        QuestLog log = getLog(player);
        boolean marks = false, list = false;
        for (State before : log.getActive()) {
            QuestDefinition q = QuestFactory.get(before.questID);
            if (q == null) continue;

            boolean changed = false;
            int count = log.addKill(q, npcID);
            if (count > 0) {
                send(player, QuestPacketCreator.getQuestKill(q.id, npcID, count));
                changed = true;
            }
            if (q.mission != 0 && q.mission == player.getMapId()) {
                Stack[] required = QuestFactory.getMissionKills(q.mission);
                if (required != null && required.length > 0) changed |= log.addMissionKill(q, required, npcID);
            }
            State after = changed ? log.get(q.id) : null;
            if (after == null) continue;
            marks |= isKillsDone(q, after) || after.missionCleared;
            list |= isCompletable(player, q, after);
        }
        if (marks) sendMarks(player);
        if (list) sendList(player);
    }

    /**
     * Call for every player in the mission when it's cleared, for missions with conditions other than kills
     *
     * @param missionID id of the map
     */
    public static void onMissionCleared(Player player, int missionID) {
        QuestLog log = getLog(player);
        boolean changed = false;
        for (State s : log.getActive()) {
            QuestDefinition q = QuestFactory.get(s.questID);
            if (q != null && q.mission != 0 && q.mission == missionID) changed |= log.clearMission(q.id);
        }
        if (changed) {
            sendMarks(player);
            sendList(player);
        }
    }

    //endregion

    //region rules

    /**
     * Whether the client offers the quest [00437F60]
     */
    static boolean isAvailable(Player player, QuestDefinition q) {
        QuestLog log = getLog(player);
        if (log.isCompleted(q.id) || log.get(q.id) != null) return false;
        if (player.getLevel() < q.minLevel) return false;
        if (q.job != 0 && !hooks.hasJob(player, q.job)) return false;
        for (int questID : q.prerequisites) {
            if (!log.isCompleted(questID)) return false;
        }
        return q.requiredItem == 0 || count(player, q.requiredItem) > 0;
    }

    /**
     * Whether all objectives are done [005655C0]
     */
    static boolean isCompletable(Player player, QuestDefinition q, State s) {
        if (!isKillsDone(q, s) || !isMissionDone(q, s) || !isTimeRight(q, s)) return false;
        for (Stack item : q.items) {
            if (count(player, item.id) < item.count) return false;
        }
        return q.deliverItem == 0 || count(player, q.deliverItem) > 0;
    }

    private static boolean isKillsDone(QuestDefinition q, State s) {
        for (int i = 0; i < q.kills.length; i++) {
            if (s.kills[i] < q.kills[i].count) return false;
        }
        return true;
    }

    private static boolean isMissionDone(QuestDefinition q, State s) {
        if (q.mission == 0 || s.missionCleared) return true;
        Stack[] required = QuestFactory.getMissionKills(q.mission);
        return required != null && required.length == 0;
    }

    private static boolean isTimeRight(QuestDefinition q, State s) {
        if (q.time == 0) return true;
        long time = q.time * 1000L;
        return q.waits ? s.elapsed >= time - TimeTolerance : s.elapsed <= time + TimeTolerance;
    }

    private static int count(Player player, int itemID) {
        return ItemFactory.getBaseItem((short) itemID) == null ? 0 : PlayerGains.countItem(player, (short) itemID);
    }

    /**
     * @param objectID from the client, which sends 999 if it couldn't find the object [004E1C10]
     */
    public static boolean isNpcPresent(Player player, int npcID, int objectID) {
        com.izarooni.wkem.server.world.Map map = player.getMap();
        if (map == null || map.getNpcs() == null) return false;
        Npc npc = map.getNpcs().get(objectID);
        if (npc != null && npc.getTemplate().id == npcID) return true;
        return objectID == 999 && map.getNpcs().values().stream().anyMatch(n -> n.getTemplate().id == npcID);
    }

    //endregion

    /**
     * Quests the client can show for an npc of the player's map
     */
    public static EnumMap<QuestMission.Status, HashSet<QuestMission>> getNpcQuests(Player player, int npcID) {
        EnumMap<QuestMission.Status, HashSet<QuestMission>> quests = new EnumMap<>(QuestMission.Status.class);
        for (QuestMission.Status s : QuestMission.Status.values()) quests.put(s, new LinkedHashSet<>());

        int place = QuestDefinition.place(player.getMapId(), npcID), room = MaxNpcQuests;
        List<QuestDefinition> unfinished = new ArrayList<>();
        for (State s : getLog(player).getActive()) {
            QuestDefinition q = QuestFactory.get(s.questID);
            if (q == null) continue;
            if (q.completeAt.contains(place) && isCompletable(player, q, s)) {
                add(quests, QuestMission.Status.Complete, q);
                room--;
            } else if (q.progressAt.contains(place)) {
                unfinished.add(q);
            }
        }
        for (QuestDefinition q : unfinished) {
            add(quests, QuestMission.Status.InProgress, q);
            room--;
        }
        for (QuestDefinition q : QuestFactory.getOffers(player.getMapId(), npcID)) {
            if (room > 0 && isAvailable(player, q)) {
                add(quests, QuestMission.Status.Available, q);
                room--;
            }
        }
        return quests;
    }

    private static void add(EnumMap<QuestMission.Status, HashSet<QuestMission>> quests, QuestMission.Status status, QuestDefinition q) {
        QuestMission m = new QuestMission((short) q.id);
        m.setStatus(status);
        quests.get(status).add(m);
    }

    /**
     * Response to an accept request
     */
    public static void accept(Player player, int npcID, int questID, int objectID) {
        QuestDefinition q = QuestFactory.get(questID);
        boolean here = q != null && npcID == q.startNpc
                && (npcID == QuestFactory.NoNpc || player.getMapId() == q.startMap && isNpcPresent(player, npcID, objectID));
        if (!here) LOGGER.warn("{} can't accept quest {} from npc {} in map {}", player, questID, npcID, player.getMapId());
        if (!here || !accept(player, q, npcID, false)) {
            send(player, QuestReceiveRequest.getQuestReceive((short) npcID, (short) questID, Failed, 0, 0));
        }
    }

    /**
     * @param force ignore the requirements
     * @return false, changing nothing, if the player can't have the quest
     */
    static boolean accept(Player player, QuestDefinition q, int npcID, boolean force) {
        int slot = 0, item = 0;
        synchronized (PlayerGains.class) {
            QuestLog log = getLog(player);
            if (!force && !isAvailable(player, q)) return false;
            if (!log.start(q.id)) return false;
            if (q.deliverItem != 0) {
                if (ItemFactory.getBaseItem((short) q.deliverItem) == null || !PlayerGains.giveItem(player, (short) q.deliverItem, 1)) {
                    log.abandon(q.id);
                    return false;
                }
                // the client sets the quantity of the slot to 1, so leave stacks to the inventory packets
                Optional<Item> given = player.getStorage().get(StorageType.Item)
                        .findItem(i -> (i.getId() & 0xFFFF) == q.deliverItem && i.getQuantity() == 1).findFirst();
                if (given.isPresent()) {
                    slot = given.get().getInventorySlot();
                    item = q.deliverItem;
                }
            }
        }
        send(player, QuestReceiveRequest.getQuestReceive((short) npcID, (short) q.id, Accepted, slot, item));
        sendMarks(player);
        return true;
    }

    /**
     * Response to a complete request
     *
     * @param choice index of the chosen reward; anything if the quest doesn't have a choice
     */
    public static void complete(Player player, int npcID, int questID, int objectID, int choice) {
        QuestDefinition q = QuestFactory.get(questID);
        boolean here = q != null && (npcID == QuestFactory.NoNpc ? q.remote
                : q.completeAt.contains(QuestDefinition.place(player.getMapId(), npcID)) && isNpcPresent(player, npcID, objectID));
        if (!here) LOGGER.warn("{} can't complete quest {} at npc {} in map {}", player, questID, npcID, player.getMapId());
        if (!here || !complete(player, q, npcID, choice, false)) {
            send(player, QuestCompleteRequest.getQuestComplete((short) npcID, (short) questID, Failed));
        }
    }

    /**
     * @param force ignore the objectives; items for them are not taken
     * @return false, changing nothing, if objectives are not done, the choice is invalid or there's no
     * space for the rewards while still holding the items for the quest
     */
    static boolean complete(Player player, QuestDefinition q, int npcID, int choice, boolean force) {
        if (q.choices.length > 0 && (choice < 0 || choice >= q.choices.length)) return false;
        List<Stack> rewards = new ArrayList<>(Arrays.asList(q.rewards));
        if (q.choices.length > 0) rewards.add(q.choices[choice]);
        for (Stack reward : rewards) {
            if (ItemFactory.getBaseItem((short) reward.id) == null) {
                LOGGER.error("Reward {} of {} doesn't exist", reward, q);
                return false;
            }
        }

        synchronized (PlayerGains.class) {
            QuestLog log = getLog(player);
            State s = log.get(q.id);
            if (s == null || !force && !isCompletable(player, q, s)) return false;

            // take last, what was just given can always be taken back but there might be no space to return items
            if (!give(player, rewards)) return false;
            if (q.zed > 0 && !PlayerGains.gainZed(player, q.zed)) {
                takeAll(player, rewards);
                return false;
            }
            if (!force) {
                takeAll(player, Arrays.asList(q.items));
                if (q.deliverItem != 0) takeAll(player, Collections.singletonList(new Stack(q.deliverItem, 1)));
            }
            log.complete(q.id);
            if (q.exp > 0) PlayerGains.gainExp(player, q.exp);
        }
        send(player, QuestCompleteRequest.getQuestComplete((short) npcID, (short) q.id, Completed));
        sendMarks(player);
        if (q.skillPoints > 0) hooks.gainSkillPoints(player, q.skillPoints);
        if (q.advancement > 0) hooks.advanceJob(player, q.advancement);
        return true;
    }

    /**
     * @return false, changing nothing, if there's no space for all of them
     */
    private static boolean give(Player player, List<Stack> items) {
        for (int i = 0; i < items.size(); i++) {
            if (!PlayerGains.giveItem(player, (short) items.get(i).id, items.get(i).count)) {
                takeAll(player, items.subList(0, i));
                return false;
            }
        }
        return true;
    }

    /**
     * Only for items the player is known to have
     */
    private static void takeAll(Player player, List<Stack> items) {
        for (Stack item : items) {
            if (!PlayerGains.takeItem(player, (short) item.id, item.count)) LOGGER.error("{} kept {}", player, item);
        }
    }

    /**
     * The client also asks if the quest isn't active or the player already has the item
     */
    static void onNpcClicked(Player player, int npcID) {
        if (npcID != Loa || !isNpcPresent(player, npcID, 999)) return;
        synchronized (PlayerGains.class) {
            if (!isActive(player, InfoQuest) || count(player, LoasConfirmation) > 0) return;
            if (!PlayerGains.giveItem(player, (short) LoasConfirmation, 1)) return; // no space, they can click again
        }
        sendMarks(player);
        sendList(player);
    }

    public static void abandon(Player player, int questID) {
        QuestDefinition q = QuestFactory.get(questID);
        boolean abandoned;
        synchronized (PlayerGains.class) {
            abandoned = getLog(player).abandon(questID);
            if (abandoned && q != null && q.deliverItem != 0 && count(player, q.deliverItem) > 0) {
                PlayerGains.takeItem(player, (short) q.deliverItem, 1);
            }
        }
        send(player, QuestPacketCreator.getQuestAbandon(questID, abandoned));
        if (abandoned) sendMarks(player);
    }

    //region packets

    private static void send(Player player, EndianWriter w) {
        if (player.getUser() != null) player.getUser().sendPacket(w);
    }

    /**
     * Everything the client has to know when it enters the game. It asks for the list on its own
     */
    static void sendState(Player player) {
        QuestLog log = getLog(player);
        List<State> active = getKnown(log);
        send(player, QuestPacketCreator.getQuestState(log.getCompleted(), active, getCompletable(player, active)));
        sendMarks(player);
    }

    static void sendList(Player player) {
        List<State> active = getKnown(getLog(player));
        int[][] items = new int[active.size()][];
        for (int i = 0; i < items.length; i++) {
            items[i] = Arrays.stream(QuestFactory.get(active.get(i).questID).items).mapToInt(n -> count(player, n.id)).toArray();
        }
        send(player, QuestPacketCreator.getQuestList(active, getCompletable(player, active), items));
    }

    private static void sendMarks(Player player) {
        List<State> active = getKnown(getLog(player));
        boolean[] killsDone = new boolean[active.size()];
        for (int i = 0; i < killsDone.length; i++) {
            killsDone[i] = isKillsDone(QuestFactory.get(active.get(i).questID), active.get(i));
        }
        send(player, QuestPacketCreator.getQuestMarks(active, killsDone));
    }

    // progress is kept when the definitions could not be loaded, but there is nothing to tell the client
    private static List<State> getKnown(QuestLog log) {
        List<State> active = log.getActive();
        active.removeIf(s -> QuestFactory.get(s.questID) == null);
        return active;
    }

    private static boolean[] getCompletable(Player player, List<State> active) {
        boolean[] completable = new boolean[active.size()];
        for (int i = 0; i < completable.length; i++) {
            completable[i] = isCompletable(player, QuestFactory.get(active.get(i).questID), active.get(i));
        }
        return completable;
    }

    //endregion
}
