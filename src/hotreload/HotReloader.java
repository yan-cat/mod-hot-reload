package hotreload;

import arc.Core;
import arc.Events;
import arc.files.Fi;
import arc.input.InputProcessor;
import arc.scene.event.EventListener;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Time;
import arc.util.Timer;
import mindustry.Vars;
import mindustry.game.Saves;
import mindustry.io.SaveIO;
import mindustry.mod.Mods;
import mindustry.type.Planet;
import mindustry.type.Sector;
import mindustry.ui.dialogs.ModsDialog;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.LinkedHashSet;

/**
 * Experimental in-process reloader.
 *
 * It keeps the SDL window and the OpenGL context alive, but loads a fresh copy of every
 * mindustry.* class in a new child-first class loader and runs the normal client startup
 * pipeline again. Mods are therefore actually re-read from disk, including enabled/disabled
 * state. Only works from the main menu and only on the desktop backend.
 */
public class HotReloader{
    private static final String[] OLD_STATIC_HOLDERS = {
        "mindustry.Vars",
        "mindustry.content.Blocks",
        "mindustry.content.Items",
        "mindustry.content.Liquids",
        "mindustry.content.Bullets",
        "mindustry.content.StatusEffects",
        "mindustry.content.UnitTypes",
        "mindustry.content.Weathers",
        "mindustry.content.Planets",
        "mindustry.content.SectorPresets",
        "mindustry.content.TechTree",
        "mindustry.content.SerpuloTechTree",
        "mindustry.content.ErekirTechTree",
        "mindustry.content.Loadouts",
        "mindustry.content.TeamEntries",
        "mindustry.ai.UnitCommand",
        "mindustry.ai.UnitStance",
        "mindustry.gen.Tex",
        "mindustry.gen.Icon",
        "mindustry.ui.Styles",
        "mindustry.ui.Fonts",
        "mindustry.graphics.Pal",
        "mindustry.graphics.Shaders",
        "mindustry.audio.SoundPriority"
    };
    private static final String RESUME_PENDING = "hotreload.resume.pending";
    private static final String RESUME_TYPE = "hotreload.resume.type";
    private static final String RESUME_SAVE = "hotreload.resume.save";
    private static final String RESUME_PLANET = "hotreload.resume.planet";
    private static final String RESUME_SECTOR = "hotreload.resume.sector";
    private static final String RESUME_ZOOM = "hotreload.resume.zoom";

    private static boolean reloading;

    /**
     * The vanilla mods dialog calls Mods.reload() when it is closed after toggling a mod, which
     * shows an "exit to reload" dialog and closes the process. Replace that single hidden
     * listener with an in-process reload. Pending new imports that still miss dependencies keep
     * the vanilla dependency dialog so dependency installation is not skipped.
     */
    public static void interceptModsDialog(ModsDialog dialog){
        if(dialog == null) return;
        try{
            boolean replaced = false;
            Seq<EventListener> listeners = dialog.getListeners();
            for(int i = listeners.size - 1; i >= 0; i--){
                EventListener listener = listeners.get(i);
                if(listener == null) continue;
                try{
                    //Dialog.shown() and Dialog.hidden() both use a VisibilityListener with a
                    //val$run field. Only replace the hidden one, otherwise the mod list's
                    //setup()/refresh callback is removed and the dialog opens blank.
                    try{
                        listener.getClass().getDeclaredMethod("hidden");
                    }catch(NoSuchMethodException notHidden){
                        continue;
                    }
                    Field runField = findField(listener.getClass(), "val$run");
                    if(runField == null) continue;
                    runField.setAccessible(true);
                    Object run = runField.get(listener);
                    //The mods dialog's own hidden callback is a lambda defined in ModsDialog;
                    //BaseDialog's hidden callback (sounds/pause) is left untouched.
                    if(run != null && run.getClass().getName().startsWith("mindustry.ui.dialogs.ModsDialog")){
                        dialog.removeListener(listener);
                        replaced = true;
                    }
                }catch(Throwable ignored){
                }
            }

            if(!replaced){
                Log.warn("[hotreload] Could not find the mods dialog's close handler; closing after toggling mods may still exit.");
                return;
            }

            dialog.hidden(() -> {
                try{
                    if(Vars.mods != null && Vars.mods.requiresReload()){
                        if(needsDependencyHandling()){
                            Vars.mods.reload();
                        }else{
                            requestReload();
                        }
                    }
                    cleanupUpdaterElement(dialog);
                }catch(Throwable t){
                    Log.err("[hotreload] Error in mods dialog close handler.", t);
                }
            });
            Log.info("[hotreload] Closing the mods dialog after changes now reloads in-process.");
        }catch(Throwable t){
            Log.err("[hotreload] Could not intercept the mods dialog close handler.", t);
        }
    }

    private static boolean needsDependencyHandling(){
        try{
            Field importsField = Mods.class.getDeclaredField("newImports");
            importsField.setAccessible(true);
            Object rawImports = importsField.get(Vars.mods);
            if(!(rawImports instanceof Seq)) return false;
            Seq<?> imports = (Seq<?>)rawImports;
            if(imports.isEmpty()) return false;

            Method updateDependencies = Mods.class.getDeclaredMethod("updateDependencies", Mods.LoadedMod.class);
            updateDependencies.setAccessible(true);
            for(Object item : imports){
                if(item instanceof Mods.LoadedMod){
                    updateDependencies.invoke(Vars.mods, item);
                }
            }
            for(Object item : imports){
                if(item instanceof Mods.LoadedMod){
                    Mods.LoadedMod mod = (Mods.LoadedMod)item;
                    if(!mod.missingDependencies.isEmpty() || !mod.missingSoftDependencies.isEmpty()){
                        return true;
                    }
                }
            }
            return false;
        }catch(Throwable t){
            Log.err("[hotreload] Could not check pending mod dependencies; leaving this reload to the vanilla handler.", t);
            return true;
        }
    }

    private static void cleanupUpdaterElement(ModsDialog dialog){
        try{
            Field field = dialog.getClass().getDeclaredField("updaterElement");
            field.setAccessible(true);
            Object value = field.get(dialog);
            if(value instanceof arc.scene.Element){
                ((arc.scene.Element)value).remove();
                field.set(dialog, null);
            }
        }catch(Throwable ignored){
        }
    }

    public static void requestReload(){
        if(Core.app == null || Vars.headless || !Core.app.isDesktop()){
            warn("@hotreload.unsupported");
            return;
        }
        if(Vars.state == null || (!Vars.state.isMenu() && !canReloadInGame())){
            warn("@hotreload.onlylocal");
            return;
        }
        if(reloading) return;

        reloading = true;
        Log.info("[hotreload] Reload requested.");
        //Run outside the current frame: the old UI callback returns first, then the whole
        //game instance gets swapped on the main thread.
        Core.app.post(() -> {
            try{
                reload();
            }catch(Throwable t){
                reloading = false;
                HotReloadAPI.clearPendingRequests();
                Log.err("[hotreload] Failed to reload mods.", t);
                try{
                    if(Vars.ui != null){
                        Vars.ui.showErrorMessage(Core.bundle.get("hotreload.failed", "Failed to reload mods."));
                    }
                }catch(Throwable ignored){
                }
            }
        });
    }

    private static boolean canReloadInGame(){
        return Vars.state != null && Vars.state.isGame() && !Vars.state.isEditor()
            && (Vars.net == null || !Vars.net.active());
    }

    /** Whether a mod-api reload request can be queued and started now. */
    static boolean canReloadNow(){
        return Core.app != null && !Vars.headless && Core.app.isDesktop()
            && Vars.state != null && (Vars.state.isMenu() || canReloadInGame())
            && !reloading;
    }

    private static void prepareResumeState(boolean inMenu){
        clearResumeState();
        if(inMenu) return;

        if(Vars.state.isCampaign() && Vars.state.rules.sector != null){
            Sector sector = Vars.state.rules.sector;
            Vars.control.saves.saveSector(sector);
            System.setProperty(RESUME_TYPE, "sector");
            System.setProperty(RESUME_PLANET, sector.planet.name);
            System.setProperty(RESUME_SECTOR, String.valueOf(sector.id));
            Log.info("[hotreload] Saved sector @:@ for resume.", sector.planet.name, sector.id);
        }else{
            Fi file = Vars.tmpDirectory.child("hotreload-resume." + Vars.saveExtension);
            if(file.parent() != null){
                file.parent().mkdirs();
            }
            SaveIO.save(file);
            System.setProperty(RESUME_TYPE, "map");
            System.setProperty(RESUME_SAVE, file.absolutePath());
            Log.info("[hotreload] Saved map state for resume: @", file.absolutePath());
        }
        if(Vars.renderer != null){
            System.setProperty(RESUME_ZOOM, String.valueOf(Vars.renderer.getScale()));
        }
        System.setProperty(RESUME_PENDING, "1");
    }

    private static void clearResumeState(){
        System.clearProperty(RESUME_PENDING);
        System.clearProperty(RESUME_TYPE);
        System.clearProperty(RESUME_SAVE);
        System.clearProperty(RESUME_PLANET);
        System.clearProperty(RESUME_SECTOR);
        System.clearProperty(RESUME_ZOOM);
    }

    /** Called from the new game instance's Mod.init(). */
    public static void scheduleResume(){
        if(!"1".equals(System.getProperty(RESUME_PENDING))) return;
        Events.on(mindustry.game.EventType.ClientLoadEvent.class, e -> Core.app.post(HotReloader::resumeGame));
    }

    static boolean isResumePending(){
        return "1".equals(System.getProperty(RESUME_PENDING));
    }

    private static void resumeGame(){
        if(!"1".equals(System.getProperty(RESUME_PENDING))) return;

        String type = System.getProperty(RESUME_TYPE, "");
        boolean started = false;
        try{
            if("sector".equals(type)){
                String planetName = System.getProperty(RESUME_PLANET);
                String sectorId = System.getProperty(RESUME_SECTOR);
                int id = Integer.parseInt(sectorId == null ? "-1" : sectorId);
                Planet planet = planetName == null ? null : Vars.content.planet(planetName);
                Sector sector = null;
                if(planet != null){
                    for(Sector candidate : planet.sectors){
                        if(candidate.id == id){
                            sector = candidate;
                            break;
                        }
                    }
                }
                if(sector == null){
                    throw new IllegalStateException("Sector " + planetName + ":" + id + " was not found after reload.");
                }
                if(sector.save == null){
                    for(Saves.SaveSlot slot : Vars.control.saves.getSaveSlots()){
                        Sector slotSector = slot.getSector();
                        if(slotSector != null && slotSector.planet != null
                            && planetName.equals(slotSector.planet.name) && slotSector.id == id){
                            sector.save = slot;
                            break;
                        }
                    }
                }
                if(sector.save == null){
                    Fi expected = Vars.control.saves.getSectorFile(sector);
                    if(expected.exists()){
                        Saves.SaveSlot slot = Vars.control.saves.new SaveSlot(expected);
                        slot.meta = SaveIO.getMeta(expected);
                        sector.save = slot;
                    }
                }
                if(sector.save == null){
                    throw new IllegalStateException("Sector save is missing after reload.");
                }

                Log.info("[hotreload] Restoring sector @:@...", planetName, id);
                Vars.control.playSector(sector);
                started = true;
            }else if("map".equals(type)){
                String savePath = System.getProperty(RESUME_SAVE);
                if(savePath == null || savePath.isEmpty()){
                    throw new IllegalStateException("Map cache path is missing.");
                }
                Fi file = Core.files.absolute(savePath);
                if(!file.exists()){
                    throw new IllegalStateException("Map cache file is missing: " + savePath);
                }
                Saves.SaveSlot slot = Vars.control.saves.new SaveSlot(file);
                slot.meta = SaveIO.getMeta(file);
                Log.info("[hotreload] Restoring map from @...", savePath);
                Vars.ui.load.runLoadSave(slot);
                started = true;
            }else{
                throw new IllegalStateException("Unknown resume type: " + type);
            }
        }catch(Throwable t){
            Log.err("[hotreload] Could not restore the saved game.", t);
        }

        if(!started){
            finishResume(false);
            return;
        }
        waitForResumeLoad();
    }

    private static void waitForResumeLoad(){
        Core.app.addListener(new arc.ApplicationListener(){
            int frames;
            boolean finished;

            @Override
            public void update(){
                if(finished) return;
                frames++;
                boolean loaded = Vars.state != null && Vars.state.isGame()
                    && (Vars.ui == null || !Vars.ui.loadfrag.shown());
                if(loaded || frames > 1800){
                    finished = true;
                    Core.app.removeListener(this);
                    if(loaded){
                        restoreResumeZoom();
                    }
                    finishResume(loaded);
                }
            }
        });
    }

    private static void restoreResumeZoom(){
        String value = System.getProperty(RESUME_ZOOM);
        if(value == null) return;
        try{
            float zoom = Float.parseFloat(value);
            if(Float.isFinite(zoom) && Vars.renderer != null){
                Vars.renderer.setScale(zoom);
                Log.info("[hotreload] Restored camera zoom @.", Vars.renderer.getScale());
            }
        }catch(Throwable t){
            Log.err("[hotreload] Could not restore camera zoom.", t);
        }
    }

    private static void installSettingsSerializer(ClassLoader newLoader) throws Exception{
        Class<?> jsonIO = Class.forName("mindustry.io.JsonIO", true, newLoader);
        Object json = jsonIO.getField("json").get(null);
        if(json instanceof arc.util.serialization.Json){
            Core.settings.setJson((arc.util.serialization.Json)json);
        }
    }

    private static void finishResume(boolean success){
        clearResumeState();
        if(success){
            Log.info("[hotreload] Game state restored.");
        }else{
            Log.err("[hotreload] Failed to restore the saved game after reload.");
            try{
                if(Vars.ui != null){
                    Vars.ui.showErrorMessage(Core.bundle.get("hotreload.resume.failed", "Failed to restore the saved game after reload."));
                }
            }catch(Throwable ignored){
            }
        }
        HotReloadAPI.dispatchPending(success);
    }

    private static void reload() throws Exception{
        if(Vars.state == null || (!Vars.state.isMenu() && !canReloadInGame())){
            throw new IllegalStateException("Mods can only be reloaded in the main menu or local singleplayer.");
        }

        //The overlay class is loaded lazily after the old mod class loader has been closed;
        //force it (and its static state) to be resolved while our own loader is still open.
        Class.forName("hotreload.ReloadOverlay", true, HotReloader.class.getClassLoader());
        Class.forName("hotreload.ApplicationProxyHandler", true, HotReloader.class.getClassLoader());

        arc.Application actualApp = unwrapApplication(Core.app);
        ClassLoader oldGameLoader = Vars.class.getClassLoader();
        ClassLoader sharedLoader = arc.Core.class.getClassLoader();
        if(sharedLoader == null){
            sharedLoader = ClassLoader.getSystemClassLoader();
        }
        Seq<arc.ApplicationListener> listeners = actualApp.getListeners();

        Object oldLauncher = null;
        for(arc.ApplicationListener listener : listeners){
            if(listener == null) continue;
            if(listener.getClass().getName().startsWith("mindustry.")){
                oldLauncher = listener;
                break;
            }
        }
        if(oldLauncher == null){
            throw new IllegalStateException("Cannot find the game launcher listener.");
        }

        String[] args = readArgs(oldLauncher);
        //A mod may request a reload from ClientLoadEvent, before the regular finishLaunch()
        //callback deletes this marker. Otherwise the new game instance sees it as a failed
        //launch and skips all mod loading.
        try{
            if(Vars.launchIDFile != null && Vars.launchIDFile.exists()){
                Vars.launchIDFile.delete();
            }
        }catch(Throwable t){
            Log.warn("[hotreload] Could not remove the previous launch marker.", t);
        }
        boolean inMenu = Vars.state.isMenu();
        prepareResumeState(inMenu);
        //The new game instance reloads settings from disk, so persist toggles made in the
        //mods dialog before tearing the old instance down.
        try{
            Core.settings.forceSave();
        }catch(Throwable t){
            Log.err("[hotreload] Could not save settings before reload.", t);
        }

        //On Steam builds the old launcher shuts SteamAPI down when DisposeEvent fires. The
        //new DesktopLauncher would then call SteamAPI.restartAppIfNecessary() and System.exit(0),
        //which looks exactly like the game closing itself. Keep the old Steam session alive and
        //skip that restart check for the new launcher instead.
        boolean oldSteamBuild = isSteamBuild(oldGameLoader);
        boolean steamPreserved = oldSteamBuild && preserveSteamSession(oldGameLoader);
        if(oldSteamBuild){
            if(steamPreserved){
                Log.info("[hotreload] Keeping the Steam session alive across the reload.");
            }else{
                Log.warn("[hotreload] Could not preserve the Steam dispose listener; Steam will be reinitialized.");
            }
        }
        Log.info("[hotreload] Shutting down current game instance...");

        //Give mods and game modules their normal dispose notification.
        for(int i = listeners.size - 1; i >= 0; i--){
            arc.ApplicationListener listener = listeners.get(i);
            //Arc's own listeners (audio, timer, SDL text input, ...) belong to the window and
            //shared Arc layer, not to the old game instance. They must stay registered; otherwise
            //their lifecycle callbacks disappear after the first reload.
            if(!isOldGenerationListener(listener, oldGameLoader, sharedLoader)) continue;
            try{
                if(listener != null) listener.dispose();
            }catch(Throwable t){
                Log.err("[hotreload] Error disposing a listener.", t);
            }
        }
        stopOldBackgroundThreads();

        //Mod icons are standalone textures; close class loaders so jars are released.
        if(Vars.mods != null){
            for(Mods.LoadedMod mod : Vars.mods.list()){
                try{
                    mod.dispose();
                }catch(Throwable t){
                    Log.err("[hotreload] Error disposing mod '@'.", mod.name, t);
                }
                if(mod.loader instanceof URLClassLoader){
                    try{
                        ((URLClassLoader)mod.loader).close();
                    }catch(Throwable t){
                        Log.err("[hotreload] Error closing mod loader for '@'.", mod.name, t);
                    }
                }
            }
            try{
                if(Vars.mods.hasScripts()){
                    //Release the old Rhino context/scope so JS mods start from a clean engine.
                    Vars.mods.getScripts().dispose();
                }
            }catch(Throwable t){
                Log.err("[hotreload] Error disposing the old script engine.", t);
            }
        }

        disposeSafe(Core.assets);
        disposeSafe(Core.atlas);
        disposeSafe(Core.batch);

        //Shared Arc state that survives the game class loader swap.
        Events.clear();
        Time.clear();
        //Binding's static initializer registers every keybind into Arc's shared
        //KeyBind.all sequence. Without clearing it, each reload appends another copy
        //of all bindings to the settings keybind list.
        try{
            arc.input.KeyBind.all.clear();
        }catch(Throwable t){
            Log.err("[hotreload] Error clearing keybinds.", t);
        }
        try{
            Timer.instance().clear();
        }catch(Throwable t){
            Log.err("[hotreload] Error clearing timers.", t);
        }
        clearInputProcessors();
        clearPendingRunnables(actualApp);

        //Build a fresh class loader for the game itself. arc.* stays shared, mindustry.* is
        //loaded child-first from the game classpath so every static field starts clean.
        //The shared layer (arc.*, steamworks.*, rhino...) may not be the JVM's system class
        //loader on every distribution. Use the loader that actually defined the current game's
        //Arc classes, otherwise the new game would get a second arc.ApplicationListener type and
        //a second steamworks native wrapper.
        ClassLoader newLoader = new GameClassLoader(gameUrls(oldGameLoader), sharedLoader);
        //Rhino resolves Packages.mindustry.* through the thread context class loader when its
        //Context has no explicit application loader. Without this, JS mods keep seeing the old
        //mindustry.Vars/Content classes and fail with "Vars.mods is null" after a reload.
        Thread.currentThread().setContextClassLoader(newLoader);
        installOrUpdateApplicationProxy(Core.app, sharedLoader, newLoader);
        //Old tasks queued while we were tearing down must not run in the new generation.
        clearPendingRunnables(actualApp);
        Class<?> versionClass = Class.forName("mindustry.core.Version", true, newLoader);
        versionClass.getMethod("init").invoke(null);
        Field isSteamField = versionClass.getField("isSteam");
        boolean steamBuild = isSteamField.getBoolean(null);
        //The new ClientLauncher constructs NetServer/Administration before Vars.loadSettings
        //runs. At that moment Core.settings still points at the old generation's JsonIO, so
        //class-tagged settings data (notably "player-data" containing PlayerInfo objects) is
        //deserialized with the old game classloader and later fails a cast. Install the new
        //generation's serializer before constructing the launcher.
        installSettingsSerializer(newLoader);

        String oldNoDiscord = System.getProperty("nodiscord");
        System.setProperty("nodiscord", "true");
        Object newLauncher;
        Class<?> launcherClass;
        try{
            //Skip the second SteamAPI startup and, more importantly, its
            //SteamAPI.restartAppIfNecessary()/System.exit(0) path.
            if(steamBuild){
                isSteamField.setBoolean(null, false);
            }
            launcherClass = Class.forName("mindustry.desktop.DesktopLauncher", true, newLoader);
            newLauncher = launcherClass.getConstructor(String[].class).newInstance((Object)args);
        }finally{
            if(steamBuild){
                isSteamField.setBoolean(null, true);
            }
            if(oldNoDiscord == null){
                System.clearProperty("nodiscord");
            }else{
                System.setProperty("nodiscord", oldNoDiscord);
            }
        }

        if(steamBuild){
            attachSteam(newLoader, newLauncher, launcherClass, args, steamPreserved);
        }

        Seq<arc.ApplicationListener> persistentListeners = new Seq<>();
        for(arc.ApplicationListener listener : listeners){
            if(listener != null && !isOldGenerationListener(listener, oldGameLoader, sharedLoader)){
                persistentListeners.add(listener);
            }
        }
        listeners.clear();
        listeners.add((arc.ApplicationListener)newLauncher);
        listeners.addAll(persistentListeners);

        Log.info("[hotreload] Starting a new game instance...");
        launcherClass.getMethod("init").invoke(newLauncher);

        ReloadOverlay overlay = ReloadOverlay.create(newLauncher);
        if(overlay != null){
            listeners.add(overlay);
        }

        //The old game lives in the application class loader on the first reload, so its
        //static fields would otherwise retain every old Content/UI object forever.
        releaseOldStatics(oldGameLoader);
        //The current TaskQueue is iterating a batch that may still contain old callbacks after
        //our reload callback. Clear that batch; new tasks posted during setup are in the
        //separate pending queue and are left untouched.
        clearExecutedRunnables(actualApp);
        Log.info("[hotreload] Reload initiated.");
    }

    /** Old Control.dispose() does not stop these daemon threads, and they would otherwise
     * keep touching the old Vars fields after those fields are cleared. */
    private static void stopOldBackgroundThreads(){
        stopWithPrivateMethod(Vars.pathfinder);
        stopWithPrivateMethod(Vars.controlPath);
        try{
            if(Vars.control != null && Vars.control.sound != null){
                Field field = Vars.control.sound.getClass().getDeclaredField("ambientThread");
                field.setAccessible(true);
                Object thread = field.get(Vars.control.sound);
                if(thread instanceof Thread){
                    try{
                        Field running = thread.getClass().getDeclaredField("running");
                        running.setAccessible(true);
                        running.setBoolean(thread, false);
                    }catch(Throwable ignored){
                    }
                    ((Thread)thread).interrupt();
                    field.set(Vars.control.sound, null);
                }
            }
        }catch(Throwable ignored){
        }
    }

    private static void stopWithPrivateMethod(Object target){
        if(target == null) return;
        try{
            Method method = target.getClass().getDeclaredMethod("stop");
            method.setAccessible(true);
            method.invoke(target);
        }catch(Throwable ignored){
        }
    }

    private static arc.Application unwrapApplication(arc.Application app){
        try{
            if(app != null && Proxy.isProxyClass(app.getClass())){
                InvocationHandler handler = Proxy.getInvocationHandler(app);
                if(handler != null && handler.getClass().getName().equals("hotreload.ApplicationProxyHandler")){
                    Field field = findField(handler.getClass(), "delegate");
                    if(field != null){
                        field.setAccessible(true);
                        Object delegate = field.get(handler);
                        if(delegate instanceof arc.Application) return (arc.Application)delegate;
                    }
                }
            }
        }catch(Throwable t){
            Log.err("[hotreload] Could not unwrap the application proxy.", t);
        }
        return app;
    }

    /**
     * Whether the listener belongs to the old game/mod generation and must be disposed and
     * removed. Arc's shared listeners (audio, SDL text input, timer) live in the shared Arc
     * class loader and must survive the swap; on the first reload the old game classes also
     * live there, so package names are the only way to distinguish the two.
     */
    private static boolean isOldGenerationListener(arc.ApplicationListener listener, ClassLoader oldGameLoader, ClassLoader sharedLoader){
        if(listener == null) return false;
        ClassLoader loader = listener.getClass().getClassLoader();
        if(loader == null) return false;

        if(loader == sharedLoader){
            if(oldGameLoader == sharedLoader){
                String name = listener.getClass().getName();
                return name.startsWith("mindustry.") || name.startsWith("mindustryX.");
            }
            return false;
        }

        //On later reloads the game and mods use child loaders of the shared Arc layer.
        return isDescendantOf(loader, oldGameLoader) || isDescendantOf(loader, sharedLoader);
    }

    private static boolean isDescendantOf(ClassLoader loader, ClassLoader ancestor){
        if(loader == null || ancestor == null) return false;
        for(ClassLoader parent = loader; parent != null; parent = parent.getParent()){
            if(parent == ancestor) return true;
        }
        return false;
    }

    private static void installOrUpdateApplicationProxy(arc.Application app, ClassLoader sharedLoader, ClassLoader currentGameLoader){
        try{
            if(app != null && Proxy.isProxyClass(app.getClass())){
                InvocationHandler handler = Proxy.getInvocationHandler(app);
                if(handler != null && handler.getClass().getName().equals("hotreload.ApplicationProxyHandler")){
                    setField(handler, "sharedLoader", sharedLoader);
                    setField(handler, "currentGameLoader", currentGameLoader);
                    return;
                }
            }

            ApplicationProxyHandler handler = new ApplicationProxyHandler(app, sharedLoader, currentGameLoader);
            arc.Application proxy = (arc.Application)Proxy.newProxyInstance(
                arc.Application.class.getClassLoader(),
                new Class<?>[]{arc.Application.class},
                handler
            );
            Core.app = proxy;
            Log.info("[hotreload] Installed stale-callback filter on Core.app.");
        }catch(Throwable t){
            Log.err("[hotreload] Could not install the application proxy.", t);
        }
    }

    private static void setField(Object target, String name, Object value){
        try{
            Field field = findField(target.getClass(), name);
            if(field != null){
                field.setAccessible(true);
                field.set(target, value);
            }
        }catch(Throwable t){
            Log.err("[hotreload] Could not update application proxy field '@'.", name, t);
        }
    }

    private static boolean isSteamBuild(ClassLoader loader){
        try{
            Class<?> versionClass = Class.forName("mindustry.core.Version", false, loader);
            return versionClass.getField("isSteam").getBoolean(null);
        }catch(Throwable t){
            return false;
        }
    }

    /**
     * Removes the old launcher's DisposeEvent listener that calls SteamAPI.shutdown(), so the
     * Steamworks session remains initialized while the game class loader is swapped. Mods keep
     * receiving DisposeEvent normally.
     */
    private static boolean preserveSteamSession(ClassLoader oldGameLoader){
        try{
            Field eventsField = arc.Events.class.getDeclaredField("events");
            eventsField.setAccessible(true);
            Object rawEvents = eventsField.get(null);
            if(!(rawEvents instanceof arc.struct.ObjectMap)) return false;

            Class<?> disposeType = Class.forName("mindustry.game.EventType$DisposeEvent", false, oldGameLoader);
            Object rawListeners = ((arc.struct.ObjectMap)rawEvents).get(disposeType);
            if(!(rawListeners instanceof Seq)) return false;

            Seq<?> listeners = (Seq<?>)rawListeners;
            boolean removed = false;
            for(int i = listeners.size - 1; i >= 0; i--){
                Object listener = listeners.get(i);
                if(listener == null) continue;
                String name = listener.getClass().getName();
                if(name.startsWith("mindustry.desktop.DesktopLauncher") || name.startsWith("mindustry.desktop.steam.")){
                    listeners.remove(i);
                    removed = true;
                }
            }
            return removed;
        }catch(Throwable t){
            Log.err("[hotreload] Could not preserve the Steam session.", t);
            return false;
        }
    }

    private static void attachSteam(ClassLoader newLoader, Object launcher, Class<?> launcherClass, String[] args, boolean sessionPreserved){
        //The old DesktopLauncher was built with Steam enabled inside its constructor. We skipped
        //that to avoid the restart/exit check, so recreate its Steam helper objects on the new
        //game instance. The shared Steamworks native session is reused when it is still alive.
        if(!sessionPreserved){
            try{
                Class<?> api = Class.forName("steamworks.SteamAPI", true, newLoader);
                api.getMethod("loadLibraries").invoke(null);
                Object initialized = api.getMethod("init").invoke(null);
                if(!Boolean.TRUE.equals(initialized)){
                    Log.err("[hotreload] SteamAPI.init() returned false; Steam features may be unavailable after reload.");
                }
            }catch(Throwable t){
                Log.err("[hotreload] Could not initialize SteamAPI again.", t);
            }
        }

        try{
            Method initSteam = launcherClass.getDeclaredMethod("initSteam", String[].class);
            initSteam.setAccessible(true);
            initSteam.invoke(launcher, (Object)args);
            Log.info("[hotreload] Steam integration reattached to the new game instance.");
        }catch(Throwable t){
            Log.err("[hotreload] Could not reattach Steam integration.", t);
        }
    }

    private static String[] readArgs(Object launcher){
        try{
            Field field = findField(launcher.getClass(), "args");
            if(field != null){
                field.setAccessible(true);
                Object value = field.get(launcher);
                if(value instanceof String[]) return (String[])value;
            }
        }catch(Throwable t){
            Log.err("[hotreload] Could not read launcher arguments.", t);
        }
        return new String[0];
    }

    private static Field findField(Class<?> type, String name){
        Class<?> current = type;
        while(current != null){
            try{
                return current.getDeclaredField(name);
            }catch(NoSuchFieldException ignored){
                current = current.getSuperclass();
            }
        }
        return null;
    }

    private static void disposeSafe(Object object){
        if(object == null) return;
        try{
            Method method = object.getClass().getMethod("dispose");
            method.invoke(object);
        }catch(Throwable t){
            Log.err("[hotreload] Error disposing @.", object.getClass().getName(), t);
        }
    }

    private static void clearInputProcessors(){
        try{
            InputProcessor[] processors = Core.input.getInputProcessors().toArray(InputProcessor.class);
            for(InputProcessor processor : processors){
                try{
                    //KeyboardDevice is Arc's own key/mouse state tracker; it is installed
                    //once from Input's constructor and tracks Core.input.keyDown()/keyTap().
                    //Removing it makes the UI still receive events (Scene is a processor) while
                    //world controls stop responding because no key/mouse state is updated.
                    if(processor instanceof arc.input.KeyboardDevice) continue;
                    Core.input.removeProcessor(processor);
                }catch(Throwable ignored){
                }
            }
        }catch(Throwable t){
            Log.err("[hotreload] Error clearing input processors.", t);
        }
    }

    private static void clearPendingRunnables(Object app){
        try{
            Field field = findField(app.getClass(), "runnables");
            if(field == null) return;
            field.setAccessible(true);
            Object queue = field.get(app);
            if(queue != null){
                Method clear = queue.getClass().getMethod("clear");
                clear.invoke(queue);
            }
        }catch(Throwable t){
            Log.err("[hotreload] Error clearing pending runnables.", t);
        }
    }

    private static void clearExecutedRunnables(Object app){
        try{
            Field queueField = findField(app.getClass(), "runnables");
            if(queueField == null) return;
            queueField.setAccessible(true);
            Object queue = queueField.get(app);
            if(queue == null) return;
            Field executedField = findField(queue.getClass(), "executedRunnables");
            if(executedField == null) return;
            executedField.setAccessible(true);
            Object executed = executedField.get(queue);
            if(executed instanceof Seq){
                ((Seq<?>)executed).clear();
            }
        }catch(Throwable t){
            Log.err("[hotreload] Error clearing the current runnable batch.", t);
        }
    }

    private static URL[] gameUrls(ClassLoader oldGameLoader){
        LinkedHashSet<URL> urls = new LinkedHashSet<>();
        String classpath = System.getProperty("java.class.path");
        if(classpath != null){
            for(String entry : classpath.split(File.pathSeparator)){
                if(entry.isEmpty()) continue;
                try{
                    urls.add(new File(entry).getAbsoluteFile().toURI().toURL());
                }catch(Throwable ignored){
                }
            }
        }

        addCodeSource(urls, Vars.class);
        try{
            addCodeSource(urls, Class.forName("mindustry.desktop.DesktopLauncher", false, oldGameLoader));
        }catch(Throwable ignored){
        }
        return urls.toArray(new URL[0]);
    }

    private static void addCodeSource(LinkedHashSet<URL> urls, Class<?> type){
        try{
            if(type.getProtectionDomain() != null && type.getProtectionDomain().getCodeSource() != null){
                urls.add(type.getProtectionDomain().getCodeSource().getLocation());
            }
        }catch(Throwable ignored){
        }
    }

    private static void releaseOldStatics(ClassLoader oldGameLoader){
        for(String name : OLD_STATIC_HOLDERS){
            try{
                clearStaticReferences(Class.forName(name, false, oldGameLoader));
            }catch(Throwable ignored){
            }
        }
    }

    private static void clearStaticReferences(Class<?> type){
        for(Field field : type.getDeclaredFields()){
            int modifiers = field.getModifiers();
            if(!Modifier.isStatic(modifiers) || field.getType().isPrimitive()) continue;
            try{
                field.setAccessible(true);
                if(Modifier.isFinal(modifiers)){
                    Object value = field.get(null);
                    if(value instanceof Seq){
                        ((Seq<?>)value).clear();
                    }else if(value instanceof arc.struct.ObjectMap){
                        ((arc.struct.ObjectMap<?, ?>)value).clear();
                    }
                }else{
                    field.set(null, null);
                }
            }catch(Throwable ignored){
            }
        }
    }

    private static void warn(String key){
        String message = Core.bundle == null ? key : Core.bundle.get(key, key);
        Log.warn("[hotreload] @", message);
        try{
            if(Vars.ui != null) Vars.ui.showErrorMessage(message);
        }catch(Throwable ignored){
        }
    }

    /** Developer hook: -Dhotreload.autotest=N performs N reloads, then exits. */
    public static void checkAutoTest(){
        final String raw = System.getProperty("hotreload.autotest");
        if(raw == null) return;
        final int count;
        try{
            count = Integer.parseInt(raw);
        }catch(Throwable t){
            return;
        }
        if(count > 0){
            Log.info("[hotreload] Auto-test: @ reload(s) remaining.", count);
            Time.run(120f, () -> {
                System.setProperty("hotreload.autotest", String.valueOf(count - 1));
                requestReload();
            });
        }else{
            Log.info("[hotreload] AUTO-TEST COMPLETE: reloaded game instance is running.");
            Time.run(60f, () -> {
                Log.info("[hotreload] Auto-test exiting.");
                Core.app.exit();
            });
        }
    }

    /**
     * Loads mindustry.* child-first from the game classpath, but delegates everything else
     * (Arc, JDK, Rhino...) to the original application class loader.
     */
    private static final class GameClassLoader extends URLClassLoader{
        static{
            try{
                registerAsParallelCapable();
            }catch(Throwable ignored){
            }
        }

        GameClassLoader(URL[] urls, ClassLoader parent){
            super(urls, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException{
            //MindustryX is a patched game build with its own classes in the same jar.
            //Reload them together with mindustry.*; otherwise the new game's Mods.load
            //resolves the old mindustryX classes, which still reference the old Vars
            //whose static fields were just cleared (InternalMods.modDirectory NPE).
            if(!name.startsWith("mindustry.") && !name.startsWith("mindustryX.")){
                return super.loadClass(name, resolve);
            }

            synchronized(getClassLoadingLock(name)){
                Class<?> type = findLoadedClass(name);
                if(type == null){
                    type = findClass(name);
                }
                if(resolve){
                    resolveClass(type);
                }
                return type;
            }
        }
    }
}
