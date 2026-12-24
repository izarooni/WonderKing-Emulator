package com.izarooni.wkem.feature.skills;

import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.feature.jobs.Progress;
import com.izarooni.wkem.feature.jobs.StatModifiers;
import com.izarooni.wkem.io.DataReader;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.scheduler.TaskExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.stream.Collectors;

/**
 * Skills, skill points, buffs, quick slots and key settings
 */
public class SkillsFeature implements Feature {

    private static final Logger LOGGER = LoggerFactory.getLogger(SkillsFeature.class);

    @Override
    public void init() throws Exception {
        LOGGER.info("{} skill templates cached", SkillFactory.load(DataReader.getFile("basemagicdata.dat")));

        PacketOperations.SkillPoint.handler = SkillLearnRequest.class;
        PacketOperations.PlayerSkillAttack.handler = SkillCastRequest.class;
        PacketOperations.SkillEffect.handler = SkillEffectRequest.class;
        PacketOperations.Unk0x0063.handler = SkillEffectEndRequest.class;
        PacketOperations.EquipArrows.handler = HotkeyRequest.Set.class;
        PacketOperations.UnequipArrows.handler = HotkeyRequest.Clear.class;
        PacketOperations.Unk0x0046.handler = HotkeyRequest.Swap.class;
        PacketOperations.Keyboard.handler = KeyboardRequest.class;

        StatModifiers.register(Skills::applyBonuses);
        registerCommands();
        TaskExecutor.executeRepeating(SkillEffects::update, SkillEffects.UpdateInterval, SkillEffects.UpdateInterval);
    }

    @Override
    public String[] migrations() {
        return new String[]{"db/skills.sql"};
    }

    @Override
    public void load(Connection con, Player player) throws SQLException {
        SkillBook book = Skills.getBook(player);
        try (PreparedStatement ps = con.prepareStatement("select skill_id, level, cooldown_until from player_skills where player_id = ?")) {
            ps.setInt(1, player.getId());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    TemplateSkill t = SkillFactory.get(rs.getInt("skill_id"));
                    if (t == null) continue;
                    book.setLevel(t.id, Math.min(t.maxLevel, rs.getInt("level")));
                    book.setReadyAt(t.id, rs.getLong("cooldown_until"));
                }
            }
        }
        try (PreparedStatement ps = con.prepareStatement("select skill_points, keyboard from player_skill_info where player_id = ?")) {
            ps.setInt(1, player.getId());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    book.addSkillPoints(rs.getInt("skill_points") - book.getSkillPoints());
                    byte[] keyboard = rs.getBytes("keyboard");
                    if (keyboard != null && keyboard.length == SkillBook.KeyboardSize && SkillBook.hasKeys(keyboard)) {
                        book.setKeyboard(keyboard);
                    }
                } else {
                    // a character from before this table existed
                    book.addSkillPoints((player.getLevel() - 1) * Progress.SkillPointsPerLevel);
                }
            }
        }
        try (PreparedStatement ps = con.prepareStatement("select slot, type, target_id from player_hotkeys where player_id = ?")) {
            ps.setInt(1, player.getId());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int slot = rs.getInt("slot");
                    if (!HotkeyRequest.isSlot(slot)) continue;
                    book.setHotkey(slot, new SkillBook.Hotkey(rs.getInt("type"), rs.getInt("target_id") & 0xFFFF));
                }
            }
        }
    }

    @Override
    public void save(Connection con, Player player) throws SQLException {
        SkillBook book = Skills.getBook(player);
        java.util.List<SkillBook.Entry> entries;
        SkillBook.Hotkey[] hotkeys;
        int skillPoints;
        byte[] keyboard;
        synchronized (book) { // skill points and the levels they were spent on belong together
            entries = book.getEntries();
            hotkeys = book.getHotkeys();
            skillPoints = book.getSkillPoints();
            keyboard = book.getKeyboard();
        }
        for (String table : new String[]{"player_skills", "player_hotkeys"}) {
            try (PreparedStatement ps = con.prepareStatement("delete from " + table + " where player_id = ?")) {
                ps.setInt(1, player.getId());
                ps.executeUpdate();
            }
        }
        try (PreparedStatement ps = con.prepareStatement("insert into player_skills (player_id, skill_id, level, cooldown_until) values (?, ?, ?, ?)")) {
            for (SkillBook.Entry e : entries) {
                ps.setInt(1, player.getId());
                ps.setInt(2, e.skillID);
                ps.setInt(3, e.level);
                ps.setLong(4, e.readyAt);
                ps.addBatch();
            }
            ps.executeBatch();
        }
        try (PreparedStatement ps = con.prepareStatement("insert into player_hotkeys (player_id, slot, type, target_id) values (?, ?, ?, ?)")) {
            for (int slot = 0; slot < hotkeys.length; slot++) {
                if (hotkeys[slot] == null) continue;
                ps.setInt(1, player.getId());
                ps.setInt(2, slot);
                ps.setInt(3, hotkeys[slot].type);
                ps.setShort(4, (short) hotkeys[slot].id);
                ps.addBatch();
            }
            ps.executeBatch();
        }
        try (PreparedStatement ps = con.prepareStatement("merge into player_skill_info (player_id, skill_points, keyboard) key (player_id) values (?, ?, ?)")) {
            ps.setInt(1, player.getId());
            ps.setInt(2, skillPoints);
            ps.setBytes(3, keyboard);
            ps.executeUpdate();
        }
    }

    @Override
    public void onGameEnter(Player player) {
        SkillBook book = Skills.getBook(player);
        byte[] keyboard = book.getKeyboard();
        SkillBook.Hotkey[] hotkeys = book.getHotkeys();
        if (keyboard != null) {
            Skills.send(player, SkillPacketCreator.getKeyboard(keyboard, hotkeys));
            return;
        }
        Skills.send(player, SkillPacketCreator.getDefaultKeyboard());
        // which also cleared the quick slots of the player info
        for (int i = 0; i < hotkeys.length; i++) {
            if (hotkeys[i] != null) Skills.send(player, SkillPacketCreator.getHotkeySet(i, hotkeys[i]));
        }
    }

    private static void registerCommands() {
        // the client keeps every message that contains /skill for itself, see DevCommandRequest
        Commands.register("addskillpoints", "addskillpoints <amount>", (player, args) -> {
            Skills.addSkillPoints(player, Integer.parseInt(args[0]));
            return "skill points: " + Skills.getSkillPoints(player);
        });
        Commands.register("listskills", "listskills [learnable]", (player, args) -> {
            SkillBook book = Skills.getBook(player);
            if (args.length > 0) {
                return SkillFactory.getSkills().filter(t -> Skills.checkLearn(player, t) == null)
                        .map(t -> t.id + " " + t.name).collect(Collectors.joining(", "));
            }
            return book.getSkillPoints() + " skill points; " + book.getEntries().stream()
                    .map(e -> e.skillID + " " + SkillFactory.get(e.skillID).name + " " + e.level)
                    .collect(Collectors.joining(", "));
        });
        Commands.register("setskill", "setskill <id> [level] - without any requirement", (player, args) -> {
            TemplateSkill t = SkillFactory.get(Integer.parseInt(args[0]));
            if (t == null) return "no such skill";
            int level = args.length > 1 ? Integer.parseInt(args[1]) : t.maxLevel;
            if (level < 0 || level > t.maxLevel) return "the maximum level is " + t.maxLevel;
            Skills.getBook(player).setLevel(t.id, level);
            Skills.send(player, SkillPacketCreator.getSkillList(player));
            Skills.refreshStats(player);
            return t.name + " is now level " + level;
        });
        Commands.register("resetskills", "resetskills", (player, args) -> {
            Skills.resetSkills(player);
            return "skill points: " + Skills.getSkillPoints(player);
        });
        Commands.register("buff", "buff <id> [level]", (player, args) -> {
            int level = args.length > 1 ? Integer.parseInt(args[1]) : 1;
            return SkillEffects.apply(player, player, Integer.parseInt(args[0]), level) ? "ok" : "not a buff, or too many";
        });
        Commands.register("nocooldown", "nocooldown - for skills used so far; the client keeps its own", (player, args) -> {
            Skills.getBook(player).clearCooldowns();
            return "ok";
        });
    }
}
