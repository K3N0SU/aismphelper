package io.github.k3n0su.aismp.ai;

public enum StructuredOutputDialect {

    OLLAMA_FORMAT_SCHEMA("ollama format:<schema>"),

    OLLAMA_FORMAT_JSON("ollama format:json"),

    OPENAI_JSON_SCHEMA("response_format:json_schema"),

    OPENAI_JSON_OBJECT_WITH_SCHEMA("response_format:json_object+schema"),

    OPENAI_JSON_OBJECT("response_format:json_object"),

    LLAMACPP_GRAMMAR("grammar (GBNF)"),

    GEMINI_RESPONSE_SCHEMA("gemini responseSchema"),

    GEMINI_JSON_MIME("gemini responseMimeType:json"),

    NONE("none (prompt-only, repaired)");

    private final String description;

    StructuredOutputDialect(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }

    public boolean enforcesSchema() {
        return this == OLLAMA_FORMAT_SCHEMA
                || this == OPENAI_JSON_SCHEMA
                || this == OPENAI_JSON_OBJECT_WITH_SCHEMA
                || this == LLAMACPP_GRAMMAR
                || this == GEMINI_RESPONSE_SCHEMA;
    }

    public boolean guaranteesValidJson() {
        return this != NONE;
    }

    public static StructuredOutputDialect[] ollamaLadder() {
        return new StructuredOutputDialect[]{
                OLLAMA_FORMAT_SCHEMA,
                OLLAMA_FORMAT_JSON,
                NONE
        };
    }

    public static StructuredOutputDialect[] openAiLadder() {
        return new StructuredOutputDialect[]{
                OPENAI_JSON_SCHEMA,
                OPENAI_JSON_OBJECT_WITH_SCHEMA,
                LLAMACPP_GRAMMAR,
                OPENAI_JSON_OBJECT,
                NONE
        };
    }

    public static StructuredOutputDialect[] geminiLadder() {
        return new StructuredOutputDialect[]{
                GEMINI_RESPONSE_SCHEMA,
                GEMINI_JSON_MIME,
                NONE
        };
    }
}
