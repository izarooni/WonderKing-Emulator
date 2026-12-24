package com.izarooni.wkem.feature.trade;

import com.izarooni.wkem.feature.Commands;
import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.life.Player;
import com.izarooni.wkem.packet.magic.PacketOperations;

/**
 * Trading between two players in the same map
 */
public class TradeFeature implements Feature {

    @Override
    public void init() throws Exception {
        TradeRules.load();
        PacketOperations.Trade_Request.handler = TradeRequest.class;
        PacketOperations.Trade_Offer.handler = TradeOfferRequest.class;
        PacketOperations.Trade_Confirm.handler = TradeConfirmRequest.class;

        Commands.register("trade", "trade [info | with <name> | cancel | refuse | allow]", TradeFeature::runCommand);
    }

    @Override
    public void onGameLeave(Player player) {
        Trades.cancel(player);
    }

    private static String runCommand(Player player, String[] args) {
        switch (args.length == 0 ? "info" : args[0].toLowerCase()) {
            case "info":
                return Trades.describe(player);
            case "with":
                Player target = Features.getOnlinePlayer(args[1]);
                if (target == null) return args[1] + " isn't online";
                Trades.request(player, target.getId());
                return "asked " + target.getUsername();
            case "cancel":
                Trades.cancel(player);
                return "ok";
            case "refuse":
            case "allow":
                Trades.setRefusing(player, args[0].equalsIgnoreCase("refuse"));
                return "ok";
            default:
                return "usage: trade [info | with <name> | cancel | refuse | allow]";
        }
    }
}
