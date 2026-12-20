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

        if(!Vars.mobile && Vars.ui.paused != null){
            //PausedDialog calls rebuild() from its own shown listener; append ours after it so
            //the button survives every time the pause menu is reopened.
            Vars.ui.paused.shown(() -> {
                Vars.ui.paused.cont.row();
                Vars.ui.paused.cont.button(Core.bundle.get("hotreload.reload", "Reload All Mods"), Icon.refresh, HotReloader::requestReload)
                    .colspan(2).width(450f).height(55f).pad(5f)
                    .visible(() -> !Vars.net.active() && !Vars.state.isEditor());
            });
        }

        HotReloader.scheduleResume();
        HotReloader.checkAutoTest();
    }
}
