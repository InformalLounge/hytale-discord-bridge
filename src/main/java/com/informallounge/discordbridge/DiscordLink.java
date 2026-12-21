package com.informallounge.discordbridge;

import com.hypixel.hytale.logger.HytaleLogger;
import java.awt.Color;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.Webhook;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.events.channel.update.ChannelUpdateTopicEvent;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.events.session.ReadyEvent;
import net.dv8tion.jda.api.events.session.ShutdownEvent;
import net.dv8tion.jda.api.requests.CloseCode;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.requests.GatewayIntent;
import net.dv8tion.jda.api.utils.messages.MessageRequest;

/**
 * The Discord side: a bot that reads the channel, and a webhook it posts through.
 *
 * <p>What is shown in game, and from whom:
 * <ul>
 *   <li>People in the channel.</li>
 *   <li>Webhooks matched by {@link BridgeConfig#relayWebhookNamePrefixes} or {@link BridgeConfig#relayWebhookIds}
 *       (other game servers). Every other webhook is ignored, including this mod's own.</li>
 *   <li>Bots listed in {@link BridgeConfig#relayBotIds}. Every other bot is ignored.</li>
 * </ul>
 * Nothing from Discord is ever run as a command; it is only shown as chat.
 */
public class DiscordLink extends ListenerAdapter {

    /** Shown in game for a message from outside. */
    public interface InGameSink {
        /**
         * @param server the server a relayed game posted from, like "LegacySMP", or null for someone chatting in
         *               Discord itself
         */
        void chat(String server, String name, String message);

        void event(String text);
    }

    private static final long WEBHOOK_REFRESH_MS = TimeUnit.MINUTES.toMillis(1);

    /**
     * Another server's join or leave: one subtext line ("-# "), with an optional emoji in front.
     * Example: "-# 🟢 Steve joined LegacySMP".
     */
    private static final Pattern EVENT = Pattern.compile("-#\\s+(?:[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}]\\x{FE0F}?\\s*)?([^\\n]+)");

    private final BridgeConfig config;
    private final HytaleLogger logger;
    private final InGameSink sink;
    private final Pattern serverTag;
    private final TopicUpdater topic;

    private volatile JDA jda;
    private volatile Webhook webhook;
    private volatile Set<String> relayWebhookIds = Set.of();
    private volatile long lastWebhookRefresh;

    /**
     * @param online players on this server now, for the channel description
     * @param max    this server's player limit, for the channel description
     */
    public DiscordLink(BridgeConfig config, HytaleLogger logger, InGameSink sink, IntSupplier online, IntSupplier max) {
        this.config = config;
        this.logger = logger;
        this.sink = sink;
        this.topic = config.channelTopic.enabled ? new TopicUpdater(config, logger, this::channel, online, max) : null;
        Pattern pattern = null;
        if (!config.serverTagPattern.isBlank()) {
            try {
                pattern = Pattern.compile(config.serverTagPattern);
            } catch (PatternSyntaxException e) {
                logger.at(Level.WARNING).log("serverTagPattern isn't a valid regex, names will be shown as they are: %s", e.getMessage());
            }
        }
        this.serverTag = pattern;
    }

    /** Connects in the background. Errors are logged; the game server keeps running either way. */
    public void start() {
        // No pings from anything this bot sends, as a second guard next to setAllowedMentions on each post.
        MessageRequest.setDefaultMentions(EnumSet.noneOf(Message.MentionType.class));
        // JDA looks for its logging adapter through the thread's context class loader, which on a Hytale server can't
        // see inside this mod's jar. Point it at the mod's own loader while JDA starts, or it falls back to printing
        // warnings about a missing logger.
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(DiscordLink.class.getClassLoader());
        try {
            this.jda = JDABuilder.createLight(this.config.botToken, GatewayIntent.GUILD_MESSAGES, GatewayIntent.MESSAGE_CONTENT)
                    .addEventListeners(this)
                    .build();
        } catch (Exception e) {
            this.logger.at(Level.SEVERE).log("Could not start the Discord bot: %s", e.getMessage());
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public void shutdown() {
        JDA current = this.jda;
        if (current == null) {
            return;
        }
        if (this.topic != null) {
            this.topic.shutdown();
        }
        current.shutdown();
        try {
            if (!current.awaitShutdown(5, TimeUnit.SECONDS)) {
                current.shutdownNow();
            }
        } catch (InterruptedException e) {
            current.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void onReady(ReadyEvent event) {
        TextChannel channel = this.channel();
        if (channel == null) {
            this.logger.at(Level.SEVERE).log("Discord channel %s wasn't found, or the bot can't see it. Check channelId and the bot's access.", this.config.channelId);
            return;
        }
        if (!channel.getGuild().getSelfMember().hasPermission(channel, Permission.VIEW_CHANNEL, Permission.MANAGE_WEBHOOKS)) {
            this.logger.at(Level.SEVERE).log("The bot needs View Channel and Manage Webhooks in #%s.", channel.getName());
            return;
        }
        this.refreshWebhooks(channel, true);
        this.logger.at(Level.INFO).log("Connected to Discord as %s, bridging #%s", event.getJDA().getSelfUser().getName(), channel.getName());
        if (this.topic != null) {
            if (!channel.getGuild().getSelfMember().hasPermission(channel, Permission.MANAGE_CHANNEL)) {
                this.logger.at(Level.WARNING).log("The bot needs Manage Channels in #%s to show the player count in its description.", channel.getName());
            }
            this.topic.start();
        }
    }

    @Override
    public void onChannelUpdateTopic(ChannelUpdateTopicEvent event) {
        if (this.topic != null && event.getChannel().getId().equals(this.config.channelId)) {
            this.topic.topicChanged(event.getNewValue());
        }
    }

    /** A player joined or left this server. */
    public void playerCountChanged() {
        if (this.topic != null) {
            this.topic.countChanged();
        }
    }

    @Override
    public void onShutdown(ShutdownEvent event) {
        CloseCode code = event.getCloseCode();
        if (code == CloseCode.AUTHENTICATION_FAILED) {
            this.logger.at(Level.SEVERE).log("Discord rejected the bot token. Check botToken in config.json.");
        } else if (code == CloseCode.DISALLOWED_INTENTS) {
            this.logger.at(Level.SEVERE).log("Discord refused the connection: turn on Message Content Intent for the bot in the Developer Portal.");
        } else if (code != null && code != CloseCode.GRACEFUL_CLOSE) {
            this.logger.at(Level.WARNING).log("Disconnected from Discord: %s", code.getMeaning());
        }
    }

    // ---- Discord to Hytale ----

    @Override
    public void onMessageReceived(MessageReceivedEvent event) {
        if (!event.isFromGuild() || !event.getChannel().getId().equals(this.config.channelId)) {
            return;
        }
        String authorId = event.getAuthor().getId();
        if (authorId.equals(event.getJDA().getSelfUser().getId())) {
            return;
        }
        Webhook own = this.webhook;
        if (event.isWebhookMessage()) {
            if (own != null && authorId.equals(own.getId())) {
                return;
            }
            if (this.relayWebhookIds.contains(authorId)) {
                this.relayWebhookMessage(event.getMessage());
            } else if (System.currentTimeMillis() - this.lastWebhookRefresh > WEBHOOK_REFRESH_MS) {
                // A relayed server may have recreated its webhook; look again before ignoring it.
                TextChannel channel = this.channel();
                if (channel != null) {
                    this.refreshWebhooks(channel, false, () -> {
                        if (this.relayWebhookIds.contains(authorId)) {
                            this.relayWebhookMessage(event.getMessage());
                        }
                    });
                }
            }
            return;
        }
        if (event.getAuthor().isBot() || event.getAuthor().isSystem()) {
            if (this.config.relayBotIds.contains(authorId)) {
                this.relayChat(null, event.getAuthor().getEffectiveName(), event.getMessage());
            }
            return;
        }
        Member member = event.getMember();
        String name = member != null ? member.getEffectiveName() : event.getAuthor().getEffectiveName();
        this.relayChat(null, name, event.getMessage());
    }

    private void relayWebhookMessage(Message message) {
        String name = message.getAuthor().getName();
        String server = null;
        if (this.serverTag != null) {
            // "[LegacySMP] Steve" shows in game as the server's tag followed by "Steve".
            Matcher tag = this.serverTag.matcher(name);
            if (tag.lookingAt() && tag.end() < name.length()) {
                if (tag.groupCount() >= 1 && tag.group(1) != null && !tag.group(1).isBlank()) {
                    server = Sanitizer.toGame(tag.group(1).strip(), 32);
                }
                name = name.substring(tag.end());
            }
        }
        Matcher event = EVENT.matcher(message.getContentRaw().strip());
        if (event.matches() && message.getAttachments().isEmpty()) {
            if (this.config.joinLeaveMessages) {
                String text = Sanitizer.unescapeMarkdown(event.group(1).strip());
                this.sink.event(Sanitizer.toGame(text, this.config.maxInGameLength));
            }
            return;
        }
        if (!message.getContentRaw().isBlank() || !message.getAttachments().isEmpty()) {
            this.relayChat(server, name, message);
            return;
        }
        // Join, leave and death messages arrive as embeds with no text.
        if (!this.config.joinLeaveMessages) {
            return;
        }
        for (MessageEmbed embed : message.getEmbeds()) {
            String text = embed.getAuthor() != null ? embed.getAuthor().getName() : null;
            if (text == null || text.isBlank()) text = embed.getTitle();
            if (text == null || text.isBlank()) text = embed.getDescription();
            if (text != null && !text.isBlank()) {
                this.sink.event(Sanitizer.toGame(text, this.config.maxInGameLength));
                return;
            }
        }
    }

    private void relayChat(String server, String name, Message message) {
        String text = message.getContentDisplay();
        if (text.isBlank()) {
            if (!message.getAttachments().isEmpty()) {
                text = "(sent an attachment)";
            } else if (!message.getStickers().isEmpty()) {
                text = "(sent a sticker)";
            } else {
                return;
            }
        } else if (!message.getAttachments().isEmpty()) {
            text = text + " (+ attachment)";
        }
        text = Sanitizer.toGame(text, this.config.maxInGameLength);
        if (!text.isEmpty()) {
            this.sink.chat(server, Sanitizer.toGame(name, 64), text);
        }
    }

    // ---- Hytale to Discord ----

    public void sendChat(UUID uuid, String playerName, String message) {
        Webhook target = this.webhook;
        String text = Sanitizer.toDiscord(message);
        if (target == null || text.isEmpty()) {
            return;
        }
        var action = target.sendMessage(text)
                .setUsername(Sanitizer.webhookName(this.config.discordNamePrefix + playerName))
                .setAllowedMentions(EnumSet.noneOf(Message.MentionType.class));
        String avatar = this.avatarFor(uuid, playerName);
        if (!avatar.isEmpty()) {
            action = action.setAvatarUrl(avatar);
        }
        action.queue(null, error -> this.onSendFailed(error));
    }

    public void sendJoin(UUID uuid, String playerName) {
        this.sendEvent(uuid, playerName, this.config.discord.joinText, this.config.discord.joinIcon);
    }

    public void sendLeave(UUID uuid, String playerName) {
        this.sendEvent(uuid, playerName, this.config.discord.leaveText, this.config.discord.leaveIcon);
    }

    /**
     * Posts a join or leave as one small subtext line under this server's tag, like "-# 🟢 Steve joined Hytale". It's
     * text rather than an embed so other servers' bridges pass it on; DiscordSRV ignores embeds. Posting under the
     * bare tag ("[Hytale]", not "[Hytale] Steve") is what lets DiscordSRV's filters show it in Minecraft as a plain
     * yellow join line.
     */
    private void sendEvent(UUID uuid, String playerName, String template, String icon) {
        Webhook target = this.webhook;
        String text = template
                .replace("{name}", Sanitizer.escapeMarkdown(playerName))
                .replace("{server}", this.config.serverName)
                .strip();
        if (target == null || !this.config.joinLeaveMessages || text.isEmpty()) {
            return;
        }
        String poster = this.config.discordNamePrefix.isBlank() ? this.config.serverName : this.config.discordNamePrefix.strip();
        String line = "-# " + (icon.isBlank() ? "" : icon.strip() + " ") + Sanitizer.defangMentions(text);
        var action = target.sendMessage(line)
                .setUsername(Sanitizer.webhookName(poster))
                .setAllowedMentions(EnumSet.noneOf(Message.MentionType.class));
        String avatar = this.avatarFor(uuid, playerName);
        if (!avatar.isEmpty()) {
            action = action.setAvatarUrl(avatar);
        }
        action.queue(null, error -> this.onSendFailed(error));
    }

    private void onSendFailed(Throwable error) {
        this.logger.at(Level.WARNING).log("Couldn't post to Discord: %s", error.getMessage());
        // The webhook may have been deleted in Discord; find or recreate it.
        TextChannel channel = this.channel();
        if (channel != null && System.currentTimeMillis() - this.lastWebhookRefresh > WEBHOOK_REFRESH_MS) {
            this.refreshWebhooks(channel, true);
        }
    }

    // ---- Webhooks ----

    private void refreshWebhooks(TextChannel channel, boolean createOwn) {
        this.refreshWebhooks(channel, createOwn, null);
    }

    /**
     * Looks up the channel's webhooks: this mod's own (created if missing) and the relayed ones.
     */
    private void refreshWebhooks(TextChannel channel, boolean createOwn, Runnable then) {
        this.lastWebhookRefresh = System.currentTimeMillis();
        String selfId = channel.getJDA().getSelfUser().getId();
        String ownName = Sanitizer.webhookName(this.config.webhookName);
        channel.retrieveWebhooks().queue(hooks -> {
            Webhook own = null;
            Set<String> relay = new HashSet<>(this.config.relayWebhookIds);
            for (Webhook hook : hooks) {
                boolean mine = hook.getOwnerAsUser() != null && hook.getOwnerAsUser().getId().equals(selfId);
                if (mine && hook.getName().equals(ownName) && hook.getToken() != null) {
                    own = hook;
                    continue;
                }
                for (String prefix : this.config.relayWebhookNamePrefixes) {
                    if (!prefix.isEmpty() && hook.getName().startsWith(prefix)) {
                        relay.add(hook.getId());
                    }
                }
            }
            if (!relay.equals(this.relayWebhookIds)) {
                this.logger.at(Level.INFO).log("Showing posts from %d other webhook(s) in game", relay.size());
            }
            this.relayWebhookIds = Set.copyOf(relay);
            if (own != null) {
                this.webhook = own;
            } else if (createOwn) {
                channel.createWebhook(ownName).queue(
                        created -> {
                            this.webhook = created;
                            this.logger.at(Level.INFO).log("Created the \"%s\" webhook in #%s", created.getName(), channel.getName());
                        },
                        error -> this.logger.at(Level.SEVERE).log("Couldn't create a webhook in #%s: %s", channel.getName(), error.getMessage()));
            }
            if (then != null) {
                then.run();
            }
        }, error -> this.logger.at(Level.WARNING).log("Couldn't list the webhooks in #%s: %s", channel.getName(), error.getMessage()));
    }

    // ---- Helpers ----

    private TextChannel channel() {
        JDA current = this.jda;
        return current == null ? null : current.getTextChannelById(this.config.channelId);
    }

    private String avatarFor(UUID uuid, String playerName) {
        if (this.config.avatarUrl.isBlank()) {
            return "";
        }
        return this.config.avatarUrl
                .replace("{uuid}", uuid.toString())
                .replace("{name}", playerName);
    }

    static Color parseColor(String hex) {
        try {
            return Color.decode(hex);
        } catch (NumberFormatException e) {
            return Color.WHITE;
        }
    }
}
