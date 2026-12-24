package com.izarooni.wkem.feature.party;

/**
 * Numbers of the party system. What the client's help texts state is marked with their string id; everything else is a
 * placeholder.
 */
class PartyRules {

    // string 1257: "A party can include between 2 to 5 players", also the size of the client's array [004C4100]
    static final int MaxMembers = 5;
    /**
     * 0 for no limit. String 3075 says "No level requirements", the older 1258 "[20] higher or lower than other
     * players". The client has a message for both cases but never checks it itself
     */
    static final int MaxLevelDifference = 0;
    // string 3109: "Zed: (Your Level/Total level of a party) x Party Point x 3"
    private static final int ZedPerPoint = 3;
    // string 3111: "Only 80% of the total exp pts will be rewarded" when leaving
    private static final int LeavePercent = 80;

    // TODO placeholder; the client has no time limits, but the one who invited can't invite anyone else until the
    //  server answers, and a dialog that's closed or declined isn't always reported
    static final long AnswerMillis = 30000;
    // TODO placeholder; the text only says "Party members gain bonus points by hunting monsters", "in accordance to the
    //  number of party members"
    private static final int PointPercentPerMember = 10;

    private PartyRules() {
    }

    /**
     * Party points for an npc killed near other members
     *
     * @param nearby members in the same map, including the killer
     */
    static long getPoints(long exp, int nearby) {
        return exp * PointPercentPerMember * (nearby - 1) / 100;
    }

    /**
     * Part of a member in the experience of an npc or in the party points. Strings 3079 and 3108: by level
     */
    static long getShare(long amount, int level, int totalLevel) {
        return amount * level / Math.max(1, totalLevel);
    }

    /** what a share of the party points is worth in zed */
    static int getZed(long points) {
        return (int) Math.min(Integer.MAX_VALUE, points * ZedPerPoint);
    }

    /** the experience paid for a share of the party points if it isn't paid out by a vote */
    static long getLeaveExp(long points) {
        return points * LeavePercent / 100;
    }

    /**
     * Strings 1266 and 3104 differ: "more than half" and "at least 50%" of the members, including the leader. This
     * satisfies both
     */
    static boolean isAccepted(int votes, int voters) {
        return votes * 2 > voters;
    }
}
