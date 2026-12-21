package hotreload;

import arc.Core;
import arc.Events;
import arc.util.Log;
import mindustry.Vars;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.mod.Mod;
import mindustry.mod.Mods;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Public API for other mods.
 *
 * <p>Call {@link #requestReload(Mod, String)} from the main thread. The requesting mod's main
 * class must implement {@link ReloadCallback}; the callback is invoked in the new game instance
 * after the reload. For this to work, the requesting mod must declare a dependency on this mod:</p>
 *
 * <pre>{@code
 * dependencies: ["mod-hot-reload"]
 * }</pre>
 */
public final class HotReloadAPI{
    private static final String PENDING_PROPERTY = "hotreload.api.requests";

    private HotReloadAPI(){
    }

    /**
     * Requests a reload and notifies the named mod after the new game instance is ready.
     *
     * @param targetMod internal mod name (the {@code name} in mod.hjson) to notify
     * @param data arbitrary string passed back to the callback; null is treated as an empty string
     * @return false if a reload cannot currently be started, for example in multiplayer, in the
     * editor, on a non-desktop platform, or while another reload is already in progress
     */
    public static boolean requestReload(String targetMod, String data){
        if(targetMod == null || targetMod.isEmpty()){
            throw new IllegalArgumentException("targetMod must not be empty");
        }
        if(!HotReloader.canReloadNow()){
            return false;
        }
        appendRequest(targetMod, data == null ? "" : data);
        HotReloader.requestReload();
        return true;
    }

    /**
     * Requests a reload for the calling mod. The same Mod instance is reloaded, and its new main
     * instance implementing {@link ReloadCallback} receives the callback.
     *
     * @param requester the calling Mod instance, normally {@code this}
     * @param data arbitrary string passed back to the callback; null is treated as an empty string
     * @return false if the requester or a reloadable game state is not available
     */
    public static boolean requestReload(Mod requester, String data){
        if(requester == null){
            throw new IllegalArgumentException("requester must not be null");
        }
        if(Vars.mods == null){
            return false;
        }
        Mods.LoadedMod loaded = Vars.mods.getMod(requester.getClass());
        if(loaded == null){
            return false;
        }
        return requestReload(loaded.name, data);
    }

    /** Called from the new game instance's Mod.init(). */
    static void scheduleCallbacks(){
        if(!hasPendingRequests()){
            return;
        }
        Events.on(ClientLoadEvent.class, e -> Core.app.post(() -> {
            //In-game reloads dispatch after the saved map has been restored.
            if(HotReloader.isResumePending()){
                return;
            }
            dispatchPending(true);
        }));
    }

    static boolean hasPendingRequests(){
        String value = System.getProperty(PENDING_PROPERTY);
        return value != null && !value.isEmpty();
    }

    static void clearPendingRequests(){
        System.clearProperty(PENDING_PROPERTY);
    }

    static void dispatchPending(boolean success){
        String encoded = System.getProperty(PENDING_PROPERTY);
        if(encoded == null || encoded.isEmpty()){
            return;
        }
        clearPendingRequests();

        for(String entry : encoded.split("\\|", -1)){
            if(entry.isEmpty()){
                continue;
            }
            int separator = entry.indexOf(':');
            if(separator < 0){
                Log.err("[hotreload] Ignoring malformed reload callback request.");
                continue;
            }

            String target;
            String data;
            try{
                target = decode(entry.substring(0, separator));
                data = decode(entry.substring(separator + 1));
            }catch(Throwable t){
                Log.err("[hotreload] Could not decode a reload callback request.", t);
                continue;
            }

            Mods.LoadedMod mod = Vars.mods == null ? null : Vars.mods.getMod(target);
            if(mod == null || mod.main == null){
                Log.warn("[hotreload] Mod '@' is not available for its reload callback.", target);
                continue;
            }

            try{
                if(mod.main instanceof ReloadCallback){
                    ((ReloadCallback)mod.main).onModsReloaded(data, success);
                    Log.info("[hotreload] Notified mod '@' after reload.", target);
                }else{
                    Log.warn("[hotreload] Mod '@' requested a reload callback but its main class does not implement ReloadCallback.", target);
                }
            }catch(Throwable t){
                Log.err("[hotreload] Reload callback failed for mod '@'.", target, t);
            }
        }
    }

    private static void appendRequest(String targetMod, String data){
        String entry = encode(targetMod) + ":" + encode(data);
        String existing = System.getProperty(PENDING_PROPERTY);
        System.setProperty(PENDING_PROPERTY, existing == null || existing.isEmpty() ? entry : existing + "|" + entry);
    }

    private static String encode(String value){
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String value){
        return new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
    }
}
