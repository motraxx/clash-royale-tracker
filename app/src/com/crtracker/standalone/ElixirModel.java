package com.crtracker.standalone;

final class ElixirModel {
    static final double START = 6.0;
    static final double MAX = 10.0;
    static final double RATE_NORMAL = 2.8;
    static final double RATE_DOUBLE = 1.4;
    static final double RATE_TRIPLE = 0.9333333333333333;

    double value = START;
    double lastT = 0.0;

    void reset() {
        value = START;
        lastT = 0.0;
    }

    void update(double elapsed) {
        if (elapsed < lastT) {
            lastT = elapsed;
            return;
        }
        double t = lastT;
        double target = elapsed;
        while (t < target && value < MAX) {
            double rate;
            double boundary;
            if (t < 120.0) {
                rate = RATE_NORMAL; boundary = 120.0;
            } else if (t < 180.0) {
                rate = RATE_DOUBLE; boundary = 180.0;
            } else {
                rate = RATE_TRIPLE; boundary = Double.POSITIVE_INFINITY;
            }
            double dt = Math.min(target, boundary) - t;
            if (dt <= 0) break;
            value = Math.min(MAX, value + dt / rate);
            t += dt;
        }
        lastT = target;
    }

    void spend(double elapsed, int cost) {
        update(elapsed);
        value = Math.max(0.0, value - cost);
    }
}
