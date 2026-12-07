package com.soundboard;

/**
 * Application-wide settings (serialised as part of the layout JSON,
 * or saved separately). Held as a plain data class so Gson can handle it.
 */
public class AppSettings {

    /** javax.sound.sampled Mixer name for main playback ("" = system default). */
    public String mainDeviceName    = "";

    /** Mixer name used for the Preview button ("" = same as main). */
    public String previewDeviceName = "";

    /**
     * When true (Linux, needs pactl), the Sound Settings output device is switched
     * before each playback: mainOutputMatch for normal playback, previewOutputMatch
     * for preview. Each is free text matched against the Sound Settings entry names.
     */
    public boolean switchSoundOutput  = false;
    public String  mainOutputMatch    = "Speakers Audio Adapter";
    public String  previewOutputMatch = "Speaker Built-in Audio";

    /** Default colour for new buttons. */
    public String defaultButtonColor = "#3a7ca5";

    /** When true, a button changes to clickedButtonColor once it has been clicked/played. */
    public boolean clickColorEnabled = true;

    /** Colour shown on buttons that have been clicked (#rrggbb). */
    public String clickedButtonColor = "#c0392b";

    /** Cache codec: "WAV" or "MP3". WAV is native Java; MP3 uses ffmpeg if available. */
    public String cacheCodec = "WAV";

    /** Directory to store cached audio files. If empty, defaults to ~/.soundboard-cache. */
    public String cacheDirectory = "";

    /**
     * When true, buttons with no DSP (offset=0, fades=0, volume=100%) are also
     * pre-cached to disk when properties are saved. Default is true so all
     * buttons benefit from instant cache playback.
     */
    public boolean cacheNoDspButtons = true;

    /** "Run Command" section of the settings dialog: command line and its two parameters. */
    public String execCommand = "";
    public String execParam1  = "";
    public String execParam2  = "";

    public AppSettings() {}

    /** Deep copy. */
    public AppSettings copy() {
        AppSettings s = new AppSettings();
        s.mainDeviceName     = mainDeviceName;
        s.previewDeviceName  = previewDeviceName;
        s.switchSoundOutput  = switchSoundOutput;
        s.mainOutputMatch    = mainOutputMatch;
        s.previewOutputMatch = previewOutputMatch;
        s.defaultButtonColor = defaultButtonColor;
        s.clickColorEnabled  = clickColorEnabled;
        s.clickedButtonColor = clickedButtonColor;
        s.cacheCodec         = cacheCodec;
        s.cacheDirectory     = cacheDirectory;
        s.cacheNoDspButtons  = cacheNoDspButtons;
        s.execCommand        = execCommand;
        s.execParam1         = execParam1;
        s.execParam2         = execParam2;
        return s;
    }
}
