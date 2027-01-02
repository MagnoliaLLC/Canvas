package io.canvasmc.canvas.network;

import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import org.jspecify.annotations.Nullable;

/**
 * What player chat is sent as without chat reports: a system message, the same one for everybody a message goes to.
 */
public final class UnsignedChat {
    private static final ThreadLocal<@Nullable UnsignedChat> LAST = new ThreadLocal<>();

    private final ChatType.Bound chatType;
    private final Object content;
    private final ClientboundSystemChatPacket packet;

    private UnsignedChat(final ChatType.Bound chatType, final Object content) {
        this.chatType = chatType;
        this.content = content;
        this.packet = new ClientboundSystemChatPacket(chatType.decorate(content instanceof final Component component ? component : Component.literal((String) content)), false);
    }

    /**
     * Gets the system message for what a player says, for it to be announced
     *
     * @param message
     *     what the player says
     * @param chatType
     *     how it is shown
     *
     * @return the system message
     */
    public static ClientboundSystemChatPacket of(final PlayerChatMessage message, final ChatType.Bound chatType) {
        final Component unsigned = message.unsignedContent();
        return new UnsignedChat(chatType, unsigned != null ? unsigned : message.signedContent()).packet;
    }

    /**
     * Gets the system message for a player's
     *
     * @param chat
     *     what the player would have been sent
     *
     * @return the system message
     */
    public static ClientboundSystemChatPacket of(final ClientboundPlayerChatPacket chat) {
        final Object content = chat.unsignedContent().isPresent() ? chat.unsignedContent().get() : chat.body().content();
        UnsignedChat last = LAST.get();
        if (last == null || last.chatType != chat.chatType() || last.content != content) {
            last = new UnsignedChat(chat.chatType(), content);
            LAST.set(last);
        }
        return last.packet;
    }
}
