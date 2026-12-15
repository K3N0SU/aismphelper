# AiSMPHelper

A Paper plugin that lets server staff administer a Minecraft server in plain English. You type
`/ai make it daytime` or `/ai why is the server lagging?`, a language model picks from a fixed set of
tools, and the plugin runs them after checking your permission tier and the limits you set in config.

It also keeps per-player behaviour baselines (click timing, aim, movement, mining and so on) and raises
alerts for staff when a player drifts far from their own history. It never punishes anyone on its own;
there is no tool that would let the model do that from an alert.

The model can run on your own machine (Ollama, LM Studio, llama.cpp, vLLM or anything with an
OpenAI-compatible API) or on Google's Gemini API with a free key.

![Request flow](docs/request-flow.png)

## Features

- `/ai <request>` with a reasoning loop of up to 8 tool calls per request (configurable).
- 58 built-in tools across reading server state, players, worlds, moderation, plugins, memory,
  diagnostics and alerts. `/ai tools` lists the ones your tier can use.
- Three permission tiers (mod, admin, owner). The model is only shown tools your tier allows, and the
  tier is checked again right before a tool runs.
- Hard constraints in config that the model cannot override: forbidden tools, forbidden command
  patterns, protected players and worlds, a cap on how many players one action can touch, and tools
  that always need confirmation.
- Destructive actions (deleting a world, shutting down) return a single-use code that a human has to
  type with `/ai confirm <code>`. Codes expire and are tied to the person who made the request.
- Raw console command dispatch is off by default.
- Player chat and names are sanitized and fenced off as untrusted text before they reach the prompt.
- Model output is constrained to a JSON schema where the backend supports it. For OpenAI-compatible
  servers the plugin probes which structured-output format actually works. Broken JSON goes through a
  repair step.
- Inference runs off the main thread; Bukkit calls are queued back to the server thread with a
  per-tick time budget.
- Long-term memory saved to `memory.json`, recalled by keyword, or by embeddings if you configure an
  embedding model.
- Behaviour profiling with 20 metrics in 8 domains, per-player baselines on disk, session-to-session
  comparison, and lag-aware suppression of timing metrics.
- Staff alerts with confirm/dismiss. Verdicts adjust per-metric weights (bounded to 0.4-1.6).
- Optional adapters for LuckPerms, Vault, EssentialsX, WorldEdit, WorldGuard, CoreProtect,
  PlaceholderAPI, Citizens, DiscordSRV, Dynmap, BlueMap, Geyser, Floodgate and spark. They are loaded
  by reflection, so none of them is required.
- Audit log of every request, with IP addresses masked by default.

## Requirements

- Paper 1.21.11 (Folia is not supported; the plugin declares `folia-supported: false`)
- Java 21
- One of:
  - Ollama with a model pulled, for example `ollama pull qwen2.5:14b-instruct`
  - An OpenAI-compatible server (LM Studio, llama.cpp server, vLLM)
  - A Gemini API key from https://aistudio.google.com/apikey

PacketEvents is used for more precise click and rotation timing if it is installed. It is optional.

## Install

1. Download `AiSMPHelper-<version>.jar` or build it (see below) and put it in `plugins/`.
2. Start the server once so `plugins/AiSMPHelper/config.yml` is created.
3. Set `ai.backend`, `ai.base-url` and `ai.model` to match your model server, then run `/ai reload`.
4. Give staff a tier. Everything is denied by default:

   ```
   lp group admin permission set aismp.admin true
   lp group mod permission set aismp.mod true
   ```

   Ops get `aismp.owner` by default. The console and RCON are always treated as owner.
5. Run `/ai status` to check the backend is reachable.

### Using Gemini

```yaml
ai:
  backend: gemini
  model: gemini-2.0-flash
```

Put the key in `ai.api-key`, or leave that blank and set the `AISMP_API_KEY` environment variable
before starting the server. The plugin refuses to load a Gemini config without a key. With Gemini,
prompts (which can include player names and chat) leave your server; with a local backend they do not.

### Model on another machine

On shared hosting there is no model on `localhost`. Point `ai.base-url` at a machine you control. Ollama
listens on 127.0.0.1 unless started with `OLLAMA_HOST=0.0.0.0`, and it has no authentication, so put it
behind a reverse proxy with a token (set `ai.api-key` to that token) or a VPN.

## Commands

All commands are under `/ai` (aliases `/aismp`, `/aihelper`).

| Command | Permission | Description |
|---|---|---|
| `/ai <request>` | `aismp.use` | Ask the AI to do or answer something |
| `/ai status` | `aismp.status` | Server metrics, backend state, subsystem health |
| `/ai tools [prompt <request>]` | `aismp.tools` | Tools available to you, or the catalogue the model would see for a request |
| `/ai context` | `aismp.context` | The server-state block given to the model, with token counts |
| `/ai inspect <player> [detail\|sessions]` | `aismp.inspect` | A player's behaviour profile, metric table, or session history |
| `/ai explain <player> [question]` | `aismp.explain` | The model describes a profile in plain language, with no tools available |
| `/ai alerts [id] [timeline]` | `aismp.alerts` | List alerts, show one, or show how confidence changed during the session |
| `/ai alerts confirm\|dismiss\|reopen <id> [reason]` | `aismp.alerts.review` | Record a verdict on an alert |
| `/ai watch <player>` | `aismp.watch` | Analyse one player more often |
| `/ai analyze [player\|all]` | `aismp.analyze` | Run an analysis pass now |
| `/ai memory [list\|about\|search\|baselines]` | `aismp.memory` | Stored memories, recall results and baselines |
| `/ai memory forget <subject\|id>` / `forget-baseline <player>` | `aismp.memory.forget` | Delete memories or a player's stored baseline |
| `/ai model [weights]` | `aismp.model` | Backend, model, structured-output dialect, learned weights |
| `/ai integrations [rescan]` | `aismp.status` | Which optional plugins were found and why any are unavailable |
| `/ai confirm <code>` | `aismp.use` | Complete a pending destructive action |
| `/ai reload` | `aismp.reload` | Reload `config.yml`; an invalid file is rejected and the old settings kept |

`/ai tools` and `/ai context` work without a model running.

## Permissions

| Node | Default | Description |
|---|---|---|
| `aismp.owner` | op | Everything, including destructive tools. Includes `aismp.admin` |
| `aismp.admin` | false | Tools that change world and player state. Includes `aismp.mod` |
| `aismp.mod` | false | Read-only tools plus all moderator subcommands below |
| `aismp.use` | false | Use `/ai` at all |
| `aismp.status`, `aismp.tools`, `aismp.context`, `aismp.model` | false | The matching subcommands |
| `aismp.inspect`, `aismp.explain`, `aismp.watch`, `aismp.analyze` | false | Behaviour subcommands |
| `aismp.alerts`, `aismp.alerts.review` | false | Read alerts, record verdicts |
| `aismp.alerts.receive` | false | Get alert messages in chat |
| `aismp.memory` | false | View memory |
| `aismp.memory.forget` | false | Delete memories and baselines (not part of any tier) |
| `aismp.reload` | op | Reload config |
| `aismp.bypass` | false | Exclude this player from behaviour profiling |

Tool risk levels map to tiers: read-only and plugin-data tools need mod, low/medium/high risk tools need
admin, destructive tools need owner.

## Configuration

`plugins/AiSMPHelper/config.yml`. Durations accept `30s`, `5m`, `1h30m` and similar.

### `ai`

| Key | Default | Description |
|---|---|---|
| `backend` | `ollama` | `ollama`, `openai-compatible` or `gemini` |
| `base-url` | `http://localhost:11434` | Endpoint root. Default for openai-compatible is `http://localhost:1234/v1`; Gemini uses Google's endpoint |
| `model` | `qwen2.5:14b-instruct` | Model name as the backend knows it. Required for local backends |
| `embedding-model` | `''` | Optional embedding model for semantic memory recall |
| `api-key` | `''` | Bearer token or Gemini key. Falls back to `AISMP_API_KEY` |
| `temperature` / `top-p` | `0.2` / `0.9` | Sampling; temperature is limited to 0.0-1.0 |
| `context-tokens` | `8192` | The model's context window |
| `max-output-tokens` | `1024` | Output limit per call |
| `request-timeout` / `connect-timeout` | `120s` / `5s` | HTTP timeouts |
| `max-retries` | `2` | Retries on transient failures |
| `streaming` | `true` | Stream responses |
| `keep-alive-seconds` | `300` | How long Ollama keeps the model loaded |

### `directives`

| Key | Description |
|---|---|
| `persona` | Name the AI uses |
| `system-prompt`, `system-prompt-mode` | Your own prompt text; mode is `append` (default), `prepend` or `replace` |
| `rules` | Instructions added to every prompt. Advisory only |
| `server-info` | Facts about your server added to every prompt |
| `hard-constraints.forbidden-tools` | Tool names the model can never use |
| `hard-constraints.forbidden-commands` | Regexes blocked for raw command dispatch |
| `hard-constraints.protected-players` / `protected-worlds` | Targets no action may change |
| `hard-constraints.max-affected-players` | Max players per action, `-1` for no limit |
| `hard-constraints.always-confirm` | Tools that always need `/ai confirm` |

`rules` is text the model may ignore. Anything you need enforced belongs in `hard-constraints`, which is
checked in code before a tool runs.

### `security`

| Key | Default | Description |
|---|---|---|
| `confirmation-timeout` | `60s` | Lifetime of a confirmation code |
| `requests-per-minute` / `burst` | `20` / `5` | Per-requester rate limit |
| `allow-raw-commands` | `false` | Enables the `console_command` tool (owner only) |
| `command-blacklist` | stop, restart, reload | Regexes that are never dispatched |
| `min-tps-for-heavy-ops` | `17.0` | Refuse expensive operations below this TPS |
| `max-concurrent-requests` | `3` | Server-wide limit on parallel AI requests |

### `reasoning`

| Key | Default | Description |
|---|---|---|
| `max-steps` | `8` | Max tool calls per request |
| `max-wall-clock` | `5m` | Max total time per request |
| `json-repair-attempts` | `2` | Retries for malformed model output |
| `deterministic-fallback` | `true` | Handle common requests ("make it day") without calling the model |
| `intent-classifier` | `true` | Short classification call before planning |
| `tool-catalogue-tokens` | `1800` | Prompt budget for tool descriptions |
| `response-cache-size` / `response-cache-ttl` | `64` / `2m` | Cache for repeated model responses |

### `context`, `memory`, `metrics`

| Key | Default | Description |
|---|---|---|
| `context.max-tokens` | `3000` | Prompt budget for server state |
| `context.cache-ttl` | `5s` | How long a state snapshot is reused |
| `context.include-log-tail` / `log-tail-lines` | `true` / `40` | Include recent console lines |
| `context.include-inventories` | `false` | Include player inventories |
| `context.max-players-listed` | `30` | Player list size in the prompt |
| `memory.enabled` | `true` | Long-term memory |
| `memory.max-records` / `recall-limit` | `5000` / `6` | Store size and memories recalled per request |
| `memory.conversation-turns` | `8` | Recent turns kept per requester |
| `memory.consolidate-after` | `30d` | Age after which old records become candidates for pruning when the store is full |
| `metrics.sample-interval` / `history-samples` | `1s` / `300` | Performance sampling window |
| `metrics.track-chunk-counts` | `true` | Include loaded chunk counts |

`context.max-tokens + reasoning.tool-catalogue-tokens + ai.max-output-tokens` must fit in
`ai.context-tokens`; the config is rejected if it does not.

### `behavior` and `alerts`

| Key | Default | Description |
|---|---|---|
| `behavior.enabled` | `true` | Behaviour profiling |
| `behavior.analysis-interval` / `watch-interval` | `30s` / `5s` | Normal and watched analysis rate |
| `behavior.min-samples-per-metric` | `40` | Samples needed before a metric counts |
| `behavior.min-session-minutes` | `20` | Playtime before a baseline is used |
| `behavior.baseline-flush-interval` / `evict-after` | `120s` / `10m` | Disk flush and offline eviction |
| `behavior.use-packetevents` | `true` | Use PacketEvents when installed |
| `behavior.worker-threads` | `2` | Analysis threads (capped at cores - 1) |
| `behavior.exempt-game-modes` | CREATIVE, SPECTATOR | Game modes that are not profiled |
| `alerts.enabled` | `true` | Raise alerts |
| `alerts.min-confidence` | `0.7` | Threshold for an alert |
| `alerts.cooldown` | `10m` | Minimum gap between alerts for one player |
| `alerts.max-open` | `50` | Open alert cap; lowest confidence is dropped first |
| `alerts.notify-staff` | `true` | Message holders of `aismp.alerts.receive` |
| `alerts.retain-for` | `30d` | Retention for alert records |

### `logging` and `integrations`

| Key | Default | Description |
|---|---|---|
| `logging.log-to-console` / `log-to-file` | `true` / `true` | Audit log destinations |
| `logging.file-name` | `audit.log` | File in the plugin folder |
| `logging.max-file-size-mb` / `keep-files` | `16` / `5` | Rotation |
| `logging.redact-ips` | `true` | Mask IP addresses |
| `logging.log-prompts` | `false` | Log full prompts (verbose) |
| `integrations.enabled` | `true` | Load optional adapters |
| `integrations.disabled` | `[]` | Adapter names to skip, e.g. `luckperms`, `coreprotect` |
| `integrations.map-url` | `''` | Public Dynmap/BlueMap URL for map links |

## Data files

Everything lives in `plugins/AiSMPHelper/`:

- `memory.json` - long-term memory, written atomically
- `baselines/` - per-player behaviour baselines
- `sessions/` - per-session metric means, used by `/ai inspect <player> sessions`
- `audit.log` - request audit trail

## Building from source

```
./gradlew build
```

The jar is written to `build/libs/AiSMPHelper-<version>.jar`. Gradle uses a Java 21 toolchain; if Gradle
cannot find one, set `JAVA_HOME` to a JDK 21.

`./gradlew runServer` starts a Paper 1.21.11 test server with the plugin loaded.

## Tests

```
./gradlew test
```

738 JUnit 5 tests. They need no Minecraft server and no model: connectors are tested against an
in-process HTTP server, and the reasoning, tool, memory, scoring and security code is tested directly.

## Known limitations

- The reasoning loop has been tested with a scripted fake backend, not judged against real model output.
  How well it works depends heavily on the model; 7B models work, 14B is noticeably better.
- The third-party adapters are written against each plugin's published API but have not been run
  against those plugins. A mismatch shows up as "capability unavailable" in `/ai integrations`, not a
  crash.
- A behaviour alert means a player is playing unusually for them. It is not proof of cheating.

## License

MIT, see [LICENSE](LICENSE).
