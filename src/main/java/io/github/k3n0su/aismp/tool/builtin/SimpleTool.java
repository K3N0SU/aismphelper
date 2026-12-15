package io.github.k3n0su.aismp.tool.builtin;

import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.tool.ActionResult;
import io.github.k3n0su.aismp.tool.RiskLevel;
import io.github.k3n0su.aismp.tool.Tool;
import io.github.k3n0su.aismp.tool.ToolContext;
import io.github.k3n0su.aismp.tool.ToolException;

import java.util.List;

public final class SimpleTool implements Tool {

    public interface Body {
        ActionResult run(ToolContext context) throws ToolException;
    }

    private final String name;
    private final String description;
    private final RiskLevel risk;
    private final PermissionTier tier;
    private final boolean mainThread;
    private final JsonSchema schema;
    private final List<String> keywords;
    private final List<String> examples;
    private final Body body;

    private SimpleTool(Builder builder) {
        this.name = builder.name;
        this.description = builder.description;
        this.risk = builder.risk;
        this.tier = builder.tier;
        this.mainThread = builder.mainThread;
        this.schema = builder.schema;
        this.keywords = List.copyOf(builder.keywords);
        this.examples = List.copyOf(builder.examples);
        this.body = builder.body;
    }

    public static Builder named(String name, RiskLevel risk) {
        return new Builder(name, risk);
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String description() {
        return description;
    }

    @Override
    public RiskLevel risk() {
        return risk;
    }

    @Override
    public PermissionTier requiredTier() {
        return tier == null ? risk.minimumTier() : tier;
    }

    @Override
    public boolean requiresMainThread() {
        return mainThread;
    }

    @Override
    public JsonSchema parameterSchema() {
        return schema;
    }

    @Override
    public List<String> keywords() {
        return keywords;
    }

    @Override
    public List<String> examples() {
        return examples;
    }

    @Override
    public ActionResult execute(ToolContext context) throws ToolException {
        return body.run(context);
    }

    public static final class Builder {
        private final String name;
        private final RiskLevel risk;
        private String description;
        private PermissionTier tier;
        private boolean mainThread = true;
        private JsonSchema schema;
        private List<String> keywords = List.of();
        private List<String> examples = List.of();
        private Body body;

        private Builder(String name, RiskLevel risk) {
            this.name = name;
            this.risk = risk;
        }

        public Builder describe(String description) {
            this.description = description;
            return this;
        }

        public Builder tier(PermissionTier tier) {
            this.tier = tier;
            return this;
        }

        public Builder offMainThread() {
            this.mainThread = false;
            return this;
        }

        public Builder schema(JsonSchema schema) {
            this.schema = schema;
            return this;
        }

        public Builder keywords(String... keywords) {
            this.keywords = List.of(keywords);
            return this;
        }

        public Builder examples(String... examples) {
            this.examples = List.of(examples);
            return this;
        }

        public Builder body(Body body) {
            this.body = body;
            return this;
        }

        public SimpleTool build() {
            if (description == null || description.isBlank()) {
                throw new IllegalStateException("tool '" + name + "' needs a description");
            }
            if (body == null) {
                throw new IllegalStateException("tool '" + name + "' needs a body");
            }
            return new SimpleTool(this);
        }
    }
}
