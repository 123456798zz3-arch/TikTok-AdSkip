package android.content;

import java.util.Map;

public class SharedPreferences {
    private final Map<String, Object> kept;

    SharedPreferences(Map<String, Object> kept) {
        this.kept = kept;
    }

    public int getInt(String key, int otherwise) {
        return (Integer) kept.getOrDefault(key, otherwise);
    }

    public long getLong(String key, long otherwise) {
        return (Long) kept.getOrDefault(key, otherwise);
    }

    public Editor edit() {
        return new Editor();
    }

    public class Editor {
        public Editor putInt(String key, int value) {
            kept.put(key, value);
            return this;
        }

        public Editor putLong(String key, long value) {
            kept.put(key, value);
            return this;
        }

        public void apply() {}
    }
}
