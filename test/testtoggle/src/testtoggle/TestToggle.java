package testtoggle;

import arc.Core;
import arc.util.Log;
import mindustry.mod.Mod;

public class TestToggle extends Mod{
    @Override
    public void init(){
        if(System.getProperty("hotreload.test.disable") != null){
            boolean enabled = Core.settings.getBool("mod-hotreload-testmod-enabled", true);
            Core.settings.put("mod-hotreload-testmod-enabled", !enabled);
            Log.info("[hotreload-testtoggle] toggled hotreload-testmod to @ for the next reload", !enabled);
        }
    }
}
