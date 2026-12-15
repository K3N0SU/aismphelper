package io.github.k3n0su.aismp.behavior;

import io.github.k3n0su.aismp.Lifecycle;
import io.github.k3n0su.aismp.behavior.baseline.BaselineStore;
import io.github.k3n0su.aismp.behavior.baseline.PlayerBaseline;
import io.github.k3n0su.aismp.behavior.baseline.SessionComparator;
import io.github.k3n0su.aismp.behavior.baseline.SessionHistoryStore;
import io.github.k3n0su.aismp.behavior.baseline.SessionRecord;
import io.github.k3n0su.aismp.behavior.score.AnomalyProfile;
import io.github.k3n0su.aismp.behavior.score.MetricDeviation;
import io.github.k3n0su.aismp.evidence.AnomalyTimeline;
import io.github.k3n0su.aismp.behavior.score.AnomalyScorer;
import io.github.k3n0su.aismp.behavior.score.FeedbackWeights;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.integration.PluginIntegrationManager;
import io.github.k3n0su.aismp.metrics.MetricsManager;
import io.github.k3n0su.aismp.metrics.ServerMetrics;
import io.github.k3n0su.aismp.util.AsyncExecutor;
import io.github.k3n0su.aismp.util.Clock;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class BehaviorManager implements Lifecycle {

    private static final long SAMPLE_PERIOD_TICKS = 1;

    private static final long GRACE_MS = 1_500;

    private final JavaPlugin plugin;
    private final Supplier<AiConfig> config;
    private final MetricsManager metrics;
    private final BaselineStore store;
    private final SessionHistoryStore sessionHistory;
    private final AsyncExecutor analysis;
    private final AsyncExecutor io;
    private final Clock clock;
    private final PluginIntegrationManager integrations;
    private final Logger logger;

    private final Set<UUID> bedrockPlayers = ConcurrentHashMap.newKeySet();

    private final Map<UUID, AnomalyTimeline> timelines = new ConcurrentHashMap<>();

    private final Map<UUID, PlayerSession> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, PlayerBaseline> baselines = new ConcurrentHashMap<>();
    private final Map<UUID, AnomalyProfile> latestProfiles = new ConcurrentHashMap<>();
    private final Set<UUID> watched = ConcurrentHashMap.newKeySet();
    private final FeedbackWeights feedback = new FeedbackWeights();

    private volatile BiConsumer<UUID, AnomalyProfile> profileListener = (id, profile) -> { };

    private BukkitTask samplerTask;
    private BukkitTask analysisTask;
    private BukkitTask watchTask;
    private BukkitTask flushTask;
    private long samplesTaken;
    private long analysesRun;

    public BehaviorManager(JavaPlugin plugin, Supplier<AiConfig> config, MetricsManager metrics,
                           AsyncExecutor analysis, AsyncExecutor io, Clock clock,
                           PluginIntegrationManager integrations) {
        this.plugin = plugin;
        this.config = config;
        this.metrics = metrics;
        this.analysis = analysis;
        this.io = io;
        this.clock = clock;
        this.integrations = integrations;
        this.logger = plugin.getLogger();
        this.store = new BaselineStore(plugin.getDataFolder().toPath());
        this.sessionHistory = new SessionHistoryStore(plugin.getDataFolder().toPath());
    }

    @Override
    public String name() {
        return "BehaviorManager";
    }

    @Override
    public void start() {
        if (!config.get().behavior().enabled()) {
            logger.info("Behavioural analysis is disabled in configuration.");
            return;
        }

        samplerTask = Bukkit.getScheduler().runTaskTimer(
                plugin, this::sampleAllPlayers, SAMPLE_PERIOD_TICKS, SAMPLE_PERIOD_TICKS);

        long analysisTicks = Math.max(20L, config.get().behavior().analysisInterval().toMillis() / 50L);
        analysisTask = Bukkit.getScheduler().runTaskTimer(
                plugin, this::runScheduledAnalysis, analysisTicks, analysisTicks);

        long watchTicks = Math.max(20L, config.get().behavior().watchInterval().toMillis() / 50L);
        watchTask = Bukkit.getScheduler().runTaskTimer(
                plugin, this::runWatchAnalysis, watchTicks, watchTicks);

        long flushTicks = Math.max(100L,
                config.get().behavior().baselineFlushInterval().toMillis() / 50L);
        flushTask = Bukkit.getScheduler().runTaskTimer(
                plugin, this::flushDirtyBaselines, flushTicks, flushTicks);

        for (Player player : Bukkit.getOnlinePlayers()) {
            beginSession(player);
        }
        logger.info("Behavioural analysis started: sampling at 20Hz, analysing every "
                + config.get().behavior().analysisInterval().toSeconds() + "s.");
    }

    @Override
    public void stop() {
        cancel(samplerTask);
        cancel(analysisTask);
        cancel(watchTask);
        cancel(flushTask);

        for (UUID playerId : new ArrayList<>(sessions.keySet())) {
            endSession(playerId);
        }
        int saved = 0;
        for (PlayerBaseline baseline : baselines.values()) {
            if (baseline.isDirty()) {
                try {
                    store.save(baseline);
                    saved++;
                } catch (IOException e) {
                    logger.log(Level.WARNING, "Could not save baseline for "
                            + baseline.lastKnownName(), e);
                }
            }
        }
        if (saved > 0) {
            logger.info("Saved " + saved + " behavioural baseline(s).");
        }
        sessions.clear();
        baselines.clear();
    }

    private static void cancel(BukkitTask task) {
        if (task != null) {
            task.cancel();
        }
    }

    public void beginSession(Player player) {
        if (!config.get().behavior().enabled() || isExempt(player)) {
            return;
        }
        UUID playerId = player.getUniqueId();
        String name = player.getName();
        long now = clock.monotonicMillis();

        if (integrations != null && integrations.isBedrockPlayer(playerId)) {
            bedrockPlayers.add(playerId);
        }

        PlayerBaseline placeholder = baselines.computeIfAbsent(playerId,
                key -> new PlayerBaseline(key, name, clock.epochMillis()));
        placeholder.updateName(name);

        PlayerSession session = new PlayerSession(playerId, name, now, placeholder, analysis);
        sessions.put(playerId, session);
        session.openGraceWindow(now, GRACE_MS);

        io.execute(() -> {
            try {
                PlayerBaseline loaded = store.load(playerId);
                if (loaded != null) {
                    loaded.updateName(name);
                    baselines.put(playerId, loaded);
                    PlayerSession current = sessions.get(playerId);
                    if (current != null) {
                        PlayerSession replacement = new PlayerSession(
                                playerId, name, now, loaded, analysis);
                        replacement.openGraceWindow(clock.monotonicMillis(), GRACE_MS);
                        sessions.put(playerId, replacement);
                    }
                }
            } catch (IOException e) {
                logger.log(Level.WARNING, "Could not load baseline for " + name
                        + "; starting a fresh one this session", e);
            }
        });
    }

    public void endSession(UUID playerId) {
        PlayerSession session = sessions.remove(playerId);
        if (session == null) {
            return;
        }
        long now = clock.monotonicMillis();
        PlayerBaseline baseline = session.baseline();

        session.submit(() -> {
            long durationMs = session.durationMs(now);
            baseline.recordSession(durationMs, clock.epochMillis());
            if (baseline.releaseIfMature(config.get().behavior().minSessionMinutes())) {
                logger.fine("Baseline for " + baseline.lastKnownName()
                        + " is now established after " + baseline.sessionCount() + " sessions.");
            }
            saveLater(baseline);
            recordSessionHistory(playerId, session, durationMs);
        });
        watched.remove(playerId);
        bedrockPlayers.remove(playerId);
        timelines.remove(playerId);
    }

    private void recordSessionHistory(UUID playerId, PlayerSession session, long durationMs) {
        if (durationMs < SessionRecord.MINIMUM_USEFUL_MS) {
            return;
        }
        AnomalyTimeline timeline = timelines.get(playerId);
        Map<MetricId, Double> means = session.baseline()
                .recentMeans(config.get().behavior().minSamplesPerMetric());
        if (means.isEmpty()) {
            return;
        }

        double peak = 0;
        boolean flagged = false;
        int laggy = 0;
        int total = 0;
        if (timeline != null) {
            for (AnomalyTimeline.Point point : timeline.points()) {
                peak = Math.max(peak, point.confidence());
                total++;
                if (point.serverLagging()) {
                    laggy++;
                }
            }
            flagged = peak >= config.get().alerts().minConfidence();
        }

        SessionRecord record = new SessionRecord(
                clock.epochMillis() - durationMs, clock.epochMillis(), durationMs,
                means, peak, flagged, total == 0 ? 0.0 : (double) laggy / total);

        io.execute(() -> {
            try {
                sessionHistory.append(playerId, record);
            } catch (IOException e) {
                logger.log(Level.WARNING, "Could not store the session summary for "
                        + session.name(), e);
            }
        });
    }

    public void openGrace(UUID playerId) {
        PlayerSession session = sessions.get(playerId);
        if (session != null) {
            session.openGraceWindow(clock.monotonicMillis(), GRACE_MS);
        }
    }

    public Optional<PlayerSession> session(UUID playerId) {
        return Optional.ofNullable(sessions.get(playerId));
    }

    private void sampleAllPlayers() {
        if (sessions.isEmpty()) {
            return;
        }
        long now = clock.monotonicMillis();

        for (Player player : Bukkit.getOnlinePlayers()) {
            PlayerSession session = sessions.get(player.getUniqueId());
            if (session == null) {
                continue;
            }
            if (isExempt(player)) {
                continue;
            }

            double x = player.getX();
            double y = player.getY();
            double z = player.getZ();
            float yaw = player.getYaw();
            float pitch = player.getPitch();

            session.submit(() -> session.onTransform(x, y, z, yaw, pitch, now));
            samplesTaken++;
        }
    }

    private boolean isExempt(Player player) {
        if (player.hasPermission("aismp.bypass")) {
            return true;
        }
        if (integrations != null && integrations.isNpc(player)) {
            return true;
        }
        Set<String> exemptModes = config.get().behavior().exemptGameModes();
        GameMode mode = player.getGameMode();
        return exemptModes.contains(mode.name());
    }

    private void runScheduledAnalysis() {
        boolean lagging = isServerLagging();
        long now = clock.monotonicMillis();

        for (PlayerSession session : sessions.values()) {
            session.submit(() -> analyseSession(session, now, lagging));
        }
    }

    private void runWatchAnalysis() {
        if (watched.isEmpty()) {
            return;
        }
        boolean lagging = isServerLagging();
        long now = clock.monotonicMillis();

        for (UUID playerId : watched) {
            PlayerSession session = sessions.get(playerId);
            if (session != null) {
                session.submit(() -> analyseSession(session, now, lagging));
            }
        }
    }

    private void analyseSession(PlayerSession session, long now, boolean lagging) {
        AiConfig cfg = config.get();
        Map<MetricId, Double> extracted = MetricExtractor.extract(session, now);

        PlayerBaseline baseline = session.baseline();
        for (Map.Entry<MetricId, Double> entry : extracted.entrySet()) {
            baseline.observe(entry.getKey(), entry.getValue());
        }

        AnomalyProfile profile = AnomalyScorer.score(baseline,
                cfg.behavior().minSamplesPerMetric(), lagging, feedback, clock.epochMillis());
        profile = withBedrockCaveat(session.playerId(), profile);
        latestProfiles.put(session.playerId(), profile);
        analysesRun++;

        recordTimelinePoint(session.playerId(), profile, lagging);

        try {
            profileListener.accept(session.playerId(), profile);
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "Profile listener failed for " + profile.playerName(), e);
        }
    }

    private void recordTimelinePoint(UUID playerId, AnomalyProfile profile, boolean lagging) {
        List<MetricId> deviating = new ArrayList<>();
        for (MetricDeviation deviation : profile.deviations()) {
            if (deviation.isNotable()) {
                deviating.add(deviation.metric());
            }
        }
        timelines.computeIfAbsent(playerId, key -> new AnomalyTimeline())
                .record(new AnomalyTimeline.Point(clock.epochMillis(), profile.confidence(),
                        deviating, lagging, profile.provisional()));
    }

    public List<AnomalyTimeline.Point> timeline(UUID playerId) {
        AnomalyTimeline timeline = timelines.get(playerId);
        return timeline == null ? List.of() : timeline.snapshot();
    }

    public List<SessionRecord> sessionHistory(UUID playerId) {
        return sessionHistory.load(playerId);
    }

    public SessionComparator.Comparison compareSessions(UUID playerId) {
        return SessionComparator.compareLatest(sessionHistory.load(playerId));
    }

    public SessionHistoryStore sessionStore() {
        return sessionHistory;
    }

    private AnomalyProfile withBedrockCaveat(UUID playerId, AnomalyProfile profile) {
        if (!bedrockPlayers.contains(playerId) || profile.reasons().isEmpty()) {
            return profile;
        }
        List<String> caveats = new ArrayList<>(profile.caveats());
        caveats.add("This player is on Bedrock Edition. Touch and controller input produce click and aim "
                + "timings unlike any mouse, so figures derived from those are weak evidence here even "
                + "against their own history.");

        return new AnomalyProfile(profile.playerName(), profile.confidence(), profile.domainScores(),
                profile.reasons(), caveats, profile.deviations(), profile.baselineNote(),
                profile.provisional(), profile.sampledAtEpochMs());
    }

    public void setProfileListener(BiConsumer<UUID, AnomalyProfile> listener) {
        this.profileListener = listener == null ? (id, profile) -> { } : listener;
    }

    private boolean isServerLagging() {
        ServerMetrics snapshot = metrics.current();
        return snapshot.tpsHealth() == ServerMetrics.Health.DEGRADED
                || snapshot.tpsHealth() == ServerMetrics.Health.POOR;
    }

    public void analyseNow(UUID playerId) {
        PlayerSession session = sessions.get(playerId);
        if (session == null) {
            return;
        }
        boolean lagging = isServerLagging();
        long now = clock.monotonicMillis();
        session.submit(() -> analyseSession(session, now, lagging));
    }

    public int analyseAllNow() {
        boolean lagging = isServerLagging();
        long now = clock.monotonicMillis();
        for (PlayerSession session : sessions.values()) {
            session.submit(() -> analyseSession(session, now, lagging));
        }
        return sessions.size();
    }

    public Optional<AnomalyProfile> profile(UUID playerId) {
        return Optional.ofNullable(latestProfiles.get(playerId));
    }

    public Optional<AnomalyProfile> profileByName(String name) {
        Player player = Bukkit.getPlayerExact(name);
        return player == null ? Optional.empty() : profile(player.getUniqueId());
    }

    public List<AnomalyProfile> allProfiles() {
        List<AnomalyProfile> out = new ArrayList<>(latestProfiles.values());
        out.sort(java.util.Comparator.comparingDouble(AnomalyProfile::confidence).reversed());
        return out;
    }

    public Optional<PlayerBaseline> baseline(UUID playerId) {
        return Optional.ofNullable(baselines.get(playerId));
    }

    public void watch(UUID playerId, boolean watching) {
        if (watching) {
            watched.add(playerId);
        } else {
            watched.remove(playerId);
        }
    }

    public boolean isWatched(UUID playerId) {
        return watched.contains(playerId);
    }

    public Set<UUID> watchedPlayers() {
        return Set.copyOf(watched);
    }

    public FeedbackWeights feedback() {
        return feedback;
    }

    public BaselineStore store() {
        return store;
    }

    public long samplesTaken() {
        return samplesTaken;
    }

    public long analysesRun() {
        return analysesRun;
    }

    public int trackedPlayers() {
        return sessions.size();
    }

    private void flushDirtyBaselines() {
        List<PlayerBaseline> dirty = new ArrayList<>();
        for (PlayerBaseline baseline : baselines.values()) {
            if (baseline.isDirty()) {
                dirty.add(baseline);
            }
        }
        if (dirty.isEmpty()) {
            return;
        }
        io.execute(() -> {
            for (PlayerBaseline baseline : dirty) {
                try {
                    store.save(baseline);
                } catch (IOException e) {
                    logger.log(Level.WARNING, "Could not flush baseline for "
                            + baseline.lastKnownName(), e);
                }
            }
        });
    }

    private void saveLater(PlayerBaseline baseline) {
        io.execute(() -> {
            try {
                store.save(baseline);
            } catch (IOException e) {
                logger.log(Level.WARNING, "Could not save baseline for "
                        + baseline.lastKnownName(), e);
            }
        });
    }

    public boolean forget(UUID playerId) {
        baselines.remove(playerId);
        latestProfiles.remove(playerId);
        timelines.remove(playerId);
        PlayerSession session = sessions.get(playerId);
        if (session != null) {
            session.baseline().discardMetrics();
        }
        sessionHistory.delete(playerId);
        try {
            return store.delete(playerId);
        } catch (IOException e) {
            logger.log(Level.WARNING, "Could not delete baseline for " + playerId, e);
            return false;
        }
    }

    public String summary() {
        Map<String, Integer> counts = new HashMap<>();
        counts.put("tracked", sessions.size());
        return sessions.size() + " player(s) tracked, " + latestProfiles.size()
                + " profile(s) computed, " + samplesTaken + " samples, "
                + analysesRun + " analysis pass(es)"
                + (watched.isEmpty() ? "" : ", " + watched.size() + " watched");
    }
}
