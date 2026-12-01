package dev.affonso.foundryapparatus.mod.command;

import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

/**
 * The look of Foundry Apparatus chat output: a prefix, labels in gray, values in white, actions as bracketed links with a
 * hover hint. Texts are translation keys of {@code assets/foundry_apparatus/lang/en_us.json} with an English fallback,
 * so a dedicated server still sends readable text to clients without the language file.
 */
public final class ChatText {

    private ChatText() {
    }

    public static MutableComponent tr(String key, String fallback, Object... args) {
        return Component.translatableWithFallback("command.foundry_apparatus." + key, fallback, args);
    }

    /** {@code [Foundry Apparatus] <title>}. */
    public static MutableComponent header(MutableComponent title, ChatFormatting color) {
        return Component.literal("[Foundry Apparatus] ").withStyle(ChatFormatting.GOLD).append(title.withStyle(color, ChatFormatting.BOLD));
    }

    /** A new line starting with an indented gray label. */
    public static MutableComponent line(MutableComponent label) {
        return Component.literal("\n  ").append(label.withStyle(ChatFormatting.GRAY)).append(Component.literal(" "));
    }

    public static MutableComponent value(String text) {
        return Component.literal(text).withStyle(ChatFormatting.WHITE);
    }

    public static MutableComponent count(long value, MutableComponent unit) {
        return value(String.format(Locale.ROOT, "%,d", value)).append(Component.literal(" ").append(unit).withStyle(ChatFormatting.GRAY));
    }

    public static MutableComponent separator() {
        return Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY);
    }

    /** {@code [label]} that runs {@code action} on click and explains itself on hover. */
    public static MutableComponent action(MutableComponent label, ClickEvent.Action action, String value, MutableComponent hover) {
        return Component.literal("[").append(label).append("]").withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true)
                .withClickEvent(new ClickEvent(action, value)).withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, hover)));
    }
}
