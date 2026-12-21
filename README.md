# Hytale Discord Bridge

A Hytale server mod that links in-game chat with a Discord channel, in both directions. If other game servers post in the same channel (for example a Minecraft server running [DiscordSRV](https://github.com/DiscordSRV/DiscordSRV)), players on each server see each other's chat too.

> [!NOTE]
> This isn't meant to be a mainstream mod. We built it for our own use on the [Informal Lounge Hytale server](https://informallounge.com/hytale), so features and priorities follow what our server needs. We saw no reason to keep it private though, so you're welcome to use it, fork it, and change it however you like.

## Features

- **Hytale to Discord.** Chat is posted through a webhook under the player's name and Hytale head, with a tag showing where it came from: `[Hytale] Steve`.
- **Discord to Hytale.** Messages from the channel show in game as `[Discord] Name: message`.
- **Other game servers.** Posts from other servers' webhooks in the channel show in game under that server's tag, taken from the poster's name: `[LegacySMP] Steve: message`. The tag looks the same as `[Discord]`, so you can tell at a glance where each message came from.
- **Joins and leaves.** This server's joins and leaves are posted to Discord as one small line under the server's tag and the player's avatar: `[Hytale]` — <sub>🟢 Steve joined Hytale</sub> (🔴 for leaves). They're text rather than embeds, so other servers' bridges pass them on too. Other servers' joins and leaves posted the same way show in game as a plain yellow line, like Minecraft's own: `Steve joined LegacySMP`. Embeds from other servers, like DiscordSRV's death messages, show the same way.
- **Player count in the channel description (optional).** Keeps `Hytale: 2` at the end of the channel's description and leaves the rest alone, so another server can keep its own count in front: `Players online - LegacySMP: 3, Hytale: 2`. It shows `Hytale: offline` when the server stops.
- **Chat only, never commands.** Nothing from Discord is run as a command; it's only ever shown as chat. Messages sent to Discord that start with punctuation get an invisible character in front, so they can't trigger a bot command such as DiscordSRV's `!c`. Mentions are switched off, and `@everyone`, `@here` and mention codes are also broken up with an invisible character, so game chat never pings anyone.
- **Configurable look.** The in-game prefix, colors and Discord tags are all set in `config.json`.

## Installing

Download the latest jar from [Releases](https://github.com/InformalLounge/hytale-discord-bridge/releases/latest), put it in the server's `mods/` folder, and start the server once. It creates `config.json` in the mod's data folder (`mods/InformalLounge_HytaleDiscordBridge/`) and waits for you to fill it in.

### Discord bot

1. In the [Discord Developer Portal](https://discord.com/developers/applications), create an application and open **Bot**.
2. Turn on **Message Content Intent**.
3. Copy the bot token into `botToken` in `config.json`. Keep it secret; anyone with it can act as the bot.
4. Invite the bot to your server (OAuth2 → URL Generator → scope `bot`) with **View Channels** and **Manage Webhooks** (plus **Manage Channels** if you turn on `channelTopic`).
5. Put the channel's ID in `channelId` (turn on Developer Mode in Discord, right-click the channel, Copy Channel ID), then restart the Hytale server.

The mod creates its own webhook in the channel, named by `webhookName`.

## Using it with DiscordSRV (Minecraft)

Point both at the same channel, then in DiscordSRV's `config.yml`:

```yaml
# Show other servers' webhook posts in Minecraft. DiscordSRV still ignores its own webhook.
DiscordChatChannelBlockWebhooks: false
# Optional: no pings from Minecraft chat either, to match the mod, which never pings anyone from Hytale.
# "@Name" stays plain text, and mention codes don't notify anyone.
DiscordChatChannelTranslateMentions: false
DiscordChatChannelAllowedMentions: [channel, emote]
# Tag Minecraft players in Discord. %username% is the plain name; %displayname% would include ranks and nicknames.
Experiment_WebhookChatMessageUsernameFormat: "[LegacySMP] %username%"
# Show Hytale's tag in Minecraft as the line's prefix: "[Discord] [Hytale] Steve: hi" becomes "[Hytale] Steve: hi"
# (add this to any filters you already have).
DiscordChatChannelDiscordFilters: {"[&\\u00A7]9[&\\u00A7]l\\[Discord\\] [&\\u00A7]6\\[(Hytale)\\] ": "\u00A79\u00A7l[$1] \u00A76"}
```

and in `messages.yml`, so messages look the same in both games:

```yaml
DiscordToMinecraftChatMessageFormat: "&9&l[Discord] &6%name%%reply%&f: %message%"
DiscordToMinecraftChatMessageFormatNoRole: "&9&l[Discord] &6%name%%reply%&f: %message%"
```

DiscordSRV runs these filters over the whole line after filling in `%name%`, which is how the filter can swap `[Discord]` for the tag in the name. It matches the format above exactly, with its colors already turned into `§` codes by then. If you change the format's prefix or colors, change the filter to match. The filter lists the tags it trusts, `(Hytale)` here; add others with `|`, like `(Hytale|Palworld)`. A Discord member whose nickname starts with `[Hytale] ` would also show that way in Minecraft, since DiscordSRV can't tell them apart without a plugin. Hytale is safe from this: the mod only reads tags from webhook posts.

The mod shows posts from DiscordSRV's webhook because its name starts with `DSRV ` (see `relayWebhookNamePrefixes`).

To share joins and leaves both ways, have DiscordSRV post them as subtext lines under the server's tag instead of embeds (DiscordSRV only passes text messages on to Minecraft, so Hytale's joins have to be text too). In `messages.yml`, for `MinecraftPlayerJoinMessage`, `MinecraftPlayerFirstJoinMessage` and `MinecraftPlayerLeaveMessage`:

```yaml
MinecraftPlayerJoinMessage:
  Enabled: true
  Webhook:
    Enable: true
    AvatarUrl: "%embedavatarurl%"
    Name: "[LegacySMP]"
  Content: "-# 🟢 %username% joined LegacySMP"   # first join: "-# 🟡 %username% joined LegacySMP for the first time", leave: "-# 🔴 %username% left LegacySMP"
  Embed:
    Enabled: false
```

To show Hytale's joins in Minecraft as a plain yellow line (`Steve joined Hytale`) instead of chat, add two more entries to `DiscordChatChannelDiscordFilters` in `config.yml`. The first removes the `-# 🟢 ` from the text. The second turns the whole line yellow when the poster is just a server tag, like `[Hytale]`:

```yaml
DiscordChatChannelDiscordFilters: {"^-# (?:\\x{1F7E2}|\\x{1F7E1}|\\x{1F534}) ": "", "[&\\u00A7]9[&\\u00A7]l\\[Discord\\] [&\\u00A7]6\\[[^\\]&\\u00A7]{1,32}\\][&\\u00A7]f: ": "\u00A7e", "[&\\u00A7]9[&\\u00A7]l\\[Discord\\] [&\\u00A7]6\\[(Hytale)\\] ": "\u00A79\u00A7l[$1] \u00A76"}
```

The last two filters match the format above; if you change its colors or prefix, change them to match. They don't get in each other's way: a join poster is just the tag (`[Hytale]` followed by `§f: `), while a chat poster has a space and a name after the tag.

To share the channel description, have DiscordSRV write only its own count; the mod adds Hytale's on the end each time DiscordSRV changes it. In `messages.yml`:

```yaml
ChannelTopicUpdaterChatChannelTopicFormat: "Players online - LegacySMP: %playercount%"
ChannelTopicUpdaterChatChannelTopicAtServerShutdownFormat: "Players online - LegacySMP: offline"
```

and turn on `channelTopic.enabled` in the mod's config. Discord allows two description changes per channel every 10 minutes, and DiscordSRV uses one of them every 10 minutes, so Hytale's count can lag by up to 10 minutes. Both servers can use the same Discord bot: DiscordSRV only touches webhooks it named itself, and each side recognises its own webhook.

## Configuration

| Setting | Default | What it does |
| --- | --- | --- |
| `botToken` | | The bot's token. |
| `channelId` | | The channel to bridge. |
| `webhookName` | `Hytale Chat Bridge` | Name of the webhook the mod creates and posts through. Discord refuses names containing "discord". |
| `discordNamePrefix` | `[Hytale] ` | Put in front of player names in Discord. |
| `serverName` | `Hytale` | This server's name in join and leave messages. |
| `avatarUrl` | Crafthead head | Player avatar in Discord. `{uuid}` and `{name}` are filled in. The default, `https://crafthead.net/hytale/avatar/{uuid}`, is the player's Hytale head from [Crafthead](https://crafthead.net). Empty uses Discord's default. |
| `relayWebhookNamePrefixes` | `["DSRV "]` | Webhooks whose posts are shown in game, by the start of their name. |
| `relayWebhookIds` | `[]` | More webhooks to show in game, by ID. |
| `relayBotIds` | `[]` | Bots to show in game, by user ID. Other bots are ignored. |
| `serverTagPattern` | `^\[([^\]]{1,32})\]\s*` | Finds the server's tag at the start of relayed webhook names, so `[LegacySMP] Steve` shows in game as the tag `[LegacySMP]` and the name `Steve`. The first group is the server's name. Empty keeps names as they are, under the `[Discord]` prefix. |
| `joinLeaveMessages` | `true` | Share joins and leaves. |
| `maxInGameLength` | `256` | Longer messages from Discord are cut off in game. |
| `inGame` | | `prefix` for people in Discord (`[Discord] `), `serverPrefix` for other servers (`[{server}] `), whether they're bold, and the colors (hex) of the prefix, name, separator, message and server events. |
| `channelTopic` | off | `enabled`, `format` (`{server}: {online}`; `{max}` also works), `offlineFormat` (`{server}: offline`) and `joiner` (`, `). Keeps this server's count at the end of the channel description. Needs Manage Channels. |
| `discord` | | Join and leave text (`{name}` is the player, `{server}` is `serverName`) and the icon in front of each. |

The file is rewritten on every start, so settings added by an update appear in it with their defaults. Changes take effect after a restart.

## Building

Requires Java 25.

```sh
./gradlew build
```

The jar is written to `build/libs/`, with the Discord library ([JDA](https://github.com/discord-jda/JDA)) bundled inside it. The mod compiles against the Hytale server version set by `hytaleVersion` in `gradle.properties`, downloaded from Hytale's Maven repository. To build against a local server jar instead, add `-PhytaleServerJar=/path/to/HytaleServer.jar`.

Pushing a `v*` tag (e.g. `v1.0.0`) builds the mod and publishes a GitHub release. A daily workflow keeps one issue open while a newer Hytale version is out, saying whether the mod still builds against it. Later releases update that issue instead of opening another, and it closes itself once `hytaleVersion` is raised to match. Dependabot opens pull requests for new JDA versions.

## AI usage

This mod was developed with the help of [Claude Code](https://claude.com/claude-code), Anthropic's AI coding assistant. We understand the downsides of AI and do not use AI for any creative work, but rather strictly as a tool to assist in developing our software tools. More information can be found on our [website](https://informallounge.com/dev).
