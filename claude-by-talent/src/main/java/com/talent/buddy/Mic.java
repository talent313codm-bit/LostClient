package com.talent.buddy;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.TargetDataLine;
import java.io.ByteArrayOutputStream;

/** Records your default microphone while the talk key is held. */
class Mic {
    static final AudioFormat FORMAT = new AudioFormat(16000, 16, 1, true, false);
    private static final int MAX_BYTES = 16000 * 2 * 30; // 30 seconds

    private TargetDataLine line;
    private Thread thread;
    private ByteArrayOutputStream audio;

    boolean recording() {
        return line != null;
    }

    boolean start() {
        try {
            TargetDataLine opened = AudioSystem.getTargetDataLine(FORMAT);
            opened.open(FORMAT);
            opened.start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            line = opened;
            audio = out;
            thread = new Thread(() -> {
                byte[] buffer = new byte[3200];
                while (opened.isActive() && out.size() < MAX_BYTES) {
                    int read = opened.read(buffer, 0, buffer.length);
                    out.write(buffer, 0, read);
                }
            });
            thread.setDaemon(true);
            thread.start();
            return true;
        } catch (Exception e) {
            line = null;
            return false;
        }
    }

    byte[] stop() {
        line.stop();
        line.close();
        line = null;
        try {
            thread.join(500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return audio.toByteArray();
    }
}
