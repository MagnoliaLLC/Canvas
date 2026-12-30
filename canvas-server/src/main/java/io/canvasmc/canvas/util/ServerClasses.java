package io.canvasmc.canvas.util;

/**
 * Tells the server's own classes from a plugin's, so a shortcut around a method that a plugin may override is only taken
 * where none did.
 */
public final class ServerClasses {
    private static final String[] PACKAGES = {"net.minecraft.", "org.bukkit.craftbukkit.", "io.papermc.", "ca.spottedleaf.", "io.canvasmc."};
    private static final ClassValue<Boolean> OWNED = new ClassValue<>() {
        @Override
        protected Boolean computeValue(final Class<?> type) {
            final String name = type.getName();
            for (final String serverPackage : PACKAGES) {
                if (name.startsWith(serverPackage)) {
                    return Boolean.TRUE;
                }
            }

            return Boolean.FALSE;
        }
    };

    private ServerClasses() {
    }

    /**
     * Gets if the class is the server's own
     *
     * @param type
     *     the class
     *
     * @return {@code true} if no plugin code sits behind the class's methods, {@code false} otherwise
     */
    public static boolean owns(final Class<?> type) {
        return OWNED.get(type);
    }
}
