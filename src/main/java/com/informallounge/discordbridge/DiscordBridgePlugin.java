package com.informallounge.discordbridge;

import com.hypixel.hytale.event.EventPriority;
import com.hypixel.hytale.server.core.HytaleServer;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.event.events.player.PlayerChatEvent;
import com.hypixel.hytale.server.core.event.events.player.PlayerConnectEvent;
import com.hypixel.hytale.server.core.event.events.player.PlayerDisconnectEvent;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import java.nio.file.Path;
import java.util.logging.Level;
import javax.annotation.Nonnull;

/**
 * Two-way chat between this Hytale server and one Discord channel.
 *
 * Hytale chat is posted to Discord through a webhook as "[Hytale] Name". Messages from the channel, and from
 * other game servers posting there (such as a Minecraft server running DiscordSRV), are shown in game as
 * "[Discord] Name: message" or under the other server's tag, "[LegacySMP] Name: message". Joins and leaves are
 * shared too.
 */
public class DiscordBridgePlugin extends JavaPlugin {

    private BridgeConfig config;
    private DiscordLink discord;

    public DiscordBridgePlugin(@Nonnull JavaPluginInit init) {
        super(init);
    }

    @Override
    protected void setup() {
        Path file = this.getDataDirectory().resolve("config.json");
        try {
            this.config = BridgeConfig.loadOrCreate(file);
        } catch (Exception e) {
            this.getLogger().at(Level.SEVERE).withCause(e).log("Couldn't read %s; the Discord bridge is off", file);
            return;
        }
        if (!this.config.isConfigured()) {
            this.getLogger().at(Level.WARNING).log("Set botToken and channelId in %s and restart to turn on the Discord bridge", file);
            return;
        }

        this.discord = new DiscordLink(this.config, this.getLogger(), new DiscordLink.InGameSink() {
            @Override
            public void chat(String server, String name, String message) {
                broadcast(chatLine(server, name, message));
            }

            @Override
            public void event(String text) {
                broadcast(eventLine(text));
            }
        }, DiscordBridgePlugin::onlinePlayers, () -> HytaleServer.get().getConfig().getMaxPlayers());

        this.getEventRegistry().registerAsyncGlobal(EventPriority.LAST, PlayerChatEvent.class, future ->
                future.thenApply(event -> {
                    if (!event.isCancelled()) {
                        PlayerRef sender = event.getSender();
                        this.discord.sendChat(sender.getUuid(), sender.getUsername(), event.getContent());
                    }
                    return event;
                }));
        this.getEventRegistry().registerGlobal(PlayerConnectEvent.class, event -> {
            PlayerRef player = event.getPlayerRef();
            this.discord.sendJoin(player.getUuid(), player.getUsername());
            this.discord.playerCountChanged();
        });
        this.getEventRegistry().registerGlobal(PlayerDisconnectEvent.class, event -> {
            PlayerRef player = event.getPlayerRef();
            this.discord.sendLeave(player.getUuid(), player.getUsername());
            this.discord.playerCountChanged();
        });
    }

    @Override
    protected void start() {
        if (this.discord != null) {
            this.discord.start();
        }
    }

    @Override
    protected void shutdown() {
        if (this.discord != null) {
            this.discord.shutdown();
        }
    }

    private Message chatLine(String server, String name, String text) {
        BridgeConfig.InGame style = this.config.inGame;
        return Message.join(
                this.prefix(server),
                Message.raw(name).color(DiscordLink.parseColor(style.nameColor)),
                Message.raw(style.separator).color(DiscordLink.parseColor(style.separatorColor)),
                Message.raw(text).color(DiscordLink.parseColor(style.messageColor)));
    }

    /** Joins, leaves and deaths from other servers: a plain line, like Minecraft's own join messages. */
    private Message eventLine(String text) {
        return Message.raw(text).color(DiscordLink.parseColor(this.config.inGame.eventColor));
    }

    /** The server's tag for relayed games, or the Discord prefix for people chatting in Discord. Same style for both. */
    private Message prefix(String server) {
        BridgeConfig.InGame style = this.config.inGame;
        String text = server == null ? style.prefix : style.serverPrefix.replace("{server}", server);
        return Message.raw(text).color(DiscordLink.parseColor(style.prefixColor)).bold(style.prefixBold);
    }

    private static int onlinePlayers() {
        Universe universe = Universe.get();
        return universe == null ? 0 : universe.getPlayers().size();
    }

    private static void broadcast(Message message) {
        Universe universe = Universe.get();
        if (universe == null) {
            return;
        }
        for (PlayerRef player : universe.getPlayers()) {
            player.sendMessage(message);
        }
    }
}
