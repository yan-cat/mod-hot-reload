package testbatch;

import arc.Core;
import arc.util.Log;
import arc.util.Time;
import mindustry.Vars;
import mindustry.mod.Mod;

public class TestBatch extends Mod{
    @Override
    public void init(){
        if(System.getProperty("hotreload.testbatch") == null) return;

        if("1".equals(System.getProperty("hotreload.testbatch.phase"))){
            Log.info("[hotreload-testbatch] RELOADED INSTANCE ALIVE");
            Time.run(120f, () -> {
                Log.info("[hotreload-testbatch] Auto-test exiting.");
                Core.app.exit();
            });
            return;
        }

        System.setProperty("hotreload.testbatch.phase", "1");
        Time.run(60f, () -> {
            try{
                ClassLoader loader = Vars.mods.getMod("mod-hot-reload").loader;
                Class<?> reloader = Class.forName("hotreload.HotReloader", true, loader);
                reloader.getMethod("requestReload").invoke(null);
                Core.app.post(() -> Log.info("[hotreload-testbatch] SAME-BATCH OLD TASK RAN"));
            }catch(Throwable t){
                Log.err("[hotreload-testbatch] Could not trigger reload.", t);
                Core.app.exit();
            }
        });
    }
}
