package com.LingoCloudTranslate.lingocloud;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.util.LruCache;

public class TranslationProvider extends ContentProvider {
    public static final Uri CONTENT_URI = Uri.parse("content://com.LingoCloudTranslate.lingocloud.provider/translations");

    // In-memory cache for sub-millisecond IPC reads
    private static final LruCache<String, String> memoryCache = new LruCache<>(5000);

    private final TranslationClient cloud = new TranslationClient();
    private final java.util.concurrent.Semaphore slots = new java.util.concurrent.Semaphore(2);

    @Override
    public android.os.Bundle call(String method, String arg, android.os.Bundle extras) {
        android.os.Bundle out = new android.os.Bundle();
        android.content.Context ctx = getContext();
        if (ctx == null) return out;
        android.content.SharedPreferences prefs = ctx.getSharedPreferences("settings", 0);
        String caller = getCallingPackage();
        String[] packages = ctx.getPackageManager().getPackagesForUid(android.os.Binder.getCallingUid());
        java.util.Set<String> allowed = prefs.getStringSet("app_whitelist", java.util.Collections.emptySet());
        if (caller == null || packages == null || !java.util.Arrays.asList(packages).contains(caller)
                || !allowed.contains(caller) || !prefs.getBoolean("module_enabled", true)) {
            out.putString("error", "Caller not enabled in whitelist");
            return out;
        }
        String service = prefs.getString("service_provider", "Gemini");
        String keyName = service.equals("Gemini") ? "gemini_api_key" : "microsoft_api_key";
        String key = prefs.getString(keyName, "");
        String lang = prefs.getString("target_lang", "en");
        if ("config".equals(method)) {
            out.putBoolean("enabled", !key.isEmpty());
            out.putString("lang", lang);
            return out;
        }
        if (!"translate".equals(method) || arg == null || arg.length() > 500 || key.isEmpty()) return out;
        String cacheKey = arg + "_" + lang;
        String cached = memoryCache.get(cacheKey);
        if (cached != null) {
            out.putString("translation", cached);
            return out;
        }
        if (!slots.tryAcquire()) {
            out.putString("error", "Translation service busy");
            return out;
        }
        try {
            java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.atomic.AtomicReference<String> result = new java.util.concurrent.atomic.AtomicReference<>();
            cloud.translate(arg, service, key, lang, value -> {
                result.set(value);
                latch.countDown();
            });
            if (latch.await(25, java.util.concurrent.TimeUnit.SECONDS)) {
                String value = result.get();
                if (value != null && !value.isEmpty() && !value.startsWith("ERROR_LIMIT_EXCEEDED")) {
                    memoryCache.put(cacheKey, value);
                    out.putString("translation", value);
                } else {
                    out.putString("error", "Cloud translation failed or quota exceeded");
                }
            } else {
                out.putString("error", "Translation timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            out.putString("error", "Interrupted");
        } finally {
            slots.release();
        }
        return out;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        MatrixCursor cursor = new MatrixCursor(new String[]{"original", "translated"});
        if (android.os.Binder.getCallingUid() != android.os.Process.myUid()) return cursor;
        if (selectionArgs == null || selectionArgs.length < 2) return cursor;
        String originalText = selectionArgs[0];
        String targetLang = selectionArgs[1];
        String cacheKey = originalText + "_" + targetLang;

        String translated = memoryCache.get(cacheKey);

        if (translated != null) {
            cursor.addRow(new Object[]{originalText, translated});
        }
        return cursor;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        if (android.os.Binder.getCallingUid() != android.os.Process.myUid() || values == null) return uri;
        String originalText = values.getAsString("original");
        String translated = values.getAsString("translated");
        String targetLang = values.getAsString("targetLang");

        if (originalText != null && translated != null && targetLang != null) {
            memoryCache.put(originalText + "_" + targetLang, translated);
            if (getContext() != null) {
                getContext().getContentResolver().notifyChange(uri, null);
            }
        }
        return uri;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public String getType(Uri uri) {
        return "vnd.android.cursor.dir/vnd.com.LingoCloudTranslate.lingocloud.translation";
    }
}
