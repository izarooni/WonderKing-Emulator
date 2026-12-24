package com.izarooni.wkem.feature;

import com.izarooni.wkem.feature.cashshop.CashPacketCreator;
import com.izarooni.wkem.feature.cashshop.CashShop;
import com.izarooni.wkem.feature.cashshop.ExpTickets;
import com.izarooni.wkem.feature.combat.Combat;
import com.izarooni.wkem.feature.combat.DamageLimit;
import com.izarooni.wkem.feature.combat.MapDrops;
import com.izarooni.wkem.feature.friends.GameOptions;
import com.izarooni.wkem.feature.friends.TalkRequest;
import com.izarooni.wkem.feature.inventory.EquipRules;
import com.izarooni.wkem.feature.inventory.ItemDrops;
import com.izarooni.wkem.feature.inventory.ItemUse;
import com.izarooni.wkem.feature.inventory.PlayerItems;
import com.izarooni.wkem.feature.jobs.Jobs;
import com.izarooni.wkem.feature.jobs.JobsFeature;
import com.izarooni.wkem.feature.jobs.Progress;
import com.izarooni.wkem.feature.monsterbook.MonsterBook;
import com.izarooni.wkem.feature.party.Parties;
import com.izarooni.wkem.feature.party.PartyLoot;
import com.izarooni.wkem.feature.portals.MapTransfers;
import com.izarooni.wkem.feature.portals.PortalKeys;
import com.izarooni.wkem.feature.quests.QuestHooks;
import com.izarooni.wkem.feature.quests.QuestProgress;
import com.izarooni.wkem.feature.skills.SkillDamage;
import com.izarooni.wkem.feature.skills.SkillEffects;
import com.izarooni.wkem.feature.skills.Skills;
import com.izarooni.wkem.feature.trade.Trades;
import com.izarooni.wkem.feature.warehouse.WarehouseFeature;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.life.meta.storage.Item;
import com.izarooni.wkem.life.meta.storage.Storage;
import com.izarooni.wkem.life.meta.storage.StorageType;
import com.izarooni.wkem.server.world.Map;

import java.util.function.Predicate;

/**
 * Where features meet, so that they don't have to know each other
 */
class FeatureLinks {

    private FeatureLinks() {
    }

    /**
     * After {@link Feature#init()} of every feature
     */
    static void connect() {
        connectJobs();
        connectCombat();
        connectItems();
        connectCashItems();
        connectParties();
        connectTrades();

        MapTransfers.setQuestAccepted((player, questID) ->
                QuestProgress.isActive(player, questID) || QuestProgress.isCompleted(player, questID));
        MonsterBook.transformEffect = (player, c) -> {
            if (!SkillEffects.apply(player, player, c.skillID, 1)) MonsterBook.showTransform(player, c);
        };
    }

    private static int[] getJobs(Player player) {
        return new int[]{player.getJob(), player.getJob2(), player.getJob3(), player.getJob4()};
    }

    private static void connectJobs() {
        EquipRules.jobs = FeatureLinks::getJobs;
        Skills.setJobProvider(FeatureLinks::getJobs);
        QuestProgress.setHooks(new QuestHooks() {
            @Override
            public boolean hasJob(Player player, int job) {
                for (int j : getJobs(player)) {
                    if (j == job) return true;
                }
                return false;
            }

            @Override
            public void gainSkillPoints(Player player, int points) {
                Skills.addSkillPoints(player, points);
            }

            @Override
            public void advanceJob(Player player, int tier) {
                if (Jobs.getNextStage(player) == tier) JobsFeature.offerJobChange(player, true);
            }
        });
    }

    private static void connectCombat() {
        DamageLimit.setSkillLevels(Skills::getSkillLevel);
        DamageLimit.setSkillLimit(SkillDamage::getMaxDamage);
        Combat.addKillListener((player, npc) -> {
            for (Player hunter : Parties.getHunters(player)) QuestProgress.onNpcKilled(hunter, npc.getTemplate().id);
        });
        Combat.addKillListener((player, npc) -> {
            short card = MonsterBook.rollCardDrop(npc.getTemplate().id);
            Map map = player.getMap();
            if (card != 0 && map != null) {
                map.getDrops().spawn(player.getId(), Combat.DropOwnerSeconds, card, 1, npc.getLocation().getX(), npc.getLocation().getY());
            }
        });
    }

    private static void connectTrades() {
        MapTransfers.onEnter(Trades::cancel);
        Combat.addDeathListener(Trades::cancel);
        Trades.setRefusesTrades(player -> GameOptions.isRefused(player, GameOptions.RefuseTrade));
        TalkRequest.setTrading(Trades::isTrading);
    }

    private static void connectParties() {
        SkillEffects.setPartyPredicate(Parties::isSameParty);
        Parties.setRefusesInvitations(player -> GameOptions.isRefused(player, GameOptions.RefuseParty));
        Combat.setExpReward(Parties::reward);
        MapDrops.setLootRule(new PartyLoot());
    }

    private static void connectItems() {
        ItemDrops.handler = (player, item) -> {
            Map map = player.getMap();
            return map != null && map.getDrops().spawn(0, 0, item, player.getLocation().getX(), player.getLocation().getY()) != null;
        };
        for (short key : PortalKeys.getKeys()) {
            ItemUse.registerItem(key, (player, item) -> {
                PortalKeys.onItemUsed(player, item.getId());
                return true;
            });
        }
        // buffs; other types refer to skills as well, e.g. monster cards, but do something else when used
        ItemUse.fallback = (player, item) -> {
            long type = item.getTemplate().itemTypeId;
            if (type != Item.Type.Consumable.Id && type != Item.Type.Consumable_Buff.Id && type != Item.Type.Consumable_Heal.Id) return false;
            return SkillEffects.apply(player, player, (int) item.getTemplate().skillID, 1);
        };
        ItemUse.registerType(Item.Type.Stat_Reset, (player, item) -> Progress.resetStats(player));
    }

    private static void connectCashItems() {
        Progress.setLevelListener(CashShop::onLevelUp);
        PlayerGains.setHuntingBonus(ExpTickets::getBonus);
        registerCashUse(Item.Type.Bag_Plus_Item, player -> addBag(player, StorageType.Item));
        registerCashUse(Item.Type.Bag_Plus_Equip, player -> addBag(player, StorageType.Equip));
        registerCashUse(Item.Type.Bag_Plus_WH, WarehouseFeature::addBag);
        registerCashUse(Item.Type.Stat_Reset, Progress::resetStats);
        registerCashUse(Item.Type.Skill_Reset, player -> {
            if (!Skills.hasSkills(player)) return false;
            Skills.resetSkills(player);
            return true;
        });
    }

    private static boolean addBag(Player player, StorageType type) {
        Storage storage = player.getStorage().get(type);
        return storage.getBags() < Storage.MaxBags && PlayerItems.addBag(player, type);
    }

    /**
     * @param effect returns false, changing nothing, if the item has no effect now
     */
    private static void registerCashUse(Item.Type type, Predicate<Player> effect) {
        CashShop.registerUse(type.Id, (player, item, reader, transaction) -> {
            if (!effect.test(player)) return CashPacketCreator.NotAvailable;
            transaction.consume(item, 1);
            return CashPacketCreator.Ok;
        });
    }
}
