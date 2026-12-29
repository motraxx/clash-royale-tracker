package com.crtracker.standalone;

final class TestSupport {
    int checks = 0;
    int failures = 0;
    int tests = 0;

    void run(String name, Runnable body) {
        tests++;
        try {
            body.run();
            System.out.println("[PASS] " + name);
        } catch (Throwable t) {
            failures++;
            System.out.println("[FAIL] " + name + ": " + t);
            t.printStackTrace(System.out);
        }
    }

    void check(boolean ok, String msg) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("  ASSERT FAILED: " + msg);
        }
    }

    void eq(long expected, long actual, String msg) {
        check(expected == actual, msg + " (expected " + expected + ", got " + actual + ")");
    }

    void near(double expected, double actual, double eps, String msg) {
        check(Math.abs(expected - actual) <= eps,
                msg + " (expected " + expected + ", got " + actual + ", eps " + eps + ")");
    }

    int finish() {
        System.out.println("Tests: " + tests + ", assertions: " + checks + ", failures: " + failures);
        return failures == 0 ? 0 : 1;
    }
}
