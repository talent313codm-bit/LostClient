package com.talent.buddy;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayInputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** Uses the speech tools built into Windows, so no extra downloads or accounts. */
class Speech {
    private static final String SAY = "Add-Type -AssemblyName System.Speech;"
            + "[Console]::InputEncoding=[Text.Encoding]::UTF8;"
            + "$t=[Console]::In.ReadToEnd();"
            + "(New-Object System.Speech.Synthesis.SpeechSynthesizer).Speak($t)";

    private static final String LISTEN = "Add-Type -AssemblyName System.Speech;"
            + "[Console]::OutputEncoding=[Text.Encoding]::UTF8;"
            + "$r=New-Object System.Speech.Recognition.SpeechRecognitionEngine;"
            + "$r.LoadGrammar((New-Object System.Speech.Recognition.DictationGrammar));"
            + "$r.SetInputToWaveFile($env:BUDDY_WAV);"
            + "$words=@();"
            + "while($true){try{$x=$r.Recognize()}catch{break};if($x -eq $null){break};$words+=$x.Text};"
            + "$r.Dispose();$words -join ' '";

    private static Process talking;

    static synchronized void say(String text) {
        try {
            if (talking != null) talking.destroy();
            talking = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", SAY)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            // the reply goes in through stdin, never as part of the command
            try (OutputStream in = talking.getOutputStream()) {
                in.write(text.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    static String listen(byte[] pcm) {
        Path wav = null;
        try {
            wav = Files.createTempFile("claudebuddy", ".wav");
            AudioSystem.write(new AudioInputStream(new ByteArrayInputStream(pcm), Mic.FORMAT, pcm.length / 2),
                    AudioFileFormat.Type.WAVE, wav.toFile());
            ProcessBuilder builder = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", LISTEN)
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            builder.environment().put("BUDDY_WAV", wav.toString());
            Process process = builder.start();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroy();
                return "";
            }
            return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "";
        } finally {
            try {
                if (wav != null) Files.deleteIfExists(wav);
            } catch (Exception ignored) {
            }
        }
    }
}
