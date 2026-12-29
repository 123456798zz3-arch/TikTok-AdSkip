package android.content;

public class SharedPreferences {
    public String getString(String key, String otherwise) {
        return Context.kept.getOrDefault(key, otherwise);
    }

    public Editor edit() {
        return new Editor();
    }

    public static class Editor {
        private String key, value;

        public Editor putString(String key, String value) {
            this.key = key;
            this.value = value;
            return this;
        }

        public boolean commit() {
            if (Context.full) return false;
            Context.kept.put(key, value);
            return true;
        }
    }
}
