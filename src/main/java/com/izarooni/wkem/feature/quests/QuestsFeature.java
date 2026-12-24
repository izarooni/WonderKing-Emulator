package com.izarooni.wkem.feature.quests;

import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.feature.quests.QuestDefinition.Stack;
import com.izarooni.wkem.feature.quests.QuestLog.State;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.magic.PacketOperations;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;

/**
 * Quests, from the definitions in the client data
 */
public class QuestsFeature implements Feature {

    private static final String Usage = "list | info <quest> | npc <npc> | accept <quest> | kill <npc> [count] | " +
            "clear <mission> | complete <quest> [choice] | abandon <quest> | reset <quest>";

    @Override
    public void init() throws Exception {
        QuestFactory.load();

        PacketOperations.QuestList.handler = QuestListRequest.class; // 87
        PacketOperations.Unk0x0058.handler = QuestAbandonRequest.class; // 88
        PacketOperations.Unk0x0163.handler = QuestNpcClickRequest.class; // 355

        Commands.register("quest", Usage, QuestsFeature::run);
    }

    @Override
    public String[] migrations() {
        return new String[]{"db/quests.sql"};
    }

    @Override
    public void load(Connection con, Player player) throws SQLException {
        QuestProgress.getLog(player).load(con, player.getId());
    }

    @Override
    public void save(Connection con, Player player) throws SQLException {
        QuestLog log = QuestProgress.findLog(player);
        if (log != null) log.save(con, player.getId());
    }

    @Override
    public void onGameEnter(Player player) {
        QuestProgress.getLog(player).resumeTime();
        QuestProgress.sendState(player);
    }

    private static String run(Player player, String[] args) {
        if (args.length == 0) return Usage;
        if (args[0].equals("list")) return list(player);
        if (args.length < 2) return Usage;

        int id = Integer.parseInt(args[1]);
        int extra = args.length > 2 ? Integer.parseInt(args[2]) : 0;
        switch (args[0]) {
            case "npc":
                StringBuilder sb = new StringBuilder();
                QuestProgress.getNpcQuests(player, id).forEach((status, quests) -> {
                    if (!quests.isEmpty()) sb.append(status).append(' ');
                    quests.forEach(q -> sb.append(q.getID()).append(' '));
                });
                return sb.length() == 0 ? "No quests" : sb.toString();
            case "kill":
                for (int i = 0; i < Math.max(1, Math.min(255, extra)); i++) QuestProgress.onNpcKilled(player, id);
                return list(player);
            case "clear":
                QuestProgress.onMissionCleared(player, id);
                return list(player);
        }

        QuestDefinition q = QuestFactory.get(id);
        if (q == null) return "No quest " + id;
        switch (args[0]) {
            case "info":
                return describe(q);
            case "accept":
                return QuestProgress.accept(player, q, q.startNpc, true) ? "Accepted " + q.title : "Can't accept " + q.title;
            case "complete":
                return QuestProgress.complete(player, q, QuestFactory.NoNpc, extra, true) ? "Completed " + q.title : "Can't complete " + q.title;
            case "abandon":
                QuestProgress.abandon(player, id);
                return list(player);
            case "reset":
                QuestProgress.getLog(player).reset(id);
                QuestProgress.sendState(player);
                QuestProgress.sendList(player);
                return "Reset " + q.title;
            default:
                return Usage;
        }
    }

    private static String list(Player player) {
        StringBuilder sb = new StringBuilder();
        for (State s : QuestProgress.getLog(player).getActive()) {
            QuestDefinition q = QuestFactory.get(s.questID);
            if (q == null) continue;
            sb.append(q.id).append(' ').append(q.title);
            for (int i = 0; i < q.kills.length; i++) {
                sb.append(", npc ").append(q.kills[i].id).append(' ').append(s.kills[i]).append('/').append(q.kills[i].count);
            }
            if (QuestProgress.isCompletable(player, q, s)) sb.append(", done");
            sb.append("; ");
        }
        return sb.append(QuestProgress.getLog(player).getCompleted().length).append(" completed").toString();
    }

    private static String describe(QuestDefinition q) {
        return String.format("%d %s: level %d, job %d, after %s, item %d, from npc %d in map %d to npc %s, " +
                        "deliver %d, items %s, kills %s, mission %d, %d s, zed %d, exp %d, skill points %d, rewards %s, choices %s",
                q.id, q.title, q.minLevel, q.job, Arrays.toString(q.prerequisites), q.requiredItem, q.startNpc, q.startMap,
                Arrays.toString(q.completeAt.stream().mapToInt(place -> place & 0xFFFF).distinct().toArray()),
                q.deliverItem, text(q.items), text(q.kills), q.mission, q.time, q.zed, q.exp, q.skillPoints,
                text(q.rewards), text(q.choices));
    }

    private static String text(Stack[] stacks) {
        return Arrays.toString(stacks);
    }
}
