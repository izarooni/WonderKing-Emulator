package com.izarooni.wkem.feature;

import com.izarooni.wkem.feature.cashshop.CashShopFeature;
import com.izarooni.wkem.feature.combat.CombatFeature;
import com.izarooni.wkem.feature.console.ConsoleFeature;
import com.izarooni.wkem.feature.inventory.InventoryFeature;
import com.izarooni.wkem.feature.jobs.JobsFeature;
import com.izarooni.wkem.feature.monsterbook.MonsterBookFeature;
import com.izarooni.wkem.feature.portals.PortalsFeature;
import com.izarooni.wkem.feature.quests.QuestsFeature;
import com.izarooni.wkem.feature.shops.ShopsFeature;
import com.izarooni.wkem.feature.skills.SkillsFeature;
import com.izarooni.wkem.feature.warehouse.WarehouseFeature;
import com.izarooni.wkem.life.Player;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class Features {

    private static final List<Feature> features = new ArrayList<>();

    static {
        // one line per feature
        features.add(new InventoryFeature());
        features.add(new WarehouseFeature());
        features.add(new CashShopFeature());
        features.add(new SkillsFeature());
        // after everything that changes stats: HP is limited to the maximum when it's loaded
        features.add(new JobsFeature());
        features.add(new PortalsFeature());
        features.add(new CombatFeature());
        features.add(new QuestsFeature());
        features.add(new ShopsFeature());
        features.add(new MonsterBookFeature());
        features.add(new ConsoleFeature());
    }

    private Features() {
    }

    public static List<Feature> getFeatures() {
        return features;
    }

    public static void init() throws Exception {
        for (Feature f : features) f.init();
        FeatureLinks.connect();
    }

    public static void load(Connection con, Player player) throws SQLException {
        for (Feature f : features) f.load(con, player);
    }

    public static void save(Connection con, Player player) throws SQLException {
        for (Feature f : features) f.save(con, player);
    }

    public static void onGameEnter(Player player) {
        for (Feature f : features) f.onGameEnter(player);
    }
}
