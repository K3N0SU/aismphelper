package io.github.k3n0su.aismp.ai;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class JsonSchema {

    private final String json;
    private final String name;

    private JsonSchema(String name, String json) {
        this.name = name;
        this.json = json;
    }

    public String name() {
        return name;
    }

    public String json() {
        return json;
    }

    @Override
    public String toString() {
        return json;
    }

    public static JsonSchema raw(String name, String json) {
        return new JsonSchema(name, json);
    }

    public static Builder object(String name) {
        return new Builder(name);
    }

    public static final class Builder {
        private final String name;
        private final Map<String, String> properties = new LinkedHashMap<>();
        private final List<String> required = new ArrayList<>();
        private String description;

        private Builder(String name) {
            this.name = name;
        }

        public Builder describe(String description) {
            this.description = description;
            return this;
        }

        public Builder stringProperty(String key, String description, boolean isRequired) {
            properties.put(key, "{\"type\":\"string\",\"description\":" + quote(description) + "}");
            if (isRequired) {
                required.add(key);
            }
            return this;
        }

        public Builder enumProperty(String key, String description, List<String> values, boolean isRequired) {
            if (values == null || values.isEmpty()) {
                throw new IllegalArgumentException(
                        "enum property '" + key + "' needs at least one value; an empty enum is "
                                + "unsatisfiable and would make every response invalid");
            }
            StringBuilder sb = new StringBuilder("{\"type\":\"string\",\"description\":");
            sb.append(quote(description)).append(",\"enum\":[");
            for (int i = 0; i < values.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(quote(values.get(i)));
            }
            sb.append("]}");
            properties.put(key, sb.toString());
            if (isRequired) {
                required.add(key);
            }
            return this;
        }

        public Builder integerProperty(String key, String description, Integer min, Integer max,
                                       boolean isRequired) {
            StringBuilder sb = new StringBuilder("{\"type\":\"integer\",\"description\":");
            sb.append(quote(description));
            if (min != null) {
                sb.append(",\"minimum\":").append(min);
            }
            if (max != null) {
                sb.append(",\"maximum\":").append(max);
            }
            sb.append('}');
            properties.put(key, sb.toString());
            if (isRequired) {
                required.add(key);
            }
            return this;
        }

        public Builder numberProperty(String key, String description, Double min, Double max,
                                      boolean isRequired) {
            StringBuilder sb = new StringBuilder("{\"type\":\"number\",\"description\":");
            sb.append(quote(description));
            if (min != null) {
                sb.append(",\"minimum\":").append(min);
            }
            if (max != null) {
                sb.append(",\"maximum\":").append(max);
            }
            sb.append('}');
            properties.put(key, sb.toString());
            if (isRequired) {
                required.add(key);
            }
            return this;
        }

        public Builder booleanProperty(String key, String description, boolean isRequired) {
            properties.put(key, "{\"type\":\"boolean\",\"description\":" + quote(description) + "}");
            if (isRequired) {
                required.add(key);
            }
            return this;
        }

        public Builder stringArrayProperty(String key, String description, boolean isRequired) {
            properties.put(key, "{\"type\":\"array\",\"description\":" + quote(description)
                    + ",\"items\":{\"type\":\"string\"}}");
            if (isRequired) {
                required.add(key);
            }
            return this;
        }

        public Builder objectProperty(String key, String description, JsonSchema nested,
                                      boolean isRequired) {
            String nestedJson = nested.json();
            String spliced = nestedJson.startsWith("{")
                    ? "{\"description\":" + quote(description) + "," + nestedJson.substring(1)
                    : nestedJson;
            properties.put(key, spliced);
            if (isRequired) {
                required.add(key);
            }
            return this;
        }

        public Builder freeObjectProperty(String key, String description, boolean isRequired) {
            properties.put(key, "{\"type\":\"object\",\"description\":" + quote(description) + "}");
            if (isRequired) {
                required.add(key);
            }
            return this;
        }

        public JsonSchema build() {
            if (properties.isEmpty()) {
                throw new IllegalStateException("schema '" + name + "' declares no properties");
            }
            StringBuilder sb = new StringBuilder(256);
            sb.append("{\"type\":\"object\"");
            if (description != null) {
                sb.append(",\"description\":").append(quote(description));
            }
            sb.append(",\"properties\":{");
            boolean first = true;
            for (Map.Entry<String, String> e : properties.entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append(quote(e.getKey())).append(':').append(e.getValue());
            }
            sb.append('}');

            sb.append(",\"required\":[");
            for (int i = 0; i < required.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(quote(required.get(i)));
            }
            sb.append(']');

            sb.append(",\"additionalProperties\":false}");
            return new JsonSchema(name, sb.toString());
        }
    }

    static String quote(String raw) {
        if (raw == null) {
            return "\"\"";
        }
        StringBuilder sb = new StringBuilder(raw.length() + 2);
        sb.append('"');
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
