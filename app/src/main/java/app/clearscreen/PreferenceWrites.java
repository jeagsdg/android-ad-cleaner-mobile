package app.clearscreen;

import android.content.SharedPreferences;

/** Caller serializes access to these keys across instances, including reads. */
final class PreferenceWrites {
    private PreferenceWrites() {}

    static void commit(SharedPreferences data, String failure, String... pairs) {
        SharedPreferences.Editor update = data.edit();
        SharedPreferences.Editor undo = data.edit();
        for (int i = 0; i < pairs.length; i += 2) {
            String key = pairs[i];
            if (data.contains(key)) undo.putString(key, data.getString(key, null));
            else undo.remove(key);
            update.putString(key, pairs[i + 1]);
        }
        boolean saved = false;
        try {
            saved = update.commit();
            if (!saved) throw new IllegalStateException(failure);
        } finally {
            // Android updates the process-wide map even when disk I/O fails.
            // Restore only the affected keys before any reader or later write can reuse them.
            if (!saved && !undo.commit())
                android.util.Log.w("PreferenceWrites", "Restored settings in memory, storage is still unavailable");
        }
    }
}
