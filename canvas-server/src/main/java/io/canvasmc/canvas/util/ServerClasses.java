package io.canvasmc.canvas.util;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tells the server's own classes from a plugin's, so a shortcut around a method that a plugin may override is only taken
 * where none did.
 */
public final class ServerClasses {
    private static final String[] PACKAGES = {"net.minecraft.", "org.bukkit.craftbukkit.", "io.papermc.", "ca.spottedleaf.", "io.canvasmc."};
    // only those that are loaded for as long as the server runs, as a plugin's must stay free to go
    private static final Set<Class<?>> KNOWN = ConcurrentHashMap.newKeySet();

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
        if (KNOWN.contains(type)) {
            return true;
        }

        final String name = type.getName();
        for (final String serverPackage : PACKAGES) {
            if (name.startsWith(serverPackage)) {
                if (type.getClassLoader() == ServerClasses.class.getClassLoader()) {
                    KNOWN.add(type);
                }
                return true;
            }
        }
        return false;
    }
}
