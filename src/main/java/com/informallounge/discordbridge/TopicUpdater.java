package com.informallounge.discordbridge;

import com.hypixel.hytale.logger.HytaleLogger;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;

/**
 * Keeps this server's player count at the end of the channel's description, like "…, Hytale: 2", and leaves the
 * rest of the description alone. Another server can write its own part in front (DiscordSRV's channel topic
 * updater, for example); whenever the description changes, this server's part is put back on the end.
 *
 * <p>Discord allows two description changes per channel every 10 minutes, counted per bot. Changes seen in the
 * channel are counted too, so a bot shared with another server stays under the limit; when it's reached, the update
 * waits.
 */
final class TopicUpdater {

    private static final long WINDOW_MS = TimeUnit.MINUTES.toMillis(10);
    private static final int EDITS_PER_WINDOW = 2;
    private static final long CHECK_EVERY_MS = TimeUnit.MINUTES.toMillis(1);
    private static final long COUNT_SETTLE_MS = TimeUnit.SECONDS.toMillis(3);
    private static final int MAX_TOPIC_LENGTH = 1024;
    private static final Pattern TOKEN = Pattern.compile("\\{(?:online|max)}");

    private final String format;
    private final String offlineFormat;
    private final String joiner;
    private final HytaleLogger logger;
    private final Supplier<TextChannel> channel;
    private final IntSupplier online;
    private final IntSupplier max;
    private final Pattern ownPart;
    private final ScheduledExecutorService executor;

    // Only touched on the executor's thread.
    private final Deque<Long> edits = new ArrayDeque<>();
    private boolean inFlight;
    private String lastSent;
    private long retryAt;
    private boolean warned;

    private volatile boolean started;
    private volatile boolean stopped;

    TopicUpdater(BridgeConfig config, HytaleLogger logger, Supplier<TextChannel> channel, IntSupplier online, IntSupplier max) {
        BridgeConfig.ChannelTopic topic = config.channelTopic;
        this.format = topic.format.replace("{server}", config.serverName);
        this.offlineFormat = topic.offlineFormat.replace("{server}", config.serverName);
        this.joiner = topic.joiner;
        this.logger = logger;
        this.channel = channel;
        this.online = online;
        this.max = max;
        this.ownPart = Pattern.compile("(?:" + Pattern.quote(this.joiner) + ")?(?:" + template(this.format) + "|" + template(this.offlineFormat) + ")");
        this.executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "HytaleDiscordBridge channel topic");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** Starts the regular check once Discord is connected. Later calls do nothing. */
    void start() {
        if (this.started || this.stopped) {
            return;
        }
        this.started = true;
        this.executor.scheduleWithFixedDelay(this::update, 2_000, CHECK_EVERY_MS, TimeUnit.MILLISECONDS);
    }

    /** A player joined or left. Waits a moment so the server's player list has caught up. */
    void countChanged() {
        this.run(() -> this.executor.schedule(this::update, COUNT_SETTLE_MS, TimeUnit.MILLISECONDS));
    }

    /** The description was changed, by this bot or anyone else. */
    void topicChanged(String newTopic) {
        this.run(() -> this.executor.execute(() -> {
            if (!Objects.equals(newTopic, this.lastSent)) {
                // Someone else's change. It counts toward the limit if it was this bot from another server.
                this.edits.addLast(System.currentTimeMillis());
            }
            this.update();
        }));
    }

    /** Marks this server offline in the description, if the limit allows it, and stops. */
    void shutdown() {
        this.stopped = true;
        try {
            CompletableFuture<?> sent = this.executor.submit(() -> {
                TextChannel target = this.channel.get();
                if (target == null || !this.started) {
                    return null;
                }
                String current = Objects.requireNonNullElse(target.getTopic(), "");
                String desired = this.desired(current, this.offlineFormat);
                this.prune(System.currentTimeMillis());
                if (desired.equals(current) || this.edits.size() >= EDITS_PER_WINDOW) {
                    return null;
                }
                return target.getManager().setTopic(desired).submit();
            }).get(2, TimeUnit.SECONDS);
            if (sent != null) {
                sent.get(3, TimeUnit.SECONDS);
            }
        } catch (Exception ignored) {
            // Shutting down; the next start puts the count back.
        }
        this.executor.shutdownNow();
    }

    private void run(Runnable task) {
        if (this.started && !this.stopped) {
            try {
                task.run();
            } catch (RuntimeException ignored) {
                // The executor was shut down in the meantime.
            }
        }
    }

    private void update() {
        if (this.stopped || this.inFlight) {
            return;
        }
        TextChannel target = this.channel.get();
        if (target == null) {
            return;
        }
        String current = Objects.requireNonNullElse(target.getTopic(), "");
        String desired = this.desired(current, this.part());
        if (desired.equals(current)) {
            return;
        }
        long now = System.currentTimeMillis();
        this.prune(now);
        if (this.edits.size() >= EDITS_PER_WINDOW) {
            long at = this.edits.peekFirst() + WINDOW_MS + 2_000;
            if (this.retryAt <= now || at < this.retryAt) {
                this.retryAt = at;
                this.executor.schedule(this::update, at - now, TimeUnit.MILLISECONDS);
            }
            return;
        }
        this.inFlight = true;
        this.lastSent = desired;
        this.edits.addLast(now);
        try {
            target.getManager().setTopic(desired).queue(
                    done -> this.executor.execute(() -> this.inFlight = false),
                    error -> this.executor.execute(() -> {
                        this.inFlight = false;
                        this.warnOnce("Couldn't update the description of #" + target.getName() + ": " + error.getMessage());
                    }));
        } catch (RuntimeException e) {
            // Thrown straight away when the bot lacks Manage Channels.
            this.inFlight = false;
            this.edits.pollLast();
            this.warnOnce("Couldn't update the description of #" + target.getName() + ": " + e.getMessage());
        }
    }

    private String part() {
        return this.format.replace("{online}", Integer.toString(this.online.getAsInt()))
                .replace("{max}", Integer.toString(this.max.getAsInt()));
    }

    /** The description with this server's old part taken out and the new one put on the end. */
    String desired(String current, String part) {
        String base = this.ownPart.matcher(current).replaceAll("").strip();
        if (base.isEmpty()) {
            return part.length() > MAX_TOPIC_LENGTH ? part.substring(0, MAX_TOPIC_LENGTH) : part;
        }
        int room = MAX_TOPIC_LENGTH - this.joiner.length() - part.length();
        if (room <= 0) {
            return part.length() > MAX_TOPIC_LENGTH ? part.substring(0, MAX_TOPIC_LENGTH) : part;
        }
        if (base.length() > room) {
            base = base.substring(0, room).strip();
        }
        return base + this.joiner + part;
    }

    private void prune(long now) {
        while (!this.edits.isEmpty() && now - this.edits.peekFirst() >= WINDOW_MS) {
            this.edits.pollFirst();
        }
    }

    private void warnOnce(String message) {
        if (!this.warned) {
            this.warned = true;
            this.logger.at(Level.WARNING).log("%s (the bot needs Manage Channels in the channel)", message);
        }
    }

    /** A regex for text made from the format: the text as is, with any number where {online} and {max} go. */
    private static String template(String text) {
        StringBuilder regex = new StringBuilder();
        Matcher token = TOKEN.matcher(text);
        int last = 0;
        while (token.find()) {
            regex.append(Pattern.quote(text.substring(last, token.start()))).append("\\d+");
            last = token.end();
        }
        return regex.append(Pattern.quote(text.substring(last))).toString();
    }
}
