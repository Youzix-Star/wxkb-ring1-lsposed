package com.wxkb.ring1sound;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * Replaces WeChat Input Method (WeType / 微信输入法) key-press sounds with ring1.ogg
 * extracted from Huawei Celia Keyboard.
 *
 * Target version: WeType 4.0.5 (versionCode 1446), package com.tencent.wetype.
 *
 * WeType plays key sounds in
 *   com.tencent.wetype.plugin.hld.utils.n1#q3(Context context, int pathId, int stream, float volume)
 * via SoundPool, loading WAV files from assets/sound/key_press_*.wav.
 * We hook that private method and play our own bundled OGG instead. If anything goes wrong
 * we fall back to the original method so the keyboard keeps working.
 */
public class ModuleMain extends XposedModule {
    private static final String TAG = "WxkbRing1Sound";
    private static final String TARGET_PACKAGE = "com.tencent.wetype";
    private static final String UTIL_CLASS = "com.tencent.wetype.plugin.hld.utils.n1";
    private static final String PLAY_METHOD = "q3"; // (Context, int pathId, int stream, float volume)
    private static final String ASSET_NAME = "ring1.ogg";
    private static final String CACHE_FILE_NAME = "wxkb_ring1_sound.ogg";

    private final Object lock = new Object();
    private SoundPool pool;
    private int streamType = Integer.MIN_VALUE;
    private int soundId; // 0 = not loaded, -1 = loading, > 0 = loaded sample id
    private boolean loadRequested;
    private float pendingVolume = 1.0f;
    private File soundFile;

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

    /**
     * @return true if our sound was played (or scheduled to play after loading)
     */
    private boolean playCustom(Context context, int stream, float volume) {
        try {
            float vol = Math.max(0.0f, Math.min(1.0f, volume));
            synchronized (lock) {
                if (pool == null || streamType != stream) {
                    if (pool != null) {
                        try {
                            pool.release();
                        } catch (Throwable ignored) {
                        }
                    }
                    pool = new SoundPool.Builder()
                            .setMaxStreams(5)
                            .setAudioAttributes(new AudioAttributes.Builder()
                                    .setLegacyStreamType(stream)
                                    .build())
                            .build();
                    streamType = stream;
                    soundId = 0;
                    loadRequested = false;
                    pool.setOnLoadCompleteListener((sp, sampleId, status) -> {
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
                    });
                }

                if (soundId > 0) {
                    pool.play(soundId, vol, vol, 0, 0, 1.0f);
                    return true;
                }

                pendingVolume = vol;
                if (!loadRequested) {
                    if (soundFile == null) {
                        soundFile = extractSound(context);
                    }
                    if (soundFile == null) {
                        return false;
                    }
                    loadRequested = true;
                    soundId = -1; // loading
                    int id = pool.load(soundFile.getAbsolutePath(), 1);
                    if (id == 0) {
                        soundId = 0;
                        loadRequested = false;
                        return false;
                    }
                }
                // Loading is in flight; onLoadComplete will play with pendingVolume.
                return true;
            }
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "playCustom failed", t);
            return false;
        }
    }

    /**
     * Extracts assets/ring1.ogg from this module's APK into the target app's cache dir.
     * The target app's own assets are untouched.
     */
    private File extractSound(Context context) {
        try {
            File out = new File(context.getCacheDir(), CACHE_FILE_NAME);
            if (out.exists() && out.length() > 0) {
                return out;
            }
            String moduleApk = getModuleApplicationInfo().sourceDir;
            try (ZipFile zip = new ZipFile(moduleApk)) {
                ZipEntry entry = zip.getEntry("assets/" + ASSET_NAME);
                if (entry == null) {
                    log(Log.ERROR, TAG, "module apk has no assets/" + ASSET_NAME);
                    return null;
                }
                File tmp = new File(context.getCacheDir(), CACHE_FILE_NAME + ".tmp");
                try (InputStream in = zip.getInputStream(entry);
                     OutputStream os = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n);
                    }
                }
                if (tmp.renameTo(out)) {
                    return out;
                }
                if (tmp.delete()) {
                    log(Log.ERROR, TAG, "failed to move extracted sound to " + out);
                }
                return null;
            }
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "extractSound failed", t);
            return null;
        }
    }
}
