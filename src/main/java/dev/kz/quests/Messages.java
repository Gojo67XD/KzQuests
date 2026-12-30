package dev.kz.quests;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Renders the configurable messages. Arguments are name/value pairs; values are never parsed as tags. */
public final class Messages {
    private final Function<String, String> text;
    private final String prefix;

    public Messages(Function<String, String> text, String prefix) {
        this.text = text;
        this.prefix = prefix;
    }

    /** A message without the prefix, for list entries and inserted words. */
    public Component render(String key, Object... pairs) {
        List<TagResolver> resolvers = new ArrayList<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            String name = (String) pairs[i];
            resolvers.add(pairs[i + 1] instanceof Component c ? Placeholder.component(name, c)
                    : Placeholder.unparsed(name, String.valueOf(pairs[i + 1])));
        }
        return MiniMessage.miniMessage().deserialize(text.apply(key), resolvers.toArray(TagResolver[]::new));
    }

    /** Sends a message with the plugin prefix. An empty message is silent. */
    public void send(Audience to, String key, Object... pairs) {
        if (text.apply(key).isEmpty()) return;
        // Appended as siblings so prefix colours never bleed into the message.
        to.sendMessage(Component.text()
                .append(MiniMessage.miniMessage().deserialize(prefix))
                .append(render(key, pairs))
                .build());
    }

    /** Sends a list line: no prefix. */
    public void line(Audience to, String key, Object... pairs) {
        if (!text.apply(key).isEmpty()) to.sendMessage(render(key, pairs));
    }

    public Component progressBar(long progress, long target, int length) {
        int filled = target <= 0 ? 0 : (int) Math.min(length, Math.max(0, progress / (double) target * length));
        return Component.text()
                .append(MiniMessage.miniMessage().deserialize(text.apply("progress-bar-filled").repeat(filled)))
                .append(MiniMessage.miniMessage().deserialize(text.apply("progress-bar-empty").repeat(length - filled)))
                .build();
    }

    public Component points(long amount) {
        return render(amount == 1 ? "unit-point" : "unit-points");
    }
}
