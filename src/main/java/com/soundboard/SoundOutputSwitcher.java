package com.soundboard;

import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Switches the Linux Mint (Cinnamon) Sound Settings "Output" device by
 * driving PulseAudio / PipeWire-pulse through the {@code pactl} command.
 *
 * Cinnamon lists one entry per sink *port* (for example "Speaker – Built-in
 * Audio" and "Headphones – Built-in Audio" are two ports of one sink), so
 * an {@link Output} is a sink + port pair. Switching sets the sink's active
 * port and then makes the sink the default output.
 *
 * An output is chosen with a free-text key such as "Speaker Built-in Audio".
 * Every word of the key must appear (case-insensitive) in the port
 * description, sink description or sink name.
 */
public final class SoundOutputSwitcher {

    private SoundOutputSwitcher() {}

    public static final class Output {
        public final String sinkName, sinkDesc, portName, portDesc;
        Output(String sinkName, String sinkDesc, String portName, String portDesc) {
            this.sinkName = sinkName; this.sinkDesc = sinkDesc;
            this.portName = portName; this.portDesc = portDesc;
        }
        /** Text shown in the settings dialog, e.g. "Speaker – Built-in Audio Analog Stereo". */
        public String label() {
            return (portDesc == null || portDesc.isBlank()) ? sinkDesc : portDesc + " – " + sinkDesc;
        }
        boolean matches(String key) {
            // ignore stray symbols such as the "–" or "+" of a dropdown label
            String[] words = key.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}()/.\\-]+", " ")
                                .trim().split("\\s+");
            if (words.length == 0 || words[0].isEmpty()) return false;
            String hay = ((portDesc == null ? "" : portDesc) + " " + sinkDesc + " " + sinkName)
                    .toLowerCase(Locale.ROOT);
            for (String w : words) if (!hay.contains(w)) return false;
            // Sound Settings entries are "<port> <device>". The first word must name the
            // *port* ("Speaker" vs "Headphones"), otherwise "Speaker Built-in Audio" would
            // also match the Headphones port of a sink called "... Speaker + Headphones".
            if (portDesc != null && !portDesc.isBlank()) {
                String pd = stem(portDesc.toLowerCase(Locale.ROOT));
                if (!pd.startsWith(stem(words[0]))) return false;
            }
            return true;
        }
        private static String stem(String w) { return w.endsWith("s") ? w.substring(0, w.length() - 1) : w; }
        @Override public String toString() { return label(); }
    }

    /** All sink/port combinations currently known to the sound server (empty if pactl is unusable). */
    public static List<Output> list() {
        List<Output> out = new ArrayList<>();
        String txt;
        try { txt = run("pactl", "list", "sinks"); }
        catch (Exception ex) { return out; }

        String name = null, desc = null;
        List<String[]> ports = new ArrayList<>();
        boolean inPorts = false;
        for (String line : (txt + "\nSink #END").split("\n")) {
            if (line.startsWith("Sink #")) {
                flush(out, name, desc, ports);
                name = null; desc = null; ports = new ArrayList<>(); inPorts = false;
            } else if (line.startsWith("\tName: ")) {
                name = line.substring(7).trim();
            } else if (line.startsWith("\tDescription: ")) {
                desc = line.substring(14).trim();
            } else if (line.startsWith("\tPorts:")) {
                inPorts = true;
            } else if (inPorts && line.startsWith("\t\t")) {
                String l = line.trim();
                int c = l.indexOf(": ");
                if (c > 0) {
                    String pn = l.substring(0, c);
                    String pd = l.substring(c + 2);
                    int t = pd.lastIndexOf(" (type:");
                    if (t >= 0) pd = pd.substring(0, t);
                    // "not available" ports (e.g. unplugged headphones) are still listed
                    ports.add(new String[] { pn, pd.trim() });
                }
            } else if (line.startsWith("\t") && !line.startsWith("\t\t")) {
                inPorts = false;   // next top-level property ends the Ports block
            }
        }
        return out;
    }

    private static void flush(List<Output> out, String name, String desc, List<String[]> ports) {
        if (name == null) return;
        if (desc == null) desc = name;
        if (ports.isEmpty()) out.add(new Output(name, desc, null, null));
        for (String[] p : ports) out.add(new Output(name, desc, p[0], p[1]));
    }

    /**
     * Make the output matching {@code key} the active one.
     * @return null on success, otherwise a human-readable error message
     */
    public static String switchTo(String key) {
        List<Output> all = list();
        if (all.isEmpty())
            return "Could not read sound outputs (is 'pactl' installed? sudo apt install pulseaudio-utils).";
        Output target = null;
        // A label picked from the dropdown matches exactly; typed words match loosely.
        for (Output o : all) if (o.label().equals(key.trim())) { target = o; break; }
        if (target == null)
            for (Output o : all) if (o.matches(key)) { target = o; break; }
        if (target == null) return "No sound output matches \"" + key + "\" in Sound Settings.";
        try {
            if (target.portName != null)
                run("pactl", "set-sink-port", target.sinkName, target.portName);
            run("pactl", "set-default-sink", target.sinkName);
            AppLogger.info("Sound output switched to: " + target.label() + " [" + target.sinkName
                + (target.portName != null ? " / " + target.portName : "") + "]");
            return null;
        } catch (Exception ex) {
            return "Could not switch sound output to \"" + target.label() + "\": " + ex.getMessage();
        }
    }

    private static String run(String... cmd) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.environment().put("LANG", "C");
        pb.environment().put("LC_ALL", "C");   // keep pactl output un-translated for parsing
        pb.redirectErrorStream(true);
        Process p = pb.start();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String l;
            while ((l = r.readLine()) != null) sb.append(l).append('\n');
        }
        if (!p.waitFor(2, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IOException("pactl timed out"); }
        if (p.exitValue() != 0) throw new IOException(sb.toString().trim());
        return sb.toString();
    }
}
