package com.crtracker.standalone;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Running commands as root (Magisk su) from the app. */
final class Root {
    private Root() {}

    private static final int MAX_OUTPUT_BYTES = 16 * 1024 * 1024;

    static final class Result {
        final int code;
        final String out;
        Result(int code, String out) { this.code = code; this.out = out; }
    }

    static Result su(String cmd, long timeoutMs) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder("su", "-c", cmd);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        try {
            // Close stdin immediately: none of our commands read it, and an open pipe
            // would make commands that wait for EOF hang until the timeout.
            p.getOutputStream().close();
        } catch (Exception ignored) {
        }
        final ByteArrayOutputStream baos = new ByteArrayOutputStream();
        final Object outLock = new Object();
        Thread reader = new Thread(() -> {
            try (InputStream in = p.getInputStream()) {
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) >= 0) {
                    synchronized (outLock) {
                        int room = MAX_OUTPUT_BYTES - baos.size();
                        if (room > 0) baos.write(b, 0, Math.min(n, room));
                    }
                }
            } catch (Exception ignored) {
            }
        }, "cr-su-reader");
        reader.setDaemon(true);
        reader.start();
        try {
            boolean finished = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                killQuietly(p);
                closeQuietly(p.getInputStream());
                throw new IOException("Root command timed out (su).");
            }
            try {
                reader.join(2000);
            } catch (InterruptedException e) {
                closeQuietly(p.getInputStream());
                throw e;
            }
            if (reader.isAlive()) {
                // A background descendant may still hold the inherited stdout pipe;
                // close our end so the reader exits and we never race its writes.
                closeQuietly(p.getInputStream());
                try {
                    reader.join(200);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] out;
            synchronized (outLock) {
                out = baos.toByteArray();
            }
            return new Result(p.exitValue(), new String(out, StandardCharsets.UTF_8));
        } finally {
            if (p.isAlive()) killQuietly(p);
        }
    }

    private static void killQuietly(Process p) {
        try {
            p.destroy();
            if (!p.waitFor(150, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly();
                p.waitFor(300, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            try { p.destroyForcibly(); } catch (Exception ignored) {}
        } catch (Exception ignored) {
            try { p.destroyForcibly(); } catch (Exception ignored2) {}
        }
    }

    private static void closeQuietly(InputStream in) {
        if (in == null) return;
        try { in.close(); } catch (Exception ignored) {}
    }

    static void writeBytes(Process p, byte[] data) {
        try (OutputStream os = p.getOutputStream()) {
            os.write(data);
        } catch (Exception ignored) {
        }
    }
}
