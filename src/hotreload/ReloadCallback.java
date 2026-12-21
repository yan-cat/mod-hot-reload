package hotreload;

/**
 * Implemented by the main class of a Java Mod that wants to be notified after a reload.
 *
 * <p>Use {@link HotReloadAPI#requestReload(mindustry.mod.Mod, String)} (or the string-name
 * overload) to request a reload. This interface is invoked in the new game instance, after its
 * mods have been reloaded and initialized. For an in-game reload it also waits until the saved
 * map has been restored.</p>
 */
public interface ReloadCallback{
    /**
     * Called in the new game instance.
     *
     * @param data the data string passed to {@link HotReloadAPI#requestReload}
     * @param success true if the new instance loaded; for in-game reloads, whether the saved map
     *                was restored as well
     */
    void onModsReloaded(String data, boolean success);
}
