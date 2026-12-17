package io.github.treadpad;

import java.nio.charset.StandardCharsets;

final class Drive {
    static final int SINGLE = 0, SPLIT = 1, TRACKS = 2;
    static final Drive ZERO = new Drive(0, 0, 0, 0, 86);
    private final int[] inputs;
    final int steer, throttle, turret, press, release;

    Drive(int steer, int throttle, int turret, int press, int release) {
        this.inputs=null;
        this.steer = steer;
        this.throttle = throttle;
        this.turret = turret;
        this.press = press;
        this.release = release;
    }

    Drive(int[] raw) {
        inputs=raw.clone();
        steer=throttle=turret=press=release=0;
    }

    byte[] brick(int seq) {
        return brick(seq,0);
    }

    int keys() { return inputs==null?0:inputs[6]; }

    byte[] brick(int seq,int taps) {
        StringBuilder text=new StringBuilder("CB1:").append(seq);
        for (int i=0;i<6;i++) text.append(':').append(inputs==null?0:inputs[i]);
        text.append(':').append(keys() | taps);
        return text.toString().getBytes(StandardCharsets.US_ASCII);
    }

    // Mirror the receiver's channel dead band in the demand display.
    private static int channel(float value) {
        int n = Math.round(value);
        return Math.abs(n) <= 45 ? 0 : Math.max(-500, Math.min(500, n));
    }

    static Drive mix(int mode, float lx, float ly, float rx, float ry, int limit,
                     boolean flipTurn, boolean flipDrive, int turret, int press, int release) {
        float speed = mode == TRACKS ? (ly + ry) / 2 : ly;
        float turn = mode == TRACKS ? (ly - ry) / 2 : mode == SINGLE ? lx : rx;
        float k = limit * 5f / Math.max(1, Math.abs(speed) + Math.abs(turn));
        // Motor 1 is right, motor 2 is left. Both channels use reversed
        // polarity on the reference Mini T.
        int steering = channel((flipTurn ? 1 : -1) * turn * k);
        int throttle = channel((flipDrive ? 1 : -1) * speed * k);
        // Both halves can round up on a half-step. Preserve exact single-track motion.
        if (Math.abs(steering) + Math.abs(throttle) > limit * 5) {
            if (Math.abs(steering) == Math.abs(throttle)) steering -= Integer.signum(steering);
            throttle -= Integer.signum(throttle);
        }
        return new Drive(steering, throttle, turret, press, release);
    }

    boolean idle() {
        if (inputs!=null) for (int v:inputs) if (v!=0) return false;
        return steer == 0 && throttle == 0 && turret == 0 && press == 0; }

    byte[] fourChannels() {
        // Rocker is momentary. The push button returns to centre on release.
        int ch3=1500+Integer.signum(turret)*500;
        int ch4=press==0 ? 1500 : 2000;
        return ("SRV"+(1500+steer)+(1500+throttle)+ch3+ch4+"#").getBytes(StandardCharsets.US_ASCII);
    }

    byte[] packet(int seq) {
        String s = seq < 0 ? "SRV" + (1500 + steer) + (1500 + throttle) + "15001500#"
                : "TP1:" + seq + ":" + steer + ":" + throttle + ":" + turret + ":" + press + ":" + release;
        return s.getBytes(StandardCharsets.US_ASCII);
    }
}
