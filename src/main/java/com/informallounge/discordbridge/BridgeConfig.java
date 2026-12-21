package com.informallounge.discordbridge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Settings, read from {@code config.json} in the mod's data folder. Missing fields keep the defaults below,
 * and the file is rewritten on every start so new settings show up in it after an update.
 */
public class BridgeConfig {

    /** Discord bot token. Needs the Message Content intent and the Manage Webhooks permission in the channel. */
    public String botToken = "";

    /** ID of the Discord channel to bridge. */
    public String channelId = "";

    /**
     * Webhook the mod creates in the channel and posts through. Found again by this name on every start.
     * Discord refuses webhook names containing "discord" or "clyde".
     */
    public String webhookName = "Hytale Chat Bridge";

    /** Put in front of player names in Discord, so people can see which game a message came from. */
    public String discordNamePrefix = "[Hytale] ";

    /** This server's name, used in join and leave messages: "joined Hytale". */
    public String serverName = "Hytale";

    /**
     * Avatar for players in Discord. {uuid} and {name} are filled in. The default is the player's Hytale head from
     * Crafthead (crafthead.net). Empty uses Discord's default avatar.
     */
    public String avatarUrl = "https://crafthead.net/hytale/avatar/{uuid}";

    /**
     * Webhooks whose posts are shown in game, matched by the start of the webhook's name. Other game servers
     * post through these. "DSRV " matches the webhook DiscordSRV (Minecraft) creates.
     */
    public List<String> relayWebhookNamePrefixes = new ArrayList<>(List.of("DSRV "));

    /** Extra webhooks to show in game, by ID. */
    public List<String> relayWebhookIds = new ArrayList<>();

    /** Bots (not webhooks) to show in game, by user ID. Other bots are ignored. */
    public List<String> relayBotIds = new ArrayList<>();

    /**
     * Finds the server's tag at the start of names posted by relayed webhooks. "[LegacySMP] Steve" shows in game
     * as the tag "[LegacySMP]" followed by "Steve". The first group is the server's name. Empty keeps names as
     * they are and shows the Discord prefix instead.
     */
    public String serverTagPattern = "^\\[([^\\]]{1,32})\\]\\s*";

    /** Share joins and leaves: post this server's to Discord, and show relayed servers' in game. */
    public boolean joinLeaveMessages = true;

    /** Longest message shown in game. Longer ones are cut off. */
    public int maxInGameLength = 256;

    public InGame inGame = new InGame();

    /** How messages from outside look in game. Colors are hex, like #5555FF. */
    public static class InGame {
        /** In front of messages from people chatting in Discord itself. */
        public String prefix = "[Discord] ";
        /** In front of messages relayed from another server. {server} is its name, like LegacySMP. */
        public String serverPrefix = "[{server}] ";
        public String prefixColor = "#5555FF";
        public boolean prefixBold = true;
        public String nameColor = "#FFAA00";
        public String separator = ": ";
        public String separatorColor = "#FFFFFF";
        public String messageColor = "#FFFFFF";
        /**
         * Joins, leaves and deaths from other servers. Shown as a plain line in this color, without the prefix, like
         * Minecraft's own join messages.
         */
        public String eventColor = "#FFFF55";
    }

    public JoinLeave discord = new JoinLeave();

    /**
     * This server's joins and leaves, posted to Discord as a small subtext line ("-# ") under this server's tag and
     * the player's avatar. {name} is the player and {server} is serverName. The icon goes in front, standing in for
     * the green and red of an embed. Other servers' subtext posts (like "-# 🟢 Steve joined LegacySMP") are shown in
     * game as a plain line in inGame.eventColor.
     */
    public static class JoinLeave {
        public String joinText = "{name} joined {server}";
        public String leaveText = "{name} left {server}";
        public String joinIcon = "\uD83D\uDFE2";
        public String leaveIcon = "\uD83D\uDD34";
    }

    public ChannelTopic channelTopic = new ChannelTopic();

    /**
     * Shows this server's player count at the end of the channel's description, like "Players online - LegacySMP: 3,
     * Hytale: 2". Whatever else is in the description stays, so another server can keep its own part in front (see
     * the README for DiscordSRV). {server} is serverName, {online} the players online and {max} the player limit. The
     * bot needs Manage Channels. Discord allows two description changes every 10 minutes, so the count can lag by
     * up to 10 minutes when the description is busy.
     */
    public static class ChannelTopic {
        public boolean enabled = false;
        public String format = "{server}: {online}";
        public String offlineFormat = "{server}: offline";
        /** Between the rest of the description and this server's part. */
        public String joiner = ", ";
    }

    public boolean isConfigured() {
        return !this.botToken.isBlank() && !this.channelId.isBlank();
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** Reads the file, or creates it with defaults, and writes it back with any new settings filled in. */
    public static BridgeConfig loadOrCreate(Path file) throws IOException {
        BridgeConfig config = null;
        if (Files.exists(file)) {
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                config = GSON.fromJson(reader, BridgeConfig.class);
            }
        }
        if (config == null) {
            config = new BridgeConfig();
        }
        config.fillMissing();
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
            GSON.toJson(config, writer);
        }
        Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return config;
    }

    /** Gson leaves fields that are written as null in the file as null; put the defaults back. */
    private void fillMissing() {
        BridgeConfig d = new BridgeConfig();
        if (this.botToken == null) this.botToken = d.botToken;
        if (this.channelId == null) this.channelId = d.channelId;
        if (this.webhookName == null || this.webhookName.isBlank()) this.webhookName = d.webhookName;
        if (this.discordNamePrefix == null) this.discordNamePrefix = d.discordNamePrefix;
        if (this.serverName == null || this.serverName.isBlank()) this.serverName = d.serverName;
        if (this.avatarUrl == null) this.avatarUrl = d.avatarUrl;
        if (this.relayWebhookNamePrefixes == null) this.relayWebhookNamePrefixes = d.relayWebhookNamePrefixes;
        if (this.relayWebhookIds == null) this.relayWebhookIds = d.relayWebhookIds;
        if (this.relayBotIds == null) this.relayBotIds = d.relayBotIds;
        if (this.serverTagPattern == null) this.serverTagPattern = d.serverTagPattern;
        if (this.maxInGameLength <= 0) this.maxInGameLength = d.maxInGameLength;
        if (this.inGame == null) this.inGame = d.inGame;
        if (this.channelTopic == null) this.channelTopic = d.channelTopic;
        if (this.channelTopic.format == null || this.channelTopic.format.isBlank()) this.channelTopic.format = d.channelTopic.format;
        if (this.channelTopic.offlineFormat == null || this.channelTopic.offlineFormat.isBlank()) this.channelTopic.offlineFormat = d.channelTopic.offlineFormat;
        if (this.channelTopic.joiner == null) this.channelTopic.joiner = d.channelTopic.joiner;
        if (this.inGame.prefix == null) this.inGame.prefix = d.inGame.prefix;
        if (this.inGame.serverPrefix == null) this.inGame.serverPrefix = d.inGame.serverPrefix;
        if (this.inGame.prefixColor == null) this.inGame.prefixColor = d.inGame.prefixColor;
        if (this.inGame.nameColor == null) this.inGame.nameColor = d.inGame.nameColor;
        if (this.inGame.separator == null) this.inGame.separator = d.inGame.separator;
        if (this.inGame.separatorColor == null) this.inGame.separatorColor = d.inGame.separatorColor;
        if (this.inGame.messageColor == null) this.inGame.messageColor = d.inGame.messageColor;
        if (this.inGame.eventColor == null) this.inGame.eventColor = d.inGame.eventColor;
        if (this.discord == null) this.discord = d.discord;
        if (this.discord.joinText == null) this.discord.joinText = d.discord.joinText;
        if (this.discord.leaveText == null) this.discord.leaveText = d.discord.leaveText;
        if (this.discord.joinIcon == null) this.discord.joinIcon = d.discord.joinIcon;
        if (this.discord.leaveIcon == null) this.discord.leaveIcon = d.discord.leaveIcon;
    }
}
