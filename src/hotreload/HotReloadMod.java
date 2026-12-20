package hotreload;

import arc.Core;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.mod.Mod;

public class HotReloadMod extends Mod{
    @Override
    public void init(){
        if(Vars.headless || Vars.ui == null || Vars.ui.mods == null || Core.app == null || !Core.app.isDesktop()){
            return;
        }

        //The button lives in the main menu's mods dialog, right next to Back/Guide/Open Folder.
        Vars.ui.mods.buttons.button(Core.bundle.get("hotreload.reload", "Reload All Mods"), Icon.refresh, HotReloader::requestReload)
            .size(180f, 64f);

        HotReloader.interceptModsDialog(Vars.ui.mods);
        HotReloader.checkAutoTest();
    }
}
