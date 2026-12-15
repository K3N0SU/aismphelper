package io.github.k3n0su.aismp.ai.impl;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.k3n0su.aismp.ai.JsonSchema;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class GbnfGrammar {

    private GbnfGrammar() {
    }

    public static String fromJsonSchema(JsonSchema schema) {
        JsonElement parsed = JsonParser.parseString(schema.json());
        if (!parsed.isJsonObject()) {
            throw new IllegalArgumentException("schema root must be an object");
        }
        JsonObject root = parsed.getAsJsonObject();

        List<String> rules = new ArrayList<>();
        rules.add("root ::= object");
        rules.add(objectRule("object", root, rules));

        rules.add("string ::= \"\\\"\" char* \"\\\"\"");
        rules.add("char ::= [^\"\\\\] | \"\\\\\" ([\"\\\\/bfnrt] | \"u\" hex hex hex hex)");
        rules.add("hex ::= [0-9a-fA-F]");
        rules.add("integer ::= \"-\"? ([0-9] | [1-9] [0-9]*)");
        rules.add("number ::= integer (\".\" [0-9]+)? ([eE] [-+]? [0-9]+)?");
        rules.add("boolean ::= \"true\" | \"false\"");
        rules.add("ws ::= [ \\t\\n]*");
        rules.add("anyvalue ::= string | number | boolean | \"null\" | anyobject | anyarray");
        rules.add("anyobject ::= \"{\" ws (string ws \":\" ws anyvalue ws (\",\" ws string ws \":\" ws anyvalue ws)*)? \"}\"");
        rules.add("anyarray ::= \"[\" ws (anyvalue ws (\",\" ws anyvalue ws)*)? \"]\"");
        rules.add("stringarray ::= \"[\" ws (string ws (\",\" ws string ws)*)? \"]\"");

        return String.join("\n", dedupe(rules)) + "\n";
    }

    private static String objectRule(String ruleName, JsonObject schemaObject, List<String> rules) {
        JsonObject properties = schemaObject.getAsJsonObject("properties");
        if (properties == null || properties.isEmpty()) {
            return ruleName + " ::= anyobject";
        }

        List<String> requiredNames = new ArrayList<>();
        JsonArray required = schemaObject.getAsJsonArray("required");
        if (required != null) {
            for (JsonElement element : required) {
                requiredNames.add(element.getAsString());
            }
        }

        StringBuilder body = new StringBuilder(ruleName + " ::= \"{\" ws ");
        boolean firstEmitted = false;
        int index = 0;

        for (Map.Entry<String, JsonElement> entry : properties.entrySet()) {
            String propertyName = entry.getKey();
            JsonObject propertySchema = entry.getValue().getAsJsonObject();
            String valueRule = valueRuleFor(ruleName, propertyName, propertySchema, rules, index++);

            String pair = "\"\\\"" + escapeLiteral(propertyName) + "\\\"\" ws \":\" ws " + valueRule + " ws";

            if (!firstEmitted) {
                body.append(pair);
                firstEmitted = true;
            } else {
                body.append(" \",\" ws ").append(pair);
            }

            if (!requiredNames.contains(propertyName)) {
                body.append('?');
            }
        }

        body.append(" \"}\"");
        return body.toString();
    }

    private static String valueRuleFor(String parentRule, String propertyName, JsonObject propertySchema,
                                       List<String> rules, int index) {
        JsonArray enumValues = propertySchema.getAsJsonArray("enum");
        if (enumValues != null && !enumValues.isEmpty()) {
            String helperName = parentRule + "-" + sanitizeRuleName(propertyName) + index;
            StringBuilder alternation = new StringBuilder(helperName + " ::= ");
            for (int i = 0; i < enumValues.size(); i++) {
                if (i > 0) {
                    alternation.append(" | ");
                }
                alternation.append("\"\\\"")
                        .append(escapeLiteral(enumValues.get(i).getAsString()))
                        .append("\\\"\"");
            }
            rules.add(alternation.toString());
            return helperName;
        }

        String type = propertySchema.has("type")
                ? propertySchema.get("type").getAsString()
                : "string";

        return switch (type) {
            case "string" -> "string";
            case "integer" -> "integer";
            case "number" -> "number";
            case "boolean" -> "boolean";
            case "array" -> {
                JsonObject items = propertySchema.getAsJsonObject("items");
                String itemType = items != null && items.has("type")
                        ? items.get("type").getAsString() : "string";
                if (!"string".equals(itemType)) {
                    throw new IllegalArgumentException(
                            "GBNF conversion supports only string arrays, got array of " + itemType
                                    + " for property '" + propertyName + "'");
                }
                yield "stringarray";
            }
            case "object" -> {
                if (propertySchema.has("properties")) {
                    String nestedName = parentRule + "-" + sanitizeRuleName(propertyName) + index;
                    rules.add(objectRule(nestedName, propertySchema, rules));
                    yield nestedName;
                }
                yield "anyobject";
            }
            default -> throw new IllegalArgumentException(
                    "GBNF conversion does not support type '" + type + "' for property '"
                            + propertyName + "'");
        };
    }

    private static String sanitizeRuleName(String raw) {
        StringBuilder out = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            out.append(Character.isLetterOrDigit(c) ? Character.toLowerCase(c) : '-');
        }
        return out.toString();
    }

    private static String escapeLiteral(String raw) {
        return raw.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static List<String> dedupe(List<String> rules) {
        List<String> out = new ArrayList<>(rules.size());
        java.util.Set<String> seenNames = new java.util.HashSet<>();
        for (String rule : rules) {
            int separator = rule.indexOf("::=");
            String name = separator < 0 ? rule : rule.substring(0, separator).strip();
            if (seenNames.add(name)) {
                out.add(rule);
            }
        }
        return out;
    }
}
