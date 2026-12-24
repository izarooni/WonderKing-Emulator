package com.izarooni.wkem.feature.combat;

/**
 * Where an npc is. The client moves it by itself between packets, so its movement is repeated here frame by frame:
 * walking to a destination [0048B090] and being pushed by a hit [0048BBC0]. The client of another player doesn't show
 * the push, so there the npc can be somewhere else.
 */
public class NpcMotion {

    private static final double FrameMillis = 1000 / 60d;
    private static final int MaxFrames = 600;

    private final int minX, maxX;
    private float x;
    private double time; // of the last frame

    private boolean walking;
    private float destination, speed;

    private int push; // direction, -1: left, 1: right, 0: not pushed
    private int frame;
    private float pushed; // since the npc last stood still; the client doesn't reset it if a hit follows too soon
    private int distance;
    private float frames;

    public NpcMotion(float x, int minX, int maxX, long now) {
        this.x = x;
        this.minX = minX;
        this.maxX = maxX;
        time = now;
    }

    /**
     * @param value from the hit packet; any other value is the progress of an earlier hit [00453840]
     * @return -1: left, 1: right, 0: this hit didn't push the npc
     */
    static int getDirection(int value) {
        if (value == 1 || value == 1001) return -1;
        return value == 10001 || value == 11001 ? 1 : 0;
    }

    public synchronized float getX(long now) {
        update(now);
        return x;
    }

    /**
     * @param speed distance per frame
     */
    public synchronized void walk(float destination, float speed, long now) {
        update(now);
        this.destination = destination;
        this.speed = speed;
        walking = speed > 0;
    }

    synchronized void push(NpcCombatData data, int direction, long now) {
        if (direction == 0 || !data.isMovedByHits()) return;
        update(now);
        push = direction;
        frame = 1;
        distance = data.knockback;
        frames = data.knockbackSeconds * 60;
    }

    /**
     * The npc died: it doesn't walk anymore, but a push still goes on
     */
    public synchronized void die(long now) {
        update(now);
        walking = false;
        while (push != 0) step();
    }

    private void update(long now) {
        for (int i = 0; i < MaxFrames && (walking || push != 0) && time + FrameMillis <= now; i++) {
            step();
            time += FrameMillis;
        }
        if (!walking && push == 0 || time + FrameMillis <= now) time = now;
    }

    private void step() {
        if (push != 0) stepPush();
        else if (Math.abs((int) x - (int) destination) <= (int) speed + 1) walking = false;
        else x += destination > x ? speed : -speed;
        x = Math.max(minX, Math.min(maxX, x));
    }

    private void stepPush() {
        frame++;
        if (frame >= (int) frames) {
            push = 0;
            pushed = 0;
            return;
        }
        float step = distance / frames + 2;
        if (frame > frames * 0.5f) step = Math.max(1, distance / frames - 2);
        pushed += step * push;
        if (Math.abs((int) pushed) <= distance) x += step * push;
    }
}
