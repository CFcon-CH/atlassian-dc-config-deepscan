package platform.fixture.http;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Recording {
    public static class Parameters extends LinkedHashMap<String, List<String>> {
        public Parameters(Map<String, String> parameters) {
            parameters.forEach((key, value) -> put(key, List.of(value)));
        }

        public String getFirst(String key) {
            List<String> values = get(key);
            return values == null || values.isEmpty() ? null : values.get(0);
        }
    }

    public int status;
    public Object entity;
    public final Map<String, Object> headers = new LinkedHashMap<>();
}