package teststale;

import arc.Core;
import arc.util.Log;
import arc.util.Time;
import mindustry.Vars;
import mindustry.mod.Mod;

public class TestStale extends Mod{
    @Override
    public void init(){
        if(System.getProperty("hotreload.teststale") == null) return;

        if("1".equals(System.getProperty("hotreload.teststale.phase"))){
            Log.info("[hotreload-teststale] RELOADED INSTANCE ALIVE");
            Time.run(Long.getLong("hotreload.teststale.wait", 120L), () -> {
                Log.info("[hotreload-teststale] Waiting done, exiting.");
                Core.app.exit();
            });
            return;
        }

        System.setProperty("hotreload.teststale.phase", "1");
        Thread thread = new Thread(() -> {
            try{
                Thread.sleep(2500L);
            }catch(InterruptedException ignored){
            }
            Core.app.post(() -> Log.info("[hotreload-teststale] STALE BACKGROUND TASK RAN"));
        }, "hotreload-teststale-worker");
        thread.setDaemon(true);
        thread.start();

        Time.run(60f, () -> {
            try{
                ClassLoader loader = Vars.mods.getMod("mod-hot-reload").loader;
                Class<?> reloader = Class.forName("hotreload.HotReloader", true, loader);
                reloader.getMethod("requestReload").invoke(null);
            }catch(Throwable t){
                Log.err("[hotreload-teststale] Could not trigger reload.", t);
                Core.app.exit();
            }
        });
    }
}
