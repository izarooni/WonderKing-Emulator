package com.izarooni.wkem.feature.combat;

import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.io.ItemFactory;
import com.izarooni.wkem.life.Npc;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.magic.PacketOperations;
import com.izarooni.wkem.server.world.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Comparator;
import java.util.stream.Collectors;

/**
 * Damage in both directions, npc death and respawn, drops and player death
 */
public class CombatFeature implements Feature {

    private static final Logger LOGGER = LoggerFactory.getLogger(CombatFeature.class);

    @Override
    public void init() throws Exception {
        NpcCombatData.load();
        SkillDamageData.load();
        LOGGER.info("combat data for {} npcs and {} skills cached", NpcCombatData.size(), SkillDamageData.size());

        PacketOperations.Damage.handler = DamageRequest.class;
        PacketOperations.Unk0x0192.handler = DelayedDamageRequest.class; // 402
        PacketOperations.Item_Pickup.handler = ItemPickupRequest.class;

        Commands.register("npclist", "npclist", CombatFeature::listNpcs);
        Commands.register("npchit", "npchit <object id> <damage>", CombatFeature::hitNpc);
        Commands.register("itemdrop", "itemdrop <item id> [quantity]", CombatFeature::dropItem);
        Commands.register("hurtme", "hurtme <damage>", CombatFeature::hurtPlayer);
    }

    private static Map mapOf(Player player) {
        Map map = player.getMap();
        if (map == null) throw new IllegalStateException("not in a map");
        return map;
    }

    private static String listNpcs(Player player, String[] args) {
        Map map = mapOf(player);
        if (map.getNpcs() == null) return "no npcs in this map";
        return map.getNpcs().values().stream()
                .sorted(Comparator.comparingInt(Npc::getObjectID))
                .map(n -> String.format("%d: npc %d %s", n.getObjectID(), n.getTemplate().id,
                        n.isDead() ? "dead" : n.getHp() + "/" + n.getMaxHp()))
                .collect(Collectors.joining("\n"));
    }

    private static String hitNpc(Player player, String[] args) {
        if (args.length < 2) return "usage: npchit <object id> <damage>";
        Map map = mapOf(player);
        Npc npc = map.getNpcs() == null ? null : map.getNpcs().get(Integer.parseInt(args[0]));
        if (npc == null) return "no such npc";
        int damage = Integer.parseInt(args[1]);
        if (damage < 1) return "damage must be positive";
        if (!Combat.damageNpc(player, map, npc, damage)) return "npc " + args[0] + " can't be hit now";
        return "npc " + args[0] + " has " + npc.getHp() + " hp left";
    }

    private static String dropItem(Player player, String[] args) {
        if (args.length < 1) return "usage: itemdrop <item id> [quantity]";
        short itemID = Short.parseShort(args[0]);
        int quantity = args.length > 1 ? Integer.parseInt(args[1]) : 1;
        if (ItemFactory.getBaseItem(itemID) == null) return "no such item";
        MapDrops.Drop drop = mapOf(player).getDrops().spawn(0, 0, itemID, quantity,
                player.getLocation().getX() + 150, player.getLocation().getY());
        return drop == null ? "nothing dropped" : "drop " + drop.index;
    }

    private static String hurtPlayer(Player player, String[] args) {
        if (args.length < 1) return "usage: hurtme <damage>";
        Combat.damagePlayer(player, Integer.parseInt(args[0]));
        player.getUser().sendPacket(CombatPackets.getPlayerVitals(player));
        return "hp " + player.getHp() + "/" + player.getMaxHp();
    }
}
