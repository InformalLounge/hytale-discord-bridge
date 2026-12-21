package com.informallounge.discordbridge;

import java.util.regex.Pattern;

/**
 * Cleans text crossing the bridge, so a chat message can only ever be chat.
 */
public final class Sanitizer {

    private Sanitizer() {
    }

    /**
     * Zero-width non-joiner. Invisible in Discord, Minecraft and Hytale (Minecraft's font gives it zero width),
     * but a message that starts with it no longer starts with a bot's command prefix.
     */
    static final String INVISIBLE = "\u200C";

    /** Discord's limit for one message. */
    private static final int DISCORD_MAX = 2000;

    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}&&[^\n]]");

    /**
     * Prepares a Hytale chat message for Discord.
     *
     * Other bots and plugins watching the channel act on messages that start with a prefix, such as DiscordSRV's
     * {@code !c} (run a Minecraft console command). A message starting with punctuation gets an invisible character
     * in front, so it reads the same but can't trigger any of them. Mentions are switched off where the message is
     * sent, so {@code @everyone} stays plain text.
     */
    public static String toDiscord(String message) {
        String text = CONTROL.matcher(message).replaceAll("").strip();
        if (!text.isEmpty() && startsLikeCommand(text)) {
            text = INVISIBLE + text;
        }
        text = defangMentions(text);
        if (text.length() > DISCORD_MAX) {
            text = text.substring(0, DISCORD_MAX - 1) + "…";
        }
        return text;
    }

    /**
     * Breaks up @everyone, @here and mention codes such as {@code <@123>} or {@code <@&123>} with an invisible
     * character, so they can never ping anyone even if Discord ignored the mentions-off setting on the post.
     * They still read the same.
     */
    static String defangMentions(String text) {
        return MASS_MENTION.matcher(text).replaceAll("@" + INVISIBLE + "$1").replace("<@", "<" + INVISIBLE + "@");
    }

    private static final Pattern MARKDOWN = Pattern.compile("([\\\\*_~`|>])");
    private static final Pattern ESCAPED_MARKDOWN = Pattern.compile("\\\\([\\\\*_~`|>])");

    /** Escapes Discord formatting characters in a player name, so "Dan_Retro_Tech" isn't shown in italics. */
    public static String escapeMarkdown(String text) {
        return MARKDOWN.matcher(text).replaceAll("\\\\$1");
    }

    /** Undoes Discord escapes in text going into the game: "Dan\\_Retro" becomes "Dan_Retro". */
    public static String unescapeMarkdown(String text) {
        return ESCAPED_MARKDOWN.matcher(text).replaceAll("$1");
    }

    private static final Pattern MASS_MENTION = Pattern.compile("@(everyone|here)", Pattern.CASE_INSENSITIVE);

    /** Prepares a name for a Discord webhook post: 1 to 80 characters, without words Discord refuses. */
    public static String webhookName(String name) {
        String text = CONTROL.matcher(name).replaceAll("").strip();
        // Discord rejects webhook names containing "discord" or "clyde" (any case); break the words up invisibly.
        text = text.replaceAll("(?i)(disc)(ord)", "$1" + INVISIBLE + "$2").replaceAll("(?i)(cly)(de)", "$1" + INVISIBLE + "$2");
        if (text.isEmpty()) {
            text = "Player";
        }
        return text.length() > 80 ? text.substring(0, 80) : text;
    }

    /** Prepares Discord text for in-game chat: one line, no control characters, cut to the configured length. */
    public static String toGame(String message, int maxLength) {
        String text = CONTROL.matcher(message).replaceAll("").replace('\n', ' ').strip();
        if (text.length() > maxLength) {
            text = text.substring(0, maxLength - 1) + "…";
        }
        return text;
    }

    private static boolean startsLikeCommand(String text) {
        int first = text.codePointAt(0);
        return !Character.isLetterOrDigit(first) && !Character.isWhitespace(first) && first < 0x80;
    }
}
