package com.wxkb.ring1sound;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * Replaces WeChat Input Method (WeType / 微信输入法) key-press sounds with sound effects
 * bundled in Huawei Celia Keyboard, or with a user-imported custom audio file.
 *
 * Target version: WeType 4.0.5 (versionCode 1446), package com.tencent.wetype.
 *
 * WeType plays key sounds in
 *   com.tencent.wetype.plugin.hld.utils.n1#q3(Context context, int pathId, int stream, float volume)
 * via SoundPool, loading WAV files from assets/sound/key_press_*.wav.
 * We hook that private method and play the sound selected in the module's settings page.
 * The selection is shared through LSPosed remote preferences (group "config") and updated live
 * while the keyboard is running. If anything goes wrong we fall back to the original method
 * so the keyboard keeps working.
 */
public class ModuleMain extends XposedModule {
    private static final String TAG = "WxkbRing1Sound";
    private static final String TARGET_PACKAGE = "com.tencent.wetype";
    private static final String UTIL_CLASS = "com.tencent.wetype.plugin.hld.utils.n1";
    private static final String PLAY_METHOD = "q3"; // (Context, int pathId, int stream, float volume)

    private static final String PREFS_GROUP = "config";
    private static final String KEY_SOUND = "sound_id";
    private static final String KEY_VOLUME = "volume_multiplier";
    private static final String KEY_SOUND_REV = "sound_rev";

    private static final String SOUND_DEFAULT = "ring1";
    private static final String SOUND_ORIGINAL = "original";
    private static final String SOUND_CUSTOM = "custom";

    private static final String ASSET_DIR = "assets/sounds/";
    private static final String CACHE_DIR = "wxkb_sound_cache";
    private static final String CUSTOM_REMOTE_FILE = "custom.audio";

    private final Object lock = new Object();
    private SoundPool pool;
    private int streamType = Integer.MIN_VALUE;
    private String loadedKey;      // sound id currently loaded into the pool
    private String loadedPath;     // cache file backing loadedKey
    private int soundId;           // 0 = not loaded, -1 = loading, > 0 = loaded sample id
    private boolean loadRequested;
    private float pendingVolume = 1.0f;
    private float volumeScale = 1.0f;
    private volatile String selectedSound = SOUND_DEFAULT;
    private volatile int soundRev;
    private int loadedRev = -1;
    private SharedPreferences prefs;

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        log(Log.INFO, TAG, "loaded in process " + param.getProcessName()
                + ", framework=" + getFrameworkName()
                + ", api=" + getApiVersion());
    }

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        if (!TARGET_PACKAGE.equals(param.getPackageName())) {
            return;
        }
        try {
            prefs = getRemotePreferences(PREFS_GROUP);
            refreshSettings();
            prefs.registerOnSharedPreferenceChangeListener((p, key) -> refreshSettings());
        } catch (Throwable t) {
            log(Log.WARN, TAG, "remote preferences unavailable: " + t);
        }
        try {
            Class<?> clazz = Class.forName(UTIL_CLASS, false, param.getClassLoader());
            Method play = clazz.getDeclaredMethod(
                    PLAY_METHOD, Context.class, int.class, int.class, float.class);

            hook(play).setPriority(PRIORITY_DEFAULT).intercept(chain -> {
                Context context = (Context) chain.getArg(0);
                int stream = (Integer) chain.getArg(2);
                float volume = (Float) chain.getArg(3);
                if (playCustom(context, stream, volume)) {
                    return null; // void method; skip the original WAV playback
                }
                return chain.proceed(); // fallback to original sound
            });

            log(Log.INFO, TAG, "hooked " + UTIL_CLASS + "#" + PLAY_METHOD
                    + " in process " + TARGET_PACKAGE);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "hook failed: " + UTIL_CLASS + "#" + PLAY_METHOD, t);
        }
    }

    private void refreshSettings() {
        try {
            if (prefs == null) {
                return;
            }
            String sound = prefs.getString(KEY_SOUND, SOUND_DEFAULT);
            selectedSound = (sound == null || sound.isEmpty()) ? SOUND_DEFAULT : sound;
            volumeScale = clamp(prefs.getFloat(KEY_VOLUME, 1.0f), 0.0f, 2.0f);
            soundRev = prefs.getInt(KEY_SOUND_REV, 0);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "refreshSettings failed: " + t);
        }
    }

    /**
     * @return true if our sound was played (or scheduled to play after loading)
     */
    private boolean playCustom(Context context, int stream, float volume) {
        try {
            String wanted = selectedSound;
            if (wanted == null || wanted.isEmpty()) {
                wanted = SOUND_DEFAULT;
            }
            if (SOUND_ORIGINAL.equals(wanted)) {
                return false;
            }
            float vol = clamp(volume * volumeScale, 0.0f, 1.0f);

            int rev = soundRev;
            synchronized (lock) {
                if (pool == null || streamType != stream || !wanted.equals(loadedKey) || rev != loadedRev) {
                    resetPoolLocked();
                    File file = resolveSoundFile(context, wanted);
                    if (file == null) {
                        return false; // fallback to the original sound
                    }
                    pool = buildPool(stream);
                    streamType = stream;
                    loadedKey = wanted;
                    loadedRev = rev;
                    loadedPath = file.getAbsolutePath();
                    soundId = 0;
                    loadRequested = false;
                    pool.setOnLoadCompleteListener((sp, sampleId, status) ->
                            onSampleLoaded(sp, sampleId, status));
                }

                if (soundId > 0) {
                    pool.play(soundId, vol, vol, 0, 0, 1.0f);
                    return true;
                }

                pendingVolume = vol;
                if (!loadRequested) {
                    loadRequested = true;
                    soundId = -1; // loading
                    int id = pool.load(loadedPath, 1);
                    if (id == 0) {
                        soundId = 0;
                        loadRequested = false;
                        return false;
                    }
                }
                // Loading is in flight; onSampleLoaded will play with pendingVolume.
                return true;
            }
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "playCustom failed", t);
            return false;
        }
    }

    private SoundPool buildPool(int stream) {
        return new SoundPool.Builder()
                .setMaxStreams(5)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setLegacyStreamType(stream)
                        .build())
                .build();
    }

    private void onSampleLoaded(SoundPool sp, int sampleId, int status) {
        float v = 0.0f;
        boolean ok = false;
        synchronized (lock) {
            if (status == 0) {
                soundId = sampleId;
                v = pendingVolume;
                ok = true;
            } else {
                soundId = 0;
                loadRequested = false;
            }
        }
        if (ok) {
            try {
                sp.play(sampleId, v, v, 0, 0, 1.0f);
            } catch (Throwable ignored) {
            }
        } else {
            log(Log.ERROR, TAG, "SoundPool load failed, status=" + status);
        }
    }

    private void resetPoolLocked() {
        if (pool != null) {
            try {
                pool.release();
            } catch (Throwable ignored) {
            }
        }
        pool = null;
        streamType = Integer.MIN_VALUE;
        loadedKey = null;
        loadedPath = null;
        soundId = 0;
        loadRequested = false;
    }

    /**
     * Resolves the selected sound to a local file the SoundPool can load.
     * Built-in sounds are extracted from this module APK; the custom sound is fetched from
     * LSPosed remote files (written by the module app's settings page).
     */
    private File resolveSoundFile(Context context, String id) {
        File dir = new File(context.getCacheDir(), CACHE_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            log(Log.ERROR, TAG, "cannot create cache dir " + dir);
            return null;
        }
        if (SOUND_CUSTOM.equals(id)) {
            return resolveCustomFile(dir);
        }
        if (!id.matches("[a-z0-9_]+(/[a-z0-9_]+)*")) {
            log(Log.ERROR, TAG, "invalid sound id: " + id);
            return null;
        }
        File out = new File(dir, id.replace('/', '_') + ".ogg");
        if (out.exists() && out.length() > 0) {
            return out;
        }
        File tmp = new File(dir, out.getName() + ".tmp");
        try (ZipFile zip = new ZipFile(getModuleApplicationInfo().sourceDir)) {
            ZipEntry entry = zip.getEntry(ASSET_DIR + id + ".ogg");
            if (entry == null) {
                log(Log.ERROR, TAG, "sound asset missing: " + id);
                return null;
            }
            try (InputStream in = zip.getInputStream(entry)) {
                copyToFile(in, tmp);
            }
            if (tmp.length() <= 0) {
                if (!tmp.delete()) {
                    log(Log.WARN, TAG, "cannot delete empty temp file " + tmp);
                }
                return null;
            }
            if (out.exists() && !out.delete()) {
                log(Log.WARN, TAG, "cannot replace cached sound " + out);
            }
            if (!tmp.renameTo(out)) {
                if (!tmp.delete()) {
                    log(Log.WARN, TAG, "cannot delete temp file " + tmp);
                }
                return null;
            }
            return out;
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "extract sound " + id + " failed", t);
            if (!tmp.delete()) {
                log(Log.WARN, TAG, "cannot delete temp file " + tmp);
            }
            return null;
        }
    }

    private File resolveCustomFile(File dir) {
        File out = new File(dir, "custom.audio");
        File tmp = new File(dir, "custom.audio.tmp");
        try (ParcelFileDescriptor pfd = openRemoteFile(CUSTOM_REMOTE_FILE);
             InputStream in = new FileInputStream(pfd.getFileDescriptor())) {
            copyToFile(in, tmp);
            if (tmp.length() <= 0) {
                if (!tmp.delete()) {
                    log(Log.WARN, TAG, "cannot delete empty temp file " + tmp);
                }
                return out.exists() && out.length() > 0 ? out : null;
            }
            if (out.exists() && !out.delete()) {
                log(Log.WARN, TAG, "cannot replace cached custom sound " + out);
            }
            if (!tmp.renameTo(out)) {
                if (!tmp.delete()) {
                    log(Log.WARN, TAG, "cannot delete temp file " + tmp);
                }
                return null;
            }
            return out;
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "read custom sound failed", t);
            if (!tmp.delete()) {
                log(Log.WARN, TAG, "cannot delete temp file " + tmp);
            }
            return out.exists() && out.length() > 0 ? out : null;
        }
    }

    private static void copyToFile(InputStream in, File dst) throws Exception {
        try (OutputStream os = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
            }
        }
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
